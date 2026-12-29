import BitFoundation
import Combine
import CoreBluetooth
import Foundation
import Security
import SwiftUI
import XCTest
@testable import bitchat

@MainActor
final class BrandReliabilityTests: XCTestCase {
    func testStalePeersCannotHideDisabledOrDeniedBluetooth() {
        XCTAssertEqual(BrandRadioState.resolve(available: true, authorized: false, enabled: true, peers: 4), .denied)
        XCTAssertEqual(BrandRadioState.resolve(available: true, authorized: true, enabled: false, peers: 4), .off)
        XCTAssertEqual(BrandRadioState.resolve(available: true, authorized: true, enabled: nil, peers: 4), .starting)
        XCTAssertEqual(BrandRadioState.resolve(available: true, authorized: true, enabled: true, peers: 0), .ready)
        XCTAssertEqual(BrandRadioState.resolve(available: true, authorized: true, enabled: true, peers: 1), .peers)
    }

    func testBluetoothWindowOpensOncePerSwitchOff() {
        let gate = BrandBluetoothAlertGate()
        XCTAssertFalse(gate.passes(presented: true, state: .poweredOff), "Off at launch: iOS has its own window")
        XCTAssertTrue(gate.passes(presented: false, state: .poweredOn))
        XCTAssertTrue(gate.passes(presented: true, state: .poweredOff))
        XCTAssertFalse(gate.passes(presented: true, state: .poweredOff), "Back in the app, still off")
        XCTAssertTrue(gate.passes(presented: true, state: .unauthorized))
        XCTAssertTrue(gate.passes(presented: false, state: .poweredOn))
        XCTAssertTrue(gate.passes(presented: true, state: .poweredOff))
    }

    func testEncryptionDoesNotHideOfflinePeer() {
        XCTAssertEqual(BrandConnectionState.privateStatus(route: .offline, secured: true), "brand.dm.status.encrypted_offline")
        XCTAssertEqual(BrandConnectionState.privateStatus(route: .offline, secured: false, connecting: true), "brand.dm.status_out_of_range")
        XCTAssertEqual(BrandConnectionState.privateStatus(route: .nearby, secured: false, connecting: true), "brand.dm.status_connecting")
        XCTAssertEqual(BrandConnectionState.privateStatus(route: .internet, secured: false), "brand.dm.status_internet")
    }

    private func service() -> String { "fr.passmot.tests.history.\(UUID().uuidString)" }

    func testHistoryEncryptionRoundTripAndTampering() throws {
        let cipher = BrandHistoryCipher(service: service())
        defer { cipher.destroyKey() }
        let payload = Data("private-test-message".utf8)
        let aad = Data("message:test-id".utf8)
        let envelope = try cipher.encrypt(payload, associatedData: aad)
        XCTAssertNotEqual(envelope, payload)
        XCTAssertNil(envelope.range(of: payload))
        XCTAssertEqual(try cipher.decrypt(envelope, associatedData: aad), payload)
        XCTAssertThrowsError(try cipher.decrypt(envelope, associatedData: Data("message:other-id".utf8)))
        var damaged = envelope
        damaged[damaged.count - 1] ^= 1
        XCTAssertThrowsError(try cipher.decrypt(damaged, associatedData: aad))
    }

    func testMissingKeyCannotDecryptAndWipeInvalidatesOldCiphertext() throws {
        let name = service()
        let cipher = BrandHistoryCipher(service: name)
        defer { cipher.destroyKey() }
        let envelope = try cipher.encrypt(Data("fixture".utf8), associatedData: Data())
        cipher.destroyKey()
        XCTAssertThrowsError(try BrandHistoryCipher(service: name).decrypt(envelope, associatedData: Data()))
        _ = try cipher.encrypt(Data("new fixture".utf8), associatedData: Data())
        XCTAssertThrowsError(try cipher.decrypt(envelope, associatedData: Data()))
    }

    func testCorruptStoredKeyIsNotReplaced() throws {
        let name = service()
        let cipher = BrandHistoryCipher(service: name)
        defer { cipher.destroyKey() }
        let corrupt = Data("not-a-key".utf8)
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: name,
            kSecAttrAccount as String: "passmot.private-history-key",
            kSecValueData as String: corrupt,
        ]
        XCTAssertEqual(SecItemAdd(query as CFDictionary, nil), errSecSuccess)
        XCTAssertThrowsError(try cipher.encrypt(Data("fixture".utf8), associatedData: Data()))
        query.removeValue(forKey: kSecValueData as String)
        query[kSecReturnData as String] = true
        var result: AnyObject?
        XCTAssertEqual(SecItemCopyMatching(query as CFDictionary, &result), errSecSuccess)
        XCTAssertEqual(result as? Data, corrupt)
    }

    func testDatabaseReopenUnreadUpdateAndDeletion() throws {
        let name = service()
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("passmot-test-\(UUID().uuidString)/history.db")
        let first = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: name))
        first.upsert(messageID: "m1", conversationID: "peer-a", sentAt: 1, payload: Data("original".utf8))
        first.upsert(messageID: "m1", conversationID: "peer-a", sentAt: 1, payload: Data("updated".utf8))
        first.setUnread(true, conversationID: "peer-a")
        first.close()
        let restored = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: name))
        defer { restored.destroy() }
        let saved = restored.loadAll()
        XCTAssertEqual(saved.count, 1)
        XCTAssertEqual(saved.first?.payloads, [Data("updated".utf8)])
        XCTAssertEqual(saved.first?.isUnread, true)
        restored.deleteConversation(id: "peer-a")
        XCTAssertTrue(restored.loadAll().isEmpty)
        restored.close()
        XCTAssertTrue(restored.loadAll().isEmpty)
    }

    func testRetentionPerConversationAndMessageMovedToAnotherConversation() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("passmot-test-\(UUID().uuidString)/history.db")
        let db = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: service()))
        defer { db.destroy() }
        for i in 0..<1_005 {
            db.upsert(messageID: "m\(i)", conversationID: "stable-peer", sentAt: Int64(i), payload: Data("message-\(i)".utf8))
        }
        let saved = db.loadAll()
        XCTAssertEqual(saved.first?.payloads.count, 1_000)
        XCTAssertEqual(saved.first?.payloads.first, Data("message-5".utf8))
        db.upsert(messageID: "m1004", conversationID: "other-stable-peer", sentAt: 1004, payload: Data("moved".utf8))
        let migrated = db.loadAll()
        XCTAssertEqual(migrated.reduce(0) { $0 + $1.payloads.count }, 1_000)
        XCTAssertEqual(migrated.first { $0.conversationID == "other-stable-peer" }?.payloads, [Data("moved".utf8)])
        db.destroy()
        XCTAssertTrue(db.loadAll().isEmpty)
    }

    func testHistoryIsRestoredAfterLaunchWithWhatArrivedMeanwhile() throws {
        let name = service()
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("passmot-test-\(UUID().uuidString)/history.db")
        let peer = PeerID(hexData: Data(repeating: 0xCD, count: 32))
        let conversation = ConversationID.directPeer(peer)
        let first = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: name))
        let saved = privateMessage("saved", at: 1_000, from: peer)
        first.upsert(messageID: saved.id, conversationID: peer.id, sentAt: 1_000_000, payload: try JSONEncoder().encode(saved))
        first.close()

        let database = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: name))
        defer { database.destroy() }
        let archive = BrandPrivateArchive(database: database)
        let store = ConversationStore()
        archive.attach(to: store) { _ in nil }
        XCTAssertTrue(archive.isLoading, "Nothing is decrypted on the main thread")
        XCTAssertTrue(store.append(privateMessage("live", at: 2_000, from: peer), to: conversation))

        let restored = expectation(description: "history restored")
        let watching = archive.$isLoading.sink { if !$0 { restored.fulfill() } }
        wait(for: [restored], timeout: 10)
        watching.cancel()
        XCTAssertEqual(store.conversationsByID[conversation]?.messages.map(\.id), ["saved", "live"])
        archive.saveNow()
        XCTAssertEqual(database.loadAll().first?.payloads.count, 2, "A message that arrived while loading is saved too")

        let folder = try url.deletingLastPathComponent().resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(folder.isExcludedFromBackup, true, "The history never reaches a device backup")
    }

    func testConversationThatChangesPeerIsSavedUnderItsNewKey() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("passmot-test-\(UUID().uuidString)/history.db")
        let database = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: service()))
        defer { database.destroy() }
        let archive = BrandPrivateArchive(database: database)
        let store = ConversationStore()
        let scanned = PeerID(str: BrandLXMFTransport.scannedPrefix + String(repeating: "0a", count: 16))
        let met = PeerID(hexData: Data(repeating: 0xCF, count: 32))
        archive.attach(to: store) { [met] in $0 == met.toShort() ? met : nil }
        let loaded = expectation(description: "history read")
        let watching = archive.$isLoading.sink { if !$0 { loaded.fulfill() } }
        wait(for: [loaded], timeout: 10)
        watching.cancel()
        for (index, text) in ["one", "two"].enumerated() {
            XCTAssertTrue(store.append(privateMessage(text, at: TimeInterval(1_000 + index), from: scanned), to: .directPeer(scanned)))
        }

        store.migrateConversation(from: .directPeer(scanned), to: .directPeer(met))
        // The short ID of the same person: same saved conversation.
        store.migrateConversation(from: .directPeer(met), to: .directPeer(met.toShort()))
        let saved = database.loadAll()
        XCTAssertEqual(saved.map(\.conversationID), [met.id])
        XCTAssertEqual(saved.first?.payloads.count, 2)
    }

    func testIconCountsUnreadConversationsNotMessages() {
        func chat(_ id: String, unread: Bool, at time: TimeInterval = 1) -> RecentChatRow {
            RecentChatRow(peerID: PeerID(str: id), displayName: id, hasUnread: unread, lastActivity: Date(timeIntervalSince1970: time))
        }
        func group(unread: Bool) -> GroupChatRow {
            GroupChatRow(peerID: PeerID(str: "group"), name: "Lapins", memberCount: 3, isCreator: false, hasUnread: unread)
        }
        let chats = CurrentValueSubject<[RecentChatRow], Never>([chat("a", unread: true), chat("b", unread: false)])
        let groups = CurrentValueSubject<[GroupChatRow], Never>([group(unread: true)])
        var shown: [Int] = []
        let badge = BrandBadge { shown.append($0) }
        badge.follow(chats: chats, groups: groups)
        XCTAssertEqual(shown, [2])

        chats.send([chat("a", unread: true, at: 2), chat("b", unread: false)])
        XCTAssertEqual(shown, [2], "A second message in an unread conversation changes nothing")
        chats.send([chat("a", unread: false), chat("b", unread: false)])
        groups.send([group(unread: false)])
        XCTAssertEqual(shown, [2, 1, 0])
        badge.clear()
        XCTAssertEqual(shown.last, 0)
    }

    func testHistoryReadBeforeAWipeIsNotRestored() throws {
        let name = service()
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("passmot-test-\(UUID().uuidString)/history.db")
        let peer = PeerID(hexData: Data(repeating: 0xCE, count: 32))
        let first = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: name))
        let saved = privateMessage("saved", at: 1_000, from: peer)
        first.upsert(messageID: saved.id, conversationID: peer.id, sentAt: 1_000_000, payload: try JSONEncoder().encode(saved))
        first.close()

        let database = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: name))
        defer { database.destroy() }
        let archive = BrandPrivateArchive(database: database)
        let store = ConversationStore()
        archive.attach(to: store) { _ in nil }
        archive.wipe()
        XCTAssertFalse(archive.isLoading)
        // Lets the read that started before the wipe reach the main thread.
        RunLoop.main.run(until: Date().addingTimeInterval(0.3))
        XCTAssertNil(store.conversationsByID[.directPeer(peer)]?.messages.first)
        XCTAssertTrue(database.loadAll().isEmpty)
    }

    func testHistoryWithoutItsKeyShowsNothing() throws {
        let name = service()
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("passmot-test-\(UUID().uuidString)/history.db")
        let cipher = BrandHistoryCipher(service: name)
        let first = BrandHistoryDatabase(url: url, cipher: cipher)
        for i in 0..<3 {
            first.upsert(messageID: "m\(i)", conversationID: "peer-a", sentAt: Int64(i), payload: Data("message-\(i)".utf8))
        }
        XCTAssertEqual(first.loadAll().first?.payloads.count, 3)
        first.close()
        cipher.destroyKey()
        let locked = BrandHistoryDatabase(url: url, cipher: BrandHistoryCipher(service: name))
        defer { locked.destroy() }
        XCTAssertTrue(locked.loadAll().isEmpty)
        XCTAssertThrowsError(try BrandHistoryCipher(service: name).unlock())
    }

    func testScannedAddressesDoNotCountTowardsTheExchangedLimit() {
        let entry = BrandMeshContact(address: String(repeating: "3f", count: 16), publicKey: nil)
        var stored: [String: BrandMeshContact] = [:]
        for i in 0..<(BrandMesh.storedContactLimit - 1) {
            stored[String(format: "%064x", i)] = entry
        }
        for i in 0..<300 {
            stored[BrandLXMFTransport.scannedPrefix + String(format: "%032x", i)] = entry
        }
        XCTAssertTrue(BrandMesh.hasRoomForExchanged(stored), "Scanned addresses leave room for contacts met by Bluetooth")
        stored[String(repeating: "f", count: 64)] = entry
        XCTAssertFalse(BrandMesh.hasRoomForExchanged(stored))
    }

    private func privateMessage(_ id: String, at seconds: TimeInterval, from peer: PeerID) -> BitchatMessage {
        BitchatMessage(id: id, sender: "L\u{E9}a", content: id, timestamp: Date(timeIntervalSince1970: seconds), isRelay: false,
                       isPrivate: true, recipientNickname: "moi", senderPeerID: peer)
    }

    /// Only the key is computed: the archive under test never opens its database.
    func testSavedConversationIsKeyedByTheStableIdentity() {
        let archive = BrandPrivateArchive()
        let stable = PeerID(hexData: Data(repeating: 0xAB, count: 32))
        let nearby = stable.toShort()
        XCTAssertEqual(archive.conversationKey(for: .directPeer(stable)), stable.id)
        XCTAssertNil(archive.conversationKey(for: .directPeer(nearby)), "A short ID nobody can name is not saved")

        archive.stablePeerID = { $0 == nearby ? stable : nil }
        XCTAssertEqual(archive.conversationKey(for: .directPeer(nearby)), stable.id, "Saved under the person, not the session")
        archive.stablePeerID = { _ in nil }
        XCTAssertEqual(archive.conversationKey(for: .directPeer(nearby)), stable.id, "Still known once the person is out of range")

        let geoDM = PeerID(str: "nostr_0123456789abcdef")
        XCTAssertEqual(archive.conversationKey(for: .directPeer(geoDM)), geoDM.id)
        let byAntenna = PeerID(str: "lxmf_" + String(repeating: "3f", count: 16))
        XCTAssertEqual(archive.conversationKey(for: .directPeer(byAntenna)), byAntenna.id, "Saved under the LXMF address")
        XCTAssertNil(archive.conversationKey(for: .directPeer(PeerID(str: "lxmf_nothex"))), "Not an LXMF address")
        XCTAssertNil(archive.conversationKey(for: .directPeer(PeerID(groupID: Data(repeating: 7, count: 16)))), "Groups are not archived")
        XCTAssertNil(archive.conversationKey(for: .mesh))
        XCTAssertNil(archive.conversationKey(for: .geohash("u09tv")))
    }

    func testDefaultNamesAreRecognized() {
        for name in ["", "  ", "?", "anon1234", "ANON999", "anon1234#ab12"] {
            XCTAssertTrue(BrandNoteView.isDefaultName(name), name)
        }
        for name in ["Léa", "anon", "anon12", "anonyme", "anon1234 Léa", "Zanon1234"] {
            XCTAssertFalse(BrandNoteView.isDefaultName(name), name)
        }
    }

    func testKnownNamesSkipBothHistories() {
        let peer = PeerID(hexData: Data(repeating: 0x51, count: 32))
        var reads = 0
        func history(_ id: PeerID) -> [BitchatMessage] {
            reads += 1
            return []
        }
        XCTAssertEqual(BrandContactName.known(saved: " Léa ", announced: "Marc", messages: history, peerID: peer), "Léa")
        XCTAssertEqual(BrandContactName.known(saved: "Unknown", announced: "Marc", messages: history, peerID: peer), "Marc")
        XCTAssertEqual(reads, 0)
    }

    func testFavoriteNameUsesLastValidSenderAcrossUnsortedHistories() {
        let peer = PeerID(hexData: Data(repeating: 0x53, count: 32))
        let short = peer.toShort()
        let other = PeerID(str: "beef000000000002")
        func entry(_ name: String, _ time: TimeInterval, _ sender: PeerID?) -> BitchatMessage {
            BitchatMessage(id: name, sender: name, content: "…", timestamp: Date(timeIntervalSince1970: time),
                           isRelay: false, isPrivate: true, senderPeerID: sender)
        }
        let invalid = [entry("system", 9, peer), entry("Moi", 8, other), entry("Unknown", 7, peer), entry("Noé", 6, nil)]
        var full = [entry("Léa", 4, peer)] + invalid
        var recent = [entry("Lina", 4, short), entry("Inès", 4, short), entry("Marc", 1, short)]
        func name() -> String? {
            BrandContactName.known(saved: nil, announced: nil, messages: { $0 == peer ? full : recent }, peerID: peer)
        }
        XCTAssertEqual(name(), "Inès")
        full.insert(entry("Sami", 5, short), at: 0)
        XCTAssertEqual(name(), "Sami")
        full = invalid
        recent = []
        XCTAssertNil(name())
    }

    func testStarringSomeoneOutOfRangeKeepsTheirName() {
        let viewModel = makeViewModel()
        let favorites = FavoritesPersistenceService.shared
        let fromMessage = Data(repeating: 0x51, count: 32), announced = Data(repeating: 0x52, count: 32)
        let nobody = Data(repeating: 0x53, count: 32)
        defer { [fromMessage, announced, nobody].forEach { favorites.removeFavorite(peerNoisePublicKey: $0) } }

        // Bluetooth messages carry the short ID of their sender, the conversation the full key.
        let peerID = PeerID(hexData: fromMessage)
        XCTAssertTrue(viewModel.appendPrivateMessage(message("m1", from: "Léa", peerID.toShort()), to: peerID))
        XCTAssertTrue(viewModel.appendPrivateMessage(message("m2", from: "Moi", viewModel.myPeerID), to: peerID))
        viewModel.toggleFavorite(peerID: peerID)
        XCTAssertEqual(favorites.getFavoriteStatus(for: fromMessage)?.peerNickname, "Léa")

        viewModel.identityManager.updateSocialIdentity(identity(of: announced, announced: "Karim", alias: "Tonton"))
        viewModel.toggleFavorite(peerID: PeerID(hexData: announced))
        XCTAssertEqual(favorites.getFavoriteStatus(for: announced)?.peerNickname, "Karim")

        viewModel.toggleFavorite(peerID: PeerID(hexData: nobody))
        XCTAssertEqual(favorites.getFavoriteStatus(for: nobody)?.peerNickname, "Unknown")
    }

    func testAliasShowsBeforeAndAfterTheStarOutOfRange() {
        let viewModel = makeViewModel()
        let key = Data(repeating: 0x54, count: 32), peerID = PeerID(hexData: key)
        defer { FavoritesPersistenceService.shared.removeFavorite(peerNoisePublicKey: key) }
        viewModel.identityManager.updateSocialIdentity(identity(of: key, announced: "Karim", alias: "Tonton"))
        XCTAssertEqual(viewModel.resolveNickname(for: peerID), "Tonton")
        viewModel.toggleFavorite(peerID: peerID)
        XCTAssertEqual(viewModel.resolveNickname(for: peerID), "Tonton")
    }

    func testFavoritesSavedWithoutANameGetItBack() {
        let viewModel = makeViewModel()
        let favorites = FavoritesPersistenceService.shared
        let lost = Data(repeating: 0x55, count: 32), named = Data(repeating: 0x56, count: 32)
        defer { [lost, named].forEach { favorites.removeFavorite(peerNoisePublicKey: $0) } }
        favorites.addFavorite(peerNoisePublicKey: lost, peerNickname: "Unknown")
        favorites.addFavorite(peerNoisePublicKey: named, peerNickname: "Sami")
        let peerID = PeerID(hexData: lost)
        XCTAssertTrue(viewModel.appendPrivateMessage(message("m3", from: "Inès", peerID.toShort()), to: peerID))
        viewModel.brandRepairFavoriteNames()
        XCTAssertEqual(favorites.getFavoriteStatus(for: lost)?.peerNickname, "Inès")
        XCTAssertEqual(favorites.getFavoriteStatus(for: named)?.peerNickname, "Sami")
    }

    func testOnlyThisContactsHexIDsArePlaceholders() {
        let peer = PeerID(hexData: Data(repeating: 0xab, count: 32))
        for id in [peer.id, peer.toShort().id] {
            XCTAssertNil(BrandContactName.usable(" " + id.uppercased() + " ", for: peer))
        }
        for name in ["deadbeef", String(repeating: "cd", count: 8), String(repeating: "cd", count: 32)] {
            XCTAssertEqual(BrandContactName.usable(name, for: peer), name)
        }
    }

    func testRestoredChatPrefersTheirIDOverNicknames() {
        let peer = PeerID(hexData: Data(repeating: 0xab, count: 32))
        let mine = PeerID(str: "beef000000000002")
        func restored(_ history: [BitchatMessage]) -> String? {
            BrandContactName.restoredName(in: history, for: peer, localNickname: "Moi")
        }
        let theirs = message("1", from: "Léa", peer.toShort())
        let outgoing = message("2", from: "Ancien", mine)
        let legacy = message("3", from: "Sans ID", nil)
        XCTAssertEqual(restored([theirs, outgoing]), "Léa")
        XCTAssertEqual(restored([message("4", from: "Moi", peer)]), "Moi")
        XCTAssertNil(restored([outgoing, message("5", from: "system", peer)]))
        XCTAssertEqual(restored([theirs, legacy, message("6", from: "Unknown", peer)]), "Léa")
        XCTAssertEqual(restored([legacy, message("7", from: "Moi", nil)]), "Sans ID")
        XCTAssertNil(restored([message("8", from: peer.id, nil)]))
    }

    /// Someone away is written to under their full key, and comes back under their short ID.
    @MainActor
    func testMessageToAnAwayFavoriteLeavesByBluetoothWhenTheyComeNear() async {
        let key = Data(repeating: 0x2C, count: 32)
        let fullID = PeerID(hexData: key)
        let shortID = PeerID(publicKey: key)
        let favorites = FavoritesPersistenceService.shared
        favorites.addFavorite(peerNoisePublicKey: key, peerNickname: "Léa")
        defer { favorites.removeFavorite(peerNoisePublicKey: key) }
        let transport = MockTransport()
        let viewModel = makeViewModel(transport: transport)
        viewModel.messageRouter.sendPrivate("hello", to: fullID, recipientNickname: "Léa", messageID: "away-1")
        XCTAssertTrue(transport.sentPrivateMessages.isEmpty)

        // Bluetooth knows a peer by both IDs.
        transport.connectedPeers = [fullID, shortID]
        viewModel.didConnectToPeer(shortID)
        for _ in 0..<20 { await Task.yield() }
        XCTAssertEqual(transport.sentPrivateMessages.map(\.messageID), ["away-1"])

        viewModel.messageRouter.markDelivered("away-1", from: [fullID, shortID])
        viewModel.didConnectToPeer(shortID)
        for _ in 0..<20 { await Task.yield() }
        XCTAssertEqual(transport.sentPrivateMessages.count, 1)
    }

    func testPlaceholderNamesAreNotSaved() {
        let peerID = PeerID(str: "feed000000000001")
        for name in ["", " ", "Unknown", "unknown", "anon", "anon#12ab", "anonfeed", "peerfeed"] {
            XCTAssertNil(BrandContactName.usable(name, for: peerID), name)
        }
        for name in ["Léa", "anon1234", "anonyme", "Unknown Pleasures"] {
            XCTAssertEqual(BrandContactName.usable(name, for: peerID), name)
        }
    }

    private func makeViewModel(transport: MockTransport = MockTransport()) -> ChatViewModel {
        let keychain = MockKeychain()
        return ChatViewModel(
            keychain: keychain,
            idBridge: NostrIdentityBridge(keychain: MockKeychainHelper()),
            identityManager: MockIdentityManager(keychain),
            transport: transport
        )
    }

    private func message(_ id: String, from sender: String, _ senderPeerID: PeerID?) -> BitchatMessage {
        BitchatMessage(id: id, sender: sender, content: "…", timestamp: Date(), isRelay: false, isPrivate: true,
                       senderPeerID: senderPeerID)
    }

    private func identity(of key: Data, announced: String, alias: String) -> SocialIdentity {
        SocialIdentity(fingerprint: key.sha256Fingerprint(), localPetname: alias, claimedNickname: announced,
                       trustLevel: .unknown, isFavorite: false, isBlocked: false, notes: nil)
    }

    /// The values Kotlin's `String.hashCode()` gives on the Android client.
    func testNoteVariantIsTheSameAsOnAndroid() {
        for (name, variant) in [("Léa", 80356), ("Karim", 72266720), ("Lake Hut 🏔", 695247742), ("GydZG_", 0), ("", 0)] {
            XCTAssertEqual(BrandNoteView.variant(for: name), variant, name)
        }
    }

    /// The shades the Android client's tests pin for the same identities.
    func testNameColorIsTheSameAsOnAndroid() {
        XCTAssertEqual(BrandNameColor.index(for: "noise:abc"), 3)
        XCTAssertEqual(BrandNameColor.index(for: "mesh"), 2)
    }

    func testPlaceCodes() {
        XCTAssertTrue(BrandRoomsSheet.isValidGeohash("u09tvw0"))
        XCTAssertTrue(BrandRoomsSheet.isValidGeohash(String(repeating: "z", count: 12)))
        XCTAssertFalse(BrandRoomsSheet.isValidGeohash(""))
        XCTAssertFalse(BrandRoomsSheet.isValidGeohash(String(repeating: "z", count: 13)), "12 characters at most")
        for letter in ["a", "i", "l", "o"] {
            XCTAssertFalse(BrandRoomsSheet.isValidGeohash("u09" + letter), "\(letter) is not in the geohash alphabet")
        }
        XCTAssertFalse(BrandRoomsSheet.isValidGeohash("U09TV"), "Lowercase only")
        XCTAssertFalse(BrandRoomsSheet.isValidGeohash("#u09tv"))
    }

    /// Every choice of colors keeps its small texts readable, in light and in dark.
    func testEveryColorChoiceStaysReadable() {
        for choice in BrandColorChoice.allCases {
            for dark in [false, true] {
                let shades = choice.shades(dark: dark)
                let name = "\(choice) \(dark ? "dark" : "light")"
                for (role, color) in [("text", shades.text), ("title", shades.title), ("accent", shades.accent),
                                      ("rust", shades.rust), ("muted", shades.muted), ("faint", shades.faint),
                                      ("network", shades.network)] {
                    XCTAssertGreaterThan(contrast(color, shades.page), 4.5, "\(name), \(role) on the page")
                    XCTAssertGreaterThan(contrast(color, shades.card), 4.5, "\(name), \(role) on a card")
                }
                XCTAssertGreaterThan(contrast(choice.shades(dark: shades.onMine == .dark).text, shades.mine), 4.5, "\(name), my bubble")
                XCTAssertGreaterThan(contrast(choice.shades(dark: shades.onTheirs == .dark).text, shades.theirs), 4.5, "\(name), their bubble")

                let time = BrandColor.bubbleTimeOpacity
                let theirText = UIColor(BrandColor.messageText)
                    .resolvedColor(with: UITraitCollection(userInterfaceStyle: shades.onTheirs == .dark ? .dark : .light))
                XCTAssertGreaterThan(contrast(choice.shades(dark: shades.onMine == .dark).text.opacity(time), shades.mine), 4.5, "\(name), time in my bubble")
                XCTAssertGreaterThan(contrast(Color(theirText).opacity(time), shades.theirs), 4.5, "\(name), time in their bubble")
                let failure = UIColor(BrandColor.dangerOnBubble)
                    .resolvedColor(with: UITraitCollection(userInterfaceStyle: shades.onMine == .dark ? .dark : .light))
                XCTAssertGreaterThan(contrast(Color(failure), shades.mine), 4.5, "\(name), failure in my bubble")
            }
        }
    }

    func testChecksUnderMyMessages() {
        let at = Date()
        XCTAssertNil(BrandDeliveryMark(.notSentYet))
        XCTAssertEqual(BrandDeliveryMark(.sending), .sending)
        XCTAssertEqual(BrandDeliveryMark(.sent), .checks(1, bold: false))
        XCTAssertEqual(BrandDeliveryMark(.delivered(to: "Léa", at: at)), .checks(2, bold: false))
        XCTAssertEqual(BrandDeliveryMark(.read(by: "Léa", at: at)), .checks(2, bold: true))
        XCTAssertNil(BrandDeliveryMark(.failed(reason: "x")), "the bubble says it in words")
        XCTAssertEqual(BrandDeliveryMark(.partiallyDelivered(reached: 2, total: 3)), .members(reached: 2, total: 3))
    }

    func testAFailedPhotoSaysWhyInPlainWords() {
        func text(_ key: String) -> String? {
            let reason = Bundle.main.localizedString(forKey: "content.delivery.reason.\(key)", value: nil, table: nil)
            XCTAssertFalse(reason.hasPrefix("content."), "Upstream no longer has \(key)")
            return DeliveryStatus.failed(reason: reason).brandMediaFailureText
        }
        func brand(_ key: String) -> String {
            Bundle.main.localizedString(forKey: "brand.media_failure.\(key)", value: nil, table: "Brand")
        }
        // As upstream writes it when a photo gets no answer.
        let unanswered = String(localized: "content.delivery.reason.private_media_capability_unresolved")
        XCTAssertEqual(BrandMediaFailure(reason: unanswered), .unanswered)
        XCTAssertEqual(text("private_media_capability_unresolved"), brand("unanswered"))
        XCTAssertEqual(text("private_media_downgrade_blocked"), brand("outdated"))
        XCTAssertEqual(text("private_media_too_many_fragments"), brand("too_large"))
        XCTAssertEqual(text("voice_too_large"), brand("too_large"))
        XCTAssertEqual(text("private_media_delivery_unconfirmed"), brand("unconfirmed"))
        XCTAssertEqual(text("not_delivered"), brand("interrupted"))
        for key in ["private_media_admission_expired", "private_media_admission_full", "legacy_media_declined",
                    "encryption_failed", "media_encoding_failed", "media_signing_failed", "voice_send_failed"] {
            XCTAssertEqual(text(key)?.isEmpty, false)
        }
        for failure in BrandMediaFailure.allCases {
            XCTAssertFalse(failure.text.hasPrefix("brand."), "Missing text: \(failure)")
            XCTAssertEqual(failure.isWarning, failure == .unconfirmed)
        }
    }

    func testAnUnknownFailureKeepsUpstreamsWords() {
        let status = DeliveryStatus.failed(reason: "something new")
        XCTAssertEqual(status.brandMediaFailureText, status.bitchatDescription)
        XCTAssertNil(DeliveryStatus.sent.brandMediaFailureText)
    }

    func testTheTimeIsNotInTheTextOfABubble() {
        let message = BitchatMessage(sender: "Léa", content: "On se retrouve au refuge", timestamp: Date(), isRelay: false)
        let text = String(makeViewModel().formatMessageAsText(message, colorScheme: .light).characters)
        XCTAssertTrue(text.hasSuffix("On se retrouve au refuge"), text)
    }

    func testReadShowsAsDeliveredWhenReceiptsAreOff() {
        let at = Date()
        let read = DeliveryStatus.read(by: "Léa", at: at)
        XCTAssertEqual(BrandReadReceipts.shown(read, receiptsOn: true), read)
        XCTAssertEqual(BrandReadReceipts.shown(read, receiptsOn: false), .delivered(to: "Léa", at: at))
        XCTAssertEqual(BrandReadReceipts.shown(.sent, receiptsOn: false), .sent)
    }

    func testAMessageReadWhileReceiptsAreOffNeverSendsOne() throws {
        let suite = "BrandReadReceiptsTests"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.removePersistentDomain(forName: suite)

        let receipts = BrandReadReceipts(defaults: defaults)
        XCTAssertTrue(receipts.isOn)
        XCTAssertFalse(receipts.withhold("read while on"))
        defaults.set(false, forKey: BrandReadReceipts.key)
        XCTAssertTrue(receipts.withhold("read while off"))
        defaults.set(true, forKey: BrandReadReceipts.key)
        XCTAssertTrue(receipts.withhold("read while off"))
        XCTAssertFalse(receipts.withhold("read later"))
        XCTAssertTrue(BrandReadReceipts(defaults: defaults).withhold("read while off"), "Remembered after a restart")

        defaults.set(false, forKey: BrandReadReceipts.key)
        receipts.forget()
        XCTAssertFalse(receipts.isOn, "A wipe keeps the choice")
        XCTAssertNil(defaults.stringArray(forKey: "meshmo.readReceipts.withheld"))
    }

    func testReadingAConversationSendsReceiptsOnlyWhenTheyAreOn() {
        let peer = PeerID(str: "0011223344556677")
        let standard = UserDefaults.standard
        let before = standard.object(forKey: BrandReadReceipts.key)
        defer {
            standard.set(before, forKey: BrandReadReceipts.key)
            BrandReadReceipts.shared.forget()
        }
        func receiptsSent(on: Bool) -> Int {
            standard.set(on, forKey: BrandReadReceipts.key)
            let transport = MockTransport()
            let store = ConversationStore()
            let manager = PrivateChatManager(meshService: transport, conversationStore: store)
            _ = store.append(message("receipts \(on)", from: "Léa", peer), to: .directPeer(peer))
            manager.markAsRead(from: peer)
            return transport.sentReadReceipts.count
        }
        XCTAssertEqual(receiptsSent(on: false), 0)
        XCTAssertEqual(receiptsSent(on: true), 1)
    }

    func testInformationLinesTakeTheGreysOfTheChosenColors() {
        let message = BitchatMessage(sender: "system", content: "Léa is blocked", timestamp: Date(), isRelay: false)
        let line = makeViewModel().formatMessageAsText(message, colorScheme: .light)
        XCTAssertEqual(line.runs.map(\.foregroundColor), [BrandColor.muted, BrandColor.faint])
        XCTAssertTrue(String(line.characters).hasPrefix("Léa is blocked  "))
    }

    func testFrenchCountsAgreeWithOneAndMore() throws {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "fr", ofType: "lproj"))
        let french = try XCTUnwrap(Bundle(path: path))
        let locale = Locale(identifier: "fr_FR")
        let new = french.localizedString(forKey: "content.jump.new_count", value: nil, table: nil)
        XCTAssertEqual(String(format: new, locale: locale, 1), "1 nouveau")
        XCTAssertEqual(String(format: new, locale: locale, 3), "3 nouveaux")
        for (key, text) in [("one", "1 personne"), ("other", "14 personnes")] {
            let people = french.localizedString(forKey: "brand.rooms.people.\(key)", value: nil, table: "Brand")
            XCTAssertEqual(String(format: people, locale: locale, key == "one" ? 1 : 14), text)
        }
        XCTAssertNotEqual(String.brandPeople(1), String.brandPeople(2).replacingOccurrences(of: "2", with: "1"))
        XCTAssertFalse(String.brandFormat("brand.rooms.sheet.people", "1 km", String.brandPeople(1)).contains("%"))
    }

    /// `color` may let some of the opaque `background` through.
    private func contrast(_ color: Color, _ background: Color) -> CGFloat {
        func channels(_ color: Color) -> (rgb: [CGFloat], alpha: CGFloat) {
            var (red, green, blue, alpha): (CGFloat, CGFloat, CGFloat, CGFloat) = (0, 0, 0, 0)
            UIColor(color).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
            return ([red, green, blue], alpha)
        }
        func luminance(_ rgb: [CGFloat]) -> CGFloat {
            let linear = rgb.map { $0 <= 0.03928 ? $0 / 12.92 : pow(($0 + 0.055) / 1.055, 2.4) }
            return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
        }
        let (over, under) = (channels(color), channels(background).rgb)
        let seen = zip(over.rgb, under).map { $0 * over.alpha + $1 * (1 - over.alpha) }
        let (a, b) = (luminance(seen), luminance(under))
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }
}
