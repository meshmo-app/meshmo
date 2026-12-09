#!/usr/bin/env python3
"""Local peer of the public antenna room (docs/PUBLIC-ROOM-ANTENNA.md), rns 1.6.2.

Listens on TCP 127.0.0.1:PORT, posts a signed "passmot-room-<hex>" message every
3 seconds and exits once a client answers "reply:<same text>" in the room.
"""
import argparse
import secrets
import struct
import tempfile
import time
import uuid
from pathlib import Path

import RNS

CONTEXT = b"meshmo-room-v1"


def encode(identity, nickname, text):
    nick = nickname.encode()[:24]
    body = (bytes([1]) + uuid.uuid4().bytes + struct.pack(">Q", int(time.time() * 1000))
            + identity.get_public_key() + bytes([len(nick)]) + nick + text.encode())
    return body + identity.sign(CONTEXT + body)


def decode(data):
    if len(data) < 1 + 16 + 8 + 64 + 1 + 1 + 64 or data[0] != 1:
        return None
    body, signature = data[:-64], data[-64:]
    length = body[89]
    if 90 + length >= len(body):
        return None
    sender = RNS.Identity(create_keys=False)
    sender.load_public_key(body[25:89])
    if not sender.validate(signature, CONTEXT + body):
        return None
    return body[90:90 + length].decode(), body[90 + length:].decode()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", required=True, type=int)
    args = parser.parse_args()
    root = Path(tempfile.mkdtemp(prefix="meshmo-room-peer-"))
    (root / "config").write_text(
        "[reticulum]\nshare_instance = No\nenable_transport = No\n[interfaces]\n[[Loopback]]\n"
        f"enabled = Yes\ntype = TCPServerInterface\nlisten_ip = 127.0.0.1\nlisten_port = {args.port}\n",
        encoding="utf-8")
    RNS.Reticulum(configdir=str(root), loglevel=RNS.LOG_ERROR)
    challenge = "passmot-room-" + secrets.token_hex(8)
    answered = []

    def received(data, packet):
        message = decode(data)
        if message:
            print(f"Received signed room message from {message[0]!r}: {message[1]!r}", flush=True)
            if message[1] == "reply:" + challenge:
                answered.append(message)

    inbound = RNS.Destination(None, RNS.Destination.IN, RNS.Destination.PLAIN, "meshmo", "room", "v1")
    inbound.set_packet_callback(received)
    outbound = RNS.Destination(None, RNS.Destination.OUT, RNS.Destination.PLAIN, "meshmo", "room", "v1")
    print(f"Room {inbound.hash.hex()} on port {args.port}", flush=True)
    me = RNS.Identity()
    deadline = time.monotonic() + 300
    while time.monotonic() < deadline and not answered:
        RNS.Packet(outbound, encode(me, "Python", challenge)).send()
        time.sleep(3)
    if not answered:
        raise TimeoutError("No reply in the room within 300 seconds")
    print("Room exchange confirmed in both directions", flush=True)


if __name__ == "__main__":
    main()
