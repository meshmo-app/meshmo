import BitFoundation
import BitLogger
import Foundation

/// Brings the members of my groups back to the current state when they return. bitchat iOS only
/// sends a state to the members connected at the time of a change, so someone away meanwhile kept
/// an old key and read nothing more.
///
/// Only the creator can do it, their signature being the one members accept. The state travels as
/// the existing key update, inside the Noise session: nothing new on the wire, and an update never
/// brings back someone who left (BrandGroupDepartures). Messages are never sent again.
///
/// Members do not acknowledge a state, and one can be lost while the session stays open. The same
/// state is therefore sent up to 3 times per session, at the member's announces: no timer runs.
@MainActor
final class BrandGroupSync {
    /// A peer whose handshakes fail is asked again at this pace, not at every announce.
    static let sessionRequestInterval: TimeInterval = 30
    /// Waits before the second and the third sending of a state in the same session.
    static let resendDelays: [TimeInterval] = [30, 60]

    var hasSession: (PeerID) -> Bool = { _ in false }
    var requestSession: (PeerID) -> Void = { _ in }
    var clock: () -> Date = Date.init

    private unowned let context: any ChatGroupContext
    private struct Sending {
        let epoch: UInt32
        var count: Int
        var last: Date
    }

    /// What each peer was sent in their current session, by group.
    private var sent: [PeerID: [Data: Sending]] = [:]
    private var sessionRequests: [PeerID: Date] = [:]

    init(context: any ChatGroupContext) {
        self.context = context
    }

    /// Follows the Noise sessions of `transport`. Called again once a panic wipe has replaced its
    /// Noise service, which drops the observers.
    func attach(to transport: any Transport) {
        sent.removeAll()
        sessionRequests.removeAll()
        hasSession = { [weak transport] peerID in
            guard case .established? = transport?.getNoiseSessionState(for: peerID) else { return false }
            return true
        }
        requestSession = { [weak transport] peerID in
            guard case .none? = transport?.getNoiseSessionState(for: peerID) else { return }
            transport?.triggerHandshake(with: peerID)
        }
        transport.addPeerAuthenticatedObserver { [weak self] peerID, _ in
            DispatchQueue.main.async { self?.peerAuthenticated(peerID) }
        }
    }

    /// A new session: what the previous one carried may have been lost with it.
    func peerAuthenticated(_ peerID: PeerID) {
        let peerID = peerID.toShort()
        sent[peerID] = nil
        sessionRequests[peerID] = nil
        refresh(peerID)
    }

    /// After each verified announce, which may arrive after the session and carries the signing
    /// key the roster is checked against.
    func peersUpdated(_ peerIDs: [PeerID]) {
        guard context.groupStore.groups.contains(where: isMine) else { return }
        for peerID in peerIDs { refresh(peerID.toShort()) }
    }

    /// The coordinator just sent the state of `group`. Without a session it is only queued, and
    /// goes unrecorded so that the session gets asked for and the state sent again.
    func stateSent(_ group: BitchatGroup, to peerID: PeerID) {
        let peerID = peerID.toShort()
        guard hasSession(peerID) else { return }
        let earlier = sent[peerID]?[group.groupID].flatMap { $0.epoch == group.epoch ? $0.count : nil } ?? 0
        sent[peerID, default: [:]][group.groupID] = Sending(epoch: group.epoch, count: earlier + 1, last: clock())
    }

    private func isDue(_ group: BitchatGroup, to peerID: PeerID) -> Bool {
        guard let sending = sent[peerID]?[group.groupID], sending.epoch == group.epoch else { return true }
        guard sending.count <= Self.resendDelays.count else { return false }
        // A clock set back must not hold the state until it catches up.
        let elapsed = clock().timeIntervalSince(sending.last)
        return elapsed < 0 || elapsed >= Self.resendDelays[sending.count - 1]
    }

    private func isMine(_ group: BitchatGroup) -> Bool {
        group.creatorFingerprint == context.myNoiseFingerprint()
            && group.creator?.signingKey == context.mySigningPublicKey()
    }

    private func refresh(_ peerID: PeerID) {
        guard context.isPeerConnected(peerID) else { return }
        let due = context.groupStore.groups.filter { isMine($0) && isDue($0, to: peerID) }
        guard !due.isEmpty,
              let identity = context.cryptoIdentity(for: peerID),
              identity.fingerprint != context.myNoiseFingerprint(),
              !context.isFingerprintBlocked(identity.fingerprint) else { return }
        let owed = due.filter { group in
            group.members.contains { $0.fingerprint == identity.fingerprint && $0.signingKey == identity.signingKey }
        }
        guard !owed.isEmpty else { return }
        guard hasSession(peerID) else {
            let now = clock()
            if let last = sessionRequests[peerID], now.timeIntervalSince(last) < Self.sessionRequestInterval { return }
            sessionRequests[peerID] = now
            requestSession(peerID)
            return
        }
        for group in owed {
            guard let key = context.groupStore.key(forGroupID: group.groupID),
                  let payload = GroupStatePayload.makeSigned(group: group, key: key, sign: { [context] in
                      context.signWithNoiseKey($0)
                  })?.encode() else {
                SecureLogger.error("Group state not signed for a returning member", category: .security)
                continue
            }
            context.sendGroupKeyUpdatePayload(payload, to: peerID)
            stateSent(group, to: peerID)
        }
    }
}

/// A group I left or was excluded from.
struct BrandGroupDeparture: Codable, Equatable {
    let groupID: Data
    /// Noise fingerprint of the creator, the only one who can bring the group back.
    let creator: String
    /// Epoch at the departure: an equal or older state is a late one.
    var epoch: UInt32
    /// Excluded by the creator, as opposed to left by choice.
    var excluded: Bool
}

/// The groups I am no longer in. The creator is not told when I leave and keeps sending me the
/// group: without this memory, the next state brought it back as if I had just been invited.
/// Kept in the Keychain with the other Meshmo items; the panic wipe removes it.
@MainActor
final class BrandGroupDepartures {
    static let shared = BrandGroupDepartures(keychain: BrandMeshKeychain())
    static let limit = 200

    private(set) var all: [BrandGroupDeparture] = []
    private let keychain: BrandMeshKeychain?
    /// False until the stored item has been read: nothing is saved over an item that could not be.
    private var loaded = false

    /// Without a Keychain, the memory lasts as long as the object.
    init(keychain: BrandMeshKeychain? = nil) {
        self.keychain = keychain
        load()
    }

    /// Whether a verified state may bring back `state.groupID`, a group I do not hold.
    /// - After leaving: only a newer invitation.
    /// - After an exclusion: any newer state, which only exists because the creator put me back.
    /// - If the memory cannot be read: only an invitation, as I may have left that group.
    func admits(_ state: GroupStatePayload, isInvite: Bool) -> Bool {
        load()
        guard let departure = all.first(where: { $0.groupID == state.groupID }) else { return loaded || isInvite }
        guard departure.creator == state.creatorFingerprint, state.epoch > departure.epoch else { return false }
        return departure.excluded || isInvite
    }

    func left(_ group: BitchatGroup) {
        note(BrandGroupDeparture(groupID: group.groupID, creator: group.creatorFingerprint, epoch: group.epoch, excluded: false))
    }

    func excluded(from group: BitchatGroup, epoch: UInt32) {
        note(BrandGroupDeparture(groupID: group.groupID, creator: group.creatorFingerprint, epoch: epoch, excluded: true))
    }

    /// The creator removed me from a group I no longer hold: a later state is then a new admission.
    /// Groups never held are ignored, anyone being able to make them up.
    func excluded(by state: GroupStatePayload) {
        load()
        guard var departure = all.first(where: { $0.groupID == state.groupID }),
              departure.creator == state.creatorFingerprint, state.epoch > departure.epoch else { return }
        departure.epoch = state.epoch
        departure.excluded = true
        note(departure)
    }

    /// I am in the group again.
    func returned(to groupID: Data) {
        load()
        guard all.contains(where: { $0.groupID == groupID }) else { return }
        replace(all.filter { $0.groupID != groupID })
    }

    /// Panic wipe: the stored item goes with the rest of the Keychain.
    func forget() {
        all = []
    }

    private func note(_ departure: BrandGroupDeparture) {
        load()
        replace(Self.trimmed(all.filter { $0.groupID != departure.groupID } + [departure]))
    }

    /// Exclusions go first: they are the creator's doing, and must not push out a choice of mine.
    private static func trimmed(_ departures: [BrandGroupDeparture]) -> [BrandGroupDeparture] {
        var kept = departures
        while kept.count > limit {
            kept.remove(at: kept.dropLast().firstIndex(where: \.excluded) ?? 0)
        }
        return kept
    }

    private func load() {
        guard !loaded else { return }
        guard let keychain else {
            loaded = true
            return
        }
        do {
            let stored = try keychain.groupDepartures()
            let recent = Set(all.map(\.groupID))
            all = Self.trimmed(stored.filter { !recent.contains($0.groupID) } + all)
            loaded = true
        } catch {
            SecureLogger.error("Left groups not read: \(error)", category: .session)
        }
    }

    private func replace(_ next: [BrandGroupDeparture]) {
        all = next
        guard let keychain, loaded else { return }
        do {
            try keychain.saveGroupDepartures(next)
        } catch {
            SecureLogger.error("Left groups not saved: \(error)", category: .session)
        }
    }
}
