"""Messages for absent recipients (docs/ANTENNA-MAILBOX.md): which propagation node a phone
chooses, when it visits it and what it leaves there. The same module runs in both apps.

Needs rns 1.6.2 and lxmf 1.3.2 (no network, no Reticulum instance):
    <venv>/bin/python -m unittest tests/test_brand_mailbox.py
tests/antennas_in_a_row.py runs it against a real propagation node.
"""
import math
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/ios-python"))

import LXMF  # noqa: E402
import RNS  # noqa: E402
import RNS.vendor.umsgpack as msgpack  # noqa: E402
import brand_mailbox as mailbox  # noqa: E402

NEAR = bytes([1]) * 16
FAR = bytes([2]) * 16
MESSAGE_ID = "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE"
ROUTER = LXMF.LXMRouter


def announced(cost=16, accepts=True):
    """The data of a propagation node's announce, as LXMRouter builds it."""
    about = {LXMF.LXMF.PN_META_IMPL_NAME: b"lxmd", LXMF.LXMF.PN_META_VERSION: b"1.3.2"}
    return msgpack.packb([False, 1, accepts, 256, 10240, [math.ceil(cost), 3, 18], about, [cost, 3, 18]])


class Phone(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = folder.name + "/mailbox"
        self.hops = {NEAR: 1, FAR: 3}
        self.now = 1000.0
        self.replace(RNS.Transport, "register_announce_handler")
        self.replace(RNS.Transport, "hops_to", side_effect=self.hops.get)
        self.replace(RNS.Transport, "interfaces", new=[SimpleNamespace(online=True)])
        self.replace(mailbox.time, "monotonic", side_effect=lambda: self.now)
        self.message = self.replace(LXMF, "LXMessage", autospec=True)
        self.router = mock.Mock(outbound_propagation_link=None, pending_outbound=[],
                                propagation_transfer_state=ROUTER.PR_IDLE)
        self.mailbox = self.open()

    def replace(self, target, name, **options):
        patcher = mock.patch.object(target, name, **options)
        self.addCleanup(patcher.stop)
        return patcher.start()

    def open(self):
        return mailbox.Mailbox(self.router, "identity", self.path)

    @property
    def visits(self):
        return self.router.request_messages_from_propagation_node.call_count

    def tick(self, seconds=0):
        self.now += seconds
        self.mailbox.tick()


class ChoosingANode(Phone):
    def test_what_a_node_asks_for(self):
        self.assertEqual(mailbox.node_cost(announced(22.5)), 22.5)
        for refused in (announced(accepts=False), b"", b"noise", None):
            self.assertIsNone(mailbox.node_cost(refused))

    def test_the_nearest_node_is_kept_and_remembered(self):
        self.mailbox._heard(FAR, announced())
        self.assertEqual(self.mailbox.node, FAR)
        self.mailbox._heard(NEAR, announced())
        self.mailbox._heard(FAR, announced())
        self.assertEqual(self.mailbox.node, NEAR)
        self.router.set_outbound_propagation_node.assert_called_with(NEAR)
        self.assertEqual(self.open().node, NEAR)

    def test_a_node_a_phone_cannot_use_is_ignored_or_left(self):
        self.mailbox._heard(NEAR, announced(mailbox.MAX_COST + 1))
        self.assertIsNone(self.mailbox.node)
        self.mailbox._heard(NEAR, announced())
        self.mailbox._heard(NEAR, announced(accepts=False))
        self.assertIsNone(self.mailbox.node)
        self.assertIsNone(self.open().node)

    def test_a_damaged_memory_is_ignored(self):
        Path(self.path).write_bytes(b"short")
        self.assertIsNone(self.open().node)


class Visits(Phone):
    def setUp(self):
        super().setUp()
        self.mailbox._heard(NEAR, announced())

    def visit(self, state):
        """One visit that ends in this state."""
        self.tick()
        self.router.propagation_transfer_state = state
        self.tick(1)

    def test_soon_after_the_node_is_heard_then_at_a_slow_pace(self):
        self.tick()
        self.assertEqual(self.visits, 0)
        self.now += mailbox.FIRST_FETCH_DELAY
        self.visit(ROUTER.PR_COMPLETE)
        self.assertEqual(self.visits, 1)
        self.router.cancel_propagation_node_requests.assert_called_once()
        self.tick(mailbox.FETCH_INTERVAL - 1)
        self.assertEqual(self.visits, 1)
        self.tick(1)
        self.assertEqual(self.visits, 2)

    def test_a_silent_node_is_given_up_after_a_few_visits(self):
        self.now += mailbox.FIRST_FETCH_DELAY
        for visit in range(mailbox.MAX_FAILURES):
            self.assertEqual(self.mailbox.node, NEAR)
            self.visit(ROUTER.PR_NO_PATH)
            self.assertEqual(self.visits, visit + 1)
            self.now += mailbox.RETRY_INTERVAL
        self.assertIsNone(self.mailbox.node)
        self.tick(mailbox.FETCH_INTERVAL)
        self.assertEqual(self.visits, mailbox.MAX_FAILURES)

    def test_a_visit_that_never_ends_has_failed(self):
        self.now += mailbox.FIRST_FETCH_DELAY
        self.visit(ROUTER.PR_RECEIVING)
        self.assertEqual(self.mailbox.failures, 0)
        self.tick(mailbox.FETCH_TIMEOUT)
        self.assertEqual(self.mailbox.failures, 1)

    def test_no_visit_without_an_antenna(self):
        with mock.patch.object(RNS.Transport, "interfaces", [SimpleNamespace(online=False)]):
            self.tick(mailbox.FETCH_INTERVAL)
        self.assertEqual(self.visits, 0)

    def test_the_link_stays_open_while_a_deposit_uses_it(self):
        self.router.outbound_propagation_link = SimpleNamespace(status=RNS.Link.ACTIVE)
        self.router.pending_outbound.append(SimpleNamespace(desired_method=LXMF.LXMessage.PROPAGATED))
        self.tick()
        self.router.cancel_propagation_node_requests.assert_not_called()
        self.router.pending_outbound.clear()
        self.tick()
        self.router.cancel_propagation_node_requests.assert_called_once()


class Deposits(Phone):
    def setUp(self):
        super().setUp()
        self.results = []

    def deposit(self):
        return self.mailbox.deposit("to", "from", "salut", {}, MESSAGE_ID, self.results.append)

    def callback(self, name):
        return getattr(self.message.return_value, name).call_args.args[0]

    def test_nothing_is_left_without_a_node(self):
        self.assertFalse(self.deposit())
        self.router.handle_outbound.assert_not_called()

    def test_a_message_is_left_once(self):
        self.mailbox._heard(NEAR, announced())
        self.assertTrue(self.deposit())
        self.assertIs(self.message.call_args.kwargs["desired_method"], LXMF.LXMessage.PROPAGATED)
        self.router.handle_outbound.assert_called_once_with(self.message.return_value)
        self.assertEqual(self.results, [])
        self.callback("register_delivery_callback")(None)
        self.assertEqual(self.results, [True])
        # The app sent it again and the recipient is still away.
        self.assertTrue(self.deposit())
        self.router.handle_outbound.assert_called_once()
        self.assertEqual(self.results, [True, True])

    def test_a_refused_deposit_is_reported_and_may_be_tried_again(self):
        self.mailbox._heard(NEAR, announced())
        self.deposit()
        self.callback("register_failed_callback")(None)
        self.assertEqual(self.results, [False])
        self.deposit()
        self.assertEqual(self.router.handle_outbound.call_count, 2)

    def test_nothing_goes_on_after_a_wipe(self):
        self.mailbox._heard(NEAR, announced())
        self.mailbox.close()
        self.assertFalse(self.deposit())
        self.mailbox._heard(NEAR, announced())
        self.tick(mailbox.FETCH_INTERVAL)
        self.assertEqual((self.mailbox.node, self.visits), (None, 0))
        self.assertIsNone(self.router.outbound_propagation_node)


class SameOnBothApps(unittest.TestCase):
    def test_android_carries_the_same_module(self):
        self.assertEqual((ROOT / "overlay/ios-python/brand_mailbox.py").read_text(),
                         (ROOT / "overlay/android/python/meshmo_mailbox.py").read_text())


if __name__ == "__main__":
    unittest.main()
