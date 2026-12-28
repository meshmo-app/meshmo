"""RNode LoRa interface for Reticulum, fed by the app's Bluetooth LE link.

The app owns CoreBluetooth (Nordic UART service) and passes raw bytes both ways. This module
does the KISS framing and the RNode configuration, following the RNode protocol as used by
Reticulum's RNodeInterface. Radio settings are fixed by the app for the European
869.4-869.65 MHz sub-band; the transmit power is capped at 22 dBm. The interface goes on
line only once the antenna has echoed every setting, both airtime limits included
(docs/PUBLIC-ROOM-ANTENNA.md, "Radio"), and sends one packet at a time (CMD_READY).
"""
import threading
import time

import RNS
from RNS.Interfaces.Interface import Interface

FEND = 0xC0
FESC = 0xDB
TFEND = 0xDC
TFESC = 0xDD

CMD_DATA = 0x00
CMD_FREQUENCY = 0x01
CMD_BANDWIDTH = 0x02
CMD_TXPOWER = 0x03
CMD_SF = 0x04
CMD_CR = 0x05
CMD_RADIO_STATE = 0x06
CMD_DETECT = 0x08
CMD_ST_ALOCK = 0x0B
CMD_LT_ALOCK = 0x0C
CMD_READY = 0x0F
CMD_STAT_CHTM = 0x25
CMD_STAT_BAT = 0x27
CMD_ERROR = 0x90
# Settings locked, queue full, memory low, modem timeout: the radio goes on, as in Reticulum's
# own RNodeInterface. Any other error stops it until it is configured again.
TRANSIENT_ERRORS = (b"\x03", b"\x04", b"\x05", b"\x06")

DETECT_REQ = 0x73
DETECT_RESP = 0x46
RADIO_STATE_OFF = 0x00
RADIO_STATE_ON = 0x01
BATTERY_STATE_UNKNOWN = 0x00

MAX_TX_POWER_DBM = 22
EUROPE_SETTINGS = {
    "frequency": 869_525_000,
    "bandwidth": 250_000,
    "spreading_factor": 11,
    "coding_rate": 5,
    "tx_power": MAX_TX_POWER_DBM,
    "airtime_limit_long": 10.0,
    "airtime_limit_short": 25.0,
}
CONFIGURE_TIMEOUT = 10.0
# Wait before configuring again after an error, doubled each time.
FIRST_RETRY_DELAY = 5.0
MAX_RETRY_DELAY = 60.0
# Reticulum's RNodeInterface accepts the same drift on the frequency the antenna reports.
FREQUENCY_TOLERANCE_HZ = 100
# Without CMD_READY for this long, the next packet goes anyway: an antenna that never
# answers must not block the interface.
READY_TIMEOUT = 15.0
READY_CHECK_INTERVAL = 1.0
QUEUE_LIMIT = 32

# Largest packet Reticulum exchanges with an RNode, as in its own RNodeInterface.
HW_MTU = 508
# Longest frame the decoder keeps: the command byte and one packet, with room to spare.
MAX_FRAME_LENGTH = 1024
# CMD_STAT_BAT carries the battery state, then its charge in percent.
BATTERY_STATS_LENGTH = 2
MAX_BATTERY_PERCENT = 100
# CMD_STAT_CHTM carries 11 bytes; the third and fourth are the long-window airtime.
CHANNEL_STATS_LENGTH = 11
LONG_AIRTIME = slice(2, 4)
# The RNode protocol carries airtime figures as hundredths of a percent.
AIRTIME_UNITS_PER_PERCENT = 100
# Battery and airtime before the antenna has reported them.
NO_BATTERY = -1
NO_STATS = (NO_BATTERY, -1.0)


def radio_settings(requested=None):
    """Returns the fixed European settings; only a lower transmit power may be requested."""
    settings = dict(EUROPE_SETTINGS)
    if requested and "tx_power" in requested:
        settings["tx_power"] = max(0, min(int(requested["tx_power"]), MAX_TX_POWER_DBM))
    return settings


def escape(data):
    return data.replace(bytes([FESC]), bytes([FESC, TFESC])).replace(bytes([FEND]), bytes([FESC, TFEND]))


def frame(command, payload=b""):
    return bytes([FEND, command]) + escape(payload) + bytes([FEND])


class KISSDecoder:
    """Turns a byte stream into (command, payload) frames, whatever the chunking."""

    def __init__(self):
        self.reset()

    def reset(self):
        self.buffer = bytearray()
        self.in_frame = False
        self.escaped = False

    def feed(self, data):
        frames = []
        for byte in data:
            if byte == FEND:
                # A frame that ends inside an escape sequence has lost a byte: it is dropped.
                if self.in_frame and self.buffer and not self.escaped:
                    frames.append((self.buffer[0], bytes(self.buffer[1:])))
                self.buffer = bytearray()
                self.in_frame = True
                self.escaped = False
            elif not self.in_frame:
                continue
            elif self.escaped:
                self.escaped = False
                if byte == TFEND:
                    self.buffer.append(FEND)
                elif byte == TFESC:
                    self.buffer.append(FESC)
                else:
                    self.in_frame = False
            elif byte == FESC:
                self.escaped = True
            else:
                self.buffer.append(byte)
            if len(self.buffer) > MAX_FRAME_LENGTH:
                self.reset()
        return frames


def airtime_lock(percent):
    """An airtime limit as the RNode protocol carries it: hundredths of a percent."""
    return int(round(percent * AIRTIME_UNITS_PER_PERCENT))


def configuration_frames(settings):
    return [
        frame(CMD_DETECT, bytes([DETECT_REQ])),
        frame(CMD_FREQUENCY, settings["frequency"].to_bytes(4, "big")),
        frame(CMD_BANDWIDTH, settings["bandwidth"].to_bytes(4, "big")),
        frame(CMD_TXPOWER, bytes([settings["tx_power"]])),
        frame(CMD_SF, bytes([settings["spreading_factor"]])),
        frame(CMD_CR, bytes([settings["coding_rate"]])),
        frame(CMD_ST_ALOCK, airtime_lock(settings["airtime_limit_short"]).to_bytes(2, "big")),
        frame(CMD_LT_ALOCK, airtime_lock(settings["airtime_limit_long"]).to_bytes(2, "big")),
        frame(CMD_RADIO_STATE, bytes([RADIO_STATE_ON])),
    ]


class RNodeBLEInterface(Interface):
    DEFAULT_IFAC_SIZE = 8

    def __init__(self, write, on_state, settings=None, on_stats=None):
        super().__init__()
        # Interface.__init__ leaves HW_MTU empty, and Reticulum measures every packet it
        # receives against it.
        self.HW_MTU = HW_MTU
        # As in Reticulum's RNodeInterface: antennas in range share one channel, so an announce
        # heard again is not a reason to stop repeating it.
        self.shared_medium = True
        self.name = "RNode over Bluetooth"
        self.owner = RNS.Transport
        self.IN = True
        self.online = False
        self.write = write
        self.on_state = on_state
        # Battery percent and long-window airtime percent, -1 until the antenna reports them
        # (as Reticulum's RNodeInterface reads CMD_STAT_BAT and CMD_STAT_CHTM). Display only.
        self.on_stats = on_stats
        self.stats = NO_STATS
        self.settings = radio_settings(settings)
        sf, bw, cr = self.settings["spreading_factor"], self.settings["bandwidth"], self.settings["coding_rate"]
        self.bitrate = sf * (4 / cr) / (2 ** sf / bw)
        self.decoder = KISSDecoder()
        self.reported = {}
        self.detected = False
        self.connected = False
        # Counts Bluetooth links and configurations, so that a timer of an earlier one does nothing.
        self.link = 0
        self.attempt = 0
        self.retrying = False
        self.retry_delay = FIRST_RETRY_DELAY
        self.lock = threading.Lock()
        self.ready = True
        self.ready_since = 0.0
        self.queue = []
        threading.Thread(target=self._flow_watchdog, daemon=True).start()

    def link_up(self):
        with self.lock:
            self.connected = True
            self.link += 1
            self.retry_delay = FIRST_RETRY_DELAY
        self._configure()

    def _configure(self):
        with self.lock:
            self.retrying = False
            self.online = False
            self.attempt += 1
            attempt = self.attempt
            self.detected = False
            self.reported = {}
            self.stats = NO_STATS
            self.decoder.reset()
            self._reset_flow()
        self.on_state("configuring", None)
        for data in configuration_frames(self.settings):
            self.write(data)
        threading.Thread(target=self._configure_deadline, args=(attempt,), daemon=True).start()

    def link_down(self):
        with self.lock:
            self.connected = False
            self.online = False
            self._reset_flow()
        self.on_state("disconnected", None)

    def _reset_flow(self):
        self.ready = True
        self.queue = []

    def _configure_deadline(self, attempt):
        time.sleep(CONFIGURE_TIMEOUT)
        with self.lock:
            failed = self.connected and not self.online and self.attempt == attempt
        if failed:
            self._fail("The antenna did not confirm the radio settings")

    def _fail(self, detail):
        """Off line, and the radio is configured again later while Bluetooth stays connected."""
        with self.lock:
            if not self.connected or self.retrying:
                return
            self.retrying = True
            self.online = False
            self._reset_flow()
            link, delay = self.link, self.retry_delay
            self.retry_delay = min(delay * 2, MAX_RETRY_DELAY)
        self.on_state("error", detail)
        retry = threading.Timer(delay, self._retry, args=(link,))
        retry.daemon = True
        retry.start()

    def _retry(self, link):
        with self.lock:
            if not self.connected or self.link != link:
                return
        self._configure()

    def receive(self, data):
        for command, payload in self.decoder.feed(data):
            self._handle(command, payload)

    def _handle(self, command, payload):
        if command == CMD_DATA:
            if self.online and payload:
                self.rxb += len(payload)
                self.owner.inbound(payload, self)
            return
        if command == CMD_DETECT and payload == bytes([DETECT_RESP]):
            self.detected = True
        elif command in (CMD_FREQUENCY, CMD_BANDWIDTH) and len(payload) == 4:
            self.reported[command] = int.from_bytes(payload, "big")
        elif command in (CMD_TXPOWER, CMD_SF, CMD_CR, CMD_RADIO_STATE) and len(payload) == 1:
            self.reported[command] = payload[0]
        elif command in (CMD_ST_ALOCK, CMD_LT_ALOCK) and len(payload) == 2:
            self.reported[command] = int.from_bytes(payload, "big")
        elif command == CMD_READY:
            self._next_packet()
            return
        elif command == CMD_STAT_BAT and len(payload) == BATTERY_STATS_LENGTH:
            battery = min(payload[1], MAX_BATTERY_PERCENT) if payload[0] != BATTERY_STATE_UNKNOWN else NO_BATTERY
            self._report_stats(battery, self.stats[1])
            return
        elif command == CMD_STAT_CHTM and len(payload) == CHANNEL_STATS_LENGTH:
            airtime = int.from_bytes(payload[LONG_AIRTIME], "big") / AIRTIME_UNITS_PER_PERCENT
            self._report_stats(self.stats[0], airtime)
            return
        elif command == CMD_ERROR:
            detail = f"Antenna error 0x{payload.hex()}"
            if payload[:1] in TRANSIENT_ERRORS:
                RNS.log(detail, RNS.LOG_WARNING)
            else:
                self._fail(detail)
            return
        self._check_configured()

    def _report_stats(self, battery, airtime):
        with self.lock:
            changed = (battery, airtime) != self.stats
            self.stats = (battery, airtime)
            online = self.online
        if changed and online and self.on_stats:
            self.on_stats(battery, airtime)

    def _check_configured(self):
        expected = {
            CMD_BANDWIDTH: self.settings["bandwidth"],
            CMD_SF: self.settings["spreading_factor"],
            CMD_CR: self.settings["coding_rate"],
            CMD_ST_ALOCK: airtime_lock(self.settings["airtime_limit_short"]),
            CMD_LT_ALOCK: airtime_lock(self.settings["airtime_limit_long"]),
            CMD_RADIO_STATE: RADIO_STATE_ON,
        }
        frequency = self.reported.get(CMD_FREQUENCY)
        # A weaker board answers with its own maximum: never above what was asked.
        power = self.reported.get(CMD_TXPOWER)
        power_accepted = power is not None and 0 <= power <= self.settings["tx_power"]
        with self.lock:
            ready = self.connected and not self.online and self.detected and power_accepted and frequency is not None and \
                abs(frequency - self.settings["frequency"]) <= FREQUENCY_TOLERANCE_HZ and all(
                    self.reported.get(key) == value for key, value in expected.items())
            if ready:
                self.online = True
                self.retry_delay = FIRST_RETRY_DELAY
        if ready:
            self.on_state("online", None)
            # Figures reported while configuring show once the radio is on line.
            if self.on_stats and self.stats != NO_STATS:
                self.on_stats(*self.stats)

    def process_outgoing(self, data):
        with self.lock:
            if not self.online:
                return
            if not self.ready and time.monotonic() - self.ready_since < READY_TIMEOUT:
                if len(self.queue) < QUEUE_LIMIT:
                    self.queue.append(data)
                return
            self._transmit(data)

    def _flow_watchdog(self):
        while True:
            time.sleep(READY_CHECK_INTERVAL)
            with self.lock:
                stalled = self.online and not self.ready and time.monotonic() - self.ready_since >= READY_TIMEOUT
            if stalled:
                self._next_packet()

    def _next_packet(self):
        with self.lock:
            if self.online and self.queue:
                self._transmit(self.queue.pop(0))
            else:
                self.ready = True

    def _transmit(self, data):
        # Called with the lock held: the antenna takes the next packet after CMD_READY.
        self.ready = False
        self.ready_since = time.monotonic()
        self.write(frame(CMD_DATA, data))
        self.txb += len(data)

    def detach(self):
        if self.connected:
            self.write(frame(CMD_RADIO_STATE, bytes([RADIO_STATE_OFF])))
        with self.lock:
            self.connected = False
            self.online = False

    def __str__(self):
        return "RNodeBLEInterface[" + self.name + "]"
