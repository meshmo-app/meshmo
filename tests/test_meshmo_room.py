"""Public antenna room: wire format, signature and receive rules (docs/PUBLIC-ROOM-ANTENNA.md).

Needs rns 1.6.2 (no network, no Reticulum instance):
    <venv>/bin/python -m unittest tests/test_meshmo_room.py
"""
from pathlib import Path
import sys
import unittest
from uuid import UUID

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/android/python"))

import RNS  # noqa: E402
import meshmo_room as room  # noqa: E402

# Shared vector, also in docs/PUBLIC-ROOM-ANTENNA.md and in the Kotlin tests.
VECTOR_PRIVATE_KEY = bytes(range(64))
VECTOR_ID = "00112233-4455-6677-8899-AABBCCDDEEFF"
VECTOR_TIMESTAMP = 1796817600000
VECTOR_NICKNAME = "Léa"
VECTOR_TEXT = "Quelqu’un m’entend ? 📡"
VECTOR_PUBLIC_KEY = (
    "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f"
    "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
)
VECTOR_ADDRESS = "fae321c442e3c9bdcd7a3e79d850e03c"
VECTOR_MESSAGE = (
    "0100112233445566778899aabbccddeeff000001a25aacbe00"
    + VECTOR_PUBLIC_KEY
    + "044cc3a961"
    + "5175656c7175e28099756e206de28099656e74656e64203f20f09f93a1"
    + "fd95d67d8f1563548c7e6fa84cad45f5e5b51cf6207487120da5fa2888e20232"
    + "b59ad012faf7e1f310ba9c82162bf6d62527aceb312484c845454a2a588aa300"
)
ROOM_HASH = "40a5bd9dd8bf2d99949b97ec06fcbb50"


class Clock:
    def __init__(self):
        self.now = 1000.0

    def __call__(self):
        return self.now


def message(identity, text="hello", nickname="Ana", message_id=None, timestamp=VECTOR_TIMESTAMP):
    raw_id = UUID(message_id).bytes if message_id else RNS.Identity.get_random_hash()
    return room.encode(identity, raw_id, timestamp, nickname, text)


class Codec(unittest.TestCase):
    def test_shared_vector_is_reproduced_byte_for_byte(self):
        identity = RNS.Identity.from_bytes(VECTOR_PRIVATE_KEY)
        self.assertEqual(identity.get_public_key().hex(), VECTOR_PUBLIC_KEY)
        data = room.encode(identity, UUID(VECTOR_ID).bytes, VECTOR_TIMESTAMP, VECTOR_NICKNAME, VECTOR_TEXT)
        self.assertEqual(data.hex(), VECTOR_MESSAGE)

    def test_shared_vector_decodes_and_gives_the_lxmf_address(self):
        decoded = room.decode(bytes.fromhex(VECTOR_MESSAGE))
        self.assertEqual(decoded, room.Message(
            id=VECTOR_ID, timestamp=VECTOR_TIMESTAMP, public_key=bytes.fromhex(VECTOR_PUBLIC_KEY),
            address=VECTOR_ADDRESS, nickname=VECTOR_NICKNAME, text=VECTOR_TEXT))

    def test_room_destination_hash(self):
        self.assertEqual(RNS.Destination.hash(None, room.APP_NAME, *room.ASPECTS).hex(), ROOM_HASH)

    def test_round_trip_with_empty_nickname_and_longest_text(self):
        identity = RNS.Identity()
        text = "é" * 120
        decoded = room.decode(message(identity, text=text, nickname=""))
        self.assertEqual((decoded.nickname, decoded.text), ("", text))
        self.assertEqual(decoded.address, RNS.Destination.hash(identity, "lxmf", "delivery").hex())

    def test_bad_signature_is_refused(self):
        data = bytearray(bytes.fromhex(VECTOR_MESSAGE))
        for position in (1, 20, 30, 95, 110, len(data) - 1):
            tampered = bytearray(data)
            tampered[position] ^= 1
            self.assertIsNone(room.decode(bytes(tampered)), position)

    def test_signature_from_another_key_is_refused(self):
        data = bytes.fromhex(VECTOR_MESSAGE)
        body = data[:-room.SIGNATURE_LENGTH]
        self.assertIsNone(room.decode(body + RNS.Identity().sign(room.CONTEXT + body)))

    def test_signature_without_the_context_is_refused(self):
        identity = RNS.Identity.from_bytes(VECTOR_PRIVATE_KEY)
        body = bytes.fromhex(VECTOR_MESSAGE)[:-room.SIGNATURE_LENGTH]
        self.assertIsNone(room.decode(body + identity.sign(body)))

    def test_wrong_version_and_inconsistent_lengths_are_refused(self):
        identity = RNS.Identity()

        def signed(body):
            return body + identity.sign(room.CONTEXT + body)

        head = bytes(16) + bytes(8) + identity.get_public_key()
        self.assertIsNotNone(room.decode(signed(b"\x01" + head + b"\x00" + b"x")))
        self.assertIsNone(room.decode(signed(b"\x02" + head + b"\x00" + b"x")))
        # No text, nickname longer than the body, nickname over 24 bytes.
        self.assertIsNone(room.decode(signed(b"\x01" + head + b"\x00")))
        self.assertIsNone(room.decode(signed(b"\x01" + head + b"\x05" + b"abc")))
        self.assertIsNone(room.decode(signed(b"\x01" + head + bytes([25]) + b"n" * 25 + b"x")))
        self.assertIsNone(room.decode(b""))
        self.assertIsNone(room.decode(b"\x01" * 50))

    def test_invalid_utf8_is_refused(self):
        identity = RNS.Identity()
        head = b"\x01" + bytes(16) + bytes(8) + identity.get_public_key()
        for body in (head + b"\x00" + b"\xff\xfe", head + b"\x01\xff" + b"x"):
            self.assertIsNone(room.decode(body + identity.sign(room.CONTEXT + body)))

    def test_oversize_text_is_refused_not_cut(self):
        identity = RNS.Identity()
        self.assertTrue(room.text_fits("a" * 240))
        self.assertFalse(room.text_fits("a" * 241))
        self.assertFalse(room.text_fits("é" * 121))
        self.assertFalse(room.text_fits(""))
        with self.assertRaises(ValueError):
            room.encode(identity, bytes(16), 0, "Ana", "a" * 241)
        with self.assertRaises(ValueError):
            room.encode(identity, bytes(16), 0, "Ana", "")
        # A hand-built oversize message is refused on receipt too.
        body = b"\x01" + bytes(16) + bytes(8) + identity.get_public_key() + b"\x00" + b"a" * 241
        self.assertIsNone(room.decode(body + identity.sign(room.CONTEXT + body)))
        self.assertLessEqual(room.MAX_LENGTH, RNS.Packet.PLAIN_MDU)

    def test_nickname_is_cut_on_a_character_boundary(self):
        self.assertEqual(room.truncate_nickname("a" * 30), b"a" * 24)
        # 23 ASCII bytes then a 2-byte character: the character is dropped whole.
        self.assertEqual(room.truncate_nickname("a" * 23 + "é"), b"a" * 23)
        self.assertEqual(room.truncate_nickname("é" * 13), "é".encode() * 12)
        self.assertEqual(room.truncate_nickname("📡" * 7), "📡".encode() * 6)
        self.assertEqual(room.truncate_nickname("Léa"), "Léa".encode())
        decoded = room.decode(message(RNS.Identity(), nickname="a" * 23 + "é"))
        self.assertEqual(decoded.nickname, "a" * 23)


class ReceiveRules(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()
        self.admission = room.Admission(self.clock)
        self.identity = RNS.Identity()

    def admit(self, data):
        decoded = room.decode(data)
        return decoded is not None and self.admission.admit(decoded)

    def test_replay_is_refused(self):
        data = message(self.identity)
        self.assertTrue(self.admit(data))
        self.assertFalse(self.admit(data))
        self.clock.now += 3600
        self.assertFalse(self.admit(data))

    def test_seen_memory_holds_the_last_1000_ids(self):
        first = message(self.identity)
        self.assertTrue(self.admit(first))
        for _ in range(room.SEEN_IDS - 1):
            self.admission.remember(RNS.Identity.get_random_hash().hex())
        self.assertTrue(self.admission.seen_before(room.peek_id(first)))
        self.admission.remember("one more")
        self.assertFalse(self.admission.seen_before(room.peek_id(first)))
        self.assertEqual(len(self.admission.seen), room.SEEN_IDS)

    def test_author_is_limited_to_10_messages_per_minute(self):
        other = RNS.Identity()
        for _ in range(room.AUTHOR_LIMIT):
            self.assertTrue(self.admit(message(self.identity)))
            self.clock.now += 1
        self.assertFalse(self.admit(message(self.identity)))
        # Another author is not affected.
        self.assertTrue(self.admit(message(other)))
        # 60 s after the first message, one slot is free again.
        self.clock.now = 1000.0 + room.AUTHOR_WINDOW_S
        self.assertTrue(self.admit(message(self.identity)))
        self.assertFalse(self.admit(message(self.identity)))

    def test_room_is_limited_to_30_messages_per_minute_from_all_authors(self):
        # Fresh keys cost nothing: 30 authors with 1 message each fill the room's minute.
        for _ in range(room.ROOM_LIMIT):
            self.assertTrue(self.admit(message(RNS.Identity())))
            self.clock.now += 1
        self.assertFalse(self.admit(message(RNS.Identity())))
        self.assertFalse(self.admit(message(self.identity)))
        # 60 s after the first message, one slot is free again.
        self.clock.now = 1000.0 + room.AUTHOR_WINDOW_S
        self.assertTrue(self.admit(message(RNS.Identity())))
        self.assertFalse(self.admit(message(RNS.Identity())))


class AuthorMemory(unittest.TestCase):
    def test_only_the_500_most_recent_authors_are_tracked(self):
        clock = Clock()
        admission = room.Admission(clock)

        def post(author):
            clock.now += room.AUTHOR_WINDOW_S
            key = author.to_bytes(room.KEY_LENGTH, "big")
            return admission.admit(room.Message(id=f"{author}-{clock.now}", timestamp=0, public_key=key,
                                                address="", nickname="", text="x"))

        for author in range(room.MAX_TRACKED_AUTHORS):
            self.assertTrue(post(author))
        # Author 0 writes again and so is the most recent; one more author pushes author 1 out.
        self.assertTrue(post(0))
        self.assertTrue(post(room.MAX_TRACKED_AUTHORS))
        tracked = set(admission.authors)
        self.assertEqual(len(tracked), room.MAX_TRACKED_AUTHORS)
        self.assertIn((0).to_bytes(room.KEY_LENGTH, "big"), tracked)
        self.assertNotIn((1).to_bytes(room.KEY_LENGTH, "big"), tracked)


class FakeDestination:
    IN, OUT, PLAIN = 1, 2, 3

    def __init__(self, *args):
        self.callback = None

    def set_packet_callback(self, callback):
        self.callback = callback


class RoomFlow(unittest.TestCase):
    """Room.receive and Room.post without a running Reticulum: destinations and packets are faked."""

    def setUp(self):
        self.clock = Clock()
        # Close to the default message timestamp: older messages are refused.
        self.wall = VECTOR_TIMESTAMP + 60_000
        self.sent = []
        self.radio_takes_packets = True
        self.received = []
        self.real_destination, self.real_packet = RNS.Destination, RNS.Packet
        test = self

        class FakePacket:
            PLAIN_MDU = self.real_packet.PLAIN_MDU

            def __init__(self, destination, data, create_receipt=True):
                self.data = data

            def send(self):
                if test.radio_takes_packets:
                    test.sent.append(self.data)
                    return None
                return False

        fake_destination = FakeDestination
        fake_destination.hash = staticmethod(self.real_destination.hash)
        room.RNS.Destination, room.RNS.Packet = fake_destination, FakePacket
        self.addCleanup(self.restore)
        self.identity = RNS.Identity()
        self.room = room.Room(self.identity, self.received.append, clock=self.clock,
                              wall_clock_ms=lambda: self.wall)

    def restore(self):
        room.RNS.Destination, room.RNS.Packet = self.real_destination, self.real_packet

    def test_future_timestamp_becomes_the_time_of_receipt(self):
        author = RNS.Identity()
        shown = self.room.receive(message(author, timestamp=self.wall + 86_400_000))
        self.assertEqual(shown.timestamp, self.wall)
        past = self.room.receive(message(author, timestamp=self.wall - 5000))
        self.assertEqual(past.timestamp, self.wall - 5000)
        self.assertEqual(self.received, [shown, past])

    def test_message_older_than_10_minutes_is_refused(self):
        author = RNS.Identity()
        self.assertIsNone(self.room.receive(message(author, timestamp=self.wall - room.MAX_AGE_MS - 1)))
        kept = self.room.receive(message(author, timestamp=self.wall - room.MAX_AGE_MS))
        self.assertEqual(kept.timestamp, self.wall - room.MAX_AGE_MS)
        self.assertEqual(self.received, [kept])

    def test_tampered_then_genuine_message_is_still_accepted(self):
        data = message(RNS.Identity())
        tampered = bytearray(data)
        tampered[-70] ^= 1
        self.assertIsNone(self.room.receive(bytes(tampered)))
        self.assertIsNotNone(self.room.receive(data))
        self.assertIsNone(self.room.receive(data))
        self.assertEqual(len(self.received), 1)

    def test_post_sends_a_valid_message_and_waits_30_seconds(self):
        self.assertEqual(room.SEND_SPACING_S, 30)
        first = "11111111-2222-3333-4444-555555555555"
        self.assertEqual(self.room.post("hello", "Ana", first), room.SENT)
        decoded = room.decode(self.sent[0])
        self.assertEqual((decoded.id, decoded.nickname, decoded.text, decoded.timestamp),
                         (first.upper(), "Ana", "hello", self.wall))
        self.assertEqual(decoded.public_key, self.identity.get_public_key())
        second = "11111111-2222-3333-4444-666666666666"
        self.clock.now += room.SEND_SPACING_S - 0.1
        self.assertEqual(self.room.post("again", "Ana", second), room.TOO_SOON)
        self.clock.now += 0.1
        self.assertEqual(self.room.post("again", "Ana", second), room.SENT)
        self.assertEqual(len(self.sent), 2)

    def test_post_refuses_oversize_text_without_sending(self):
        self.assertEqual(self.room.post("a" * 241, "Ana", "11111111-2222-3333-4444-555555555555"), room.TOO_LONG)
        self.assertEqual(self.room.post("", "Ana", "11111111-2222-3333-4444-555555555555"), room.TOO_LONG)
        self.assertEqual(self.sent, [])
        # A refusal does not start the 30 s wait.
        self.assertEqual(self.room.post("a" * 240, "Ana", "11111111-2222-3333-4444-555555555555"), room.SENT)

    def test_post_that_cannot_leave_does_not_start_the_wait(self):
        self.radio_takes_packets = False
        self.assertEqual(self.room.post("hello", "Ana", "11111111-2222-3333-4444-555555555555"), room.FAILED)
        self.radio_takes_packets = True
        self.assertEqual(self.room.post("hello", "Ana", "11111111-2222-3333-4444-666666666666"), room.SENT)
        self.assertEqual(len(self.sent), 1)

    def test_own_message_heard_back_is_not_delivered(self):
        self.room.post("hello", "Ana", "11111111-2222-3333-4444-555555555555")
        self.assertIsNone(self.room.receive(self.sent[0]))
        self.assertEqual(self.received, [])


if __name__ == "__main__":
    unittest.main()
