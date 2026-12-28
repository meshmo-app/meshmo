import BitFoundation
import BitLogger
import Combine
import CryptoKit
import Foundation
import Security
import SQLite3
#if os(iOS)
import UIKit
#endif

/// Encrypted on-device history of private conversations, copied from the Android client's
/// `ConversationRepository` and `ConversationStorageCipher`.
///
/// - One SQLite row per message. The message is only stored as an AES-GCM envelope
///   (version byte, 12-byte nonce, ciphertext, 16-byte tag) authenticated with `message:<id>`.
/// - The AES key is derived inside the Secure Enclave when the device has one: the keychain
///   only holds a key blob that this device's Secure Enclave alone can use.
/// - Bounded like Android: 1,000 messages per conversation, 20,000 in total, 32 MB of payloads.
/// - A panic wipe destroys the key first, then empties and deletes the database.
/// - Every database access goes through one serial queue.
/// - At launch the history is read, decrypted and decoded on that queue, then restored on
///   the main thread in one pass.
///
/// Conversations are keyed by the person's stable identity: Bluetooth chats usually live under
/// a short ephemeral peer ID, which is mapped to the Noise-key peer ID upstream migrates back to
/// when the person returns.
@MainActor
final class BrandPrivateArchive: ObservableObject {
    static let shared = BrandPrivateArchive()

    /// True from `attach` until the saved conversations are in the store.
    @Published private(set) var isLoading = false

    private let database: BrandHistoryDatabase
    private weak var store: ConversationStore?
    var stablePeerID: (PeerID) -> PeerID? = { _ in nil }
    /// Ephemeral → stable mappings seen this session, kept after the peer leaves range.
    private var knownStableIDs: [PeerID: PeerID] = [:]
    private var cancellable: AnyCancellable?
    private var isRestoring = false
    /// Changes seen while the history loads, applied once it is restored; nil otherwise.
    private var earlyChanges: [ConversationChange]?
    /// Message ID → the saved conversation that holds it, so that a conversation changing peer
    /// ID writes only what is not saved under its key yet.
    private var savedKeys: [String: String] = [:]
    /// Waits for the first unlock after a restart of the phone, when the history was still closed.
    private var retry: AnyCancellable?
    /// Bumped by `wipe`: a history read before it is never restored.
    private var wipes = 0

    init(database: BrandHistoryDatabase = BrandHistoryDatabase()) {
        self.database = database
    }

    /// Called once the saved conversations are back.
    var onRestored: (() -> Void)?

    /// Mirrors each direct-chat change, and restores the saved conversations as soon as
    /// they are read.
    func attach(to store: ConversationStore, stablePeerID: @escaping (PeerID) -> PeerID?) {
        self.store = store
        self.stablePeerID = stablePeerID
        cancellable = store.changes.sink { [weak self] change in
            self?.handle(change)
        }
        isLoading = true
        earlyChanges = []
        load()
    }

    private func load(retrying: Bool = false) {
        let generation = wipes
        database.loadAll { [weak self] result in
            #if os(iOS)
            if result == nil, !retrying {
                DispatchQueue.main.async {
                    MainActor.assumeIsolated { self?.loadOnceUnlocked(generation: generation) }
                }
                return
            }
            #endif
            let saved = result ?? []
            // Still on the database queue: decoding stays off the main thread too.
            let restored = BrandRestoredHistory(saved)
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.restore(restored, generation: generation) }
            }
        }
    }

    #if os(iOS)
    /// iOS can start the app for Bluetooth before the phone is unlocked for the first time: the
    /// files are closed until then. Read again once; meanwhile changes wait in `earlyChanges`.
    private func loadOnceUnlocked(generation: Int) {
        guard generation == wipes else { return }
        let center = NotificationCenter.default
        retry = center.publisher(for: UIApplication.protectedDataDidBecomeAvailableNotification)
            .merge(with: center.publisher(for: UIApplication.didBecomeActiveNotification))
            .first()
            .sink { [weak self] _ in
                MainActor.assumeIsolated { self?.load(retrying: true) }
            }
        if UIApplication.shared.applicationState == .active {
            retry = nil
            load(retrying: true)
        }
    }
    #endif

    /// Waits for queued writes, e.g. when the app moves to the background.
    func saveNow() {
        database.waitForPendingWrites()
    }

    /// Destroys the history key, then the database.
    func wipe() {
        wipes += 1
        earlyChanges = nil
        isLoading = false
        knownStableIDs.removeAll()
        savedKeys.removeAll()
        retry = nil
        database.destroy()
        BrandPinnedChats.shared.clear()
        BrandGroupDepartures.shared.forget()
        BrandBadge.shared.clear()
        BrandReadReceipts.shared.forget()
    }

    private func handle(_ change: ConversationChange) {
        guard !isRestoring, let store else { return }
        if earlyChanges != nil {
            earlyChanges?.append(change)
            return
        }
        switch change {
        case .appended(let id, let message):
            persist(message, in: id)
        case .updated(let id, let messageID), .statusChanged(let id, let messageID, _):
            if let message = store.conversationsByID[id]?.message(withID: messageID) {
                persist(message, in: id)
            }
        case .migrated(_, let destination):
            // Migration moves messages without emitting `.appended`.
            guard let key = conversationKey(for: destination) else { return }
            for message in store.conversationsByID[destination]?.messages ?? [] where savedKeys[message.id] != key {
                persist(message, in: destination)
            }
        case .messageRemoved(let id, let messageID):
            guard conversationKey(for: id) != nil else { return }
            savedKeys[messageID] = nil
            database.deleteMessage(id: messageID)
        case .cleared(let id), .removed(let id):
            forgetIfGone(id)
        case .unreadChanged(let id, let isUnread):
            guard let key = conversationKey(for: id) else { return }
            database.setUnread(isUnread, conversationID: key)
        }
    }

    private func persist(_ message: BitchatMessage, in id: ConversationID) {
        guard let key = conversationKey(for: id),
              let payload = try? JSONEncoder().encode(message) else { return }
        savedKeys[message.id] = key
        database.upsert(
            messageID: message.id,
            conversationID: key,
            sentAt: Int64(message.timestamp.timeIntervalSince1970 * 1000),
            payload: payload
        )
    }

    /// Upstream removes the ephemeral or stable mirror of a chat after moving its messages
    /// to the other one; the saved conversation only goes once no mirror holds messages.
    private func forgetIfGone(_ id: ConversationID) {
        guard let store, let key = conversationKey(for: id) else { return }
        let stillHeld = store.conversationsByID.contains { otherID, conversation in
            otherID != id && !conversation.messages.isEmpty && conversationKey(for: otherID) == key
        }
        if !stillHeld {
            savedKeys = savedKeys.filter { $0.value != key }
            database.deleteConversation(id: key)
        }
    }

    /// The saved conversation a store conversation belongs to: the person's stable ID, nil for
    /// what is not archived (rooms, groups, someone whose stable ID is unknown).
    func conversationKey(for id: ConversationID) -> String? {
        guard case .direct(let handle) = id else { return nil }
        let peerID = handle.routingPeerID
        guard !peerID.isGroup else { return nil }
        if peerID.isNoiseKeyHex || peerID.isGeoDM || Self.isAntennaContact(peerID) { return peerID.id }
        if let stable = stablePeerID(peerID) {
            knownStableIDs[peerID] = stable
            return stable.id
        }
        return knownStableIDs[peerID]?.id
    }

    /// A conversation that only exists by antenna (`lxmf_<address>`): the address is its identity.
    private static func isAntennaContact(_ peerID: PeerID) -> Bool {
        let prefix = BrandLXMFTransport.scannedPrefix
        return peerID.id.hasPrefix(prefix) && BrandLXMFTransport.isAddress(String(peerID.id.dropFirst(prefix.count)))
    }

    private func restore(_ restored: BrandRestoredHistory, generation: Int) {
        // After a panic wipe, what was read before it stays gone.
        guard generation == wipes, let store else { return }
        isRestoring = true
        for saved in restored.conversations {
            let id = ConversationID.directPeer(PeerID(str: saved.conversationID))
            for message in saved.messages {
                savedKeys[message.id] = saved.conversationID
                _ = store.append(message, to: id)
            }
            if saved.isUnread {
                store.markUnread(id)
            }
        }
        isRestoring = false
        let waiting = earlyChanges ?? []
        earlyChanges = nil
        isLoading = false
        waiting.forEach(handle)
        onRestored?()
    }
}

/// Saved conversations decoded on the database queue, then handed to the main thread once.
private struct BrandRestoredHistory: @unchecked Sendable {
    struct Conversation {
        let conversationID: String
        let isUnread: Bool
        let messages: [BitchatMessage]
    }

    let conversations: [Conversation]

    init(_ saved: [BrandHistoryDatabase.SavedConversation]) {
        let decoder = JSONDecoder()
        conversations = saved.map { conversation in
            Conversation(
                conversationID: conversation.conversationID,
                isUnread: conversation.isUnread,
                messages: conversation.payloads.compactMap { try? decoder.decode(BitchatMessage.self, from: $0) }
            )
        }
    }
}

/// SQLite storage behind `BrandPrivateArchive`. Every method runs on `queue`.
final class BrandHistoryDatabase: @unchecked Sendable {
    struct SavedConversation: Sendable {
        let conversationID: String
        let isUnread: Bool
        let payloads: [Data]
    }

    private static let maxMessagesPerConversation = 1_000
    private static let maxMessagesTotal = 20_000
    private static let maxPayloadBytes: Int64 = 32 * 1024 * 1024
    private static let pruneInterval = 64
    private static let schemaVersion: Int32 = 1

    private let queue = DispatchQueue(label: "passmot.private-history")
    private let cipher: BrandHistoryCipher
    private let storageURL: URL?
    private var db: OpaquePointer?
    private var writesSinceGlobalPrune = 0
    /// One log line per run of failed encryptions, not one per message.
    private var encryptionFailing = false

    init(url: URL? = BrandHistoryDatabase.databaseURL(), cipher: BrandHistoryCipher = BrandHistoryCipher()) {
        self.storageURL = url
        self.cipher = cipher
    }

    func close() {
        queue.sync {
            if let db { sqlite3_close(db) }
            db = nil
        }
    }

    deinit {
        if let db { sqlite3_close(db) }
    }

    func loadAll() -> [SavedConversation] {
        queue.sync { load() }
    }

    /// Reads and decrypts everything, then calls `completion` on the database queue, with nil
    /// when the database cannot be opened.
    func loadAll(then completion: @escaping @Sendable ([SavedConversation]?) -> Void) {
        queue.async { [self] in completion(openIfNeeded() ? load() : nil) }
    }

    private func load() -> [SavedConversation] {
        guard openIfNeeded() else { return [] }
        var unread: [String: Bool] = [:]
        query("SELECT conversation_id, is_unread FROM conversations") { row in
            unread[Self.text(row, 0)] = sqlite3_column_int(row, 1) != 0
        }
        var payloads: [String: [Data]] = [:]
        var order: [String] = []
        var unreadable = 0
        var lastError: Error?
        var keyChecked = false
        var keyError: Error?
        query(
            "SELECT message_id, conversation_id, payload_ciphertext FROM private_messages "
                + "ORDER BY sent_at, arrival_sequence"
        ) { row in
            let messageID = Self.text(row, 0)
            let conversationID = Self.text(row, 1)
            guard let envelope = Self.blob(row, 2) else { return }
            // A key that cannot be read fails once here, not at every message.
            if !keyChecked {
                keyChecked = true
                do { try cipher.unlock() } catch { keyError = error }
            }
            if let keyError {
                unreadable += 1
                lastError = keyError
                return
            }
            let plain: Data
            do {
                plain = try cipher.decrypt(envelope, associatedData: Self.messageAad(messageID))
            } catch {
                unreadable += 1
                lastError = error
                return
            }
            if payloads[conversationID] == nil { order.append(conversationID) }
            payloads[conversationID, default: []].append(plain)
        }
        if let lastError {
            SecureLogger.error("History: \(unreadable) saved messages not decrypted: \(lastError)", category: .session)
        }
        return order.map {
            SavedConversation(conversationID: $0, isUnread: unread[$0] ?? false, payloads: payloads[$0] ?? [])
        }
    }

    func upsert(messageID: String, conversationID: String, sentAt: Int64, payload: Data) {
        queue.async { [self] in
            guard openIfNeeded() else { return }
            let envelope: Data
            do {
                envelope = try cipher.encrypt(payload, associatedData: Self.messageAad(messageID))
                encryptionFailing = false
            } catch {
                if !encryptionFailing {
                    SecureLogger.error("History: message not encrypted, not saved: \(error)", category: .session)
                }
                encryptionFailing = true
                return
            }
            let now = Int64(Date().timeIntervalSince1970 * 1000)
            transaction {
                execute(
                    "INSERT INTO conversations (conversation_id, is_unread, created_at, updated_at) "
                        + "VALUES (?, 0, ?, ?) ON CONFLICT(conversation_id) DO UPDATE SET updated_at = excluded.updated_at",
                    .text(conversationID), .int(now), .int(now)
                )
                execute(
                    "INSERT INTO private_messages (message_id, conversation_id, sent_at, received_at, payload_ciphertext) "
                        + "VALUES (?, ?, ?, ?, ?) ON CONFLICT(message_id) DO UPDATE SET "
                        + "conversation_id = excluded.conversation_id, payload_ciphertext = excluded.payload_ciphertext",
                    .text(messageID), .text(conversationID), .int(sentAt), .int(now), .blob(envelope)
                )
                execute(
                    "DELETE FROM private_messages WHERE conversation_id = ? AND arrival_sequence NOT IN "
                        + "(SELECT arrival_sequence FROM private_messages WHERE conversation_id = ? "
                        + "ORDER BY sent_at DESC, arrival_sequence DESC LIMIT \(Self.maxMessagesPerConversation))",
                    .text(conversationID), .text(conversationID)
                )
                execute("DELETE FROM conversations WHERE conversation_id NOT IN (SELECT conversation_id FROM private_messages)")
            }
            writesSinceGlobalPrune += 1
            if writesSinceGlobalPrune >= Self.pruneInterval {
                writesSinceGlobalPrune = 0
                pruneToRetentionLimits()
            }
        }
    }

    func deleteMessage(id: String) {
        queue.async { [self] in
            guard openIfNeeded() else { return }
            transaction {
                execute("DELETE FROM private_messages WHERE message_id = ?", .text(id))
                execute("DELETE FROM conversations WHERE conversation_id NOT IN (SELECT conversation_id FROM private_messages)")
            }
        }
    }

    func deleteConversation(id: String) {
        queue.async { [self] in
            guard openIfNeeded() else { return }
            execute("DELETE FROM conversations WHERE conversation_id = ?", .text(id))
        }
    }

    func setUnread(_ isUnread: Bool, conversationID: String) {
        queue.async { [self] in
            guard openIfNeeded() else { return }
            execute(
                "UPDATE conversations SET is_unread = ? WHERE conversation_id = ?",
                .int(isUnread ? 1 : 0), .text(conversationID)
            )
        }
    }

    func waitForPendingWrites() {
        queue.sync {}
    }

    /// Panic cleanup: destroy the only usable copy of the key, then the files.
    func destroy() {
        queue.sync {
            cipher.destroyKey()
            if db != nil {
                transaction {
                    execute("DELETE FROM private_messages")
                    execute("DELETE FROM conversations")
                    execute("DELETE FROM sqlite_sequence WHERE name = 'private_messages'")
                }
                execute("PRAGMA wal_checkpoint(TRUNCATE)")
                sqlite3_close(db)
                db = nil
            }
            guard let url = storageURL else { return }
            for suffix in ["", "-wal", "-shm"] {
                try? FileManager.default.removeItem(atPath: url.path + suffix)
            }
        }
    }

    // MARK: - Schema

    private func openIfNeeded() -> Bool {
        if db != nil { return true }
        guard let url = storageURL else { return false }
        let directory = url.deletingLastPathComponent()
        try? FileManager.default.createDirectory(
            at: directory,
            withIntermediateDirectories: true,
            attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication]
        )
        let flags = SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX
            | SQLITE_OPEN_FILEPROTECTION_COMPLETEUNTILFIRSTUSERAUTHENTICATION
        let opened = sqlite3_open_v2(url.path, &db, flags, nil)
        guard opened == SQLITE_OK else {
            Self.logFailure("open", opened)
            sqlite3_close(db)
            db = nil
            return false
        }
        // Like the Mesh folder (BrandMesh.swift): conversation IDs and times are readable
        // columns and the key never leaves this device, so the folder stays out of backups.
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var excluded = directory
        try? excluded.setResourceValues(values)
        execute("PRAGMA foreign_keys = ON")
        execute("PRAGMA auto_vacuum = INCREMENTAL")
        execute("PRAGMA secure_delete = ON")
        execute("PRAGMA journal_mode = WAL")
        var version: Int32 = 0
        query("PRAGMA user_version") { version = sqlite3_column_int($0, 0) }
        if version == 0 {
            transaction {
                execute(
                    """
                    CREATE TABLE IF NOT EXISTS conversations (
                        conversation_id TEXT COLLATE NOCASE PRIMARY KEY NOT NULL,
                        is_unread INTEGER NOT NULL DEFAULT 0,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """
                )
                execute(
                    """
                    CREATE TABLE IF NOT EXISTS private_messages (
                        arrival_sequence INTEGER PRIMARY KEY AUTOINCREMENT,
                        message_id TEXT UNIQUE NOT NULL,
                        conversation_id TEXT COLLATE NOCASE NOT NULL,
                        sent_at INTEGER NOT NULL,
                        received_at INTEGER NOT NULL,
                        payload_ciphertext BLOB NOT NULL,
                        FOREIGN KEY(conversation_id) REFERENCES conversations(conversation_id)
                            ON DELETE CASCADE ON UPDATE CASCADE
                    )
                    """
                )
                execute(
                    "CREATE INDEX IF NOT EXISTS idx_private_messages_conversation_arrival "
                        + "ON private_messages(conversation_id, arrival_sequence)"
                )
                execute("PRAGMA user_version = \(Self.schemaVersion)")
            }
        }
        return true
    }

    private func pruneToRetentionLimits() {
        transaction {
            var count: Int64 = 0
            var bytes: Int64 = 0
            query("SELECT COUNT(*), COALESCE(SUM(LENGTH(payload_ciphertext)), 0) FROM private_messages") { row in
                count = sqlite3_column_int64(row, 0)
                bytes = sqlite3_column_int64(row, 1)
            }
            while count > Int64(Self.maxMessagesTotal) || bytes > Self.maxPayloadBytes {
                var oldest: (sequence: Int64, size: Int64)?
                query(
                    "SELECT arrival_sequence, LENGTH(payload_ciphertext) FROM private_messages "
                        + "ORDER BY sent_at, arrival_sequence LIMIT 1"
                ) { row in
                    oldest = (sqlite3_column_int64(row, 0), sqlite3_column_int64(row, 1))
                }
                guard let oldest else { break }
                execute("DELETE FROM private_messages WHERE arrival_sequence = ?", .int(oldest.sequence))
                count -= 1
                bytes -= oldest.size
            }
            execute("DELETE FROM conversations WHERE conversation_id NOT IN (SELECT conversation_id FROM private_messages)")
        }
        execute("PRAGMA incremental_vacuum(128)")
    }

    static func databaseURL() -> URL? {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?
            .appendingPathComponent("passmot", isDirectory: true)
            .appendingPathComponent("private_conversations.db")
    }

    private static func messageAad(_ messageID: String) -> Data {
        Data("message:\(messageID)".utf8)
    }

    // MARK: - SQLite helpers

    private enum Value {
        case text(String)
        case int(Int64)
        case blob(Data)
    }

    private static var transient: sqlite3_destructor_type { unsafeBitCast(-1, to: sqlite3_destructor_type.self) }

    private func transaction(_ body: () -> Void) {
        execute("BEGIN IMMEDIATE")
        body()
        execute("COMMIT")
    }

    private func execute(_ sql: String, _ values: Value...) {
        run(sql, values) { statement in
            var status = sqlite3_step(statement)
            while status == SQLITE_ROW { status = sqlite3_step(statement) }
            if status != SQLITE_DONE { Self.logFailure(Self.verb(sql), status) }
        }
    }

    private func query(_ sql: String, _ values: Value..., row: (OpaquePointer) -> Void) {
        run(sql, values) { statement in
            var status = sqlite3_step(statement)
            while status == SQLITE_ROW {
                row(statement)
                status = sqlite3_step(statement)
            }
            if status != SQLITE_DONE { Self.logFailure(Self.verb(sql), status) }
        }
    }

    private func run(_ sql: String, _ values: [Value], _ body: (OpaquePointer) -> Void) {
        var statement: OpaquePointer?
        let prepared = sqlite3_prepare_v2(db, sql, -1, &statement, nil)
        guard prepared == SQLITE_OK, let statement else {
            Self.logFailure("prepare " + Self.verb(sql), prepared)
            return
        }
        defer { sqlite3_finalize(statement) }
        for (offset, value) in values.enumerated() {
            let index = Int32(offset + 1)
            switch value {
            case .text(let text):
                sqlite3_bind_text(statement, index, text, -1, Self.transient)
            case .int(let number):
                sqlite3_bind_int64(statement, index, number)
            case .blob(let data):
                _ = data.withUnsafeBytes {
                    sqlite3_bind_blob(statement, index, $0.baseAddress, Int32(data.count), Self.transient)
                }
            }
        }
        body(statement)
    }

    /// The first word of a statement ("INSERT", "DELETE"), all a log line says about it.
    private static func verb(_ sql: String) -> String {
        String(sql.prefix(while: { !$0.isWhitespace }))
    }

    /// SQLite's result code with its generic description: no statement text, no bound value.
    private static func logFailure(_ step: String, _ code: Int32) {
        SecureLogger.error("History database: \(step) failed, \(code) \(String(cString: sqlite3_errstr(code)))", category: .session)
    }

    private static func text(_ statement: OpaquePointer, _ column: Int32) -> String {
        sqlite3_column_text(statement, column).map { String(cString: $0) } ?? ""
    }

    private static func blob(_ statement: OpaquePointer, _ column: Int32) -> Data? {
        guard let bytes = sqlite3_column_blob(statement, column) else { return nil }
        return Data(bytes: bytes, count: Int(sqlite3_column_bytes(statement, column)))
    }
}

/// AES-GCM envelope with the same layout as Android's `AndroidConversationStorageCipher`.
final class BrandHistoryCipher {
    private static let envelopeVersion: UInt8 = 1
    private static let nonceBytes = 12
    private static let account = "passmot.private-history-key"

    private struct StoredKey: Codable {
        /// Secure Enclave key blob, usable only by this device's Secure Enclave.
        var secureEnclaveKey: Data?
        /// Public half of the agreement that derives the AES key with the enclave key.
        var agreementPublicKey: Data?
        /// Plain 256-bit key, only where the device has no Secure Enclave.
        var rawKey: Data?
    }

    private var cachedKey: SymmetricKey?
    private let service: String

    init(service: String = BrandConfig.keychainService) {
        self.service = service
    }

    enum StorageError: Error {
        case keychain(OSStatus)
        case invalidStoredKey
    }

    func encrypt(_ plaintext: Data, associatedData: Data) throws -> Data {
        let sealed = try AES.GCM.seal(plaintext, using: try key(createIfMissing: true), authenticating: associatedData)
        var envelope = Data([Self.envelopeVersion])
        envelope.append(sealed.nonce.withUnsafeBytes { Data($0) })
        envelope.append(sealed.ciphertext)
        envelope.append(sealed.tag)
        return envelope
    }

    func decrypt(_ envelope: Data, associatedData: Data) throws -> Data {
        guard envelope.count > 1 + Self.nonceBytes, envelope.first == Self.envelopeVersion else {
            throw CryptoKitError.incorrectParameterSize
        }
        let box = try AES.GCM.SealedBox(combined: envelope.dropFirst())
        return try AES.GCM.open(box, using: try key(createIfMissing: false), authenticating: associatedData)
    }

    /// Reads the key, so that a missing or unreadable one fails before any message is tried.
    func unlock() throws {
        _ = try key(createIfMissing: false)
    }

    func destroyKey() {
        cachedKey = nil
        SecItemDelete(keyQuery() as CFDictionary)
    }

    private func key(createIfMissing: Bool) throws -> SymmetricKey {
        if let cachedKey { return cachedKey }
        let key: SymmetricKey
        if let stored = try loadStoredKey() {
            key = try Self.symmetricKey(from: stored)
        } else if createIfMissing {
            let stored = try Self.makeStoredKey()
            key = try Self.symmetricKey(from: stored)
            try save(stored)
        } else {
            throw CryptoKitError.authenticationFailure
        }
        cachedKey = key
        return key
    }

    private static func makeStoredKey() throws -> StoredKey {
        if SecureEnclave.isAvailable {
            let enclaveKey = try SecureEnclave.P256.KeyAgreement.PrivateKey()
            let agreementKey = P256.KeyAgreement.PrivateKey()
            return StoredKey(
                secureEnclaveKey: enclaveKey.dataRepresentation,
                agreementPublicKey: agreementKey.publicKey.rawRepresentation
            )
        }
        return StoredKey(rawKey: SymmetricKey(size: .bits256).withUnsafeBytes { Data($0) })
    }

    private static func symmetricKey(from stored: StoredKey) throws -> SymmetricKey {
        if let rawKey = stored.rawKey { return SymmetricKey(data: rawKey) }
        guard let enclaveBlob = stored.secureEnclaveKey, let publicBlob = stored.agreementPublicKey else {
            throw CryptoKitError.incorrectKeySize
        }
        let enclaveKey = try SecureEnclave.P256.KeyAgreement.PrivateKey(dataRepresentation: enclaveBlob)
        let publicKey = try P256.KeyAgreement.PublicKey(rawRepresentation: publicBlob)
        return try enclaveKey.sharedSecretFromKeyAgreement(with: publicKey).hkdfDerivedSymmetricKey(
            using: SHA256.self,
            salt: Data(),
            sharedInfo: Data("passmot private history v1".utf8),
            outputByteCount: 32
        )
    }

    private func keyQuery() -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: Self.account,
        ]
    }

    private func loadStoredKey() throws -> StoredKey? {
        var query = keyQuery()
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        // Locked/inaccessible/corrupt is not absent. Never replace a key on a read error.
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess else { throw StorageError.keychain(status) }
        guard let data = result as? Data,
              let stored = try? PropertyListDecoder().decode(StoredKey.self, from: data) else {
            throw StorageError.invalidStoredKey
        }
        return stored
    }

    private func save(_ stored: StoredKey) throws {
        var add = keyQuery()
        add[kSecValueData as String] = try PropertyListEncoder().encode(stored)
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        // A concurrent writer must not replace an existing key either.
        let status = SecItemAdd(add as CFDictionary, nil)
        guard status == errSecSuccess else { throw StorageError.keychain(status) }
    }
}
