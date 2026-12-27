"""Messages for absent recipients, through LXMF propagation nodes (docs/ANTENNA-MAILBOX.md).

A propagation node is a box that stays on, with an antenna and LXMF's own daemon (lxmd). It
announces itself, keeps the encrypted messages it is given and hands them to their recipient
when they ask. This module is only its client: a phone deposits and fetches, and never keeps
messages for others.

The same module runs in both apps.
"""
import os
import threading
import time

import LXMF
import RNS
import RNS.vendor.umsgpack as msgpack

ADDRESS_BYTES = RNS.Identity.TRUNCATED_HASHLENGTH // 8
# Deposits need a proof of work as costly as the node asks. More than an announce of our own
# would keep a phone busy for minutes, so such a node is ignored.
MAX_COST = 24
# Soon after a node is first heard, then at a slow pace: each visit is a link over LoRa.
FIRST_FETCH_DELAY = 20
FETCH_INTERVAL = 30 * 60
# A visit that found no path or no answer is tried again sooner, a few times.
RETRY_INTERVAL = 5 * 60
MAX_FAILURES = 4
# A visit still running after this long has failed.
FETCH_TIMEOUT = 5 * 60
# Messages remembered as deposited, so that the app sending one again does not store it twice.
MAX_DEPOSITED = 1000
# Reticulum records the path of an announce shortly after it calls the announce handler.
PATH_RECORD_DELAY = 1.0

ROUTER = LXMF.LXMRouter
IDLE_STATES = (ROUTER.PR_IDLE, ROUTER.PR_COMPLETE)


def node_cost(app_data):
    """What a propagation node asks for a deposit, or None when it takes none."""
    if not isinstance(app_data, bytes) or not LXMF.LXMF.pn_announce_data_is_valid(app_data):
        return None
    if msgpack.unpackb(app_data)[2] is not True:
        return None
    return float(LXMF.LXMF.pn_stamp_cost_from_app_data(app_data))


class Mailbox:
    """Chooses the nearest propagation node, deposits messages there and fetches ours."""

    def __init__(self, router, identity, path):
        self.router = router
        self.identity = identity
        # The chosen node is remembered here, inside the storage the app deletes on a wipe.
        self.path = path
        self.lock = threading.Lock()
        self.node = None
        # How far the chosen node was when last heard.
        self.hops = RNS.Transport.PATHFINDER_M
        self.next_fetch = 0
        self.fetching_since = None
        self.failures = 0
        self.deposited = {}
        self.closed = False
        # What Reticulum reads on an announce handler.
        self.aspect_filter = "lxmf.propagation"
        self.receive_path_responses = True
        self._load()
        RNS.Transport.register_announce_handler(self)

    def _load(self):
        try:
            with open(self.path, "rb") as file:
                node = file.read(ADDRESS_BYTES + 1)
        except OSError:
            return
        if len(node) == ADDRESS_BYTES:
            self._use(node)

    def _use(self, node):
        self.node = node
        self.hops = RNS.Transport.PATHFINDER_M
        self.failures = 0
        self.fetching_since = None
        self.next_fetch = time.monotonic() + FIRST_FETCH_DELAY
        if node is None:
            self.router.outbound_propagation_node = None
        else:
            self.router.set_outbound_propagation_node(node)

    def _save(self):
        try:
            if self.node is None:
                os.remove(self.path)
            else:
                with open(self.path, "wb") as file:
                    file.write(self.node)
        except OSError:
            # Only a memory from one start to the next: the node will announce itself again.
            pass

    def received_announce(self, destination_hash, announced_identity, app_data):
        threading.Timer(PATH_RECORD_DELAY, self._heard, args=(destination_hash, app_data)).start()

    def _heard(self, destination_hash, app_data):
        cost = node_cost(app_data)
        usable = cost is not None and cost <= MAX_COST
        hops = RNS.Transport.hops_to(destination_hash)
        with self.lock:
            if self.closed:
                return
            if destination_hash == self.node:
                if usable:
                    self.hops = hops
                    # Heard again after failed visits: worth another one.
                    if self.failures:
                        self.failures = 0
                        self.next_fetch = time.monotonic() + FIRST_FETCH_DELAY
                    return
                self._use(None)
            elif usable and (self.node is None or hops < self.hops):
                self._use(destination_hash)
                self.hops = hops
            else:
                return
            self._save()

    def tick(self, now=None):
        """Called now and then by the app's own loop: visits the node when it is time."""
        now = time.monotonic() if now is None else now
        with self.lock:
            if self.closed or self.node is None:
                return
            if self.fetching_since is not None:
                self._follow_visit(now)
                return
            link = self.router.outbound_propagation_link
            if now < self.next_fetch or not self._online():
                # The link of a finished deposit.
                if link is not None:
                    self._hang_up()
                return
            if link is not None and link.status != RNS.Link.ACTIVE:
                return
            self.fetching_since = now
        self.router.request_messages_from_propagation_node(self.identity)

    def _follow_visit(self, now):
        state = self.router.propagation_transfer_state
        if state not in IDLE_STATES:
            if state < ROUTER.PR_COMPLETE and now - self.fetching_since < FETCH_TIMEOUT:
                return
            self.failures += 1
            if self.failures >= MAX_FAILURES:
                # Gone or moved away: the next node heard is chosen, this one included.
                self._use(None)
                self._save()
                self._hang_up()
                return
            self.next_fetch = now + RETRY_INTERVAL
        else:
            self.failures = 0
            self.next_fetch = now + FETCH_INTERVAL
        self.fetching_since = None
        self._hang_up()

    def _hang_up(self):
        """Closes the link, which would otherwise be kept alive over the radio, unless a
        deposit is using it."""
        waiting = [message for message in list(self.router.pending_outbound)
                   if message.desired_method == LXMF.LXMessage.PROPAGATED]
        if not waiting:
            self.router.cancel_propagation_node_requests()

    @staticmethod
    def _online():
        return any(interface.online for interface in list(RNS.Transport.interfaces))

    def deposit(self, destination, source, text, fields, message_id, result):
        """Leaves a message that could not be delivered with the node.

        False when there is no node. Otherwise result(stored) is called once, later, with
        True as soon as the node has the message: its recipient has not read it yet.
        """
        with self.lock:
            if self.closed or self.node is None:
                return False
            known = message_id in self.deposited
        if known:
            result(True)
            return True

        def stored(_):
            with self.lock:
                self.deposited[message_id] = True
                while len(self.deposited) > MAX_DEPOSITED:
                    del self.deposited[next(iter(self.deposited))]
            result(True)

        message = LXMF.LXMessage(destination, source, text, fields=fields,
                                 desired_method=LXMF.LXMessage.PROPAGATED)
        # LXMF calls the delivery callback when the node has the message.
        message.register_delivery_callback(stored)
        message.register_failed_callback(lambda _: result(False))
        self.router.handle_outbound(message)
        return True

    def close(self):
        """Stops for good (wipe or shutdown)."""
        with self.lock:
            self.closed = True
            self.node = None
            self.deposited.clear()
        self.router.outbound_propagation_node = None
