"""Meshmo LXMF peer: Reticulum and LXMF behind a small API driven from Kotlin.

Kotlin (MeshmoLxmf.kt) owns secrets and policy: it stores the identity key in
encrypted preferences, chooses the storage directory and builds the options.
This module only runs the network stack.

Options (JSON object):
    debug              true only in debug builds
    debug_tcp_port     optional; debug builds only, TCP server on 127.0.0.1
    rnode              optional radio profile, see meshmo_rnode.RADIO_KEYS
    announce_interval  seconds between announces
"""
from concurrent.futures import ThreadPoolExecutor
import json
import math
import os
from pathlib import Path
import queue
import threading
import time
from uuid import UUID

import LXMF
import RNS
import RNS.vendor.umsgpack as msgpack

import meshmo_mailbox
import meshmo_relay
import meshmo_rnode
import meshmo_room

META_KEY = "passmot.message-id.v1"
# A UUID in its text form, as the message id travels in the meta field.
UUID_TEXT_LENGTH = 36
DEBUG_TCP_HOST = "127.0.0.1"
# Ports an app may listen on without privileges.
DEBUG_TCP_PORTS = range(1024, 65536)
STAMP_VALUE = "23.5"
ADDRESS_LENGTH = 32
STATUS_POLL_S = 1.0
DEFAULT_ANNOUNCE_INTERVAL_S = 900
MIN_ANNOUNCE_INTERVAL_S = 30
# A private message repeats the announce only when the last one is older than this.
RESEND_ANNOUNCE_AFTER_S = 5 * 60
# A message waits at most this long for this phone's first announce stamp.
STAMP_WAIT_S = 15 * 60
STAMP_POLL_S = 1
# Then at most this long for a path to its recipient.
SEND_TIMEOUT_S = 180
PATH_POLL_S = 0.5
# Path requests use airtime on LoRa: the wait between two of them doubles up to a maximum.
PATH_REQUEST_FIRST_WAIT_S = 5
PATH_REQUEST_MAX_WAIT_S = 60
# Messages that may wait for a stamp or a path at the same time.
SEND_WORKERS = 2
# Reticulum records the path of an announce shortly after it calls the announce handler.
PATH_RECORD_DELAY_S = 1.0
# Antenna sharing (docs/ANTENNA-RELAY.md): directions of the packets carried over Bluetooth,
# and how often silent neighbors are detached.
TUNNEL_KINDS = ("to_antenna", "from_antenna")
RELAY_PRUNE_S = 30
# How often the visits to the propagation node are looked at (meshmo_mailbox).
MAILBOX_TICK_S = 30
# Address exchange v2 (docs/LXMF-ADDRESS-EXCHANGE.md): type, version, delivery hash, RNS
# public key, then an Ed25519 signature binding the address to both Noise static keys.
EXCHANGE_TYPE = 0xFA
EXCHANGE_VERSION = 0x02
EXCHANGE_CONTEXT = b"meshmo-lxmf-bind-v2"
# Prefix of the marker under which Reticulum remembers an exchanged identity.
EXCHANGE_MARKER = b"meshmo-lxmf-address-exchange"
EXCHANGE_HASH_LENGTH = 16
EXCHANGE_KEY_LENGTH = 64
EXCHANGE_SIGNATURE_LENGTH = 64
EXCHANGE_LENGTH = 2 + EXCHANGE_HASH_LENGTH + EXCHANGE_KEY_LENGTH + EXCHANGE_SIGNATURE_LENGTH
NOISE_KEY_LENGTH = 32


def wire_fields(message_id):
    return {LXMF.FIELD_CUSTOM_META: {META_KEY: str(UUID(message_id)).upper()}}


def received_id(message):
    meta = message.fields.get(LXMF.FIELD_CUSTOM_META) if isinstance(message.fields, dict) else None
    if isinstance(meta, dict):
        value = meta.get(META_KEY)
        if isinstance(value, str) and len(value) == UUID_TEXT_LENGTH:
            try:
                return str(UUID(value)).upper()
            except ValueError:
                pass
    return message.hash.hex()


def announce_is_due(last_announce, now):
    """True when a private message should be preceded by a new announce."""
    return last_announce is None or now - last_announce >= RESEND_ANNOUNCE_AFTER_S


def valid_address(address):
    return (isinstance(address, str) and len(address) == ADDRESS_LENGTH
            and all(c in "0123456789abcdef" for c in address))


def exchange_matches(destination_hash, public_key):
    """True when destination_hash is the lxmf.delivery destination of public_key."""
    destination_hash, public_key = bytes(destination_hash), bytes(public_key)
    if len(destination_hash) != EXCHANGE_HASH_LENGTH or len(public_key) != EXCHANGE_KEY_LENGTH:
        return False
    identity = RNS.Identity(create_keys=False)
    if not identity.load_public_key(public_key):
        return False
    return RNS.Destination.hash(identity, "lxmf", "delivery") == destination_hash


def exchange_signed_data(sender_noise_key, recipient_noise_key, destination_hash):
    """Bytes covered by the exchange signature, in the order of the specification."""
    sender_noise_key, recipient_noise_key = bytes(sender_noise_key), bytes(recipient_noise_key)
    destination_hash = bytes(destination_hash)
    if (len(sender_noise_key) != NOISE_KEY_LENGTH or len(recipient_noise_key) != NOISE_KEY_LENGTH
            or len(destination_hash) != EXCHANGE_HASH_LENGTH):
        raise ValueError("Invalid exchange key or hash length")
    return EXCHANGE_CONTEXT + sender_noise_key + recipient_noise_key + destination_hash


def sign_exchange(identity, sender_noise_key, recipient_noise_key):
    """The 146-byte exchange v2 that identity sends over the Noise session between both keys.
    The app signs in Kotlin (MeshmoLxmfIdentity); the tests hold both to the same bytes."""
    destination_hash = RNS.Destination.hash(identity, "lxmf", "delivery")
    signature = identity.sign(exchange_signed_data(sender_noise_key, recipient_noise_key, destination_hash))
    return (bytes([EXCHANGE_TYPE, EXCHANGE_VERSION]) + destination_hash
            + identity.get_public_key() + signature)


def exchange_verify(payload, sender_noise_key, recipient_noise_key):
    """(destination hash, public key) of a valid exchange v2, or None.

    sender_noise_key is the static key of the Noise session that decrypted the payload,
    recipient_noise_key our own. Anything else than an exact v2 is refused (v1 included).
    """
    try:
        payload = bytes(payload)
        sender_noise_key, recipient_noise_key = bytes(sender_noise_key), bytes(recipient_noise_key)
    except (TypeError, ValueError):
        return None
    if (len(payload) != EXCHANGE_LENGTH or payload[0] != EXCHANGE_TYPE or payload[1] != EXCHANGE_VERSION
            or len(sender_noise_key) != NOISE_KEY_LENGTH or len(recipient_noise_key) != NOISE_KEY_LENGTH):
        return None
    destination_hash = payload[2:2 + EXCHANGE_HASH_LENGTH]
    public_key = payload[2 + EXCHANGE_HASH_LENGTH:2 + EXCHANGE_HASH_LENGTH + EXCHANGE_KEY_LENGTH]
    signature = payload[-EXCHANGE_SIGNATURE_LENGTH:]
    if not exchange_matches(destination_hash, public_key):
        return None
    identity = RNS.Identity(create_keys=False)
    if not identity.load_public_key(public_key):
        return None
    signed = exchange_signed_data(sender_noise_key, recipient_noise_key, destination_hash)
    if not identity.validate(signature, signed):
        return None
    return destination_hash, public_key


def received_time_ms(timestamp, now_ms):
    """A received LXMF timestamp in milliseconds; a date in the future becomes now_ms."""
    try:
        value = float(timestamp)
    except (TypeError, ValueError, OverflowError):
        return now_ms
    if not math.isfinite(value) or value <= 0 or value >= now_ms / 1000:
        return now_ms
    return int(value * 1000)


def fits_one_packet(text, fields):
    """True when an LXMF message with this content fits in one encrypted packet.

    Same size rule as LXMessage.pack in lxmf 1.3.2 (content after the timestamp and the
    msgpack overhead, against ENCRYPTED_PACKET_MAX_CONTENT). A stamp required by the
    recipient can still push it over: LXMF then switches to DIRECT itself.
    """
    payload = [time.time(), b"", text.encode("utf-8"), fields]
    size = (len(msgpack.packb(payload)) - LXMF.LXMessage.TIMESTAMP_SIZE
            - LXMF.LXMessage.STRUCT_OVERHEAD)
    return size <= LXMF.LXMessage.ENCRYPTED_PACKET_MAX_CONTENT


def remember_exchange(destination_hash, public_key):
    """Check an address received inside a Noise session and make it reachable.

    Reticulum then knows the identity behind the address as if it had heard its
    announce, so a message can leave before any announce crosses the radio.
    Returns the address in hex, or None when the hash and key do not match.
    """
    destination_hash, public_key = bytes(destination_hash), bytes(public_key)
    if not exchange_matches(destination_hash, public_key):
        return None
    known = RNS.Identity.recall(destination_hash)
    # Keep an announce already heard for this key: it carries the stamp cost.
    if known is None or known.get_public_key() != public_key:
        marker = RNS.Identity.full_hash(EXCHANGE_MARKER + destination_hash)
        RNS.Identity.remember(marker, destination_hash, public_key)
    return destination_hash.hex()


def prepare_storage(root):
    """Create the storage directory, readable by the app only."""
    root.mkdir(mode=0o700, parents=True, exist_ok=True)
    os.chmod(root, 0o700)
    interfaces = root / "interfaces"
    interfaces.mkdir(mode=0o700, exist_ok=True)
    return interfaces


def build_config(options):
    lines = [
        "[reticulum]",
        "share_instance = No",
        "enable_transport = No",
        "panic_on_interface_error = No",
        "[stamps]",
        f"destination_value = {STAMP_VALUE}",
        "[interfaces]",
    ]
    port = options.get("debug_tcp_port")
    if port is not None:
        if options.get("debug") is not True:
            raise ValueError("The TCP interface exists in debug builds only")
        port = int(port)
        if port not in DEBUG_TCP_PORTS:
            raise ValueError("Invalid debug TCP port")
        lines += ["[[Meshmo debug TCP]]", "type = TCPServerInterface", "enabled = Yes",
                  f"listen_ip = {DEBUG_TCP_HOST}", f"listen_port = {port}"]
    radio = options.get("rnode")
    if radio is not None:
        lines += meshmo_rnode.config_section("Meshmo RNode", radio)
    return "\n".join(lines) + "\n"


def load_identity(key):
    """The stored identity, or a new one when key is None."""
    if key is None:
        return RNS.Identity()
    identity = RNS.Identity.from_bytes(bytes(key))
    if identity is None:
        raise ValueError("Stored LXMF identity is invalid")
    return identity


class Peer:
    """One LXMF delivery identity. Reticulum allows a single instance per process."""

    def __init__(self, directory, identity_key, options_json, callback, rnode_link=None):
        options = json.loads(options_json)
        root = Path(directory)
        interfaces = prepare_storage(root)
        (root / "config").write_text(build_config(options), encoding="utf-8")
        self.has_radio = options.get("rnode") is not None
        if self.has_radio:
            meshmo_rnode.install_loader(interfaces)
            meshmo_rnode.attach_stream(rnode_link)

        self.identity = load_identity(identity_key)
        self.callback = callback
        self.announce_interval = max(MIN_ANNOUNCE_INTERVAL_S,
                                     int(options.get("announce_interval", DEFAULT_ANNOUNCE_INTERVAL_S)))
        self.stopped = threading.Event()
        self.outbox = ThreadPoolExecutor(max_workers=SEND_WORKERS)

        loglevel = RNS.LOG_INFO if options.get("debug") is True else RNS.LOG_ERROR
        # Reticulum and LXMRouter install signal handlers: construct them on the
        # thread that started Python.
        self.rns = RNS.Reticulum(configdir=str(root), loglevel=loglevel)
        self.router = LXMF.LXMRouter(storagepath=str(root))
        self.local = self.router.register_delivery_identity(self.identity)
        self.address = self.local.hash.hex()
        self.router.register_delivery_callback(self._receive)
        # Public antenna room (docs/PUBLIC-ROOM-ANTENNA.md), on from the start of the transport.
        self.room = meshmo_room.Room(self.identity, self._room_received)
        # Antenna sharing over Bluetooth (docs/ANTENNA-RELAY.md): neighbors that use our
        # antenna, and the antenna of a neighbor we use when we have none. Kotlin carries
        # the packets inside Noise sessions; one thread hands them to Reticulum in order.
        self.relay = meshmo_relay.Relay(lambda peer, data: self._tunnel_out("from_antenna", peer, data))
        self.uplink = meshmo_relay.UplinkInterface(lambda peer, data: self._tunnel_out("to_antenna", peer, data))
        self.rns._add_interface(self.uplink)
        self.tunnel = queue.Queue()
        threading.Thread(target=self._tunnel_reader, daemon=True, name="MeshmoRelay").start()
        # Messages for absent people (docs/ANTENNA-MAILBOX.md).
        self.mailbox = meshmo_mailbox.Mailbox(self.router, self.identity, str(root / "mailbox"))
        # What Reticulum reads on an announce handler: the announces to pass to
        # received_announce(), path responses included.
        self.aspect_filter = "lxmf.delivery"
        self.receive_path_responses = True
        RNS.Transport.register_announce_handler(self)
        self._status = None
        self.last_announce = None
        self._stats = None
        threading.Thread(target=self._run, daemon=True, name="MeshmoLxmfStatus").start()

    def accept_exchange(self, destination_hash, public_key):
        """Address (hex) of a key read from a QR code or a room message, now reachable
        without announce, or None. Exchanges received over Noise go through
        accept_signed_exchange."""
        if self.stopped.is_set():
            return None
        return remember_exchange(destination_hash, public_key)

    def accept_signed_exchange(self, payload, sender_noise_key, own_noise_key):
        """Address (hex) of a valid exchange v2 received over Noise, now reachable, or None."""
        if self.stopped.is_set():
            return None
        checked = exchange_verify(payload, sender_noise_key, own_noise_key)
        if checked is None:
            return None
        return remember_exchange(*checked)

    def received_announce(self, destination_hash, announced_identity, app_data):
        threading.Timer(PATH_RECORD_DELAY_S, self._heard, args=(destination_hash.hex(),)).start()

    def _heard(self, address):
        """Someone can be reached: Kotlin sends again what did not reach them earlier."""
        if not self.stopped.is_set() and address != self.address:
            self.callback.reachable(address)

    def stamp_ready(self):
        return self.local.stamp is not None

    def radio_status(self):
        for interface in list(RNS.Transport.interfaces):
            if isinstance(interface, meshmo_rnode.MeshmoRNodeInterface):
                return interface.radio_status()
        return "none"

    def radio_stats(self):
        """(battery percent, airtime percent) of the radio; -1 for a value not reported."""
        for interface in list(RNS.Transport.interfaces):
            if isinstance(interface, meshmo_rnode.MeshmoRNodeInterface):
                battery, airtime = interface.radio_stats()
                return battery, (round(airtime, 1) if airtime >= 0 else -1.0)
        return -1, -1.0

    def set_rnode_link(self, rnode_link):
        """Swap the radio's byte stream while running; None leaves the radio unlinked.

        Returns False when this instance was built without a radio interface: one
        cannot be added to a running Reticulum.
        """
        if not self.has_radio or self.stopped.is_set():
            return False
        meshmo_rnode.attach_stream(rnode_link)
        return True

    def announce(self):
        # Without a stamp, Reticulum queues the announce and computes the stamp
        # in the background; it is persisted once found.
        self.last_announce = time.monotonic()
        self.router.announce(self.local.hash)

    def set_sharing(self, enabled):
        """Lends our antenna to the Meshmo phones around, or stops."""
        if not self.stopped.is_set():
            self.relay.set_enabled(bool(enabled))

    def tunnel_in(self, kind, peer, data):
        """A Reticulum packet received over Bluetooth: to our antenna, or from the antenna
        phone we use."""
        if kind in TUNNEL_KINDS and not self.stopped.is_set():
            self.tunnel.put((kind, str(peer), bytes(data)))

    def set_uplink(self, peer):
        """Uses the antenna of a nearby Meshmo (`peer`), or none."""
        if self.stopped.is_set():
            return
        if peer:
            if self.uplink.attach(str(peer)):
                # The antenna phone learns our address from our announce.
                self.announce()
        else:
            self.uplink.detach()

    def uplink_online(self):
        return self.uplink.online

    def _tunnel_out(self, kind, peer, data):
        if not self.stopped.is_set():
            self.callback.tunnelOut(kind, peer, bytes(data))

    def _tunnel_reader(self):
        while not self.stopped.is_set():
            try:
                kind, peer, data = self.tunnel.get(timeout=1)
            except queue.Empty:
                continue
            # One bad packet must not end the only thread that reads the tunnel.
            try:
                if kind == "to_antenna":
                    self.relay.receive(peer, data)
                else:
                    self.uplink.receive(peer, data)
            except Exception as e:
                RNS.log(f"Relay packet dropped: {e}", RNS.LOG_ERROR)

    def _run(self):
        next_announce = 0
        next_prune = 0
        next_visit = 0
        while not self.stopped.is_set():
            now = time.monotonic()
            if now >= next_prune:
                try:
                    self.relay.prune()
                except Exception as e:
                    RNS.log(f"Relay prune failed: {e}", RNS.LOG_ERROR)
                next_prune = now + RELAY_PRUNE_S
            if now >= next_visit:
                try:
                    self.mailbox.tick()
                except Exception as e:
                    RNS.log(f"Propagation node visit failed: {e}", RNS.LOG_ERROR)
                next_visit = now + MAILBOX_TICK_S
            if now >= next_announce:
                try:
                    self.announce()
                except Exception as e:
                    RNS.log(f"Announce failed: {e}", RNS.LOG_ERROR)
                next_announce = now + self.announce_interval
            self._report_status()
            self._report_radio_stats()
            self.stopped.wait(STATUS_POLL_S)

    # Only cache a sample once Android has accepted it. A failed read or callback
    # must not stop announcements or suppress the next poll.
    def _report_status(self):
        try:
            status = (self.stamp_ready(), self.radio_status())
            if status != self._status:
                self.callback.status(*status)
                self._status = status
        except Exception as e:
            RNS.log(f"Status update failed: {e}", RNS.LOG_ERROR)

    def _report_radio_stats(self):
        try:
            stats = self.radio_stats()
            if stats != self._stats:
                self.callback.radioStats(*stats)
                self._stats = stats
        except Exception as e:
            RNS.log(f"Radio stats update failed: {e}", RNS.LOG_ERROR)

    def _receive(self, message):
        if self.stopped.is_set():
            return
        if not message.signature_validated or not isinstance(message.content, bytes):
            return
        text = message.content.decode("utf-8", errors="replace")
        # The signature was checked with this key: accepting someone new needs it.
        identity = RNS.Identity.recall(message.source_hash)
        # The sender's clock is not trusted: a date in the future becomes the time of receipt.
        self.callback.received(message.source_hash.hex(), received_id(message), text,
                               received_time_ms(message.timestamp, int(time.time() * 1000)),
                               identity.get_public_key().hex() if identity else "")

    def _room_received(self, message):
        if self.stopped.is_set():
            return
        # The public key crosses to Kotlin as hex.
        self.callback.roomMessage(message.id, message.public_key.hex(), message.address,
                                  message.nickname, message.text, message.timestamp)

    def room_post(self, text, nickname, message_id):
        """Posts in the public room; returns a meshmo_room result code."""
        # Posting shows this phone's address, so it waits until the address can be announced.
        if self.stopped.is_set() or not self.stamp_ready():
            return meshmo_room.NOT_READY
        return self.room.post(text, nickname, message_id)

    def send(self, address, text, message_id):
        if not valid_address(address):
            raise ValueError("Invalid LXMF address")
        wire_fields(message_id)  # Validates the id before anything is queued.
        self.outbox.submit(self._resolve_and_send, bytes.fromhex(address), text, message_id)

    def _wait_for_stamp(self, message_id):
        deadline = time.monotonic() + STAMP_WAIT_S
        while not self.stamp_ready():
            if self.stopped.is_set() or not self.callback.pending(message_id):
                return False
            if time.monotonic() > deadline:
                self.callback.delivery(message_id, False)
                return False
            time.sleep(STAMP_POLL_S)
        return True

    def _resolve_identity(self, destination_hash, message_id):
        """Return the identity or stop on cancellation or timeout. Only a timeout reports failure."""
        deadline = time.monotonic() + SEND_TIMEOUT_S
        next_request = 0
        interval = PATH_REQUEST_FIRST_WAIT_S
        while True:
            if self.stopped.is_set() or not self.callback.pending(message_id):
                return None
            identity = RNS.Identity.recall(destination_hash)
            if identity:
                return identity
            now = time.monotonic()
            if now > deadline:
                self.callback.delivery(message_id, False)
                return None
            if now >= next_request:
                RNS.Transport.request_path(destination_hash)
                next_request = now + interval
                interval = min(interval * 2, PATH_REQUEST_MAX_WAIT_S)
            time.sleep(PATH_POLL_S)

    def _resolve_and_send(self, destination_hash, text, message_id):
        try:
            if not self._wait_for_stamp(message_id):
                return
            identity = self._resolve_identity(destination_hash, message_id)
            if identity is None:
                return

            # With a path, use a link only when the text needs more than one packet.
            # Without one, LXMF can ask for a path if the opportunistic send fails.
            method = LXMF.LXMessage.OPPORTUNISTIC
            if RNS.Transport.has_path(destination_hash) and not fits_one_packet(text, wire_fields(message_id)):
                method = LXMF.LXMessage.DIRECT
            destination = RNS.Destination(identity, RNS.Destination.OUT, RNS.Destination.SINGLE,
                                          "lxmf", "delivery")
            message = LXMF.LXMessage(destination, self.local, text, fields=wire_fields(message_id),
                                     desired_method=method)
            message.register_delivery_callback(lambda _: self.callback.delivery(message_id, True))
            # Called by LXMF while it works through its queue: the deposit goes on its own thread.
            message.register_failed_callback(lambda _: threading.Thread(
                target=self._deposit, args=(destination, text, message_id), daemon=True).start())
            # A receiver needs our signed announce to verify the first message; repeating it
            # before every message would double the airtime.
            if announce_is_due(self.last_announce, time.monotonic()):
                self.announce()
            self.router.handle_outbound(message)
        except Exception as e:
            RNS.log(f"LXMF send failed: {e}", RNS.LOG_ERROR)
            self.callback.delivery(message_id, False)

    def _deposit(self, destination, text, message_id):
        """The recipient did not answer: leaves the message with the propagation node, if any."""
        def result(stored):
            if stored:
                self.callback.stored(message_id)
            else:
                self.callback.delivery(message_id, False)
        # Not pending any more: it arrived by another way, or was given up.
        if self.stopped.is_set() or not self.callback.pending(message_id):
            return
        try:
            if not self.mailbox.deposit(destination, self.local, text, wire_fields(message_id), message_id, result):
                result(False)
        except Exception as e:
            RNS.log(f"Deposit failed: {e}", RNS.LOG_ERROR)
            result(False)

    def shutdown(self):
        """Stop traffic and flush Reticulum state. Reticulum cannot restart in this process."""
        self.stopped.set()
        self.outbox.shutdown(wait=False, cancel_futures=True)
        self.mailbox.close()
        self.relay.set_enabled(False)
        self.uplink.detach()
        meshmo_rnode.attach_stream(None)
        for step in (self.router.exit_handler, RNS.Reticulum.exit_handler):
            try:
                step()
            except Exception as e:
                RNS.log(f"Shutdown step failed: {e}", RNS.LOG_ERROR)
