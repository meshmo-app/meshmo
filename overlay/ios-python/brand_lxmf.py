"""LXMF private messages for the iOS app, behind a small C-callable bridge.

Swift starts CPython, then calls attach() with two C function pointers: emit(json, length)
for events and radio_write(bytes, length) for bytes going to the antenna. attach() answers
with a "bridge" event carrying the addresses of the two Python entry points Swift calls:
command(json, length) and radio_input(bytes, length). Everything else crosses as JSON.

The LXMF identity never touches the disk here: Swift keeps it in the Keychain and passes it
on start. Reticulum's own state (paths, ratchets, stamps) lives in the storage directory
Swift provides, which the app deletes on a panic wipe.
"""
import base64
import ctypes
import json
import math
import queue
import sys
import threading
import time
from uuid import UUID

import RNS.vendor.platformutils as platformutils

if sys.platform == "ios":
    # Reticulum only knows "darwin". Without this, stamp generation takes the multi-process
    # path, and CPython has no _multiprocessing on iOS; "darwin" selects the one-core path.
    # Reticulum asks for the platform each time it needs it, so the replacement holds
    # although the import above has loaded all of RNS.
    platformutils.get_platform = lambda: "darwin"

import LXMF
import RNS

import brand_mailbox
import brand_relay
import brand_rnode

META_KEY = "passmot.message-id.v1"
# A UUID in its text form, as the message id travels in the meta field.
UUID_TEXT_LENGTH = 36
ADDRESS_LENGTH = 32
PUBLIC_KEY_LENGTH = 64
NOISE_KEY_LENGTH = 32
BIND_CONTEXT = b"meshmo-lxmf-bind-v2"
# Prefix of the marker under which Reticulum remembers an exchanged identity.
EXCHANGE_MARKER = b"meshmo-lxmf-address-exchange"
PATH_TIMEOUT = 180
# The first announce's proof of work, which every message waits for: long on a slow phone.
STAMP_TIMEOUT = 15 * 60
# Path requests use airtime on LoRa: the wait between two of them doubles up to a maximum.
PATH_REQUEST_FIRST_WAIT = 5
PATH_REQUEST_MAX_WAIT = 60
SEND_POLL = 0.5
STAMP_POLL = 1
ANNOUNCE_INTERVAL = 30 * 60
PATH_CHECK_INTERVAL = 30
RESEND_ANNOUNCE_AFTER = 5 * 60
# Reticulum records the path of an announce shortly after it calls the announce handler.
PATH_RECORD_DELAY = 1.0
LOG_LEVEL = RNS.LOG_WARNING
TEST_PEER_HOST = "127.0.0.1"
TEST_PEER_ONLINE_TIMEOUT = 15
TEST_PEER_ONLINE_POLL = 0.2
ROOM_ASPECTS = ("meshmo", "room", "v1")
# After a panic wipe, Reticulum and LXMF still run their own threads: their state paths
# point under /dev/null, where no directory can be created, so nothing reaches the disk.
WIPED_PATH = "/dev/null/meshmo-wiped"
# Lowest announce stamp value Reticulum 1.6 accepts by default (DESTINATION_COST).
DESTINATION_STAMP_VALUE = 23.5

OUTPUT = ctypes.CFUNCTYPE(None, ctypes.c_char_p, ctypes.c_size_t)
INPUT = ctypes.CFUNCTYPE(None, ctypes.c_void_p, ctypes.c_size_t)


def wire_fields(message_id):
    return {LXMF.FIELD_CUSTOM_META: {META_KEY: str(UUID(message_id)).upper()}}


def received_id(message):
    # The sender chooses the type of the fields: anything but a dict carries no id.
    meta = message.fields.get(LXMF.FIELD_CUSTOM_META) if isinstance(message.fields, dict) else None
    if isinstance(meta, dict):
        value = meta.get(META_KEY)
        if isinstance(value, str) and len(value) == UUID_TEXT_LENGTH:
            try:
                return str(UUID(value)).upper()
            except ValueError:
                pass
    return message.hash.hex()


def received_timestamp(timestamp, now):
    """A received LXMF timestamp in seconds; anything but a positive finite number becomes now.

    The sender chooses the value, and NaN or infinity cannot be written as JSON.
    """
    try:
        value = float(timestamp)
    except (TypeError, ValueError, OverflowError):
        return now
    if not math.isfinite(value) or value <= 0:
        return now
    return value


def exchange_matches(destination_hash, public_key):
    """True when destination_hash is the lxmf.delivery destination of public_key."""
    if len(destination_hash) != ADDRESS_LENGTH // 2 or len(public_key) != PUBLIC_KEY_LENGTH:
        return False
    identity = RNS.Identity(create_keys=False)
    if not identity.load_public_key(public_key):
        return False
    return RNS.Destination.hash(identity, "lxmf", "delivery") == destination_hash


def binding_valid(destination_hash, public_key, signature, sender, recipient):
    """Checks the v2 exchange signature (docs/LXMF-ADDRESS-EXCHANGE.md) with Reticulum."""
    if len(sender) != NOISE_KEY_LENGTH or len(recipient) != NOISE_KEY_LENGTH:
        return False
    identity = RNS.Identity(create_keys=False)
    if not identity.load_public_key(public_key):
        return False
    return identity.validate(signature, BIND_CONTEXT + sender + recipient + destination_hash)


def remember_exchange(destination_hash, public_key, proof=None):
    """Makes an address received in a Noise session reachable before any LoRa announce.

    Reticulum then knows the identity behind the address as if it had heard its announce.
    Returns False when hash and key differ, or when the exchange signature in `proof` does
    not verify. An address from a scanned code or the Keychain comes without proof.
    """
    if not exchange_matches(destination_hash, public_key):
        return False
    if proof is not None and not binding_valid(destination_hash, public_key, bytes.fromhex(proof["signature"]),
                                               bytes.fromhex(proof["sender"]), bytes.fromhex(proof["recipient"])):
        return False
    known = RNS.Identity.recall(destination_hash)
    # Keep an announce already heard for this key: it carries the stamp cost.
    if known is None or known.get_public_key() != public_key:
        marker = RNS.Identity.full_hash(EXCHANGE_MARKER + destination_hash)
        RNS.Identity.remember(marker, destination_hash, public_key)
    return True


def is_address(value):
    if not isinstance(value, str) or len(value) != ADDRESS_LENGTH:
        return False
    try:
        bytes.fromhex(value)
    except ValueError:
        return False
    return True


CONFIG = (
    "[reticulum]\nshare_instance = No\nenable_transport = No\n"
    "panic_on_interface_error = No\n"
    f"[stamps]\ndestination_value = {DESTINATION_STAMP_VALUE}\n"
    "[interfaces]\n"
)


class Bridge:
    def __init__(self, emit, radio_write):
        self._emit = emit
        self._radio_write = radio_write
        self._entry_points = (INPUT(self._command), INPUT(self._radio_input))
        self._radio_queue = queue.Queue()
        self._tunnel_queue = queue.Queue()
        self.node = None
        self.wiped = False
        # Bytes can arrive before the node exists, or when it failed to start: the readers
        # run from the beginning so that the queues never fill up.
        threading.Thread(target=self._radio_reader, daemon=True).start()
        threading.Thread(target=self._tunnel_reader, daemon=True).start()

    def entry_points(self):
        return {name: ctypes.cast(function, ctypes.c_void_p).value
                for name, function in zip(("command", "radio_input"), self._entry_points)}

    def emit(self, event, **values):
        data = json.dumps({"event": event, **values}).encode("utf-8")
        self._emit(data, len(data))

    def radio_write(self, data):
        self._radio_write(bytes(data), len(data))

    def _command(self, pointer, length):
        if self.wiped:
            return
        try:
            request = json.loads(ctypes.string_at(pointer, length))
            handler = getattr(self, "on_" + request.pop("cmd"))
            handler(**request)
        except Exception as error:
            self.emit("error", message=f"{type(error).__name__}: {error}")

    def _radio_input(self, pointer, length):
        self._radio_queue.put(ctypes.string_at(pointer, length))

    def _radio_reader(self):
        while True:
            data = self._radio_queue.get()
            # This is the only thread that reads the antenna: one bad frame must not end it.
            try:
                if self.node and not self.wiped:
                    self.node.rnode.receive(data)
            except Exception as error:
                self.emit("error", message=f"radio: {type(error).__name__}: {error}")

    def _tunnel_reader(self):
        """Hands the Reticulum packets carried over Bluetooth (brand_relay) to Reticulum, one
        at a time, off the thread Swift calls from."""
        while True:
            kind, peer, data = self._tunnel_queue.get()
            try:
                if self.node and not self.wiped:
                    if kind == "to_antenna":
                        self.node.relay.receive(peer, data)
                    else:
                        self.node.uplink.receive(peer, data)
            except Exception as error:
                self.emit("error", message=f"tunnel: {type(error).__name__}: {error}")

    def on_start(self, storage, identity, settings):
        if self.node:
            return
        try:
            self.node = Node(self, storage, base64.b64decode(identity), settings)
        except Exception as error:
            self.emit("start_failed", message=f"{type(error).__name__}: {error}")
            return
        self.emit("ready", address=self.node.address, public_key=self.node.local.identity.get_public_key().hex(),
                  prepared=self.node.local.stamp is not None)

    def on_send(self, address, text, message_id):
        # The app waits for a "delivery" event for every message it hands over.
        try:
            self.node.send(address, text, message_id)
        except Exception as error:
            self.emit("error", message=f"send: {type(error).__name__}: {error}")
            self.emit("delivery", message_id=message_id, delivered=False)

    def on_remember(self, address, public_key, proof=None):
        if remember_exchange(bytes.fromhex(address), bytes.fromhex(public_key), proof):
            self.node._check_paths({address})
        else:
            self.emit("error", message="Exchanged LXMF address refused")

    def on_wipe(self):
        """Panic wipe: Reticulum stops for good in this process (see Node.wipe)."""
        self.wiped = True
        if self.node:
            self.node.wipe()
        self.emit("wiped")

    def on_watch(self, addresses):
        self.node.watch(addresses)

    def on_radio(self, connected):
        if connected:
            self.node.rnode.link_up()
        else:
            self.node.rnode.link_down()

    def on_room_send(self, data):
        # The app sends nothing more to the room until "room_sent" answers.
        try:
            self.node.room_send(bytes.fromhex(data))
        except Exception as error:
            self.emit("error", message=f"room_send: {type(error).__name__}: {error}")
            self.emit("room_sent", sent=False)

    def on_share(self, enabled):
        """Lends our antenna to the Meshmo phones around, or stops."""
        if not self.node:
            return
        self.node.relay.set_enabled(enabled)

    def on_tunnel_in(self, kind, peer, data):
        if kind in ("to_antenna", "from_antenna"):
            self._tunnel_queue.put((kind, peer, bytes.fromhex(data)))

    def on_uplink(self, peer=None):
        """Uses the antenna of a nearby Meshmo (`peer`), or none."""
        if not self.node:
            return
        self.node.set_uplink(peer)

    def on_tcp(self, port):
        self.node.add_tcp_client(int(port))


class Node:
    def __init__(self, bridge, storage, identity_bytes, settings):
        self.bridge = bridge
        with open(storage + "/config", "w", encoding="utf-8") as config:
            config.write(CONFIG)

        def log(line):
            bridge.emit("log", message=line)

        self.reticulum = RNS.Reticulum(configdir=storage, loglevel=LOG_LEVEL, logdest=log)
        self.router = LXMF.LXMRouter(storagepath=storage + "/lxmf")
        identity = RNS.Identity.from_bytes(identity_bytes)
        if identity is None:
            raise ValueError("Invalid LXMF identity")
        self.local = self.router.register_delivery_identity(identity)
        self.address = self.local.hash.hex()
        self.router.register_delivery_callback(self._received)
        self.watched = set()
        # Watched addresses we can write to, and whether Reticulum has a path to them.
        self.known_paths = {}
        self.lock = threading.Lock()
        self.rnode = brand_rnode.RNodeBLEInterface(bridge.radio_write, self._radio_state, settings.get("radio"),
                                                   on_stats=self._radio_stats)
        self.reticulum._add_interface(self.rnode)
        # Antenna sharing over Bluetooth (docs/ANTENNA-RELAY.md): neighbors that use our
        # antenna, and the antenna of a neighbor we use when we have none.
        self.relay = brand_relay.Relay(lambda peer, data: self._tunnel_out("from_antenna", peer, data))
        self.uplink = brand_relay.UplinkInterface(lambda peer, data: self._tunnel_out("to_antenna", peer, data))
        self.reticulum._add_interface(self.uplink)
        # Public room "Plus loin" (docs/PUBLIC-ROOM-ANTENNA.md): a PLAIN destination, which
        # Reticulum never relays, so it reaches the antennas in direct range only. Swift
        # encodes, signs, checks and filters; Python only carries the packets.
        self.room_in = RNS.Destination(None, RNS.Destination.IN, RNS.Destination.PLAIN, *ROOM_ASPECTS)
        self.room_in.set_packet_callback(self._room_packet)
        self.room_out = RNS.Destination(None, RNS.Destination.OUT, RNS.Destination.PLAIN, *ROOM_ASPECTS)
        self.last_announce = 0
        self.wiped = False
        # What Reticulum reads on an announce handler: the announces to pass to
        # received_announce(), path responses included.
        self.aspect_filter = "lxmf.delivery"
        self.receive_path_responses = True
        RNS.Transport.register_announce_handler(self)
        # Messages for absent people (docs/ANTENNA-MAILBOX.md).
        self.mailbox = brand_mailbox.Mailbox(self.router, identity, storage + "/mailbox")
        threading.Thread(target=self._maintenance, daemon=True).start()
        threading.Thread(target=self._await_stamp, daemon=True).start()

    def _await_stamp(self):
        # The first announce needs a proof of work (value 23.5, about 1 to 2 minutes on one
        # core). Reticulum keeps it in the storage directory, so this happens once per identity.
        while self.local.stamp is None:
            if self.wiped:
                return
            time.sleep(STAMP_POLL)
        self.bridge.emit("prepared")

    def received_announce(self, destination_hash, announced_identity, app_data):
        # Heard again: the app may have messages that did not reach this person earlier.
        threading.Timer(PATH_RECORD_DELAY, self._check_paths, args=({destination_hash.hex()}, True)).start()

    def _tunnel_out(self, kind, peer, data):
        if not self.wiped:
            self.bridge.emit("tunnel_out", kind=kind, peer=peer, data=data.hex())

    def set_uplink(self, peer):
        if peer:
            if self.uplink.attach(peer):
                # The antenna phone learns our address from our announce.
                self._check_watched()
                self.announce()
        else:
            self.uplink.detach()
            self._check_watched()

    def _radio_stats(self, battery, airtime):
        self.bridge.emit("radio_stats", battery=battery, airtime=airtime)

    def _radio_state(self, state, detail):
        self.bridge.emit("radio", state=state, detail=detail)
        if state in ("online", "disconnected"):
            self._check_watched()
        if state == "online":
            self.announce()

    def _maintenance(self):
        while not self.wiped:
            # Announces and path checks must go on after one of them fails.
            try:
                if time.monotonic() - self.last_announce >= ANNOUNCE_INTERVAL:
                    self.announce()
                self._check_watched()
                self.relay.prune()
                self.mailbox.tick()
            except Exception as error:
                self.bridge.emit("error", message=f"maintenance: {type(error).__name__}: {error}")
            time.sleep(PATH_CHECK_INTERVAL)

    def _check_watched(self):
        with self.lock:
            watched = set(self.watched)
        self._check_paths(watched)

    def _check_paths(self, addresses, heard=False):
        """Tells the app which watched addresses it can write to: on a change, or each time
        when the person was just heard."""
        if self.wiped:
            return
        online = any(interface.online for interface in list(RNS.Transport.interfaces))
        for address in addresses:
            with self.lock:
                if address not in self.watched:
                    continue
                destination_hash = bytes.fromhex(address)
                # A remembered identity is enough for an opportunistic packet, as long as
                # some interface can carry it.
                routed = RNS.Transport.has_path(destination_hash)
                known = RNS.Identity.recall(destination_hash) is not None and (routed or online)
                before = self.known_paths.get(address)
                if known:
                    self.known_paths[address] = routed
                else:
                    self.known_paths.pop(address, None)
                changed = before != self.known_paths.get(address)
            if changed or (heard and known):
                self.bridge.emit("path", address=address, known=known, routed=known and routed)

    def announce(self):
        if self.wiped:
            return
        self.last_announce = time.monotonic()
        self.router.announce(self.local.hash)

    def wipe(self):
        """Stops for good: no interface, no destination, no known identity, no disk."""
        self.wiped = True
        RNS.loglevel = RNS.LOG_NONE
        self.mailbox.close()
        self.relay.set_enabled(False)
        self.uplink.detach()
        for interface in list(RNS.Transport.interfaces):
            try:
                interface.detach()
            except Exception:
                pass
            interface.online = False
        RNS.Transport.interfaces.clear()
        for destination in list(RNS.Transport.destinations):
            RNS.Transport.deregister_destination(destination)
        with self.lock:
            self.watched.clear()
            self.known_paths.clear()
        RNS.Transport.path_table.clear()
        RNS.Identity.known_destinations.clear()
        RNS.Identity.known_ratchets.clear()
        for name in ("storagepath", "cachepath", "resourcepath", "identitypath", "interfacepath"):
            setattr(RNS.Reticulum, name, WIPED_PATH)
        for name in ("storagepath", "ratchetpath", "messagepath"):
            if hasattr(self.router, name):
                setattr(self.router, name, WIPED_PATH)

    def watch(self, addresses):
        clean = {a for a in addresses if is_address(a)}
        with self.lock:
            self.watched = clean
            self.known_paths = {a: routed for a, routed in self.known_paths.items() if a in clean}
        self._check_paths(clean)

    def add_tcp_client(self, port):
        from RNS.Interfaces.TCPInterface import TCPClientInterface
        interface = TCPClientInterface(RNS.Transport, {"name": "Local test peer", "target_host": TEST_PEER_HOST,
                                                       "target_port": port})
        self.reticulum._add_interface(interface)
        threading.Thread(target=self._announce_when_online, args=(interface,), daemon=True).start()

    def _announce_when_online(self, interface):
        deadline = time.monotonic() + TEST_PEER_ONLINE_TIMEOUT
        while not interface.online and time.monotonic() < deadline:
            time.sleep(TEST_PEER_ONLINE_POLL)
        self._check_watched()
        self.announce()

    def _room_packet(self, data, packet):
        if 0 < len(data) <= RNS.Packet.PLAIN_MDU:
            self.bridge.emit("room_packet", data=bytes(data).hex())

    def room_send(self, data):
        sent = 0 < len(data) <= RNS.Packet.PLAIN_MDU and \
            any(interface.online for interface in list(RNS.Transport.interfaces)) and \
            RNS.Packet(self.room_out, data).send() is not False
        self.bridge.emit("room_sent", sent=sent)

    def _received(self, message):
        if not message.signature_validated or not isinstance(message.content, bytes):
            return
        try:
            text = message.content.decode("utf-8")
        except UnicodeDecodeError:
            return
        # The signature was checked with this key: accepting someone new needs it.
        identity = RNS.Identity.recall(message.source_hash)
        self.bridge.emit("received", source=message.source_hash.hex(), message_id=received_id(message),
                         text=text, timestamp=received_timestamp(message.timestamp, time.time()),
                         public_key=identity.get_public_key().hex() if identity else "")

    def send(self, address, text, message_id):
        if not is_address(address):
            raise ValueError("Invalid LXMF address")
        fields = wire_fields(message_id)
        destination_hash = bytes.fromhex(address)
        threading.Thread(target=self._send, args=(destination_hash, text, message_id, fields), daemon=True).start()

    def _send(self, destination_hash, text, message_id, fields):
        def delivery(delivered):
            self.bridge.emit("delivery", message_id=message_id, delivered=delivered)

        def not_reached(_):
            # Called by LXMF while it works through its queue: the deposit goes on its own thread.
            threading.Thread(target=self._deposit, args=(destination, text, message_id, fields), daemon=True).start()
        try:
            # Our announce only leaves with its stamp; before that the recipient
            # cannot check our signature.
            deadline = time.monotonic() + STAMP_TIMEOUT
            while self.local.stamp is None:
                if self.wiped or time.monotonic() >= deadline:
                    delivery(False)
                    return
                time.sleep(SEND_POLL)
            deadline = time.monotonic() + PATH_TIMEOUT
            next_request = 0
            interval = PATH_REQUEST_FIRST_WAIT
            # A known identity needs no path: one opportunistic packet goes out on every
            # interface.
            while time.monotonic() < deadline:
                identity = RNS.Identity.recall(destination_hash)
                if identity:
                    break
                if time.monotonic() >= next_request:
                    RNS.Transport.request_path(destination_hash)
                    next_request = time.monotonic() + interval
                    interval = min(interval * 2, PATH_REQUEST_MAX_WAIT)
                time.sleep(SEND_POLL)
            else:
                delivery(False)
                return
            destination = RNS.Destination(identity, RNS.Destination.OUT, RNS.Destination.SINGLE, "lxmf", "delivery")
            # One packet without a link when the message fits. LXMessage.pack() itself turns
            # a message over ENCRYPTED_PACKET_MAX_CONTENT into DIRECT, over a link.
            message = LXMF.LXMessage(destination, self.local, text, fields=fields,
                                     desired_method=LXMF.LXMessage.OPPORTUNISTIC)
            message.register_delivery_callback(lambda _: delivery(True))
            message.register_failed_callback(not_reached)
            # The recipient checks our signature against our announce; repeat it now and then.
            if time.monotonic() - self.last_announce >= RESEND_ANNOUNCE_AFTER:
                self.announce()
            self.router.handle_outbound(message)
        except Exception as error:
            self.bridge.emit("error", message=f"send: {type(error).__name__}: {error}")
            delivery(False)

    def _deposit(self, destination, text, message_id, fields):
        """The recipient did not answer: leaves the message with the propagation node, if any."""
        def result(stored):
            if stored:
                self.bridge.emit("stored", message_id=message_id)
            else:
                self.bridge.emit("delivery", message_id=message_id, delivered=False)
        try:
            if not self.mailbox.deposit(destination, self.local, text, fields, message_id, result):
                result(False)
        except Exception as error:
            self.bridge.emit("error", message=f"deposit: {type(error).__name__}: {error}")
            result(False)


bridge = None


def attach(emit_address, radio_write_address):
    global bridge
    bridge = Bridge(OUTPUT(emit_address), OUTPUT(radio_write_address))
    bridge.emit("bridge", **bridge.entry_points())
