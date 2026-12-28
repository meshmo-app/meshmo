import BitFoundation
import BitLogger
import Combine
import Foundation

/// What Meshmo knows about the way one private message travelled (Android: MeshmoRoutes.kt).
struct BrandRouteRecord: Equatable {
    enum Antenna: Equatable {
        case none
        /// Handed to LXMF, no answer yet.
        case pending
        /// LXMF delivered it, or it arrived by LXMF.
        case delivered
        /// LXMF failed.
        case notUsed
    }

    /// The router handed it to the Bluetooth mesh.
    var bluetooth = false
    var antenna = Antenna.none
}

/// The icon in the footer of one of my messages.
enum BrandRouteLabel: Equatable {
    case deliveredBluetooth, deliveredAntenna, antennaPending

    var key: String {
        switch self {
        case .deliveredBluetooth: return "brand.route.bluetooth"
        case .deliveredAntenna: return "brand.route.antenna"
        case .antennaPending: return "brand.route.antenna_pending"
        }
    }
}

/// Route display rules, identical to Android's MeshmoRouteRules.
enum BrandRouteRules {
    /// `delivered`: the recipient acknowledged the message (delivered or read).
    static func label(delivered: Bool, record: BrandRouteRecord?) -> BrandRouteLabel? {
        guard let record else { return nil }
        if delivered && record.antenna == .delivered { return .deliveredAntenna }
        if delivered && record.bluetooth { return .deliveredBluetooth }
        if !delivered && record.antenna == .pending { return .antennaPending }
        return nil
    }

    /// Stored form of a record worth keeping across restarts, or nil.
    static func encode(_ record: BrandRouteRecord) -> String? {
        if record.antenna == .delivered { return "a" }
        return record.bluetooth ? "b" : nil
    }

    static func decode(_ code: String) -> BrandRouteRecord? {
        switch code {
        case "a": return BrandRouteRecord(antenna: .delivered)
        case "b": return BrandRouteRecord(bluetooth: true)
        default: return nil
        }
    }

    static func acknowledged(_ status: DeliveryStatus?) -> Bool {
        switch status {
        case .delivered, .read: return true
        default: return false
        }
    }
}

/// Delivery route per private message id, for the footer of my messages and the header.
/// Delivered routes are kept in the Keychain, with the other LXMF items, so the panic wipe
/// removes them; BitChat's message storage is not touched.
@MainActor
final class BrandRoutes: ObservableObject {
    static let shared = BrandRoutes()
    static let capacity = 400

    @Published private(set) var records: [String: BrandRouteRecord] = [:]
    /// Conversations whose latest exchange went by antenna, for the header subtitle.
    @Published private(set) var antennaPeers: Set<PeerID> = []

    private var order: [String] = []
    private var store: BrandMeshKeychain?
    /// False until the stored routes have been read: nothing is saved over a Keychain item
    /// that could not be read.
    private var storedRoutesLoaded = false

    init() {}

    /// Loads the stored routes once; later changes are written through.
    func attach(_ keychain: BrandMeshKeychain) {
        guard store == nil else { return }
        store = keychain
        loadStoredRoutes()
    }

    /// Adds the stored routes to the ones in memory, as the oldest. After a Keychain read
    /// error the stored item stays as it is and the next change reads it again.
    private func loadStoredRoutes() {
        guard let store, !storedRoutesLoaded else { return }
        let stored: [String: String]
        do {
            stored = try store.routes()
        } catch {
            SecureLogger.error("Delivery routes not read: \(error)", category: .session)
            return
        }
        var restored: [String] = []
        for (id, code) in stored {
            guard let record = BrandRouteRules.decode(code), records[id] == nil else { continue }
            records[id] = record
            restored.append(id)
        }
        order.insert(contentsOf: restored, at: 0)
        trim()
        storedRoutesLoaded = true
    }

    /// Whether the latest exchange with this conversation went by antenna, whichever of its
    /// peer IDs (Noise key or nearby short ID) the caller holds.
    func wentByAntenna(_ peer: PeerID) -> Bool {
        antennaPeers.contains { $0.toShort() == peer.toShort() }
    }

    func routed(_ id: String, bluetooth: Bool, peer: PeerID) {
        if bluetooth { antennaPeers = antennaPeers.filter { $0.toShort() != peer.toShort() } }
        change(id) { $0.bluetooth = $0.bluetooth || bluetooth }
    }

    func antennaQueued(_ id: String) {
        change(id) { if $0.antenna != .delivered { $0.antenna = .pending } }
    }

    func antennaResult(_ id: String, delivered: Bool, peer: PeerID) {
        if delivered { antennaPeers.insert(peer) }
        change(id) { $0.antenna = delivered ? .delivered : .notUsed }
    }

    func receivedByAntenna(_ id: String, peer: PeerID) {
        antennaPeers.insert(peer)
        change(id) { $0.antenna = .delivered }
    }

    /// Panic wipe: the stored routes go with the Keychain items.
    func forget() {
        records.removeAll()
        order.removeAll()
        antennaPeers.removeAll()
        store = nil
        storedRoutesLoaded = false
    }

    private func change(_ id: String, _ update: (inout BrandRouteRecord) -> Void) {
        var record = records[id] ?? BrandRouteRecord()
        let before = BrandRouteRules.encode(record)
        update(&record)
        records[id] = record
        order.removeAll { $0 == id }
        order.append(id)
        let trimmed = trim()
        if BrandRouteRules.encode(record) != before || trimmed { persist() }
    }

    @discardableResult
    private func trim() -> Bool {
        guard order.count > Self.capacity else { return false }
        for id in order.prefix(order.count - Self.capacity) { records.removeValue(forKey: id) }
        order.removeFirst(order.count - Self.capacity)
        return true
    }

    private func persist() {
        loadStoredRoutes()
        guard let store, storedRoutesLoaded else { return }
        do {
            try store.saveRoutes(records.compactMapValues(BrandRouteRules.encode))
        } catch {
            SecureLogger.error("Delivery routes not saved: \(error)", category: .session)
        }
    }
}
