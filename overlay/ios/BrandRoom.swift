import Combine
import CryptoKit
import Foundation

/// One message of the public antenna room "Plus loin".
struct BrandRoomMessage: Identifiable, Equatable {
    let id: String
    let timestamp: Date
    /// The author's RNS public key: their identity in the room.
    let publicKey: Data
    let nickname: String
    let text: String
    let isMine: Bool

    /// The author's LXMF address, for "write privately".
    var address: BrandLXMFAddress {
        BrandLXMFAddress(destinationHash: BrandLXMFAddressCodec.deliveryHash(publicKey), publicKey: publicKey)
    }
}

/// Wire format v1 of the public antenna room (docs/PUBLIC-ROOM-ANTENNA.md), identical on Android.
enum BrandRoomCodec {
    static let version: UInt8 = 0x01
    static let maxPacket = 464
    static let maxText = 240
    static let maxNickname = 24
    private static let context = Data("meshmo-room-v1".utf8)
    private static let keySize = 64
    private static let signatureSize = 64
    private static let headerSize = 1 + 16 + 8 + keySize + 1

    struct Decoded: Equatable {
        let id: UUID
        let timestamp: UInt64
        let publicKey: Data
        let nickname: String
        let text: String
    }

    /// Our RNS public key: X25519 then Ed25519, from the 64-byte private identity.
    static func publicKey(identity: Data) throws -> Data {
        let bytes = [UInt8](identity)
        let agreement = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: bytes[0..<32])
        let signing = try Curve25519.Signing.PrivateKey(rawRepresentation: bytes[32..<64])
        return agreement.publicKey.rawRepresentation + signing.publicKey.rawRepresentation
    }

    /// The nickname cut to 24 bytes without splitting a character.
    static func nicknameBytes(_ nickname: String) -> Data {
        var result = Data()
        for character in nickname {
            let bytes = Data(String(character).utf8)
            guard result.count + bytes.count <= maxNickname else { break }
            result.append(bytes)
        }
        return result
    }

    /// The signed body without its signature; nil when the text is empty or too long.
    static func body(publicKey: Data, id: UUID, timestamp: UInt64, nickname: String, text: String) -> Data? {
        let textBytes = Data(text.utf8)
        guard (1...maxText).contains(textBytes.count), publicKey.count == keySize else { return nil }
        let nick = nicknameBytes(nickname)
        var body = Data([version])
        body.append(withUnsafeBytes(of: id.uuid) { Data($0) })
        body.append(withUnsafeBytes(of: timestamp.bigEndian) { Data($0) })
        body.append(publicKey)
        body.append(UInt8(nick.count))
        body.append(nick)
        body.append(textBytes)
        return body
    }

    static func encode(identity: Data, id: UUID, timestamp: UInt64, nickname: String, text: String) throws -> Data? {
        guard identity.count == 64,
              let body = body(publicKey: try publicKey(identity: identity), id: id, timestamp: timestamp,
                              nickname: nickname, text: text) else { return nil }
        let signing = try Curve25519.Signing.PrivateKey(rawRepresentation: identity.suffix(32))
        return body + (try signing.signature(for: context + body))
    }

    /// Checks the version, every length and the author's signature.
    static func decode(_ data: Data) -> Decoded? {
        let bytes = [UInt8](data)
        guard bytes.count <= maxPacket, bytes.count >= headerSize + 1 + signatureSize,
              bytes[0] == version else { return nil }
        let nickLength = Int(bytes[headerSize - 1])
        let textStart = headerSize + nickLength
        let textEnd = bytes.count - signatureSize
        guard nickLength <= maxNickname, (1...maxText).contains(textEnd - textStart) else { return nil }
        let body = Data(bytes[0..<textEnd])
        let publicKey = Data(bytes[25..<(25 + keySize)])
        guard let signer = try? Curve25519.Signing.PublicKey(rawRepresentation: publicKey.suffix(32)),
              signer.isValidSignature(Data(bytes[textEnd...]), for: context + body),
              let nickname = String(bytes: bytes[headerSize..<textStart], encoding: .utf8),
              let text = String(bytes: bytes[textStart..<textEnd], encoding: .utf8) else { return nil }
        let id = UUID(uuid: (bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7], bytes[8],
                             bytes[9], bytes[10], bytes[11], bytes[12], bytes[13], bytes[14], bytes[15], bytes[16]))
        let timestamp = bytes[17..<25].reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
        return Decoded(id: id, timestamp: timestamp, publicKey: publicKey, nickname: nickname, text: text)
    }
}

/// The public antenna room: reception rules, sending rules and the room's own block list.
/// Nothing is stored but the blocked keys (Keychain, removed by the panic wipe): the room
/// keeps what arrived while the app was listening.
@MainActor
final class BrandRoom: ObservableObject {
    static let shared = BrandRoom()

    static let sendInterval: TimeInterval = 5
    static let authorLimit = 10
    static let authorWindow: TimeInterval = 60
    static let seenCapacity = 1000
    static let shownCapacity = 500
    static let noticeDuration: TimeInterval = 5
    private static let shortAddress = 4

    /// What the composer may do with a text, in Android's order (MeshmoRoomRules.Gate).
    enum Gate: Equatable { case ready, offline, preparing, empty, tooLong, command, wait }
    /// Why the last attempt to send was refused.
    enum Notice: Equatable { case command, wait, failed }

    @Published private(set) var messages: [BrandRoomMessage] = []
    @Published private(set) var blocked: Set<Data> = []
    @Published private(set) var notice: Notice?
    @Published private(set) var sending = false

    /// Our private identity, once the mesh runtime has loaded it.
    var identity: Data?
    private let sendPacket: (Data) -> Void
    private var keychain: BrandMeshKeychain?
    private var seen: [String] = []
    private var seenSet: Set<String> = []
    private var authorTimes: [Data: [Date]] = [:]
    private var lastSent: Date?
    private var pending: BrandRoomMessage?

    init(sendPacket: @escaping (Data) -> Void = { BrandPythonRuntime.shared.send(["cmd": "room_send", "data": $0.hexEncodedString()]) }) {
        self.sendPacket = sendPacket
    }

    static func gate(_ text: String, online: Bool, addressReady: Bool, sinceLastSend: TimeInterval? = nil) -> Gate {
        if !online { return .offline }
        if !addressReady { return .preparing }
        if text.isEmpty { return .empty }
        // Over the limit the message is refused, never cut.
        if text.utf8.count > BrandRoomCodec.maxText { return .tooLong }
        // A command would otherwise be read by everyone in range.
        if text.hasPrefix("/") { return .command }
        if let sinceLastSend, sinceLastSend < sendInterval { return .wait }
        return .ready
    }

    /// The states the composer shows before any attempt to send.
    static func blocksComposer(_ gate: Gate) -> Bool {
        gate == .offline || gate == .preparing || gate == .tooLong
    }

    /// Name shown for a received message. Nicknames are not unique: one that would read as
    /// ours gets the start of the author's address, and an empty one is replaced by it.
    static func displayName(_ nickname: String, address: String, ownNickname: String?) -> String {
        let scalars = nickname.unicodeScalars.filter { !($0.value < 0x20 || (0x7F...0x9F).contains($0.value)) }
        let clean = String(String.UnicodeScalarView(scalars)).trimmingCharacters(in: .whitespacesAndNewlines)
        let short = String(address.prefix(shortAddress))
        if clean.isEmpty { return short }
        if let own = ownNickname, !own.isEmpty, clean == own || clean.hasPrefix(own + "#") { return "\(clean) (\(short))" }
        return clean
    }

    /// Name shown for any message of the room: ours, or its author's under the rules above.
    static func author(of message: BrandRoomMessage, ownNickname: String) -> String {
        message.isMine ? ownNickname : displayName(message.nickname, address: message.address.hex, ownNickname: ownNickname)
    }

    func attach(_ keychain: BrandMeshKeychain) {
        self.keychain = keychain
        blocked = Set(((try? keychain.roomBlocked()) ?? []).compactMap { Data(hexString: $0) })
    }

    /// Applies the reception rules; true when the message is shown.
    @discardableResult
    func receive(_ data: Data, now: Date = Date()) -> Bool {
        guard let decoded = BrandRoomCodec.decode(data) else { return false }
        let id = decoded.id.uuidString
        guard remember(id), !blocked.contains(decoded.publicKey) else { return false }
        var times = (authorTimes[decoded.publicKey] ?? []).filter { now.timeIntervalSince($0) < Self.authorWindow }
        guard times.count < Self.authorLimit else { return false }
        times.append(now)
        authorTimes[decoded.publicKey] = times
        let text = decoded.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return false }
        // A date in the future is brought back to the time of reception.
        let sent = Date(timeIntervalSince1970: TimeInterval(decoded.timestamp) / 1000)
        show(BrandRoomMessage(id: id, timestamp: min(sent, now), publicKey: decoded.publicKey,
                              nickname: decoded.nickname, text: text, isMine: false))
        return true
    }

    /// Hands our text to the antenna if the rules allow it; `.ready` means it left for the
    /// antenna, and the message shows once the antenna has taken it (`sent(_:)`).
    func send(_ text: String, nickname: String, online: Bool, addressReady: Bool, now: Date = Date()) -> Gate {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let gate = Self.gate(trimmed, online: online, addressReady: addressReady && identity != nil,
                             sinceLastSend: lastSent.map { now.timeIntervalSince($0) })
        switch gate {
        case .command: notice = .command
        case .wait: notice = .wait
        default: break
        }
        guard gate == .ready, let identity else { return gate }
        // The antenna has not answered the previous message yet.
        guard !sending else { return .wait }
        let id = UUID()
        guard let data = try? BrandRoomCodec.encode(identity: identity, id: id,
                                                    timestamp: UInt64(now.timeIntervalSince1970 * 1000),
                                                    nickname: nickname, text: trimmed),
              let publicKey = try? BrandRoomCodec.publicKey(identity: identity) else {
            notice = .failed
            return gate
        }
        notice = nil
        sending = true
        remember(id.uuidString)
        pending = BrandRoomMessage(id: id.uuidString, timestamp: now, publicKey: publicKey,
                                   nickname: String(decoding: BrandRoomCodec.nicknameBytes(nickname), as: UTF8.self),
                                   text: trimmed, isMine: true)
        sendPacket(data)
        return gate
    }

    /// The antenna's answer to the last `send`.
    func sent(_ ok: Bool, now: Date = Date()) {
        sending = false
        guard let message = pending else { return }
        pending = nil
        if ok {
            lastSent = now
            show(message)
        } else {
            notice = .failed
        }
    }

    func clearNotice() {
        notice = nil
    }

    /// Hides this author's messages, now and later.
    func block(_ publicKey: Data) {
        blocked.insert(publicKey)
        messages.removeAll { $0.publicKey == publicKey }
        try? keychain?.saveRoomBlocked(blocked.map { $0.hexEncodedString() }.sorted())
    }

    /// Panic wipe: the blocked keys go with the other Keychain items.
    func forget() {
        messages.removeAll()
        blocked.removeAll()
        seen.removeAll()
        seenSet.removeAll()
        authorTimes.removeAll()
        lastSent = nil
        pending = nil
        sending = false
        notice = nil
        identity = nil
    }

    @discardableResult
    private func remember(_ id: String) -> Bool {
        guard seenSet.insert(id).inserted else { return false }
        seen.append(id)
        if seen.count > Self.seenCapacity { seenSet.remove(seen.removeFirst()) }
        return true
    }

    private func show(_ message: BrandRoomMessage) {
        messages.append(message)
        if messages.count > Self.shownCapacity { messages.removeFirst(messages.count - Self.shownCapacity) }
    }
}
