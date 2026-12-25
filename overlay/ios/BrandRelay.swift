import BitFoundation
import BitLogger
import Foundation

/// Wire format v1 of antenna sharing (docs/ANTENNA-RELAY.md), identical on Android, which also
/// carries the "scanned you" notice of BrandScan.swift. A Noise payload type unknown to BitChat
/// clients, which drop it: [0xFB][version][kind][packet].
enum BrandRelayCodec {
    static let type: UInt8 = 0xFB
    static let version: UInt8 = 0x01
    /// Reticulum's network MTU: one packet per Noise message.
    static let maxPacket = 500

    enum Kind: UInt8, Equatable {
        /// "My antenna is on line and lent": no packet.
        case offer = 0x01
        /// A Reticulum packet from a neighbor to the antenna phone.
        case toAntenna = 0x02
        /// A Reticulum packet from the antenna phone to a neighbor.
        case fromAntenna = 0x03
        /// "I just scanned your code" (BrandScan.swift): no packet, and no part in verification.
        case scanned = 0x04

        /// The name Python uses for the direction (brand_lxmf.py, tunnel_in and tunnel_out).
        var direction: String? {
            switch self {
            case .offer, .scanned: return nil
            case .toAntenna: return "to_antenna"
            case .fromAntenna: return "from_antenna"
            }
        }

        init?(direction: String) {
            switch direction {
            case "to_antenna": self = .toAntenna
            case "from_antenna": self = .fromAntenna
            default: return nil
            }
        }
    }

    static func encode(_ kind: Kind, packet: Data = Data()) -> Data? {
        switch kind {
        case .offer, .scanned: guard packet.isEmpty else { return nil }
        case .toAntenna, .fromAntenna: guard (1...maxPacket).contains(packet.count) else { return nil }
        }
        return Data([type, version, kind.rawValue]) + packet
    }

    /// Nil for another version, an unknown kind, or a packet of the wrong size.
    static func decode(_ plaintext: Data) -> (kind: Kind, packet: Data)? {
        let bytes = [UInt8](plaintext)
        guard bytes.count >= 3, bytes[0] == type, bytes[1] == version, let kind = Kind(rawValue: bytes[2]) else {
            return nil
        }
        let packet = Data(bytes[3...])
        guard encode(kind, packet: packet) != nil else { return nil }
        return (kind, packet)
    }
}

/// Which nearby antenna to use, kept apart from Bluetooth for the tests.
enum BrandRelayRules {
    /// An antenna phone repeats its offer this often...
    static let offerInterval: TimeInterval = 10
    /// ...and is forgotten when none came for this long.
    static let offerLifetime: TimeInterval = 35
    /// Antenna phones further away on the Bluetooth mesh are ignored.
    static let maxHops = 3
    /// The antenna phone asks for a Noise session at most this often per neighbor.
    static let handshakeInterval: TimeInterval = 60

    struct Offer: Equatable {
        let peerID: PeerID
        /// Bluetooth relays between us and the antenna phone, 0 when it is in direct range.
        let hops: Int
        let seen: Date
    }

    /// Relays crossed by a packet that left with `initialTTL` and arrived with `ttl`.
    static func hops(ttl: UInt8, initialTTL: UInt8) -> Int {
        max(0, Int(initialTTL) - Int(ttl))
    }

    /// The closest fresh offer. The one in use is kept while it is as close as the others,
    /// so that two antenna phones in range do not take turns.
    static func best(_ offers: [Offer], current: PeerID?, now: Date) -> Offer? {
        let fresh = offers.filter { now.timeIntervalSince($0.seen) <= offerLifetime && $0.hops <= maxHops }
        guard let closest = fresh.min(by: { ($0.hops, -$0.seen.timeIntervalSince1970) < ($1.hops, -$1.seen.timeIntervalSince1970) }) else {
            return nil
        }
        if let kept = fresh.first(where: { $0.peerID == current }), kept.hops <= closest.hops { return kept }
        return closest
    }

    /// Phones between us and the antenna, the antenna phone included: what the screens say.
    static func phonesAway(hops: Int) -> Int {
        hops + 1
    }
}

/// Only runtime success or a full reset ends the outage. Expiring an offer cancels its ticket.
struct BrandRelayAttempts {
    struct Ticket: Equatable {
        let peer: PeerID
        let first: Bool
        let id = UUID()
    }

    static let delaySeconds = 10
    private var attempted = Set<PeerID>()
    private var current: Ticket?

    mutating func select(_ peer: PeerID, manual: Bool = false) -> Ticket? {
        guard manual || !attempted.contains(peer) else { return nil }
        if manual { attempted.insert(peer) }
        current = Ticket(peer: peer, first: !manual)
        return current
    }

    func valid(_ ticket: Ticket, target: PeerID?) -> Bool {
        current == ticket && ticket.peer == target
    }

    mutating func failed(_ ticket: Ticket) -> Ticket? {
        guard current == ticket, ticket.first else { return nil }
        attempted.insert(ticket.peer)
        current = Ticket(peer: ticket.peer, first: false)
        return current
    }

    mutating func cancel() { current = nil }
}

/// Antenna sharing over the BitChat Bluetooth mesh (docs/ANTENNA-RELAY.md).
///
/// With its antenna on line and sharing on, a phone offers it to the Meshmo phones it has a
/// Noise session with. A phone without an antenna on line picks the closest offer, starts
/// Reticulum if needed, and its Reticulum packets travel inside the Noise session to the
/// antenna phone, whose Reticulum sends them on the radio. Nothing is readable on the way:
/// private messages stay end-to-end encrypted by LXMF.
@MainActor
final class BrandRelay: ObservableObject {
    static let shared = BrandRelay()

    /// The antenna phone we use, nil when none is near or our own antenna is on line.
    struct Nearby: Equatable {
        let peerID: PeerID
        let hops: Int
        var phonesAway: Int { BrandRelayRules.phonesAway(hops: hops) }
    }

    @Published private(set) var nearby: Nearby?
    /// Lend our antenna to the Meshmo phones around. On by default.
    @Published var sharing: Bool {
        didSet {
            UserDefaults.standard.set(sharing, forKey: Self.sharingKey)
            update()
        }
    }

    private static let sharingKey = "meshmo.antenna.share"
    private weak var mesh: BLEService?
    private var offers: [PeerID: BrandRelayRules.Offer] = [:]
    private var handshakesAsked: [PeerID: Date] = [:]
    private var timer: Timer?
    /// What Python was last told, re-sent when it (re)starts.
    private var lending = false
    private var uplink: PeerID?
    private var attempts = BrandRelayAttempts()
    private var retry: Task<Void, Never>?

    private init() {
        sharing = UserDefaults.standard.object(forKey: Self.sharingKey) as? Bool ?? true
    }

    /// Starts with the runtime services, on the Bluetooth service.
    func start(mesh: BLEService) {
        self.mesh = mesh
        guard timer == nil else { return }
        timer = Timer.scheduledTimer(withTimeInterval: BrandRelayRules.offerInterval, repeats: true) { _ in
            MainActor.assumeIsolated { BrandRelay.shared.tick() }
        }
    }

    // MARK: Received over Bluetooth

    /// Called by BLENoisePacketHandler on decrypted plaintext, before NoisePayloadType decoding.
    nonisolated static func isRelay(_ plaintext: Data) -> Bool {
        plaintext.first == BrandRelayCodec.type
    }

    /// A decrypted relay payload from `peerID`; `ttl` is what was left of its BitChat TTL.
    nonisolated static func received(_ plaintext: Data, from peerID: PeerID, ttl: UInt8) {
        guard let (kind, packet) = BrandRelayCodec.decode(plaintext) else { return }
        let hops = BrandRelayRules.hops(ttl: ttl, initialTTL: TransportConfig.messageTTLDefault)
        DispatchQueue.main.async {
            MainActor.assumeIsolated { shared.handle(kind, packet: packet, from: peerID.toShort(), hops: hops) }
        }
    }

    private func handle(_ kind: BrandRelayCodec.Kind, packet: Data, from peerID: PeerID, hops: Int) {
        let mesh = BrandMesh.shared
        guard !mesh.wiped, !isBlocked(peerID) else { return }
        switch kind {
        case .offer:
            offers[peerID] = .init(peerID: peerID, hops: hops, seen: Date())
            choose()
        case .toAntenna:
            guard lending else { return }
            tunnelIn(kind, peerID: peerID, packet: packet)
        case .fromAntenna:
            guard uplink == peerID else { return }
            tunnelIn(kind, peerID: peerID, packet: packet)
        case .scanned:
            BrandScanSignal.shared.received(from: peerID)
        }
    }

    private func tunnelIn(_ kind: BrandRelayCodec.Kind, peerID: PeerID, packet: Data) {
        guard let direction = kind.direction else { return }
        BrandPythonRuntime.shared.send(["cmd": "tunnel_in", "kind": direction, "peer": peerID.id,
                                        "data": packet.hexEncodedString()])
    }

    // MARK: Sent over Bluetooth

    /// A Reticulum packet Python wants carried to `peer` (BrandMesh "tunnel_out" event).
    func send(direction: String, peer: String, packet: Data) {
        guard let kind = BrandRelayCodec.Kind(direction: direction),
              let plaintext = BrandRelayCodec.encode(kind, packet: packet) else { return }
        sendNoise(plaintext, to: PeerID(str: peer))
    }

    /// Tells `peerID` we scanned its code; false while no Noise session is open with it.
    func sendScanned(to peerID: PeerID) -> Bool {
        guard !BrandMesh.shared.wiped, !isBlocked(peerID), let notice = BrandRelayCodec.encode(.scanned) else { return false }
        return sendNoise(notice, to: peerID)
    }

    @discardableResult
    private func sendNoise(_ plaintext: Data, to peerID: PeerID) -> Bool {
        guard let mesh, let session = mesh.brandNoiseSession(for: peerID) else { return false }
        mesh.brandSendNoisePlaintext(plaintext, to: peerID, sessionGeneration: session.generation)
        return true
    }

    // MARK: State

    /// Called by BrandMesh when Python is ready: it knows nothing of the previous state.
    func runtimeReady() {
        cancelRetry()
        attempts = BrandRelayAttempts()
        BrandPythonRuntime.shared.send(["cmd": "share", "enabled": lending])
        BrandPythonRuntime.shared.send(["cmd": "uplink", "peer": uplink?.id ?? NSNull()])
    }

    /// Our own antenna went on or off line, or sharing changed.
    func update() {
        let mesh = BrandMesh.shared
        let lend = sharing && mesh.isRadioOnline && !mesh.wiped
        if lend != lending {
            lending = lend
            BrandPythonRuntime.shared.send(["cmd": "share", "enabled": lend])
            if lend { offerToAll() }
        }
        choose()
    }

    /// Panic wipe: forget everything, lend nothing, use nothing.
    func wipe() {
        cancelRetry()
        attempts = BrandRelayAttempts()
        offers.removeAll()
        handshakesAsked.removeAll()
        lending = false
        uplink = nil
        nearby = nil
        timer?.invalidate()
        timer = nil
    }

    private func tick() {
        guard !BrandMesh.shared.wiped else { return }
        update()
        if lending { offerToAll() }
        let now = Date()
        offers = offers.filter { now.timeIntervalSince($0.value.seen) <= BrandRelayRules.offerLifetime }
        choose()
    }

    /// Offers our antenna to every peer with a Noise session, and asks peers in direct range
    /// without one for a session.
    private func offerToAll() {
        guard let mesh, let offer = BrandRelayCodec.encode(.offer) else { return }
        let now = Date()
        // Relayed peers too: the offer crosses Bluetooth relays (BrandRelayRules.maxHops).
        for peerID in mesh.brandReachablePeers() where !isBlocked(peerID) {
            if let session = mesh.brandNoiseSession(for: peerID) {
                mesh.brandSendNoisePlaintext(offer, to: peerID, sessionGeneration: session.generation)
            } else if mesh.isPeerConnected(peerID),
                      now.timeIntervalSince(handshakesAsked[peerID] ?? .distantPast) >= BrandRelayRules.handshakeInterval {
                handshakesAsked[peerID] = now
                mesh.triggerHandshake(with: peerID)
            }
        }
    }

    func cancelRetry() {
        retry?.cancel()
        retry = nil
        attempts.cancel()
    }

    private func target() -> PeerID? {
        let mesh = BrandMesh.shared
        guard !mesh.wiped, !mesh.isRadioOnline, let uplink, !isBlocked(uplink),
              BrandRelayRules.best(Array(offers.values), current: uplink, now: Date())?.peerID == uplink
        else { return nil }
        return uplink
    }

    func retryManually(_ peer: PeerID) {
        guard target() == peer, BrandMesh.shared.canRetryRelay else { return }
        cancelRetry()
        if let ticket = attempts.select(peer, manual: true) { start(ticket) }
    }

    private func start(_ ticket: BrandRelayAttempts.Ticket) {
        let mesh = BrandMesh.shared
        guard attempts.valid(ticket, target: target()), mesh.status == .stopped || mesh.canRetryRelay else { return }
        mesh.startForRelay()
        guard mesh.canRetryRelay, let next = attempts.failed(ticket) else { return }
        retry = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(BrandRelayAttempts.delaySeconds)) }
            catch { return }
            self?.start(next)
        }
    }

    /// Picks the antenna phone to use, if any, and tells Python.
    private func choose() {
        let mesh = BrandMesh.shared
        let best: BrandRelayRules.Offer? = mesh.isRadioOnline || mesh.wiped ? nil
            : BrandRelayRules.best(Array(offers.values), current: uplink, now: Date())
        let chosen = best.map { Nearby(peerID: $0.peerID, hops: $0.hops) }
        if chosen != nearby { nearby = chosen }
        guard best?.peerID != uplink else { return }
        cancelRetry()
        uplink = best?.peerID
        if let peer = uplink, mesh.status == .stopped || mesh.canRetryRelay {
            // Reticulum starts the first time a nearby antenna is found; runtimeReady() then
            // hands it the antenna phone.
            if target() == peer, let ticket = attempts.select(peer) { start(ticket) }
            return
        }
        BrandPythonRuntime.shared.send(["cmd": "uplink", "peer": uplink?.id ?? NSNull()])
        SecureLogger.info("Antenna sharing: \(uplink == nil ? "no nearby antenna" : "using a nearby antenna")", category: .session)
    }

    #if DEBUG
    /// Demo mode (BrandDemo.swift): a nearby antenna `hops` Bluetooth relays away.
    func showDemo(hops: Int) {
        nearby = Nearby(peerID: PeerID(str: "d3e0d3e0d3e0d3e0"), hops: hops)
    }
    #endif

    private func isBlocked(_ peerID: PeerID) -> Bool {
        BrandMesh.shared.chatViewModel?.unifiedPeerService.isBlocked(peerID) ?? false
    }
}

/// What the screens say about the nearby antenna we use.
enum BrandRelayText {
    /// "close by" in direct range, else how many phones away.
    static func distance(_ nearby: BrandRelay.Nearby) -> String {
        nearby.hops == 0
            ? String(localized: "brand.far_room.distance_direct", table: "Brand")
            : String.brandFormat("brand.far_room.distance_away", nearby.phonesAway)
    }
}
