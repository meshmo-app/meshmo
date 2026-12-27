"""Antenna sharing between Meshmo phones over Bluetooth (docs/ANTENNA-RELAY.md).

A phone whose antenna is online lends it to the Meshmo phones around it. The app carries
Reticulum packets inside BitChat Noise sessions; this module hands them to Reticulum.

On the antenna side, each neighbor is attached as a Reticulum local client, the way a
program attaches to a shared instance. Reticulum then forwards that neighbor's packets to the
radio and the answers back.

While the antenna is lent, the phone is also a Reticulum transport node: it repeats the
announces and the packets it hears on the radio, so that messages cross several antennas in a
row. Reticulum keeps announces to a small share of the airtime, and the antenna enforces the
legal limit itself. A phone that lends nothing repeats nothing.

On the neighbor side, the antenna phone is one ordinary interface, moved to another antenna
phone when the first one goes out of range.
"""
import threading
import time

import RNS
from RNS.Interfaces.Interface import Interface

# One Reticulum packet per Noise message, never larger than the network MTU.
FRAME_MTU = RNS.Reticulum.MTU
# Rough throughput of the BitChat mesh. Reticulum derives its link timeouts from it.
BITRATE = 8_000
# A neighbor that sent nothing for this long is detached.
NEIGHBOR_TIMEOUT = 180
# At most RATE_MAX packets per neighbor in RATE_WINDOW seconds go to the radio. A private
# message is about 6 packets (link, proofs, data), a room message 1.
RATE_WINDOW = 60
RATE_MAX = 40


def set_transport(enabled):
    """Turns Reticulum's own relaying on or off while it runs. Reticulum reads this setting
    from its configuration at start only, but asks for it again at each packet."""
    RNS.Reticulum._Reticulum__transport_enabled = enabled
    RNS.Transport.unused_path_linger = (RNS.Transport.UNUSED_PATH_LINGER if enabled
                                        else RNS.Transport.UNUSED_PATH_LINGER_LEAF)


class _SharedAntenna(Interface):
    """What Reticulum expects as the parent of a local client: its shared instance. It
    only keeps the counters Reticulum adds the neighbors' traffic to; it carries nothing."""

    def __init__(self):
        super().__init__()
        self.name = "Antenna lent to neighbors"
        self.is_local_shared_instance = True
        self.clients = 0

    def process_outgoing(self, data):
        pass


class NeighborInterface(Interface):
    """A neighbor attached to our antenna, seen by Reticulum as a local client."""

    AUTOCONFIGURE_MTU = False

    def __init__(self, peer, send, parent):
        super().__init__()
        self.HW_MTU = FRAME_MTU
        self.name = "Meshmo neighbor " + peer[:8]
        self.owner = RNS.Transport
        self.mode = Interface.MODE_FULL
        self.bitrate = BITRATE
        self.IN = True
        self.OUT = True
        self.online = True
        # What Reticulum._add_interface would set; local clients are added without it.
        self.ifac_size = 0
        self.ifac_netname = None
        self.ifac_netkey = None
        self.ifac_identity = None
        self.ifac_key = None
        self.ifac_signature = None
        self.announce_rate_target = None
        self.announce_rate_grace = None
        self.announce_rate_penalty = None
        self.parent_interface = parent
        self.peer = peer
        self.send = send
        self.last_heard = time.monotonic()
        self.sent_times = []

    def admit(self, now):
        """True while this neighbor stays under its packet budget."""
        self.last_heard = now
        self.sent_times = [t for t in self.sent_times if now - t < RATE_WINDOW]
        if len(self.sent_times) >= RATE_MAX:
            return False
        self.sent_times.append(now)
        return True

    def process_incoming(self, data):
        self.owner.inbound(data, self)

    def process_outgoing(self, data):
        if self.online and len(data) <= FRAME_MTU:
            self.txb += len(data)
            self.parent_interface.txb += len(data)
            self.send(self.peer, bytes(data))

    def __str__(self):
        return "NeighborInterface[" + self.name + "]"


class Relay:
    """The antenna side: lends the antenna to the neighbors that send packets, and relays
    between the antennas in radio range."""

    def __init__(self, send):
        self.send = send
        self.parent = _SharedAntenna()
        self.neighbors = {}
        self.lock = threading.Lock()
        self.enabled = False

    def set_enabled(self, enabled):
        self.enabled = bool(enabled)
        set_transport(self.enabled)
        if not self.enabled:
            self.detach_all()

    def receive(self, peer, data, now=None):
        """A Reticulum packet from `peer`. False when it was refused."""
        now = time.monotonic() if now is None else now
        if not self.enabled or not RNS.Reticulum.HEADER_MINSIZE <= len(data) <= FRAME_MTU:
            return False
        with self.lock:
            interface = self.neighbors.get(peer)
            if interface is None:
                interface = NeighborInterface(peer, self.send, self.parent)
                self.neighbors[peer] = interface
                self.parent.clients += 1
                RNS.Transport.add_interface(interface)
                RNS.Transport.local_client_interfaces.append(interface)
            admitted = interface.admit(now)
        if admitted:
            interface.process_incoming(data)
        return admitted

    def detach(self, peer):
        with self.lock:
            interface = self.neighbors.pop(peer, None)
            if interface is None:
                return
            self.parent.clients -= 1
        interface.online = False
        interface.OUT = False
        interface.IN = False
        RNS.Transport.remove_interface(interface)
        if interface in RNS.Transport.local_client_interfaces:
            RNS.Transport.local_client_interfaces.remove(interface)

    def detach_all(self):
        with self.lock:
            peers = list(self.neighbors)
        for peer in peers:
            self.detach(peer)

    def prune(self, now=None):
        """Detaches the neighbors silent for NEIGHBOR_TIMEOUT."""
        now = time.monotonic() if now is None else now
        with self.lock:
            idle = [peer for peer, interface in self.neighbors.items()
                    if now - interface.last_heard > NEIGHBOR_TIMEOUT]
        for peer in idle:
            self.detach(peer)

    def count(self):
        with self.lock:
            return len(self.neighbors)


class UplinkInterface(Interface):
    """The neighbor side: our way to a nearby antenna, through its owner's phone."""

    AUTOCONFIGURE_MTU = False

    def __init__(self, send):
        super().__init__()
        self.HW_MTU = FRAME_MTU
        self.name = "Antenna of a nearby Meshmo"
        self.owner = RNS.Transport
        self.bitrate = BITRATE
        self.IN = True
        self.online = False
        self.send = send
        self.peer = None
        self.lock = threading.Lock()

    def attach(self, peer):
        """Uses the antenna of `peer`. True when it changed."""
        with self.lock:
            changed = self.peer != peer
            self.peer = peer
            self.online = True
        return changed

    def detach(self):
        with self.lock:
            self.peer = None
            self.online = False

    def receive(self, peer, data):
        with self.lock:
            accepted = self.online and peer == self.peer
        if accepted and RNS.Reticulum.HEADER_MINSIZE <= len(data) <= FRAME_MTU:
            self.owner.inbound(data, self)
            return True
        return False

    def process_outgoing(self, data):
        with self.lock:
            peer = self.peer if self.online else None
        if peer is not None and len(data) <= FRAME_MTU:
            self.txb += len(data)
            self.send(peer, bytes(data))

    def __str__(self):
        return "UplinkInterface[" + self.name + "]"
