import BitFoundation
import SwiftUI

/// Pin, read state and delete for one conversation, as in Android's conversation menu.
/// Muting is left out: bitchat iOS has no per-conversation mute, and adding one would
/// change its notification code.
struct BrandChatActions: ViewModifier {
    @EnvironmentObject private var peerListModel: PeerListModel
    @ObservedObject private var pinned = BrandPinnedChats.shared
    @State private var confirmingDelete = false

    let peerID: PeerID
    let hasUnread: Bool

    func body(content: Content) -> some View {
        let key = peerListModel.brandIdentityKey(for: peerID)
        content
            .contextMenu {
                Button { pinned.toggle(key) } label: {
                    if pinned.isPinned(key) {
                        Label(String(localized: "brand.action.unpin", table: "Brand"), systemImage: "pin.slash")
                    } else {
                        Label(String(localized: "brand.action.pin", table: "Brand"), systemImage: "pin")
                    }
                }
                Button { peerListModel.brandSetUnread(!hasUnread, for: peerID) } label: {
                    if hasUnread {
                        Label(String(localized: "brand.action.read", table: "Brand"), systemImage: "envelope.open")
                    } else {
                        Label(String(localized: "brand.action.unread", table: "Brand"), systemImage: "envelope.badge")
                    }
                }
                Button(role: .destructive) { confirmingDelete = true } label: {
                    Label(String(localized: "brand.action.delete", table: "Brand"), systemImage: "trash")
                }
            }
            .confirmationDialog(
                Text("brand.action.delete_title", tableName: "Brand"),
                isPresented: $confirmingDelete,
                titleVisibility: .visible
            ) {
                Button(String(localized: "brand.action.delete", table: "Brand"), role: .destructive) {
                    peerListModel.brandDeleteChatAndPin(with: peerID, pinned: pinned)
                }
                Button(String(localized: "brand.menu.cancel", table: "Brand"), role: .cancel) {}
            }
    }
}

extension View {
    func brandChatActions(peerID: PeerID, hasUnread: Bool) -> some View {
        modifier(BrandChatActions(peerID: peerID, hasUnread: hasUnread))
    }
}

extension PeerListModel {
    /// Deletes the conversation with this person; a deleted conversation does not stay pinned.
    func brandDeleteChatAndPin(with peerID: PeerID, pinned: BrandPinnedChats) {
        let key = brandIdentityKey(for: peerID)
        if pinned.isPinned(key) { pinned.toggle(key) }
        brandDeleteChat(with: peerID)
    }
}

extension BitchatMessage {
    /// A line bitchat itself wrote into the conversation, not a person.
    var brandIsSystem: Bool { sender == "system" }
}
