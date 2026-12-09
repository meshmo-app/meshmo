import BitFoundation
import BitLogger
import Combine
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

    private let lock = NSLock()
    private let sendCommand: ([String: Any]) -> Void
    private let nickname: @MainActor (PeerID) -> String?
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
         }) {
        self.sendCommand = sendCommand
        self.nickname = nickname
    }

    // MARK: Contacts and events

    /// Replaces the known contacts: Noise static key (hex) → LXMF address (hex).
    func setContacts(_ contacts: [String: String]) {
        let watched: [String] = lock.withLock {
            addresses = [:]
            peers = [:]
            for (noiseKey, address) in contacts {
                guard let key = Data(hexString: noiseKey), key.count == 32, Self.isAddress(address) else { continue }
                let peerID = PeerID(hexData: key)
                addresses[peerID] = address
                peers[address] = peerID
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
            guard event["delivered"] as? Bool == true, let peerID else { return }
            let status = DeliveryStatus.delivered(to: nickname(peerID) ?? peerID.id.prefix(8).description, at: Date())
            eventDelegate?.didReceiveTransportEvent(.messageDeliveryStatusUpdated(messageID: messageID, status: status))
        default:
            break
        }
    }

    @MainActor
    private func receive(_ event: [String: Any]) {
        guard let source = event["source"] as? String,
              let messageID = event["message_id"] as? String,
              let text = event["text"] as? String,
              let timestamp = event["timestamp"] as? Double,
              let peerID = lock.withLock({ peers[source] }) else { return }
        let message = BitchatMessage(
            id: messageID,
            sender: nickname(peerID) ?? peerID.id.prefix(8).description,
            content: text,
            timestamp: Date(timeIntervalSince1970: timestamp),
            isRelay: false,
            isPrivate: true,
            recipientNickname: myNickname,
            senderPeerID: peerID
        )
        eventDelegate?.didReceiveTransportEvent(.messageReceived(message))
    }

    private func stablePeerID(_ peerID: PeerID) -> PeerID? {
        if addresses[peerID] != nil { return peerID }
        return addresses.keys.first { $0.toShort() == peerID }
    }

    private static func isAddress(_ value: String) -> Bool {
        value.count == 32 && value.allSatisfy(\.isHexDigit) && value == value.lowercased()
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

    let transport = BrandLXMFTransport()
    let antenna = BrandRNodeLink()
    @Published private(set) var status = Status.stopped
    @Published private(set) var radioState = "disconnected"
    /// Raw events, for tests and diagnostics.
    var observer: (([String: Any]) -> Void)?

    private var keychain = BrandMeshKeychain()
    private static let ownLock = NSLock()
    nonisolated(unsafe) private static var own: BrandLXMFAddress?

    /// Our address and public key once the runtime runs, for the address exchange.
    nonisolated static var ownAddress: BrandLXMFAddress? {
        ownLock.withLock { own }
    }

    private init() {
        let runtime = BrandPythonRuntime.shared
        runtime.onEvent = { [weak self] event in self?.handle(event) }
        runtime.onRadioWrite = { [antenna] data in antenna.write(data) }
        antenna.onBytes = { data in runtime.radioReceived(data) }
        antenna.onLinkChange = { connected in runtime.send(["cmd": "radio", "connected": connected]) }
    }

    /// Starts once an antenna has been chosen: without one, LXMF has nothing to carry.
    func startIfConfigured() {
        if antenna.rememberedAntenna != nil { start() }
    }

    /// Loads the identity (created on first use), then starts Python and the antenna link.
    func start(keychain: BrandMeshKeychain = BrandMeshKeychain(), radio: [String: Any] = [:]) {
        guard status == .stopped else { return }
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
        transport.setContacts(contacts.mapValues(\.address))
        BrandPythonRuntime.shared.start { result in
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    switch result {
                    case .success:
                        BrandPythonRuntime.shared.send([
                            "cmd": "start",
                            "storage": storage.path,
                            "identity": identity.base64EncodedString(),
                            "settings": ["radio": radio],
                        ])
                        for contact in contacts.values {
                            self.remember(contact)
                        }
                        self.antenna.start()
                    case .failure(let error):
                        self.status = .failed("\(error)")
                        SecureLogger.error("Python runtime failed: \(error)", category: .session)
                    }
                }
            }
        }
    }

    /// Links a contact (Noise static key) to their LXMF address, replacing an older one.
    /// Refused for a malformed address or one already linked to someone else.
    @discardableResult
    func bind(noiseKey: Data, address: String, publicKey: Data? = nil) throws -> Bool {
        let address = address.lowercased()
        let contact = noiseKey.hexEncodedString()
        guard noiseKey.count == 32, address.count == 32, address.allSatisfy(\.isHexDigit) else { return false }
        var contacts = try keychain.contacts()
        guard !contacts.contains(where: { $0.key != contact && $0.value.address == address }) else { return false }
        let entry = BrandMeshContact(address: address, publicKey: publicKey?.hexEncodedString())
        contacts[contact] = entry
        try keychain.saveContacts(contacts)
        transport.setContacts(contacts.mapValues(\.address))
        remember(entry)
        return true
    }

    /// An address received through the exchange, already checked against its key.
    func accept(_ address: BrandLXMFAddress, forNoiseKey noiseKey: Data) -> Bool {
        do {
            return try bind(noiseKey: noiseKey, address: address.hex, publicKey: address.publicKey)
        } catch {
            SecureLogger.error("LXMF address not saved: \(error)", category: .session)
            return false
        }
    }

    func unbind(noiseKey: Data) throws {
        var contacts = try keychain.contacts()
        contacts.removeValue(forKey: noiseKey.hexEncodedString())
        try keychain.saveContacts(contacts)
        transport.setContacts(contacts.mapValues(\.address))
    }

    /// Lets Reticulum write to a contact whose key we hold before hearing their announce.
    private func remember(_ contact: BrandMeshContact) {
        guard let publicKey = contact.publicKey, status != .stopped else { return }
        BrandPythonRuntime.shared.send(["cmd": "remember", "address": contact.address, "public_key": publicKey])
    }

    /// Panic wipe: forget the antenna, the identity, the contacts and Reticulum's state.
    /// Python cannot restart in the same process; the next launch starts with a new identity.
    func wipe() {
        Self.ownLock.withLock { Self.own = nil }
        BrandLXMFExchange.shared.forget()
        antenna.forget()
        keychain.destroy()
        transport.setContacts([:])
        if let storage = try? Self.storageDirectory(create: false) {
            try? FileManager.default.removeItem(at: storage)
        }
        switch status {
        case .preparing, .running: status = .failed("Wiped")
        default: break
        }
    }

    #if DEBUG
    /// Local test peer (scripts/lxmf_loopback.py) over TCP on 127.0.0.1.
    func connectLocalTestPeer(port: Int) {
        BrandPythonRuntime.shared.send(["cmd": "tcp", "port": port])
    }
    #endif

    private func handle(_ event: [String: Any]) {
        switch event["event"] as? String {
        case "ready":
            if let address = event["address"] as? String,
               let hash = Data(hexString: address),
               let key = (event["public_key"] as? String).flatMap({ Data(hexString: $0) }) {
                Self.ownLock.withLock { Self.own = BrandLXMFAddress(destinationHash: hash, publicKey: key) }
            }
            if let address = event["address"] as? String {
                status = event["prepared"] as? Bool == true ? .running(address: address) : .preparing(address: address)
            }
        case "prepared":
            if case .preparing(let address) = status { status = .running(address: address) }
        case "radio":
            radioState = event["state"] as? String ?? radioState
            SecureLogger.info("Antenna: \(radioState) \(event["detail"] as? String ?? "")", category: .session)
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

    private static func storageDirectory(create: Bool = true) throws -> URL {
        let base = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                               appropriateFor: nil, create: create)
        var directory = base.appendingPathComponent("Mesh", isDirectory: true)
        if create {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true,
                                                    attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try directory.setResourceValues(values)
        }
        return directory
    }
}
