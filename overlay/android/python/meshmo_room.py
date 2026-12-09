"""Meshmo public antenna room (docs/PUBLIC-ROOM-ANTENNA.md).

One Reticulum PLAIN destination shared by every Meshmo antenna in direct radio range.
Messages travel in the clear, each signed by its author. Reticulum does not forward
PLAIN packets, so nothing here relays.

Message layout (big-endian):
    1   version 0x01
    16  message id (raw UUID bytes)
    8   author timestamp, milliseconds since 1970
    64  author RNS public key (X25519 then Ed25519)
    1   nickname length N, 0 to 24
    N   nickname, UTF-8
    ..  text, UTF-8, 1 to 240 bytes
    64  Ed25519 signature over CONTEXT followed by every byte before it
"""
from collections import OrderedDict, deque, namedtuple
import struct
import threading
import time
from uuid import UUID

import RNS

APP_NAME = "meshmo"
ASPECTS = ("room", "v1")
VERSION = 1
CONTEXT = b"meshmo-room-v1"
ID_LENGTH = 16
KEY_LENGTH = 64
SIGNATURE_LENGTH = 64
MAX_NICKNAME = 24
MAX_TEXT = 240
# Version, id, timestamp, public key and nickname length.
HEADER_LENGTH = 1 + ID_LENGTH + 8 + KEY_LENGTH + 1
MAX_LENGTH = HEADER_LENGTH + MAX_NICKNAME + MAX_TEXT + SIGNATURE_LENGTH

SEEN_IDS = 1000
AUTHOR_LIMIT = 10
AUTHOR_WINDOW_S = 60
MAX_TRACKED_AUTHORS = 500
# Every author together: a new key costs nothing, so the per-author limit alone is easy to dodge.
ROOM_LIMIT = 30
# A message whose author timestamp is older than this on receipt is refused (old replay).
MAX_AGE_MS = 10 * 60 * 1000
# A full message takes about 3 s of airtime (SF 11, 250 kHz): 30 s keeps the room under 10 %.
SEND_SPACING_S = 30

# Results of Room.post, read by MeshmoLxmf.kt.
SENT = "sent"
TOO_SOON = "too_soon"
TOO_LONG = "too_long"
NOT_READY = "not_ready"
FAILED = "failed"

Message = namedtuple("Message", "id timestamp public_key address nickname text")


def truncate_nickname(nickname):
    """Nickname as UTF-8, cut to MAX_NICKNAME bytes without splitting a character."""
    data = nickname.encode("utf-8", errors="replace")[:MAX_NICKNAME]
    return data.decode("utf-8", errors="ignore").encode("utf-8")


def text_fits(text):
    return 1 <= len(text.encode("utf-8", errors="replace")) <= MAX_TEXT


def encode(identity, message_id, timestamp_ms, nickname, text):
    """Signed wire bytes. message_id is 16 raw bytes; the text is never shortened."""
    message_id = bytes(message_id)
    if len(message_id) != ID_LENGTH:
        raise ValueError("The message id must be 16 bytes")
    body_text = text.encode("utf-8", errors="replace")
    if not 1 <= len(body_text) <= MAX_TEXT:
        raise ValueError("The text must be 1 to 240 UTF-8 bytes")
    name = truncate_nickname(nickname)
    body = (bytes([VERSION]) + message_id + struct.pack(">Q", timestamp_ms)
            + identity.get_public_key() + bytes([len(name)]) + name + body_text)
    return body + identity.sign(CONTEXT + body)


def decode(data):
    """The verified Message, or None for anything malformed or badly signed."""
    data = bytes(data)
    if not HEADER_LENGTH + 1 + SIGNATURE_LENGTH <= len(data) <= MAX_LENGTH or data[0] != VERSION:
        return None
    body, signature = data[:-SIGNATURE_LENGTH], data[-SIGNATURE_LENGTH:]
    name_length = body[HEADER_LENGTH - 1]
    name_end = HEADER_LENGTH + name_length
    if name_length > MAX_NICKNAME or not 1 <= len(body) - name_end <= MAX_TEXT:
        return None
    try:
        nickname = body[HEADER_LENGTH:name_end].decode("utf-8")
        text = body[name_end:].decode("utf-8")
    except UnicodeDecodeError:
        return None
    public_key = body[1 + ID_LENGTH + 8:HEADER_LENGTH - 1]
    author = RNS.Identity(create_keys=False)
    if not author.load_public_key(public_key) or not author.validate(signature, CONTEXT + body):
        return None
    return Message(
        id=str(UUID(bytes=body[1:1 + ID_LENGTH])).upper(),
        timestamp=struct.unpack(">Q", body[1 + ID_LENGTH:1 + ID_LENGTH + 8])[0],
        public_key=public_key,
        address=RNS.Destination.hash(author, "lxmf", "delivery").hex(),
        nickname=nickname,
        text=text,
    )


def peek_id(data):
    """Message id of a packet that has the right shape, before any signature check."""
    data = bytes(data)
    if len(data) < HEADER_LENGTH or data[0] != VERSION:
        return None
    return str(UUID(bytes=data[1:1 + ID_LENGTH])).upper()


class Admission:
    """Receive rules that need memory: replays, the per-author and the room-wide rate limits."""

    def __init__(self, clock=time.monotonic):
        self.clock = clock
        self.lock = threading.Lock()
        self.seen = OrderedDict()
        self.authors = OrderedDict()
        self.room = deque()

    def seen_before(self, message_id):
        with self.lock:
            return message_id in self.seen

    def remember(self, message_id):
        with self.lock:
            self._remember(message_id)

    def _remember(self, message_id):
        self.seen[message_id] = True
        self.seen.move_to_end(message_id)
        while len(self.seen) > SEEN_IDS:
            self.seen.popitem(last=False)

    def admit(self, message):
        """True for a verified message that is new and within its author's limit."""
        now = self.clock()
        with self.lock:
            if message.id in self.seen:
                return False
            self._remember(message.id)
            recent = self.authors.pop(message.public_key, None) or deque()
            while recent and now - recent[0] >= AUTHOR_WINDOW_S:
                recent.popleft()
            self.authors[message.public_key] = recent
            while len(self.authors) > MAX_TRACKED_AUTHORS:
                self.authors.popitem(last=False)
            if len(recent) >= AUTHOR_LIMIT:
                return False
            while self.room and now - self.room[0] >= AUTHOR_WINDOW_S:
                self.room.popleft()
            if len(self.room) >= ROOM_LIMIT:
                return False
            recent.append(now)
            self.room.append(now)
            return True


class Room:
    """The room on a running Reticulum: listens, filters, and posts for one identity."""

    def __init__(self, identity, on_message, clock=time.monotonic, wall_clock_ms=None):
        self.identity = identity
        self.on_message = on_message
        self.clock = clock
        self.wall_clock_ms = wall_clock_ms or (lambda: int(time.time() * 1000))
        self.admission = Admission(clock)
        self.send_lock = threading.Lock()
        self.last_sent = None
        self.incoming = RNS.Destination(None, RNS.Destination.IN, RNS.Destination.PLAIN,
                                        APP_NAME, *ASPECTS)
        self.incoming.set_packet_callback(self._packet)
        self.outgoing = RNS.Destination(None, RNS.Destination.OUT, RNS.Destination.PLAIN,
                                        APP_NAME, *ASPECTS)

    def _packet(self, data, packet):
        try:
            self.receive(data)
        except Exception as e:
            RNS.log(f"Room message dropped: {e}", RNS.LOG_ERROR)

    def receive(self, data):
        """Runs the receive rules on raw packet data. Returns the delivered Message or None."""
        message_id = peek_id(data)
        # A replay costs no signature check.
        if message_id is None or self.admission.seen_before(message_id):
            return None
        message = decode(data)
        if message is None:
            return None
        now_ms = self.wall_clock_ms()
        # An old message replayed after it left the id memory is refused.
        if message.timestamp < now_ms - MAX_AGE_MS:
            return None
        if not self.admission.admit(message):
            return None
        # The timestamp is for display: a date in the future becomes the time of receipt.
        shown = message._replace(timestamp=min(message.timestamp, now_ms))
        self.on_message(shown)
        return shown

    def post(self, text, nickname, message_id):
        """Sends one message. message_id is a UUID string. Returns one of the result codes."""
        if not text_fits(text):
            return TOO_LONG
        raw_id = UUID(message_id).bytes
        with self.send_lock:
            now = self.clock()
            if self.last_sent is not None and now - self.last_sent < SEND_SPACING_S:
                return TOO_SOON
            data = encode(self.identity, raw_id, self.wall_clock_ms(), nickname, text)
            if len(data) > RNS.Packet.PLAIN_MDU:
                return TOO_LONG
            # Our own message must not come back as someone else's.
            self.admission.remember(str(UUID(bytes=raw_id)).upper())
            if RNS.Packet(self.outgoing, data, create_receipt=False).send() is False:
                return FAILED
            self.last_sent = now
            return SENT
