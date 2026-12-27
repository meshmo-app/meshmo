# Antenna sharing over Bluetooth

A Meshmo phone whose antenna is on line lends it to the Meshmo phones around it. A phone
without an antenna then reaches the Reticulum network through it: private messages by LXMF
and the public room "Plus loin".

Code: `overlay/ios-python/brand_relay.py` (copied as `overlay/android/python/meshmo_relay.py`),
`overlay/ios/BrandRelay.swift`, patch `patches/ios/0037-antenna-sharing.patch`.
Tests: `tests/test_brand_relay.py`, `tests/relay_three_peers.py` (`--both`: neither person has an
antenna), `tests/antennas_in_a_row.py`, `BrandRelayTests`.

## Wire format v1

A BitChat Noise payload, sent inside the established Noise session with the other phone,
with the ordinary session encryption. BitChat clients do not know the type and drop it.

| Byte | Value |
|---|---|
| 0 | `0xFB` (brand type) |
| 1 | `0x01` (version) |
| 2 | kind: `0x01` offer, `0x02` to the antenna, `0x03` from the antenna, `0x04` scanned you |
| 3… | offer and scanned you: nothing. Otherwise one Reticulum packet, 1 to 500 bytes |

Anything else (another version, an unknown kind, a wrong size) is dropped.

Kind `0x04` has nothing to do with antennas: after scanning someone's code in "Scan each
other", the phone tells them, and their scan screen turns to its camera so that they scan
back (BrandScan.swift, BrandScan.kt). It plays no part in verification, which stays BitChat's
own challenge and response. Older Meshmo versions drop it as an unknown kind.

## Antenna phone

- Lends its antenna while the antenna is on line and "Partager mon antenne" is on (default).
- Every 10 seconds, sends an offer to each BitChat peer with an established Noise session,
  and asks peers in direct range without a session for one (at most once a minute each).
- Each neighbor that sends packets becomes a Reticulum *local client*, as a program attached
  to a shared instance. Reticulum forwards its packets to the radio and the answers back, its
  announces once, and the room's PLAIN packets both ways.
- At most 40 packets per neighbor per minute go to the radio. A neighbor silent for 3
  minutes is detached. Blocked people are ignored.

## Several antennas in a row

While it lends its antenna, the phone is a Reticulum transport node: it repeats the announces and
the packets it hears on the radio. Two people out of each other's range then write to each other
through the antennas in between, up to Reticulum's own limit of 128 hops. The routes, the proofs
of delivery and the encryption are Reticulum's; Meshmo adds no format, and any other Reticulum
transport node on the same radio settings can be one of the steps.

- Turning off "Partager mon antenne" stops this relaying too.
- Reticulum gives announces 2 % of the airtime at most, and the antenna enforces the legal limit.
- The public room does not cross antennas (PUBLIC-ROOM-ANTENNA.md).
- Simulated by `tests/antennas_in_a_row.py`, not tried over real antennas.

Messages for people out of reach: ANTENNA-MAILBOX.md.

## Neighbor

- Remembers the offers it receives, with the BitChat hops they crossed (initial TTL minus
  the TTL left). Offers older than 35 seconds or more than 3 hops away are ignored.
- Without its own antenna on line, uses the closest antenna phone, keeping the one in use
  while it is as close as the others.
- Starts Reticulum the first time an antenna phone is found. Its LXMF identity exists since the
  first launch of the app (LXMF-ADDRESS-EXCHANGE.md). When it moves to another antenna phone, it announces
  its address again.
- Its packets travel as kind `0x02`; it accepts kind `0x03` only from the phone it uses.

## What the people around see

- The antenna phone sees which Meshmo peers use its antenna and the Reticulum headers of
  their packets (destination hashes, sizes). Private messages stay encrypted end to end by
  LXMF; room messages are public anyway. It sees the same headers for the radio packets it relays.
- BitChat relays in between see Noise ciphertext only.

## Screens

- Home, "Plus loin": the room with our antenna or a nearby one ("Antenne d'un Meshmo, tout
  près" or "à N téléphones de toi"); greyed with "Pas d'antenne à proximité" otherwise.
- Antenne screen without an antenna: whether a Reticulum antenna is nearby, two ways to join
  Reticulum, the community map (rmap.world), the guide.
- Antenne screen with an antenna: the "Partager mon antenne" switch.
