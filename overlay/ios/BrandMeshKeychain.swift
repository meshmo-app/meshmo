import CryptoKit
import Foundation
import Security

/// A contact's LXMF address, with the Reticulum public key (hex) when it came from the
/// address exchange or a QR code.
struct BrandMeshContact: Codable, Equatable {
    var address: String
    var publicKey: String?
}

/// LXMF identity and contact addresses, stored like the history key (BrandPrivateArchive.swift):
/// generic-password items of the app's Keychain service, on this device only, readable after
/// the first unlock. A read error never leads to a replacement. The panic wipe removes them
/// with every other item of the service (KeychainManager.deleteAllKeychainData).
final class BrandMeshKeychain {
    private static let identityAccount = "passmot.lxmf-identity.v1"
    private static let contactsAccount = "passmot.lxmf-contacts.v1"

    enum StorageError: Error {
        case keychain(OSStatus)
        case invalidItem
    }

    private let service: String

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

    /// Noise static key (hex) of a contact → that contact's LXMF address.
    func contacts() throws -> [String: BrandMeshContact] {
        guard let data = try read(Self.contactsAccount) else { return [:] }
        guard let contacts = try? JSONDecoder().decode([String: BrandMeshContact].self, from: data) else {
            throw StorageError.invalidItem
        }
        return contacts
    }

    func saveContacts(_ contacts: [String: BrandMeshContact]) throws {
        let data = try JSONEncoder().encode(contacts)
        let update = SecItemUpdate(query(Self.contactsAccount) as CFDictionary,
                                   [kSecValueData as String: data] as CFDictionary)
        if update == errSecItemNotFound {
            let status = add(Self.contactsAccount, data)
            guard status == errSecSuccess else { throw StorageError.keychain(status) }
        } else if update != errSecSuccess {
            throw StorageError.keychain(update)
        }
    }

    func destroy() {
        SecItemDelete(query(Self.identityAccount) as CFDictionary)
        SecItemDelete(query(Self.contactsAccount) as CFDictionary)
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
