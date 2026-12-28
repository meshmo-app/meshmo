import BitFoundation
import Foundation

/// Whether people learn that I read their messages. It goes both ways: when it is off, I no longer
/// see that they read mine either. "Delivered" stays in both cases.
final class BrandReadReceipts: @unchecked Sendable {
    static let shared = BrandReadReceipts()
    static let key = "meshmo.readReceipts"
    static let capacity = 5000
    private static let withheldKey = "meshmo.readReceipts.withheld"

    private let defaults: UserDefaults
    private let lock = NSLock()
    /// Messages read while receipts were off, oldest first. Nobody learns of them later, even once
    /// receipts are back on.
    private var order: [String]
    private var withheld: Set<String>

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        order = defaults.stringArray(forKey: Self.withheldKey) ?? []
        withheld = Set(order)
    }

    var isOn: Bool { defaults.object(forKey: Self.key) as? Bool ?? true }

    /// True when the receipt of this message must not leave, now or later.
    func withhold(_ messageID: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if withheld.contains(messageID) { return true }
        guard !isOn else { return false }
        withheld.insert(messageID)
        order.append(messageID)
        if order.count > Self.capacity {
            let dropped = order.prefix(order.count - Self.capacity)
            withheld.subtract(dropped)
            order.removeFirst(dropped.count)
        }
        defaults.set(order, forKey: Self.withheldKey)
        return true
    }

    /// Panic wipe: the message IDs go, the choice stays.
    func forget() {
        lock.lock()
        defer { lock.unlock() }
        order = []
        withheld = []
        defaults.removeObject(forKey: Self.withheldKey)
    }

    /// The status to show for one of my messages.
    static func shown(_ status: DeliveryStatus, receiptsOn: Bool) -> DeliveryStatus {
        guard !receiptsOn, case .read(let reader, let date) = status else { return status }
        return .delivered(to: reader, at: date)
    }
}
