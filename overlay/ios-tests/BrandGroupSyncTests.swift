import BitFoundation
import CoreBluetooth
import CryptoKit
import Foundation
import Security
import XCTest
@testable import bitchat

/// Groups between phones that meet, part and restart. Each phone runs the real coordinator, group
/// store and signatures; only the radio is simulated.
@MainActor
final class BrandGroupSyncTests: XCTestCase {
    private var now = Date(timeIntervalSince1970: 1_800_000_000)
    private var phones: [Phone] = []
    private let day: TimeInterval = 24 * 60 * 60

    override func tearDown() async throws {
        for phone in phones { phone.erase() }
        phones = []
    }

    private func phone(_ name: String, _ seed: UInt8) -> Phone {
        let phone = Phone(name: name, seed: seed)
        phone.clock = { [unowned self] in now }
        phones.append(phone)
        return phone
    }

    /// Two phones in range: a verified announce each way, a session, then whatever it brings.
    private func meet(_ a: Phone, _ b: Phone) {
        a.inRange[b.myPeerID] = b
        b.inRange[a.myPeerID] = a
        announce(a, b)
        openSession(a, b)
    }

    private func announce(_ a: Phone, _ b: Phone) {
        a.coordinator.sync.peersUpdated([b.myPeerID])
        b.coordinator.sync.peersUpdated([a.myPeerID])
        settle()
    }

    private func openSession(_ a: Phone, _ b: Phone) {
        a.sessions.insert(b.myPeerID)
        b.sessions.insert(a.myPeerID)
        a.drainQueue(to: b.myPeerID)
        b.drainQueue(to: a.myPeerID)
        a.coordinator.sync.peerAuthenticated(b.myPeerID)
        b.coordinator.sync.peerAuthenticated(a.myPeerID)
        settle()
    }

    /// Out of range. The cached session stays, as in bitchat.
    private func part(_ a: Phone, _ b: Phone) {
        a.inRange[b.myPeerID] = nil
        b.inRange[a.myPeerID] = nil
    }

    /// Delivers every state on its way, except to a phone that no longer holds the session: it
    /// could not decrypt. A loop between two phones would never end.
    private func settle(file: StaticString = #filePath, line: UInt = #line) {
        var deliveries = 0
        while let sender = phones.first(where: { !$0.outbox.isEmpty }) {
            let state = sender.outbox.removeFirst()
            if let receiver = sender.inRange[state.peerID], receiver.sessions.contains(sender.myPeerID) {
                receiver.receive(state, from: sender.myPeerID)
            }
            deliveries += 1
            guard deliveries < 200 else { return XCTFail("States go round in a loop", file: file, line: line) }
        }
    }

    private func create(_ creator: Phone, with members: [Phone]) throws -> BitchatGroup {
        XCTAssertTrue(creator.coordinator.createGroup(named: "Lapins").succeeded)
        let group = try XCTUnwrap(creator.groupStore.groups.last)
        for member in members { invite(member, by: creator) }
        return group
    }

    private func invite(_ member: Phone, by creator: Phone, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(creator.coordinator.inviteMember(nickname: member.nickname).succeeded, file: file, line: line)
        settle()
    }

    private func remove(_ member: Phone, by creator: Phone, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(creator.coordinator.removeMember(nickname: member.nickname).succeeded, file: file, line: line)
        settle()
    }

    private func leave(_ phone: Phone, _ group: BitchatGroup) {
        phone.selectedPrivateChatPeer = group.peerID
        XCTAssertTrue(phone.coordinator.leaveGroup().succeeded)
    }

    private func assertSameState(_ a: Phone, _ b: Phone, _ group: BitchatGroup, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertNotNil(a.held(group), file: file, line: line)
        XCTAssertEqual(a.held(group), b.held(group), file: file, line: line)
        XCTAssertEqual(a.groupStore.key(forGroupID: group.groupID), b.groupStore.key(forGroupID: group.groupID), file: file, line: line)
    }

    // MARK: Coming back

    func testThirtyDaysAwayAndTwelveChangesEndInOneState() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), carol = phone("carol", 3), eve = phone("eve", 4)
        for other in [bob, carol, eve] { meet(alice, other) }
        let group = try create(alice, with: [bob, carol])
        let before = try XCTUnwrap(bob.held(group))
        alice.coordinator.sendGroupMessage("avant", to: group.peerID)
        bob.coordinator.handleGroupMessagePayload(try XCTUnwrap(alice.broadcasts.last), timestamp: now)
        part(alice, bob)

        for _ in 0..<6 {
            now += 5 * day
            invite(eve, by: alice)
            alice.coordinator.sendGroupMessage("pendant", to: group.peerID)
            remove(eve, by: alice)
            bob.restart()
        }
        XCTAssertEqual(alice.held(group)?.epoch, before.epoch + 12)
        XCTAssertEqual(bob.held(group), before)
        assertSameState(alice, carol, group)

        let broadcasts = alice.broadcasts.count
        bob.received.removeAll()
        meet(alice, bob)
        assertSameState(alice, bob, group)
        XCTAssertEqual(bob.received.map(\.isInvite), [false])
        XCTAssertEqual(bob.systemMessages.count, 1, "Only the first invitation is announced")
        XCTAssertEqual(alice.broadcasts.count, broadcasts, "No message is sent again")

        // The state alone does not give back what was written under the keys never received.
        for message in alice.broadcasts.suffix(6) { bob.coordinator.handleGroupMessagePayload(message, timestamp: now) }
        XCTAssertEqual(bob.lines[group.peerID]?.map(\.content), ["avant"])
        alice.coordinator.sendGroupMessage("après", to: group.peerID)
        for _ in 0..<3 { bob.coordinator.handleGroupMessagePayload(try XCTUnwrap(alice.broadcasts.last), timestamp: now) }
        XCTAssertEqual(bob.lines[group.peerID]?.map(\.content), ["avant", "après"])
    }

    func testRepeatedReconnectionsSendOneStateEach() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2)
        meet(alice, bob)
        let group = try create(alice, with: [bob])
        bob.received.removeAll()
        for reconnection in 1...20 {
            part(alice, bob)
            // Too soon for the previous session to send again before the new one opens.
            now += 20
            meet(alice, bob)
            for _ in 0..<5 { announce(alice, bob) }
            XCTAssertEqual(bob.received.count, reconnection)
        }
        assertSameState(alice, bob, group)
        XCTAssertEqual(bob.systemMessages.count, 1)
        XCTAssertEqual(bob.groupStore.groups.count, 1)
        XCTAssertTrue(alice.received.isEmpty, "A member sends nothing back")
    }

    func testBothPhonesRestarting() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        part(alice, bob)
        invite(eve, by: alice)
        alice.restart()
        bob.restart()
        meet(alice, bob)
        assertSameState(alice, bob, group)
    }

    func testAnnounceAfterTheSessionStillBringsTheState() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        part(alice, bob)
        invite(eve, by: alice)

        alice.unverified = [bob.myPeerID]
        meet(alice, bob)
        XCTAssertNotEqual(bob.held(group), alice.held(group), "Not before the signing key is known")
        alice.unverified = []
        announce(alice, bob)
        assertSameState(alice, bob, group)
    }

    func testWithoutASessionOneIsRequestedAtAMeasuredPace() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        part(alice, bob)
        invite(eve, by: alice)
        alice.restart()
        bob.restart()
        alice.inRange[bob.myPeerID] = bob
        bob.inRange[alice.myPeerID] = alice

        for _ in 0..<10 { announce(alice, bob) }
        XCTAssertEqual(alice.sessionRequests, [bob.myPeerID])
        now += BrandGroupSync.sessionRequestInterval
        announce(alice, bob)
        XCTAssertEqual(alice.sessionRequests.count, 2)
        XCTAssertTrue(bob.sessionRequests.isEmpty, "Only the creator has something to give")
        openSession(alice, bob)
        assertSameState(alice, bob, group)
    }

    func testAnInvitationQueuedWithoutASessionThenARotation() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, eve)
        alice.inRange[bob.myPeerID] = bob
        bob.inRange[alice.myPeerID] = alice
        let group = try create(alice, with: [bob, eve])
        XCTAssertNil(bob.held(group))
        openSession(alice, bob)
        assertSameState(alice, bob, group)
        XCTAssertEqual(bob.systemMessages.count, 1)
    }

    func testAnInvitationLostWithItsSessionComesBack() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2)
        meet(alice, bob)
        alice.losesStates = true
        let group = try create(alice, with: [bob])
        XCTAssertNil(bob.held(group))
        alice.losesStates = false
        meet(alice, bob)
        assertSameState(alice, bob, group)
    }

    // MARK: A state lost while the session stays open

    func testAStateLostInTheSessionComesBackWithoutANewOne() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        let before = bob.held(group)
        let broadcasts = alice.broadcasts.count
        alice.losesStates = true
        invite(eve, by: alice)
        announce(alice, bob)
        now += 29
        alice.losesStates = false
        announce(alice, bob)
        XCTAssertEqual(bob.held(group), before, "Not before 30 s")
        now += 1
        announce(alice, bob)
        assertSameState(alice, bob, group)
        XCTAssertEqual(bob.systemMessages.count, 1)
        XCTAssertEqual(alice.broadcasts.count, broadcasts, "No message is sent again")
    }

    func testAStateLostTwiceComesBackAtTheThirdSending() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2)
        meet(alice, bob)
        alice.losesStates = true
        let group = try create(alice, with: [bob])
        now += 30
        announce(alice, bob)
        alice.losesStates = false
        now += 59
        announce(alice, bob)
        XCTAssertNil(bob.held(group))
        now += 1
        announce(alice, bob)
        assertSameState(alice, bob, group)
        XCTAssertTrue(alice.sessionRequests.isEmpty)
    }

    func testAnnouncesNeverBringMoreThanThreeSendingsPerSessionAndChange() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        func announceForAnHour() {
            for _ in 0..<240 {
                now += 15
                announce(alice, bob)
            }
        }
        announceForAnHour()
        XCTAssertEqual(bob.received.count, 3)
        invite(eve, by: alice)
        announceForAnHour()
        XCTAssertEqual(bob.received.count, 6)
        openSession(alice, bob)
        announceForAnHour()
        XCTAssertEqual(bob.received.count, 9)
        XCTAssertEqual(bob.systemMessages.count, 1)
        assertSameState(alice, bob, group)
        remove(eve, by: alice)
        now -= day
        announce(alice, bob)
        XCTAssertEqual(bob.received.count, 11, "A clock set back does not hold the next sending")
    }

    func testSendingAgainNeitherReturnsALeftGroupNorReachesExcludedOrBlockedPeople() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), carol = phone("carol", 3), eve = phone("eve", 4)
        for other in [bob, carol, eve] { meet(alice, other) }
        let group = try create(alice, with: [bob, carol, eve])
        leave(bob, group)
        remove(carol, by: alice)
        alice.blocked = [eve.fingerprint]
        for other in [carol, eve] { other.received.removeAll() }
        bob.systemMessages.removeAll()
        for _ in 0..<10 {
            now += 60
            for other in [bob, carol, eve] { announce(alice, other) }
        }
        XCTAssertNil(bob.held(group))
        XCTAssertTrue(bob.systemMessages.isEmpty)
        XCTAssertNil(carol.held(group))
        XCTAssertTrue(carol.received.isEmpty)
        XCTAssertTrue(eve.received.isEmpty)
    }

    // MARK: Leaving

    func testALeftGroupStaysLeftThroughReconnectionsAndChanges() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        leave(bob, group)
        bob.systemMessages.removeAll()

        meet(alice, bob)
        XCTAssertNil(bob.held(group))
        invite(eve, by: alice)
        XCTAssertNil(bob.held(group))
        bob.restart()
        for _ in 0..<3 { meet(alice, bob) }
        remove(eve, by: alice)
        XCTAssertNil(bob.held(group))
        XCTAssertTrue(bob.systemMessages.isEmpty)
        XCTAssertTrue(bob.unread.isEmpty)
    }

    func testANewInvitationBringsBackALeftGroup() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        let first = try XCTUnwrap(bob.received.last)
        leave(bob, group)
        bob.receive(first, from: alice.myPeerID)
        XCTAssertNil(bob.held(group), "The invitation accepted before leaving does not count again")

        remove(bob, by: alice)
        invite(bob, by: alice)
        assertSameState(alice, bob, group)
        // Back for good: the next changes and sessions apply.
        invite(eve, by: alice)
        bob.restart()
        meet(alice, bob)
        assertSameState(alice, bob, group)
    }

    // MARK: Exclusion

    func testExclusionThenNewInvitation() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2)
        meet(alice, bob)
        let group = try create(alice, with: [bob])
        let old = bob.received
        remove(bob, by: alice)
        XCTAssertNil(bob.held(group))
        XCTAssertEqual(bob.systemMessages.count, 2)

        bob.restart()
        for state in old { bob.receive(state, from: alice.myPeerID) }
        meet(alice, bob)
        XCTAssertNil(bob.held(group), "A late state does not undo the exclusion")

        invite(bob, by: alice)
        assertSameState(alice, bob, group)
        let removal = try XCTUnwrap(bob.received.first { $0.key == Data(count: 32) })
        bob.receive(removal, from: alice.myPeerID)
        assertSameState(alice, bob, group)
    }

    func testAnInvitationLostAfterAnExclusionComesBack() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2)
        meet(alice, bob)
        let group = try create(alice, with: [bob])
        leave(bob, group)
        remove(bob, by: alice)
        alice.losesStates = true
        invite(bob, by: alice)
        XCTAssertNil(bob.held(group))
        alice.losesStates = false
        meet(alice, bob)
        assertSameState(alice, bob, group)
    }

    func testSomeoneExcludedWhileAwayGetsNoKey() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2)
        meet(alice, bob)
        let group = try create(alice, with: [bob])
        part(alice, bob)
        remove(bob, by: alice)
        bob.received.removeAll()
        meet(alice, bob)
        XCTAssertTrue(bob.received.isEmpty)
        XCTAssertNotEqual(bob.groupStore.key(forGroupID: group.groupID), alice.groupStore.key(forGroupID: group.groupID))
    }

    // MARK: Order and repetition

    func testStatesRepeatedAndOutOfOrder() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        alice.losesStates = true
        let group = try create(alice, with: [bob])
        alice.losesStates = false
        for _ in 0..<2 {
            invite(eve, by: alice)
            remove(eve, by: alice)
        }
        let states = bob.received
        XCTAssertEqual(states.count, 4)

        let late = phone("bob", 2)
        for state in [states[3], states[0], states[2], states[3], states[1], states[0]] {
            late.receive(state, from: alice.myPeerID, knownAs: alice)
        }
        assertSameState(alice, late, group)
        XCTAssertEqual(late.groupStore.groups.count, 1)
        XCTAssertEqual(late.systemMessages.count, 1)
    }

    // MARK: Blocks and identities

    func testNothingGoesToOrComesFromABlockedPerson() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        let before = bob.held(group)
        bob.received.removeAll()

        alice.blocked = [bob.fingerprint]
        invite(eve, by: alice)
        meet(alice, bob)
        XCTAssertTrue(bob.received.isEmpty)
        alice.blocked = []
        bob.blocked = [alice.fingerprint]
        meet(alice, bob)
        XCTAssertEqual(bob.received.count, 2, "One in the session both kept, one in the new session")
        XCTAssertEqual(bob.held(group), before)
        bob.blocked = []
        meet(alice, bob)
        assertSameState(alice, bob, group)
    }

    func testABlockedCreatorCannotAddMe() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2)
        meet(alice, bob)
        bob.blocked = [alice.fingerprint]
        let group = try create(alice, with: [bob])
        XCTAssertNil(bob.held(group))
        XCTAssertTrue(bob.systemMessages.isEmpty)
    }

    func testOnlyTheCreatorSendsAndOnlyToTheIdentityInTheRoster() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), carol = phone("carol", 3), stranger = phone("mallory", 9)
        for other in [bob, carol, stranger] { meet(alice, other) }
        _ = try create(alice, with: [bob, carol])
        carol.received.removeAll()
        meet(bob, carol)
        meet(alice, stranger)
        XCTAssertTrue(carol.received.isEmpty)
        XCTAssertTrue(stranger.received.isEmpty)

        bob.received.removeAll()
        alice.replacedSigningKeys[bob.myPeerID] = stranger.mySigningPublicKey()
        meet(alice, bob)
        XCTAssertTrue(bob.received.isEmpty)
    }

    func testAnotherCreatorCannotTakeOverALeftGroup() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), mallory = phone("mallory", 9)
        meet(alice, bob)
        let group = try create(alice, with: [bob])
        leave(bob, group)
        let forged = BitchatGroup(groupID: group.groupID, name: "Lapins", epoch: 99,
                                  members: [mallory.member, bob.member], creatorFingerprint: mallory.fingerprint)
        let payload = try XCTUnwrap(GroupStatePayload.makeSigned(group: forged, key: Data(repeating: 7, count: 32),
                                                                 sign: mallory.signWithNoiseKey)?.encode())
        bob.receive(Phone.State(isInvite: true, payload: payload, peerID: bob.myPeerID), from: mallory.myPeerID, knownAs: mallory)
        XCTAssertNil(bob.held(group))
    }

    func testAChangeThatCannotBeSignedIsUndone() throws {
        let alice = phone("alice", 1), bob = phone("bob", 2), eve = phone("eve", 4)
        meet(alice, bob)
        meet(alice, eve)
        let group = try create(alice, with: [bob])
        let before = alice.held(group), key = alice.groupStore.key(forGroupID: group.groupID)
        alice.cannotSign = true
        XCTAssertFalse(alice.coordinator.inviteMember(nickname: "eve").succeeded)
        XCTAssertFalse(alice.coordinator.removeMember(nickname: "bob").succeeded)
        XCTAssertEqual(alice.held(group), before)
        XCTAssertEqual(alice.groupStore.key(forGroupID: group.groupID), key)
        alice.cannotSign = false
        assertSameState(alice, bob, group)
    }

    // MARK: Memory of departures

    private func departure(_ index: Int, excluded: Bool) -> BitchatGroup {
        BitchatGroup(groupID: Data(String(format: "%016d", index + (excluded ? 1000 : 0)).utf8), name: "g", epoch: 1,
                     members: [], creatorFingerprint: "aa")
    }

    func testDeparturesAreCappedAndKeepMyChoicesFirst() {
        let departures = BrandGroupDepartures()
        departures.left(departure(0, excluded: false))
        for index in 0..<(BrandGroupDepartures.limit + 50) { departures.excluded(from: departure(index, excluded: true), epoch: 2) }
        XCTAssertEqual(departures.all.count, BrandGroupDepartures.limit)
        XCTAssertEqual(departures.all.first?.groupID, departure(0, excluded: false).groupID)
    }

    func testUnreadableDeparturesAreNeverReplacedAndStopUpdates() throws {
        let service = "app.meshmo.tests.groups.\(UUID().uuidString)"
        let keychain = BrandMeshKeychain(service: service)
        defer { keychain.destroy() }
        let item: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: "passmot.group-departures.v1",
        ]
        XCTAssertEqual(SecItemAdd(item.merging([kSecValueData as String: Data("?".utf8)]) { $1 } as CFDictionary, nil), errSecSuccess)

        let alice = phone("alice", 1), bob = phone("bob", 2)
        meet(alice, bob)
        _ = try create(alice, with: [bob])
        let state = try XCTUnwrap(GroupStatePayload.decode(try XCTUnwrap(bob.received.last).payload))
        let departures = BrandGroupDepartures(keychain: keychain)
        XCTAssertFalse(departures.admits(state, isInvite: false))
        XCTAssertTrue(departures.admits(state, isInvite: true))
        departures.left(departure(1, excluded: false))
        XCTAssertThrowsError(try keychain.groupDepartures())

        // Readable again: what was noted meanwhile joins what is stored.
        SecItemDelete(item as CFDictionary)
        try keychain.saveGroupDepartures([BrandGroupDeparture(groupID: departure(2, excluded: false).groupID, creator: "aa", epoch: 1, excluded: false)])
        XCTAssertTrue(departures.admits(state, isInvite: false))
        departures.left(departure(3, excluded: false))
        XCTAssertEqual(try keychain.groupDepartures().count, 3)
    }

    // MARK: Android

    /// A 0x07 state written by Android for the group of tests/group-vectors, 12 epochs later.
    func testAndroidCreatorBringsThisPhoneUpToDate() throws {
        let vectors = AndroidVectors()
        let me = Phone(name: "Zoé 🐇", seed: 0xA2, fingerprint: vectors.member)
        phones.append(me)
        let creator = PeerID(str: String(vectors.creator.prefix(16)))
        me.fingerprints[creator] = vectors.creator
        me.receive(Phone.State(isInvite: true, payload: vectors.invite, peerID: me.myPeerID), from: creator)
        XCTAssertEqual(me.groupStore.groups.map(\.epoch), [3])
        for _ in 0..<2 {
            me.receive(Phone.State(isInvite: false, payload: vectors.returned, peerID: me.myPeerID), from: creator)
        }
        let group = try XCTUnwrap(me.groupStore.groups.first)
        XCTAssertEqual(group.epoch, 15)
        XCTAssertEqual(group.name, "Les Lapins d'Alice")
        XCTAssertEqual(group.members.map(\.nickname), ["Marius", "Zoé 🐇"])
        XCTAssertEqual(me.systemMessages.count, 1)

        me.coordinator.handleGroupMessagePayload(vectors.message, timestamp: now)
        XCTAssertEqual(me.lines[group.peerID]?.map(\.content), ["Rebonjour 🌉"])

        leave(me, group)
        me.receive(Phone.State(isInvite: false, payload: vectors.returned, peerID: me.myPeerID), from: creator)
        XCTAssertTrue(me.groupStore.groups.isEmpty)
    }

    // MARK: Real Bluetooth service

    /// bitchat's own service and Noise handshakes, without the radio: the creator's phone sends one
    /// state per session, and the member's phone receives it as a key update.
    func testEachRealNoiseSessionCarriesTheState() async throws {
        let bobKeychain = MockKeychain()
        let aliceMesh = makeMesh()
        var bobMesh = makeMesh(bobKeychain)
        let inbox = Inbox()
        aliceMesh._test_onOutboundPacket = { packet in
            guard packet.type == MessageType.noiseEncrypted.rawValue else { return }
            bobMesh._test_handlePacket(packet, fromPeerID: aliceMesh.myPeerID)
        }
        let alice = Phone(name: "alice", mesh: aliceMesh)
        phones.append(alice)
        let bob = GroupMember(fingerprint: bobMesh.noiseIdentityFingerprint(), signingKey: bobMesh.noiseSigningPublicKeyData(), nickname: "bob")
        alice.identities[bobMesh.myPeerID] = (bob.fingerprint, bob.signingKey)
        let creator = GroupMember(fingerprint: alice.fingerprint, signingKey: alice.mySigningPublicKey(), nickname: "alice")
        let group = try XCTUnwrap(alice.groupStore.createGroup(named: "Lapins", creator: creator))
        _ = alice.groupStore.rotateKey(groupID: group.groupID, members: [creator, bob])
        alice.coordinator.sync.attach(to: aliceMesh)

        for session in 1...3 {
            // Bob's app restarts each time: Alice still holds the previous session, Bob opens one.
            bobMesh = makeMesh(bobKeychain)
            bobMesh.delegate = inbox
            try handshake(bobMesh, aliceMesh)
            try await waitUntil { inbox.states.count == session }
            for _ in 0..<5 { alice.coordinator.sync.peersUpdated([bobMesh.myPeerID]) }
            try await Task.sleep(nanoseconds: 100_000_000)
            XCTAssertEqual(inbox.states.count, session)
        }
        let state = try XCTUnwrap(GroupStatePayload.decode(try XCTUnwrap(inbox.states.last)))
        XCTAssertEqual(state.asGroup, alice.held(group))
        XCTAssertTrue(state.verifyCreatorSignature())
    }

    /// The packet of the first state never arrives, and the session stays open on both sides.
    func testAPacketLostInARealSessionIsMadeUpFor() async throws {
        let aliceMesh = makeMesh(), bobMesh = makeMesh()
        let inbox = Inbox()
        bobMesh.delegate = inbox
        let radio = LossyRadio()
        aliceMesh._test_onOutboundPacket = { packet in
            guard packet.type == MessageType.noiseEncrypted.rawValue, radio.carries else { return }
            bobMesh._test_handlePacket(packet, fromPeerID: aliceMesh.myPeerID)
        }
        let alice = Phone(name: "alice", mesh: aliceMesh)
        phones.append(alice)
        alice.clock = { [unowned self] in now }
        let bob = GroupMember(fingerprint: bobMesh.noiseIdentityFingerprint(), signingKey: bobMesh.noiseSigningPublicKeyData(), nickname: "bob")
        alice.identities[bobMesh.myPeerID] = (bob.fingerprint, bob.signingKey)
        let creator = GroupMember(fingerprint: alice.fingerprint, signingKey: alice.mySigningPublicKey(), nickname: "alice")
        let group = try XCTUnwrap(alice.groupStore.createGroup(named: "Lapins", creator: creator))
        _ = alice.groupStore.rotateKey(groupID: group.groupID, members: [creator, bob])
        alice.coordinator.sync.attach(to: aliceMesh)

        try handshake(bobMesh, aliceMesh)
        try await waitUntil { radio.lost > 0 }
        try await Task.sleep(nanoseconds: 100_000_000)
        radio.carries = true
        for _ in 0..<120 { alice.coordinator.sync.peersUpdated([bobMesh.myPeerID]) }
        try await Task.sleep(nanoseconds: 100_000_000)
        XCTAssertTrue(inbox.states.isEmpty)
        now += 30
        alice.coordinator.sync.peersUpdated([bobMesh.myPeerID])
        try await waitUntil { inbox.states.count == 1 }
        let state = try XCTUnwrap(GroupStatePayload.decode(try XCTUnwrap(inbox.states.last)))
        XCTAssertEqual(state.asGroup, alice.held(group))
    }

    /// The app itself: its main model follows the sessions of the real mesh service, sends a change
    /// at the next peer list, and still does so once a panic wipe has replaced every key.
    func testTheAppFollowsSessionsAndPeerListsEvenAfterAPanicWipe() async throws {
        let keychain = MockKeychain()
        let identities = SecureIdentityStateManager(keychain)
        let aliceMesh = BLEService(keychain: keychain, idBridge: NostrIdentityBridge(keychain: MockKeychainHelper()),
                                   identityManager: identities, initializeBluetoothManagers: false)
        let chat = ChatViewModel(keychain: keychain, idBridge: NostrIdentityBridge(keychain: MockKeychainHelper()),
                                 identityManager: identities, transport: aliceMesh, panicMediaWipe: {})
        chat.groupStore.wipe()
        defer { chat.groupStore.wipe() }

        for round in 1...2 {
            let bobMesh = makeMesh()
            let inbox = Inbox()
            bobMesh.delegate = inbox
            aliceMesh._test_onOutboundPacket = { packet in
                guard packet.type == MessageType.noiseEncrypted.rawValue else { return }
                bobMesh._test_handlePacket(packet, fromPeerID: aliceMesh.myPeerID)
            }
            let bob = GroupMember(fingerprint: bobMesh.noiseIdentityFingerprint(), signingKey: bobMesh.noiseSigningPublicKeyData(), nickname: "bob")
            identities.upsertCryptographicIdentity(
                fingerprint: bob.fingerprint, noisePublicKey: bobMesh.noiseStaticPublicKeyData(),
                signingPublicKey: bob.signingKey, claimedNickname: "bob"
            )
            aliceMesh._test_seedConnectedPeer(bobMesh.myPeerID, nickname: "bob", noisePublicKey: bobMesh.noiseStaticPublicKeyData())
            let creator = GroupMember(fingerprint: chat.myNoiseFingerprint(), signingKey: chat.mySigningPublicKey(), nickname: "alice")
            let group = try XCTUnwrap(chat.groupStore.createGroup(named: "Lapins", creator: creator))
            _ = chat.groupStore.rotateKey(groupID: group.groupID, members: [creator, bob])

            try handshake(aliceMesh, bobMesh)
            try await waitUntil { inbox.states.count == 1 }

            _ = chat.groupStore.rotateKey(groupID: group.groupID, members: [creator, bob])
            chat.didUpdatePeerList([bobMesh.myPeerID])
            try await waitUntil { inbox.states.count == 2 }

            _ = chat.groupStore.rotateKey(groupID: group.groupID, members: [creator, bob])
            chat.didReceiveTransportEvent(.peerListUpdated([bobMesh.myPeerID]))
            try await waitUntil { inbox.states.count == 3 }

            let state = try XCTUnwrap(GroupStatePayload.decode(try XCTUnwrap(inbox.states.last)))
            XCTAssertEqual(state.asGroup, chat.groupStore.group(withID: group.groupID))
            guard round == 1 else { continue }
            let before = chat.myNoiseFingerprint()
            _ = chat.panicClearAllData(restartServices: false)
            XCTAssertNotEqual(chat.myNoiseFingerprint(), before)
            XCTAssertTrue(chat.groupStore.groups.isEmpty)
        }
    }

    private func makeMesh(_ keychain: MockKeychain = MockKeychain()) -> BLEService {
        BLEService(keychain: keychain, idBridge: NostrIdentityBridge(keychain: MockKeychainHelper()),
                   identityManager: MockIdentityManager(keychain), initializeBluetoothManagers: false)
    }

    private func handshake(_ a: BLEService, _ b: BLEService) throws {
        let first = try a._test_noiseInitiateHandshake(with: b.myPeerID)
        let second = try XCTUnwrap(b._test_noiseProcessHandshakeMessage(from: a.myPeerID, message: first))
        let third = try XCTUnwrap(a._test_noiseProcessHandshakeMessage(from: b.myPeerID, message: second))
        _ = try b._test_noiseProcessHandshakeMessage(from: a.myPeerID, message: third)
    }

    private func waitUntil(_ condition: () -> Bool) async throws {
        for _ in 0..<100 where !condition() { try await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertTrue(condition())
    }
}

private extension CommandResult {
    var succeeded: Bool {
        if case .success = self { return true }
        return false
    }
}

/// Written by Android's own code: MeshmoGroupProtocolTest.kt checks it still writes these bytes.
private struct AndroidVectors {
    let creator = "52fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850"
    let member = "ce09bf69797db85e32328576dd1899c740ccd67e537a114a30d38fa3171109ab"
    /// Epoch 3, the creator and one member.
    let invite = Data(hexString:
        "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200124c6573204c6170696e73206427416c696365030020030a11181f262d343b424950575e656c73"
        + "7a81888f969da4abb2b9c0c7ced5dc040004000000030500920252fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850d04a"
        + "b232742bb4ab3a1368bd4615e4e6d0224ab71a016baf8520a332c9778737064d6172697573ce09bf69797db85e32328576dd1899c740ccd67e537a11"
        + "4a30d38fa3171109aba09aa5f47a6759802ff955f8dc2d2a14a5c99d23be97f864127ff9383455a4f0095a6fc3a920f09f908706002052fe6094743b"
        + "fd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850070040273592723f0e4eb20c34214818586540115aa67b47108531d3b77e452b8bc4"
        + "e2a83712f948811b2f4ccd2a12024e6c82b861b7828a1c7ba136fc5984ee3f3e0e")!
    /// The same group at epoch 15, with another key.
    let returned = Data(hexString:
        "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200124c6573204c6170696e73206427416c6963650300200524436281a0bfdefd1c3b5a7998b7d6f5"
        + "1433527190afceed0c2b4a6988a7c60400040000000f0500920252fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850d04a"
        + "b232742bb4ab3a1368bd4615e4e6d0224ab71a016baf8520a332c9778737064d6172697573ce09bf69797db85e32328576dd1899c740ccd67e537a11"
        + "4a30d38fa3171109aba09aa5f47a6759802ff955f8dc2d2a14a5c99d23be97f864127ff9383455a4f0095a6fc3a920f09f908706002052fe6094743b"
        + "fd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd78500700404b5b58c1b7d528dd70b3c41cf1cb01a1ed2acb115bc1728068ceb6450513c7"
        + "bb6a32cb5794e2950ee702ae5306965826539adc42b7793f2aefc92fcf44f1e305")!
    /// A message of the creator at epoch 15.
    let message = Data(hexString:
        "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200040000000f03000c20d1b4712e77724ad006c3ac0400c2b67173da0dde79baef78902ffb41783f"
        + "0a93af2d9fac85f025bea32cfbf612478b302acc287c257641df8262769d7974dda9cc14c280aa8f0d101c5082ad234f093d37b6285cae41b6f48395"
        + "aa76e690010e85f6b6eb8f637975e3f671d6eb4107003583efa3b1e3313405abe9fcd34b5c85f484ec0deac31ca96474f97d33302867fc2443294fed"
        + "8c6b8bd451e2563546cc6fd7b58bcba023310171d4f77cbd7b2fc446cf3fcc056485fa1697b3c54c7c226532ca6d77436fc4174c59cf3edf4b08")!
}

/// Loses every packet until `carries` is set.
private final class LossyRadio: @unchecked Sendable {
    private let lock = NSLock()
    private var open = false
    private var losses = 0
    var lost: Int { lock.withLock { losses } }

    var carries: Bool {
        get {
            lock.withLock {
                if !open { losses += 1 }
                return open
            }
        }
        set { lock.withLock { open = newValue } }
    }
}

/// Group states a real service received.
private final class Inbox: BitchatDelegate {
    private let lock = NSLock()
    private var payloads: [Data] = []
    var states: [Data] { lock.withLock { payloads } }

    func didReceiveNoisePayload(from peerID: PeerID, type: NoisePayloadType, payload: Data, timestamp: Date) {
        guard type == .groupKeyUpdate else { return }
        lock.withLock { payloads.append(payload) }
    }

    func didReceiveMessage(_ message: BitchatMessage) {}
    func didConnectToPeer(_ peerID: PeerID) {}
    func didDisconnectFromPeer(_ peerID: PeerID) {}
    func didUpdatePeerList(_ peers: [PeerID]) {}
    func didUpdateBluetoothState(_ state: CBManagerState) {}
    func didReceivePublicMessage(from peerID: PeerID, nickname: String, content: String, timestamp: Date, messageID: String?) {}
}

@MainActor
private final class Phone: ChatGroupContext {
    struct State {
        let isInvite: Bool
        let payload: Data
        let peerID: PeerID
        var key: Data? { GroupStatePayload.decode(payload)?.key }
    }

    let nickname: String
    let fingerprint: String
    let myPeerID: PeerID
    private let mesh: BLEService?
    private let signingKey = Curve25519.Signing.PrivateKey()
    private let keychain = MockKeychain()
    private let departuresKeychain = BrandMeshKeychain(service: "app.meshmo.tests.groups.\(UUID().uuidString)")
    private let file = FileManager.default.temporaryDirectory.appendingPathComponent("groups-\(UUID().uuidString).json")

    private(set) var groupStore: GroupStore
    private(set) var coordinator: ChatGroupCoordinator!
    var selectedPrivateChatPeer: PeerID?

    var inRange: [PeerID: Phone] = [:]
    var sessions: Set<PeerID> = []
    var identities: [PeerID: (fingerprint: String, signingKey: Data)] = [:]
    var fingerprints: [PeerID: String] = [:]
    var unverified: Set<PeerID> = []
    var replacedSigningKeys: [PeerID: Data] = [:]
    var blocked: Set<String> = []
    var losesStates = false
    var clock: () -> Date = Date.init {
        didSet { coordinator.sync.clock = clock }
    }
    var cannotSign = false

    var outbox: [State] = []
    private var queued: [State] = []
    var received: [State] = []
    var sessionRequests: [PeerID] = []
    var broadcasts: [Data] = []
    var lines: [PeerID: [BitchatMessage]] = [:]
    var systemMessages: [String] = []
    var unread: Set<PeerID> = []

    init(name: String, seed: UInt8 = 0, fingerprint: String? = nil, mesh: BLEService? = nil) {
        nickname = name
        self.mesh = mesh
        self.fingerprint = fingerprint ?? mesh?.noiseIdentityFingerprint() ?? Data(repeating: seed, count: 32).hexEncodedString()
        myPeerID = PeerID(str: String(self.fingerprint.prefix(16)))
        groupStore = GroupStore(keychain: keychain, fileURL: file)
        start()
    }

    var member: GroupMember { GroupMember(fingerprint: fingerprint, signingKey: mySigningPublicKey(), nickname: nickname) }

    private func start() {
        coordinator = ChatGroupCoordinator(context: self, departures: BrandGroupDepartures(keychain: departuresKeychain))
        coordinator.sync.hasSession = { [unowned self] in sessions.contains($0) }
        coordinator.sync.requestSession = { [unowned self] in sessionRequests.append($0) }
        coordinator.sync.clock = clock
    }

    /// The app is killed and opened again: what is stored stays, sessions and queues go.
    func restart() {
        sessions.removeAll()
        queued.removeAll()
        outbox.removeAll()
        groupStore = GroupStore(keychain: keychain, fileURL: file)
        start()
    }

    func erase() {
        departuresKeychain.destroy()
        try? FileManager.default.removeItem(at: file)
    }

    func held(_ group: BitchatGroup) -> BitchatGroup? { groupStore.group(withID: group.groupID) }

    func receive(_ state: State, from peerID: PeerID, knownAs sender: Phone? = nil) {
        if let sender { fingerprints[peerID] = sender.fingerprint }
        received.append(state)
        if state.isInvite {
            coordinator.handleGroupInvitePayload(from: peerID, payload: state.payload)
        } else {
            coordinator.handleGroupKeyUpdatePayload(from: peerID, payload: state.payload)
        }
    }

    private func send(_ state: State) {
        if losesStates { return }
        if sessions.contains(state.peerID) { outbox.append(state) } else { queued.append(state) }
    }

    /// bitchat keeps what was sent without a session and sends it when one opens.
    func drainQueue(to peerID: PeerID) {
        outbox += queued.filter { $0.peerID == peerID }
        queued.removeAll { $0.peerID == peerID }
    }

    // MARK: ChatGroupContext

    func myNoiseFingerprint() -> String { fingerprint }
    func mySigningPublicKey() -> Data { mesh?.noiseSigningPublicKeyData() ?? signingKey.publicKey.rawRepresentation }
    func signWithNoiseKey(_ data: Data) -> Data? {
        if cannotSign { return nil }
        return mesh?.noiseSignData(data) ?? (try? signingKey.signature(for: data))
    }

    func getPeerIDForNickname(_ nickname: String) -> PeerID? { inRange.first { $0.value.nickname == nickname }?.key }
    func isPeerConnected(_ peerID: PeerID) -> Bool { inRange[peerID] != nil || identities[peerID] != nil }
    func peerNickname(for peerID: PeerID) -> String? { inRange[peerID]?.nickname }
    func meshFingerprint(for peerID: PeerID) -> String? { inRange[peerID]?.fingerprint ?? fingerprints[peerID] }
    func cryptoIdentity(for peerID: PeerID) -> (fingerprint: String, signingKey: Data)? {
        if let identity = identities[peerID] { return identity }
        guard !unverified.contains(peerID), let peer = inRange[peerID] else { return nil }
        return (peer.fingerprint, replacedSigningKeys[peerID] ?? peer.mySigningPublicKey())
    }
    func connectedPeerID(forFingerprint fingerprint: String) -> PeerID? { inRange.first { $0.value.fingerprint == fingerprint }?.key }
    func isFingerprintBlocked(_ fingerprint: String) -> Bool { blocked.contains(fingerprint) }

    func sendGroupInvitePayload(_ payload: Data, to peerID: PeerID) { send(State(isInvite: true, payload: payload, peerID: peerID)) }
    func sendGroupKeyUpdatePayload(_ payload: Data, to peerID: PeerID) {
        if let mesh { return mesh.sendGroupKeyUpdate(payload, to: peerID) }
        send(State(isInvite: false, payload: payload, peerID: peerID))
    }
    func broadcastGroupMessagePayload(_ payload: Data) { broadcasts.append(payload) }

    @discardableResult
    func appendPrivateMessage(_ message: BitchatMessage, to peerID: PeerID) -> Bool {
        guard lines[peerID]?.contains(where: { $0.id == message.id }) != true else { return false }
        lines[peerID, default: []].append(message)
        return true
    }
    func markPrivateChatUnread(_ peerID: PeerID) { unread.insert(peerID) }
    func removePrivateChat(_ peerID: PeerID) {
        lines[peerID] = nil
        unread.remove(peerID)
    }
    func startPrivateChat(with peerID: PeerID) { selectedPrivateChatPeer = peerID }
    func endPrivateChat() { selectedPrivateChatPeer = nil }
    func addSystemMessage(_ content: String) { systemMessages.append(content) }
    func addLocalPrivateSystemMessage(_ content: String, to peerID: PeerID) {}
    func notifyUIChanged() {}
    func notifyPrivateMessage(from senderName: String, message: String, peerID: PeerID) {}
}
