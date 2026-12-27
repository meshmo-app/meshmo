import CoreBluetooth
import Foundation

/// Display rules of the antenna screens, identical to Android's MeshmoAntennaRules.
enum BrandAntennaRules {
    enum AddressState { case preparing, ready }

    /// The restart notice replaces the progress bar after a startup failure.
    static func addressState(_ status: BrandMesh.Status) -> AddressState? {
        switch status {
        case .stopped, .starting, .preparing: return .preparing
        case .running: return .ready
        case .failed: return nil
        }
    }

    private static let namePrefix = "RNode"
    /// At or above this signal strength the radio is within arm's reach.
    static let nearRSSI = -65
    /// How long "searching" is shown before the antenna counts as out of range.
    static let searchGrace: TimeInterval = 45
    static let guideURL = BrandSite.url(BrandSite.antennasPath)
    /// Where an antenna is ordered: the hardware part of the guide until the site has a shop page.
    static let orderURL = BrandSite.url(BrandSite.antennasPath + "#materiel")
    /// Community map of Reticulum interfaces (rmap.world), LoRa antennas included.
    static let mapURL = URL(string: "https://rmap.world/")!
    /// The radio state brand_rnode.py reports once the antenna has confirmed its settings.
    static let onlineState = "online"

    enum Proximity: Equatable { case near, far }
    enum LinkState: Equatable { case linked, searching, outOfRange, bluetoothUnavailable }

    /// True for an advertisement that can be an RNode: its name, or its UART service while the
    /// name is still unknown. Sensors such as Ruuvi tags advertise the same service.
    static func isAntenna(name: String?, services: [CBUUID]) -> Bool {
        name?.trimmingCharacters(in: .whitespaces).hasPrefix(namePrefix) == true
            || (services.contains(BrandRNodeLink.service) && !isOtherDevice(name: name))
    }

    /// True once a device has given a name that is not an RNode's.
    static func isOtherDevice(name: String?) -> Bool {
        guard let name = name?.trimmingCharacters(in: .whitespaces), !name.isEmpty else { return false }
        return !name.hasPrefix(namePrefix)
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
        if radio == onlineState { return .linked }
        if let bluetooth, bluetooth != .poweredOn, bluetooth != .unknown, bluetooth != .resetting {
            return .bluetoothUnavailable
        }
        return searching < searchGrace ? .searching : .outOfRange
    }

    /// The long-window airtime limit Meshmo sets on the antenna, in percent (brand_rnode.py).
    static let airtimeLimit = 10.0

    /// A battery level the radio really reported, or nil (-1: not reported).
    static func battery(_ reported: Int) -> Int? {
        (0...100).contains(reported) ? reported : nil
    }

    /// An airtime figure the radio really reported, or nil (-1: not reported).
    static func airtime(_ reported: Double) -> Double? {
        reported.isNaN || reported < 0 ? nil : reported
    }

    /// Whole percent of airtime used, between 0 and 100.
    static func airtimePercent(_ percent: Double) -> Int {
        percent.isNaN ? 0 : min(100, max(0, Int(percent.rounded())))
    }

    /// Filled share of the airtime gauge, whose full width is the legal limit.
    static func airtimeFraction(_ percent: Double, limit: Double = airtimeLimit) -> Double {
        percent.isNaN || limit <= 0 ? 0 : min(1, max(0, percent / limit))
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

/// Battery and long-window airtime of the linked antenna, each nil until the radio reports it:
/// many boards have no battery gauge, and airtime comes with the periodic channel statistics.
struct BrandRadioStats: Equatable {
    var battery: Int?
    var airtime: Double?
}
