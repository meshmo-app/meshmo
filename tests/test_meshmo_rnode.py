"""RNode interface of the Android app: radio profile, echo validation, Kotlin stream, reconnection.

Needs rns 1.6.2 (no network, no Reticulum instance, no radio):
    <venv>/bin/python -m unittest tests/test_meshmo_rnode.py
"""
from pathlib import Path
import sys
import threading
import time
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/android/python"))

import RNS  # noqa: E402
import RNS.Interfaces.Android.RNodeInterface as upstream  # noqa: E402
import RNS.vendor.platformutils as platformutils  # noqa: E402
import meshmo_rnode as rnode  # noqa: E402

KISS = upstream.KISS
PROFILE = {"frequency": 869525000, "bandwidth": 250000, "txpower": 22, "spreadingfactor": 11,
           "codingrate": 5, "airtime_limit_long": 10.0, "airtime_limit_short": 25.0}
# Upstream waits whole seconds between the steps of a configuration.
TIME_SCALE = 50


def setUpModule():
    # The refusals tested here are logged as errors by Reticulum.
    patcher = mock.patch.object(RNS, "loglevel", RNS.LOG_NONE)
    patcher.start()
    unittest.addModuleCleanup(patcher.stop)


class Defaults:
    """Stands in for the Reticulum instance an interface asks for its default limits."""

    def __getattr__(self, name):
        return lambda: 0


def bare_interface(**attributes):
    """An interface that never opened a port, with the attributes one method needs."""
    radio = object.__new__(rnode.MeshmoRNodeInterface)
    radio.name = "test"
    for name, value in attributes.items():
        setattr(radio, name, value)
    return radio


class RadioProfile(unittest.TestCase):
    def test_power_must_stay_within_0_and_22_dbm(self):
        for power in (0, 14, 22):
            self.assertEqual(rnode.check_radio({**PROFILE, "txpower": power})["txpower"], power)
        for power in (23, 37, -1):
            with self.assertRaises(ValueError):
                rnode.check_radio({**PROFILE, "txpower": power})

    def test_profile_must_ask_for_the_required_limits(self):
        self.assertEqual(rnode.check_radio(PROFILE)["airtime_limit_long"], 10.0)
        for key, value in (("airtime_limit_long", 50.0), ("airtime_limit_short", 100.0)):
            with self.assertRaises(ValueError):
                rnode.check_radio({**PROFILE, key: value})

    def test_every_key_is_required(self):
        for key in rnode.RADIO_KEYS:
            with self.assertRaises(ValueError):
                rnode.check_radio({name: value for name, value in PROFILE.items() if name != key})

    def test_values_read_back_from_the_configuration_file_are_accepted(self):
        as_text = {key: str(value) for key, value in PROFILE.items()}
        self.assertEqual(rnode.check_radio(as_text), PROFILE)

    def test_config_section(self):
        self.assertEqual(rnode.config_section("Meshmo RNode", PROFILE), [
            "[[Meshmo RNode]]", "type = MeshmoRNodeInterface", "enabled = Yes", "force_ble = Yes",
            "frequency = 869525000", "bandwidth = 250000", "txpower = 22", "spreadingfactor = 11",
            "codingrate = 5", "airtime_limit_long = 10.0", "airtime_limit_short = 25.0"])
        with self.assertRaises(ValueError):
            rnode.config_section("Meshmo RNode", {**PROFILE, "txpower": 23})


class AirtimeLimits(unittest.TestCase):
    def test_both_echoes_are_required(self):
        self.assertTrue(rnode.airtime_limits_confirmed(10.0, 25.0))
        for long_limit, short_limit in ((None, 25.0), (10.0, None), (None, None), (100.0, 25.0),
                                        (10.0, 100.0), (25.0, 10.0), (9.99, 25.0)):
            self.assertFalse(rnode.airtime_limits_confirmed(long_limit, short_limit), (long_limit, short_limit))

    def test_validation_fails_closed_without_the_echoes(self):
        patcher = mock.patch.object(rnode.RNodeInterface, "validateRadioState", lambda self: True)
        patcher.start()
        self.addCleanup(patcher.stop)
        patcher = mock.patch.object(rnode, "AIRTIME_ECHO_WAIT_S", 0.1)
        patcher.start()
        self.addCleanup(patcher.stop)

        def interface(long_limit, short_limit):
            return bare_interface(txpower=22, r_txpower=22, r_lt_alock=long_limit, r_st_alock=short_limit)

        self.assertTrue(interface(10.0, 25.0).validateRadioState())
        self.assertFalse(interface(None, None).validateRadioState())
        self.assertFalse(interface(10.0, None).validateRadioState())
        self.assertFalse(interface(100.0, 25.0).validateRadioState())


class PowerEcho(unittest.TestCase):
    """Upstream's own validation runs here, without its fixed wait."""

    def setUp(self):
        patcher = mock.patch.object(upstream, "sleep", lambda seconds: None)
        patcher.start()
        self.addCleanup(patcher.stop)

    def interface(self, echoed_power):
        return bare_interface(frequency=869525000, r_frequency=869525000, bandwidth=250000, r_bandwidth=250000,
                              txpower=22, r_txpower=echoed_power, sf=11, r_sf=11, platform=None,
                              state=KISS.RADIO_STATE_ON, r_state=KISS.RADIO_STATE_ON,
                              r_lt_alock=10.0, r_st_alock=25.0)

    def test_same_power_is_accepted(self):
        radio = self.interface(22)
        self.assertTrue(radio.validateRadioState())
        self.assertEqual(radio.txpower, 22)

    def test_weaker_board_is_accepted_at_its_own_power(self):
        radio = self.interface(17)
        self.assertTrue(radio.validateRadioState())
        self.assertEqual(radio.txpower, 17)

    def test_higher_power_is_refused(self):
        radio = self.interface(23)
        self.assertFalse(radio.validateRadioState())
        self.assertEqual(radio.txpower, 22)


class StaleReadings(unittest.TestCase):
    def test_a_new_configuration_forgets_the_previous_radio(self):
        radio = bare_interface(online=True, r_battery_state=upstream.RNodeInterface.BATTERY_STATE_CHARGING,
                               r_battery_percent=82, r_current_rssi=-90, r_airtime_long=3.4,
                               r_lt_alock=10.0, r_st_alock=25.0)
        self.assertEqual(radio.radio_stats(), (82, 3.4))
        radio.resetRadioState()
        self.assertEqual(radio.radio_stats(), (-1, -1.0))
        self.assertEqual((radio.r_lt_alock, radio.r_st_alock), (None, None))

    def test_nothing_is_shown_offline(self):
        radio = bare_interface(online=False, r_battery_state=upstream.RNodeInterface.BATTERY_STATE_CHARGING,
                               r_battery_percent=82, r_current_rssi=-90, r_airtime_long=3.4)
        self.assertEqual(radio.radio_stats(), (-1, -1.0))


class Link:
    """Stands in for the Kotlin stream."""

    def __init__(self, connected=True, incoming=None, accepts=None):
        self.connected = connected
        self.incoming = incoming
        self.accepts = accepts
        self.written = []
        self.closed = 0

    def isConnected(self):
        if self.connected is None:
            raise RuntimeError("link is gone")
        return self.connected

    def read(self):
        return self.incoming

    def write(self, data):
        self.written.append(data)
        return len(data) if self.accepts is None else self.accepts

    def close(self):
        self.closed += 1
        raise RuntimeError("already closed")


class Stream(unittest.TestCase):
    def test_connected_stream_passes_bytes_both_ways(self):
        link = Link(incoming=bytearray(b"\xc0\x08\x46\xc0"))
        stream = rnode.KotlinStream(link)
        self.assertTrue(stream.is_open)
        self.assertEqual(stream.read(), b"\xc0\x08\x46\xc0")
        self.assertIsInstance(stream.read(), bytes)
        self.assertEqual(stream.write(bytearray(b"abc")), 3)
        self.assertEqual(link.written, [b"abc"])

    def test_nothing_read_is_empty_bytes(self):
        self.assertEqual(rnode.KotlinStream(Link(incoming=None)).read(), b"")

    def test_rejected_write_does_not_look_complete(self):
        self.assertEqual(rnode.KotlinStream(Link(accepts=-1)).write(b"abc"), -1)

    def test_disconnected_stream_reads_and_writes_nothing(self):
        link = Link(connected=False)
        stream = rnode.KotlinStream(link)
        self.assertFalse(stream.is_open)
        with self.assertRaises(IOError):
            stream.read()
        self.assertEqual(stream.write(b"abc"), 0)
        self.assertEqual(link.written, [])

    def test_failing_link_counts_as_disconnected_and_closes_quietly(self):
        link = Link(connected=None)
        stream = rnode.KotlinStream(link)
        self.assertFalse(stream.connected)
        stream.cleanup()
        self.assertEqual(link.closed, 1)


class FastTime:
    """The time module with every wait cut short."""
    time = staticmethod(time.time)

    @staticmethod
    def sleep(seconds):
        time.sleep(seconds / TIME_SCALE)


class Radio:
    """Stands in for MeshmoRNodeLink with an RNode behind it: answers detection, echoes every setting."""

    def __init__(self):
        self.lock = threading.Lock()
        self.available = False
        self.connected = False
        self.incoming = b""
        self.opens = 0

    def open(self, timeout_ms):
        self.opens += 1
        if self.available:
            self.connected = True
        return self.connected

    def isConnected(self):
        return self.connected

    def read(self):
        with self.lock:
            data, self.incoming = self.incoming, b""
        return data

    def close(self):
        self.connected = False

    def write(self, data):
        answers = {KISS.CMD_DETECT: bytes([KISS.DETECT_RESP]), KISS.CMD_FW_VERSION: bytes([1, 80]),
                   KISS.CMD_PLATFORM: bytes([KISS.PLATFORM_NRF52]), KISS.CMD_MCU: bytes([0x71])}
        echoed = (KISS.CMD_FREQUENCY, KISS.CMD_BANDWIDTH, KISS.CMD_TXPOWER, KISS.CMD_SF, KISS.CMD_CR,
                  KISS.CMD_ST_ALOCK, KISS.CMD_LT_ALOCK, KISS.CMD_RADIO_STATE)
        with self.lock:
            for command in filter(None, bytes(data).split(bytes([KISS.FEND]))):
                if command[0] in answers:
                    self.incoming += bytes([KISS.FEND, command[0]]) + answers[command[0]] + bytes([KISS.FEND])
                elif command[0] in echoed:
                    self.incoming += bytes([KISS.FEND]) + command + bytes([KISS.FEND])
        return len(data)


class Reconnection(unittest.TestCase):
    """The whole interface against a radio, with upstream's configuration and read loop."""

    def setUp(self):
        for target, name, value in ((platformutils, "is_android", lambda: True),
                                    (RNS.Reticulum, "get_instance", staticmethod(Defaults)),
                                    (upstream, "time", FastTime), (upstream, "sleep", FastTime.sleep),
                                    (rnode, "time", FastTime), (rnode, "RECONNECT_MIN_S", 0.05)):
            patcher = mock.patch.object(target, name, value)
            patcher.start()
            self.addCleanup(patcher.stop)
        self.radio = Radio()
        rnode.attach_stream(self.radio)
        self.addCleanup(rnode.attach_stream, None)
        configuration = {"name": "test", "force_ble": "Yes", **{key: str(value) for key, value in PROFILE.items()}}
        # The radio is out of reach: the interface is built offline and keeps trying.
        self.interface = rnode.MeshmoRNodeInterface(RNS.Transport, configuration)
        self.addCleanup(self.interface.detach)

    def wait_for(self, condition, seconds=10):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            if condition():
                return True
            time.sleep(0.01)
        return False

    def appear(self):
        self.radio.available = True
        rnode.attach_stream(self.radio)

    def test_radio_that_appears_later_comes_online(self):
        self.assertFalse(self.interface.online)
        self.assertEqual(self.interface.radio_status(), "connecting")
        self.appear()
        self.assertTrue(self.wait_for(lambda: self.interface.online))
        self.assertEqual(self.interface.radio_status(), "online")
        self.assertTrue(self.radio.connected)

    def test_link_lost_during_validation_is_not_left_online(self):
        validate = upstream.RNodeInterface.validateRadioState
        drops = []

        def validate_then_drop(interface):
            valid = validate(interface)
            # Bluetooth drops once, after the radio echoed everything and before it counts as online.
            if valid and not drops:
                drops.append(self.radio.opens)
                self.radio.close()
            return valid

        patcher = mock.patch.object(upstream.RNodeInterface, "validateRadioState", validate_then_drop)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.appear()
        self.assertTrue(self.wait_for(lambda: drops))
        # The interface notices, opens the link again and only then is online.
        self.assertTrue(self.wait_for(lambda: self.interface.online and self.radio.connected))
        self.assertGreater(self.radio.opens, drops[0])
        self.assertEqual(self.interface.radio_status(), "online")


if __name__ == "__main__":
    unittest.main()
