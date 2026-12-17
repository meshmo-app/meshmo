import BitFoundation
import SwiftUI

/// The people sheet in the Meshmo style, ordered as on Android: conversations with people
/// online, conversations with people offline, then everyone in range. A conversation's long
/// press offers pin, read state and delete; a person's keeps the upstream actions
/// (fingerprint, favorite, block).
struct BrandPeopleList: View {
    @EnvironmentObject private var peerListModel: PeerListModel
    @ObservedObject private var pinned = BrandPinnedChats.shared
    @ThemedPalette private var palette
    @State private var showNewGroup = false

    let onWrite: (PeerID) -> Void
    let onToggleFavorite: (PeerID) -> Void
    let onShowFingerprint: (PeerID) -> Void
    let onToggleBlock: (MeshPeerRow) -> Void

    var body: some View {
        let people = peerListModel.meshRows.filter { !$0.isMe }
        // recentChatRows holds the conversations whose person no roster lists: the offline ones.
        let offline = sortedByPin(peerListModel.recentChatRows)
        let offlineIDs = Set(offline.map(\.id))
        let online = sortedByPin(peerListModel.allChatRows.filter { !offlineIDs.contains($0.id) })
        VStack(alignment: .leading, spacing: 0) {
            newGroupRow
            if !online.isEmpty || !offline.isEmpty {
                sectionTitle("brand.people.conversations")
                if !online.isEmpty {
                    groupLabel("brand.people.online")
                    ForEach(online) { chatRow($0, isOnline: true) }
                }
                if !offline.isEmpty {
                    groupLabel("brand.people.offline")
                    ForEach(offline) { chatRow($0, isOnline: false) }
                }
            }
            sectionTitle("brand.people.section")
            if people.isEmpty {
                Text("brand.home.nobody", tableName: "Brand")
                    .font(.body)
                    .foregroundColor(palette.secondary)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
            }
            ForEach(people) { peer in
                row(peer)
            }
        }
    }

    /// First line of the sheet: a private group starts where people are picked.
    private var newGroupRow: some View {
        Button { showNewGroup = true } label: {
            HStack(spacing: 12) {
                Image(systemName: "person.2.fill")
                    .font(.brand(size: 16, weight: .semibold))
                    .foregroundColor(BrandColor.apricot)
                    .frame(width: 44, height: 44)
                    .background(RoundedRectangle(cornerRadius: 10).fill(BrandColor.forest))
                    .accessibilityHidden(true)
                Text("brand.group.new", tableName: "Brand")
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandColor.accent)
                Spacer(minLength: 4)
                Image(systemName: "chevron.right")
                    .font(.brand(size: 13, weight: .semibold))
                    .foregroundColor(palette.secondary)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .frame(minHeight: 60)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .overlay(alignment: .bottom) { BrandColor.line.frame(height: 1).padding(.horizontal, 16) }
        .padding(.bottom, 8)
        .sheet(isPresented: $showNewGroup) {
            // bitchat opens the new group's conversation itself.
            BrandNewGroupSheet { _ in }
                .environmentObject(peerListModel)
        }
    }

    private func sortedByPin(_ rows: [RecentChatRow]) -> [RecentChatRow] {
        let isPinned = { (row: RecentChatRow) in pinned.isPinned(peerListModel.brandIdentityKey(for: row.peerID)) }
        return rows.filter(isPinned) + rows.filter { !isPinned($0) }
    }

    private func sectionTitle(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 13, weight: .semibold))
            .foregroundColor(palette.secondary)
            .textCase(.uppercase)
            .padding(.horizontal, 16)
            .padding(.top, 12)
            .padding(.bottom, 6)
            .accessibilityAddTraits(.isHeader)
    }

    private func groupLabel(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 13, weight: .medium))
            .foregroundColor(palette.secondary)
            .padding(.horizontal, 16)
            .padding(.top, 4)
            .padding(.bottom, 2)
    }

    private func chatRow(_ chat: RecentChatRow, isOnline: Bool) -> some View {
        let isPinned = pinned.isPinned(peerListModel.brandIdentityKey(for: chat.peerID))
        return HStack(spacing: 12) {
            BrandNoteView(name: chat.displayName, size: 44)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 4) {
                    Text(verbatim: chat.displayName)
                        .font(.brand(size: 16, weight: chat.hasUnread ? .heavy : .semibold))
                        .foregroundColor(palette.primary)
                        .lineLimit(1)
                    if isPinned {
                        Image(systemName: "pin.fill").font(.brand(size: 11)).foregroundColor(BrandColor.rust)
                    }
                }
                HStack(spacing: 6) {
                    Circle()
                        .fill(isOnline ? BrandColor.online : BrandColor.sand)
                        .frame(width: 8, height: 8)
                    Text(isOnline ? "brand.people.online" : "brand.people.offline", tableName: "Brand")
                        .font(.brand(size: 13))
                        .foregroundColor(palette.secondary)
                }
            }
            Spacer(minLength: 4)
            if chat.hasUnread {
                Circle().fill(BrandColor.apricot).frame(width: 12, height: 12)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
        .frame(minHeight: 64)
        .contentShape(Rectangle())
        .onTapGesture { onWrite(chat.peerID) }
        .brandChatActions(peerID: chat.peerID, hasUnread: chat.hasUnread)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }

    private func status(_ peer: MeshPeerRow) -> (String, Color) {
        if peer.isConnected { return (String(localized: "brand.people.direct", table: "Brand"), BrandColor.online) }
        if peer.isReachable { return (String(localized: "brand.people.relayed", table: "Brand"), BrandColor.sand) }
        if peer.isMutualFavorite { return (String(localized: "brand.dm.status_internet", table: "Brand"), BrandColor.muted) }
        return (String(localized: "brand.dm.status_out_of_range", table: "Brand"), BrandColor.sand)
    }

    private func row(_ peer: MeshPeerRow) -> some View {
        let (label, dot) = status(peer)
        return HStack(spacing: 12) {
            BrandNoteView(name: peer.displayName, size: 44)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 4) {
                    Text(verbatim: peer.displayName)
                        .font(.brand(size: 16, weight: peer.hasUnread ? .heavy : .semibold))
                        .foregroundColor(palette.primary)
                        .lineLimit(1)
                    if peer.isFavorite {
                        Image(systemName: "star.fill").font(.brand(size: 11)).foregroundColor(BrandColor.rust)
                    }
                    if peer.isBlocked {
                        Image(systemName: "nosign").font(.brand(size: 11)).foregroundColor(.red)
                    }
                }
                HStack(spacing: 6) {
                    Circle().fill(dot).frame(width: 8, height: 8)
                    Text(label)
                        .font(.brand(size: 13))
                        .foregroundColor(palette.secondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 4)
            Button { onWrite(peer.peerID) } label: {
                Text("brand.home.write", tableName: "Brand")
                    .font(.brand(size: 14, weight: .semibold))
                    .foregroundColor(BrandColor.accent)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 36)
                    .overlay(Capsule().stroke(BrandColor.accent, lineWidth: 1.5))
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
        .frame(minHeight: 64)
        .contentShape(Rectangle())
        .onTapGesture { onWrite(peer.peerID) }
        .contextMenu {
            Button { onShowFingerprint(peer.peerID) } label: {
                Label(String(localized: "mesh_peers.action.fingerprint", comment: "Context menu action that shows a peer's fingerprint/verification screen"), systemImage: "checkmark.seal")
            }
            Button { onToggleFavorite(peer.peerID) } label: {
                Label(
                    peer.isFavorite
                        ? String(localized: "content.accessibility.remove_favorite", comment: "Accessibility label to remove a favorite")
                        : String(localized: "content.accessibility.add_favorite", comment: "Accessibility label to add a favorite"),
                    systemImage: peer.isFavorite ? "star.slash" : "star"
                )
            }
            Button(role: peer.isBlocked ? nil : .destructive) { onToggleBlock(peer) } label: {
                Label(
                    peer.isBlocked
                        ? String(localized: "geohash_people.action.unblock", comment: "Context menu action to unblock a person")
                        : String(localized: "geohash_people.action.block", comment: "Context menu action to block a person"),
                    systemImage: "nosign"
                )
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
    }
}
