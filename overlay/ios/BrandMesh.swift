import BitFoundation
import BitLogger
import Combine
import CoreBluetooth
import Foundation
#if os(iOS)
import UIKit
#endif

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

    /// At most this many exchanged addresses in the Keychain. Scanned addresses (QR code or
    /// room message) do not count and are always kept: the person chose them. As on Android.
    static let storedContactLimit = 200

    /// True while one more exchanged address may be stored next to `stored`.
    static func hasRoomForExchanged(_ stored: [String: BrandMeshContact]) -> Bool {
        stored.keys.filter { !$0.hasPrefix(BrandLXMFTransport.scannedPrefix) }.count < storedContactLimit
    }

    let transport = BrandLXMFTransport()
    let antenna = BrandRNodeLink()
    @Published private(set) var status = Status.stopped
    @Published private(set) var radioState = "disconnected"
    /// The antenna has confirmed its settings and carries traffic.
    var isRadioOnline: Bool { radioState == BrandAntennaRules.onlineState }
    /// Messages can leave by antenna: ours, or a nearby Meshmo's (BrandRelay).
    var isLongRangeOnline: Bool { isRadioOnline || BrandRelay.shared.nearby != nil }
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

    /// Names given here to antenna-only conversations (`lxmf_<address>`).
    @Published private(set) var antennaNames: [PeerID: String] = [:]
    /// False until the contacts have been read once: a restored conversation gets its name
    /// even when no antenna is chosen.
    private var namesLoaded = false

    private(set) var keychain = BrandMeshKeychain()
    /// Exchanged addresses kept in memory only: Noise static key (hex) → address.
    private var heard: [String: BrandMeshContact] = [:]
    /// `remember` commands waiting for Python to start.
    private var pendingRemember: [[String: Any]] = []
    private var pythonReady = false
    /// Set by the panic wipe: nothing starts again before the next launch.
    private(set) var wiped = false
    private(set) var canRetryRelay = false
    /// The Keychain or the storage could not be read, as before the first unlock after a
    /// restart of the phone: the next time the app comes forward tries again.
    private var retriesStart = false
    nonisolated private static let ownLock = NSLock()
    nonisolated(unsafe) private static var own: (address: BrandLXMFAddress, identity: Data)?

    /// Our address and public key from the launch on, for the address exchange: neither needs
    /// Python nor an antenna.
    nonisolated static var ownAddress: BrandLXMFAddress? {
        ownLock.withLock { own?.address }
    }

    /// Our private identity, to sign the address exchange.
    nonisolated static var ownIdentity: Data? {
        ownLock.withLock { own?.identity }
    }

    /// The app's chat model: the one that receives what the transport delivers.
    var chatViewModel: ChatViewModel? { transport.eventDelegate as? ChatViewModel }

    private init() {
        #if DEBUG
        // Demo mode (BrandDemo.swift): routes, room blocks, requests and names stay in memory.
        let demo = BrandDemoLaunch.isEnabled
        #else
        let demo = false
        #endif
        if !demo {
            BrandRoutes.shared.attach(keychain)
            BrandRoom.shared.attach(keychain)
            // After the blocks, which it leaves out.
            BrandRequests.shared.attach(keychain)
            loadNames()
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
        #if os(iOS)
        NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { BrandRelay.shared.cancelRetry() }
        }
        for name in [UIApplication.protectedDataDidBecomeAvailableNotification, UIApplication.didBecomeActiveNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { _ in
                MainActor.assumeIsolated {
                    if !demo {
                        BrandMesh.shared.loadNames()
                        BrandMesh.shared.prepareAddress()
                    }
                    BrandMesh.shared.retryStart()
                }
            }
        }
        #endif
    }

    private func retryStart() {
        guard retriesStart, !wiped else { return }
        retriesStart = false
        status = .stopped
        start(keychain: keychain)
    }

    /// Links the chosen antenna, starting the runtime on first use.
    func link(_ antennaID: UUID, name: String) {
        guard !wiped else { return }
        BrandRelay.shared.cancelRetry()
        antenna.remember(name: name)
        if canRetryRelay { status = .stopped }
        if status == .stopped { start() }
        searchingSince = Date()
        antenna.connect(antennaID)
        objectWillChange.send()
    }

    /// Forgets the antenna only: conversations, contacts and the identity stay.
    func forgetAntenna() {
        BrandRelay.shared.cancelRetry()
        antenna.forget()
        BrandPythonRuntime.shared.send(["cmd": "radio", "connected": false])
        objectWillChange.send()
    }

    /// Records an address scanned from a QR code or met in the room. An address already
    /// linked to a Bluetooth contact is reported, never opened silently. A request waiting
    /// from this address joins the conversation: writing to someone accepts them.
    func openScanned(_ address: BrandLXMFAddress) throws -> Opened {
        let request = BrandRequests.shared.waiting(address.hex)
        let peerID = try conversation(for: address, name: request?.name)
        if let request { join(request, to: peerID) }
        if BrandAntennaBlock.address(of: peerID) != nil { return .conversation(peerID) }
        return .linked(name: contactName(peerID))
    }

    /// Accepts a message request: its address is linked as a scanned one, and its messages
    /// open the conversation. nil when that did not work; the request then stays.
    func accept(_ request: BrandRequest) -> PeerID? {
        guard let chat = chatViewModel else { return nil }
        let opened: PeerID?
        if isDemo {
            opened = BrandLXMFTransport.peerID(contact: BrandLXMFTransport.scannedPrefix + request.address)
            if let opened { antennaNames[opened] = request.name }
        } else {
            do {
                opened = try request.lxmfAddress.map { try conversation(for: $0, name: request.name) }
            } catch {
                SecureLogger.error("Message request not accepted: \(error)", category: .session)
                return nil
            }
        }
        guard let opened else { return nil }
        join(request, to: opened)
        chat.addLocalPrivateSystemMessage(String(localized: "brand.request.accepted", table: "Brand"), to: opened)
        return opened
    }

    /// Moves the messages of a request to the conversation of its sender. For a Bluetooth
    /// contact they arrive as any message; otherwise that conversation is about to open.
    private func join(_ request: BrandRequest, to peerID: PeerID) {
        guard let chat = chatViewModel else { return }
        let antennaOnly = BrandAntennaBlock.address(of: peerID) != nil
        for message in request.messages where !chat.privateChatsContainMessage(withID: message.id) {
            if antennaOnly {
                chat.appendPrivateMessage(transport.message(message.id, text: message.text, date: message.date, from: peerID), to: peerID)
                BrandRoutes.shared.receivedByAntenna(message.id, peer: peerID)
            } else {
                transport.deliver(message.id, text: message.text, date: message.date, from: peerID)
            }
        }
        BrandRequests.shared.remove(request.address)
    }

    private var isDemo: Bool {
        #if DEBUG
        return BrandDemoLaunch.isEnabled
        #else
        return false
        #endif
    }

    /// The conversation an address leads to, created when it has none.
    private func conversation(for address: BrandLXMFAddress, name: String?) throws -> PeerID {
        var contacts = try keychain.contacts()
        let all = heard.merging(contacts) { _, stored in stored }
        if let existing = all.first(where: { $0.value.address == address.hex }),
           let peerID = BrandLXMFTransport.peerID(contact: existing.key) {
            return peerID
        }
        let key = BrandLXMFTransport.scannedPrefix + address.hex
        let entry = BrandMeshContact(address: address.hex, publicKey: address.publicKey.hexEncodedString(), name: name)
        contacts[key] = entry
        try keychain.saveContacts(contacts)
        publishContacts(contacts)
        remember(entry)
        return PeerID(str: key)
    }

    // MARK: Names of antenna-only conversations

    /// The name of an antenna-only conversation, or the start of its address while it has
    /// none. nil for any other conversation, which bitchat names.
    func antennaName(_ peerID: PeerID) -> String? {
        BrandAntennaBlock.address(of: peerID).map { antennaNames[peerID] ?? BrandBlocked.shortKey($0) }
    }

    /// The sender written on the messages of an antenna-only conversation, nil without a name.
    /// bitchat joins recent conversations whose sender names are equal: the address keeps two
    /// people with the same name apart.
    func antennaSenderName(_ peerID: PeerID) -> String? {
        guard let address = BrandAntennaBlock.address(of: peerID), let name = antennaNames[peerID] else { return nil }
        return "\(name) (\(BrandBlocked.shortKey(address)))"
    }

    /// Names an antenna-only conversation, on this phone only. A blank name goes back to the
    /// one used in "Plus loin", or to the start of the address.
    func renameAntennaContact(_ peerID: PeerID, to name: String) {
        guard let address = BrandAntennaBlock.address(of: peerID) else { return }
        let typed = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(BrandNicknames.maxLength))
        let kept = typed.isEmpty ? BrandRequests.shared.roomName(of: address) : typed
        guard !isDemo else {
            antennaNames[peerID] = kept
            announceNames()
            return
        }
        do {
            var contacts = try keychain.contacts()
            guard contacts[peerID.id] != nil else { return }
            contacts[peerID.id]?.name = kept
            try keychain.saveContacts(contacts)
            publishContacts(contacts)
        } catch {
            SecureLogger.error("Contact name not saved: \(error)", category: .session)
        }
    }

    private func loadNames() {
        guard !namesLoaded, !wiped, let contacts = try? keychain.contacts() else { return }
        publishNames(contacts)
    }

    private func publishNames(_ stored: [String: BrandMeshContact]) {
        namesLoaded = true
        var names: [PeerID: String] = [:]
        for (contact, entry) in stored where contact.hasPrefix(BrandLXMFTransport.scannedPrefix) {
            if let peerID = BrandLXMFTransport.peerID(contact: contact), let name = entry.name { names[peerID] = name }
        }
        guard names != antennaNames else { return }
        antennaNames = names
        announceNames()
    }

    /// bitchat's list of conversations and its header read the names again. Later: this can run
    /// while the shared instance is still being made.
    private func announceNames() {
        DispatchQueue.main.async {
            NotificationCenter.default.post(name: Notification.Name("peerStatusUpdated"), object: nil)
        }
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

    /// Our address, so that two Meshmo exchange theirs over Bluetooth before either has an
    /// antenna. When the Keychain cannot be read, the next time the app comes forward tries again.
    private func prepareAddress() {
        guard Self.ownIdentity == nil, !wiped else { return }
        do {
            try Self.setOwn(keychain.loadOrCreateIdentity())
        } catch {
            SecureLogger.error("LXMF address not ready: \(error)", category: .session)
        }
    }

    private static func setOwn(_ identity: Data) throws {
        let publicKey = try BrandRNSIdentity.publicKey(identity)
        let address = BrandLXMFAddress(destinationHash: BrandLXMFAddressCodec.deliveryHash(publicKey), publicKey: publicKey)
        ownLock.withLock { own = (address, identity) }
    }

    /// Prepares our address, and starts the runtime once an antenna has been chosen: without
    /// one, LXMF has nothing to carry.
    func startIfConfigured() {
        #if DEBUG
        if BrandDemoLaunch.isEnabled { return }
        #endif
        prepareAddress()
        if antenna.rememberedAntenna != nil { start() }
    }

    #if DEBUG
    /// Demo mode (BrandDemo.swift): a linked antenna and a ready address, without Python,
    /// Bluetooth or radio.
    func showDemo(antennaName: String, battery: Int, airtime: Double) {
        antenna.demoAntenna = (UUID(uuidString: "7F3A0000-0000-4000-8000-00000000D3E0")!, antennaName)
        status = .running(address: String(repeating: "d3e0", count: 8))
        radioState = BrandAntennaRules.onlineState
        radioStats = BrandRadioStats(battery: battery, airtime: airtime)
    }
    #endif

    /// Only a failure before Python starts can be retried in this process.
    func startForRelay() {
        guard !wiped, status == .stopped || canRetryRelay else { return }
        if canRetryRelay { status = .stopped }
        start(keychain: keychain, forRelay: true)
    }

    /// Loads the identity (created on first use), then starts Python and the antenna link.
    func start(keychain: BrandMeshKeychain = BrandMeshKeychain(), radio: [String: Any] = [:], forRelay: Bool = false) {
        guard status == .stopped, !wiped else { return }
        if !forRelay { BrandRelay.shared.cancelRetry() }
        canRetryRelay = false
        self.keychain = keychain
        let identity: Data
        let contacts: [String: BrandMeshContact]
        let storage: URL
        do {
            identity = try keychain.loadOrCreateIdentity()
            try Self.setOwn(identity)
            contacts = try keychain.contacts()
            storage = try Self.storageDirectory()
        } catch {
            status = .failed("Keychain or storage unavailable: \(error)")
            // The relay owns its timer. Foreground notifications must not add another attempt.
            retriesStart = !forRelay
            canRetryRelay = forRelay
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

    #if DEBUG
    /// Test seam: links a contact (Noise static key) to their LXMF address in the Keychain,
    /// replacing an older one. Refused for a malformed address or one already linked to
    /// someone else. The app itself links contacts through `accept` and `openScanned`.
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

    /// Test seam: forgets what `bind` or `accept` recorded for a contact.
    func unbind(noiseKey: Data) throws {
        let contact = noiseKey.hexEncodedString()
        heard.removeValue(forKey: contact)
        var contacts = try keychain.contacts()
        contacts.removeValue(forKey: contact)
        try keychain.saveContacts(contacts)
        publishContacts(contacts)
    }
    #endif

    /// An address received through the exchange, signed for this session. Kept in memory,
    /// and in the Keychain only for a contact worth keeping (`isKept`, and `keepHeard` when
    /// that comes later), or once a message goes over the antenna (`keep`).
    func accept(_ exchange: BrandLXMFExchanger.Received) -> Bool {
        let contact = exchange.remoteStaticKey.hexEncodedString()
        let entry = BrandMeshContact(address: exchange.address.hex, publicKey: exchange.address.publicKey.hexEncodedString())
        do {
            var contacts = try keychain.contacts()
            guard !linkedElsewhere(entry.address, contact: contact, stored: contacts) else {
                SecureLogger.warning("LXMF address already linked to another contact", category: .session)
                return false
            }
            let joined = joinScannedConversation(exchange, stored: &contacts)
            if joined || contacts[contact] != nil || shouldStore(PeerID(hexData: exchange.remoteStaticKey), stored: contacts) {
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
        // They had written before we knew the address was theirs.
        if let request = BrandRequests.shared.waiting(entry.address) {
            join(request, to: PeerID(hexData: exchange.remoteStaticKey))
        }
        remember(entry, proof: [
            "signature": exchange.signature.hexEncodedString(),
            "sender": exchange.remoteStaticKey.hexEncodedString(),
            "recipient": exchange.localStaticKey.hexEncodedString(),
        ])
        return true
    }

    /// The person behind a scanned address turns out to be this Bluetooth contact, which their
    /// signature proves: the antenna conversation joins the Bluetooth one, so that there is only
    /// one. Without room to keep the contact, both stay as they are.
    private func joinScannedConversation(_ exchange: BrandLXMFExchanger.Received, stored contacts: inout [String: BrandMeshContact]) -> Bool {
        let scanned = BrandLXMFTransport.scannedPrefix + exchange.address.hex
        let contact = exchange.remoteStaticKey.hexEncodedString()
        guard contacts[scanned] != nil, contacts[contact] != nil || Self.hasRoomForExchanged(contacts) else { return false }
        contacts[scanned] = nil
        chatViewModel?.migratePrivateChat(from: PeerID(str: scanned), to: PeerID(hexData: exchange.remoteStaticKey))
        return true
    }

    /// Stores the addresses heard before their contact was worth keeping (`isKept`):
    /// the exchange comes first, and the address must outlive the app for the day of an antenna.
    func keepHeard() {
        guard !wiped else { return }
        for peerID in heard.keys.compactMap(BrandLXMFTransport.peerID(contact:)) where isKept(peerID) {
            keep(peerID)
        }
    }

    /// Stores a contact heard through the exchange, when there is room.
    private func keep(_ peerID: PeerID) {
        let matches = { (contact: String) in
            BrandLXMFTransport.peerID(contact: contact).map { $0 == peerID || $0.toShort() == peerID.toShort() } ?? false
        }
        guard let contact = heard.keys.first(where: matches), let entry = heard[contact] else { return }
        do {
            var contacts = try keychain.contacts()
            guard Self.hasRoomForExchanged(contacts) else { return }
            contacts[contact] = entry
            try keychain.saveContacts(contacts)
            // Dropped from `heard` only once the Keychain holds it: an address that could
            // not be saved stays usable while the app runs.
            heard.removeValue(forKey: contact)
        } catch {
            SecureLogger.error("LXMF address not saved: \(error)", category: .session)
        }
    }

    private func shouldStore(_ peerID: PeerID, stored: [String: BrandMeshContact]) -> Bool {
        Self.hasRoomForExchanged(stored) && isKept(peerID)
    }

    private func linkedElsewhere(_ address: String, contact: String, stored: [String: BrandMeshContact]) -> Bool {
        heard.merging(stored) { _, kept in kept }.contains {
            $0.key != contact && !$0.key.hasPrefix(BrandLXMFTransport.scannedPrefix) && $0.value.address == address
        }
    }

    private func publishContacts(_ stored: [String: BrandMeshContact]) {
        transport.setContacts(heard.merging(stored) { _, kept in kept }.mapValues(\.address))
        publishNames(stored)
    }

    /// Favorites, contacts verified by scan and contacts with a private conversation keep their
    /// exchanged address.
    private func isKept(_ peerID: PeerID) -> Bool {
        if let key = peerID.noiseKey, FavoritesPersistenceService.shared.isFavorite(key) { return true }
        guard let chatViewModel else { return false }
        if let key = peerID.noiseKey, chatViewModel.verifiedFingerprints.contains(key.sha256Fingerprint()) { return true }
        let chats = chatViewModel.privateChats
        return chats[peerID]?.isEmpty == false || chats[peerID.toShort()]?.isEmpty == false
    }

    /// A contact's name as the conversations show it.
    private func contactName(_ peerID: PeerID) -> String {
        if let key = peerID.noiseKey, let name = FavoritesPersistenceService.shared.getFavoriteStatus(for: key)?.peerNickname,
           !name.isEmpty {
            return name
        }
        let chats = chatViewModel?.privateChats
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
        BrandRelay.shared.wipe()
        BrandRoutes.shared.forget()
        BrandRoom.shared.forget()
        BrandRequests.shared.forget()
        antennaNames = [:]
        antenna.forget()
        keychain.destroy()
        heard.removeAll()
        pendingRemember.removeAll()
        transport.setContacts([:])
        transport.stop()
        Self.removeStorage()
        if status != .stopped { status = .failed("Wiped") }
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
            if let address = event["address"] as? String {
                status = event["prepared"] as? Bool == true ? .running(address: address) : .preparing(address: address)
            }
            pythonReady = true
            pendingRemember.forEach { BrandPythonRuntime.shared.send($0) }
            pendingRemember.removeAll()
            BrandRelay.shared.runtimeReady()
        case "start_failed":
            status = .failed(event["message"] as? String ?? "Reticulum did not start")
            SecureLogger.error("LXMF not started: \(event["message"] as? String ?? "")", category: .session)
        case "prepared":
            if case .preparing(let address) = status { status = .running(address: address) }
        case "radio":
            let state = event["state"] as? String ?? radioState
            let online = state == BrandAntennaRules.onlineState
            if !online, isRadioOnline { searchingSince = Date() }
            radioState = state
            if !online { radioStats = BrandRadioStats() }
            BrandRelay.shared.update()
            SecureLogger.info("Antenna: \(state) \(event["detail"] as? String ?? "")", category: .session)
        case "radio_stats":
            guard isRadioOnline else { break }
            radioStats = BrandRadioStats(battery: BrandAntennaRules.battery((event["battery"] as? NSNumber)?.intValue ?? -1),
                                         airtime: BrandAntennaRules.airtime((event["airtime"] as? NSNumber)?.doubleValue ?? -1))
        case "room_packet":
            if let data = (event["data"] as? String).flatMap({ Data(hexString: $0) }), BrandRoom.shared.receive(data),
               let author = BrandRoom.shared.messages.last?.address.hex {
                BrandRequests.shared.heard(author)
            }
        case "tunnel_out":
            if let direction = event["kind"] as? String, let peer = event["peer"] as? String,
               let packet = (event["data"] as? String).flatMap({ Data(hexString: $0) }) {
                BrandRelay.shared.send(direction: direction, peer: peer, packet: packet)
            }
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
