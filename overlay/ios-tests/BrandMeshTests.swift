import BitFoundation
import Foundation
import Security
import XCTest
@testable import bitchat

@MainActor
private final class EventSink: TransportEventDelegate {
    var events: [TransportEvent] = []

    func didReceiveTransportEvent(_ event: TransportEvent) {
        events.append(event)
    }

    var messages: [BitchatMessage] {
        events.compactMap { if case .messageReceived(let message) = $0 { return message } else { return nil } }
    }

    func delivered(_ messageID: String) -> Bool {
        events.contains {
            if case .messageDeliveryStatusUpdated(messageID, .delivered) = $0 { return true }
            return false
        }
    }
}

@MainActor
final class BrandMeshTests: XCTestCase {
    private let noiseKey = Data(repeating: 0xAB, count: 32)
    private let address = "0123456789abcdef0123456789abcdef"
    private var commands: [[String: Any]] = []

    private var contact: PeerID { PeerID(hexData: noiseKey) }

    private func makeTransport(running: Bool = true) -> (BrandLXMFTransport, EventSink) {
        let transport = BrandLXMFTransport(sendCommand: { [weak self] in self?.commands.append($0) },
                                           nickname: { _ in "Alice" })
        let sink = EventSink()
        transport.eventDelegate = sink
        transport.setContacts([noiseKey.hexEncodedString(): address])
        if running { transport.handle(["event": "ready", "address": String(repeating: "f", count: 32)]) }
        return (transport, sink)
    }

    func testLXMFMessageKeepsTheBluetoothMessageID() {
        let (transport, sink) = makeTransport()
        let id = UUID().uuidString
        transport.handle(["event": "received", "source": address, "message_id": id, "text": "salut",
                          "timestamp": 1_800_000_000.0])
        transport.handle(["event": "received", "source": String(repeating: "9", count: 32),
                          "message_id": UUID().uuidString, "text": "stranger", "timestamp": 1_800_000_000.0])
        XCTAssertEqual(sink.messages.count, 1, "Unknown LXMF senders are dropped")
        let message = sink.messages[0]
        XCTAssertEqual(message.id, id)
        XCTAssertEqual(message.content, "salut")
        XCTAssertTrue(message.isPrivate)
        XCTAssertEqual(message.senderPeerID, contact)
        XCTAssertEqual(message.sender, "Alice")
    }

    func testReachabilityNeedsRuntimeContactAndPath() {
        let (idle, _) = makeTransport(running: false)
        idle.handle(["event": "path", "address": address, "known": true])
        XCTAssertFalse(idle.isPeerReachable(contact))

        let (transport, _) = makeTransport()
        var flushed: [PeerID] = []
        transport.onReachable = { flushed.append($0) }
        XCTAssertFalse(transport.isPeerReachable(contact))
        transport.handle(["event": "path", "address": address, "known": true])
        XCTAssertTrue(transport.isPeerReachable(contact))
        XCTAssertTrue(transport.isPeerReachable(contact.toShort()), "A nearby short ID resolves to the contact")
        XCTAssertFalse(transport.isPeerReachable(PeerID(hexData: Data(repeating: 1, count: 32))))
        XCTAssertEqual(flushed, [contact])
        transport.handle(["event": "path", "address": address, "known": false])
        XCTAssertFalse(transport.isPeerReachable(contact))
        XCTAssertEqual(commands.last?["cmd"] as? String, "watch")
    }

    func testSendCarriesTheMessageIDAndDeliveryProofMarksDelivered() throws {
        let (transport, sink) = makeTransport()
        let id = UUID().uuidString
        commands.removeAll()
        transport.sendPrivateMessage("bonjour", to: contact, recipientNickname: "Alice", messageID: id)
        transport.sendPrivateMessage("no uuid", to: contact, recipientNickname: "Alice", messageID: "not-a-uuid")
        transport.sendPrivateMessage("nobody", to: PeerID(hexData: Data(repeating: 2, count: 32)),
                                     recipientNickname: "Bob", messageID: UUID().uuidString)
        XCTAssertEqual(commands.count, 1)
        let command = try XCTUnwrap(commands.first)
        XCTAssertEqual(command["cmd"] as? String, "send")
        XCTAssertEqual(command["address"] as? String, address)
        XCTAssertEqual(command["text"] as? String, "bonjour")
        XCTAssertEqual(command["message_id"] as? String, id)

        transport.handle(["event": "delivery", "message_id": id, "delivered": true])
        XCTAssertTrue(sink.delivered(id))
    }

    func testRouterUsesLXMFOnlyWhenBluetoothCannotReachThePeer() {
        let (lxmf, _) = makeTransport()
        lxmf.handle(["event": "path", "address": address, "known": true])
        let bluetooth = MockTransport()
        let router = MessageRouter(transports: [bluetooth, lxmf], courierDirectory: CourierDirectory(
            noiseKey: { _ in nil }, isTrustedCourier: { _ in false }))

        bluetooth.reachablePeers = [contact]
        commands.removeAll()
        router.sendPrivate("par bluetooth", to: contact, recipientNickname: "Alice", messageID: UUID().uuidString)
        XCTAssertEqual(bluetooth.sentPrivateMessages.count, 1)
        XCTAssertTrue(commands.isEmpty)

        bluetooth.reachablePeers = []
        router.sendPrivate("par lora", to: contact, recipientNickname: "Alice", messageID: UUID().uuidString)
        XCTAssertEqual(commands.first?["text"] as? String, "par lora")
    }

    func testIdentityIsCreatedOnceAndCorruptItemsAreKept() throws {
        let service = "app.meshmo.tests.lxmf.\(UUID().uuidString)"
        let keychain = BrandMeshKeychain(service: service)
        defer { keychain.destroy() }
        let identity = try keychain.loadOrCreateIdentity()
        XCTAssertEqual(identity.count, 64)
        XCTAssertEqual(try BrandMeshKeychain(service: service).loadOrCreateIdentity(), identity)

        let contact = BrandMeshContact(address: address, publicKey: nil)
        try keychain.saveContacts([noiseKey.hexEncodedString(): contact])
        try keychain.saveContacts([noiseKey.hexEncodedString(): contact, "aa": BrandMeshContact(address: "bb", publicKey: "cc")])
        XCTAssertEqual(try keychain.contacts().count, 2)
        XCTAssertEqual(try keychain.contacts()["aa"]?.publicKey, "cc")

        keychain.destroy()
        XCTAssertNotEqual(try keychain.loadOrCreateIdentity(), identity, "A wipe gives a new identity")

        keychain.destroy()
        var corrupt: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: "passmot.lxmf-identity.v1",
            kSecValueData as String: Data("short".utf8),
        ]
        XCTAssertEqual(SecItemAdd(corrupt as CFDictionary, nil), errSecSuccess)
        XCTAssertThrowsError(try keychain.loadOrCreateIdentity())
        corrupt[kSecReturnData as String] = true
        corrupt.removeValue(forKey: kSecValueData as String)
        var result: AnyObject?
        XCTAssertEqual(SecItemCopyMatching(corrupt as CFDictionary, &result), errSecSuccess)
        XCTAssertEqual(result as? Data, Data("short".utf8))
    }
}

/// Runs inside the embedded CPython of the test host app.
@MainActor
final class BrandMeshRuntimeTests: XCTestCase {
    static let keychainService = "app.meshmo.tests.lxmf-runtime"

    /// Starts the process-wide runtime once, with a test identity and a 28 dBm request
    /// that the app must lower to 22 dBm.
    static func startRuntime() async throws -> String {
        let mesh = BrandMesh.shared
        if mesh.status == .stopped {
            mesh.start(keychain: BrandMeshKeychain(service: keychainService), radio: ["tx_power": 28])
        }
        for _ in 0..<600 {
            switch mesh.status {
            case .preparing(let address), .running(let address): return address
            case .failed(let reason): throw XCTSkip("Mesh runtime unavailable: \(reason)")
            default: try await Task.sleep(nanoseconds: 100_000_000)
            }
        }
        throw XCTSkip("Mesh runtime did not start in 60 s")
    }

    private static func frames(_ data: Data) -> [(UInt8, Data)] {
        var frames: [(UInt8, Data)] = []
        var current: [UInt8] = []
        var escaped = false
        for byte in data {
            if byte == 0xC0 {
                if let command = current.first { frames.append((command, Data(current.dropFirst()))) }
                current = []
            } else if escaped {
                current.append(byte == 0xDC ? 0xC0 : 0xDB)
                escaped = false
            } else if byte == 0xDB {
                escaped = true
            } else {
                current.append(byte)
            }
        }
        return frames
    }

    func testAntennaReceivesEuropeanSettingsAndComesOnline() async throws {
        let address = try await Self.startRuntime()
        XCTAssertEqual(address.count, 32)

        let runtime = BrandPythonRuntime.shared
        let previousWrite = runtime.onRadioWrite
        let written = NSMutableData()
        let lock = NSLock()
        runtime.onRadioWrite = { data in lock.withLock { written.append(data) } }
        var states: [String] = []
        BrandMesh.shared.observer = { event in
            if event["event"] as? String == "radio", let state = event["state"] as? String { states.append(state) }
        }
        defer {
            runtime.onRadioWrite = previousWrite
            BrandMesh.shared.observer = nil
            runtime.send(["cmd": "radio", "connected": false])
        }

        runtime.send(["cmd": "radio", "connected": true])
        var settings: [UInt8: Data] = [:]
        for _ in 0..<100 where settings[0x06] == nil {
            try await Task.sleep(nanoseconds: 50_000_000)
            let data = lock.withLock { written as Data }
            settings = Dictionary(Self.frames(data).map { ($0.0, $0.1) }, uniquingKeysWith: { first, _ in first })
        }
        XCTAssertEqual(settings[0x08], Data([0x73]), "detect")
        XCTAssertEqual(settings[0x01], Data([0x33, 0xD3, 0xE6, 0x08]), "869.525 MHz")
        XCTAssertEqual(settings[0x02], Data([0x00, 0x03, 0xD0, 0x90]), "250 kHz")
        XCTAssertEqual(settings[0x03], Data([22]), "power capped at 22 dBm")
        XCTAssertEqual(settings[0x04], Data([11]), "SF 11")
        XCTAssertEqual(settings[0x05], Data([5]), "CR 4/5")
        XCTAssertEqual(settings[0x0C], Data([0x03, 0xE8]), "long-term airtime limit 10 %")
        XCTAssertEqual(settings[0x06], Data([0x01]), "radio on")

        // The antenna confirms each setting, here in 3-byte chunks.
        var reply = Data([0xC0, 0x08, 0x46, 0xC0])
        for command: UInt8 in [0x01, 0x02, 0x03, 0x04, 0x05, 0x06] {
            reply.append(contentsOf: [0xC0, command])
            reply.append(settings[command] ?? Data())
            reply.append(0xC0)
        }
        stride(from: 0, to: reply.count, by: 3).forEach {
            runtime.radioReceived(reply.subdata(in: $0..<min($0 + 3, reply.count)))
        }
        for _ in 0..<100 where !states.contains("online") {
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTAssertEqual(states.first, "configuring")
        XCTAssertTrue(states.contains("online"))
    }
}

/// Exchange with scripts/lxmf_loopback.py over local TCP. Start the listener first:
///   python3 scripts/lxmf_loopback.py --port 47820
/// then run the tests with TEST_RUNNER_MESHMO_LXMF_PEER=<address>@47820 in the environment.
@MainActor
final class BrandMeshLoopbackTests: XCTestCase {
    func testPrivateMessageRoundTripWithPythonPeer() async throws {
        guard let peer = ProcessInfo.processInfo.environment["MESHMO_LXMF_PEER"] else {
            throw XCTSkip("Set MESHMO_LXMF_PEER=<address>@<port> to run against lxmf_loopback.py")
        }
        let parts = peer.split(separator: "@").map(String.init)
        let port = try XCTUnwrap(parts.count == 2 ? Int(parts[1]) : nil)
        let address = parts[0].lowercased()
        _ = try await BrandMeshRuntimeTests.startRuntime()

        let mesh = BrandMesh.shared
        let peerKey = Data((0..<32).map { _ in UInt8.random(in: 0...255) })
        let peerID = PeerID(hexData: peerKey)
        XCTAssertTrue(try mesh.bind(noiseKey: peerKey, address: address))
        XCTAssertFalse(try mesh.bind(noiseKey: Data(repeating: 7, count: 32), address: address),
                       "One address belongs to one contact")
        defer { try? mesh.unbind(noiseKey: peerKey) }
        let sink = EventSink()
        let previous = mesh.transport.eventDelegate
        mesh.transport.eventDelegate = sink
        defer { mesh.transport.eventDelegate = previous }
        mesh.connectLocalTestPeer(port: port)

        let reachable = try await wait(seconds: 150) { mesh.transport.isPeerReachable(peerID) }
        XCTAssertTrue(reachable, "No path to the Python peer")
        guard reachable else { return }
        let challenge = "passmot-ping-" + (0..<8).map { _ in String(format: "%02x", UInt8.random(in: 0...255)) }.joined()
        let id = UUID().uuidString
        mesh.transport.sendPrivateMessage(challenge, to: peerID, recipientNickname: "peer", messageID: id)

        let exchanged = try await wait(seconds: 150) {
            sink.delivered(id) && sink.messages.contains { $0.content == "reply:" + challenge }
        }
        XCTAssertTrue(sink.delivered(id), "No LXMF delivery proof for the ping")
        guard exchanged else { return XCTFail("No signed reply from the Python peer") }
        let reply = try XCTUnwrap(sink.messages.first { $0.content == "reply:" + challenge })
        XCTAssertEqual(reply.senderPeerID, peerID)
        XCTAssertTrue(reply.isPrivate)
    }

    private func wait(seconds: Int, _ condition: () -> Bool) async throws -> Bool {
        for _ in 0..<(seconds * 10) {
            if condition() { return true }
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        return condition()
    }
}

/// Same vectors as Android's MeshmoLxmfExchangeTest.
final class BrandLXMFExchangeTests: XCTestCase {
    // rns 1.6.2: RNS.Identity.from_bytes(bytes(range(64))).
    private let publicKeyHex = "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f"
        + "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
    private let addressHex = "fae321c442e3c9bdcd7a3e79d850e03c"
    private var address: BrandLXMFAddress {
        BrandLXMFAddress(destinationHash: Data(hexString: addressHex)!, publicKey: Data(hexString: publicKeyHex)!)
    }

    private final class Link: BrandLXMFExchanger.Link {
        var generations: [PeerID: UUID] = [:]
        var sent: [(PeerID, Data)] = []
        func sessionGeneration(for peerID: PeerID) -> UUID? { generations[peerID] }
        func send(_ plaintext: Data, to peerID: PeerID, sessionGeneration: UUID) { sent.append((peerID, plaintext)) }
    }

    func testDeliveryHashMatchesReticulum() {
        XCTAssertEqual(BrandLXMFAddressCodec.deliveryHash(address.publicKey).hexEncodedString(), addressHex)
        XCTAssertTrue(BrandLXMFAddressCodec.matches(address))
        let wrong = BrandLXMFAddress(destinationHash: Data(repeating: 0, count: 16), publicKey: address.publicKey)
        XCTAssertFalse(BrandLXMFAddressCodec.matches(wrong))
    }

    func testEncodeDecodeRoundTrip() {
        let wire = BrandLXMFAddressCodec.encode(address)
        XCTAssertEqual(wire.count, 82)
        XCTAssertEqual(wire.first, 0xFA)
        XCTAssertEqual(wire[wire.startIndex + 1], 0x01)
        XCTAssertEqual(BrandLXMFAddressCodec.decode(wire), address)
        XCTAssertEqual(BrandLXMFAddressCodec.decode(wire)?.hex, addressHex)
        XCTAssertTrue(BrandLXMFExchange.isExchange(wire))
    }

    func testDecodeRejectsWrongLengthVersionAndType() {
        let wire = BrandLXMFAddressCodec.encode(address)
        XCTAssertNil(BrandLXMFAddressCodec.decode(wire.prefix(81)))
        XCTAssertNil(BrandLXMFAddressCodec.decode(wire + Data([0])))
        XCTAssertNil(BrandLXMFAddressCodec.decode(Data()))
        var version = wire
        version[1] = 0x02
        XCTAssertNil(BrandLXMFAddressCodec.decode(version))
        var type = wire
        type[0] = 0x01
        XCTAssertNil(BrandLXMFAddressCodec.decode(type))
        XCTAssertFalse(BrandLXMFExchange.isExchange(type))
        XCTAssertFalse(BrandLXMFExchange.isExchange(Data()))
    }

    func testAddressLeavesOncePerPeerAndNoiseGeneration() {
        let exchanger = BrandLXMFExchanger()
        let link = Link()
        let peerA = PeerID(str: "aaaaaaaaaaaaaaaa")
        let peerB = PeerID(str: "bbbbbbbbbbbbbbbb")
        let peerC = PeerID(str: "cccccccccccccccc")
        link.generations = [peerA: UUID(), peerB: UUID()]
        XCTAssertFalse(exchanger.offer(link, to: peerA, own: nil), "No identity yet")
        XCTAssertFalse(exchanger.offer(link, to: peerC, own: address), "No session")
        XCTAssertTrue(exchanger.offer(link, to: peerA, own: address))
        XCTAssertFalse(exchanger.offer(link, to: peerA, own: address))
        XCTAssertTrue(exchanger.offer(link, to: peerB, own: address))
        link.generations[peerA] = UUID()
        XCTAssertTrue(exchanger.offer(link, to: peerA, own: address), "New Noise generation")
        XCTAssertFalse(exchanger.offer(link, to: peerA, own: address))
        XCTAssertEqual(link.sent.map(\.0), [peerA, peerB, peerA])
        XCTAssertTrue(link.sent.allSatisfy { $0.1 == BrandLXMFAddressCodec.encode(address) })
        exchanger.clear()
        XCTAssertTrue(exchanger.offer(link, to: peerA, own: address), "A panic wipe forgets")
    }

    func testQrRoundTripAndRejections() {
        let qr = BrandLXMFAddressCodec.qr(address)
        XCTAssertEqual(qr, "meshmo://lxmf?d=\(addressHex)&k=\(publicKeyHex)")
        XCTAssertEqual(BrandLXMFAddressCodec.parseQr(qr), address)
        XCTAssertEqual(BrandLXMFAddressCodec.parseQr("meshmo://lxmf?k=\(publicKeyHex)&d=\(addressHex)"), address)
        XCTAssertNil(BrandLXMFAddressCodec.parseQr("meshmo://lxmf?d=\(String(repeating: "0", count: 32))&k=\(publicKeyHex)"))
        XCTAssertNil(BrandLXMFAddressCodec.parseQr("meshmo://lxmf?d=\(addressHex)"))
        XCTAssertNil(BrandLXMFAddressCodec.parseQr("meshmo://lxmf?d=\(addressHex)&k=\(publicKeyHex)&x=1"))
        XCTAssertNil(BrandLXMFAddressCodec.parseQr("bitchat://lxmf?d=\(addressHex)&k=\(publicKeyHex)"))
    }
}

/// Same rules as Android's MeshmoAntennaRules and MeshmoRouteRules.
@MainActor
final class BrandAntennaTests: XCTestCase {
    private let id = "6F9619FF-8B86-D011-B42D-00CF4FC964FF"
    private let peer = PeerID(hexData: Data(repeating: 0xAB, count: 32))

    func testRouteLabels() {
        XCTAssertNil(BrandRouteRules.label(delivered: true, record: nil))
        XCTAssertEqual(BrandRouteRules.label(delivered: true, record: BrandRouteRecord(antenna: .delivered)), .deliveredAntenna)
        XCTAssertEqual(BrandRouteRules.label(delivered: true, record: BrandRouteRecord(bluetooth: true, antenna: .delivered)),
                       .deliveredAntenna)
        XCTAssertEqual(BrandRouteRules.label(delivered: true, record: BrandRouteRecord(bluetooth: true)), .deliveredBluetooth)
        XCTAssertEqual(BrandRouteRules.label(delivered: false, record: BrandRouteRecord(antenna: .pending)), .antennaPending)
        XCTAssertNil(BrandRouteRules.label(delivered: false, record: BrandRouteRecord(bluetooth: true)))
        XCTAssertNil(BrandRouteRules.label(delivered: true, record: BrandRouteRecord(antenna: .notUsed)))
        XCTAssertEqual(BrandRouteRules.decode("a"), BrandRouteRecord(antenna: .delivered))
        XCTAssertEqual(BrandRouteRules.decode("b"), BrandRouteRecord(bluetooth: true))
        XCTAssertNil(BrandRouteRules.decode("x"))
        XCTAssertNil(BrandRouteRules.encode(BrandRouteRecord(antenna: .pending)))
    }

    func testRoutesFollowTheMessageAndTheHeader() throws {
        let routes = BrandRoutes()
        routes.antennaQueued(id)
        XCTAssertEqual(routes.records[id]?.antenna, .pending)
        routes.antennaResult(id, delivered: true, peer: peer)
        XCTAssertEqual(routes.records[id]?.antenna, .delivered)
        XCTAssertTrue(routes.wentByAntenna(peer))
        XCTAssertTrue(routes.wentByAntenna(peer.toShort()), "The nearby short ID is the same conversation")
        routes.routed(UUID().uuidString, bluetooth: true, peer: peer.toShort())
        XCTAssertFalse(routes.wentByAntenna(peer), "A newer message left by Bluetooth")
        routes.receivedByAntenna(UUID().uuidString, peer: peer)
        XCTAssertTrue(routes.wentByAntenna(peer))
        routes.forget()
        XCTAssertTrue(routes.records.isEmpty)
        XCTAssertFalse(routes.wentByAntenna(peer))
    }

    func testDeliveredRoutesSurviveARestartWithinTheirCapacity() throws {
        let keychain = BrandMeshKeychain(service: "app.meshmo.tests.routes.\(UUID().uuidString)")
        defer { keychain.destroy() }
        let routes = BrandRoutes()
        routes.attach(keychain)
        routes.antennaQueued("pending")
        routes.antennaResult(id, delivered: true, peer: peer)
        routes.routed("bluetooth", bluetooth: true, peer: peer)
        let restored = BrandRoutes()
        restored.attach(keychain)
        XCTAssertEqual(restored.records[id], BrandRouteRecord(antenna: .delivered))
        XCTAssertEqual(restored.records["bluetooth"], BrandRouteRecord(bluetooth: true))
        XCTAssertNil(restored.records["pending"], "Only delivered routes are kept")

        for index in 0...BrandRoutes.capacity { routes.routed("m\(index)", bluetooth: true, peer: peer) }
        XCTAssertEqual(routes.records.count, BrandRoutes.capacity)
        XCTAssertNil(routes.records[id], "The oldest route goes first")
    }

    func testAntennaRules() {
        XCTAssertEqual(BrandAntennaRules.proximity(rssi: -65), .near)
        XCTAssertEqual(BrandAntennaRules.proximity(rssi: -66), .far)
        XCTAssertEqual(BrandAntennaRules.proximity(rssi: 127), .far, "No reading")
        XCTAssertTrue(BrandAntennaRules.isAntenna(name: "RNode 3F2A", services: []))
        XCTAssertTrue(BrandAntennaRules.isAntenna(name: nil, services: [BrandRNodeLink.service]))
        XCTAssertFalse(BrandAntennaRules.isAntenna(name: "Headphones", services: []))
        let uuid = UUID(uuidString: "00000000-0000-0000-0000-00000000ABCD")!
        XCTAssertEqual(BrandAntennaRules.displayName("  RNode 91C0 ", identifier: uuid), "RNode 91C0")
        XCTAssertEqual(BrandAntennaRules.displayName(" ", identifier: uuid), "RNode ABCD")
        XCTAssertEqual(BrandAntennaRules.linkState(radio: "online", bluetooth: .poweredOff, searching: 999), .linked)
        XCTAssertEqual(BrandAntennaRules.linkState(radio: "configuring", bluetooth: .poweredOn, searching: 10), .searching)
        XCTAssertEqual(BrandAntennaRules.linkState(radio: "disconnected", bluetooth: .poweredOn, searching: 46), .outOfRange)
        XCTAssertEqual(BrandAntennaRules.linkState(radio: "disconnected", bluetooth: .poweredOff, searching: 0),
                       .bluetoothUnavailable)
        XCTAssertEqual(BrandAntennaRules.blocker(.unauthorized), .denied)
        XCTAssertNil(BrandAntennaRules.blocker(.poweredOn))
    }

    func testScannedAddressGetsItsOwnConversation() {
        let address = "0123456789abcdef0123456789abcdef"
        let scanned = PeerID(str: BrandLXMFTransport.scannedPrefix + address)
        let sink = EventSink()
        let transport = BrandLXMFTransport(sendCommand: { _ in }, nickname: { _ in nil })
        transport.eventDelegate = sink
        transport.setContacts([BrandLXMFTransport.scannedPrefix + address: address])
        transport.handle(["event": "ready", "address": String(repeating: "f", count: 32)])
        transport.handle(["event": "received", "source": address, "message_id": UUID().uuidString, "text": "salut",
                          "timestamp": 1_800_000_000.0])
        XCTAssertEqual(sink.messages.first?.senderPeerID, scanned)

        // Once exchanged over Bluetooth, the Noise contact owns the address.
        transport.setContacts([BrandLXMFTransport.scannedPrefix + address: address,
                               peer.id: address])
        transport.handle(["event": "received", "source": address, "message_id": UUID().uuidString, "text": "re",
                          "timestamp": 1_800_000_001.0])
        XCTAssertEqual(sink.messages.last?.senderPeerID, peer)
    }
}
