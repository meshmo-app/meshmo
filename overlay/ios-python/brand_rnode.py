"""RNode LoRa interface for Reticulum, fed by the app's Bluetooth LE link.

The app owns CoreBluetooth (Nordic UART service) and passes raw bytes both ways. This module
does the KISS framing and the RNode configuration, following the RNode protocol as used by
Reticulum's RNodeInterface. Radio settings are fixed by the app for the European
869.4-869.65 MHz sub-band; the transmit power is capped at 22 dBm.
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
CMD_STAT_RSSI = 0x23
CMD_STAT_SNR = 0x24
CMD_ERROR = 0x90

DETECT_REQ = 0x73
DETECT_RESP = 0x46
RADIO_STATE_OFF = 0x00
RADIO_STATE_ON = 0x01

MAX_TX_POWER_DBM = 22
EUROPE_SETTINGS = {
    "frequency": 869_525_000,
    "bandwidth": 250_000,
    "spreading_factor": 11,
    "coding_rate": 5,
    "tx_power": MAX_TX_POWER_DBM,
    "airtime_limit_long": 10.0,
}
CONFIGURE_TIMEOUT = 10.0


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

    def __init__(self, limit=1024):
        self.limit = limit
        self.reset()

    def reset(self):
        self.buffer = bytearray()
        self.in_frame = False
        self.escaped = False

    def feed(self, data):
        frames = []
        for byte in data:
            if byte == FEND:
                if self.in_frame and self.buffer:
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
            if len(self.buffer) > self.limit:
                self.reset()
        return frames


def configuration_frames(settings):
    lock = int(settings["airtime_limit_long"] * 100)
    return [
        frame(CMD_DETECT, bytes([DETECT_REQ])),
        frame(CMD_FREQUENCY, settings["frequency"].to_bytes(4, "big")),
        frame(CMD_BANDWIDTH, settings["bandwidth"].to_bytes(4, "big")),
        frame(CMD_TXPOWER, bytes([settings["tx_power"]])),
        frame(CMD_SF, bytes([settings["spreading_factor"]])),
        frame(CMD_CR, bytes([settings["coding_rate"]])),
        frame(CMD_LT_ALOCK, lock.to_bytes(2, "big")),
        frame(CMD_RADIO_STATE, bytes([RADIO_STATE_ON])),
    ]


class RNodeBLEInterface(Interface):
    HW_MTU = 508
    DEFAULT_IFAC_SIZE = 8

    def __init__(self, write, on_state, settings=None):
        super().__init__()
        self.name = "RNode over Bluetooth"
        self.owner = RNS.Transport
        self.IN = True
        self.OUT = False
        self.online = False
        self.write = write
        self.on_state = on_state
        self.settings = radio_settings(settings)
        sf, bw, cr = self.settings["spreading_factor"], self.settings["bandwidth"], self.settings["coding_rate"]
        self.bitrate = sf * (4 / cr) / (2 ** sf / bw)
        self.decoder = KISSDecoder()
        self.reported = {}
        self.detected = False
        self.connected = False
        self.r_stat_rssi = None
        self.r_stat_snr = None
        self.lock = threading.Lock()

    def link_up(self):
        with self.lock:
            self.connected = True
            self.online = False
            self.detected = False
            self.reported = {}
            self.decoder.reset()
        self.on_state("configuring", None)
        for data in configuration_frames(self.settings):
            self.write(data)
        threading.Thread(target=self._configure_deadline, daemon=True).start()

    def link_down(self):
        with self.lock:
            self.connected = False
            self.online = False
        self.on_state("disconnected", None)

    def _configure_deadline(self):
        time.sleep(CONFIGURE_TIMEOUT)
        with self.lock:
            failed = self.connected and not self.online
        if failed:
            self.on_state("error", "The antenna did not confirm the radio settings")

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
        elif command == CMD_STAT_RSSI and len(payload) == 1:
            self.r_stat_rssi = payload[0] - 157
        elif command == CMD_STAT_SNR and len(payload) == 1:
            self.r_stat_snr = int.from_bytes(payload, "big", signed=True) * 0.25
        elif command == CMD_ERROR:
            self.on_state("error", f"Antenna error 0x{payload.hex()}")
            return
        self._check_configured()

    def _check_configured(self):
        expected = {
            CMD_FREQUENCY: self.settings["frequency"],
            CMD_BANDWIDTH: self.settings["bandwidth"],
            CMD_TXPOWER: self.settings["tx_power"],
            CMD_SF: self.settings["spreading_factor"],
            CMD_CR: self.settings["coding_rate"],
            CMD_RADIO_STATE: RADIO_STATE_ON,
        }
        with self.lock:
            ready = self.connected and not self.online and self.detected and all(
                self.reported.get(key) == value for key, value in expected.items())
            if ready:
                self.online = True
        if ready:
            self.on_state("online", None)

    def process_outgoing(self, data):
        if self.online:
            self.write(frame(CMD_DATA, data))
            self.txb += len(data)

    def detach(self):
        if self.connected:
            self.write(frame(CMD_RADIO_STATE, bytes([RADIO_STATE_OFF])))
        self.online = False

    def __str__(self):
        return "RNodeBLEInterface[" + self.name + "]"
