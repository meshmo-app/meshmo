import CoreBluetooth

/// Lets bitchat's "Bluetooth required" window open once each time Bluetooth is switched off.
/// bitchat asks for it again whenever the app becomes active, so it came back behind the system's
/// own window. When Bluetooth is already off at launch, iOS shows that window by itself.
@MainActor
final class BrandBluetoothAlertGate {
    private var wasOn = false

    func passes(presented: Bool, state: CBManagerState) -> Bool {
        if state == .poweredOn { wasOn = true }
        guard presented, state == .poweredOff else { return true }
        defer { wasOn = false }
        return wasOn
    }
}
