"""Antenna sharing over Bluetooth (docs/ANTENNA-RELAY.md): what the antenna side lends and to
whom, and what the neighbor side accepts. The same module runs in both apps.

Needs rns 1.6.2 (no network, no Reticulum instance):
    <venv>/bin/python -m unittest tests/test_brand_relay.py
tests/relay_three_peers.py runs the three phones with real Reticulum instances.
"""
from pathlib import Path
import sys
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/ios-python"))
sys.path.insert(0, str(ROOT / "overlay/android/python"))

import RNS  # noqa: E402
import brand_relay  # noqa: E402
import meshmo_relay  # noqa: E402

PACKET = bytes(40)


class Defaults:
    """Stands in for the Reticulum instance an interface asks for its default limits."""

    def __getattr__(self, name):
        return lambda: 0


def keep_transport_setting(test):
    """Reticulum holds this setting for the whole process, from its start on."""
    for patcher in (mock.patch.object(RNS.Reticulum, "_Reticulum__transport_enabled", False, create=True),
                    mock.patch.object(RNS.Transport, "unused_path_linger", RNS.Transport.unused_path_linger)):
        patcher.start()
        test.addCleanup(patcher.stop)


def without_instance(test):
    patcher = mock.patch.object(RNS.Reticulum, "get_instance", staticmethod(Defaults))
    patcher.start()
    test.addCleanup(patcher.stop)


class Relay(unittest.TestCase):
    def setUp(self):
        without_instance(self)
        keep_transport_setting(self)
        self.sent = []
        self.inbound = []
        patcher = mock.patch.object(RNS.Transport, "inbound", lambda data, interface: self.inbound.append((data, interface)))
        patcher.start()
        self.addCleanup(patcher.stop)
        self.interfaces = mock.patch.object(RNS.Transport, "interfaces", [])
        self.clients = mock.patch.object(RNS.Transport, "local_client_interfaces", [])
        self.interfaces.start()
        self.clients.start()
        self.addCleanup(self.interfaces.stop)
        self.addCleanup(self.clients.stop)
        self.relay = brand_relay.Relay(lambda peer, data: self.sent.append((peer, data)))

    def test_nothing_is_lent_until_sharing_is_on(self):
        self.assertFalse(self.relay.receive("aa11", PACKET))
        self.assertEqual(self.inbound, [])
        self.assertEqual(RNS.Transport.interfaces, [])

    def test_the_phone_relays_only_while_it_shares(self):
        self.assertFalse(RNS.Reticulum.transport_enabled())
        self.relay.set_enabled(True)
        # Reticulum reads it under a name of its own, which an update may change.
        self.assertTrue(RNS.Reticulum.transport_enabled())
        self.assertEqual(RNS.Transport.unused_path_linger, RNS.Transport.UNUSED_PATH_LINGER)
        self.relay.set_enabled(False)
        self.assertFalse(RNS.Reticulum.transport_enabled())
        self.assertEqual(RNS.Transport.unused_path_linger, RNS.Transport.UNUSED_PATH_LINGER_LEAF)

    def test_a_neighbor_becomes_a_local_client(self):
        self.relay.set_enabled(True)
        self.assertTrue(self.relay.receive("aa11", PACKET))
        interface = self.inbound[0][1]
        self.assertIn(interface, RNS.Transport.interfaces)
        self.assertIn(interface, RNS.Transport.local_client_interfaces)
        self.assertTrue(RNS.Transport.is_local_client_interface(interface))
        self.assertEqual(self.relay.count(), 1)
        # Its answers go back to the same neighbor only.
        interface.process_outgoing(b"answer")
        self.assertEqual(self.sent, [("aa11", b"answer")])

    def test_each_neighbor_has_its_own_interface(self):
        self.relay.set_enabled(True)
        self.relay.receive("aa11", PACKET)
        self.relay.receive("bb22", PACKET)
        self.relay.receive("aa11", PACKET)
        self.assertEqual(self.relay.count(), 2)
        self.assertIs(self.inbound[0][1], self.inbound[2][1])
        self.assertIsNot(self.inbound[0][1], self.inbound[1][1])

    def test_sizes_outside_a_reticulum_packet_are_refused(self):
        self.relay.set_enabled(True)
        self.assertFalse(self.relay.receive("aa11", bytes(RNS.Reticulum.HEADER_MINSIZE - 1)))
        self.assertFalse(self.relay.receive("aa11", bytes(brand_relay.FRAME_MTU + 1)))
        self.assertEqual(self.inbound, [])

    def test_a_neighbor_over_its_budget_is_held_back(self):
        self.relay.set_enabled(True)
        for _ in range(brand_relay.RATE_MAX):
            self.assertTrue(self.relay.receive("aa11", PACKET, now=100.0))
        self.assertFalse(self.relay.receive("aa11", PACKET, now=100.0))
        # Another neighbor keeps its own budget, and the first one gets it back later.
        self.assertTrue(self.relay.receive("bb22", PACKET, now=100.0))
        self.assertTrue(self.relay.receive("aa11", PACKET, now=100.0 + brand_relay.RATE_WINDOW))

    def test_stopping_detaches_every_neighbor(self):
        self.relay.set_enabled(True)
        self.relay.receive("aa11", PACKET)
        interface = self.inbound[0][1]
        self.relay.set_enabled(False)
        self.assertEqual(RNS.Transport.interfaces, [])
        self.assertEqual(RNS.Transport.local_client_interfaces, [])
        self.assertFalse(interface.online)
        interface.process_outgoing(b"late")
        self.assertEqual(self.sent, [])

    def test_silent_neighbors_are_detached(self):
        self.relay.set_enabled(True)
        self.relay.receive("aa11", PACKET, now=10.0)
        self.relay.receive("bb22", PACKET, now=10.0 + brand_relay.NEIGHBOR_TIMEOUT)
        self.relay.prune(now=11.0 + brand_relay.NEIGHBOR_TIMEOUT)
        self.assertEqual(list(self.relay.neighbors), ["bb22"])


class Uplink(unittest.TestCase):
    def setUp(self):
        without_instance(self)
        self.sent = []
        self.inbound = []
        patcher = mock.patch.object(RNS.Transport, "inbound", lambda data, interface: self.inbound.append(data))
        patcher.start()
        self.addCleanup(patcher.stop)
        self.uplink = brand_relay.UplinkInterface(lambda peer, data: self.sent.append((peer, data)))

    def test_offline_until_an_antenna_phone_is_chosen(self):
        self.assertFalse(self.uplink.online)
        self.uplink.process_outgoing(PACKET)
        self.assertFalse(self.uplink.receive("aa11", PACKET))
        self.assertEqual((self.sent, self.inbound), ([], []))

    def test_only_the_chosen_antenna_phone_is_heard(self):
        self.assertTrue(self.uplink.attach("aa11"))
        self.assertFalse(self.uplink.attach("aa11"))
        self.assertFalse(self.uplink.receive("bb22", PACKET))
        self.assertTrue(self.uplink.receive("aa11", PACKET))
        self.uplink.process_outgoing(b"out")
        self.assertEqual(self.sent, [("aa11", b"out")])
        self.assertEqual(self.inbound, [PACKET])

    def test_moving_to_another_antenna_phone(self):
        self.uplink.attach("aa11")
        self.assertTrue(self.uplink.attach("bb22"))
        self.assertFalse(self.uplink.receive("aa11", PACKET))
        self.uplink.detach()
        self.assertFalse(self.uplink.online)
        self.uplink.process_outgoing(b"out")
        self.assertEqual(self.sent, [])


class SameOnBothApps(unittest.TestCase):
    def test_android_carries_the_same_module(self):
        ios = (ROOT / "overlay/ios-python/brand_relay.py").read_text()
        android = (ROOT / "overlay/android/python/meshmo_relay.py").read_text()
        self.assertEqual(ios, android)
        self.assertIsNot(brand_relay, meshmo_relay)


if __name__ == "__main__":
    unittest.main()
