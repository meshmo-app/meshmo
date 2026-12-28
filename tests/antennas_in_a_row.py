#!/usr/bin/env python3
"""Antennas out of each other's range (docs/ANTENNA-RELAY.md, docs/ANTENNA-MAILBOX.md), with
the Python modules of both apps and real Reticulum instances.

The radio is simulated: each antenna is a socket to a hub that repeats a packet only to the
antennas next to it, on one shared channel as LoRa does. It says nothing about real range,
collisions or duty cycle.

    row      ann ..radio.. ben ..radio.. cat ..radio.. dan
             A private message goes from ann to dan and back, with its delivery proofs.
    alone    The same row, but ben and cat do not share their antennas: nothing may arrive.
    absent   ann ..radio.. ben ..radio.. box, a real LXMF propagation node
             dan is off when ann writes. ann leaves, then dan comes near ben and gets the
             message from the box, once.

ann and ben run the iPhone module, cat and dan the Android one.

Needs rns 1.6.2 and lxmf 1.3.2:
    <venv>/bin/python tests/antennas_in_a_row.py [row] [alone] [absent]
"""
import base64
import json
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
sys.path.insert(0, str(ROOT / "overlay/android/python"))

# Who hears whom.
RANGES = {
    "row": [("ann", "ben"), ("ben", "cat"), ("cat", "dan")],
    "alone": [("ann", "ben"), ("ben", "cat"), ("cat", "dan")],
    "absent": [("ann", "ben"), ("ben", "box"), ("ben", "dan")],
}
KEYS = {name: bytes([number]) * 64 for number, name in enumerate(("ann", "ben", "cat", "dan"), 1)}
# Low stamp costs keep the test short; the apps use 23.5, a node 22.5 by default.
STAMPS = "[stamps]\ndestination_value = 4\ndestination_cost = 4\n"
MESSAGE_ID = "AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE"
REPLY_ID = "BBBBBBBB-BBBB-CCCC-DDDD-EEEEEEEEEEEE"
RUN_FOR = 100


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


class Hub:
    """The air: hands each packet to the antennas in range of its sender."""

    def __init__(self, ranges):
        self.ranges = ranges
        self.antennas = {}
        self.server = socket.create_server(("127.0.0.1", 0))
        self.port = self.server.getsockname()[1]
        threading.Thread(target=self._accept, daemon=True).start()

    def _accept(self):
        while True:
            connection, _ = self.server.accept()
            threading.Thread(target=self._antenna, args=(connection,), daemon=True).start()

    def _antenna(self, connection):
        name = None

        def on_frame(data):
            nonlocal name
            if name is None:
                name = data.decode()
                self.antennas[name] = (connection, threading.Lock())
                return
            for pair in self.ranges:
                if name in pair:
                    other = self.antennas.get(pair[0] if pair[1] == name else pair[1])
                    if other:
                        try:
                            send_frame(*other, data)
                        except OSError:
                            pass
        try:
            read_frames(connection, on_frame)
        except OSError:
            pass
        self.antennas.pop(name, None)


def person(name, work, port, shares):
    started = time.time()
    import RNS
    from RNS.Interfaces.Interface import Interface

    def log(*parts):
        print(f"[{name}] " + " ".join(str(p) for p in parts) + f" ({time.time() - started:.0f} s)", flush=True)

    class Radio(Interface):
        def __init__(self):
            super().__init__()
            self.HW_MTU = 508
            self.name = "Simulated antenna"
            self.owner = RNS.Transport
            self.IN = True
            self.OUT = True
            self.shared_medium = True
            self.bitrate = 10_000
            self.lock = threading.Lock()
            self.socket = socket.create_connection(("127.0.0.1", port))
            send_frame(self.socket, self.lock, name.encode())
            self.online = True
            threading.Thread(target=read_frames, args=(self.socket, lambda data: self.owner.inbound(data, self)),
                             daemon=True).start()

        def process_outgoing(self, data):
            self.txb += len(data)
            send_frame(self.socket, self.lock, data)

        def __str__(self):
            return "Radio[" + name + "]"

    def address(key):
        return RNS.Destination.hash(RNS.Identity.from_bytes(key), "lxmf", "delivery").hex()

    def public_key(key):
        return RNS.Identity.from_bytes(key).get_public_key().hex()

    storage = work + "/" + name
    Path(storage).mkdir()

    if name == "box":
        import LXMF
        Path(storage, "config").write_text("[reticulum]\nshare_instance = No\nenable_transport = No\n"
                                           + STAMPS + "[interfaces]\n")
        reticulum = RNS.Reticulum(configdir=storage, loglevel=RNS.LOG_WARNING)
        reticulum._add_interface(Radio())
        router = LXMF.LXMRouter(storagepath=storage + "/lxmf", propagation_cost=13, propagation_cost_flexibility=0)
        LXMF.LXMRouter.NODE_ANNOUNCE_DELAY = 1
        router.enable_propagation()
        kept = 0
        for second in range(RUN_FOR):
            if second % 10 == 0:
                router.announce_propagation_node()
            if len(router.propagation_entries) != kept:
                log("took" if len(router.propagation_entries) > kept else "handed over", "a message")
                kept = len(router.propagation_entries)
            time.sleep(1)
        return

    if name in ("ann", "ben"):
        import brand_lxmf
        import LXMF
        import brand_mailbox as mailbox
        brand_lxmf.CONFIG = brand_lxmf.CONFIG.split("[stamps]")[0] + STAMPS + "[interfaces]\n"
        brand_lxmf.PATH_CHECK_INTERVAL = 2

        def emit(data, length):
            event = json.loads(data[:length])
            if event["event"] == "received":
                log("received", event["text"], event["message_id"])
            elif event["event"] == "delivery":
                log("delivered" if event["delivered"] else "undelivered", event["message_id"])
            elif event["event"] in ("stored", "error"):
                log(event["event"], event.get("message_id") or event["message"])
        bridge = brand_lxmf.Bridge(emit, lambda data, length: None)
        mailbox.FIRST_FETCH_DELAY = 3
        # Gives up sooner on an absent recipient.
        LXMF.LXMRouter.MAX_DELIVERY_ATTEMPTS = 2
        LXMF.LXMRouter.DELIVERY_RETRY_WAIT = 5
        LXMF.LXMRouter.PATH_REQUEST_WAIT = 3
        bridge.on_start(storage, base64.b64encode(KEYS[name]).decode(), {})
        bridge.node.reticulum._add_interface(Radio())
        bridge.on_share(shares)
        remember = bridge.on_remember
        send = bridge.on_send
        announce = bridge.node.announce
        node = bridge.node
    else:
        import meshmo_lxmf
        import meshmo_mailbox as mailbox
        build_config = meshmo_lxmf.build_config
        meshmo_lxmf.build_config = lambda options: build_config(options).split("[stamps]")[0] + STAMPS + "[interfaces]\n"
        meshmo_lxmf.MAILBOX_TICK_S = 2
        mailbox.FIRST_FETCH_DELAY = 3

        class Callback:
            pending = staticmethod(lambda message_id: True)
            status = radioStats = tunnelOut = roomMessage = staticmethod(lambda *values: None)

            def delivery(self, message_id, delivered):
                log("delivered" if delivered else "undelivered", message_id)

            def stored(self, message_id):
                log("stored", message_id)

            def reachable(self, address):
                log("reachable", address[:8])

            def received(self, source, message_id, text, timestamp, key):
                log("received", text, message_id)
                if text == "ping" and name == "dan" and shares:
                    node.send(source, "pong", REPLY_ID)
        node = meshmo_lxmf.Peer(storage, KEYS[name], "{}", Callback())
        node.rns._add_interface(Radio())
        node.set_sharing(shares)

        def remember(address, key):
            node.accept_exchange(bytes.fromhex(address), bytes.fromhex(key))
        send = node.send
        announce = node.announce

    log("transport", RNS.Reticulum.transport_enabled())
    # ann and dan met before: each has the other's address (docs/LXMF-ADDRESS-EXCHANGE.md).
    for friend in {"ann": ("dan",), "dan": ("ann",)}.get(name, ()):
        remember(address(KEYS[friend]), public_key(KEYS[friend]))
    time.sleep(2)
    announce()
    if name == "ann":
        time.sleep(12)
        send(address(KEYS["dan"]), "ping", MESSAGE_ID)
    before = None
    for _ in range(RUN_FOR):
        if node.mailbox.node != before:
            before = node.mailbox.node
            log("mailbox", before.hex()[:8] if before else None, "hops", node.mailbox.hops)
        time.sleep(1)


def run(scenario, work):
    hub = Hub(RANGES[scenario])
    processes = {}
    logs = {}

    def start(name):
        logs[name] = Path(work, name + ".log")
        shares = name in ("ben", "cat", "dan") and scenario != "alone" and not (scenario == "absent" and name == "dan")
        processes[name] = subprocess.Popen([sys.executable, __file__, "person", name, work, str(hub.port), str(int(shares))],
                                           stdout=logs[name].open("w"), stderr=subprocess.STDOUT)

    def wait_for(name, line, seconds):
        deadline = time.time() + seconds
        while time.time() < deadline:
            if line in logs[name].read_text():
                return True
            time.sleep(0.5)
        return False

    missing = []

    def expect(name, line, seconds):
        if not wait_for(name, line, seconds):
            missing.append(f"[{name}] {line}")
    try:
        if scenario == "absent":
            for name in ("ben", "box", "ann"):
                start(name)
            expect("ann", "stored " + MESSAGE_ID, 90)
            expect("box", "took a message", 1)
            processes["ann"].kill()
            start("dan")
            expect("dan", "received ping " + MESSAGE_ID, 40)
            expect("box", "handed over a message", 5)
        else:
            for name in ("ben", "cat", "dan", "ann"):
                start(name)
            if scenario == "row":
                expect("dan", "received ping " + MESSAGE_ID, 45)
                expect("ann", "delivered " + MESSAGE_ID, 15)
                expect("ann", "received pong " + REPLY_ID, 30)
                expect("dan", "delivered " + REPLY_ID, 15)
            elif wait_for("dan", "received", 35):
                missing.append("[dan] nothing")
    finally:
        for process in processes.values():
            process.kill()
    text = {name: path.read_text() for name, path in logs.items()}
    if scenario != "alone" and text["dan"].count("received ping") > 1:
        missing.append("[dan] ping only once")
    report = [f"== {scenario}"] + [line for log in text.values() for line in log.splitlines()]
    report.append("MISSING: " + "; ".join(missing) if missing else "OK " + scenario)
    print("\n".join(report), flush=True)
    return not missing


def main(scenarios):
    results = {}
    with tempfile.TemporaryDirectory(prefix="meshmo-row-") as work:
        threads = []
        for scenario in scenarios:
            Path(work, scenario).mkdir()
            threads.append(threading.Thread(target=lambda s=scenario: results.update({s: run(s, work + "/" + s)})))
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join()
    sys.exit(0 if len(results) == len(scenarios) and all(results.values()) else 1)


if __name__ == "__main__":
    if sys.argv[1:2] == ["person"]:
        person(sys.argv[2], sys.argv[3], int(sys.argv[4]), sys.argv[5] == "1")
    else:
        main(sys.argv[1:] or list(RANGES))
