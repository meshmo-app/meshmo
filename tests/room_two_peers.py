#!/usr/bin/env python3
"""Two local peers over the debug TCP interface, running the app's own Python peer.

Peer A (TCP server, as a debug build) posts in the public antenna room and hands B a signed
address exchange v2, as it would inside a Noise session (fixed test Noise keys, through a
file). Peer B receives and verifies the room message, forgets anything it learned about A
from announces, refuses the exchange checked against another session key, accepts it with
the right keys, then sends A a private LXMF message knowing only what the exchange and the
room message carried.

Needs rns 1.6.2 and lxmf 1.3.2:
    <venv>/bin/python tests/room_two_peers.py [--port PORT] [--timeout SECONDS]
"""
import argparse
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import threading
import time
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/android/python"))


class Callback:
    """Stands in for MeshmoLxmf.Callback (Kotlin)."""

    def __init__(self):
        self.private = []
        self.room = []
        self.deliveries = {}
        self.outgoing = set()
        self.event = threading.Event()

    def status(self, stamp_ready, radio):
        pass

    def radioStats(self, battery, airtime):
        pass

    def pending(self, message_id):
        return message_id in self.outgoing

    def delivery(self, message_id, delivered):
        self.deliveries[message_id] = delivered
        self.event.set()

    def received(self, source, message_id, text, timestamp, public_key):
        self.private.append((source, text))
        self.event.set()

    def roomMessage(self, message_id, public_key, address, nickname, text, timestamp):
        self.room.append((message_id, public_key, address, nickname, text, timestamp))
        self.event.set()


def say(role, text):
    print(f"{role}: {text}", flush=True)


def wait_for(callback, condition, deadline):
    while time.monotonic() < deadline:
        if condition():
            return True
        callback.event.wait(0.25)
        callback.event.clear()
    return False


# Stand-ins for the Noise static keys of both phones' session.
NOISE_A = bytes(range(0x40, 0x60))
NOISE_B = bytes(range(0x60, 0x80))


def exchange_file(nonce):
    return Path(tempfile.gettempdir()) / f"meshmo-exchange-{nonce}.bin"


def run(role, port, nonce, timeout):
    import RNS
    import meshmo_lxmf
    import meshmo_room

    deadline = time.monotonic() + timeout
    options = {"debug": True, "announce_interval": 30}
    if role == "A":
        options["debug_tcp_port"] = port
    else:
        # The app only ever listens. The second peer needs the other end of the link.
        server_config = meshmo_lxmf.build_config

        def client_config(opts):
            return server_config(opts) + (
                "[[Test TCP client]]\ntype = TCPClientInterface\nenabled = Yes\n"
                f"target_host = 127.0.0.1\ntarget_port = {port}\n")
        meshmo_lxmf.build_config = client_config

    callback = Callback()
    directory = tempfile.mkdtemp(prefix=f"meshmo-room-{role}-")
    peer = meshmo_lxmf.Peer(directory, None, json.dumps(options), callback)
    say(role, f"address {peer.address}, room {peer.room.incoming.hash.hex()}")
    started = time.monotonic()
    if not wait_for(callback, peer.stamp_ready, deadline):
        say(role, "FAILED: the address was never ready")
        return 1
    say(role, f"address ready after {time.monotonic() - started:.0f} s")

    if role == "A":
        payload = meshmo_lxmf.sign_exchange(peer.identity, NOISE_A, NOISE_B)
        exchange_file(nonce).write_bytes(payload)
        say(role, f"exchange v2 written ({len(payload)} bytes)")
        ping = f"room-ping-{nonce}"
        expected = f"private-reply:{nonce}"
        refused = peer.room_post("x" * (meshmo_room.MAX_TEXT + 1), "Ana", str(uuid4()))
        say(role, f"oversize post: {refused}")
        next_post = 0
        while time.monotonic() < deadline:
            if any(text == expected for _, text in callback.private):
                source = next(source for source, text in callback.private if text == expected)
                say(role, f"OK: private reply received from {source}")
                peer.shutdown()
                return 0 if refused == meshmo_room.TOO_LONG else 1
            if time.monotonic() >= next_post:
                result = peer.room_post(ping, "Ana", str(uuid4()))
                say(role, f"room post: {result}")
                early = peer.room_post(ping, "Ana", str(uuid4()))
                if result == meshmo_room.SENT and early != meshmo_room.TOO_SOON:
                    say(role, f"FAILED: a second post within {meshmo_room.SEND_SPACING_S} s returned {early}")
                    return 1
                next_post = time.monotonic() + meshmo_room.SEND_SPACING_S + 1
            callback.event.wait(0.25)
            callback.event.clear()
        say(role, "FAILED: no private reply")
        return 1

    ping = f"room-ping-{nonce}"
    if not wait_for(callback, lambda: any(m[4] == ping for m in callback.room), deadline):
        say(role, "FAILED: no room message")
        return 1
    message_id, public_key, address, nickname, text, timestamp = next(m for m in callback.room if m[4] == ping)
    key = bytes.fromhex(public_key)
    author = RNS.Identity(create_keys=False)
    author.load_public_key(key)
    if RNS.Destination.hash(author, "lxmf", "delivery").hex() != address or nickname != "Ana":
        say(role, "FAILED: room message fields do not match")
        return 1
    say(role, f"room message verified: {nickname}: {text} (author {address}, {abs(time.time() * 1000 - timestamp):.0f} ms old)")

    # Drop what announces taught this peer, so only the key from the room message is left.
    destination = bytes.fromhex(address)
    heard = RNS.Identity.recall(destination) is not None
    RNS.Identity.known_destinations.pop(destination, None)
    RNS.Transport.path_table.pop(destination, None)
    if RNS.Identity.recall(destination) is not None or RNS.Transport.has_path(destination):
        say(role, "FAILED: could not forget the author")
        return 1
    say(role, f"author forgotten (announce heard before: {heard})")
    payload = exchange_file(nonce).read_bytes()
    if peer.accept_signed_exchange(payload, bytes(32), NOISE_B) is not None or RNS.Identity.recall(destination) is not None:
        say(role, "FAILED: an exchange checked against another session key was accepted")
        return 1
    if peer.accept_signed_exchange(payload[:82], NOISE_A, NOISE_B) is not None:
        say(role, "FAILED: a truncated (v1-sized) exchange was accepted")
        return 1
    if peer.accept_signed_exchange(payload, NOISE_A, NOISE_B) != address or RNS.Identity.recall(destination) is None:
        say(role, "FAILED: the signed exchange v2 was refused")
        return 1
    say(role, "exchange v2 verified: refused for another session key, accepted for the right one")
    if peer.accept_exchange(destination, key) != address:
        say(role, "FAILED: the key from the room message was refused")
        return 1
    reply_id = str(uuid4()).upper()
    callback.outgoing.add(reply_id)
    peer.send(address, f"private-reply:{nonce}", reply_id)
    if not wait_for(callback, lambda: reply_id in callback.deliveries, deadline):
        say(role, "FAILED: no delivery result for the private reply")
        return 1
    delivered = callback.deliveries[reply_id]
    say(role, "OK: private reply delivered" if delivered else "FAILED: private reply not delivered")
    peer.shutdown()
    return 0 if delivered else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=42424)
    parser.add_argument("--timeout", type=int, default=900)
    parser.add_argument("--role", choices=["A", "B"], help=argparse.SUPPRESS)
    parser.add_argument("--nonce", help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.role:
        # os._exit: Reticulum keeps non-daemon threads alive after a failure.
        code = run(args.role, args.port, args.nonce, args.timeout)
        sys.stdout.flush()
        os._exit(code)
    nonce = secrets.token_hex(8)
    command = [sys.executable, "-B", __file__, "--port", str(args.port), "--timeout", str(args.timeout), "--nonce", nonce]
    first = subprocess.Popen(command + ["--role", "A"])
    time.sleep(3)
    second = subprocess.Popen(command + ["--role", "B"])
    codes = [first.wait(), second.wait()]
    exchange_file(nonce).unlink(missing_ok=True)
    print("PASSED" if codes == [0, 0] else f"FAILED: exit codes {codes}", flush=True)
    sys.exit(0 if codes == [0, 0] else 1)


if __name__ == "__main__":
    main()
