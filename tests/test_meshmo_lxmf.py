"""LXMF address exchange v2 and private message rules (docs/LXMF-ADDRESS-EXCHANGE.md).

Needs rns 1.6.2 and lxmf 1.3.2 (no network, no Reticulum instance):
    <venv>/bin/python -m unittest tests/test_meshmo_lxmf.py
"""
from pathlib import Path
import sys
import threading
from types import SimpleNamespace
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/android/python"))

import LXMF  # noqa: E402
import RNS  # noqa: E402
import meshmo_lxmf as lxmf  # noqa: E402

# Shared vector, also in docs/LXMF-ADDRESS-EXCHANGE.md and in the Kotlin tests.
VECTOR_PRIVATE_KEY = bytes(range(64))
VECTOR_PUBLIC_KEY = (
    "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f"
    "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
)
VECTOR_ADDRESS = "fae321c442e3c9bdcd7a3e79d850e03c"
VECTOR_SENDER_NOISE = bytes(range(0x40, 0x60))
VECTOR_RECIPIENT_NOISE = bytes(range(0x60, 0x80))
VECTOR_SIGNATURE = (
    "4270f5382eb79127559ca217473dbb4e271470a42e02c9faceb0bfb594712af4"
    "00db84ecc432f5a148a4fb87717992951336331e3117bf7658d02c39e7e31008"
)
VECTOR_PAYLOAD = "fa02" + VECTOR_ADDRESS + VECTOR_PUBLIC_KEY + VECTOR_SIGNATURE


class Maintenance(unittest.TestCase):
    def setUp(self):
        peer = self.peer = lxmf.Peer.__new__(lxmf.Peer)
        peer.relay = mock.Mock()
        peer.mailbox = mock.Mock()
        peer.callback = mock.Mock()
        peer.announce = mock.Mock()
        peer.announce_interval = 10
        peer.stamp_ready = lambda: True
        peer.radio_status = mock.Mock(return_value="online")
        peer.radio_stats = mock.Mock(return_value=(75, 0.1))
        peer._status = peer._stats = None
        peer.stopped = mock.Mock()
        peer.stopped.is_set.side_effect = [False, False, False, True]

    def run_ticks(self):
        with mock.patch.object(lxmf.time, "monotonic", side_effect=[0, 1, 31]), mock.patch.object(RNS, "log") as log:
            self.peer._run()
        self.assertEqual(self.peer.stopped.wait.call_count, 3)
        self.assertEqual(self.peer.announce.call_count, 2)
        self.assertEqual(self.peer.relay.prune.call_count, 2)
        self.assertEqual(self.peer.mailbox.tick.call_count, 2)
        log.assert_called_once()

    def test_prune_failure_respects_schedule_and_keeps_announcing(self):
        self.peer.relay.prune.side_effect = [OSError("interrupted"), None]
        self.run_ticks()
        self.peer.callback.status.assert_called_once_with(True, "online")

    def test_a_failed_visit_to_the_mailbox_does_not_stop_updates(self):
        self.peer.mailbox.tick.side_effect = [OSError("no link"), None]
        self.run_ticks()
        self.peer.callback.status.assert_called_once_with(True, "online")

    def test_lost_radio_during_status_read_does_not_skip_stats(self):
        self.peer.radio_status.side_effect = [OSError("disconnected"), "online", "online"]
        self.run_ticks()
        self.assertEqual(self.peer.radio_stats.call_count, 3)
        self.peer.callback.status.assert_called_once_with(True, "online")

    def test_lost_radio_during_stats_read_does_not_stop_updates(self):
        self.peer.radio_stats.side_effect = [OSError("disconnected"), (75, 0.1), (75, 0.1)]
        self.run_ticks()
        self.peer.callback.radioStats.assert_called_once_with(75, 0.1)

    def test_failed_status_delivery_does_not_hide_unchanged_status(self):
        self.peer.callback.status.side_effect = [RuntimeError("busy"), None]
        self.run_ticks()
        self.assertEqual(self.peer.callback.status.call_args_list, [mock.call(True, "online")] * 2)
        self.peer.callback.radioStats.assert_called_once_with(75, 0.1)

    def test_failed_stats_delivery_does_not_hide_unchanged_stats(self):
        self.peer.callback.radioStats.side_effect = [RuntimeError("busy"), None]
        self.run_ticks()
        self.assertEqual(self.peer.callback.radioStats.call_args_list, [mock.call(75, 0.1)] * 2)
        self.peer.callback.status.assert_called_once_with(True, "online")


class ExchangeV2(unittest.TestCase):
    def setUp(self):
        self.identity = RNS.Identity.from_bytes(VECTOR_PRIVATE_KEY)

    def test_shared_vector_is_reproduced_byte_for_byte(self):
        payload = lxmf.sign_exchange(self.identity, VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE)
        self.assertEqual(len(payload), 146)
        self.assertEqual(lxmf.EXCHANGE_LENGTH, 146)
        self.assertEqual(payload.hex(), VECTOR_PAYLOAD)

    def test_shared_vector_verifies(self):
        checked = lxmf.exchange_verify(bytes.fromhex(VECTOR_PAYLOAD), VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE)
        self.assertEqual(checked, (bytes.fromhex(VECTOR_ADDRESS), bytes.fromhex(VECTOR_PUBLIC_KEY)))

    def test_another_session_key_is_refused(self):
        payload = bytes.fromhex(VECTOR_PAYLOAD)
        other = bytes(32)
        # Copied by another phone: the session that decrypts it has another remote static key.
        self.assertIsNone(lxmf.exchange_verify(payload, other, VECTOR_RECIPIENT_NOISE))
        # Sent to someone else.
        self.assertIsNone(lxmf.exchange_verify(payload, VECTOR_SENDER_NOISE, other))
        # Keys swapped.
        self.assertIsNone(lxmf.exchange_verify(payload, VECTOR_RECIPIENT_NOISE, VECTOR_SENDER_NOISE))

    def test_tampering_and_other_formats_are_refused(self):
        payload = bytes.fromhex(VECTOR_PAYLOAD)
        for position in range(len(payload)):
            tampered = bytearray(payload)
            tampered[position] ^= 1
            self.assertIsNone(lxmf.exchange_verify(bytes(tampered), VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE), position)
        self.assertIsNone(lxmf.exchange_verify(payload[:-1], VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE))
        self.assertIsNone(lxmf.exchange_verify(payload + b"\x00", VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE))
        # Version 1 (82 bytes, no signature) is ignored.
        v1 = b"\xfa\x01" + payload[2:82]
        self.assertIsNone(lxmf.exchange_verify(v1, VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE))
        self.assertIsNone(lxmf.exchange_verify(payload, VECTOR_SENDER_NOISE[:31], VECTOR_RECIPIENT_NOISE))

    def test_claiming_someone_elses_address_fails(self):
        # Mallory knows the victim's public key and address, but signs with her own key.
        mallory = RNS.Identity()
        signed = lxmf.exchange_signed_data(VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE, bytes.fromhex(VECTOR_ADDRESS))
        forged = bytes.fromhex("fa02" + VECTOR_ADDRESS + VECTOR_PUBLIC_KEY) + mallory.sign(signed)
        self.assertIsNone(lxmf.exchange_verify(forged, VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE))

    def test_fresh_identity_round_trip(self):
        identity = RNS.Identity()
        own, remote = RNS.Identity.get_random_hash() * 2, RNS.Identity.get_random_hash() * 2
        payload = lxmf.sign_exchange(identity, own, remote)
        checked = lxmf.exchange_verify(payload, own, remote)
        self.assertEqual(checked[0], RNS.Destination.hash(identity, "lxmf", "delivery"))
        self.assertEqual(checked[1], identity.get_public_key())


class ReceivedTime(unittest.TestCase):
    def test_future_dates_become_the_time_of_receipt(self):
        now = 1_800_000_000_000
        self.assertEqual(lxmf.received_time_ms(1_700_000_000.5, now), 1_700_000_000_500)
        self.assertEqual(lxmf.received_time_ms(1_900_000_000, now), now)
        for bad in (float("nan"), float("inf"), -1, 0, None, "x", 10 ** 400, 1e308):
            self.assertEqual(lxmf.received_time_ms(bad, now), now, bad)


class AnnounceBeforeMessage(unittest.TestCase):
    def test_a_recent_announce_is_not_repeated(self):
        self.assertTrue(lxmf.announce_is_due(None, 10.0), "Never announced yet")
        self.assertFalse(lxmf.announce_is_due(1000.0, 1000.0 + lxmf.RESEND_ANNOUNCE_AFTER_S - 1))
        self.assertTrue(lxmf.announce_is_due(1000.0, 1000.0 + lxmf.RESEND_ANNOUNCE_AFTER_S))


class DeliveryMethod(unittest.TestCase):
    """fits_one_packet must agree with LXMessage.pack, which picks the representation."""

    def test_rule_matches_lxmf_packing(self):
        sender, recipient = RNS.Identity(), RNS.Identity()
        source = RNS.Destination(sender, RNS.Destination.OUT, RNS.Destination.SINGLE, "lxmf", "delivery")
        target = RNS.Destination(recipient, RNS.Destination.OUT, RNS.Destination.SINGLE, "lxmf", "delivery")
        fields = lxmf.wire_fields("11111111-2222-3333-4444-555555555555")
        seen = set()
        for length in range(150, 320, 3):
            text = "a" * length
            message = LXMF.LXMessage(target, source, text, fields=fields, desired_method=LXMF.LXMessage.OPPORTUNISTIC)
            message.pack()
            single = message.method == LXMF.LXMessage.OPPORTUNISTIC
            self.assertEqual(lxmf.fits_one_packet(text, fields), single, length)
            seen.add(single)
        self.assertEqual(seen, {True, False})


class MessageId(unittest.TestCase):
    HASH = bytes(range(32))
    ID = "11111111-2222-3333-4444-555555555555"

    def message(self, fields):
        return SimpleNamespace(fields=fields, hash=self.HASH)

    def test_id_travels_in_the_meta_field_in_uppercase(self):
        self.assertEqual(lxmf.wire_fields(self.ID), {LXMF.FIELD_CUSTOM_META: {lxmf.META_KEY: self.ID}})
        self.assertEqual(lxmf.wire_fields("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
                         {LXMF.FIELD_CUSTOM_META: {lxmf.META_KEY: "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE"}})
        with self.assertRaises(ValueError):
            lxmf.wire_fields("not a uuid")

    def test_received_id_is_read_back(self):
        self.assertEqual(lxmf.received_id(self.message(lxmf.wire_fields(self.ID))), self.ID)
        lowercase = {LXMF.FIELD_CUSTOM_META: {lxmf.META_KEY: "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"}}
        self.assertEqual(lxmf.received_id(self.message(lowercase)), "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE")

    def test_anything_else_falls_back_to_the_message_hash(self):
        for fields in ({}, None, [], "text", 7, {LXMF.FIELD_CUSTOM_META: "text"},
                       {LXMF.FIELD_CUSTOM_META: {lxmf.META_KEY: 7}},
                       {LXMF.FIELD_CUSTOM_META: {lxmf.META_KEY: "z" * 36}},
                       {LXMF.FIELD_CUSTOM_META: {lxmf.META_KEY: self.ID[:-1]}}):
            self.assertEqual(lxmf.received_id(self.message(fields)), self.HASH.hex(), fields)


class Address(unittest.TestCase):
    def test_only_32_lowercase_hex_digits(self):
        self.assertTrue(lxmf.valid_address(VECTOR_ADDRESS))
        for address in (VECTOR_ADDRESS.upper(), VECTOR_ADDRESS[:-1], VECTOR_ADDRESS + "0", "g" * 32,
                        "aabbccdd aabbccdd aabbccdd aabbcc", "", None, bytes.fromhex(VECTOR_ADDRESS)):
            self.assertFalse(lxmf.valid_address(address), address)


class OutboundFlow(unittest.TestCase):
    """Exercise the worker with a local clock and no Reticulum instance."""
    address = bytes.fromhex(VECTOR_ADDRESS)
    message_id = "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE"

    def setUp(self):
        self.peer = lxmf.Peer.__new__(lxmf.Peer)
        self.peer.stopped = mock.Mock()
        self.peer.stopped.is_set.return_value = False
        self.peer.callback = mock.Mock()
        self.peer.callback.pending.return_value = True
        self.peer.stamp_ready = mock.Mock(return_value=True)
        self.peer.local = object()
        self.peer.router = mock.Mock()
        self.peer.mailbox = mock.Mock()
        self.peer.last_announce = 100
        self.now = 100
        self.clock = self.replace(lxmf, "time")
        self.clock.monotonic.side_effect = lambda: self.now
        self.clock.sleep.side_effect = self.advance
        self.recall = self.replace(RNS.Identity, "recall")
        self.transport = self.replace(RNS, "Transport")
        self.replace(RNS, "Destination")
        self.message = self.replace(LXMF, "LXMessage")

    def replace(self, module, name):
        patch = mock.patch.object(module, name)
        self.addCleanup(patch.stop)
        return patch.start()

    def advance(self, seconds):
        self.now += seconds

    def send(self):
        self.peer._resolve_and_send(self.address, "bonjour", self.message_id)

    def test_cancel_during_stamp_wait_does_not_report_failure(self):
        self.peer.stamp_ready.return_value = False
        self.peer.callback.pending.side_effect = [True, False]
        self.send()
        self.clock.sleep.assert_called_once_with(lxmf.STAMP_POLL_S)
        self.recall.assert_not_called()
        self.peer.callback.delivery.assert_not_called()
        self.peer.router.handle_outbound.assert_not_called()

    def test_stamp_timeout_reports_failure_without_requesting_a_path(self):
        self.peer.stamp_ready.return_value = False
        with mock.patch.object(lxmf, "STAMP_WAIT_S", 1):
            self.send()
        self.peer.callback.delivery.assert_called_once_with(self.message_id, False)
        self.recall.assert_not_called()
        self.peer.router.handle_outbound.assert_not_called()

    def test_unknown_identity_retries_at_increasing_intervals_then_times_out(self):
        self.recall.return_value = None
        requests = []
        self.transport.request_path.side_effect = lambda address: requests.append(self.now)
        with mock.patch.object(lxmf, "SEND_TIMEOUT_S", 16):
            self.send()
        self.assertEqual(requests, [100, 105, 115])
        self.peer.callback.delivery.assert_called_once_with(self.message_id, False)
        self.peer.router.handle_outbound.assert_not_called()

    def test_cancel_during_resolution_stops_requests_without_reporting_failure(self):
        self.recall.return_value = None
        self.peer.callback.pending.side_effect = [True, False]
        self.send()
        self.transport.request_path.assert_called_once_with(self.address)
        self.peer.callback.delivery.assert_not_called()
        self.peer.router.handle_outbound.assert_not_called()

    def test_delivery_method_after_resolution(self):
        for path, fits, expected in (
            (False, False, self.message.OPPORTUNISTIC),
            (True, True, self.message.OPPORTUNISTIC),
            (True, False, self.message.DIRECT),
        ):
            with self.subTest(path=path, fits=fits):
                self.recall.side_effect = [None, object()]
                self.transport.has_path.return_value = path
                self.peer.router.reset_mock()
                with mock.patch.object(lxmf, "fits_one_packet", return_value=fits) as check_size:
                    self.send()
                self.assertEqual(check_size.called, path)
                self.assertIs(self.message.call_args.kwargs["desired_method"], expected)
                self.peer.router.handle_outbound.assert_called_once_with(self.message.return_value)
                self.peer.callback.delivery.assert_not_called()

    def deposit(self, answer):
        """What Kotlin hears about a message the recipient did not answer."""
        def left(*message):
            if answer is not None:
                message[-1](answer)
            return answer is not None
        self.peer.mailbox.deposit.side_effect = left
        self.peer.callback.reset_mock()
        self.peer._deposit(object(), "bonjour", self.message_id)
        return self.peer.callback

    def test_a_message_nobody_answered_goes_to_the_mailbox(self):
        self.recall.return_value = object()
        self.transport.has_path.return_value = False
        done = threading.Event()
        self.peer.mailbox.deposit.side_effect = lambda *message: done.set() or True
        self.send()
        self.message.return_value.register_failed_callback.call_args.args[0](None)
        self.assertTrue(done.wait(5))
        self.assertEqual(self.peer.mailbox.deposit.call_args.args[2], "bonjour")
        self.peer.callback.delivery.assert_not_called()

    def test_what_becomes_of_a_message_nobody_answered(self):
        self.deposit(True).stored.assert_called_once_with(self.message_id)
        self.peer.callback.delivery.assert_not_called()
        for answer in (False, None):
            self.deposit(answer).delivery.assert_called_once_with(self.message_id, False)
            self.peer.callback.stored.assert_not_called()

    def test_a_message_that_arrived_another_way_is_not_left(self):
        self.peer.callback.pending.return_value = False
        self.peer._deposit(object(), "bonjour", self.message_id)
        self.peer.mailbox.deposit.assert_not_called()

    def test_other_people_heard_are_reported(self):
        self.peer.address = VECTOR_ADDRESS
        self.peer._heard(VECTOR_ADDRESS)
        self.peer.callback.reachable.assert_not_called()
        self.peer._heard("9" * 32)
        self.peer.callback.reachable.assert_called_once_with("9" * 32)


class Configuration(unittest.TestCase):
    RADIO = {"frequency": 869525000, "bandwidth": 250000, "txpower": 22, "spreadingfactor": 11,
             "codingrate": 5, "airtime_limit_long": 10.0, "airtime_limit_short": 25.0}

    def test_no_interface_and_no_transport_by_default(self):
        self.assertEqual(lxmf.build_config({}), (
            "[reticulum]\nshare_instance = No\nenable_transport = No\npanic_on_interface_error = No\n"
            "[stamps]\ndestination_value = 23.5\n[interfaces]\n"))

    def test_tcp_interface_exists_in_debug_builds_only(self):
        for options in ({"debug_tcp_port": 42424}, {"debug": False, "debug_tcp_port": 42424},
                        {"debug": "true", "debug_tcp_port": 42424}):
            with self.assertRaises(ValueError):
                lxmf.build_config(options)
        config = lxmf.build_config({"debug": True, "debug_tcp_port": 42424})
        self.assertIn("type = TCPServerInterface\nenabled = Yes\nlisten_ip = 127.0.0.1\nlisten_port = 42424\n", config)

    def test_debug_port_must_be_unprivileged(self):
        for port in (0, 80, 1023, 65536):
            with self.assertRaises(ValueError):
                lxmf.build_config({"debug": True, "debug_tcp_port": port})
        for port in (1024, 65535):
            self.assertIn(f"listen_port = {port}\n", lxmf.build_config({"debug": True, "debug_tcp_port": port}))

    def test_radio_profile_becomes_the_radio_interface(self):
        config = lxmf.build_config({"rnode": self.RADIO})
        self.assertIn("[[Meshmo RNode]]\ntype = MeshmoRNodeInterface\n", config)
        self.assertIn("txpower = 22\n", config)
        self.assertNotIn("TCPServerInterface", config)
        with self.assertRaises(ValueError):
            lxmf.build_config({"rnode": {**self.RADIO, "txpower": 23}})


class StoredIdentity(unittest.TestCase):
    def test_stored_key_gives_the_same_identity(self):
        identity = lxmf.load_identity(VECTOR_PRIVATE_KEY)
        self.assertEqual(identity.get_public_key().hex(), VECTOR_PUBLIC_KEY)
        self.assertEqual(RNS.Destination.hash(identity, "lxmf", "delivery").hex(), VECTOR_ADDRESS)

    def test_no_key_gives_a_new_identity(self):
        self.assertNotEqual(lxmf.load_identity(None).get_private_key(), lxmf.load_identity(None).get_private_key())

    def test_invalid_key_is_refused(self):
        # Reticulum logs the refusal as an error.
        with mock.patch.object(RNS, "loglevel", RNS.LOG_NONE), self.assertRaises(ValueError):
            lxmf.load_identity(b"short")


class ReceivedMessage(unittest.TestCase):
    """A sender who is not a contact can only be accepted with the key that signed the message."""

    def received(self, identity):
        calls = []
        peer = SimpleNamespace(stopped=SimpleNamespace(is_set=lambda: False),
                               callback=SimpleNamespace(received=lambda *values: calls.append(values)))
        message = SimpleNamespace(fields={}, hash=bytes(32), timestamp=1_700_000_000.5, content=b"hello",
                                  signature_validated=True, source_hash=bytes.fromhex(VECTOR_ADDRESS))
        with mock.patch.object(RNS.Identity, "recall", return_value=identity) as recall:
            lxmf.Peer._receive(peer, message)
        recall.assert_called_once_with(message.source_hash)
        return calls

    def test_the_sender_key_comes_with_the_message(self):
        identity = SimpleNamespace(get_public_key=lambda: bytes.fromhex(VECTOR_PUBLIC_KEY))
        self.assertEqual(self.received(identity), [(VECTOR_ADDRESS, "00" * 32, "hello", 1_700_000_000_500, VECTOR_PUBLIC_KEY)])

    def test_an_unknown_key_is_said(self):
        self.assertEqual(self.received(None)[0][-1], "")


if __name__ == "__main__":
    unittest.main()
