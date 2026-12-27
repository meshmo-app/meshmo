import BitFoundation
import BitLogger
import Foundation

/// A private message by antenna from an address linked to no conversation.
struct BrandLXMFStranger: Equatable {
    let address: BrandLXMFAddress
    let messageID: String
    let text: String
    let date: Date
}

/// Private messages over Reticulum/LXMF, through an RNode LoRa antenna: the message router's
/// transport after Bluetooth and before Nostr (ChatViewModelBootstrapper.swift).
///
/// A contact is reachable once its LXMF address is known (BrandMeshKeychain) and Reticulum
/// has a path to it. Messages keep their Bluetooth ID in the LXMF custom meta field
/// `passmot.message-id.v1`, so the conversation store keeps one copy when both networks
/// deliver. An LXMF delivery proof marks the message delivered.
///
/// The router stops at the first transport that knows the contact, and knowing an address does
/// not put the person in radio range. So this transport also hands the message to `internet`
/// when that one can deliver, as Android does, and what LXMF does not carry (read receipts,
/// favorites) goes there only.
final class BrandLXMFTransport: Transport, @unchecked Sendable {
    weak var delegate: BitchatDelegate?
    weak var eventDelegate: TransportEventDelegate?
    weak var peerEventsDelegate: TransportPeerEventsDelegate?

    /// The transport after this one in the router (Nostr).
    var internet: Transport?
    /// Called on the main queue when a path to a contact appears, and each time the contact is
    /// heard again, to flush its outbox.
    var onReachable: (@MainActor (PeerID) -> Void)?
    /// Called on the main queue when a private message goes to or comes from a contact.
    var onTraffic: (@MainActor (PeerID) -> Void)?

    private let lock = NSLock()
    private let sendCommand: ([String: Any]) -> Void
    private let nickname: @MainActor (PeerID) -> String?
    /// Authors blocked in the antenna room, by LXMF address.
    private let isBlocked: @MainActor (String) -> Bool
    /// Whether a conversation already holds this message, received over another network.
    private let isKnown: @MainActor (String) -> Bool
    /// Takes a message whose sender is linked to no conversation.
    private let onStranger: @MainActor (BrandLXMFStranger) -> Void
    /// Where the delivery routes are recorded.
    private let routes: @MainActor () -> BrandRoutes
    private var running = false
    private var localNickname = ""
    /// Stable (Noise key) peer ID → LXMF address, and the reverse.
    private var addresses: [PeerID: String] = [:]
    private var peers: [String: PeerID] = [:]
    private var reachable: Set<String> = []
    /// Reachable addresses Reticulum has a path to, not only an identity.
    private var routed: Set<String> = []
    /// Messages handed to LXMF that it has not answered yet.
    private var pending: [String: PeerID] = [:]

    init(sendCommand: @escaping ([String: Any]) -> Void = { BrandPythonRuntime.shared.send($0) },
         nickname: @escaping @MainActor (PeerID) -> String? = { peerID in
             peerID.noiseKey.flatMap { FavoritesPersistenceService.shared.getFavoriteStatus(for: $0)?.peerNickname }
                 ?? BrandMesh.shared.antennaSenderName(peerID)
         },
         isBlocked: @escaping @MainActor (String) -> Bool = { BrandRoom.shared.blockedAddresses.contains($0) },
         isKnown: @escaping @MainActor (String) -> Bool = {
             BrandMesh.shared.chatViewModel?.privateChatsContainMessage(withID: $0) ?? false
         },
         onStranger: @escaping @MainActor (BrandLXMFStranger) -> Void = { BrandRequests.shared.received($0) },
         routes: @escaping @MainActor () -> BrandRoutes = { BrandRoutes.shared }) {
        self.sendCommand = sendCommand
        self.nickname = nickname
        self.isBlocked = isBlocked
        self.isKnown = isKnown
        self.onStranger = onStranger
        self.routes = routes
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
            routed.formIntersection(peers.keys)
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
                if known, event["routed"] as? Bool == true { routed.insert(address) } else { routed.remove(address) }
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
            routes().antennaResult(messageID, delivered: delivered, peer: peerID)
            guard delivered else { return }
            let status = DeliveryStatus.delivered(to: nickname(peerID) ?? Self.fallbackName(peerID), at: Date())
            eventDelegate?.didReceiveTransportEvent(.messageDeliveryStatusUpdated(messageID: messageID, status: status))
        case "stored":
            // A propagation node keeps it for the recipient, who has not received it yet: it stays
            // "on its way", and the router sends it again once the recipient is heard.
            guard let messageID = event["message_id"] as? String else { return }
            lock.withLock { _ = pending.removeValue(forKey: messageID) }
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
              lock.withLock({ running }),
              !isBlocked(source) else { return }
        // A date in the future is brought back to the time of reception.
        let date = min(Date(timeIntervalSince1970: timestamp), now)
        guard let peerID = lock.withLock({ peers[source] }) else {
            // The key that signed the message must be the one the address derives from.
            guard let key = (event["public_key"] as? String).flatMap({ Data(hexString: $0) }), key.count == 64,
                  BrandLXMFAddressCodec.deliveryHash(key).hexEncodedString() == source, !isKnown(messageID) else { return }
            onStranger(BrandLXMFStranger(address: BrandLXMFAddress(destinationHash: BrandLXMFAddressCodec.deliveryHash(key), publicKey: key),
                                         messageID: messageID, text: text, date: date))
            return
        }
        deliver(messageID, text: text, date: date, from: peerID)
    }

    /// A private message as bitchat keeps it, from a contact who has a conversation.
    @MainActor
    func message(_ messageID: String, text: String, date: Date, from peerID: PeerID) -> BitchatMessage {
        BitchatMessage(
            id: messageID,
            sender: nickname(peerID) ?? Self.fallbackName(peerID),
            content: text,
            timestamp: date,
            isRelay: false,
            isPrivate: true,
            recipientNickname: myNickname,
            senderPeerID: peerID
        )
    }

    /// Hands a received message to the conversation of `peerID`, also for a message request
    /// that turns out to come from a contact (BrandMesh).
    @MainActor
    func deliver(_ messageID: String, text: String, date: Date, from peerID: PeerID) {
        let message = message(messageID, text: text, date: date, from: peerID)
        // The route label goes only on a message the conversation took, not on a copy
        // already delivered over Bluetooth, which bitchat drops without saying so.
        guard !isKnown(messageID) else {
            onTraffic?(peerID)
            return
        }
        if let sink = eventDelegate as? SynchronousMessageTransportEventDelegate {
            guard sink.didReceiveTransportMessageSynchronously(message) else { return }
        } else {
            eventDelegate?.didReceiveTransportEvent(.messageReceived(message))
        }
        routes().receivedByAntenna(messageID, peer: peerID)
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

    /// The name of a contact who has none here. An antenna-only contact gets enough of its
    /// address to stay apart: bitchat joins recent conversations whose sender names are equal.
    static func fallbackName(_ peerID: PeerID) -> String {
        String(peerID.id.prefix(peerID.id.hasPrefix(scannedPrefix) ? scannedPrefix.count + 16 : 8))
    }

    /// Panic wipe: no more sending nor receiving in this process.
    func stop() {
        lock.withLock {
            running = false
            reachable.removeAll()
            routed.removeAll()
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

    /// Without a path, or the Internet, couriers get a copy too (MessageRouter).
    func canDeliverPromptly(to peerID: PeerID) -> Bool {
        let hasPath = lock.withLock {
            guard running, let stable = stablePeerID(peerID), let address = addresses[stable] else { return false }
            return routed.contains(address)
        }
        return hasPath || internet?.canDeliverPromptly(to: peerID) == true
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
        // The router sends again what is not confirmed yet. One LXMF send at a time per
        // message: a second one would end with the answer meant for the first.
        let address: String? = lock.withLock {
            guard running, let stable = stablePeerID(peerID), let address = addresses[stable],
                  pending[uuid.uuidString] == nil else { return nil }
            pending[uuid.uuidString] = stable
            return address
        }
        guard let address else { return }
        if let internet, internet.canDeliverPromptly(to: peerID) {
            internet.sendPrivateMessage(content, to: peerID, recipientNickname: recipientNickname, messageID: messageID)
        }
        DispatchQueue.main.async {
            MainActor.assumeIsolated {
                self.routes().antennaQueued(uuid.uuidString)
                self.onTraffic?(peerID)
            }
        }
        SecureLogger.debug("LXMF: sending PM id=\(messageID.prefix(8))…", category: .session)
        sendCommand(["cmd": "send", "address": address, "text": content, "message_id": uuid.uuidString])
    }

    // LXMF proofs already confirm delivery; read receipts and favorites do not travel over LXMF.
    func sendReadReceipt(_ receipt: ReadReceipt, to peerID: PeerID) {
        guard let internet, internet.isPeerReachable(peerID) else { return }
        internet.sendReadReceipt(receipt, to: peerID)
    }

    func sendFavoriteNotification(to peerID: PeerID, isFavorite: Bool) {
        guard let internet, internet.isPeerReachable(peerID) else { return }
        internet.sendFavoriteNotification(to: peerID, isFavorite: isFavorite)
    }
    func sendBroadcastAnnounce() {}
    func sendDeliveryAck(for messageID: String, to peerID: PeerID) {}
}
