import BitFoundation
import Foundation
import os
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

/// A sink that says whether the conversation took the message, as ChatViewModel does.
@MainActor
private final class AcceptingSink: SynchronousMessageTransportEventDelegate {
    var accepts = true
    var messages: [BitchatMessage] = []

    func didReceiveTransportEvent(_ event: TransportEvent) {}

    func didReceiveTransportMessageSynchronously(_ message: BitchatMessage) -> Bool {
        messages.append(message)
        return accepts
    }
}

@MainActor
final class BrandMeshTests: XCTestCase {
    private let noiseKey = Data(repeating: 0xAB, count: 32)
    private let address = "0123456789abcdef0123456789abcdef"
    private var commands: [[String: Any]] = []

    private var contact: PeerID { PeerID(hexData: noiseKey) }

    /// The routes go to `routes`, or to a throwaway instance: never to the app's own, which
    /// writes to the Keychain.
    private func makeTransport(running: Bool = true, routes: BrandRoutes? = nil,
                               known: Set<String> = []) -> (BrandLXMFTransport, EventSink) {
        let routes = routes ?? BrandRoutes()
        let transport = BrandLXMFTransport(sendCommand: { [weak self] in self?.commands.append($0) },
                                           nickname: { _ in "Alice" }, isKnown: { known.contains($0) }, routes: { routes })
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

    func testRouteLabelOnlyForAcceptedMessagesAndNoFutureDates() throws {
        let routes = BrandRoutes()
        let (transport, _) = makeTransport(routes: routes)
        let sink = AcceptingSink()
        transport.eventDelegate = sink
        sink.accepts = false
        let duplicate = UUID().uuidString
        transport.handle(["event": "received", "source": address, "message_id": duplicate, "text": "déjà reçu",
                          "timestamp": 1_800_000_000.0])
        XCTAssertEqual(sink.messages.count, 1)
        XCTAssertNil(routes.records[duplicate], "Already delivered over Bluetooth: no antenna label")

        sink.accepts = true
        let fresh = UUID().uuidString
        let before = Date()
        transport.handle(["event": "received", "source": address, "message_id": fresh, "text": "salut",
                          "timestamp": Date().timeIntervalSince1970 + 3600])
        XCTAssertEqual(routes.records[fresh], BrandRouteRecord(antenna: .delivered))
        XCTAssertTrue(routes.wentByAntenna(contact))
        let timestamp = try XCTUnwrap(sink.messages.last?.timestamp)
        XCTAssertLessThanOrEqual(timestamp, Date())
        XCTAssertGreaterThanOrEqual(timestamp, before.addingTimeInterval(-1), "Brought back to now")
    }

    func testRoomBlockAlsoDropsPrivateMessagesByAntenna() {
        let routes = BrandRoutes()
        let transport = BrandLXMFTransport(sendCommand: { _ in }, nickname: { _ in nil }, isBlocked: { [address] in $0 == address },
                                           routes: { routes })
        let sink = EventSink()
        transport.eventDelegate = sink
        transport.setContacts([noiseKey.hexEncodedString(): address])
        transport.handle(["event": "ready", "address": String(repeating: "f", count: 32)])
        transport.handle(["event": "received", "source": address, "message_id": UUID().uuidString, "text": "salut",
                          "timestamp": 1_800_000_000.0])
        XCTAssertTrue(sink.messages.isEmpty)
        XCTAssertTrue(routes.records.isEmpty, "A dropped message leaves no route")
    }

    func testReachabilityNeedsRuntimeContactAndPath() throws {
        let (idle, _) = makeTransport(running: false)
        idle.handle(["event": "path", "address": address, "known": true])
        XCTAssertFalse(idle.isPeerReachable(contact))
        XCTAssertTrue(commands.isEmpty, "Nothing is watched before the runtime is ready")

        let (transport, _) = makeTransport()
        let watch = try XCTUnwrap(commands.last)
        XCTAssertEqual(watch["cmd"] as? String, "watch")
        XCTAssertEqual(watch["addresses"] as? [String], [address], "The runtime watches the contact's address")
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

        transport.handle(["event": "path", "address": address, "known": true])
        transport.stop()
        XCTAssertFalse(transport.isPeerReachable(contact), "After a panic wipe nobody is reachable")
        commands.removeAll()
        transport.sendPrivateMessage("trop tard", to: contact, recipientNickname: "Alice", messageID: UUID().uuidString)
        XCTAssertTrue(commands.isEmpty, "After a panic wipe nothing is sent")
    }

    func testSendCarriesTheMessageIDAndDeliveryProofMarksDelivered() throws {
        let routes = BrandRoutes()
        let (transport, sink) = makeTransport(routes: routes)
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
        XCTAssertEqual(routes.records[id]?.antenna, .delivered)
        XCTAssertTrue(routes.wentByAntenna(contact))
    }

    func testFailedDeliveryMarksNothingDelivered() {
        let routes = BrandRoutes()
        let (transport, sink) = makeTransport(routes: routes)
        let id = UUID().uuidString
        transport.sendPrivateMessage("bonjour", to: contact, recipientNickname: "Alice", messageID: id)
        transport.handle(["event": "delivery", "message_id": id, "delivered": false])
        XCTAssertFalse(sink.delivered(id))
        XCTAssertEqual(routes.records[id]?.antenna, .notUsed)
        XCTAssertFalse(routes.wentByAntenna(contact))
        XCTAssertNil(BrandRouteRules.label(delivered: false, record: routes.records[id]), "No more \"on its way by antenna\"")

        transport.handle(["event": "delivery", "message_id": id, "delivered": true])
        XCTAssertFalse(sink.delivered(id), "One answer per message")
    }

    func testAStoredMessageStaysOnItsWayAndIsSentAgainOnceTheContactIsHeard() {
        let routes = BrandRoutes()
        let (transport, sink) = makeTransport(routes: routes)
        let id = UUID().uuidString
        let send = { transport.sendPrivateMessage("bonjour", to: self.contact, recipientNickname: "Alice", messageID: id) }
        transport.handle(["event": "path", "address": address, "known": true, "routed": true])
        send()
        // antennaQueued is recorded on the next turn of the main queue.
        let queued = expectation(description: "queued")
        DispatchQueue.main.async { queued.fulfill() }
        wait(for: [queued], timeout: 5)
        transport.handle(["event": "stored", "message_id": id])
        XCTAssertFalse(sink.delivered(id))
        XCTAssertEqual(routes.records[id]?.antenna, .pending)

        commands.removeAll()
        var heard: [PeerID] = []
        transport.onReachable = { heard.append($0); send() }
        transport.handle(["event": "path", "address": address, "known": true, "routed": true])
        XCTAssertEqual(heard, [contact])
        XCTAssertEqual(commands.count, 1)
        transport.handle(["event": "delivery", "message_id": id, "delivered": true])
        XCTAssertTrue(sink.delivered(id))
        XCTAssertEqual(routes.records[id]?.antenna, .delivered)
    }

    func testPathRecoveryWhileDeliveryIsPendingDoesNotDuplicateSend() {
        let (transport, sink) = makeTransport()
        let id = UUID().uuidString
        commands.removeAll()
        func send() {
            transport.sendPrivateMessage("bonjour", to: contact, recipientNickname: "Alice", messageID: id)
        }
        send()
        for routed in [false, true] {
            transport.handle(["event": "path", "address": address, "known": true, "routed": routed])
            send()
        }
        XCTAssertEqual(commands.count, 1)
        XCTAssertFalse(sink.delivered(id))
        transport.handle(["event": "delivery", "message_id": id, "delivered": true])
        XCTAssertTrue(sink.delivered(id))
    }

    func testOneSendAtATimePerMessage() {
        let (transport, sink) = makeTransport()
        let id = UUID().uuidString
        commands.removeAll()
        let send = { transport.sendPrivateMessage("bonjour", to: self.contact, recipientNickname: "Alice", messageID: id) }
        send()
        send()
        XCTAssertEqual(commands.count, 1, "The router's repeat waits for the answer")
        transport.handle(["event": "delivery", "message_id": id, "delivered": false])
        send()
        XCTAssertEqual(commands.count, 2)
        transport.handle(["event": "delivery", "message_id": id, "delivered": true])
        XCTAssertTrue(sink.delivered(id))
    }

    /// Knowing an address does not put the person in radio range.
    func testTheInternetIsTriedAlongsideTheAntenna() {
        let (lxmf, _) = makeTransport()
        let internet = MockTransport()
        lxmf.internet = internet
        let receipt = ReadReceipt(originalMessageID: "m", readerID: PeerID(str: "0011223344556677"), readerNickname: "moi")
        lxmf.handle(["event": "path", "address": address, "known": true, "routed": false])
        XCTAssertTrue(lxmf.isPeerReachable(contact))
        XCTAssertFalse(lxmf.canDeliverPromptly(to: contact), "No path, no Internet: couriers get a copy")
        lxmf.sendPrivateMessage("seul", to: contact, recipientNickname: "Alice", messageID: UUID().uuidString)
        lxmf.sendReadReceipt(receipt, to: contact)
        XCTAssertTrue(internet.sentPrivateMessages.isEmpty)
        XCTAssertTrue(internet.sentReadReceipts.isEmpty)

        internet.reachablePeers = [contact]
        commands.removeAll()
        let id = UUID().uuidString
        XCTAssertTrue(lxmf.canDeliverPromptly(to: contact))
        lxmf.sendPrivateMessage("les 2", to: contact, recipientNickname: "Alice", messageID: id)
        lxmf.sendReadReceipt(receipt, to: contact)
        lxmf.sendFavoriteNotification(to: contact, isFavorite: true)
        XCTAssertEqual(commands.first?["message_id"] as? String, id)
        XCTAssertEqual(internet.sentPrivateMessages.map(\.messageID), [id], "Same ID: the recipient keeps one copy")
        XCTAssertEqual(internet.sentReadReceipts.count, 1)
        XCTAssertEqual(internet.sentFavoriteNotifications.count, 1)

        internet.reachablePeers = []
        lxmf.handle(["event": "path", "address": address, "known": true, "routed": true])
        XCTAssertTrue(lxmf.canDeliverPromptly(to: contact))
    }

    func testACopyAlreadyReceivedGetsNoAntennaLabel() {
        let routes = BrandRoutes()
        let id = UUID().uuidString
        let (transport, sink) = makeTransport(routes: routes, known: [id])
        transport.handle(["event": "received", "source": address, "message_id": id, "text": "salut", "timestamp": 1_800_000_000.0])
        XCTAssertTrue(sink.messages.isEmpty)
        XCTAssertFalse(routes.wentByAntenna(contact))
    }

    func testAntennaContactsWithoutANameStayApart() {
        let first = PeerID(str: BrandLXMFTransport.scannedPrefix + address)
        let second = PeerID(str: BrandLXMFTransport.scannedPrefix + "012" + String(repeating: "f", count: 29))
        XCTAssertNotEqual(BrandLXMFTransport.fallbackName(first), BrandLXMFTransport.fallbackName(second))
        XCTAssertEqual(BrandLXMFTransport.fallbackName(contact), String(contact.id.prefix(8)))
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

    /// Points the process-wide mesh at the test Keychain service and starts it, with a test
    /// identity and a 28 dBm request that the app must lower to 22 dBm. Does not wait for
    /// Python. Skips the test when the mesh already runs on another Keychain service.
    static func useTestKeychain() throws {
        let mesh = BrandMesh.shared
        if mesh.status == .stopped {
            mesh.start(keychain: BrandMeshKeychain(service: keychainService), radio: ["tx_power": 28])
        }
        guard mesh.keychain.service == keychainService else {
            throw XCTSkip("The mesh runs on another Keychain service")
        }
    }

    /// Starts the process-wide runtime once and waits for its address.
    static func startRuntime() async throws -> String {
        try useTestKeychain()
        let mesh = BrandMesh.shared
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

    // `bind` and `unbind` are test seams of Debug builds.
    #if DEBUG
    func testAddressOfABluetoothContactIsReportedNotOpened() async throws {
        _ = try await Self.startRuntime()
        let mesh = BrandMesh.shared
        let key = Data(repeating: 0x5A, count: 32)
        let publicKey = try BrandRNSIdentity.publicKey(Data((0..<64).map { UInt8($0) }))
        let address = BrandLXMFAddress(destinationHash: BrandLXMFAddressCodec.deliveryHash(publicKey), publicKey: publicKey)
        XCTAssertTrue(try mesh.bind(noiseKey: key, address: address.hex, publicKey: publicKey))
        defer { try? mesh.unbind(noiseKey: key) }
        guard case .linked = try mesh.openScanned(address) else { return XCTFail("Never opened silently") }
    }

    /// An address heard through the exchange stays in memory, belongs to one contact, and
    /// reaches the Keychain once a message goes over the antenna. Needs no Python.
    func testExchangedAddressIsHeardOwnedByOneContactThenKept() throws {
        try Self.useTestKeychain()
        let mesh = BrandMesh.shared
        let owner = Data(repeating: 0x61, count: 32)
        let other = Data(repeating: 0x62, count: 32)
        let local = Data(repeating: 0x63, count: 32)
        let publicKey = try BrandRNSIdentity.publicKey(Data((0..<64).map { UInt8(64 + $0) }))
        let address = BrandLXMFAddress(destinationHash: BrandLXMFAddressCodec.deliveryHash(publicKey), publicKey: publicKey)
        func exchange(from remote: Data) -> BrandLXMFExchanger.Received {
            .init(address: address, remoteStaticKey: remote, localStaticKey: local, signature: Data(repeating: 0, count: 64))
        }
        defer {
            try? mesh.unbind(noiseKey: owner)
            try? mesh.unbind(noiseKey: other)
        }

        XCTAssertTrue(mesh.accept(exchange(from: owner)))
        XCTAssertNil(try mesh.keychain.contacts()[owner.hexEncodedString()], "Neither a favorite nor a conversation: memory only")
        XCTAssertFalse(mesh.accept(exchange(from: other)), "One address belongs to one contact")
        XCTAssertTrue(mesh.accept(exchange(from: owner)), "The same contact may send it again")
        guard case .linked = try mesh.openScanned(address) else { return XCTFail("A heard address is never opened as a stranger's") }

        mesh.transport.onTraffic?(PeerID(hexData: owner).toShort())
        let kept = try XCTUnwrap(try mesh.keychain.contacts()[owner.hexEncodedString()], "Kept once a message goes over the antenna")
        XCTAssertEqual(kept, BrandMeshContact(address: address.hex, publicKey: publicKey.hexEncodedString()))
        XCTAssertFalse(mesh.accept(exchange(from: other)), "Still one contact once stored")
    }

    /// The exchange comes before the first message: the address reaches the Keychain once the
    /// contact is a favorite, without any antenna.
    func testHeardAddressIsKeptOnceTheContactIsAFavorite() throws {
        try Self.useTestKeychain()
        try XCTSkipIf(BrandMesh.shared.wiped, "Another test wiped the mesh of this process")
        let mesh = BrandMesh.shared
        let owner = Data(repeating: 0x66, count: 32)
        let publicKey = try BrandRNSIdentity.publicKey(Data((0..<64).map { UInt8(150 + $0) }))
        let address = BrandLXMFAddress(destinationHash: BrandLXMFAddressCodec.deliveryHash(publicKey), publicKey: publicKey)
        defer {
            FavoritesPersistenceService.shared.removeFavorite(peerNoisePublicKey: owner)
            try? mesh.unbind(noiseKey: owner)
        }
        XCTAssertTrue(mesh.accept(.init(address: address, remoteStaticKey: owner, localStaticKey: Data(repeating: 0x67, count: 32),
                                        signature: Data(repeating: 0, count: 64))))
        mesh.keepHeard()
        XCTAssertNil(try mesh.keychain.contacts()[owner.hexEncodedString()], "Someone only met is not stored")

        FavoritesPersistenceService.shared.addFavorite(peerNoisePublicKey: owner, peerNickname: "Alice")
        mesh.keepHeard()
        XCTAssertEqual(try mesh.keychain.contacts()[owner.hexEncodedString()]?.address, address.hex)
    }

    /// A person scanned first, then met over Bluetooth, keeps one contact and one conversation.
    func testScannedContactJoinsTheBluetoothOne() throws {
        try Self.useTestKeychain()
        let mesh = BrandMesh.shared
        let owner = Data(repeating: 0x64, count: 32)
        let publicKey = try BrandRNSIdentity.publicKey(Data((0..<64).map { UInt8(100 + $0) }))
        let address = BrandLXMFAddress(destinationHash: BrandLXMFAddressCodec.deliveryHash(publicKey), publicKey: publicKey)
        defer { try? mesh.unbind(noiseKey: owner) }
        let scanned = BrandLXMFTransport.scannedPrefix + address.hex
        XCTAssertEqual(try mesh.openScanned(address), .conversation(PeerID(str: scanned)))
        XCTAssertTrue(mesh.accept(.init(address: address, remoteStaticKey: owner, localStaticKey: Data(repeating: 0x65, count: 32),
                                        signature: Data(repeating: 0, count: 64))))
        let contacts = try mesh.keychain.contacts()
        XCTAssertNil(contacts[scanned])
        XCTAssertEqual(contacts[owner.hexEncodedString()]?.address, address.hex, "Kept, as the scanned address was")
        guard case .linked = try mesh.openScanned(address) else { return XCTFail("The Bluetooth contact owns the address") }
    }
    #endif

    /// Two Meshmo without any antenna must still exchange addresses over Bluetooth.
    func testOurAddressIsReadyWithoutAnAntennaOrPython() throws {
        try XCTSkipIf(BrandMesh.shared.wiped, "Another test wiped the mesh of this process")
        BrandMesh.shared.startIfConfigured()
        let identity = try XCTUnwrap(BrandMesh.ownIdentity)
        let own = try XCTUnwrap(BrandMesh.ownAddress)
        XCTAssertEqual(own.publicKey, try BrandRNSIdentity.publicKey(identity))
        XCTAssertTrue(BrandLXMFAddressCodec.matches(own))
    }

    func testOurAddressIsTheOneReticulumComputes() async throws {
        let address = try await Self.startRuntime()
        XCTAssertEqual(BrandMesh.ownAddress?.hex, address)
        XCTAssertEqual(BrandMesh.ownIdentity, try BrandMesh.shared.keychain.loadOrCreateIdentity())
    }

    func testAntennaReceivesEuropeanSettingsAndComesOnline() async throws {
        let address = try await Self.startRuntime()
        XCTAssertEqual(address.count, 32)

        let runtime = BrandPythonRuntime.shared
        let previousWrite = runtime.onRadioWrite
        let written = OSAllocatedUnfairLock(initialState: Data())
        runtime.onRadioWrite = { data in written.withLock { $0.append(data) } }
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
            let data = written.withLock { $0 }
            settings = Dictionary(Self.frames(data).map { ($0.0, $0.1) }, uniquingKeysWith: { first, _ in first })
        }
        XCTAssertEqual(settings[0x08], Data([0x73]), "detect")
        XCTAssertEqual(settings[0x01], Data([0x33, 0xD3, 0xE6, 0x08]), "869.525 MHz")
        XCTAssertEqual(settings[0x02], Data([0x00, 0x03, 0xD0, 0x90]), "250 kHz")
        XCTAssertEqual(settings[0x03], Data([22]), "power capped at 22 dBm")
        XCTAssertEqual(settings[0x04], Data([11]), "SF 11")
        XCTAssertEqual(settings[0x05], Data([5]), "CR 4/5")
        XCTAssertEqual(settings[0x0B], Data([0x09, 0xC4]), "short-term airtime limit 25 %")
        XCTAssertEqual(settings[0x0C], Data([0x03, 0xE8]), "long-term airtime limit 10 %")
        XCTAssertEqual(settings[0x06], Data([0x01]), "radio on")

        // The antenna confirms each setting, here in 3-byte chunks. Without both airtime
        // limits the radio stays off line.
        func confirm(_ commands: [UInt8]) {
            var reply = Data([0xC0, 0x08, 0x46, 0xC0])
            for command in commands {
                reply.append(contentsOf: [0xC0, command])
                reply.append(settings[command] ?? Data())
                reply.append(0xC0)
            }
            stride(from: 0, to: reply.count, by: 3).forEach {
                runtime.radioReceived(reply.subdata(in: $0..<min($0 + 3, reply.count)))
            }
        }
        confirm([0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x0C])
        try await Task.sleep(nanoseconds: 500_000_000)
        XCTAssertFalse(states.contains("online"), "The short-term limit is not confirmed")
        confirm([0x0B])
        for _ in 0..<100 where !states.contains("online") {
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTAssertEqual(states.first, "configuring")
        XCTAssertTrue(states.contains("online"))

        // Battery (charged, 82 %) and channel statistics (long-window airtime 3.40 %).
        runtime.radioReceived(Data([0xC0, 0x27, 0x03, 82, 0xC0]))
        runtime.radioReceived(Data([0xC0, 0x25, 0x00, 0x10, 0x01, 0x54, 0, 0, 0, 0, 0x50, 0x40, 0xFF, 0xC0]))
        for _ in 0..<100 where BrandMesh.shared.radioStats.airtime == nil {
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTAssertEqual(BrandMesh.shared.radioStats, BrandRadioStats(battery: 82, airtime: 3.4))
        // A board without a battery gauge reports an unknown state: no figure.
        runtime.radioReceived(Data([0xC0, 0x27, 0x00, 0, 0xC0]))
        for _ in 0..<100 where BrandMesh.shared.radioStats.battery != nil {
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTAssertEqual(BrandMesh.shared.radioStats, BrandRadioStats(battery: nil, airtime: 3.4))
    }
}

// The loopback tests reach their peer through `connectLocalTestPeer`, a seam of Debug builds.
#if DEBUG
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

@MainActor
final class BrandRoomLoopbackTests: XCTestCase {
    func testRoomRoundTripWithPythonPeer() async throws {
        guard let port = ProcessInfo.processInfo.environment["MESHMO_ROOM_PEER"].flatMap({ Int($0) }) else {
            throw XCTSkip("Set MESHMO_ROOM_PEER=<port> to run against room_peer.py")
        }
        _ = try await BrandMeshRuntimeTests.startRuntime()
        let room = BrandRoom.shared
        BrandMesh.shared.connectLocalTestPeer(port: port)

        var challenge: BrandRoomMessage?
        for _ in 0..<600 where challenge == nil {
            challenge = room.messages.first { !$0.isMine && $0.text.hasPrefix("passmot-room-") }
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        let received = try XCTUnwrap(challenge, "No signed message from the Python peer in the room")
        XCTAssertEqual(received.nickname, "Python")
        XCTAssertEqual(room.send("reply:" + received.text, nickname: "Simulator", online: true, addressReady: true), .ready)
        for _ in 0..<50 where room.sending { try await Task.sleep(nanoseconds: 100_000_000) }
        XCTAssertTrue(room.messages.contains { $0.isMine && $0.text == "reply:" + received.text }, "The antenna took the message")
        // Leaves the packet time to go out before the test process ends.
        try await Task.sleep(nanoseconds: 3_000_000_000)
    }
}
#endif

/// Same vectors as Android's MeshmoLxmfExchangeTest.
final class BrandLXMFExchangeTests: XCTestCase {
    // rns 1.6.2: RNS.Identity.from_bytes(bytes(range(64))).
    private let publicKeyHex = "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f"
        + "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
    private let addressHex = "fae321c442e3c9bdcd7a3e79d850e03c"
    private var address: BrandLXMFAddress {
        BrandLXMFAddress(destinationHash: Data(hexString: addressHex)!, publicKey: Data(hexString: publicKeyHex)!)
    }

    // docs/LXMF-ADDRESS-EXCHANGE.md, "Vecteur de test (v2)": the same packet as Android's.
    private let identity = Data((0..<64).map { UInt8($0) })
    private let senderKey = Data((0x40..<0x60).map { UInt8($0) })
    private let recipientKey = Data((0x60..<0x80).map { UInt8($0) })
    private let vectorHex = "fa02fae321c442e3c9bdcd7a3e79d850e03c"
        + "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f"
        + "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
        + "4270f5382eb79127559ca217473dbb4e271470a42e02c9faceb0bfb594712af4"
        + "00db84ecc432f5a148a4fb87717992951336331e3117bf7658d02c39e7e31008"
    private var vector: Data { Data(hexString: vectorHex)! }

    private final class Link: BrandLXMFExchanger.Link {
        var sessions: [PeerID: BrandLXMFExchanger.Session] = [:]
        var localStaticKey: Data
        var sent: [(PeerID, Data)] = []
        init(localStaticKey: Data) { self.localStaticKey = localStaticKey }
        func session(for peerID: PeerID) -> BrandLXMFExchanger.Session? { sessions[peerID] }
        func send(_ plaintext: Data, to peerID: PeerID, sessionGeneration: UUID) { sent.append((peerID, plaintext)) }
    }

    func testDeliveryHashMatchesReticulum() throws {
        XCTAssertEqual(BrandLXMFAddressCodec.deliveryHash(address.publicKey).hexEncodedString(), addressHex)
        XCTAssertEqual(try BrandRNSIdentity.publicKey(identity).hexEncodedString(), publicKeyHex)
        XCTAssertTrue(BrandLXMFAddressCodec.matches(address))
        let wrong = BrandLXMFAddress(destinationHash: Data(repeating: 0, count: 16), publicKey: address.publicKey)
        XCTAssertFalse(BrandLXMFAddressCodec.matches(wrong))
    }

    func testReferenceVectorV2() throws {
        XCTAssertEqual(vector.count, 146)
        XCTAssertTrue(BrandLXMFExchange.isExchange(vector))
        XCTAssertEqual(BrandLXMFAddressCodec.decode(vector, sender: senderKey, recipient: recipientKey), address)
        // CryptoKit's signature differs from Reticulum's but carries the same binding.
        let ours = try XCTUnwrap(BrandLXMFAddressCodec.encode(identity: identity, sender: senderKey, recipient: recipientKey))
        XCTAssertEqual(ours.count, 146)
        XCTAssertEqual(ours.prefix(82), vector.prefix(82))
        XCTAssertEqual(BrandLXMFAddressCodec.decode(ours, sender: senderKey, recipient: recipientKey), address)
    }

    func testExchangeIsBoundToTheSessionKeys() {
        let other = Data(repeating: 0x11, count: 32)
        XCTAssertNil(BrandLXMFAddressCodec.decode(vector, sender: other, recipient: recipientKey),
                     "Replayed by a phone with another static key")
        XCTAssertNil(BrandLXMFAddressCodec.decode(vector, sender: senderKey, recipient: other), "Meant for someone else")
        XCTAssertNil(BrandLXMFAddressCodec.decode(vector, sender: recipientKey, recipient: senderKey))
        var signature = vector
        signature[145] ^= 1
        XCTAssertNil(BrandLXMFAddressCodec.decode(signature, sender: senderKey, recipient: recipientKey))
        var hash = vector
        hash[2] ^= 1
        XCTAssertNil(BrandLXMFAddressCodec.decode(hash, sender: senderKey, recipient: recipientKey))
    }

    func testVersionOneAndMalformedPacketsAreIgnored() {
        let v1 = Data([0xFA, 0x01]) + address.destinationHash + address.publicKey
        XCTAssertTrue(BrandLXMFExchange.isExchange(v1), "Kept away from BitChat's payload decoding")
        XCTAssertFalse(BrandLXMFAddressCodec.isWellFormed(v1))
        XCTAssertNil(BrandLXMFAddressCodec.decode(v1, sender: senderKey, recipient: recipientKey))
        XCTAssertNil(BrandLXMFAddressCodec.decode(vector.prefix(145), sender: senderKey, recipient: recipientKey))
        XCTAssertNil(BrandLXMFAddressCodec.decode(vector + Data([0]), sender: senderKey, recipient: recipientKey))
        var type = vector
        type[0] = 0x01
        XCTAssertNil(BrandLXMFAddressCodec.decode(type, sender: senderKey, recipient: recipientKey))
        XCTAssertFalse(BrandLXMFExchange.isExchange(type))
        XCTAssertFalse(BrandLXMFExchange.isExchange(Data()))
    }

    func testAddressLeavesOncePerPeerAndNoiseGeneration() throws {
        let exchanger = BrandLXMFExchanger()
        let link = Link(localStaticKey: senderKey)
        let peerA = PeerID(str: "aaaaaaaaaaaaaaaa")
        let peerB = PeerID(str: "bbbbbbbbbbbbbbbb")
        let peerC = PeerID(str: "cccccccccccccccc")
        link.sessions = [peerA: .init(generation: UUID(), remoteStaticKey: recipientKey),
                         peerB: .init(generation: UUID(), remoteStaticKey: Data(repeating: 2, count: 32))]
        XCTAssertFalse(exchanger.offer(link, to: peerA, identity: nil), "No identity yet")
        XCTAssertFalse(exchanger.offer(link, to: peerC, identity: identity), "No session")
        XCTAssertTrue(exchanger.offer(link, to: peerA, identity: identity))
        XCTAssertFalse(exchanger.offer(link, to: peerA, identity: identity))
        XCTAssertTrue(exchanger.offer(link, to: peerB, identity: identity))
        link.sessions[peerA] = .init(generation: UUID(), remoteStaticKey: recipientKey)
        XCTAssertTrue(exchanger.offer(link, to: peerA, identity: identity), "New Noise generation")
        XCTAssertFalse(exchanger.offer(link, to: peerA, identity: identity))
        XCTAssertEqual(link.sent.map(\.0), [peerA, peerB, peerA])
        XCTAssertEqual(BrandLXMFAddressCodec.decode(link.sent[0].1, sender: senderKey, recipient: recipientKey), address)
        XCTAssertNil(BrandLXMFAddressCodec.decode(link.sent[1].1, sender: senderKey, recipient: recipientKey),
                     "Each peer gets its own binding")
        exchanger.clear()
        XCTAssertTrue(exchanger.offer(link, to: peerA, identity: identity), "A panic wipe forgets")
    }

    func testALostExchangeIsSentAgainAndLessOnceThePeerAnswered() {
        var now: TimeInterval = 0
        let exchanger = BrandLXMFExchanger(now: { now })
        let link = Link(localStaticKey: recipientKey)
        let silent = PeerID(str: "aaaaaaaaaaaaaaaa")
        let answering = PeerID(str: "bbbbbbbbbbbbbbbb")
        let generation = UUID()
        link.sessions = [silent: .init(generation: UUID(), remoteStaticKey: Data(repeating: 2, count: 32)),
                         answering: .init(generation: generation, remoteStaticKey: senderKey)]
        func offerBoth() { [silent, answering].forEach { exchanger.offer(link, to: $0, identity: identity) } }

        offerBoth()
        now = 14.9
        offerBoth()
        XCTAssertEqual(link.sent.count, 2)
        XCTAssertNotNil(exchanger.receive(link, vector, from: answering, generation: generation))
        now = 15
        offerBoth()
        XCTAssertEqual(link.sent.count, 4)
        now += 60
        offerBoth()
        now += 3_600
        offerBoth()
        XCTAssertEqual(link.sent.filter { $0.0 == silent }.count, 3)
        XCTAssertEqual(link.sent.filter { $0.0 == answering }.count, 2)
    }

    func testOneReceivedExchangePerPeerAndGeneration() throws {
        let exchanger = BrandLXMFExchanger()
        let link = Link(localStaticKey: recipientKey)
        let peer = PeerID(str: "aaaaaaaaaaaaaaaa")
        let generation = UUID()
        link.sessions[peer] = .init(generation: generation, remoteStaticKey: Data(repeating: 0x11, count: 32))
        XCTAssertNil(exchanger.receive(link, vector, from: peer, generation: generation),
                     "The session's remote key differs from the signed one")
        link.sessions[peer] = .init(generation: generation, remoteStaticKey: senderKey)
        XCTAssertNil(exchanger.receive(link, vector, from: peer, generation: generation), "One try per generation")

        let next = UUID()
        XCTAssertNil(exchanger.receive(link, vector, from: peer, generation: next), "Not the live session")
        link.sessions[peer] = .init(generation: UUID(), remoteStaticKey: senderKey)
        let live = try XCTUnwrap(link.sessions[peer]?.generation)
        XCTAssertNil(exchanger.receive(link, vector.prefix(10), from: peer, generation: live))
        let received = try XCTUnwrap(exchanger.receive(link, vector, from: peer, generation: live),
                                     "A malformed packet does not use up the generation")
        XCTAssertEqual(received.address, address)
        XCTAssertEqual(received.remoteStaticKey, senderKey)
        XCTAssertEqual(received.localStaticKey, recipientKey)
        XCTAssertNil(exchanger.receive(link, vector, from: peer, generation: live))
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

    func testAddressPreparationEndsOnFailure() {
        XCTAssertEqual(BrandAntennaRules.addressState(.stopped), .preparing)
        XCTAssertEqual(BrandAntennaRules.addressState(.starting), .preparing)
        XCTAssertEqual(BrandAntennaRules.addressState(.preparing(address: "local")), .preparing)
        XCTAssertEqual(BrandAntennaRules.addressState(.running(address: "local")), .ready)
        XCTAssertNil(BrandAntennaRules.addressState(.failed("offline")))
    }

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
        XCTAssertFalse(BrandAntennaRules.isAntenna(name: "Ruuvi 09A1", services: [BrandRNodeLink.service]))
        XCTAssertTrue(BrandAntennaRules.isAntenna(name: "RNode 3F2A", services: [BrandRNodeLink.service]))
        XCTAssertTrue(BrandAntennaRules.isOtherDevice(name: "Ruuvi 09A1"))
        XCTAssertFalse(BrandAntennaRules.isOtherDevice(name: "RNode 3F2A"))
        XCTAssertFalse(BrandAntennaRules.isOtherDevice(name: nil))
        XCTAssertFalse(BrandAntennaRules.isOtherDevice(name: " "))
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
        XCTAssertEqual(BrandAntennaRules.battery(82), 82)
        XCTAssertNil(BrandAntennaRules.battery(-1))
        XCTAssertNil(BrandAntennaRules.battery(101))
        XCTAssertEqual(BrandAntennaRules.airtime(3.4), 3.4)
        XCTAssertNil(BrandAntennaRules.airtime(-1))
        XCTAssertNil(BrandAntennaRules.airtime(.nan))
        XCTAssertEqual(BrandAntennaRules.airtimePercent(3.4), 3)
        XCTAssertEqual(BrandAntennaRules.airtimePercent(140), 100)
        XCTAssertEqual(BrandAntennaRules.airtimeFraction(5), 0.5, accuracy: 0.0001)
        XCTAssertEqual(BrandAntennaRules.airtimeFraction(25), 1)
        XCTAssertEqual(BrandAntennaRules.airtimeFraction(.nan), 0)
    }

    func testScannedAddressGetsItsOwnConversation() {
        let address = "0123456789abcdef0123456789abcdef"
        let scanned = PeerID(str: BrandLXMFTransport.scannedPrefix + address)
        let sink = EventSink()
        let routes = BrandRoutes()
        let transport = BrandLXMFTransport(sendCommand: { _ in }, nickname: { _ in nil }, routes: { routes })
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

    func testUnreadableStoredRoutesAreNeverReplaced() throws {
        let service = "app.meshmo.tests.routes.\(UUID().uuidString)"
        let keychain = BrandMeshKeychain(service: service)
        defer { keychain.destroy() }
        let item: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: "passmot.lxmf-routes.v1",
        ]
        func stored() -> Data? {
            var result: AnyObject?
            let query = item.merging([kSecReturnData as String: true]) { _, new in new }
            guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else { return nil }
            return result as? Data
        }
        let unreadable = Data("not json".utf8)
        let unreadableItem = item.merging([kSecValueData as String: unreadable]) { _, new in new }
        XCTAssertEqual(SecItemAdd(unreadableItem as CFDictionary, nil), errSecSuccess)

        let routes = BrandRoutes()
        routes.attach(keychain)
        routes.routed("fresh", bluetooth: true, peer: peer)
        XCTAssertEqual(routes.records["fresh"], BrandRouteRecord(bluetooth: true), "Routes still work in memory")
        XCTAssertEqual(stored(), unreadable, "A read error never leads to a replacement")

        // Once the item reads again, what it holds is kept beside the routes made meanwhile.
        XCTAssertEqual(SecItemDelete(item as CFDictionary), errSecSuccess)
        try keychain.saveRoutes([id: "a"])
        routes.routed("later", bluetooth: true, peer: peer)
        XCTAssertEqual(routes.records[id], BrandRouteRecord(antenna: .delivered))
        XCTAssertEqual(try keychain.routes(), [id: "a", "fresh": "b", "later": "b"])
    }
}

/// Public antenna room (docs/PUBLIC-ROOM-ANTENNA.md).
@MainActor
final class BrandRoomTests: XCTestCase {
    // docs/PUBLIC-ROOM-ANTENNA.md, "Vecteur de test" (rns 1.6.2, same bytes in Android's MeshmoRoomTest).
    private let vectorHex = "0100112233445566778899aabbccddeeff000001a25aacbe00"
        + "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f"
        + "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
        + "044cc3a9615175656c7175e28099756e206de28099656e74656e64203f20f09f93a1"
        + "fd95d67d8f1563548c7e6fa84cad45f5e5b51cf6207487120da5fa2888e20232"
        + "b59ad012faf7e1f310ba9c82162bf6d62527aceb312484c845454a2a588aa300"
    private let identity = Data((0..<64).map { UInt8($0) })
    private let vectorText = "Quelqu\u{2019}un m\u{2019}entend ? \u{1F4E1}"
    private var vector: Data { Data(hexString: vectorHex)! }

    func testReferenceVector() throws {
        XCTAssertEqual(vector.count, 187)
        let decoded = try XCTUnwrap(BrandRoomCodec.decode(vector))
        XCTAssertEqual(decoded.id.uuidString, "00112233-4455-6677-8899-AABBCCDDEEFF")
        XCTAssertEqual(decoded.timestamp, 1_796_817_600_000)
        XCTAssertEqual(decoded.nickname, "L\u{E9}a")
        XCTAssertEqual(decoded.text, vectorText)
        let publicKey = try BrandRNSIdentity.publicKey(identity)
        XCTAssertEqual(decoded.publicKey, publicKey)
        XCTAssertEqual(BrandLXMFAddressCodec.deliveryHash(publicKey).hexEncodedString(), "fae321c442e3c9bdcd7a3e79d850e03c")
        let body = BrandRoomCodec.body(publicKey: publicKey, id: decoded.id, timestamp: decoded.timestamp,
                                       nickname: "L\u{E9}a", text: vectorText)
        XCTAssertEqual(body?.count, 123)
        XCTAssertEqual(body, vector.dropLast(64), "Same signed bytes as Reticulum")
        // CryptoKit adds randomness to Ed25519 signatures: ours cannot equal the vector's,
        // but every receiver verifies them, which is what the room needs.
        let ours = try XCTUnwrap(BrandRoomCodec.encode(identity: identity, id: decoded.id, timestamp: decoded.timestamp,
                                                       nickname: "L\u{E9}a", text: vectorText))
        XCTAssertEqual(ours.dropLast(64), vector.dropLast(64))
        XCTAssertEqual(BrandRoomCodec.decode(ours), decoded)
    }

    func testMalformedMessagesAreRefused() throws {
        var tampered = vector
        tampered[100] ^= 1
        XCTAssertNil(BrandRoomCodec.decode(tampered))
        var version = vector
        version[0] = 2
        XCTAssertNil(BrandRoomCodec.decode(version))
        XCTAssertNil(BrandRoomCodec.decode(vector.prefix(120)))
        let key = try BrandRNSIdentity.publicKey(identity)
        XCTAssertNil(BrandRoomCodec.body(publicKey: key, id: UUID(), timestamp: 1, nickname: "a", text: ""))
        XCTAssertNil(BrandRoomCodec.body(publicKey: key, id: UUID(), timestamp: 1, nickname: "a", text: String(repeating: "a", count: 241)))
        XCTAssertNotNil(BrandRoomCodec.body(publicKey: key, id: UUID(), timestamp: 1, nickname: "a", text: String(repeating: "é", count: 120)))
        XCTAssertEqual(BrandRoomCodec.nicknameBytes(String(repeating: "é", count: 13)).count, 24, "Cut between characters")
        let longest = try XCTUnwrap(BrandRoomCodec.encode(identity: identity, id: UUID(), timestamp: 1,
                                                          nickname: String(repeating: "n", count: 30),
                                                          text: String(repeating: "t", count: 240)))
        XCTAssertLessThanOrEqual(longest.count, BrandRoomCodec.maxPacket)
    }

    private func message(_ text: String, author: Data, timestamp: UInt64 = 1_800_000_000_000) throws -> Data {
        try XCTUnwrap(BrandRoomCodec.encode(identity: author, id: UUID(), timestamp: timestamp, nickname: "n", text: text))
    }

    func testReceptionRules() throws {
        let room = BrandRoom(sendPacket: { _ in })
        let now = Date(timeIntervalSince1970: 1_796_817_660)
        let nowMs = UInt64(now.timeIntervalSince1970 * 1000)
        XCTAssertTrue(room.receive(vector, now: now))
        XCTAssertFalse(room.receive(vector, now: now), "Already seen")
        let future = try message("plus tard", author: identity, timestamp: nowMs + 3_600_000)
        XCTAssertTrue(room.receive(future, now: now))
        XCTAssertEqual(room.messages.last?.timestamp, now, "A future date becomes the time of reception")

        let late = Data((0..<64).map { UInt8(100 + $0) })
        XCTAssertFalse(room.receive(try message("ancien", author: late, timestamp: nowMs - 601_000), now: now),
                       "More than 10 minutes late")
        XCTAssertTrue(room.receive(try message("récent", author: late, timestamp: nowMs - 599_000), now: now))

        let chatty = Data((0..<64).map { UInt8(255 - $0) })
        for index in 0..<10 {
            XCTAssertTrue(room.receive(try message("m\(index)", author: chatty, timestamp: nowMs), now: now))
        }
        XCTAssertFalse(room.receive(try message("eleventh", author: chatty, timestamp: nowMs), now: now), "10 per minute")
        XCTAssertTrue(room.receive(try message("later", author: chatty, timestamp: nowMs + 61_000), now: now.addingTimeInterval(61)))

        room.block(try BrandRNSIdentity.publicKey(chatty))
        XCTAssertEqual(room.blockedAddresses,
                       [BrandLXMFAddressCodec.deliveryHash(try BrandRNSIdentity.publicKey(chatty)).hexEncodedString()])
        XCTAssertFalse(room.messages.contains { !$0.isMine && $0.text.hasPrefix("m") }, "Blocked messages disappear")
        XCTAssertFalse(room.receive(try message("again", author: chatty, timestamp: nowMs + 200_000),
                                    now: now.addingTimeInterval(200)))
    }

    func testWholeRoomLimit() throws {
        let room = BrandRoom(sendPacket: { _ in })
        let now = Date(timeIntervalSince1970: 1_796_817_660)
        let nowMs = UInt64(now.timeIntervalSince1970 * 1000)
        // A new key costs nothing: past 30 messages a minute, even new authors wait.
        let authors = (0..<32).map { index in Data((0..<64).map { UInt8((index * 7 + $0) & 0xFF) }) }
        for author in authors.prefix(30) {
            XCTAssertTrue(room.receive(try message("salut", author: author, timestamp: nowMs), now: now))
        }
        XCTAssertFalse(room.receive(try message("salut", author: authors[30], timestamp: nowMs), now: now), "30 per minute")
        XCTAssertTrue(room.receive(try message("salut", author: authors[31], timestamp: nowMs + 60_000),
                                   now: now.addingTimeInterval(60)))
    }

    func testDraftWaitsForAcceptanceAndSurvivesFailure() {
        let room = BrandRoom(sendPacket: { _ in })
        room.identity = identity
        let draft = BrandRoomDraft()
        draft.text = " salut "
        draft.send(to: room, nickname: "Léa", online: true, addressReady: true)
        XCTAssertTrue(room.sending)
        XCTAssertEqual(draft.text, " salut ")
        room.sent(false)
        XCTAssertEqual(draft.text, " salut ")
        draft.send(to: room, nickname: "Léa", online: true, addressReady: true)
        room.sent(true)
        XCTAssertEqual(draft.text, "")
        XCTAssertEqual(room.messages.map(\.text), ["salut"])
    }

    func testAcceptanceKeepsNewEditsEvenWhenTextMatchesAgain() {
        for next in ["encore", "salut"] {
            let room = BrandRoom(sendPacket: { _ in })
            room.identity = identity
            let draft = BrandRoomDraft()
            draft.text = "salut"
            draft.send(to: room, nickname: "Léa", online: true, addressReady: true)
            draft.text = ""
            draft.text = next
            room.sent(true)
            XCTAssertEqual(draft.text, next)
            XCTAssertEqual(room.messages.map(\.text), ["salut"])
        }
    }

    func testSendingRules() throws {
        var sent: [Data] = []
        let room = BrandRoom(sendPacket: { sent.append($0) })
        let now = Date()
        XCTAssertEqual(room.send("salut", nickname: "Léa", online: true, addressReady: true, now: now), .preparing, "No identity yet")
        room.identity = identity
        XCTAssertEqual(room.send("salut", nickname: "Léa", online: false, addressReady: true, now: now), .offline)
        XCTAssertEqual(room.send("salut", nickname: "Léa", online: true, addressReady: false, now: now), .preparing)
        XCTAssertEqual(room.send("   ", nickname: "Léa", online: true, addressReady: true, now: now), .empty)
        XCTAssertEqual(room.send(String(repeating: "é", count: 121), nickname: "Léa", online: true, addressReady: true, now: now), .tooLong)
        XCTAssertEqual(room.send(" /msg léa", nickname: "Léa", online: true, addressReady: true, now: now), .command)
        XCTAssertEqual(room.notice, .command)
        XCTAssertTrue(sent.isEmpty)

        XCTAssertEqual(room.send("salut", nickname: "Léa", online: true, addressReady: true, now: now), .ready)
        XCTAssertNil(room.notice)
        XCTAssertTrue(room.messages.isEmpty, "Shown once the antenna has taken it")
        XCTAssertTrue(room.sending)
        XCTAssertEqual(room.send("deuxième", nickname: "Léa", online: true, addressReady: true, now: now), .wait,
                       "The antenna has not answered the first one")
        XCTAssertEqual(sent.count, 1)
        room.sent(true, now: now)
        XCTAssertFalse(room.sending)
        XCTAssertEqual(room.lastSent, now)
        XCTAssertTrue(BrandRoom.blocksComposer(BrandRoom.gate("encore", online: true, addressReady: true, sinceLastSend: 29)),
                      "Sending stays off during the wait")
        XCTAssertEqual(room.send("encore", nickname: "Léa", online: true, addressReady: true, now: now.addingTimeInterval(29)), .wait)
        XCTAssertEqual(room.notice, .wait)
        XCTAssertEqual(room.send("encore", nickname: "Léa", online: true, addressReady: true, now: now.addingTimeInterval(30)), .ready)
        room.sent(false, now: now.addingTimeInterval(30))
        XCTAssertEqual(room.notice, .failed)
        XCTAssertEqual(sent.count, 2)
        XCTAssertEqual(BrandRoomCodec.decode(sent[0])?.nickname, "Léa")
        XCTAssertEqual(room.messages.filter(\.isMine).map(\.text), ["salut"])
        XCTAssertFalse(room.receive(sent[0]), "Our own message coming back is already known")
    }

    func testDisplayNames() {
        let address = "fae321c442e3c9bdcd7a3e79d850e03c"
        XCTAssertEqual(BrandRoom.displayName(" Léa\u{7}\n", address: address, ownNickname: "Marius"), "Léa")
        XCTAssertEqual(BrandRoom.displayName(" \u{1}", address: address, ownNickname: "Marius"), "fae3")
        XCTAssertEqual(BrandRoom.displayName("Marius", address: address, ownNickname: "Marius"), "Marius (fae3)")
        XCTAssertEqual(BrandRoom.displayName("Marius#1", address: address, ownNickname: "Marius"), "Marius#1 (fae3)")
        XCTAssertEqual(BrandRoom.displayName("Mariuss", address: address, ownNickname: "Marius"), "Mariuss")
        XCTAssertEqual(BrandRoom.displayName("L\u{200B}éa\u{FEFF}", address: address, ownNickname: "Marius"), "Léa",
                       "Format characters (Cf) go")
        XCTAssertEqual(BrandRoom.displayName("\u{202E}Marius", address: address, ownNickname: "Marius"), "Marius (fae3)")
        XCTAssertEqual(BrandRoom.displayName("MARIUS", address: address, ownNickname: "Marius"), "MARIUS (fae3)")
        XCTAssertEqual(BrandRoom.displayName("léa", address: address, ownNickname: "Marius", contactNames: ["Léa"]), "léa (fae3)",
                       "A contact's name")
        XCTAssertEqual(BrandRoom.displayName("Léo", address: address, ownNickname: "Marius", contactNames: ["Léa"]), "Léo")
    }
}

/// Antenna sharing over Bluetooth (docs/ANTENNA-RELAY.md): wire format and the choice of the
/// nearby antenna. The Reticulum side runs in tests/relay_three_peers.py.
final class BrandRelayTests: XCTestCase {
    func testOneRetryPerOutage() throws {
        let a = PeerID(str: "aaaaaaaaaaaaaaaa")
        for ready in [8, 11, 86400] {
            var attempts = BrandRelayAttempts()
            let first = try XCTUnwrap(attempts.select(a))
            let retry = try XCTUnwrap(attempts.failed(first))
            XCTAssertNil(attempts.failed(first))
            XCTAssertEqual(BrandRelayAttempts.delaySeconds, 10)
            for _ in 0..<10 { XCTAssertNil(attempts.select(a)) }
            XCTAssertTrue(attempts.valid(retry, target: a))
            if BrandRelayAttempts.delaySeconds >= ready {
                attempts = BrandRelayAttempts()
                XCTAssertFalse(attempts.valid(retry, target: a))
                XCTAssertNotNil(attempts.select(a))
            } else {
                XCTAssertNil(attempts.failed(retry))
                for _ in 0..<100 {
                    attempts.cancel()
                    XCTAssertNil(attempts.select(a))
                }
                let manual = try XCTUnwrap(attempts.select(a, manual: true))
                XCTAssertNil(attempts.failed(manual))
            }
        }
    }

    func testManualFirstAndCancelledSelection() throws {
        let a = PeerID(str: "aaaaaaaaaaaaaaaa")
        var attempts = BrandRelayAttempts()
        let manual = try XCTUnwrap(attempts.select(a, manual: true))
        XCTAssertFalse(manual.first)
        XCTAssertNil(attempts.failed(manual))
        XCTAssertNil(attempts.select(a))

        attempts = BrandRelayAttempts()
        let pending = try XCTUnwrap(attempts.select(a))
        attempts.cancel()
        XCTAssertFalse(attempts.valid(pending, target: a))
        XCTAssertNil(attempts.failed(pending))
        XCTAssertNotNil(attempts.select(a))
    }

    func testRelayCancellation() throws {
        let a = PeerID(str: "aaaaaaaaaaaaaaaa"), b = PeerID(str: "bbbbbbbbbbbbbbbb")
        var attempts = BrandRelayAttempts()
        let first = try XCTUnwrap(attempts.select(a))
        let retry = try XCTUnwrap(attempts.failed(first))
        XCTAssertFalse(attempts.valid(retry, target: nil))
        XCTAssertFalse(attempts.valid(retry, target: b))
        XCTAssertNotNil(attempts.select(a, manual: true))
        XCTAssertFalse(attempts.valid(retry, target: a))
        let other = try XCTUnwrap(attempts.select(b))
        attempts.cancel()
        XCTAssertNil(attempts.failed(other))
        XCTAssertFalse(attempts.valid(other, target: b))
    }

    private let packet = Data(repeating: 0x42, count: 40)

    func testWireFormatMatchesAndroid() throws {
        XCTAssertEqual(BrandRelayCodec.encode(.offer), Data([0xFB, 0x01, 0x01]))
        let frame = try XCTUnwrap(BrandRelayCodec.encode(.toAntenna, packet: packet))
        XCTAssertEqual(frame.prefix(3), Data([0xFB, 0x01, 0x02]))
        let decoded = try XCTUnwrap(BrandRelayCodec.decode(frame))
        XCTAssertEqual(decoded.kind, .toAntenna)
        XCTAssertEqual(decoded.packet, packet)
        XCTAssertEqual(BrandRelayCodec.decode(Data([0xFB, 0x01, 0x03]) + packet)?.kind, .fromAntenna)
        XCTAssertTrue(BrandRelay.isRelay(frame))
        XCTAssertFalse(BrandRelay.isRelay(Data([BrandLXMFAddressCodec.type])))
    }

    func testTheScannedNoticeCarriesNothing() {
        XCTAssertEqual(BrandRelayCodec.encode(.scanned), Data([0xFB, 0x01, 0x04]))
        XCTAssertEqual(BrandRelayCodec.decode(Data([0xFB, 0x01, 0x04]))?.kind, .scanned)
        XCTAssertNil(BrandRelayCodec.encode(.scanned, packet: packet))
        XCTAssertNil(BrandRelayCodec.decode(Data([0xFB, 0x01, 0x04]) + packet))
    }

    func testBothWaysTheSecondScanOpensTheConversation() {
        let a = PeerID(str: "aaaaaaaaaaaaaaaa"), b = PeerID(str: "bbbbbbbbbbbbbbbb"), c = PeerID(str: "cccccccccccccccc")
        // A scans B first: A shows its code and waits, B's notice turns B to its camera.
        XCTAssertFalse(BrandScanRules.opensAfterScan(b, scannedBy: nil))
        XCTAssertEqual(BrandScanRules.actionOnSignal(from: a, waitingFor: nil), .scan)
        // B scans A back: B opens at once, and B's notice opens A's conversation.
        XCTAssertTrue(BrandScanRules.opensAfterScan(a, scannedBy: a))
        XCTAssertEqual(BrandScanRules.actionOnSignal(from: b, waitingFor: b), .open)
        // Someone else's notice or scan does not open the wrong conversation.
        XCTAssertEqual(BrandScanRules.actionOnSignal(from: c, waitingFor: b), .ignore)
        XCTAssertFalse(BrandScanRules.opensAfterScan(c, scannedBy: a))
    }

    func testMalformedPayloadsAreDropped() {
        XCTAssertNil(BrandRelayCodec.decode(Data([0xFB, 0x02, 0x01])), "Another version")
        XCTAssertNil(BrandRelayCodec.decode(Data([0xFB, 0x01, 0x09]) + packet), "Unknown kind")
        XCTAssertNil(BrandRelayCodec.decode(Data([0xFB, 0x01, 0x01]) + packet), "An offer carries nothing")
        XCTAssertNil(BrandRelayCodec.decode(Data([0xFB, 0x01, 0x02])), "A frame without a packet")
        XCTAssertNil(BrandRelayCodec.encode(.fromAntenna, packet: Data(count: BrandRelayCodec.maxPacket + 1)))
        XCTAssertNil(BrandRelayCodec.decode(Data([0xFB, 0x01])))
    }

    func testHopsFromTheTTLLeft() {
        XCTAssertEqual(BrandRelayRules.hops(ttl: 7, initialTTL: 7), 0)
        XCTAssertEqual(BrandRelayRules.hops(ttl: 5, initialTTL: 7), 2)
        XCTAssertEqual(BrandRelayRules.hops(ttl: 9, initialTTL: 7), 0)
        XCTAssertEqual(BrandRelayRules.phonesAway(hops: 1), 2)
    }

    func testClosestFreshOfferWinsAndTheCurrentOneIsKept() {
        let now = Date()
        let a = PeerID(str: "aaaaaaaaaaaaaaaa"), b = PeerID(str: "bbbbbbbbbbbbbbbb"), c = PeerID(str: "cccccccccccccccc")
        let offers = [
            BrandRelayRules.Offer(peerID: a, hops: 2, seen: now),
            BrandRelayRules.Offer(peerID: b, hops: 0, seen: now.addingTimeInterval(-BrandRelayRules.offerLifetime - 1)),
            BrandRelayRules.Offer(peerID: c, hops: BrandRelayRules.maxHops + 1, seen: now),
        ]
        XCTAssertEqual(BrandRelayRules.best(offers, current: nil, now: now)?.peerID, a, "Stale and too far ignored")
        let d = PeerID(str: "dddddddddddddddd")
        let more = offers + [BrandRelayRules.Offer(peerID: d, hops: 2, seen: now.addingTimeInterval(-5))]
        XCTAssertEqual(BrandRelayRules.best(more, current: d, now: now)?.peerID, d, "As close: the one in use stays")
        let closer = more + [BrandRelayRules.Offer(peerID: b, hops: 1, seen: now)]
        XCTAssertEqual(BrandRelayRules.best(closer, current: d, now: now)?.peerID, b, "A closer one replaces it")
        XCTAssertNil(BrandRelayRules.best([], current: a, now: now))
    }

    func testDemoAntennaLaunchArgument() {
        XCTAssertEqual(BrandDemoLaunch.parse(["-MeshmoDemo", "YES"]).antenna, .own)
        XCTAssertEqual(BrandDemoLaunch.parse(["-MeshmoDemo", "YES", "-MeshmoDemoAntenna", "nearby"]).antenna, .nearby)
        XCTAssertEqual(BrandDemoLaunch.parse(["-MeshmoDemo", "YES", "-MeshmoDemoAntenna", "none"]).antenna, .none)
    }
}

final class BrandNicknameDraftTests: XCTestCase {
    private let family = "👨‍👩‍👧‍👦"

    func testLimitsApplyToGraphemesAfterComposition() {
        let base = String(repeating: "a", count: 23)
        for last in ["e\u{301}", "🇫🇷", "🌱", "👍🏽", family, "界"] {
            let name = base + last
            let draft = BrandNicknameDraft(" \(name) ")
            XCTAssertTrue(draft.canSave)
            XCTAssertEqual(Data(draft.value.utf8), Data(name.utf8))
            XCTAssertEqual(draft.room, base)
            XCTAssertEqual(BrandNicknameDraft(name + "x").problem, .length)
        }
        XCTAssertFalse(BrandNicknameDraft(" ").canSave)
        let old = String(repeating: "é", count: 12)
        let edited = BrandNicknameDraft(String(repeating: "e\u{301}", count: 12), existing: old)
        XCTAssertEqual(Data(edited.room.utf8), Data(old.utf8))
    }

    func testAnnouncementBoundaryMatchesEncoder() {
        for size in 254...256 {
            let name = String(repeating: family, count: 10) + String(repeating: "a", count: size - 250)
            let draft = BrandNicknameDraft(name)
            let packet = AnnouncementPacket(nickname: name, noisePublicKey: Data(repeating: 0, count: 32),
                                            signingPublicKey: Data(repeating: 0, count: 32), directNeighbors: nil)
            let bytes = packet.encode()
            XCTAssertEqual(draft.canSave, size <= 255)
            XCTAssertEqual(draft.canSave, bytes != nil)
            if let bytes { XCTAssertEqual(Data(bytes.dropFirst(2).prefix(size)), Data(name.utf8)) }
        }
    }

    func testTransmittedPrefixesMatchPreview() throws {
        let six = String(repeating: "📡", count: 6)
        let sixteen = String(repeating: "📡", count: 16)
        let england = "🏴\u{E0067}\u{E0062}\u{E0065}\u{E006E}\u{E0067}\u{E007F}"
        for (name, room, roster) in [
            (six, six, six), (six + "x", six, six + "x"),
            (sixteen, six, sixteen), (sixteen + "x", six, sixteen),
            (family + "x", "👨‍👩‍👧", family + "x"),
            (england, "🏴", england),
            ("x" + String(repeating: family, count: 3), "x", "x" + family + family)
        ] {
            let draft = BrandNicknameDraft(name)
            XCTAssertEqual(draft.room, room)
            XCTAssertEqual(draft.roster, roster)
            XCTAssertEqual(BrandRoomCodec.nicknameBytes(name), Data(room.utf8))
            let member = GroupMember(fingerprint: String(repeating: "00", count: 32),
                                     signingKey: Data(repeating: 0, count: 32), nickname: name)
            let bytes = try XCTUnwrap(GroupRosterCoding.encode([member]))
            XCTAssertEqual(Data(bytes.dropFirst(66)), Data(roster.utf8))
        }
    }

    /// 81 bytes in a single character: the invitation and every later state carry the same name.
    @MainActor
    func testANameNoGroupCanCarryStillShowsSomething() throws {
        let name = "a" + String(repeating: "\u{301}", count: 40)
        XCTAssertEqual(name.count, 1)
        XCTAssertEqual(name.utf8.count, 81)
        XCTAssertEqual(BrandNicknameWire.room(name), "a" + String(repeating: "\u{301}", count: 11))
        let member = GroupMember(fingerprint: String(repeating: "00", count: 32),
                                 signingKey: Data(repeating: 0, count: 32), nickname: name)
        let received = try XCTUnwrap(GroupRosterCoding.decode(try XCTUnwrap(GroupRosterCoding.encode([member]))))
        XCTAssertEqual(received.map(\.nickname), [""])
        let group = BitchatGroup(groupID: Data(repeating: 1, count: 16), name: "Lapins", epoch: 1,
                                 members: received, creatorFingerprint: member.fingerprint)
        XCTAssertEqual(BrandGroups.members(of: group).map(\.name), [String(localized: "brand.request.unknown", table: "Brand")])
    }

    @MainActor
    func testNamesCutByTheRoomOrCodedOtherwiseDoNotPassForAContact() {
        func shown(_ name: String, _ known: String) -> String {
            BrandRoom.displayName(name, address: "fae3fae3", ownNickname: "Marius", contactNames: [known])
        }
        for known in ["Alexandrine de La Tourné", String(repeating: "é", count: 20), family + "x"] {
            XCTAssertTrue(shown(BrandNicknameWire.room(known), known).hasSuffix(" (fae3)"), known)
        }
        XCTAssertEqual(shown("Le\u{301}a", "Léa"), "Léa (fae3)")
        XCTAssertEqual(shown("Léo", "Léa"), "Léo")
    }
}
