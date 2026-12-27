import BitFoundation
import BitLogger
import CryptoKit
import Foundation

/// An LXMF delivery address with the Reticulum public key behind it.
struct BrandLXMFAddress: Equatable {
    let destinationHash: Data
    let publicKey: Data

    /// 32 lowercase hex digits, as stored with the contacts.
    var hex: String { destinationHash.hexEncodedString() }
}

/// Reticulum identity operations with CryptoKit. A 64-byte private identity is the X25519
/// private key then the Ed25519 seed, as RNS.Identity.from_bytes reads it.
enum BrandRNSIdentity {
    static func publicKey(_ identity: Data) throws -> Data {
        let bytes = [UInt8](identity)
        let agreement = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: bytes[0..<32])
        let signing = try Curve25519.Signing.PrivateKey(rawRepresentation: bytes[32..<64])
        return agreement.publicKey.rawRepresentation + signing.publicKey.rawRepresentation
    }

    /// CryptoKit adds randomness to Ed25519: the signature differs from Reticulum's for the
    /// same input, and both verify.
    static func sign(_ data: Data, identity: Data) throws -> Data {
        try Curve25519.Signing.PrivateKey(rawRepresentation: identity.suffix(32)).signature(for: data)
    }

    static func verify(_ signature: Data, for data: Data, publicKey: Data) -> Bool {
        guard publicKey.count == 64,
              let signer = try? Curve25519.Signing.PublicKey(rawRepresentation: publicKey.suffix(32)) else { return false }
        return signer.isValidSignature(signature, for: data)
    }
}

/// Wire format v2 and QR form of the address exchange (docs/LXMF-ADDRESS-EXCHANGE.md),
/// identical to Android's MeshmoLxmfAddressCodec. The RNS identity signs its address
/// together with both Noise static keys of the session, so the address cannot be claimed
/// by someone else nor replayed in another session. Version 1 is ignored.
enum BrandLXMFAddressCodec {
    /// Noise payload type, unknown to BitChat clients, which drop it.
    static let type: UInt8 = 0xFA
    static let version: UInt8 = 0x02
    static let hashSize = 16
    static let keySize = 64
    static let signatureSize = 64
    static let noiseKeySize = 32
    static let size = 2 + hashSize + keySize + signatureSize
    private static let bindContext = Data("meshmo-lxmf-bind-v2".utf8)
    private static let qrPrefix = "meshmo://lxmf?"
    private static let deliveryNameHash = Data(SHA256.hash(data: Data("lxmf.delivery".utf8))).prefix(10)

    /// The bytes the identity signs.
    static func bindingData(sender: Data, recipient: Data, destinationHash: Data) -> Data {
        bindContext + sender + recipient + destinationHash
    }

    /// Our signed address for the session whose Noise static keys are `sender` (ours) and
    /// `recipient`; nil for keys of the wrong size.
    static func encode(identity: Data, sender: Data, recipient: Data) throws -> Data? {
        guard identity.count == 64, sender.count == noiseKeySize, recipient.count == noiseKeySize else { return nil }
        let publicKey = try BrandRNSIdentity.publicKey(identity)
        let hash = deliveryHash(publicKey)
        let signature = try BrandRNSIdentity.sign(bindingData(sender: sender, recipient: recipient, destinationHash: hash),
                                                  identity: identity)
        return Data([type, version]) + hash + publicKey + signature
    }

    /// Format checks only: exact size, type and version.
    static func isWellFormed(_ plaintext: Data) -> Bool {
        plaintext.count == size && plaintext.first == type && plaintext.dropFirst().first == version
    }

    /// The address when the packet is well formed, the hash is the key's delivery hash and
    /// the signature binds it to this session: `sender` is the static key of the session that
    /// decrypted the packet, `recipient` ours.
    static func decode(_ plaintext: Data, sender: Data, recipient: Data) -> BrandLXMFAddress? {
        guard isWellFormed(plaintext), sender.count == noiseKeySize, recipient.count == noiseKeySize else { return nil }
        let bytes = [UInt8](plaintext)
        let address = BrandLXMFAddress(destinationHash: Data(bytes[2..<(2 + hashSize)]),
                                       publicKey: Data(bytes[(2 + hashSize)..<(2 + hashSize + keySize)]))
        let signature = Data(bytes[(2 + hashSize + keySize)...])
        guard matches(address),
              BrandRNSIdentity.verify(signature, for: bindingData(sender: sender, recipient: recipient,
                                                                   destinationHash: address.destinationHash),
                                      publicKey: address.publicKey) else { return nil }
        return address
    }

    /// The signature of a valid packet, for Python to check again.
    static func signature(_ plaintext: Data) -> Data {
        plaintext.suffix(signatureSize)
    }

    /// Reticulum's lxmf.delivery destination hash for a 64-byte public key.
    static func deliveryHash(_ publicKey: Data) -> Data {
        let identityHash = Data(SHA256.hash(data: publicKey)).prefix(hashSize)
        return Data(SHA256.hash(data: deliveryNameHash + identityHash)).prefix(hashSize)
    }

    static func matches(_ address: BrandLXMFAddress) -> Bool {
        address.publicKey.count == keySize && deliveryHash(address.publicKey) == address.destinationHash
    }

    static func qr(_ address: BrandLXMFAddress) -> String {
        qrPrefix + "d=" + address.hex + "&k=" + address.publicKey.hexEncodedString()
    }

    /// Parses meshmo://lxmf?d=<32 hex>&k=<128 hex>; nil unless well formed and consistent.
    static func parseQr(_ text: String) -> BrandLXMFAddress? {
        guard text.hasPrefix(qrPrefix) else { return nil }
        let fields = text.dropFirst(qrPrefix.count).split(separator: "&", omittingEmptySubsequences: false)
            .map { $0.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false).map(String.init) }
        guard fields.count == 2, fields.allSatisfy({ $0.count == 2 }) else { return nil }
        let values = Dictionary(fields.map { ($0[0], $0[1]) }, uniquingKeysWith: { first, _ in first })
        guard Set(values.keys) == ["d", "k"],
              let d = values["d"], d.count == hashSize * 2, d.allSatisfy(\.isHexDigit),
              let k = values["k"], k.count == keySize * 2, k.allSatisfy(\.isHexDigit),
              let hash = Data(hexString: d), let key = Data(hexString: k) else { return nil }
        let address = BrandLXMFAddress(destinationHash: hash, publicKey: key)
        return matches(address) ? address : nil
    }
}

/// Sends our address for each Noise session generation and peer, and handles at most one
/// received exchange per peer and generation.
///
/// Nothing acknowledges an exchange, and one can be lost (a session opens on our side before
/// the peer can decrypt). It is therefore sent `maxSends` times, spaced by `retryDelays`, and
/// one time less once the peer's own exchange has come through. The receiver ignores the
/// copies. Same rule as Android.
final class BrandLXMFExchanger: @unchecked Sendable {
    /// An established Noise session: its generation and the peer's static key.
    struct Session: Equatable {
        let generation: UUID
        let remoteStaticKey: Data
    }

    /// The Noise transport, narrowed for tests.
    protocol Link: AnyObject {
        func session(for peerID: PeerID) -> Session?
        /// Our Noise static public key.
        var localStaticKey: Data { get }
        func send(_ plaintext: Data, to peerID: PeerID, sessionGeneration: UUID)
    }

    /// An address that verified, with the Noise static key it is bound to and the proof.
    struct Received: Equatable {
        let address: BrandLXMFAddress
        let remoteStaticKey: Data
        let localStaticKey: Data
        let signature: Data
    }

    static let maxSends = 3
    /// Wait after the first send, then after the second.
    static let retryDelays: [TimeInterval] = [15, 60]

    private let sent: Sends
    private let received: Claims

    init(capacity: Int = 512, now: @escaping () -> TimeInterval = { ProcessInfo.processInfo.systemUptime }) {
        sent = Sends(capacity: capacity, now: now)
        received = Claims(capacity: capacity)
    }

    /// True when our address, signed by `identity`, left for `peerID` now.
    @discardableResult
    func offer(_ link: Link, to peerID: PeerID, identity: Data?) -> Bool {
        guard let identity, let session = link.session(for: peerID) else { return false }
        let key = Self.key(peerID, session.generation)
        guard sent.claim(key, limit: received.contains(key) ? Self.maxSends - 1 : Self.maxSends),
              let packet = try? BrandLXMFAddressCodec.encode(identity: identity, sender: link.localStaticKey,
                                                             recipient: session.remoteStaticKey) else { return false }
        link.send(packet, to: peerID, sessionGeneration: session.generation)
        return true
    }

    /// An exchange decrypted by the session of `generation`. Only the first well-formed one
    /// per peer and generation is looked at; nil unless it verifies against that session.
    func receive(_ link: Link, _ plaintext: Data, from peerID: PeerID, generation: UUID) -> Received? {
        guard BrandLXMFAddressCodec.isWellFormed(plaintext), received.claim(Self.key(peerID, generation)),
              let session = link.session(for: peerID), session.generation == generation else { return nil }
        let local = link.localStaticKey
        guard let address = BrandLXMFAddressCodec.decode(plaintext, sender: session.remoteStaticKey, recipient: local) else {
            return nil
        }
        return Received(address: address, remoteStaticKey: session.remoteStaticKey, localStaticKey: local,
                        signature: BrandLXMFAddressCodec.signature(plaintext))
    }

    func clear() {
        sent.clear()
        received.clear()
    }

    private static func key(_ peerID: PeerID, _ generation: UUID) -> String {
        peerID.toShort().id + ":" + generation.uuidString
    }

    /// How often our address left for each key and when, the oldest key forgotten past `capacity`.
    private final class Sends: @unchecked Sendable {
        private let capacity: Int
        private let now: () -> TimeInterval
        private let lock = NSLock()
        private var order: [String] = []
        private var sends: [String: (count: Int, last: TimeInterval)] = [:]

        init(capacity: Int, now: @escaping () -> TimeInterval) {
            self.capacity = capacity
            self.now = now
        }

        func claim(_ key: String, limit: Int) -> Bool {
            lock.withLock {
                let time = now()
                if let earlier = sends[key] {
                    guard earlier.count < limit, time - earlier.last >= BrandLXMFExchanger.retryDelays[earlier.count - 1] else { return false }
                    sends[key] = (earlier.count + 1, time)
                    return true
                }
                sends[key] = (1, time)
                order.append(key)
                if order.count > capacity { sends[order.removeFirst()] = nil }
                return true
            }
        }

        func clear() {
            lock.withLock {
                order.removeAll()
                sends.removeAll()
            }
        }
    }

    /// Keys seen once, the oldest forgotten past `capacity`.
    private final class Claims: @unchecked Sendable {
        private let capacity: Int
        private let lock = NSLock()
        private var order: [String] = []
        private var keys: Set<String> = []

        init(capacity: Int) {
            self.capacity = capacity
        }

        func contains(_ key: String) -> Bool {
            lock.withLock { keys.contains(key) }
        }

        func claim(_ key: String) -> Bool {
            lock.withLock {
                guard keys.insert(key).inserted else { return false }
                order.append(key)
                if order.count > capacity { keys.remove(order.removeFirst()) }
                return true
            }
        }

        func clear() {
            lock.withLock {
                order.removeAll()
                keys.removeAll()
            }
        }
    }
}

/// Address exchange inside BitChat Noise sessions over Bluetooth. Never over Nostr.
final class BrandLXMFExchange: @unchecked Sendable {
    static let shared = BrandLXMFExchange()

    private let exchanger = BrandLXMFExchanger()
    private let queue = DispatchQueue(label: "app.meshmo.lxmf-exchange")
    private weak var mesh: BLEService?
    private var timer: DispatchSourceTimer?

    private final class BLELink: BrandLXMFExchanger.Link {
        let mesh: BLEService
        init(_ mesh: BLEService) { self.mesh = mesh }
        func session(for peerID: PeerID) -> BrandLXMFExchanger.Session? {
            mesh.brandNoiseSession(for: peerID).map { .init(generation: $0.generation, remoteStaticKey: $0.remoteStaticKey) }
        }
        var localStaticKey: Data { mesh.brandNoiseStaticPublicKey() }
        func send(_ plaintext: Data, to peerID: PeerID, sessionGeneration: UUID) {
            mesh.brandSendNoisePlaintext(plaintext, to: peerID, sessionGeneration: sessionGeneration)
        }
    }

    /// Called by BLENoisePacketHandler on decrypted plaintext, before NoisePayloadType decoding.
    /// Every version of the brand type stops here; only v2 is read.
    static func isExchange(_ plaintext: Data) -> Bool {
        plaintext.first == BrandLXMFAddressCodec.type
    }

    /// Checks every 2 seconds for a peer with an established session to send our address to and
    /// for a received address to store, and starts antenna sharing.
    func start(mesh: BLEService) {
        // Antenna sharing (BrandRelay.swift) rides the same Noise sessions.
        DispatchQueue.main.async {
            MainActor.assumeIsolated { BrandRelay.shared.start(mesh: mesh) }
        }
        queue.async { [self] in
            self.mesh = mesh
            guard timer == nil else { return }
            let timer = DispatchSource.makeTimerSource(queue: queue)
            timer.schedule(deadline: .now() + 2, repeating: 2)
            timer.setEventHandler { [weak self] in
                self?.offerToAll()
                DispatchQueue.main.async {
                    MainActor.assumeIsolated { BrandMesh.shared.keepHeard() }
                }
            }
            timer.resume()
            self.timer = timer
        }
    }

    private func offerToAll() {
        guard let mesh, let identity = BrandMesh.ownIdentity else { return }
        let link = BLELink(mesh)
        for peerID in mesh.brandReachablePeers() {
            exchanger.offer(link, to: peerID, identity: identity)
        }
    }

    /// A peer's address, decrypted by the session of `sessionGeneration`: checked against
    /// that session's keys, bound to the peer's Noise static key, then answered once.
    func received(_ plaintext: Data, from peerID: PeerID, sessionGeneration: UUID) {
        queue.async { [self] in
            guard let mesh else { return }
            let link = BLELink(mesh)
            guard let exchange = exchanger.receive(link, plaintext, from: peerID, generation: sessionGeneration) else {
                SecureLogger.warning("Dropping LXMF address from \(peerID.id.prefix(8))…", category: .session)
                return
            }
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard BrandMesh.shared.accept(exchange) else { return }
                    self.queue.async {
                        self.exchanger.offer(link, to: peerID, identity: BrandMesh.ownIdentity)
                    }
                }
            }
        }
    }

    /// Panic wipe: forget which sessions carried the address.
    func forget() {
        exchanger.clear()
    }
}

extension BLEService {
    /// Everyone on the Bluetooth mesh, in direct range or through relays.
    /// `getPeerNicknames` only lists the people in direct range.
    func brandReachablePeers() -> [PeerID] {
        currentPeerSnapshots().map(\.peerID).filter { isPeerReachable($0) }
    }
}
