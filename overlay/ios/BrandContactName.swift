import BitFoundation
import Foundation

/// The name saved with a favorite. When the star is tapped while the person is out of range,
/// bitchat only looks for their messages under one of their two peer IDs and otherwise saves
/// "Unknown", which then replaces the name the conversation was showing.
enum BrandContactName {
    /// Prefer an identified sender. Older messages may only carry a nickname.
    static func restoredName(in messages: [BitchatMessage], for peerID: PeerID, localNickname: String) -> String? {
        let shortID = peerID.toShort()
        var legacyName: String?
        for message in messages.reversed() where !message.brandIsSystem {
            if let sender = message.senderPeerID {
                guard sender == peerID || sender == shortID else { continue }
                if let name = usable(message.sender, for: peerID) { return name }
            } else if legacyName == nil, let name = usable(message.sender, for: peerID), name != localNickname {
                legacyName = name
            }
        }
        return legacyName
    }

    /// `name`, unless it is one of the labels bitchat shows in place of a name it does not know.
    static func usable(_ name: String?, for peerID: PeerID) -> String? {
        guard let name = name?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty else { return nil }
        let lowercased = name.lowercased()
        let labels = [peerID, peerID.toShort()].flatMap { id -> [String] in
            let start = id.id.prefix(4).lowercased()
            return [id.id.lowercased(), "anon" + start, "peer" + start]
        }
        guard !["unknown", "anon"].contains(lowercased), !lowercased.hasPrefix("anon#"), !labels.contains(lowercased) else {
            return nil
        }
        return name
    }

    /// The first usable name: the one already saved, the one they announced, then the one on
    /// their last message.
    static func known(
        saved: String?,
        announced: @autoclosure () -> String?,
        messages: (PeerID) -> [BitchatMessage],
        peerID: PeerID
    ) -> String? {
        if let name = usable(saved, for: peerID) ?? usable(announced(), for: peerID) { return name }

        // Reverse the old full + short order so the last valid sender wins ties.
        // Delayed messages can arrive out of order, so check both histories to the end.
        let shortID = peerID.toShort()
        var latest: (timestamp: Date, name: String)?
        for id in [shortID, peerID] {
            for message in messages(id).reversed() {
                if let latest, message.timestamp <= latest.timestamp { continue }
                guard !message.brandIsSystem, let sender = message.senderPeerID,
                      sender == peerID || sender == shortID,
                      let name = usable(message.sender, for: peerID) else { continue }
                latest = (message.timestamp, name)
            }
        }
        return latest?.name
    }
}

@MainActor
extension ChatPeerIdentityContext {
    /// The name to save with a favorite, or nil when nobody ever gave one.
    func brandContactName(saved: String?, noiseKey: Data) -> String? {
        let peerID = PeerID(hexData: noiseKey)
        return BrandContactName.known(
            saved: saved,
            announced: self.socialIdentity(forFingerprint: noiseKey.sha256Fingerprint())?.claimedNickname,
            messages: { self.privateMessages(for: $0) },
            peerID: peerID
        )
    }
}

extension ChatViewModel {
    /// Gives their name back to the favorites saved as "Unknown" by an earlier version.
    func brandRepairFavoriteNames() {
        let favorites = FavoritesPersistenceService.shared
        for (noiseKey, favorite) in favorites.favorites where favorite.isFavorite {
            guard BrandContactName.usable(favorite.peerNickname, for: PeerID(hexData: noiseKey)) == nil,
                  let name = brandContactName(saved: nil, noiseKey: noiseKey) else { continue }
            favorites.addFavorite(peerNoisePublicKey: noiseKey, peerNickname: name)
        }
    }
}
