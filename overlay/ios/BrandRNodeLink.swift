import BitLogger
import CoreBluetooth
import Foundation

/// Bluetooth LE link to an RNode LoRa antenna through the Nordic UART service.
///
/// Swift owns CoreBluetooth; bytes cross to Python unchanged, where brand_rnode.py does the
/// KISS framing and the radio configuration. The chosen antenna is remembered and reconnected
/// whenever it comes back in range (a pending CoreBluetooth connection never times out).
final class BrandRNodeLink: NSObject, @unchecked Sendable {
    static let service = CBUUID(string: "6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    /// Written by the phone.
    static let rxCharacteristic = CBUUID(string: "6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    /// Notified by the antenna.
    static let txCharacteristic = CBUUID(string: "6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
    private static let rememberedKey = "brand.mesh.antenna"
    private static let nameKey = "brand.mesh.antenna.name"
    /// Lets iOS bring the antenna link back after it ended the app in the background.
    private static let restoreIdentifier = "app.meshmo.antenna"
    private static let firstRetryDelay: TimeInterval = 1
    private static let maxRetryDelay: TimeInterval = 60

    /// Bytes from the antenna, on the link queue.
    var onBytes: (@Sendable (Data) -> Void)?
    /// True once both characteristics are ready, false when the link drops.
    var onLinkChange: (@Sendable (Bool) -> Void)?
    /// Bluetooth state of this app's central manager.
    var onStateChange: (@Sendable (CBManagerState) -> Void)?

    private let queue = DispatchQueue(label: "app.meshmo.rnode")
    private let defaults: UserDefaults
    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var writeCharacteristic: CBCharacteristic?
    private var writeType: CBCharacteristicWriteType = .withoutResponse
    private var outgoing: [Data] = []
    private var awaitingWriteResponse = false
    private var wantsScan = false
    /// Antennas seen while scanning: identifier, advertised name and signal strength (dBm).
    /// Set and called on the link queue only.
    private var onDiscover: (@Sendable (UUID, String?, Int) -> Void)?
    /// Devices reported during this scan before they had given a name.
    private var reportedUnnamed: Set<UUID> = []
    /// Waits between 2 failed connections, doubled each time up to a minute.
    private var retryDelay = BrandRNodeLink.firstRetryDelay
    private var retryScheduled = false

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    #if DEBUG
    /// Demo mode (BrandDemo.swift): a linked antenna shown without any radio, never stored.
    var demoAntenna: (id: UUID, name: String)?
    #endif

    var rememberedAntenna: UUID? {
        #if DEBUG
        if let demoAntenna { return demoAntenna.id }
        #endif
        return defaults.string(forKey: Self.rememberedKey).flatMap(UUID.init(uuidString:))
    }

    var rememberedName: String? {
        #if DEBUG
        if let demoAntenna { return demoAntenna.name }
        #endif
        return defaults.string(forKey: Self.nameKey)
    }

    func remember(name: String) {
        defaults.set(name, forKey: Self.nameKey)
    }

    /// Creates the Bluetooth manager and reconnects to the remembered antenna, if any.
    func start() {
        queue.async { [self] in
            guard central == nil else { return }
            central = CBCentralManager(delegate: self, queue: queue,
                                       options: [
                                           CBCentralManagerOptionRestoreIdentifierKey: Self.restoreIdentifier,
                                           // bitchat's own manager already brings up the system's window.
                                           CBCentralManagerOptionShowPowerAlertKey: false,
                                       ])
        }
    }

    /// Reports each antenna seen, on the link queue, until `stopScanning`. A device reported
    /// without a name is reported once more if its name turns out not to be an RNode's.
    func startScanning(onDiscover: @escaping @Sendable (UUID, String?, Int) -> Void) {
        queue.async { [self] in
            self.onDiscover = onDiscover
            reportedUnnamed.removeAll()
            wantsScan = true
            if central?.state == .poweredOn { scan() }
        }
    }

    func stopScanning() {
        queue.async { [self] in
            wantsScan = false
            onDiscover = nil
            central?.stopScan()
        }
    }

    func connect(_ identifier: UUID) {
        defaults.set(identifier.uuidString, forKey: Self.rememberedKey)
        queue.async { [self] in
            if let peripheral, peripheral.identifier != identifier {
                central?.cancelPeripheralConnection(peripheral)
            }
            retryDelay = Self.firstRetryDelay
            reconnect()
        }
    }

    func forget() {
        defaults.removeObject(forKey: Self.rememberedKey)
        defaults.removeObject(forKey: Self.nameKey)
        queue.async { [self] in
            if let peripheral { central?.cancelPeripheralConnection(peripheral) }
            peripheral = nil
            resetLink()
        }
    }

    func write(_ data: Data) {
        queue.async { [self] in
            guard let peripheral, let characteristic = writeCharacteristic else { return }
            let size = max(20, peripheral.maximumWriteValueLength(for: writeType))
            var offset = 0
            while offset < data.count {
                outgoing.append(data.subdata(in: offset..<min(offset + size, data.count)))
                offset += size
            }
            drain(peripheral, characteristic)
        }
    }

    private func drain(_ peripheral: CBPeripheral, _ characteristic: CBCharacteristic) {
        while !outgoing.isEmpty {
            if writeType == .withoutResponse {
                guard peripheral.canSendWriteWithoutResponse else { return }
            } else if awaitingWriteResponse {
                return
            }
            peripheral.writeValue(outgoing.removeFirst(), for: characteristic, type: writeType)
            awaitingWriteResponse = writeType == .withResponse
        }
    }

    /// RNode firmware may advertise its name without the UART service, so scan wide and
    /// filter in `didDiscover`.
    private func scan() {
        central?.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: true])
    }

    private func reconnect() {
        guard let central, central.state == .poweredOn, let identifier = rememberedAntenna else { return }
        guard let target = central.retrievePeripherals(withIdentifiers: [identifier]).first else { return }
        peripheral = target
        target.delegate = self
        central.connect(target)
    }

    /// Reconnects after a failure, later each time, so a missing antenna does not keep the
    /// radio busy.
    private func scheduleReconnect() {
        guard !retryScheduled else { return }
        retryScheduled = true
        let delay = retryDelay
        retryDelay = min(retryDelay * 2, Self.maxRetryDelay)
        queue.asyncAfter(deadline: .now() + delay) { [self] in
            retryScheduled = false
            reconnect()
        }
    }

    private func resetLink() {
        let wasReady = writeCharacteristic != nil
        writeCharacteristic = nil
        outgoing.removeAll()
        awaitingWriteResponse = false
        if wasReady { onLinkChange?(false) }
    }
}

extension BrandRNodeLink: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        onStateChange?(central.state)
        guard central.state == .poweredOn else {
            resetLink()
            return
        }
        if wantsScan { scan() }
        reconnect()
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi: NSNumber) {
        let name = advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name
        let services = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        let id = peripheral.identifier
        if BrandAntennaRules.isAntenna(name: name, services: services) {
            if name?.trimmingCharacters(in: .whitespaces).isEmpty ?? true { reportedUnnamed.insert(id) }
        } else {
            guard BrandAntennaRules.isOtherDevice(name: name), reportedUnnamed.remove(id) != nil else { return }
        }
        onDiscover?(id, name, rssi.intValue)
    }

    func centralManager(_ central: CBCentralManager, willRestoreState state: [String: Any]) {
        let restored = state[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral] ?? []
        guard let target = restored.first(where: { $0.identifier == rememberedAntenna }) else { return }
        peripheral = target
        target.delegate = self
        if target.state == .connected { target.discoverServices([Self.service]) }
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        peripheral.discoverServices([Self.service])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        SecureLogger.warning("Antenna connection failed: \(error?.localizedDescription ?? "unknown")", category: .session)
        scheduleReconnect()
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        resetLink()
        if peripheral.identifier == rememberedAntenna { scheduleReconnect() }
    }
}

extension BrandRNodeLink: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard let service = peripheral.services?.first(where: { $0.uuid == Self.service }) else { return }
        peripheral.discoverCharacteristics([Self.rxCharacteristic, Self.txCharacteristic], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard let characteristics = service.characteristics,
              let rx = characteristics.first(where: { $0.uuid == Self.rxCharacteristic }),
              let tx = characteristics.first(where: { $0.uuid == Self.txCharacteristic }) else { return }
        writeType = rx.properties.contains(.writeWithoutResponse) ? .withoutResponse : .withResponse
        writeCharacteristic = rx
        // Subscribing triggers pairing when the RNode firmware requires it.
        peripheral.setNotifyValue(true, for: tx)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic,
                    error: Error?) {
        guard characteristic.uuid == Self.txCharacteristic else { return }
        if let error {
            SecureLogger.warning("Antenna notifications refused: \(error.localizedDescription)", category: .session)
            // A new connection tries again later, except after a refused pairing: iOS would ask
            // for it again and again.
            let pairing: [CBATTError.Code] = [.insufficientAuthentication, .insufficientEncryption, .insufficientAuthorization]
            if let code = (error as? CBATTError)?.code, pairing.contains(code) { return }
            central?.cancelPeripheralConnection(peripheral)
            return
        }
        if characteristic.isNotifying {
            retryDelay = Self.firstRetryDelay
            onLinkChange?(true)
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard characteristic.uuid == Self.txCharacteristic, error == nil, let value = characteristic.value else { return }
        onBytes?(value)
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        awaitingWriteResponse = false
        if let writeCharacteristic { drain(peripheral, writeCharacteristic) }
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        if let writeCharacteristic { drain(peripheral, writeCharacteristic) }
    }
}
