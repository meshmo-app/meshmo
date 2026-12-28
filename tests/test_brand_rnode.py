"""RNode interface of the iOS app: KISS framing, radio configuration, flow control, statistics.

Needs rns 1.6.2 (no network, no Reticulum instance, no radio):
    <venv>/bin/python -m unittest tests/test_brand_rnode.py
"""
from pathlib import Path
import sys
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/ios-python"))

import RNS  # noqa: E402
import brand_rnode as rnode  # noqa: E402

SETTING_COMMANDS = (rnode.CMD_FREQUENCY, rnode.CMD_BANDWIDTH, rnode.CMD_TXPOWER, rnode.CMD_SF, rnode.CMD_CR,
                    rnode.CMD_ST_ALOCK, rnode.CMD_LT_ALOCK, rnode.CMD_RADIO_STATE)
DETECTED = rnode.frame(rnode.CMD_DETECT, bytes([rnode.DETECT_RESP]))


def setUpModule():
    # The refusals tested here are logged as errors by Reticulum.
    patcher = mock.patch.object(RNS, "loglevel", RNS.LOG_NONE)
    patcher.start()
    unittest.addModuleCleanup(patcher.stop)


class Defaults:
    """Stands in for the Reticulum instance an interface asks for its default limits."""

    def __getattr__(self, name):
        return lambda: 0


class Antenna:
    """An interface with what it wrote and reported, and the echoes a real antenna sends."""

    def __init__(self, test, settings=None):
        patcher = mock.patch.object(RNS.Reticulum, "get_instance", staticmethod(Defaults))
        patcher.start()
        test.addCleanup(patcher.stop)
        self.written = []
        self.states = []
        self.stats = []
        self.interface = rnode.RNodeBLEInterface(self.written.append, lambda state, detail: self.states.append(state),
                                                 settings, on_stats=lambda *figures: self.stats.append(figures))

    def echo(self, skip=(), **changed):
        """Confirms the settings as written, except the commands in skip; changed replaces a value."""
        settings = {**self.interface.settings, **changed}
        for data in rnode.configuration_frames(settings)[1:]:
            if data[1] not in skip:
                self.interface.receive(data)

    def bring_online(self):
        self.interface.link_up()
        self.interface.receive(DETECTED)
        self.echo()
        self.written.clear()


class Framing(unittest.TestCase):
    def test_it_is_a_channel_shared_by_the_antennas_in_range(self):
        # Without it Reticulum stops repeating an announce as soon as another antenna does.
        self.assertTrue(Antenna(self).interface.shared_medium)

    def test_every_byte_value_survives_one_byte_at_a_time(self):
        payload = bytes(range(256)) * 2
        data = rnode.frame(rnode.CMD_DATA, payload)
        self.assertEqual(data.count(bytes([rnode.FEND])), 2)
        decoder = rnode.KISSDecoder()
        frames = [found for byte in data for found in decoder.feed(bytes([byte]))]
        self.assertEqual(frames, [(rnode.CMD_DATA, payload)])

    def test_escapes(self):
        self.assertEqual(rnode.escape(bytes([0xC0, 0xDB, 0x41])), bytes([0xDB, 0xDC, 0xDB, 0xDD, 0x41]))
        self.assertEqual(rnode.frame(rnode.CMD_DETECT, bytes([rnode.DETECT_REQ])), bytes([0xC0, 0x08, 0x73, 0xC0]))

    def test_frames_are_found_whatever_the_chunking(self):
        first, second = rnode.frame(rnode.CMD_DATA, b"\xc0one\xdb"), rnode.frame(rnode.CMD_READY, b"\x01")
        stream = first + second
        for cut in range(len(stream) + 1):
            decoder = rnode.KISSDecoder()
            frames = decoder.feed(stream[:cut]) + decoder.feed(stream[cut:])
            self.assertEqual(frames, [(rnode.CMD_DATA, b"\xc0one\xdb"), (rnode.CMD_READY, b"\x01")], cut)

    def test_noise_and_empty_frames_give_nothing(self):
        decoder = rnode.KISSDecoder()
        self.assertEqual(decoder.feed(b"noise before any frame"), [])
        self.assertEqual(decoder.feed(bytes([0xC0, 0xC0, 0xC0])), [])
        self.assertEqual(decoder.feed(rnode.frame(rnode.CMD_DATA, b"ok")), [(rnode.CMD_DATA, b"ok")])

    def test_invalid_escape_drops_the_frame_only(self):
        decoder = rnode.KISSDecoder()
        self.assertEqual(decoder.feed(bytes([0xC0, 0x00, 0xDB, 0x41, 0x42, 0xC0])), [])
        self.assertEqual(decoder.feed(rnode.frame(rnode.CMD_DATA, b"ok")), [(rnode.CMD_DATA, b"ok")])

    def test_frame_ending_inside_an_escape_is_dropped(self):
        decoder = rnode.KISSDecoder()
        self.assertEqual(decoder.feed(bytes([0xC0, 0x00, 0x41, 0xDB, 0xC0])), [])
        # The closing FEND also opens the next frame.
        self.assertEqual(decoder.feed(bytes([0x00, 0x42, 0xC0])), [(rnode.CMD_DATA, b"B")])

    def test_frame_after_a_truncated_one_is_intact(self):
        decoder = rnode.KISSDecoder()
        frames = decoder.feed(bytes([0xC0, 0x00, 0xAA, 0xBB]) + rnode.frame(rnode.CMD_DATA, b"ok"))
        self.assertEqual(frames[-1], (rnode.CMD_DATA, b"ok"))

    def test_oversize_frame_is_dropped_and_the_next_one_kept(self):
        decoder = rnode.KISSDecoder()
        longest = bytes(rnode.MAX_FRAME_LENGTH - 1)
        frames = decoder.feed(rnode.frame(rnode.CMD_DATA, bytes(rnode.MAX_FRAME_LENGTH)) + rnode.frame(rnode.CMD_DATA, longest))
        self.assertEqual(frames, [(rnode.CMD_DATA, longest)])


class Configuration(unittest.TestCase):
    def test_european_settings_byte_for_byte(self):
        frames = rnode.configuration_frames(rnode.radio_settings())
        self.assertEqual([data.hex() for data in frames], [
            "c00873c0",          # detect
            "c00133d3e608c0",    # 869.525 MHz
            "c0020003d090c0",    # 250 kHz
            "c00316c0",          # 22 dBm
            "c0040bc0",          # SF 11
            "c00505c0",          # CR 4/5
            "c00b09c4c0",        # short-term airtime limit 25 %
            "c00c03e8c0",        # long-term airtime limit 10 %
            "c00601c0",          # radio on
        ])

    def test_only_a_lower_power_may_be_requested(self):
        self.assertEqual(rnode.radio_settings(), rnode.EUROPE_SETTINGS)
        self.assertEqual(rnode.radio_settings({}), rnode.EUROPE_SETTINGS)
        for requested, used in ((28, 22), (23, 22), (22, 22), (14, 14), (0, 0), (-5, 0)):
            self.assertEqual(rnode.radio_settings({"tx_power": requested})["tx_power"], used, requested)
        # Nothing else can be asked for.
        asked = rnode.radio_settings({"frequency": 433_000_000, "airtime_limit_long": 100.0, "tx_power": 10})
        self.assertEqual(asked, {**rnode.EUROPE_SETTINGS, "tx_power": 10})

    def test_airtime_limits_travel_as_hundredths_of_a_percent(self):
        self.assertEqual(rnode.airtime_lock(10.0), 1000)
        self.assertEqual(rnode.airtime_lock(25.0), 2500)


class ComingOnline(unittest.TestCase):
    def test_link_up_writes_the_configuration_and_every_echo_brings_it_online(self):
        antenna = Antenna(self)
        antenna.interface.link_up()
        self.assertEqual(antenna.written, rnode.configuration_frames(rnode.radio_settings()))
        antenna.interface.receive(DETECTED)
        antenna.echo()
        self.assertEqual(antenna.states, ["configuring", "online"])
        self.assertTrue(antenna.interface.online)

    def test_each_missing_echo_keeps_it_offline(self):
        for missing in SETTING_COMMANDS:
            antenna = Antenna(self)
            antenna.interface.link_up()
            antenna.interface.receive(DETECTED)
            antenna.echo(skip={missing})
            self.assertFalse(antenna.interface.online, missing)
            antenna.echo()
            self.assertTrue(antenna.interface.online, missing)

    def test_undetected_antenna_stays_offline(self):
        antenna = Antenna(self)
        antenna.interface.link_up()
        antenna.echo()
        self.assertFalse(antenna.interface.online)
        antenna.interface.receive(DETECTED)
        self.assertTrue(antenna.interface.online)

    def test_frequency_may_drift_by_100_hz_only(self):
        frequency = rnode.EUROPE_SETTINGS["frequency"]
        for drift, online in ((-101, False), (-100, True), (99, True), (100, True), (101, False)):
            antenna = Antenna(self)
            antenna.interface.link_up()
            antenna.interface.receive(DETECTED)
            antenna.echo(frequency=frequency + drift)
            self.assertEqual(antenna.interface.online, online, drift)

    def test_another_airtime_limit_or_power_keeps_it_offline(self):
        for changed in ({"airtime_limit_long": 100.0}, {"airtime_limit_short": 100.0}, {"tx_power": 23},
                        {"bandwidth": 125_000}, {"spreading_factor": 12}, {"coding_rate": 8}):
            antenna = Antenna(self)
            antenna.interface.link_up()
            antenna.interface.receive(DETECTED)
            antenna.echo(**changed)
            self.assertFalse(antenna.interface.online, changed)

    def test_a_weaker_board_comes_online_at_its_own_power(self):
        antenna = Antenna(self)
        antenna.interface.link_up()
        antenna.interface.receive(DETECTED)
        antenna.echo(tx_power=17)
        self.assertTrue(antenna.interface.online)

    def test_echoes_without_a_link_do_nothing(self):
        antenna = Antenna(self)
        antenna.interface.receive(DETECTED)
        antenna.echo()
        self.assertFalse(antenna.interface.online)
        self.assertEqual(antenna.states, [])

    def test_link_down_takes_it_offline_and_a_new_link_starts_over(self):
        antenna = Antenna(self)
        antenna.bring_online()
        antenna.interface.link_down()
        self.assertFalse(antenna.interface.online)
        antenna.interface.link_up()
        # Echoes of the previous link do not count.
        self.assertFalse(antenna.interface.online)
        self.assertEqual(antenna.states, ["configuring", "online", "disconnected", "configuring"])


class Errors(unittest.TestCase):
    """The retry timers are caught and run by hand."""

    def setUp(self):
        self.timers = []

        def timer(delay, function, args=()):
            self.timers.append((delay, lambda: function(*args)))
            return mock.Mock()

        patcher = mock.patch.object(rnode.threading, "Timer", timer)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.antenna = Antenna(self)
        self.antenna.bring_online()
        self.antenna.states.clear()

    def error(self, code):
        self.antenna.interface.receive(rnode.frame(rnode.CMD_ERROR, bytes([code])))

    def test_a_passing_error_changes_nothing(self):
        for code in (0x03, 0x04, 0x05, 0x06):
            self.error(code)
        self.assertTrue(self.antenna.interface.online)
        self.assertEqual((self.antenna.states, self.timers), ([], []))

    def test_a_real_error_goes_offline_then_configures_again(self):
        self.error(0x02)
        self.error(0x02)
        self.assertFalse(self.antenna.interface.online)
        self.assertEqual(self.antenna.states, ["error"])
        self.assertEqual([delay for delay, _ in self.timers], [rnode.FIRST_RETRY_DELAY], "one retry at a time")
        self.timers[0][1]()
        self.antenna.interface.receive(DETECTED)
        self.antenna.echo()
        self.assertEqual(self.antenna.states, ["error", "configuring", "online"])

    def test_the_wait_grows_and_starts_over_once_online(self):
        for _ in range(6):
            self.error(0x02)
            self.timers[-1][1]()
        self.assertEqual([delay for delay, _ in self.timers], [5, 10, 20, 40, 60, 60])
        self.antenna.interface.receive(DETECTED)
        self.antenna.echo()
        self.error(0x02)
        self.assertEqual(self.timers[-1][0], rnode.FIRST_RETRY_DELAY)

    def test_no_retry_on_a_lost_or_newer_link(self):
        self.error(0x02)
        self.antenna.interface.link_down()
        self.antenna.states.clear()
        self.timers[0][1]()
        self.assertEqual(self.antenna.states, [])
        self.antenna.interface.link_up()
        self.antenna.states.clear()
        self.timers[0][1]()
        self.assertEqual(self.antenna.states, [])


class Inbound(unittest.TestCase):
    def test_reticulum_can_measure_packets_against_the_hardware_mtu(self):
        self.assertEqual(Antenna(self).interface.HW_MTU, 508)

    def test_data_frame_reaches_reticulum(self):
        antenna = Antenna(self)
        antenna.bring_online()
        # What Reticulum sets when it adds the interface.
        antenna.interface.ifac_size = antenna.interface.DEFAULT_IFAC_SIZE
        room = RNS.Destination(None, RNS.Destination.OUT, RNS.Destination.PLAIN, "meshmo", "room", "v1")
        packet = RNS.Packet(room, b"hello")
        packet.pack()
        received = []
        # Reticulum's own inbound checks run; only its global state and the last step are replaced.
        with mock.patch.object(RNS.Transport, "ready", True), \
                mock.patch.object(RNS.Transport, "identity", object()), \
                mock.patch.object(RNS.Transport, "packet_filter", staticmethod(lambda packet: True)), \
                mock.patch.object(RNS.Transport, "USE_INBOUND_QUEUE", False), \
                mock.patch.object(RNS.Transport, "_inbound", staticmethod(received.append)):
            antenna.interface.receive(rnode.frame(rnode.CMD_DATA, packet.raw))
        self.assertEqual([(found.raw, found.receiving_interface) for found in received],
                         [(packet.raw, antenna.interface)])

    def test_data_is_ignored_while_offline(self):
        antenna = Antenna(self)
        with mock.patch.object(RNS.Transport, "inbound", staticmethod(self.fail)):
            antenna.interface.receive(rnode.frame(rnode.CMD_DATA, b"early"))


class FlowControl(unittest.TestCase):
    def test_one_packet_at_a_time(self):
        antenna = Antenna(self)
        antenna.bring_online()
        antenna.interface.process_outgoing(b"first")
        antenna.interface.process_outgoing(b"second")
        antenna.interface.process_outgoing(b"third")
        self.assertEqual(antenna.written, [rnode.frame(rnode.CMD_DATA, b"first")])
        antenna.interface.receive(rnode.frame(rnode.CMD_READY, b"\x01"))
        self.assertEqual(antenna.written[1:], [rnode.frame(rnode.CMD_DATA, b"second")])
        antenna.interface.receive(rnode.frame(rnode.CMD_READY, b"\x01"))
        antenna.interface.receive(rnode.frame(rnode.CMD_READY, b"\x01"))
        self.assertEqual(antenna.written[2:], [rnode.frame(rnode.CMD_DATA, b"third")])
        # Nothing waits any more: the next packet leaves at once.
        antenna.interface.process_outgoing(b"fourth")
        self.assertEqual(len(antenna.written), 4)

    def test_queue_is_bounded(self):
        antenna = Antenna(self)
        antenna.bring_online()
        for number in range(rnode.QUEUE_LIMIT + 10):
            antenna.interface.process_outgoing(bytes([number]))
        self.assertEqual(len(antenna.written), 1)
        self.assertEqual(len(antenna.interface.queue), rnode.QUEUE_LIMIT)

    def test_silent_antenna_does_not_block_forever(self):
        antenna = Antenna(self)
        antenna.bring_online()
        with mock.patch.object(rnode, "READY_TIMEOUT", 0):
            antenna.interface.process_outgoing(b"first")
            antenna.interface.process_outgoing(b"second")
        self.assertEqual(len(antenna.written), 2)

    def test_nothing_is_written_offline_and_a_lost_link_empties_the_queue(self):
        antenna = Antenna(self)
        antenna.interface.process_outgoing(b"offline")
        self.assertEqual(antenna.written, [])
        antenna.bring_online()
        antenna.interface.process_outgoing(b"first")
        antenna.interface.process_outgoing(b"queued")
        antenna.interface.link_down()
        self.assertEqual(antenna.interface.queue, [])
        self.assertTrue(antenna.interface.ready)


class Statistics(unittest.TestCase):
    BATTERY_82 = rnode.frame(rnode.CMD_STAT_BAT, bytes([0x03, 82]))
    AIRTIME_3_4 = rnode.frame(rnode.CMD_STAT_CHTM, bytes([0x00, 0x10, 0x01, 0x54, 0, 0, 0, 0, 0x50, 0x40, 0xFF]))

    def test_battery_and_long_window_airtime(self):
        antenna = Antenna(self)
        antenna.bring_online()
        antenna.interface.receive(self.BATTERY_82)
        antenna.interface.receive(self.AIRTIME_3_4)
        # The same figures again are not reported twice.
        antenna.interface.receive(self.AIRTIME_3_4)
        self.assertEqual(antenna.stats, [(82, -1.0), (82, 3.4)])

    def test_unknown_battery_state_and_excessive_charge(self):
        antenna = Antenna(self)
        antenna.bring_online()
        antenna.interface.receive(rnode.frame(rnode.CMD_STAT_BAT, bytes([0x01, 250])))
        antenna.interface.receive(rnode.frame(rnode.CMD_STAT_BAT, bytes([rnode.BATTERY_STATE_UNKNOWN, 0])))
        self.assertEqual(antenna.stats, [(100, -1.0), (-1, -1.0)])

    def test_figures_heard_while_configuring_show_once_online(self):
        antenna = Antenna(self)
        antenna.interface.link_up()
        antenna.interface.receive(self.BATTERY_82)
        self.assertEqual(antenna.stats, [])
        antenna.interface.receive(DETECTED)
        antenna.echo()
        self.assertEqual(antenna.stats, [(82, -1.0)])

    def test_a_new_link_forgets_the_previous_figures(self):
        antenna = Antenna(self)
        antenna.bring_online()
        antenna.interface.receive(self.BATTERY_82)
        antenna.interface.link_down()
        antenna.interface.link_up()
        self.assertEqual(antenna.interface.stats, rnode.NO_STATS)

    def test_malformed_figures_are_ignored(self):
        antenna = Antenna(self)
        antenna.bring_online()
        antenna.interface.receive(rnode.frame(rnode.CMD_STAT_BAT, bytes([0x03])))
        antenna.interface.receive(rnode.frame(rnode.CMD_STAT_CHTM, bytes(10)))
        self.assertEqual(antenna.stats, [])


class Detaching(unittest.TestCase):
    def test_detach_switches_the_radio_off(self):
        antenna = Antenna(self)
        antenna.bring_online()
        antenna.interface.detach()
        self.assertEqual(antenna.written, [bytes([0xC0, 0x06, 0x00, 0xC0])])
        self.assertFalse(antenna.interface.online)


if __name__ == "__main__":
    unittest.main()
