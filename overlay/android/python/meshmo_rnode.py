"""RNode interface whose byte stream is supplied by the Android app.

RNS.Interfaces.Android.RNodeInterface implements the whole RNode protocol: KISS
framing, device detection, radio setup and validation, the read loop and airtime
limits. It talks to the device through the object it keeps in ``self.serial``.
Its own Bluetooth paths depend on ``able`` and pyjnius, which do not run under
Chaquopy, so ``open_port()`` is replaced here to install a stream implemented in
Kotlin (``MeshmoRNodeLink``, Bluetooth LE). Nothing in this file depends on the
medium: any Kotlin object with the same five methods can carry the bytes.

Kotlin stream contract (all methods called from Python threads):
    open(timeout_ms) -> bool   connect if needed, block until ready or timeout
    isConnected() -> bool
    read() -> byte[]           non-blocking, returns what has arrived (maybe empty)
    write(byte[]) -> int       bytes accepted, or -1 when the write was rejected
    close()                    drop the current connection; open() may reconnect

The approach follows the one used by Columba (columba_rnode_interface.py,
MPL-2.0); this file is an independent, smaller implementation.
"""
import threading
import time

import RNS
from RNS.Interfaces.Android.RNodeInterface import RNodeInterface
from RNS.Interfaces.Interface import Interface

INTERFACE_TYPE = "MeshmoRNodeInterface"

# Highest transmit power Meshmo ever asks a radio for, in dBm. The Kotlin side
# owns the fixed European profile; this is a second, independent ceiling.
MAX_TX_POWER_DBM = 22

# Reticulum configuration keys of the radio profile, as read by RNodeInterface.
RADIO_KEYS = ("frequency", "bandwidth", "txpower", "spreadingfactor", "codingrate",
              "airtime_limit_long", "airtime_limit_short")

# Airtime limits in percent (long and short windows) that the radio must echo back after
# configuration, or it is not used (docs/PUBLIC-ROOM-ANTENNA.md, "Radio").
REQUIRED_AIRTIME_LONG = 10.0
REQUIRED_AIRTIME_SHORT = 25.0
# Time allowed for the echoes after upstream's own validation.
AIRTIME_ECHO_WAIT_S = 2.5
# The radio echoes the limits in hundredths of a percent: half a step either way is the same value.
AIRTIME_TOLERANCE = 0.005
# Time allowed for the radio to echo the transmit power it will use.
POWER_ECHO_WAIT_S = 2.5
ECHO_POLL_S = 0.05

RECONNECT_MIN_S = 2.5
RECONNECT_MAX_S = 60.0

_stream_lock = threading.Lock()
_stream = None
# Set when the stream changes, so a waiting reconnect loop tries the new one at once.
_stream_changed = threading.Event()


def attach_stream(stream):
    """Register the Kotlin stream used by the next interface that opens its port.

    May be called while an interface runs: its reconnect loop picks the new stream
    up (another radio), or keeps waiting when it is None (radio forgotten).
    """
    global _stream
    with _stream_lock:
        _stream = stream
    _stream_changed.set()


def current_stream():
    with _stream_lock:
        return _stream


def check_radio(radio):
    """Validate a radio profile dict and return it with normalised values."""
    missing = [key for key in RADIO_KEYS if key not in radio]
    if missing:
        raise ValueError(f"Radio profile is missing {missing}")
    profile = {
        "frequency": int(radio["frequency"]),
        "bandwidth": int(radio["bandwidth"]),
        "txpower": int(radio["txpower"]),
        "spreadingfactor": int(radio["spreadingfactor"]),
        "codingrate": int(radio["codingrate"]),
        "airtime_limit_long": float(radio["airtime_limit_long"]),
        "airtime_limit_short": float(radio["airtime_limit_short"]),
    }
    if not 0 <= profile["txpower"] <= MAX_TX_POWER_DBM:
        raise ValueError(f"Transmit power must stay within 0..{MAX_TX_POWER_DBM} dBm")
    if (profile["airtime_limit_long"] != REQUIRED_AIRTIME_LONG
            or profile["airtime_limit_short"] != REQUIRED_AIRTIME_SHORT):
        raise ValueError(f"Airtime limits must be {REQUIRED_AIRTIME_LONG} % and {REQUIRED_AIRTIME_SHORT} %")
    return profile


def airtime_limits_confirmed(long_limit, short_limit):
    """True only when the radio echoed both required airtime limits."""
    if long_limit is None or short_limit is None:
        return False
    return (abs(float(long_limit) - REQUIRED_AIRTIME_LONG) < AIRTIME_TOLERANCE
            and abs(float(short_limit) - REQUIRED_AIRTIME_SHORT) < AIRTIME_TOLERANCE)


def config_section(name, radio):
    """Reticulum config lines for one Meshmo RNode interface."""
    profile = check_radio(radio)
    lines = [f"[[{name}]]", f"type = {INTERFACE_TYPE}", "enabled = Yes", "force_ble = Yes"]
    lines += [f"{key} = {profile[key]}" for key in RADIO_KEYS]
    return lines


def install_loader(interface_dir):
    """Reticulum loads external interfaces from <configdir>/interfaces/<type>.py."""
    path = interface_dir / f"{INTERFACE_TYPE}.py"
    path.write_text("from meshmo_rnode import MeshmoRNodeInterface as interface_class\n",
                    encoding="utf-8")


class KotlinStream:
    """Gives a Kotlin stream the shape RNodeInterface expects of ``self.serial``."""

    CONNECT_TIMEOUT = 7.0

    def __init__(self, link):
        self._link = link

    @property
    def connected(self):
        try:
            return bool(self._link.isConnected())
        except Exception:
            return False

    @property
    def is_open(self):
        return self.connected

    def read(self):
        if not self.connected:
            raise IOError("RNode link is not connected")
        data = self._link.read()
        return bytes(data) if data is not None else b""

    def write(self, data):
        if not self.connected:
            return 0
        # Kotlin answers -1 for a rejected write, which fails upstream's
        # "written != len(data)" check.
        return int(self._link.write(bytes(data)))

    def close(self):
        try:
            self._link.close()
        except Exception as e:
            RNS.log(f"Closing the RNode link failed: {e}", RNS.LOG_DEBUG)

    def cleanup(self):
        self.close()


class MeshmoRNodeInterface(RNodeInterface):
    def __init__(self, owner, configuration):
        c = Interface.get_config_obj(configuration)
        check_radio({key: c[key] for key in RADIO_KEYS if key in c})
        super().__init__(owner, configuration)
        # Upstream gives up after a configuration error (hw_errors). A radio that
        # was switched off or out of range must come back on its own. When upstream
        # already retries, reconnect_port() returns at once.
        if not self.online and not self.detached:
            threading.Thread(target=self.reconnect_port, daemon=True, name="MeshmoRNodeReconnect").start()

    def open_port(self):
        link = current_stream()
        if link is None:
            raise IOError("No RNode link is attached")
        stream = KotlinStream(link)
        if not link.open(int(stream.CONNECT_TIMEOUT * 1000)):
            raise IOError("RNode link did not connect")
        self.serial = stream
        self.ble = stream
        self.port = "meshmo-link"

    def configure_device(self):
        super().configure_device()
        # The link can drop while the radio state is validated. The read loop has then
        # ended, and nothing would notice that an interface marked online has no link.
        if self.serial is None or not self.serial.is_open:
            self.online = False
            raise IOError("RNode link dropped during configuration")

    def validateRadioState(self):
        # RNode firmware echoes the power it can actually produce. Accept a lower
        # value (a weaker board), never a higher one.
        deadline = time.time() + POWER_ECHO_WAIT_S
        while self.r_txpower is None and time.time() < deadline:
            time.sleep(ECHO_POLL_S)
        if self.r_txpower is not None and 0 <= self.r_txpower < self.txpower:
            RNS.log(f"{self} transmits at {self.r_txpower} dBm instead of {self.txpower} dBm",
                    RNS.LOG_WARNING)
            self.txpower = self.r_txpower
        if not super().validateRadioState():
            return False
        # Upstream never compares the airtime limits it set: fail closed unless the radio
        # echoed both of them.
        deadline = time.time() + AIRTIME_ECHO_WAIT_S
        while (self.r_lt_alock is None or self.r_st_alock is None) and time.time() < deadline:
            time.sleep(ECHO_POLL_S)
        if not airtime_limits_confirmed(self.r_lt_alock, self.r_st_alock):
            RNS.log(f"{self} did not confirm the airtime limits (long {self.r_lt_alock}, "
                    f"short {self.r_st_alock})", RNS.LOG_ERROR)
            self.validcfg = False
            return False
        return True

    def resetRadioState(self):
        super().resetRadioState()
        # Upstream keeps these across reconfigurations: a previous radio's echo must not count.
        self.r_st_alock = None
        self.r_lt_alock = None
        # Nor its battery and airtime, which radio_stats() would show for the next radio.
        self.r_battery_state = RNodeInterface.BATTERY_STATE_UNKNOWN
        self.r_battery_percent = 0
        self.r_current_rssi = None

    def reconnect_port(self):
        if not self.reconnect_lock.acquire(blocking=False):
            return
        try:
            wait = RECONNECT_MIN_S
            while not self.online and not self.detached:
                _stream_changed.wait(wait)
                _stream_changed.clear()
                if self.detached:
                    break
                self.hw_errors.clear()
                try:
                    self.open_port()
                    if self.serial is not None and self.serial.is_open:
                        self.configure_device()
                except Exception as e:
                    RNS.log(f"{self} reconnect attempt failed: {e}", RNS.LOG_DEBUG)
                    # Let the read loop of a half-configured attempt end.
                    if self.serial is not None:
                        self.serial.close()
                wait = RECONNECT_MIN_S if self.online else min(wait * 2, RECONNECT_MAX_S)
        finally:
            self.reconnect_lock.release()

    def detach(self):
        try:
            super().detach()
        except Exception as e:
            # Upstream assumes the port was opened at least once.
            RNS.log(f"{self} detached before its link opened: {e}", RNS.LOG_DEBUG)
        finally:
            self.detached = True

    def radio_status(self):
        if self.online:
            return "online"
        if self.serial is not None and self.serial.is_open:
            return "configuring"
        return "connecting"

    def radio_stats(self):
        """(battery percent, long-window airtime percent) as last reported by the radio.

        Each value is -1 until the radio has reported it: boards without a battery
        gauge never send one, and airtime only arrives with the periodic channel
        statistics.
        """
        if not self.online:
            return -1, -1.0
        battery = -1
        if self.r_battery_state != RNodeInterface.BATTERY_STATE_UNKNOWN:
            battery = int(self.r_battery_percent)
        # r_current_rssi is set by the same frame that carries the airtime figures.
        airtime = float(self.r_airtime_long) if self.r_current_rssi is not None else -1.0
        return battery, airtime

    def __str__(self):
        return f"MeshmoRNodeInterface[{self.name}]"
