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

/// Wire format v1 and QR form of the address exchange (docs/LXMF-ADDRESS-EXCHANGE.md),
/// identical to Android's MeshmoLxmfAddressCodec.
enum BrandLXMFAddressCodec {
    /// Noise payload type, unknown to BitChat clients, which drop it.
    static let type: UInt8 = 0xFA
    static let version: UInt8 = 0x01
    static let hashSize = 16
    static let keySize = 64
    static let size = 2 + hashSize + keySize
    private static let qrPrefix = "meshmo://lxmf?"
    private static let deliveryNameHash = Data(SHA256.hash(data: Data("lxmf.delivery".utf8))).prefix(10)

    static func encode(_ address: BrandLXMFAddress) -> Data {
        Data([type, version]) + address.destinationHash + address.publicKey
    }

    /// Format checks only; `matches` binds the hash to the key.
    static func decode(_ plaintext: Data) -> BrandLXMFAddress? {
        let bytes = [UInt8](plaintext)
        guard bytes.count == size, bytes[0] == type, bytes[1] == version else { return nil }
        return BrandLXMFAddress(destinationHash: Data(bytes[2..<(2 + hashSize)]),
                                publicKey: Data(bytes[(2 + hashSize)...]))
    }

    /// Reticulum's lxmf.delivery destination hash for a 64-byte public key.
    static func deliveryHash(_ publicKey: Data) -> Data {
        let identityHash = Data(SHA256.hash(data: publicKey)).prefix(hashSize)
        return Data(Data(SHA256.hash(data: deliveryNameHash + identityHash)).prefix(hashSize))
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

/// Sends our address at most once per Noise session generation and per peer. A received
/// exchange is answered through the same rule.
final class BrandLXMFExchanger: @unchecked Sendable {
    /// The Noise transport, narrowed for tests.
    protocol Link: AnyObject {
        func sessionGeneration(for peerID: PeerID) -> UUID?
        func send(_ plaintext: Data, to peerID: PeerID, sessionGeneration: UUID)
    }

    private let capacity: Int
    private let lock = NSLock()
    private var sent: [String] = []
    private var sentSet: Set<String> = []

    init(capacity: Int = 512) {
        self.capacity = capacity
    }

    /// True when the address left for `peerID` now.
    @discardableResult
    func offer(_ link: Link, to peerID: PeerID, own: BrandLXMFAddress?) -> Bool {
        guard let own, let generation = link.sessionGeneration(for: peerID), claim(peerID, generation) else {
            return false
        }
        link.send(BrandLXMFAddressCodec.encode(own), to: peerID, sessionGeneration: generation)
        return true
    }

    func clear() {
        lock.withLock {
            sent.removeAll()
            sentSet.removeAll()
        }
    }

    private func claim(_ peerID: PeerID, _ generation: UUID) -> Bool {
        let key = peerID.toShort().id + ":" + generation.uuidString
        return lock.withLock {
            guard sentSet.insert(key).inserted else { return false }
            sent.append(key)
            if sent.count > capacity { sentSet.remove(sent.removeFirst()) }
            return true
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
        func sessionGeneration(for peerID: PeerID) -> UUID? { mesh.brandNoiseSessionGeneration(for: peerID) }
        func send(_ plaintext: Data, to peerID: PeerID, sessionGeneration: UUID) {
            mesh.brandSendNoisePlaintext(plaintext, to: peerID, sessionGeneration: sessionGeneration)
        }
    }

    /// Called by BLENoisePacketHandler on decrypted plaintext, before NoisePayloadType decoding.
    static func isExchange(_ plaintext: Data) -> Bool {
        plaintext.first == BrandLXMFAddressCodec.type
    }

    /// Offers our address every 2 seconds to each peer with an established session.
    func start(mesh: BLEService) {
        queue.async { [self] in
            self.mesh = mesh
            guard timer == nil else { return }
            let timer = DispatchSource.makeTimerSource(queue: queue)
            timer.schedule(deadline: .now() + 2, repeating: 2)
            timer.setEventHandler { [weak self] in self?.offerToAll() }
            timer.resume()
            self.timer = timer
        }
    }

    private func offerToAll() {
        guard let mesh, let own = BrandMesh.ownAddress else { return }
        let link = BLELink(mesh)
        for peerID in mesh.getPeerNicknames().keys {
            exchanger.offer(link, to: peerID, own: own)
        }
    }

    /// A peer's address, authenticated by the Noise session that decrypted it: bound to the
    /// peer's Noise static key, then answered once for the current generation.
    func received(_ plaintext: Data, from peerID: PeerID) {
        guard let address = BrandLXMFAddressCodec.decode(plaintext), BrandLXMFAddressCodec.matches(address) else {
            SecureLogger.warning("Dropping malformed LXMF address from \(peerID.id.prefix(8))…", category: .session)
            return
        }
        queue.async { [self] in
            guard let mesh, let noiseKey = mesh.noiseSessionPublicKeyData(for: peerID) else { return }
            DispatchQueue.main.async {
                MainActor.assumeIsolated {
                    guard BrandMesh.shared.accept(address, forNoiseKey: noiseKey) else { return }
                    self.queue.async {
                        self.exchanger.offer(BLELink(mesh), to: peerID, own: BrandMesh.ownAddress)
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
