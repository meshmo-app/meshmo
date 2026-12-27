#!/usr/bin/env python3
"""Antenna sharing (docs/ANTENNA-RELAY.md) with three real Reticulum instances.

    far       the person at the other end of the radio, with an antenna
    relay     a Meshmo whose antenna is online and shared (transport off)
    neighbor  a Meshmo without antenna, attached to the relay over "Bluetooth"

The radio is a TCP link between far and relay; Bluetooth is a framed socket between relay and
neighbor, carried by brand_relay as the apps carry it in Noise sessions. Passes when a
private message goes both ways (delivery proofs included) and the public room both ways.

With --both, far has no antenna either: far-relay, another Meshmo near it, lends its own.

    far  ..Bluetooth..  far-relay  ..radio..  relay  ..Bluetooth..  neighbor

Needs rns 1.6.2 and lxmf 1.3.2:
    <venv>/bin/python tests/relay_three_peers.py [--both]
"""
import os
from pathlib import Path
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "overlay/ios-python"))

RADIO_PORT = 47101
BLUETOOTH_PORTS = {"relay": 47102, "far-relay": 47103}
ROOM_ASPECTS = ("meshmo", "room", "v1")
# Low stamp costs keep the test short; the apps use 23.5.
STAMPS = "[stamps]\ndestination_value = 4\ndestination_cost = 4\n"
RUN_FOR = 90


def log(role, *parts):
    print(f"[{role}] " + " ".join(str(p) for p in parts), flush=True)


def write_config(directory, interfaces):
    os.makedirs(directory, exist_ok=True)
    with open(directory + "/config", "w") as config:
        config.write("[reticulum]\nshare_instance = No\nenable_transport = No\npanic_on_interface_error = No\n"
                     + STAMPS + "[logging]\nloglevel = 2\n[interfaces]\n" + interfaces)
    return directory


def send_frame(sock, lock, data):
    with lock:
        sock.sendall(struct.pack(">H", len(data)) + data)


def read_frames(sock, on_frame):
    buffer = b""
    while True:
        chunk = sock.recv(4096)
        if not chunk:
            return
        buffer += chunk
        while len(buffer) >= 2:
            size = struct.unpack(">H", buffer[:2])[0]
            if len(buffer) < 2 + size:
                break
            on_frame(buffer[2:2 + size])
            buffer = buffer[2 + size:]


def radio(listens):
    """The radio link: one side listens, the other connects."""
    if listens:
        return ("  [[radio]]\n    type = TCPServerInterface\n    enabled = yes\n"
                f"    listen_ip = 127.0.0.1\n    listen_port = {RADIO_PORT}\n")
    return ("  [[radio]]\n    type = TCPClientInterface\n    enabled = yes\n"
            f"    target_host = 127.0.0.1\n    target_port = {RADIO_PORT}\n")


def peer(role, work, both):
    import LXMF
    import RNS
    import brand_relay

    def lxmf(storage):
        router = LXMF.LXMRouter(storagepath=storage + "/lxmf")
        return router, router.register_delivery_identity(RNS.Identity(), display_name=role)

    def room(on_packet):
        incoming = RNS.Destination(None, RNS.Destination.IN, RNS.Destination.PLAIN, *ROOM_ASPECTS)
        incoming.set_packet_callback(on_packet)
        return RNS.Destination(None, RNS.Destination.OUT, RNS.Destination.PLAIN, *ROOM_ASPECTS)

    def message(destination_hash, source, text):
        destination = RNS.Destination(RNS.Identity.recall(destination_hash), RNS.Destination.OUT,
                                      RNS.Destination.SINGLE, "lxmf", "delivery")
        # One packet without a link, as the apps send.
        lxm = LXMF.LXMessage(destination, source, text, desired_method=LXMF.LXMessage.OPPORTUNISTIC)
        lxm.register_delivery_callback(lambda _: log(role, "delivered", text))
        lxm.register_failed_callback(lambda _: log(role, "failed", text))
        return lxm

    def borrow_antenna(reticulum, owner):
        connection = socket.create_connection(("127.0.0.1", BLUETOOTH_PORTS[owner]))
        lock = threading.Lock()
        uplink = brand_relay.UplinkInterface(lambda peer_id, data: send_frame(connection, lock, data))
        reticulum._add_interface(uplink)
        uplink.attach(owner)
        threading.Thread(target=read_frames, args=(connection, lambda data: uplink.receive(owner, data)),
                         daemon=True).start()

    if role == "far":
        directory = write_config(work + "/far", "" if both else radio(listens=True))
        reticulum = RNS.Reticulum(configdir=directory)
        if both:
            borrow_antenna(reticulum, "far-relay")
        router, local = lxmf(directory)
        Path(work, "far.address").write_text(local.hash.hex())

        def received(lxm):
            log(role, "received", lxm.content_as_string())
            router.handle_outbound(message(lxm.source_hash, local, "pong"))
        router.register_delivery_callback(received)
        room_out = room(lambda data, packet: log(role, "room", data.decode()))
        time.sleep(3)
        local.announce()
        while True:
            time.sleep(8)
            RNS.Packet(room_out, b"room from far").send()

    elif role in BLUETOOTH_PORTS:
        directory = write_config(work + "/" + role, radio(listens=role == "far-relay"))
        RNS.Reticulum(configdir=directory)
        server = socket.socket()
        server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        server.bind(("127.0.0.1", BLUETOOTH_PORTS[role]))
        server.listen(1)
        connection, _ = server.accept()
        lock = threading.Lock()
        relay = brand_relay.Relay(lambda peer_id, data: send_frame(connection, lock, data))
        relay.set_enabled(True)
        log(role, "transport", RNS.Reticulum.transport_enabled())
        read_frames(connection, lambda data: relay.receive("neighbor", data))

    elif role == "neighbor":
        directory = write_config(work + "/neighbor", "")
        reticulum = RNS.Reticulum(configdir=directory)
        borrow_antenna(reticulum, "relay")
        router, local = lxmf(directory)
        router.register_delivery_callback(lambda lxm: log(role, "received", lxm.content_as_string()))
        room_out = room(lambda data, packet: log(role, "room", data.decode()))
        time.sleep(2)
        local.announce()
        far = bytes.fromhex(Path(work, "far.address").read_text())
        deadline = time.time() + 60
        while not RNS.Transport.has_path(far) and time.time() < deadline:
            RNS.Transport.request_path(far)
            time.sleep(5)
        router.handle_outbound(message(far, local, "ping"))
        time.sleep(5)
        RNS.Packet(room_out, b"room from neighbor").send()
        time.sleep(RUN_FOR)


def main(both):
    with tempfile.TemporaryDirectory(prefix="meshmo-relay-") as work:
        logs = {}
        processes = []
        try:
            for role in ("far-relay", "far", "relay", "neighbor") if both else ("far", "relay", "neighbor"):
                logs[role] = Path(work, role + ".log")
                processes.append(subprocess.Popen([sys.executable, __file__, role, work, str(int(both))],
                                                  stdout=logs[role].open("w"), stderr=subprocess.STDOUT))
                time.sleep(3)
            time.sleep(60)
        finally:
            for process in processes:
                process.kill()
        text = {role: path.read_text() for role, path in logs.items()}
    expected = {
        "far": ["[far] received ping", "[far] delivered pong", "[far] room room from neighbor"],
        "relay": ["[relay] transport False"],
        "neighbor": ["[neighbor] delivered ping", "[neighbor] received pong", "[neighbor] room room from far"],
    }
    if both:
        expected["far-relay"] = ["[far-relay] transport False"]
    missing = [line for role, lines in expected.items() for line in lines if line not in text[role]]
    for role in expected:
        print(f"== {role}\n" + "\n".join(line for line in text[role].splitlines() if line.startswith("[")))
    if missing:
        print("MISSING: " + "; ".join(missing))
        sys.exit(1)
    print("OK")


if __name__ == "__main__":
    if len(sys.argv) == 4:
        peer(sys.argv[1], sys.argv[2], sys.argv[3] == "1")
    else:
        main("--both" in sys.argv[1:])
