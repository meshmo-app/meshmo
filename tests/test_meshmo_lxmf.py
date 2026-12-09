"""LXMF address exchange v2 and private message rules (docs/LXMF-ADDRESS-EXCHANGE.md).

Needs rns 1.6.2 and lxmf 1.3.2 (no network, no Reticulum instance):
    <venv>/bin/python -m unittest tests/test_meshmo_lxmf.py
"""
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/android/python"))

import LXMF  # noqa: E402
import RNS  # noqa: E402
import meshmo_lxmf as lxmf  # noqa: E402
import meshmo_rnode as rnode  # noqa: E402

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


class ExchangeV2(unittest.TestCase):
    def setUp(self):
        self.identity = RNS.Identity.from_bytes(VECTOR_PRIVATE_KEY)

    def test_shared_vector_is_reproduced_byte_for_byte(self):
        payload = lxmf.exchange_payload(self.identity, VECTOR_SENDER_NOISE, VECTOR_RECIPIENT_NOISE)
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
        payload = lxmf.exchange_payload(identity, own, remote)
        checked = lxmf.exchange_verify(payload, own, remote)
        self.assertEqual(checked[0], RNS.Destination.hash(identity, "lxmf", "delivery"))
        self.assertEqual(checked[1], identity.get_public_key())


class ReceivedTime(unittest.TestCase):
    def test_future_dates_become_the_time_of_receipt(self):
        now = 1_800_000_000_000
        self.assertEqual(lxmf.received_time_ms(1_700_000_000.5, now), 1_700_000_000_500)
        self.assertEqual(lxmf.received_time_ms(1_900_000_000, now), now)
        for bad in (float("nan"), float("inf"), -1, 0, None, "x"):
            self.assertEqual(lxmf.received_time_ms(bad, now), now, bad)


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


class AirtimeLimits(unittest.TestCase):
    def test_both_echoes_are_required(self):
        self.assertTrue(rnode.airtime_limits_confirmed(10.0, 25.0))
        for long_limit, short_limit in ((None, 25.0), (10.0, None), (None, None), (100.0, 25.0),
                                        (10.0, 100.0), (25.0, 10.0), (9.99, 25.0)):
            self.assertFalse(rnode.airtime_limits_confirmed(long_limit, short_limit), (long_limit, short_limit))

    def test_validation_fails_closed_without_the_echoes(self):
        upstream = rnode.RNodeInterface.validateRadioState
        rnode.RNodeInterface.validateRadioState = lambda self: True
        self.addCleanup(setattr, rnode.RNodeInterface, "validateRadioState", upstream)
        wait = rnode.AIRTIME_ECHO_WAIT_S
        rnode.AIRTIME_ECHO_WAIT_S = 0.1
        self.addCleanup(setattr, rnode, "AIRTIME_ECHO_WAIT_S", wait)

        def interface(long_limit, short_limit):
            radio = object.__new__(rnode.MeshmoRNodeInterface)
            radio.txpower, radio.r_txpower = 22, 22
            radio.r_lt_alock, radio.r_st_alock = long_limit, short_limit
            radio.name = "test"
            return radio

        self.assertTrue(interface(10.0, 25.0).validateRadioState())
        self.assertFalse(interface(None, None).validateRadioState())
        self.assertFalse(interface(10.0, None).validateRadioState())
        self.assertFalse(interface(100.0, 25.0).validateRadioState())

    def test_profile_must_ask_for_the_required_limits(self):
        profile = {"frequency": 869525000, "bandwidth": 250000, "txpower": 22, "spreadingfactor": 11,
                   "codingrate": 5, "airtime_limit_long": 10.0, "airtime_limit_short": 25.0}
        self.assertEqual(rnode.check_radio(profile)["airtime_limit_long"], 10.0)
        for key, value in (("airtime_limit_long", 50.0), ("airtime_limit_short", 100.0)):
            with self.assertRaises(ValueError):
                rnode.check_radio({**profile, key: value})


if __name__ == "__main__":
    unittest.main()
