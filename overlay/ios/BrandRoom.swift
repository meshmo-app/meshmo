import BitLogger
import Combine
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

/// What the blocked people screen shows for an antenna block (BrandBlocked.swift). Kept
/// next to the blocked keys, on this device only.
struct BrandAntennaBlockNote: Codable, Equatable {
    /// The name shown when the block was made, nil when there was none.
    var name: String?
    /// Blocked from a private conversation by antenna rather than from the room.
    var fromConversation: Bool
}

/// Wire format v1 of the public antenna room (docs/PUBLIC-ROOM-ANTENNA.md), identical on Android.
enum BrandRoomCodec {
    static let version: UInt8 = 0x01
    static let maxPacket = 464
    static let maxText = 240
    static let maxNickname = BrandNicknameWire.roomBytes
    private static let context = Data("meshmo-room-v1".utf8)
    private static let keySize = 64
    private static let signatureSize = 64
    // Version byte, 16-byte id, 8-byte timestamp, public key, nickname length.
    private static let timestampOffset = 1 + 16
    private static let keyOffset = timestampOffset + 8
    private static let headerSize = keyOffset + keySize + 1

    struct Decoded: Equatable {
        let id: UUID
        let timestamp: UInt64
        let publicKey: Data
        let nickname: String
        let text: String
    }

    /// The nickname cut to 24 bytes without splitting a character.
    static func nicknameBytes(_ nickname: String) -> Data {
        Data(BrandNicknameWire.room(nickname).utf8)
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
              let body = body(publicKey: try BrandRNSIdentity.publicKey(identity), id: id, timestamp: timestamp,
                              nickname: nickname, text: text) else { return nil }
        return body + (try BrandRNSIdentity.sign(context + body, identity: identity))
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
        let publicKey = Data(bytes[keyOffset..<(keyOffset + keySize)])
        guard BrandRNSIdentity.verify(Data(bytes[textEnd...]), for: context + body, publicKey: publicKey),
              let nickname = String(bytes: bytes[headerSize..<textStart], encoding: .utf8),
              let text = String(bytes: bytes[textStart..<textEnd], encoding: .utf8) else { return nil }
        let id = UUID(uuid: (bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7], bytes[8],
                             bytes[9], bytes[10], bytes[11], bytes[12], bytes[13], bytes[14], bytes[15], bytes[16]))
        let timestamp = bytes[timestampOffset..<keyOffset].reduce(UInt64(0)) { $0 << 8 | UInt64($1) }
        return Decoded(id: id, timestamp: timestamp, publicKey: publicKey, nickname: nickname, text: text)
    }
}

/// A reply belongs to the submitted edit, even if the user types the same text again.
@MainActor
final class BrandRoomDraft: ObservableObject {
    @Published var text = "" { didSet { revision &+= 1 } }
    private var revision = 0

    func send(to room: BrandRoom, nickname: String, online: Bool, addressReady: Bool) {
        _ = room.send(text, nickname: nickname, online: online, addressReady: addressReady) { [weak self, revision] in
            guard let self, self.revision == revision else { return }
            self.text = ""
        }
    }
}

/// The public antenna room: reception rules, sending rules and the room's own block list.
/// Nothing is stored but the blocked keys (Keychain, removed by the panic wipe): the room
/// keeps what arrived while the app was listening.
@MainActor
final class BrandRoom: ObservableObject {
    static let shared = BrandRoom()

    /// A full message takes about 3 s of airtime (SF 11, 250 kHz): one every 30 s keeps the
    /// room under 10 % even without the antenna's own limit.
    static let sendInterval: TimeInterval = 30
    static let authorLimit = 10
    static let roomLimit = 30
    static let rateWindow: TimeInterval = 60
    /// An older message is refused, even once its id has left the memory of seen ids.
    static let maxDelay: TimeInterval = 10 * 60
    static let seenCapacity = 1000
    static let shownCapacity = 500
    static let noticeDuration: TimeInterval = 5
    private static let shortAddressLength = 4

    /// What the composer may do with a text, in Android's order (MeshmoRoomRules.Gate).
    enum Gate: Equatable { case ready, offline, preparing, empty, tooLong, command, wait }
    /// Why the last attempt to send was refused.
    enum Notice: Equatable { case command, wait, failed }

    @Published private(set) var messages: [BrandRoomMessage] = []
    @Published private(set) var blocked: Set<Data> = []
    /// Name and origin of each block made since notes exist; older blocks have none.
    @Published private(set) var blockedNotes: [Data: BrandAntennaBlockNote] = [:]
    @Published private(set) var notice: Notice?
    @Published private(set) var sending = false
    /// When the antenna took our last message, for the 30 s spacing.
    @Published private(set) var lastSent: Date?

    /// Our private identity, once the mesh runtime has loaded it.
    var identity: Data?
    private let sendPacket: (Data) -> Void
    private var keychain: BrandMeshKeychain?
    /// False until the stored item has been read: nothing is saved over a Keychain item that
    /// could not be read. The blocked keys and their notes are two items.
    private var storedBlocksLoaded = false
    private var storedNotesLoaded = false
    private var seen: [String] = []
    private var seenSet: Set<String> = []
    private var authorTimes: [Data: [Date]] = [:]
    private var roomTimes: [Date] = []
    private var pending: (message: BrandRoomMessage, onAccepted: (() -> Void)?)?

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

    /// The states the composer shows before any attempt to send: sending stays off during
    /// the 30 s wait, with a line that says so.
    static func blocksComposer(_ gate: Gate) -> Bool {
        gate == .offline || gate == .preparing || gate == .tooLong || gate == .wait
    }

    /// Name shown for a received message. Control and format characters (Unicode Cc and Cf,
    /// such as U+200B or U+202E) go. Nicknames are not unique: one equal, ignoring case, to
    /// ours or to a name in `contactNames` gets the start of the author's address, and an
    /// empty one is replaced by it.
    static func displayName(_ nickname: String, address: String, ownNickname: String?, contactNames: [String] = []) -> String {
        let clean = cleaned(nickname)
        let short = String(address.prefix(shortAddressLength))
        if clean.isEmpty { return short }
        let lowered = clean.lowercased()
        // The room cuts long names: one of ours arrives whole or cut.
        let taken = ([ownNickname ?? ""] + contactNames)
            .flatMap { [cleaned($0).lowercased(), cleaned(BrandNicknameWire.room($0)).lowercased()] }
            .filter { !$0.isEmpty }
        if taken.contains(where: { lowered == $0 || lowered.hasPrefix($0 + "#") }) { return "\(clean) (\(short))" }
        return clean
    }

    private static func cleaned(_ name: String) -> String {
        let scalars = name.unicodeScalars.filter {
            ![Unicode.GeneralCategory.control, .format].contains($0.properties.generalCategory)
        }
        return String(String.UnicodeScalarView(scalars)).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Name shown for any message of the room: ours, or its author's under the rules above.
    static func author(of message: BrandRoomMessage, ownNickname: String, contactNames: [String] = []) -> String {
        message.isMine ? ownNickname
            : displayName(message.nickname, address: message.address.hex, ownNickname: ownNickname, contactNames: contactNames)
    }

    /// Names a room nickname must not pass for: our favorites and the people in Bluetooth range.
    static func contactNames() -> [String] {
        let nearby = BrandMesh.shared.chatViewModel?.meshService.getPeerNicknames().values
        return FavoritesPersistenceService.shared.favorites.values.map(\.peerNickname) + (nearby.map(Array.init) ?? [])
    }

    /// LXMF addresses of the blocked authors: their private messages by antenna are dropped too.
    var blockedAddresses: Set<String> {
        Set(blocked.map { BrandLXMFAddressCodec.deliveryHash($0).hexEncodedString() })
    }

    func attach(_ keychain: BrandMeshKeychain) {
        self.keychain = keychain
        blocked = []
        blockedNotes = [:]
        storedBlocksLoaded = false
        storedNotesLoaded = false
        loadStoredBlocks()
    }

    /// Adds the stored blocks, then their notes, to the ones in memory, once each. After a
    /// Keychain read error the stored item stays as it is and the next block or unblock
    /// reads it again.
    private func loadStoredBlocks() {
        guard let keychain else { return }
        do {
            if !storedBlocksLoaded {
                blocked.formUnion(try keychain.roomBlocked().compactMap { Data(hexString: $0) })
                // Messages that arrived while the stored blocks were unknown.
                if messages.contains(where: { blocked.contains($0.publicKey) }) {
                    messages.removeAll { blocked.contains($0.publicKey) }
                }
                storedBlocksLoaded = true
            }
            if !storedNotesLoaded {
                for (hex, note) in try keychain.roomBlockedNotes() {
                    if let key = Data(hexString: hex), blocked.contains(key), blockedNotes[key] == nil { blockedNotes[key] = note }
                }
                storedNotesLoaded = true
            }
        } catch {
            SecureLogger.error("Blocked room authors not read: \(error)", category: .session)
        }
    }

    /// The blocked key behind an LXMF address, if its owner is blocked.
    func blockedKey(forAddress address: String) -> Data? {
        let address = address.lowercased()
        return blocked.first { BrandLXMFAddressCodec.deliveryHash($0).hexEncodedString() == address }
    }

    /// Applies the reception rules in the order of docs/PUBLIC-ROOM-ANTENNA.md; true when
    /// the message is shown. Only a shown message counts against the limits.
    @discardableResult
    func receive(_ data: Data, now: Date = Date()) -> Bool {
        guard let decoded = BrandRoomCodec.decode(data) else { return false }
        let id = decoded.id.uuidString
        let text = decoded.text.trimmingCharacters(in: .whitespacesAndNewlines)
        let sent = Date(timeIntervalSince1970: TimeInterval(decoded.timestamp) / 1000)
        guard !text.isEmpty, !seenSet.contains(id), now.timeIntervalSince(sent) <= Self.maxDelay,
              !blocked.contains(decoded.publicKey) else { return false }
        forgetOldTimes(now)
        guard (authorTimes[decoded.publicKey]?.count ?? 0) < Self.authorLimit, roomTimes.count < Self.roomLimit else {
            return false
        }
        remember(id)
        authorTimes[decoded.publicKey, default: []].append(now)
        roomTimes.append(now)
        // A date in the future is brought back to the time of reception.
        show(BrandRoomMessage(id: id, timestamp: min(sent, now), publicKey: decoded.publicKey,
                              nickname: decoded.nickname, text: text, isMine: false))
        return true
    }

    /// The gate only checks eligibility. Wait for sent(true) before clearing the composer.
    func send(_ text: String, nickname: String, online: Bool, addressReady: Bool,
              now: Date = Date(), onAccepted: (() -> Void)? = nil) -> Gate {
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
              let publicKey = try? BrandRNSIdentity.publicKey(identity) else {
            notice = .failed
            return gate
        }
        notice = nil
        sending = true
        remember(id.uuidString)
        let message = BrandRoomMessage(id: id.uuidString, timestamp: now, publicKey: publicKey,
                                       nickname: String(decoding: BrandRoomCodec.nicknameBytes(nickname), as: UTF8.self),
                                       text: trimmed, isMine: true)
        pending = (message, onAccepted)
        sendPacket(data)
        return gate
    }

    /// The antenna's answer to the last `send`.
    func sent(_ ok: Bool, now: Date = Date()) {
        sending = false
        guard let (message, onAccepted) = pending else { return }
        pending = nil
        if ok {
            lastSent = now
            show(message)
            onAccepted?()
        } else {
            notice = .failed
        }
    }

    func clearNotice() {
        notice = nil
    }

    /// Hides this author's messages, now and later, in the room and by antenna in private.
    /// The note keeps the name shown at that moment for the blocked people screen.
    func block(_ publicKey: Data, note: BrandAntennaBlockNote? = nil) {
        loadStoredBlocks()
        blocked.insert(publicKey)
        if let note { blockedNotes[publicKey] = note }
        messages.removeAll { $0.publicKey == publicKey }
        saveBlocked()
    }

    /// Shows this author's messages again from now on; the ones hidden while blocked stay gone.
    func unblock(_ publicKey: Data) {
        loadStoredBlocks()
        guard blocked.remove(publicKey) != nil else { return }
        blockedNotes.removeValue(forKey: publicKey)
        saveBlocked()
    }

    private func saveBlocked() {
        guard let keychain else { return }
        do {
            if storedBlocksLoaded {
                try keychain.saveRoomBlocked(blocked.map { $0.hexEncodedString() }.sorted())
            }
            if storedNotesLoaded {
                try keychain.saveRoomBlockedNotes(Dictionary(uniqueKeysWithValues: blockedNotes.map { ($0.key.hexEncodedString(), $0.value) }))
            }
        } catch {
            SecureLogger.error("Blocked room authors not saved: \(error)", category: .session)
        }
    }

    /// Panic wipe: the blocked keys go with the other Keychain items.
    func forget() {
        messages.removeAll()
        blocked.removeAll()
        blockedNotes.removeAll()
        seen.removeAll()
        seenSet.removeAll()
        authorTimes.removeAll()
        roomTimes.removeAll()
        lastSent = nil
        pending = nil
        sending = false
        notice = nil
        identity = nil
    }

    private func forgetOldTimes(_ now: Date) {
        let recent = { (date: Date) in now.timeIntervalSince(date) < Self.rateWindow }
        roomTimes = roomTimes.filter(recent)
        authorTimes = authorTimes.compactMapValues { times in
            let kept = times.filter(recent)
            return kept.isEmpty ? nil : kept
        }
    }

    private func remember(_ id: String) {
        guard seenSet.insert(id).inserted else { return }
        seen.append(id)
        if seen.count > Self.seenCapacity { seenSet.remove(seen.removeFirst()) }
    }

    #if DEBUG
    /// Demo mode (BrandDemo.swift): fictional messages, shown as received.
    func showDemo(_ messages: [BrandRoomMessage]) {
        self.messages = messages
    }
    #endif

    private func show(_ message: BrandRoomMessage) {
        messages.append(message)
        if messages.count > Self.shownCapacity { messages.removeFirst(messages.count - Self.shownCapacity) }
    }
}
