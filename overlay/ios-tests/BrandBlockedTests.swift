import BitFoundation
import Foundation
import Security
import XCTest
@testable import bitchat

/// bitchat's real identity store on an in-memory Keychain, and a room without one.
@MainActor
private final class TestBlockStore: BrandBlockStore {
    let identities = SecureIdentityStateManager(MockKeychain())
    let room = BrandRoom(sendPacket: { _ in })
    var locationNames: [String: String] = [:]

    func blockedIdentities() -> [SocialIdentity] { identities.blockedSocialIdentities() }
    func setIdentityBlocked(_ fingerprint: String, _ blocked: Bool) { identities.setBlocked(fingerprint, isBlocked: blocked) }
    func blockedLocationKeys() -> Set<String> { identities.getBlockedNostrPubkeys() }
    func locationNickname(_ pubkey: String) -> String? { locationNames[pubkey] }
    func setLocationBlocked(_ pubkey: String, _ blocked: Bool) { identities.setNostrBlocked(pubkey, isBlocked: blocked) }
}

@MainActor
final class BrandBlockedTests: XCTestCase {
    private let zoe = String(repeating: "a1", count: 32)
    private let unknown = String(repeating: "b2", count: 32)
    private let mamie = String(repeating: "c3", count: 32)
    private let friend = String(repeating: "d4", count: 32)
    private let geo = String(repeating: "e5", count: 32)
    private let lea = Data((0..<64).map { UInt8($0) })
    private let anonymous = Data((0..<64).map { UInt8(100 + $0) })
    private let old = Data((0..<64).map { UInt8(255 - $0) })

    private func address(_ key: Data) -> String {
        BrandLXMFAddressCodec.deliveryHash(key).hexEncodedString()
    }

    private func store() -> TestBlockStore {
        let store = TestBlockStore()
        // Blocked after announcing a nickname, as from the people list.
        store.identities.upsertCryptographicIdentity(fingerprint: zoe, noisePublicKey: Data(repeating: 1, count: 32),
                                                     signingPublicKey: nil, claimedNickname: "Zoé")
        store.identities.setBlocked(zoe, isBlocked: true)
        // Blocked with nothing known: bitchat names it "Unknown".
        store.identities.setBlocked(unknown, isBlocked: true)
        store.identities.updateSocialIdentity(SocialIdentity(fingerprint: mamie, localPetname: "Mamie", claimedNickname: "zz",
                                                             trustLevel: .unknown, isFavorite: false, isBlocked: true, notes: nil))
        store.identities.updateSocialIdentity(SocialIdentity(fingerprint: friend, localPetname: nil, claimedNickname: "Ami",
                                                             trustLevel: .unknown, isFavorite: true, isBlocked: false, notes: nil))
        store.identities.setNostrBlocked(geo, isBlocked: true)
        store.locationNames[geo] = "géo"
        store.room.block(lea, note: BrandAntennaBlockNote(name: "Léa", fromConversation: false))
        store.room.block(anonymous, note: BrandAntennaBlockNote(name: nil, fromConversation: true))
        // Blocked in the room before notes existed.
        store.room.block(old)
        return store
    }

    func testNames() {
        XCTAssertEqual(BrandBlocked.name(petname: "Mamie", nickname: "Léa"), "Mamie", "The petname wins")
        XCTAssertEqual(BrandBlocked.name(petname: "  ", nickname: " Léa "), "Léa")
        XCTAssertNil(BrandBlocked.name(petname: nil, nickname: "Unknown"), "bitchat's placeholder is no name")
        XCTAssertNil(BrandBlocked.name(petname: nil, nickname: ""))
        XCTAssertEqual(BrandBlocked.shortKey("A1B2C3D4E5F6"), "a1b2 c3d4")
        XCTAssertEqual(BrandBlocked.shortKey("abc"), "abc")
        XCTAssertEqual(BrandAntennaBlock.noteName(" L\u{E9}a\u{200B} "), "L\u{E9}a")
        XCTAssertNil(BrandAntennaBlock.noteName("\u{202E} "))
        let entry = BrandBlockedEntry(kind: .location(pubkey: geo), name: nil, shortKey: "e5e5 e5e5", detail: .key)
        XCTAssertEqual(entry.label, "e5e5 e5e5", "Without a name, the start of the key")
    }

    func testEntriesMergeEverySource() {
        let entries = BrandBlocked.entries(store())
        XCTAssertEqual(entries.map(\.section), [.nearby, .nearby, .nearby, .nearby, .antenna, .antenna, .antenna])
        XCTAssertEqual(entries.prefix(4).map(\.name), ["géo", "Mamie", "Zoé", nil], "By name, no name last")
        XCTAssertFalse(entries.contains { $0.kind == .bluetooth(fingerprint: friend) }, "A favorite is not blocked")
        XCTAssertEqual(entries[2].shortKey, "a1a1 a1a1")
        XCTAssertEqual(entries[2].detail, .key)
        XCTAssertEqual(entries[0].kind, .location(pubkey: geo))

        let antenna = Array(entries.suffix(3))
        XCTAssertEqual(antenna[0].name, "Léa")
        XCTAssertEqual(antenna[0].detail, .room)
        XCTAssertEqual(antenna[0].shortKey, BrandBlocked.shortKey(address(lea)), "Antenna blocks show the address")
        let unnamed = antenna.dropFirst().sorted { $0.shortKey < $1.shortKey }
        XCTAssertEqual(Array(antenna.dropFirst()), unnamed)
        XCTAssertEqual(antenna.first { $0.kind == .antenna(publicKey: anonymous) }?.detail, .conversation)
        XCTAssertEqual(antenna.first { $0.kind == .antenna(publicKey: old) }?.detail, .room, "Older blocks came from the room")

        XCTAssertTrue(BrandBlocked.entries(TestBlockStore()).isEmpty)
    }

    func testUnblockAndUndoRoundTrip() throws {
        let store = store()
        let people = BrandBlockedPeople(store: store)
        XCTAssertEqual(people.entries.count, 7)

        for entry in people.entries {
            people.unblock(entry)
            XCTAssertEqual(people.undoable, entry)
            XCTAssertFalse(people.entries.contains(entry))
            XCTAssertEqual(people.entries.count, 6)
            people.undo()
            XCTAssertNil(people.undoable)
            XCTAssertEqual(people.entries.count, 7)
            XCTAssertTrue(people.entries.contains(entry), "Undo puts \(entry.label) back as it was")
        }
        XCTAssertEqual(store.identities.getSocialIdentity(for: mamie)?.localPetname, "Mamie")
        XCTAssertEqual(store.room.blockedNotes[lea], BrandAntennaBlockNote(name: "Léa", fromConversation: false))

        let zoeEntry = try XCTUnwrap(people.entries.first { $0.kind == .bluetooth(fingerprint: zoe) })
        people.unblock(zoeEntry)
        XCTAssertFalse(store.identities.isBlocked(fingerprint: zoe))
        let geoEntry = try XCTUnwrap(people.entries.first { $0.kind == .location(pubkey: geo) })
        people.unblock(geoEntry)
        XCTAssertFalse(store.identities.isNostrBlocked(pubkeyHexLowercased: geo))
        XCTAssertEqual(people.undoable, geoEntry, "Only the last unblock can be undone")
        let leaEntry = try XCTUnwrap(people.entries.first { $0.kind == .antenna(publicKey: lea) })
        people.unblock(leaEntry)
        XCTAssertFalse(store.room.blocked.contains(lea))
        XCTAssertFalse(store.room.blockedAddresses.contains(address(lea)), "Private messages by antenna come in again")
        XCTAssertNil(store.room.blockedNotes[lea])
        people.dismissUndo()
        people.undo()
        XCTAssertEqual(people.entries.count, 4)
    }

    func testAntennaConversationBlock() throws {
        let room = BrandRoom(sendPacket: { _ in })
        let peerID = PeerID(str: BrandLXMFTransport.scannedPrefix + address(lea))
        XCTAssertEqual(BrandAntennaBlock.address(of: peerID), address(lea))
        XCTAssertNil(BrandAntennaBlock.address(of: PeerID(hexData: Data(repeating: 7, count: 32))), "Bluetooth keeps bitchat's block")
        XCTAssertNil(BrandAntennaBlock.address(of: PeerID(str: "lxmf_nothex")))
        XCTAssertNil(BrandAntennaBlock.address(of: nil))

        let received = BitchatMessage(id: "1", sender: "lxmf_abc", content: "salut", timestamp: Date(), isRelay: false,
                                      isPrivate: true, recipientNickname: "moi", senderPeerID: peerID)
        XCTAssertTrue(BrandAntennaBlock.handlesMessage(received, privatePeer: peerID, isMine: false))
        XCTAssertFalse(BrandAntennaBlock.handlesMessage(received, privatePeer: peerID, isMine: true))
        XCTAssertFalse(BrandAntennaBlock.handlesMessage(received, privatePeer: nil, isMine: false))

        let unknownName = String(localized: "common.unknown")
        XCTAssertNil(BrandAntennaBlock.name(for: peerID, header: unknownName, room: room))
        XCTAssertEqual(BrandAntennaBlock.label(for: peerID, header: unknownName, room: room), BrandBlocked.shortKey(address(lea)))
        XCTAssertEqual(BrandAntennaBlock.name(for: peerID, header: "Léa", room: room), "Léa")

        XCTAssertFalse(BrandAntennaBlock.block(peerID, name: "Léa", room: room, publicKey: { _ in nil }), "No key, no block")
        XCTAssertTrue(BrandAntennaBlock.block(peerID, name: "Léa", room: room, publicKey: { _ in self.lea }))
        XCTAssertEqual(BrandAntennaBlock.blockedKey(for: peerID, room: room), lea)
        XCTAssertTrue(room.blockedAddresses.contains(address(lea)))
        XCTAssertEqual(room.blockedNotes[lea], BrandAntennaBlockNote(name: "Léa", fromConversation: true))
        XCTAssertEqual(BrandAntennaBlock.name(for: peerID, header: unknownName, room: room), "Léa", "The kept name wins")

        room.unblock(lea)
        XCTAssertNil(BrandAntennaBlock.blockedKey(for: peerID, room: room))
        XCTAssertTrue(room.blocked.isEmpty)
        room.unblock(lea)
        XCTAssertTrue(room.blocked.isEmpty, "Unblocking twice changes nothing")
    }

    func testNotesAreKeptInTheKeychain() throws {
        let keychain = BrandMeshKeychain(service: "app.meshmo.tests.blocked.\(UUID().uuidString)")
        defer { keychain.destroy() }
        let room = BrandRoom(sendPacket: { _ in })
        room.attach(keychain)
        room.block(lea, note: BrandAntennaBlockNote(name: "Léa", fromConversation: true))
        room.block(old)

        let reloaded = BrandRoom(sendPacket: { _ in })
        reloaded.attach(keychain)
        XCTAssertEqual(reloaded.blocked, [lea, old])
        XCTAssertEqual(reloaded.blockedNotes, [lea: BrandAntennaBlockNote(name: "Léa", fromConversation: true)])

        reloaded.unblock(lea)
        let again = BrandRoom(sendPacket: { _ in })
        again.attach(keychain)
        XCTAssertEqual(again.blocked, [old])
        XCTAssertTrue(again.blockedNotes.isEmpty)

        keychain.destroy()
        XCTAssertTrue(try keychain.roomBlockedNotes().isEmpty, "The panic wipe removes the notes")
    }

    func testUnreadableStoredBlocksAreNeverReplaced() throws {
        let service = "app.meshmo.tests.blocked.\(UUID().uuidString)"
        let keychain = BrandMeshKeychain(service: service)
        defer { keychain.destroy() }
        let item: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: "passmot.room-blocked.v1",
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

        let room = BrandRoom(sendPacket: { _ in })
        room.attach(keychain)
        XCTAssertTrue(room.blocked.isEmpty)
        room.block(lea, note: BrandAntennaBlockNote(name: "Léa", fromConversation: false))
        XCTAssertEqual(room.blocked, [lea], "The block holds in memory")
        XCTAssertEqual(stored(), unreadable, "A read error never leads to a replacement")
        XCTAssertTrue(try keychain.roomBlockedNotes().isEmpty, "Nor to a note beside a list that was not saved")

        // Once the item reads again, the people it lists are blocked beside the ones blocked meanwhile.
        XCTAssertEqual(SecItemDelete(item as CFDictionary), errSecSuccess)
        try keychain.saveRoomBlocked([old.hexEncodedString()])
        room.unblock(anonymous)
        XCTAssertEqual(room.blocked, [lea, old], "Read again, even when the unblock itself changes nothing")
        room.block(anonymous)
        XCTAssertEqual(try Set(keychain.roomBlocked()), Set([lea, old, anonymous].map { $0.hexEncodedString() }))
        XCTAssertEqual(try keychain.roomBlockedNotes(), [lea.hexEncodedString(): BrandAntennaBlockNote(name: "Léa", fromConversation: false)])

        room.unblock(old)
        let reloaded = BrandRoom(sendPacket: { _ in })
        reloaded.attach(keychain)
        XCTAssertEqual(reloaded.blocked, [lea, anonymous])
    }
}
