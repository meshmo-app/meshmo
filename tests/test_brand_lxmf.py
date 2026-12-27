"""LXMF bridge of the iOS app: received messages, the events the app waits for, and the address
exchange v2 checked by both apps' Python (docs/LXMF-ADDRESS-EXCHANGE.md).

Needs rns 1.6.2 and lxmf 1.3.2 (no network, no Reticulum instance):
    <venv>/bin/python -m unittest tests/test_brand_lxmf.py
"""
import ctypes
import json
import math
from pathlib import Path
import sys
import threading
import time
from types import SimpleNamespace
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/android/python"))
sys.path.insert(0, str(ROOT / "overlay/ios-python"))

import LXMF  # noqa: E402
import RNS  # noqa: E402
import brand_lxmf as ios  # noqa: E402
import meshmo_lxmf as android  # noqa: E402

# Shared vector, also in docs/LXMF-ADDRESS-EXCHANGE.md and in the Kotlin and Swift tests.
VECTOR_PUBLIC_KEY = bytes.fromhex(
    "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f"
    "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
)
VECTOR_ADDRESS = bytes.fromhex("fae321c442e3c9bdcd7a3e79d850e03c")
VECTOR_SENDER_NOISE = bytes(range(0x40, 0x60))
VECTOR_RECIPIENT_NOISE = bytes(range(0x60, 0x80))
VECTOR_SIGNATURE = bytes.fromhex(
    "4270f5382eb79127559ca217473dbb4e271470a42e02c9faceb0bfb594712af4"
    "00db84ecc432f5a148a4fb87717992951336331e3117bf7658d02c39e7e31008"
)
VECTOR_PAYLOAD = b"\xfa\x02" + VECTOR_ADDRESS + VECTOR_PUBLIC_KEY + VECTOR_SIGNATURE
MESSAGE_ID = "11111111-2222-3333-4444-555555555555"


def wait_for(condition, seconds=5):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if condition():
            return True
        time.sleep(0.01)
    return False


class ExchangeOnBothPlatforms(unittest.TestCase):
    """One exchange must get the same verdict from the Android and the iOS module."""

    def proof(self, signature=VECTOR_SIGNATURE, sender=VECTOR_SENDER_NOISE, recipient=VECTOR_RECIPIENT_NOISE):
        return {"signature": signature.hex(), "sender": sender.hex(), "recipient": recipient.hex()}

    def test_shared_vector_is_accepted_by_both(self):
        self.assertEqual(android.exchange_verify(VECTOR_PAYLOAD, VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE),
                         (VECTOR_ADDRESS, VECTOR_PUBLIC_KEY))
        self.assertTrue(ios.exchange_matches(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY))
        self.assertTrue(ios.binding_valid(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY, VECTOR_SIGNATURE,
                                          VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE))

    def test_exchange_signed_on_android_is_accepted_on_ios(self):
        identity = RNS.Identity()
        own, remote = RNS.Identity.get_random_hash() * 2, RNS.Identity.get_random_hash() * 2
        payload = android.sign_exchange(identity, own, remote)
        address, public_key, signature = payload[2:18], payload[18:82], payload[82:]
        self.assertTrue(ios.exchange_matches(address, public_key))
        self.assertTrue(ios.binding_valid(address, public_key, signature, own, remote))

    def test_both_refuse_another_session_and_a_changed_signature(self):
        other = bytes(32)
        changed = bytes([VECTOR_SIGNATURE[0] ^ 1]) + VECTOR_SIGNATURE[1:]
        for signature, sender, recipient in ((VECTOR_SIGNATURE, other, VECTOR_RECIPIENT_NOISE),
                                             (VECTOR_SIGNATURE, VECTOR_SENDER_NOISE, other),
                                             (VECTOR_SIGNATURE, VECTOR_RECIPIENT_NOISE, VECTOR_SENDER_NOISE),
                                             (changed, VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE),
                                             (VECTOR_SIGNATURE, VECTOR_SENDER_NOISE[:31], VECTOR_RECIPIENT_NOISE)):
            payload = b"\xfa\x02" + VECTOR_ADDRESS + VECTOR_PUBLIC_KEY + signature
            self.assertIsNone(android.exchange_verify(payload, sender, recipient))
            self.assertFalse(ios.binding_valid(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY, signature, sender, recipient))

    def test_both_refuse_an_address_that_is_not_the_keys(self):
        address = bytes([VECTOR_ADDRESS[0] ^ 1]) + VECTOR_ADDRESS[1:]
        self.assertFalse(android.exchange_matches(address, VECTOR_PUBLIC_KEY))
        self.assertFalse(ios.exchange_matches(address, VECTOR_PUBLIC_KEY))
        self.assertFalse(android.exchange_matches(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY[:63]))
        self.assertFalse(ios.exchange_matches(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY[:63]))

    def test_both_make_the_address_reachable_the_same_way(self):
        with mock.patch.object(RNS.Identity, "recall", return_value=None), \
                mock.patch.object(RNS.Identity, "remember") as remember:
            self.assertEqual(android.remember_exchange(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY), VECTOR_ADDRESS.hex())
            self.assertTrue(ios.remember_exchange(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY, self.proof()))
            self.assertTrue(ios.remember_exchange(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY))
        calls = [call.args for call in remember.call_args_list]
        self.assertEqual(len(calls), 3)
        self.assertEqual(calls[0][1:], (VECTOR_ADDRESS, VECTOR_PUBLIC_KEY))
        self.assertEqual(calls[1], calls[0])
        self.assertEqual(calls[2], calls[0])

    def test_refused_exchange_remembers_nothing(self):
        wrong = self.proof(sender=bytes(32))
        with mock.patch.object(RNS.Identity, "recall", return_value=None), \
                mock.patch.object(RNS.Identity, "remember") as remember:
            self.assertFalse(ios.remember_exchange(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY, wrong))
            self.assertFalse(ios.remember_exchange(VECTOR_ADDRESS[::-1], VECTOR_PUBLIC_KEY))
            self.assertIsNone(android.remember_exchange(VECTOR_ADDRESS[::-1], VECTOR_PUBLIC_KEY))
        remember.assert_not_called()

    def test_announce_already_heard_is_kept(self):
        heard = SimpleNamespace(get_public_key=lambda: VECTOR_PUBLIC_KEY)
        with mock.patch.object(RNS.Identity, "recall", return_value=heard), \
                mock.patch.object(RNS.Identity, "remember") as remember:
            self.assertTrue(ios.remember_exchange(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY))
            self.assertEqual(android.remember_exchange(VECTOR_ADDRESS, VECTOR_PUBLIC_KEY), VECTOR_ADDRESS.hex())
        remember.assert_not_called()


class ReceivedMessage(unittest.TestCase):
    HASH = bytes(range(32))

    def message(self, fields, timestamp=1_700_000_000.5, content=b"hello"):
        return SimpleNamespace(fields=fields, hash=self.HASH, timestamp=timestamp, content=content,
                               signature_validated=True, source_hash=VECTOR_ADDRESS)

    def test_id_comes_from_the_meta_field(self):
        self.assertEqual(ios.wire_fields(MESSAGE_ID.lower()), {LXMF.FIELD_CUSTOM_META: {ios.META_KEY: MESSAGE_ID}})
        self.assertEqual(ios.received_id(self.message(ios.wire_fields(MESSAGE_ID))), MESSAGE_ID)
        lowercase = {LXMF.FIELD_CUSTOM_META: {ios.META_KEY: "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"}}
        self.assertEqual(ios.received_id(self.message(lowercase)), "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE")

    def test_anything_else_falls_back_to_the_message_hash(self):
        for fields in ({}, None, [], "text", 7, {LXMF.FIELD_CUSTOM_META: "text"},
                       {LXMF.FIELD_CUSTOM_META: {ios.META_KEY: 7}},
                       {LXMF.FIELD_CUSTOM_META: {ios.META_KEY: "z" * 36}},
                       {LXMF.FIELD_CUSTOM_META: {ios.META_KEY: MESSAGE_ID[:-1]}}):
            self.assertEqual(ios.received_id(self.message(fields)), self.HASH.hex(), fields)

    def test_valid_timestamp_is_kept_as_sent(self):
        now = 1_800_000_000.0
        for sent in (1_700_000_000.5, 1_700_000_000, 1_900_000_000.25, 0.001):
            self.assertEqual(ios.received_timestamp(sent, now), sent)

    def test_unusable_timestamp_becomes_the_time_of_receipt(self):
        now = 1_800_000_000.0
        for sent in (float("nan"), float("inf"), float("-inf"), -1, 0, None, "x", b"\x01", [], 10 ** 400):
            self.assertEqual(ios.received_timestamp(sent, now), now, sent)

    def received(self, message, identity=SimpleNamespace(get_public_key=lambda: VECTOR_PUBLIC_KEY)):
        events = []
        node = SimpleNamespace(bridge=SimpleNamespace(emit=lambda event, **values: events.append({"event": event, **values})))
        with mock.patch.object(RNS.Identity, "recall", return_value=identity) as recall:
            ios.Node._received(node, message)
        if events:
            recall.assert_called_once_with(message.source_hash)
        return events

    def test_received_event(self):
        events = self.received(self.message(ios.wire_fields(MESSAGE_ID)))
        self.assertEqual(events, [{"event": "received", "source": VECTOR_ADDRESS.hex(), "message_id": MESSAGE_ID,
                                   "text": "hello", "timestamp": 1_700_000_000.5, "public_key": VECTOR_PUBLIC_KEY.hex()}])

    def test_received_event_without_the_sender_key(self):
        event, = self.received(self.message({}), identity=None)
        self.assertEqual(event["public_key"], "")

    def test_received_event_is_always_valid_json(self):
        before = time.time()
        for sent in (float("nan"), float("inf"), None, "x"):
            event, = self.received(self.message([], timestamp=sent))
            # Standard JSON has no NaN nor infinity: the app's parser refuses the whole event.
            json.dumps(event, allow_nan=False)
            self.assertTrue(math.isfinite(event["timestamp"]))
            self.assertGreaterEqual(event["timestamp"], before)
            self.assertEqual(event["message_id"], self.HASH.hex())

    def test_unsigned_or_undecodable_message_is_dropped(self):
        unsigned = self.message({})
        unsigned.signature_validated = False
        self.assertEqual(self.received(unsigned), [])
        self.assertEqual(self.received(self.message({}, content="not bytes")), [])
        self.assertEqual(self.received(self.message({}, content=b"\xff\xfe")), [])


class BridgeEvents(unittest.TestCase):
    """What the app receives when a command cannot be carried out."""

    def setUp(self):
        self.events = []
        self.bridge = ios.Bridge(lambda data, length: self.events.append(json.loads(data[:length])),
                                 lambda data, length: None)

    def command(self, **request):
        data = json.dumps(request).encode("utf-8")
        buffer = ctypes.create_string_buffer(data, len(data))
        self.bridge._command(ctypes.addressof(buffer), len(data))

    def radio_input(self, data):
        buffer = ctypes.create_string_buffer(data, len(data))
        self.bridge._radio_input(ctypes.addressof(buffer), len(data))

    def named(self, name):
        return [event for event in self.events if event["event"] == name]

    def test_send_that_fails_reports_the_message_undelivered(self):
        def refuse(address, text, message_id):
            raise ValueError("Invalid LXMF address")

        self.bridge.node = SimpleNamespace(send=refuse)
        self.command(cmd="send", address="not an address", text="hello", message_id=MESSAGE_ID)
        self.assertEqual(self.named("delivery"), [{"event": "delivery", "message_id": MESSAGE_ID, "delivered": False}])
        self.assertEqual(len(self.named("error")), 1)

    def test_send_before_start_reports_the_message_undelivered(self):
        self.command(cmd="send", address=VECTOR_ADDRESS.hex(), text="hello", message_id=MESSAGE_ID)
        self.assertEqual(self.named("delivery"), [{"event": "delivery", "message_id": MESSAGE_ID, "delivered": False}])

    def test_send_that_is_accepted_reports_nothing_yet(self):
        sent = []
        self.bridge.node = SimpleNamespace(send=lambda *message: sent.append(message))
        self.command(cmd="send", address=VECTOR_ADDRESS.hex(), text="hello", message_id=MESSAGE_ID)
        self.assertEqual(sent, [(VECTOR_ADDRESS.hex(), "hello", MESSAGE_ID)])
        self.assertEqual(self.events, [])

    def test_reticulum_that_does_not_start_is_reported(self):
        with mock.patch.object(ios, "Node", side_effect=OSError("no storage")):
            self.command(cmd="start", storage="/nowhere", identity="", settings={})
        self.assertEqual(self.named("start_failed"), [{"event": "start_failed", "message": "OSError: no storage"}])
        self.assertEqual(self.named("ready"), [])

    def test_a_path_is_told_apart_from_a_known_identity(self):
        node = ios.Node.__new__(ios.Node)
        node.bridge, node.wiped, node.lock = self.bridge, False, threading.Lock()
        node.watched, node.known_paths = {VECTOR_ADDRESS.hex()}, {}
        with mock.patch.object(RNS.Transport, "interfaces", [SimpleNamespace(online=True)]), \
                mock.patch.object(RNS.Identity, "recall", return_value=object()), \
                mock.patch.object(RNS.Transport, "has_path", side_effect=[False, False, True]):
            for _ in range(3):
                node._check_paths({VECTOR_ADDRESS.hex()})
        self.assertEqual([(event["known"], event["routed"]) for event in self.named("path")], [(True, False), (True, True)])

    def test_a_contact_heard_again_is_reported_each_time(self):
        node = ios.Node.__new__(ios.Node)
        node.bridge, node.wiped, node.lock = self.bridge, False, threading.Lock()
        node.watched, node.known_paths = {VECTOR_ADDRESS.hex()}, {}
        with mock.patch.object(RNS.Transport, "interfaces", [SimpleNamespace(online=True)]), \
                mock.patch.object(RNS.Identity, "recall", return_value=object()), \
                mock.patch.object(RNS.Transport, "has_path", return_value=True):
            node._check_paths({VECTOR_ADDRESS.hex()})
            node._check_paths({VECTOR_ADDRESS.hex()})
            node._check_paths({VECTOR_ADDRESS.hex(), "9" * 32}, heard=True)
        self.assertEqual([event["address"] for event in self.named("path")], [VECTOR_ADDRESS.hex()] * 2)

    def test_what_becomes_of_a_message_nobody_answered(self):
        node = ios.Node.__new__(ios.Node)
        node.bridge, node.local = self.bridge, object()

        def deposit(answer):
            def left(destination, source, text, fields, message_id, result):
                if answer is None:
                    return False
                result(answer)
                return True
            return left
        for answer in (True, False, None):
            node.mailbox = SimpleNamespace(deposit=deposit(answer))
            node._deposit(object(), "hello", MESSAGE_ID, {})
        node.mailbox = SimpleNamespace(deposit=mock.Mock(side_effect=OSError("no node")))
        node._deposit(object(), "hello", MESSAGE_ID, {})
        self.assertEqual(self.named("stored"), [{"event": "stored", "message_id": MESSAGE_ID}])
        self.assertEqual(self.named("delivery"),
                         [{"event": "delivery", "message_id": MESSAGE_ID, "delivered": False}] * 3)

    def test_room_send_that_fails_answers_not_sent(self):
        def refuse(data):
            raise RuntimeError("no transport")

        self.bridge.node = SimpleNamespace(room_send=refuse)
        self.command(cmd="room_send", data="0102")
        self.assertEqual(self.named("room_sent"), [{"event": "room_sent", "sent": False}])
        self.events.clear()
        # Not hexadecimal, and before the node exists.
        self.command(cmd="room_send", data="zz")
        self.bridge.node = None
        self.command(cmd="room_send", data="0102")
        self.assertEqual(self.named("room_sent"), [{"event": "room_sent", "sent": False}] * 2)

    def test_room_send_passes_the_packet_on(self):
        sent = []
        self.bridge.node = SimpleNamespace(room_send=sent.append)
        self.command(cmd="room_send", data="0102")
        self.assertEqual(sent, [b"\x01\x02"])
        self.assertEqual(self.events, [])

    def test_unknown_command_is_reported(self):
        self.command(cmd="no_such_command")
        self.assertEqual(len(self.named("error")), 1)

    def test_radio_bytes_before_start_are_discarded(self):
        self.radio_input(b"\xc0\x08\x46\xc0")
        self.assertTrue(wait_for(self.bridge._radio_queue.empty))

    def test_reader_survives_a_frame_that_fails(self):
        received = []
        done = threading.Event()

        def receive(data):
            if not received:
                received.append(data)
                raise RuntimeError("bad frame")
            received.append(data)
            done.set()

        self.bridge.node = SimpleNamespace(rnode=SimpleNamespace(receive=receive))
        self.radio_input(b"first")
        self.radio_input(b"second")
        self.assertTrue(done.wait(5))
        self.assertEqual(received, [b"first", b"second"])
        self.assertTrue(wait_for(lambda: self.named("error")))
        self.assertIn("RuntimeError", self.named("error")[0]["message"])

    def test_nothing_is_read_after_a_wipe(self):
        received = []
        self.bridge.node = SimpleNamespace(rnode=SimpleNamespace(receive=received.append))
        self.bridge.wiped = True
        self.radio_input(b"late")
        self.assertTrue(wait_for(self.bridge._radio_queue.empty))
        self.assertEqual(received, [])


class Maintenance(unittest.TestCase):
    def test_loop_goes_on_after_a_failed_announce(self):
        events = []
        node = SimpleNamespace(wiped=False, last_announce=float("-inf"), announces=0, checks=0,
                               relay=SimpleNamespace(prune=lambda: None), mailbox=SimpleNamespace(tick=lambda: None),
                               bridge=SimpleNamespace(emit=lambda event, **values: events.append((event, values))))

        def announce():
            node.announces += 1
            if node.announces == 1:
                raise RuntimeError("no interface")

        def check_watched():
            node.checks += 1
            node.wiped = True

        node.announce, node._check_watched = announce, check_watched
        with mock.patch.object(ios, "PATH_CHECK_INTERVAL", 0):
            ios.Node._maintenance(node)
        self.assertEqual((node.announces, node.checks), (2, 1))
        self.assertEqual([event for event, _ in events], ["error"])


if __name__ == "__main__":
    unittest.main()
