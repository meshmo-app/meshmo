#if os(iOS)
import CoreBluetooth

/// Brings up the system's own window when the phone's Bluetooth is off: its button turns Bluetooth
/// back on or leads to the switch. An app can do neither, and its own page of Settings only holds
/// the permission. Nothing tells the app that the window is open, so Meshmo adds none of its own.
@MainActor
final class BrandBluetoothPrompt: NSObject, CBCentralManagerDelegate {
    private static let shared = BrandBluetoothPrompt()
    /// The window belongs to a manager created while Bluetooth is off: each request needs a new one.
    private var manager: CBCentralManager?

    static func show() {
        shared.manager = CBCentralManager(delegate: shared, queue: .main,
                                          options: [CBCentralManagerOptionShowPowerAlertKey: true])
    }

    nonisolated func centralManagerDidUpdateState(_ central: CBCentralManager) {
        guard central.state == .poweredOn else { return }
        // Let go once Bluetooth is back, so the window cannot open by itself the next time it is off.
        MainActor.assumeIsolated { manager = nil }
    }
}
#endif
