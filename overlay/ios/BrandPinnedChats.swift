import Foundation

/// Conversations pinned to the top of the home list, as on Android. bitchat iOS has no
/// pinning, so Meshmo keeps the set itself, keyed by `PeerListModel.brandIdentityKey`.
/// A panic wipe clears it with the private history.
@MainActor
final class BrandPinnedChats: ObservableObject {
    static let shared = BrandPinnedChats()

    private static let storageKey = "passmot.pinnedChats"
    @Published private(set) var keys: Set<String>

    private init() {
        keys = Set(UserDefaults.standard.stringArray(forKey: Self.storageKey) ?? [])
    }

    func isPinned(_ key: String) -> Bool { keys.contains(key) }

    func toggle(_ key: String) {
        if keys.contains(key) { keys.remove(key) } else { keys.insert(key) }
        UserDefaults.standard.set(Array(keys), forKey: Self.storageKey)
    }

    func clear() {
        keys.removeAll()
        UserDefaults.standard.removeObject(forKey: Self.storageKey)
    }
}
