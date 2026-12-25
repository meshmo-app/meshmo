import BitFoundation
import Foundation
import Security
import XCTest
@testable import bitchat

/// Private messages by antenna from people who are not in my contacts.
@MainActor
final class BrandRequestsTests: XCTestCase {
    private let publicKey = Data(hexString: "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f"
        + "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7")!
    private let address = "fae321c442e3c9bdcd7a3e79d850e03c"
    private var key: String { publicKey.hexEncodedString() }
    private var conversation: PeerID { PeerID(str: "lxmf_" + address) }

    private func message(_ id: String, at time: TimeInterval = 1, text: String = "salut") -> BrandRequest.Message {
        BrandRequest.Message(id: id, text: text, date: Date(timeIntervalSince1970: time))
    }

    private func request(_ index: Int, name: String? = nil) -> BrandRequest {
        BrandRequest(address: String(format: "%032x", index), publicKey: key, name: name,
                     messages: [message("m\(index)", at: TimeInterval(index))])
    }

    private func adding(_ message: BrandRequest.Message, name: String? = nil, to requests: [BrandRequest]) -> [BrandRequest] {
        BrandRequestRules.adding(message, address: address, publicKey: key, name: name, to: requests)
    }

    private func stranger(_ id: String, text: String = "salut", at time: TimeInterval = 1) -> BrandLXMFStranger {
        BrandLXMFStranger(address: BrandLXMFAddress(destinationHash: BrandLXMFAddressCodec.deliveryHash(publicKey), publicKey: publicKey),
                          messageID: id, text: text, date: Date(timeIntervalSince1970: time))
    }

    private func makeRoom() -> BrandRoom { BrandRoom(sendPacket: { _ in }) }

    private func makeKeychain() -> BrandMeshKeychain {
        let keychain = BrandMeshKeychain(service: "app.meshmo.tests.requests.\(UUID().uuidString)")
        addTeardownBlock { keychain.destroy() }
        return keychain
    }

    // MARK: Rules

    func testMessagesOfOnePersonShareARequest() {
        var all = adding(message("b", at: 2), to: [])
        all = adding(message("a", at: 1), name: "Camille", to: all)
        XCTAssertEqual(all.count, 1)
        XCTAssertEqual(all[0].messages.map(\.id), ["a", "b"], "Oldest first")
        XCTAssertEqual(all[0].name, "Camille")
        XCTAssertEqual(adding(message("a", at: 1), to: all), all, "A copy changes nothing")
        XCTAssertEqual(adding(message("c", at: 3, text: "  "), to: all), all, "Nor does a blank text")
        XCTAssertEqual(adding(message("c", at: 3), to: all)[0].name, "Camille", "The name stays once the room has forgotten it")
    }

    func testANewMessageMakesTheRequestNewAgain() {
        var seen = adding(message("a"), to: [])
        seen[0].seen = true
        XCTAssertFalse(adding(message("b", at: 2), to: seen)[0].seen)
    }

    func testStrangersAreLimitedAndThoseNeverHeardLeaveFirst() {
        let named = request(1, name: "Camille")
        let full = BrandRequestRules.sorted([named] + (2...BrandRequestRules.maxRequests).map { request($0) })
        let next = adding(message("new", at: 0), to: full)
        XCTAssertEqual(next.count, BrandRequestRules.maxRequests)
        XCTAssertTrue(next.contains(named))
        XCTAssertFalse(next.contains(request(2)), "The oldest without a name")
        XCTAssertTrue(next.contains { $0.address == address }, "The one that just came is kept, however old its date")
    }

    func testMessagesAndTheirLengthAreLimited() {
        let extra = 3
        let all = (0..<(BrandRequestRules.maxMessages + extra)).reduce([BrandRequest]()) { adding(message("m\($1)", at: TimeInterval($1)), to: $0) }
        XCTAssertEqual(all[0].messages.count, BrandRequestRules.maxMessages)
        XCTAssertEqual(all[0].messages.first?.id, "m\(extra)")

        let long = adding(message("l", text: String(repeating: "📡", count: 1000)), to: [])[0].messages[0].text
        XCTAssertEqual(long, String(repeating: "📡", count: BrandRequestRules.maxTextBytes / 4), "Never half a character")
    }

    func testStoredAndReceivedRequestsMerge() {
        let stored = adding(message("a", at: 1), name: "Camille", to: [request(5)])
        let merged = BrandRequestRules.merging(stored: stored, received: adding(message("b", at: 9), to: []))
        XCTAssertEqual(merged.map(\.address), [address, request(5).address], "Latest first")
        XCTAssertEqual(merged[0].messages.map(\.id), ["a", "b"])
        XCTAssertEqual(merged[0].name, "Camille")
    }

    // MARK: Reception

    func testOnlyASenderProvedByTheirKeyIsKept() {
        var strangers: [BrandLXMFStranger] = []
        let transport = BrandLXMFTransport(sendCommand: { _ in }, nickname: { _ in nil }, isBlocked: { _ in false },
                                           isKnown: { $0 == "known" }, onStranger: { strangers.append($0) }, routes: { BrandRoutes() })
        func receive(_ id: String, source: String? = nil, key: String?) {
            var event: [String: Any] = ["event": "received", "source": source ?? address, "message_id": id, "text": "salut", "timestamp": 10.0]
            event["public_key"] = key
            transport.handle(event)
        }
        receive("early", key: key)
        XCTAssertTrue(strangers.isEmpty, "Nothing before the runtime is ready")
        transport.handle(["event": "ready", "address": String(repeating: "f", count: 32)])
        receive("no-key", key: nil)
        receive("empty-key", key: "")
        receive("short-key", key: String(key.prefix(64)))
        receive("other-address", source: String(repeating: "ab", count: 16), key: key)
        receive("known", key: key)
        XCTAssertTrue(strangers.isEmpty)
        receive("id-1", key: key)
        XCTAssertEqual(strangers, [stranger("id-1", at: 10)])
    }

    func testABlockedStrangerIsDropped() {
        let transport = BrandLXMFTransport(sendCommand: { _ in }, nickname: { _ in nil }, isBlocked: { _ in true }, isKnown: { _ in false },
                                           onStranger: { _ in XCTFail("Blocked") }, routes: { BrandRoutes() })
        transport.handle(["event": "ready", "address": String(repeating: "f", count: 32)])
        transport.handle(["event": "received", "source": address, "message_id": "id", "text": "salut", "timestamp": 1.0, "public_key": key])
    }

    func testBlockingDropsTheRequestAndNotesTheName() throws {
        let room = makeRoom()
        let keychain = makeKeychain()
        let requests = BrandRequests(room: room)
        requests.attach(keychain)
        room.showDemo([BrandRoomMessage(id: "1", timestamp: Date(), publicKey: publicKey, nickname: "Marion", text: "…", isMine: false)])
        requests.received(stranger("id-1"))
        XCTAssertEqual(requests.all.first?.name, "Marion", "The name used in the room")
        XCTAssertEqual(try keychain.requests(), requests.all)

        requests.block(try XCTUnwrap(requests.all.first))
        XCTAssertTrue(requests.all.isEmpty)
        XCTAssertTrue(try keychain.requests().isEmpty)
        XCTAssertEqual(room.blockedNotes[publicKey], BrandAntennaBlockNote(name: "Marion", fromConversation: true))

        // Blocked from the room instead: their request goes too.
        room.unblock(publicKey)
        requests.received(stranger("id-2"))
        XCTAssertEqual(requests.all.count, 1)
        room.block(publicKey)
        XCTAssertTrue(requests.all.isEmpty)
    }

    func testARequestTakesTheNameHeardLater() {
        let room = makeRoom()
        let requests = BrandRequests(room: room)
        requests.received(stranger("id-1"))
        XCTAssertNil(requests.all.first?.name)
        room.showDemo([BrandRoomMessage(id: "1", timestamp: Date(), publicKey: publicKey, nickname: "Marion", text: "…", isMine: false)])
        requests.heard(address)
        XCTAssertEqual(requests.all.first?.name, "Marion")
    }

    func testSeenAndDeletedRequestsAreStored() throws {
        let keychain = makeKeychain()
        let requests = BrandRequests(room: makeRoom())
        requests.attach(keychain)
        requests.received(stranger("id-1"))
        requests.markSeen()
        XCTAssertTrue(try XCTUnwrap(try keychain.requests().first).seen)

        let reloaded = BrandRequests(room: makeRoom())
        reloaded.attach(keychain)
        XCTAssertEqual(reloaded.all, requests.all)
        reloaded.remove(address)
        XCTAssertTrue(try keychain.requests().isEmpty)
        reloaded.received(stranger("id-2"))
        XCTAssertEqual(reloaded.all.first?.messages.map(\.id), ["id-2"], "Deleted, not blocked: they may write again")

        keychain.destroy()
        XCTAssertTrue(try keychain.requests().isEmpty, "The panic wipe removes the requests")
    }

    func testUnreadableRequestsAreNeverReplaced() throws {
        let keychain = makeKeychain()
        let item: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychain.service,
            kSecAttrAccount as String: "passmot.lxmf-requests.v1",
        ]
        let unreadable = item.merging([kSecValueData as String: Data("not json".utf8)]) { _, new in new }
        XCTAssertEqual(SecItemAdd(unreadable as CFDictionary, nil), errSecSuccess)

        let requests = BrandRequests(room: makeRoom())
        requests.attach(keychain)
        requests.received(stranger("id-1"))
        XCTAssertEqual(requests.all.count, 1, "Held in memory")
        XCTAssertThrowsError(try keychain.requests(), "The item stays as it was")

        // Once the item reads again, both are kept.
        XCTAssertEqual(SecItemDelete(item as CFDictionary), errSecSuccess)
        try keychain.saveRequests([request(5)])
        requests.received(stranger("id-2", at: 9))
        XCTAssertEqual(requests.all.map(\.address), [address, request(5).address])
        XCTAssertEqual(try keychain.requests(), requests.all)
    }

    // MARK: Decision

    #if DEBUG
    /// The app's shared mesh on the test Keychain, with a chat model of its own.
    private func withChat(_ body: (BrandMesh, ChatViewModel) throws -> Void) throws {
        try BrandMeshRuntimeTests.useTestKeychain()
        let mesh = BrandMesh.shared
        let keychain = MockKeychain()
        let chat = ChatViewModel(keychain: keychain, idBridge: NostrIdentityBridge(keychain: MockKeychainHelper()),
                                 identityManager: MockIdentityManager(keychain), transport: MockTransport())
        let previous = mesh.transport.eventDelegate
        mesh.transport.eventDelegate = chat
        BrandRequests.shared.attach(mesh.keychain)
        defer {
            mesh.transport.eventDelegate = previous
            BrandRequests.shared.remove(address)
            if var contacts = try? mesh.keychain.contacts() {
                contacts[conversation.id] = nil
                try? mesh.keychain.saveContacts(contacts)
            }
        }
        try body(mesh, chat)
    }

    func testAcceptingOpensAConversationWithTheirMessages() throws {
        try withChat { mesh, chat in
            BrandRequests.shared.received(stranger("id-1", text: "salut", at: 1))
            BrandRequests.shared.received(stranger("id-2", text: "tu es là ?", at: 2))
            var request = try XCTUnwrap(BrandRequests.shared.waiting(address))
            request.name = "Camille"

            XCTAssertEqual(mesh.accept(request), conversation)
            let messages = try XCTUnwrap(chat.privateChats[conversation])
            XCTAssertEqual(messages.filter { !$0.brandIsSystem }.map(\.content), ["salut", "tu es là ?"])
            XCTAssertEqual(messages.first?.sender, "Camille (fae3 21c4)", "Kept apart from another Camille")
            XCTAssertTrue(try XCTUnwrap(messages.last).brandIsSystem)
            XCTAssertNil(BrandRequests.shared.waiting(address))
            XCTAssertEqual(mesh.antennaName(conversation), "Camille")
            XCTAssertEqual(try mesh.keychain.contacts()[conversation.id]?.name, "Camille")

            mesh.renameAntennaContact(conversation, to: "  Camille du refuge ")
            XCTAssertEqual(mesh.antennaName(conversation), "Camille du refuge")
            mesh.renameAntennaContact(conversation, to: " ")
            XCTAssertEqual(mesh.antennaName(conversation), "fae3 21c4", "Blank: the start of the address")
            XCTAssertNil(mesh.antennaSenderName(conversation))
            XCTAssertNil(mesh.antennaName(PeerID(str: "1ea0000000000001")), "bitchat names the others")
        }
    }

    func testScanningTheirCodeJoinsTheRequest() throws {
        try withChat { mesh, chat in
            BrandRequests.shared.received(stranger("id-1"))
            XCTAssertEqual(try mesh.openScanned(stranger("").address), .conversation(conversation))
            XCTAssertEqual(chat.privateChats[conversation]?.map(\.content), ["salut"])
            XCTAssertNil(BrandRequests.shared.waiting(address))
        }
    }

    func testARequestWhoseKeyIsNotTheirsIsNotAccepted() throws {
        try withChat { mesh, chat in
            let forged = BrandRequest(address: address, publicKey: String(repeating: "00", count: 64), name: nil, messages: [message("id-1")])
            XCTAssertNil(mesh.accept(forged))
            XCTAssertNil(chat.privateChats[conversation])
        }
    }
    #endif
}
