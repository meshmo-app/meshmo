import BitFoundation
import BitLogger
import Combine
import CoreBluetooth
import Foundation

/// Private messages over Reticulum/LXMF, through an RNode LoRa antenna: the message router's
/// transport after Bluetooth and before Nostr (ChatViewModelBootstrapper.swift).
///
/// A contact is reachable once its LXMF address is known (BrandMeshKeychain) and Reticulum
/// has a path to it. Messages keep their Bluetooth ID in the LXMF custom meta field
/// `passmot.message-id.v1`, so the conversation store keeps one copy when both networks
/// deliver. An LXMF delivery proof marks the message delivered.
final class BrandLXMFTransport: Transport, @unchecked Sendable {
    weak var delegate: BitchatDelegate?
    weak var eventDelegate: TransportEventDelegate?
    weak var peerEventsDelegate: TransportPeerEventsDelegate?

    /// Called on the main queue when a path to a contact appears, to flush its outbox.
    var onReachable: (@MainActor (PeerID) -> Void)?
    /// Called on the main queue when a private message goes to or comes from a contact.
    var onTraffic: (@MainActor (PeerID) -> Void)?

    private let lock = NSLock()
    private let sendCommand: ([String: Any]) -> Void
    private let nickname: @MainActor (PeerID) -> String?
    /// Authors blocked in the antenna room, by LXMF address.
    private let isBlocked: @MainActor (String) -> Bool
    private var running = false
    private var localNickname = ""
    /// Stable (Noise key) peer ID → LXMF address, and the reverse.
    private var addresses: [PeerID: String] = [:]
    private var peers: [String: PeerID] = [:]
    private var reachable: Set<String> = []
    private var pending: [String: PeerID] = [:]

    init(sendCommand: @escaping ([String: Any]) -> Void = { BrandPythonRuntime.shared.send($0) },
         nickname: @escaping @MainActor (PeerID) -> String? = { peerID in
             peerID.noiseKey.flatMap { FavoritesPersistenceService.shared.getFavoriteStatus(for: $0)?.peerNickname }
         },
         isBlocked: @escaping @MainActor (String) -> Bool = { BrandRoom.shared.blockedAddresses.contains($0) }) {
        self.sendCommand = sendCommand
        self.nickname = nickname
        self.isBlocked = isBlocked
    }

    // MARK: Contacts and events

    /// Replaces the known contacts: Noise static key (hex) or `lxmf_<address>` → LXMF address.
    func setContacts(_ contacts: [String: String]) {
        let watched: [String] = lock.withLock {
            addresses = [:]
            peers = [:]
            // Noise-key contacts first: they win when a scanned address is also exchanged.
            let scanned = contacts.filter { $0.key.hasPrefix(Self.scannedPrefix) }
            for (contact, address) in Array(contacts.filter { scanned[$0.key] == nil }) + Array(scanned) {
                guard Self.isAddress(address), let peerID = Self.peerID(contact: contact) else { continue }
                addresses[peerID] = address
                if peers[address] == nil { peers[address] = peerID }
            }
            reachable.formIntersection(peers.keys)
            return running ? Array(peers.keys) : []
        }
        if !watched.isEmpty { sendCommand(["cmd": "watch", "addresses": watched]) }
    }

    /// Handles one event of brand_lxmf.py.
    @MainActor
    func handle(_ event: [String: Any]) {
        switch event["event"] as? String {
        case "ready":
            let watched: [String] = lock.withLock {
                running = true
                return Array(peers.keys)
            }
            sendCommand(["cmd": "watch", "addresses": watched])
        case "path":
            guard let address = event["address"] as? String, let known = event["known"] as? Bool else { return }
            let peerID: PeerID? = lock.withLock {
                if known { reachable.insert(address) } else { reachable.remove(address) }
                return known ? peers[address] : nil
            }
            if let peerID { onReachable?(peerID) }
        case "received":
            receive(event)
        case "delivery":
            guard let messageID = event["message_id"] as? String else { return }
            let peerID = lock.withLock { pending.removeValue(forKey: messageID) }
            guard let peerID else { return }
            let delivered = event["delivered"] as? Bool == true
            BrandRoutes.shared.antennaResult(messageID, delivered: delivered, peer: peerID)
            guard delivered else { return }
            let status = DeliveryStatus.delivered(to: nickname(peerID) ?? peerID.id.prefix(8).description, at: Date())
            eventDelegate?.didReceiveTransportEvent(.messageDeliveryStatusUpdated(messageID: messageID, status: status))
        default:
            break
        }
    }

    @MainActor
    private func receive(_ event: [String: Any], now: Date = Date()) {
        guard let source = event["source"] as? String,
              let messageID = event["message_id"] as? String,
              let text = event["text"] as? String,
              let timestamp = event["timestamp"] as? Double,
              let peerID = lock.withLock({ running ? peers[source] : nil }),
              !isBlocked(source) else { return }
        let message = BitchatMessage(
            id: messageID,
            sender: nickname(peerID) ?? peerID.id.prefix(8).description,
            content: text,
            // A date in the future is brought back to the time of reception.
            timestamp: min(Date(timeIntervalSince1970: timestamp), now),
            isRelay: false,
            isPrivate: true,
            recipientNickname: myNickname,
            senderPeerID: peerID
        )
        // The route label goes only on a message the conversation took, not on a copy
        // already delivered over Bluetooth.
        if let sink = eventDelegate as? SynchronousMessageTransportEventDelegate {
            guard sink.didReceiveTransportMessageSynchronously(message) else { return }
        } else {
            eventDelegate?.didReceiveTransportEvent(.messageReceived(message))
        }
        BrandRoutes.shared.receivedByAntenna(messageID, peer: peerID)
        onTraffic?(peerID)
    }

    private func stablePeerID(_ peerID: PeerID) -> PeerID? {
        if addresses[peerID] != nil { return peerID }
        return addresses.keys.first { $0.toShort() == peerID }
    }

    static let scannedPrefix = "lxmf_"

    static func isAddress(_ value: String) -> Bool {
        value.count == 32 && value.allSatisfy(\.isHexDigit) && value == value.lowercased()
    }

    /// The conversation of a contact key: the Noise-key peer ID, or `lxmf_<address>`.
    static func peerID(contact: String) -> PeerID? {
        if contact.hasPrefix(scannedPrefix) {
            return isAddress(String(contact.dropFirst(scannedPrefix.count))) ? PeerID(str: contact) : nil
        }
        guard let key = Data(hexString: contact), key.count == 32 else { return nil }
        return PeerID(hexData: key)
    }

    /// Panic wipe: no more sending nor receiving in this process.
    func stop() {
        lock.withLock {
            running = false
            reachable.removeAll()
            pending.removeAll()
        }
    }

    // MARK: Transport

    func currentPeerSnapshots() -> [TransportPeerSnapshot] { [] }

    var myPeerID: PeerID { PeerID(str: "") }
    var myNickname: String { lock.withLock { localNickname } }
    func setNickname(_ nickname: String) { lock.withLock { localNickname = nickname } }

    func startServices() {}
    func stopServices() {}
    func emergencyDisconnectAll() {}

    func isPeerConnected(_ peerID: PeerID) -> Bool { false }

    func isPeerReachable(_ peerID: PeerID) -> Bool {
        lock.withLock {
            guard running, let stable = stablePeerID(peerID), let address = addresses[stable] else { return false }
            return reachable.contains(address)
        }
    }

    func peerNickname(peerID: PeerID) -> String? { nil }
    func getPeerNicknames() -> [PeerID: String] { [:] }

    func getFingerprint(for peerID: PeerID) -> String? { nil }
    func getNoiseSessionState(for peerID: PeerID) -> LazyHandshakeState { .none }
    func triggerHandshake(with peerID: PeerID) {}

    func sendMessage(_ content: String, mentions: [String]) {}

    func sendPrivateMessage(_ content: String, to peerID: PeerID, recipientNickname: String, messageID: String) {
        // The meta field carries a UUID, as the Bluetooth message ID always is.
        guard let uuid = UUID(uuidString: messageID) else { return }
        let address: String? = lock.withLock {
            guard running, let stable = stablePeerID(peerID), let address = addresses[stable] else { return nil }
            pending[uuid.uuidString] = stable
            return address
        }
        guard let address else { return }
        DispatchQueue.main.async {
            MainActor.assumeIsolated {
                BrandRoutes.shared.antennaQueued(uuid.uuidString)
                self.onTraffic?(peerID)
            }
        }
        SecureLogger.debug("LXMF: sending PM id=\(messageID.prefix(8))…", category: .session)
        sendCommand(["cmd": "send", "address": address, "text": content, "message_id": uuid.uuidString])
    }

    // LXMF proofs already confirm delivery; read receipts and favorites over LXMF come later.
    func sendReadReceipt(_ receipt: ReadReceipt, to peerID: PeerID) {}
    func sendFavoriteNotification(to peerID: PeerID, isFavorite: Bool) {}
    func sendBroadcastAnnounce() {}
    func sendDeliveryAck(for messageID: String, to peerID: PeerID) {}
}

/// Starts and stops the mesh runtime: identity from the Keychain, Python, antenna link.
@MainActor
final class BrandMesh: ObservableObject {
    static let shared = BrandMesh()

    enum Status: Equatable {
        case stopped
        case starting
        /// Running, but the first announce still waits for its proof of work.
        case preparing(address: String)
        case running(address: String)
        case failed(String)
    }

    /// What a scanned or room address opens.
    enum Opened: Equatable {
        case conversation(PeerID)
        /// The address belongs to this Bluetooth contact: say so instead of opening it.
        case linked(name: String)
    }

    /// At most this many addresses in the Keychain.
    static let storedContactLimit = 200

    let transport = BrandLXMFTransport()
    let antenna = BrandRNodeLink()
    @Published private(set) var status = Status.stopped
    @Published private(set) var radioState = "disconnected"
    /// Battery and airtime as the antenna reports them; empty while it is not on line.
    @Published private(set) var radioStats = BrandRadioStats()
    /// Bluetooth state seen by the antenna link, nil before its first report.
    @Published private(set) var bluetoothState: CBManagerState?
    /// Since when the radio has been off line, for the "out of range" state.
    private(set) var searchingSince = Date()
    /// A conversation the antenna screens asked to open (a scanned code); the home opens it.
    @Published var pendingConversation: PeerID?
    /// Raw events, for tests and diagnostics.
    var observer: (([String: Any]) -> Void)?

    private var keychain = BrandMeshKeychain()
    /// Exchanged addresses kept in memory only: Noise static key (hex) → address.
    private var heard: [String: BrandMeshContact] = [:]
    /// `remember` commands waiting for Python to start.
    private var pendingRemember: [[String: Any]] = []
    private var pythonReady = false
    /// Set by the panic wipe: nothing starts again before the next launch.
    private(set) var wiped = false
    private static let ownLock = NSLock()
    nonisolated(unsafe) private static var own: (address: BrandLXMFAddress, identity: Data)?

    /// Our address and public key once the runtime runs, for the address exchange.
    nonisolated static var ownAddress: BrandLXMFAddress? {
        ownLock.withLock { own?.address }
    }

    /// Our private identity once the runtime runs, to sign the address exchange.
    nonisolated static var ownIdentity: Data? {
        ownLock.withLock { own?.identity }
    }

    private init() {
        #if DEBUG
        // Demo mode (BrandDemo.swift): routes and room blocks stay in memory.
        let demo = BrandDemoLaunch.isEnabled
        #else
        let demo = false
        #endif
        if !demo {
            BrandRoutes.shared.attach(keychain)
            BrandRoom.shared.attach(keychain)
        }
        let runtime = BrandPythonRuntime.shared
        runtime.onEvent = { [weak self] event in self?.handle(event) }
        runtime.onRadioWrite = { [antenna] data in antenna.write(data) }
        antenna.onBytes = { data in runtime.radioReceived(data) }
        antenna.onLinkChange = { connected in runtime.send(["cmd": "radio", "connected": connected]) }
        antenna.onStateChange = { state in
            DispatchQueue.main.async {
                MainActor.assumeIsolated { BrandMesh.shared.bluetoothState = state }
            }
        }
        transport.onTraffic = { [weak self] peerID in self?.keep(peerID) }
    }

    /// Links the chosen antenna, starting the runtime on first use.
    func link(_ antennaID: UUID, name: String) {
        guard !wiped else { return }
        antenna.remember(name: name)
        if status == .stopped { start() }
        searchingSince = Date()
        antenna.connect(antennaID)
        objectWillChange.send()
    }

    /// Forgets the antenna only: conversations, contacts and the identity stay.
    func forgetAntenna() {
        antenna.forget()
        BrandPythonRuntime.shared.send(["cmd": "radio", "connected": false])
        objectWillChange.send()
    }

    /// Records an address scanned from a QR code or met in the room. An address already
    /// linked to a Bluetooth contact is reported, never opened silently.
    func openScanned(_ address: BrandLXMFAddress) throws -> Opened {
        var contacts = try keychain.contacts()
        let all = heard.merging(contacts) { _, stored in stored }
        if let existing = all.first(where: { $0.value.address == address.hex }),
           let peerID = BrandLXMFTransport.peerID(contact: existing.key) {
            if existing.key.hasPrefix(BrandLXMFTransport.scannedPrefix) { return .conversation(peerID) }
            return .linked(name: contactName(peerID))
        }
        let key = BrandLXMFTransport.scannedPrefix + address.hex
        let entry = BrandMeshContact(address: address.hex, publicKey: address.publicKey.hexEncodedString())
        contacts[key] = entry
        try keychain.saveContacts(contacts)
        publishContacts(contacts)
        remember(entry)
        return .conversation(PeerID(str: key))
    }

    /// The Reticulum public key kept for an antenna-only conversation (`lxmf_<address>`), when
    /// it matches the address: what blocking that conversation needs.
    func scannedPublicKey(_ peerID: PeerID) -> Data? {
        guard peerID.id.hasPrefix(BrandLXMFTransport.scannedPrefix),
              let contact = (try? keychain.contacts())?[peerID.id],
              let key = contact.publicKey.flatMap({ Data(hexString: $0) }),
              BrandLXMFAddressCodec.deliveryHash(key).hexEncodedString() == contact.address else { return nil }
        return key
    }

    /// Starts once an antenna has been chosen: without one, LXMF has nothing to carry.
    func startIfConfigured() {
        #if DEBUG
        if BrandDemoLaunch.isEnabled { return }
        #endif
        if antenna.rememberedAntenna != nil { start() }
    }

    #if DEBUG
    /// Demo mode (BrandDemo.swift): a linked antenna and a ready address, without Python,
    /// Bluetooth or radio.
    func showDemo(antennaName: String, battery: Int, airtime: Double) {
        antenna.demoAntenna = (UUID(uuidString: "7F3A0000-0000-4000-8000-00000000D3E0")!, antennaName)
        status = .running(address: String(repeating: "d3e0", count: 8))
        radioState = "online"
        radioStats = BrandRadioStats(battery: battery, airtime: airtime)
    }
    #endif

    /// Loads the identity (created on first use), then starts Python and the antenna link.
    func start(keychain: BrandMeshKeychain = BrandMeshKeychain(), radio: [String: Any] = [:]) {
        guard status == .stopped, !wiped else { return }
        self.keychain = keychain
        let identity: Data
        let contacts: [String: BrandMeshContact]
        let storage: URL
        do {
            identity = try keychain.loadOrCreateIdentity()
            contacts = try keychain.contacts()
            storage = try Self.storageDirectory()
        } catch {
            status = .failed("Keychain or storage unavailable: \(error)")
            SecureLogger.error("LXMF not started: \(error)", category: .session)
            return
        }
        status = .starting
        BrandRoom.shared.identity = identity
        publishContacts(contacts)
        for contact in heard.merging(contacts, uniquingKeysWith: { _, stored in stored }).values {
            remember(contact)
        }
        BrandPythonRuntime.shared.start { result in
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard !self.wiped else { return }
                    switch result {
                    case .success:
                        BrandPythonRuntime.shared.send([
                            "cmd": "start",
                            "storage": storage.path,
                            "identity": identity.base64EncodedString(),
                            "settings": ["radio": radio],
                        ])
                        self.antenna.start()
                    case .failure(let error):
                        self.status = .failed("\(error)")
                        SecureLogger.error("Python runtime failed: \(error)", category: .session)
                    }
                }
            }
        }
    }

    /// Links a contact (Noise static key) to their LXMF address in the Keychain, replacing
    /// an older one. Refused for a malformed address or one already linked to someone else.
    @discardableResult
    func bind(noiseKey: Data, address: String, publicKey: Data? = nil) throws -> Bool {
        let address = address.lowercased()
        let contact = noiseKey.hexEncodedString()
        guard noiseKey.count == 32, BrandLXMFTransport.isAddress(address) else { return false }
        var contacts = try keychain.contacts()
        guard !linkedElsewhere(address, contact: contact, stored: contacts) else { return false }
        let entry = BrandMeshContact(address: address, publicKey: publicKey?.hexEncodedString())
        contacts[contact] = entry
        heard.removeValue(forKey: contact)
        try keychain.saveContacts(contacts)
        publishContacts(contacts)
        remember(entry)
        return true
    }

    /// An address received through the exchange, signed for this session. Kept in memory,
    /// and in the Keychain only for a favorite, a contact with a private conversation, or
    /// once a message goes over the antenna (`keep`).
    func accept(_ exchange: BrandLXMFExchanger.Received) -> Bool {
        let contact = exchange.remoteStaticKey.hexEncodedString()
        let entry = BrandMeshContact(address: exchange.address.hex, publicKey: exchange.address.publicKey.hexEncodedString())
        do {
            var contacts = try keychain.contacts()
            guard !linkedElsewhere(entry.address, contact: contact, stored: contacts) else {
                SecureLogger.warning("LXMF address already linked to another contact", category: .session)
                return false
            }
            if contacts[contact] != nil || shouldStore(PeerID(hexData: exchange.remoteStaticKey), stored: contacts) {
                contacts[contact] = entry
                heard.removeValue(forKey: contact)
                try keychain.saveContacts(contacts)
            } else {
                heard[contact] = entry
            }
            publishContacts(contacts)
        } catch {
            SecureLogger.error("LXMF address not saved: \(error)", category: .session)
            return false
        }
        remember(entry, proof: [
            "signature": exchange.signature.hexEncodedString(),
            "sender": exchange.remoteStaticKey.hexEncodedString(),
            "recipient": exchange.localStaticKey.hexEncodedString(),
        ])
        return true
    }

    func unbind(noiseKey: Data) throws {
        let contact = noiseKey.hexEncodedString()
        heard.removeValue(forKey: contact)
        var contacts = try keychain.contacts()
        contacts.removeValue(forKey: contact)
        try keychain.saveContacts(contacts)
        publishContacts(contacts)
    }

    /// Stores a contact heard through the exchange once a conversation goes over the antenna.
    private func keep(_ peerID: PeerID) {
        let matches = { (contact: String) in
            BrandLXMFTransport.peerID(contact: contact).map { $0 == peerID || $0.toShort() == peerID.toShort() } ?? false
        }
        guard let contact = heard.keys.first(where: matches),
              var contacts = try? keychain.contacts(),
              contacts.count < Self.storedContactLimit,
              let entry = heard.removeValue(forKey: contact) else { return }
        contacts[contact] = entry
        try? keychain.saveContacts(contacts)
    }

    private func shouldStore(_ peerID: PeerID, stored: [String: BrandMeshContact]) -> Bool {
        stored.count < Self.storedContactLimit && Self.isKept(peerID)
    }

    private func linkedElsewhere(_ address: String, contact: String, stored: [String: BrandMeshContact]) -> Bool {
        heard.merging(stored) { _, kept in kept }.contains {
            $0.key != contact && !$0.key.hasPrefix(BrandLXMFTransport.scannedPrefix) && $0.value.address == address
        }
    }

    private func publishContacts(_ stored: [String: BrandMeshContact]) {
        transport.setContacts(heard.merging(stored) { _, kept in kept }.mapValues(\.address))
    }

    /// Favorites and contacts with a private conversation keep their exchanged address.
    private static func isKept(_ peerID: PeerID) -> Bool {
        if let key = peerID.noiseKey, FavoritesPersistenceService.shared.isFavorite(key) { return true }
        guard let chats = (shared.transport.eventDelegate as? ChatViewModel)?.privateChats else { return false }
        return chats[peerID]?.isEmpty == false || chats[peerID.toShort()]?.isEmpty == false
    }

    /// A contact's name as the conversations show it.
    private func contactName(_ peerID: PeerID) -> String {
        if let key = peerID.noiseKey, let name = FavoritesPersistenceService.shared.getFavoriteStatus(for: key)?.peerNickname,
           !name.isEmpty {
            return name
        }
        let chats = (transport.eventDelegate as? ChatViewModel)?.privateChats
        let messages = (chats?[peerID] ?? []) + (chats?[peerID.toShort()] ?? [])
        return messages.first { $0.senderPeerID == peerID || $0.senderPeerID == peerID.toShort() }?.sender
            ?? String(peerID.id.prefix(8))
    }

    /// Lets Reticulum write to a contact whose key we hold before hearing their announce.
    /// An exchanged address carries its signature, which Python checks again.
    private func remember(_ contact: BrandMeshContact, proof: [String: String]? = nil) {
        guard let publicKey = contact.publicKey else { return }
        var command: [String: Any] = ["cmd": "remember", "address": contact.address, "public_key": publicKey]
        if let proof { command["proof"] = proof }
        if pythonReady {
            BrandPythonRuntime.shared.send(command)
        } else if status != .stopped {
            pendingRemember.append(command)
        }
    }

    /// Panic wipe: forget the antenna, the identity, the contacts and Reticulum's state.
    /// Python stops every interface and refuses further commands; nothing starts again in
    /// this process, and the next launch starts with a new identity.
    func wipe() {
        wiped = true
        Self.ownLock.withLock { Self.own = nil }
        if status != .stopped { BrandPythonRuntime.shared.send(["cmd": "wipe"]) }
        BrandLXMFExchange.shared.forget()
        BrandRoutes.shared.forget()
        BrandRoom.shared.forget()
        antenna.forget()
        keychain.destroy()
        heard.removeAll()
        pendingRemember.removeAll()
        transport.setContacts([:])
        transport.stop()
        Self.removeStorage()
        switch status {
        case .stopped: break
        default: status = .failed("Wiped")
        }
    }

    #if DEBUG
    /// Local test peer (scripts/lxmf_loopback.py) over TCP on 127.0.0.1.
    func connectLocalTestPeer(port: Int) {
        BrandPythonRuntime.shared.send(["cmd": "tcp", "port": port])
    }
    #endif

    private func handle(_ event: [String: Any]) {
        if wiped {
            // Python's last word: delete whatever it wrote before it stopped.
            if event["event"] as? String == "wiped" { Self.removeStorage() }
            return
        }
        switch event["event"] as? String {
        case "ready":
            if let address = event["address"] as? String,
               let hash = Data(hexString: address),
               let key = (event["public_key"] as? String).flatMap({ Data(hexString: $0) }),
               let identity = BrandRoom.shared.identity {
                Self.ownLock.withLock { Self.own = (BrandLXMFAddress(destinationHash: hash, publicKey: key), identity) }
            }
            if let address = event["address"] as? String {
                status = event["prepared"] as? Bool == true ? .running(address: address) : .preparing(address: address)
            }
            pythonReady = true
            pendingRemember.forEach { BrandPythonRuntime.shared.send($0) }
            pendingRemember.removeAll()
        case "prepared":
            if case .preparing(let address) = status { status = .running(address: address) }
        case "radio":
            let state = event["state"] as? String ?? radioState
            if state != "online", radioState == "online" { searchingSince = Date() }
            radioState = state
            if state != "online" { radioStats = BrandRadioStats() }
        case "radio_stats":
            guard radioState == "online" else { break }
            radioStats = BrandRadioStats(battery: BrandAntennaRules.battery((event["battery"] as? NSNumber)?.intValue ?? -1),
                                         airtime: BrandAntennaRules.airtime((event["airtime"] as? NSNumber)?.doubleValue ?? -1))
            SecureLogger.info("Antenna: \(radioState) \(event["detail"] as? String ?? "")", category: .session)
        case "room_packet":
            if let data = (event["data"] as? String).flatMap({ Data(hexString: $0) }) { BrandRoom.shared.receive(data) }
        case "room_sent":
            BrandRoom.shared.sent(event["sent"] as? Bool == true)
        case "error":
            SecureLogger.error("LXMF: \(event["message"] as? String ?? "")", category: .session)
        case "log":
            SecureLogger.debug("RNS: \(event["message"] as? String ?? "")", category: .session)
        default:
            break
        }
        transport.handle(event)
        observer?(event)
    }

    private static func removeStorage() {
        if let storage = try? storageDirectory(create: false) {
            try? FileManager.default.removeItem(at: storage)
        }
    }

    private static func storageDirectory(create: Bool = true) throws -> URL {
        let base = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                               appropriateFor: nil, create: create)
        let directory = base.appendingPathComponent("Mesh", isDirectory: true)
        if create {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true,
                                                    attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var url = directory
            try url.setResourceValues(values)
        }
        return directory
    }
}
