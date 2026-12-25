import CryptoKit
import Foundation
import Security

/// A contact's LXMF address, with the Reticulum public key (hex) when it came from the
/// address exchange or a QR code.
struct BrandMeshContact: Codable, Equatable {
    var address: String
    var publicKey: String?
    /// The name given here to an antenna-only conversation; nil shows the start of the address.
    var name: String?
}

/// LXMF identity and contact addresses, stored like the history key (BrandPrivateArchive.swift):
/// generic-password items of the app's Keychain service, on this device only, readable after
/// the first unlock. A read error never leads to a replacement. The panic wipe removes them
/// with every other item of the service (KeychainManager.deleteAllKeychainData).
final class BrandMeshKeychain {
    private static let identityAccount = "passmot.lxmf-identity.v1"
    private static let contactsAccount = "passmot.lxmf-contacts.v1"
    private static let routesAccount = "passmot.lxmf-routes.v1"
    private static let roomBlockedAccount = "passmot.room-blocked.v1"
    private static let roomBlockedNotesAccount = "passmot.room-blocked-notes.v1"
    private static let requestsAccount = "passmot.lxmf-requests.v1"
    private static let groupDeparturesAccount = "passmot.group-departures.v1"

    enum StorageError: Error {
        case keychain(OSStatus)
        case invalidItem
    }

    let service: String

    init(service: String = BrandConfig.keychainService) {
        self.service = service
    }

    /// The 64-byte private key of a Reticulum identity: X25519 key, then Ed25519 seed.
    func loadOrCreateIdentity() throws -> Data {
        if let stored = try read(Self.identityAccount) {
            guard stored.count == 64 else { throw StorageError.invalidItem }
            return stored
        }
        var key = Curve25519.KeyAgreement.PrivateKey().rawRepresentation
        key.append(Curve25519.Signing.PrivateKey().rawRepresentation)
        let status = add(Self.identityAccount, key)
        if status == errSecDuplicateItem, let stored = try read(Self.identityAccount), stored.count == 64 {
            return stored
        }
        guard status == errSecSuccess else { throw StorageError.keychain(status) }
        return key
    }

    /// Contact key → LXMF address. The key is the contact's Noise static key (hex), or
    /// `lxmf_<address>` for an address scanned from a QR code.
    func contacts() throws -> [String: BrandMeshContact] {
        try decoded(Self.contactsAccount) ?? [:]
    }

    func saveContacts(_ contacts: [String: BrandMeshContact]) throws {
        try write(Self.contactsAccount, JSONEncoder().encode(contacts))
    }

    /// Message id → stored delivery route (BrandRoutes.swift).
    func routes() throws -> [String: String] {
        try decoded(Self.routesAccount) ?? [:]
    }

    func saveRoutes(_ routes: [String: String]) throws {
        try write(Self.routesAccount, JSONEncoder().encode(routes))
    }

    /// Public keys (hex) blocked in the antenna room (BrandRoom.swift).
    func roomBlocked() throws -> [String] {
        try decoded(Self.roomBlockedAccount) ?? []
    }

    func saveRoomBlocked(_ keys: [String]) throws {
        try write(Self.roomBlockedAccount, JSONEncoder().encode(keys))
    }

    /// Public key (hex) → name and origin of an antenna block, for the blocked people screen.
    func roomBlockedNotes() throws -> [String: BrandAntennaBlockNote] {
        try decoded(Self.roomBlockedNotesAccount) ?? [:]
    }

    func saveRoomBlockedNotes(_ notes: [String: BrandAntennaBlockNote]) throws {
        try write(Self.roomBlockedNotesAccount, JSONEncoder().encode(notes))
    }

    /// Messages by antenna from people who are not contacts (BrandRequests.swift).
    func requests() throws -> [BrandRequest] {
        try decoded(Self.requestsAccount) ?? []
    }

    func saveRequests(_ requests: [BrandRequest]) throws {
        try write(Self.requestsAccount, JSONEncoder().encode(requests))
    }

    /// Groups I left or was excluded from (BrandGroupSync.swift).
    func groupDepartures() throws -> [BrandGroupDeparture] {
        try decoded(Self.groupDeparturesAccount) ?? []
    }

    func saveGroupDepartures(_ departures: [BrandGroupDeparture]) throws {
        try write(Self.groupDeparturesAccount, JSONEncoder().encode(departures))
    }

    func destroy() {
        for account in [Self.identityAccount, Self.contactsAccount, Self.routesAccount, Self.roomBlockedAccount,
                        Self.roomBlockedNotesAccount, Self.requestsAccount, Self.groupDeparturesAccount] {
            SecItemDelete(query(account) as CFDictionary)
        }
    }

    private func decoded<T: Decodable>(_ account: String) throws -> T? {
        guard let data = try read(account) else { return nil }
        guard let value = try? JSONDecoder().decode(T.self, from: data) else { throw StorageError.invalidItem }
        return value
    }

    private func write(_ account: String, _ data: Data) throws {
        let update = SecItemUpdate(query(account) as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if update == errSecItemNotFound {
            let status = add(account, data)
            guard status == errSecSuccess else { throw StorageError.keychain(status) }
        } else if update != errSecSuccess {
            throw StorageError.keychain(update)
        }
    }

    private func query(_ account: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
    }

    private func read(_ account: String) throws -> Data? {
        var request = query(account)
        request[kSecReturnData as String] = true
        request[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        let status = SecItemCopyMatching(request as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess else { throw StorageError.keychain(status) }
        guard let data = result as? Data else { throw StorageError.invalidItem }
        return data
    }

    private func add(_ account: String, _ data: Data) -> OSStatus {
        var item = query(account)
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(item as CFDictionary, nil)
    }
}
