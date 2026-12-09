import CoreBluetooth
import Foundation

/// Display rules of the antenna screens, identical to Android's MeshmoAntennaRules.
enum BrandAntennaRules {
    private static let namePrefix = "RNode"
    /// At or above this signal strength the radio is within arm's reach.
    static let nearRSSI = -65
    /// How long "searching" is shown before the antenna counts as out of range.
    static let searchGrace: TimeInterval = 45
    static let guideURL = URL(string: "https://meshmo.app/antennes/")!

    enum Proximity: Equatable { case near, far }
    enum LinkState: Equatable { case linked, searching, outOfRange, bluetoothUnavailable }

    /// True for an advertisement that can be an RNode: its UART service or its name.
    static func isAntenna(name: String?, services: [CBUUID]) -> Bool {
        services.contains(BrandRNodeLink.service) || name?.hasPrefix(namePrefix) == true
    }

    /// 127 dBm means the system had no reading.
    static func proximity(rssi: Int) -> Proximity {
        rssi >= nearRSSI && rssi != 127 ? .near : .far
    }

    /// The name to show for a found or linked antenna; never blank.
    static func displayName(_ name: String?, identifier: UUID) -> String {
        if let name = name?.trimmingCharacters(in: .whitespaces), !name.isEmpty { return name }
        return namePrefix + " " + identifier.uuidString.replacingOccurrences(of: "-", with: "").suffix(4)
    }

    /// State line of the linked antenna. `searching` is how long the radio has been neither
    /// online nor unavailable.
    static func linkState(radio: String, bluetooth: CBManagerState?, searching: TimeInterval) -> LinkState {
        if radio == "online" { return .linked }
        if let bluetooth, bluetooth != .poweredOn, bluetooth != .unknown, bluetooth != .resetting {
            return .bluetoothUnavailable
        }
        return searching < searchGrace ? .searching : .outOfRange
    }

    /// What keeps the phone from looking for an antenna, mapped to the diagnostic strings.
    static func blocker(_ state: CBManagerState?) -> BrandRadioState? {
        switch state {
        case .unsupported: return .unavailable
        case .unauthorized: return .denied
        case .poweredOff: return .off
        default: return nil
        }
    }
}
