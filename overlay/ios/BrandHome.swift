import BitFoundation
import SwiftUI

/// Shared switch between the Passmot home and the public room underneath it.
@MainActor
final class BrandHomeState: ObservableObject {
    static let shared = BrandHomeState()
    @Published var isPresented = true
    /// How far the room sits to the right while home slides away, from 1 (shifted) to 0.
    @Published var roomShift: CGFloat = 0

    /// Home slides away to the left while the room comes in from the right, as a page turns.
    func openRoom() {
        roomShift = 1
        DispatchQueue.main.async {
            withAnimation(.easeInOut(duration: 0.3)) {
                self.isPresented = false
                self.roomShift = 0
            }
        }
    }

    /// Home slides back in from the left, over the room.
    func returnHome() {
        withAnimation(.easeInOut(duration: 0.3)) { isPresented = true }
    }
}

/// Passmot home: who is in range and the private conversations, drawn over the public room.
/// It only reads existing models and calls the same navigation the people sheet uses.
struct BrandHomeView: View {
    @EnvironmentObject private var peerListModel: PeerListModel
    @EnvironmentObject private var privateInboxModel: PrivateInboxModel
    @EnvironmentObject private var appChromeModel: AppChromeModel
    @EnvironmentObject private var conversationUIModel: ConversationUIModel
    @EnvironmentObject private var locationChannelsModel: LocationChannelsModel
    @ObservedObject private var pinned = BrandPinnedChats.shared
    @ObservedObject private var mesh = BrandMesh.shared
    @ObservedObject private var antennaRoom = BrandRoom.shared
    @ObservedObject private var routes = BrandRoutes.shared
    @State private var showAntennaRoom = false
    @State private var openSwipeRowID: String?
    @State private var pendingDelete: PeerID?
    @State private var showInfos = false
    @Environment(\.colorScheme) private var colorScheme

    let onOpenRoom: () -> Void
    let onOpenChat: (PeerID) -> Void
    let onWrite: () -> Void
    let onOpenSettings: () -> Void

    private let forest = Color(red: 23/255, green: 75/255, blue: 60/255)
    private let ivory = Color(red: 246/255, green: 243/255, blue: 236/255)
    private let apricot = Color(red: 243/255, green: 164/255, blue: 107/255)
    private let ink = Color(red: 16/255, green: 44/255, blue: 35/255)

    private struct Row: Identifiable {
        let peerID: PeerID
        let name: String
        let preview: String
        let date: Date
        let unread: Bool
        let isPinned: Bool
        /// The latest exchange went by antenna.
        let byAntenna: Bool
        var id: String { peerID.id }
    }

    /// Every private conversation as Android lists them: pinned first, then newest first.
    private var rows: [Row] {
        let all = unpinnedOrderRows
        let pinnedRows = all.filter(\.isPinned)
        return pinnedRows + all.filter { !$0.isPinned }
    }

    /// Every private conversation, newest first.
    private var unpinnedOrderRows: [Row] {
        peerListModel.allChatRows.map { chat in
            let messages = privateInboxModel.messages(for: chat.peerID)
            // After a restart bitchat may not know the name of a restored chat yet; the
            // person's own last message still carries it.
            var name = chat.displayName
            if BrandNoteView.isDefaultName(name),
               let theirs = messages.last(where: { $0.sender != appChromeModel.nickname && $0.sender != "system" }) {
                name = theirs.sender
            }
            let isPinned = pinned.isPinned(peerListModel.brandIdentityKey(for: chat.peerID))
            return Row(peerID: chat.peerID, name: name, preview: messages.last.map(preview(of:)) ?? "", date: chat.lastActivity,
                       unread: chat.hasUnread, isPinned: isPinned, byAntenna: routes.wentByAntenna(chat.peerID))
        }
    }

    /// Media messages carry a file reference as content; name the kind of message instead.
    private func preview(of message: BitchatMessage) -> String {
        switch conversationUIModel.mediaAttachment(for: message) {
        case .voice: return String(localized: "brand.preview.voice", table: "Brand")
        case .image: return String(localized: "brand.preview.photo", table: "Brand")
        case nil: return message.content
        }
    }

    var body: some View {
        homeContent
            .confirmationDialog(
                Text("brand.action.delete_title", tableName: "Brand"),
                isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }),
                titleVisibility: .visible
            ) {
                Button(String(localized: "brand.action.delete", table: "Brand"), role: .destructive) {
                    if let peerID = pendingDelete {
                        let key = peerListModel.brandIdentityKey(for: peerID)
                        if pinned.isPinned(key) { pinned.toggle(key) }
                        peerListModel.brandDeleteChat(with: peerID)
                    }
                    pendingDelete = nil
                }
                Button(String(localized: "brand.menu.cancel", table: "Brand"), role: .cancel) { pendingDelete = nil }
            }
    }

    private var homeContent: some View {
        ZStack(alignment: .bottomTrailing) {
            BrandColor.page
                .ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    BrandDiagnosticsCard()
                    BrandBitchatNoticeCard()
                    Text("brand.home.conversations", tableName: "Brand")
                        .font(.title2.weight(.heavy))
                        .foregroundColor(BrandColor.title)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 8)
                        .accessibilityAddTraits(.isHeader)
                    if rows.isEmpty {
                        empty
                    } else {
                        ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                            conversationRow(row, showDivider: index < rows.count - 1)
                        }
                    }
                    rooms
                }
                .padding(.bottom, 110)
            }
            // The band stays put; the list scrolls under its torn edge.
            .safeAreaInset(edge: .top, spacing: 0) { band }

            Button(action: onWrite) {
                Label {
                    Text("brand.home.write", tableName: "Brand").font(.headline)
                } icon: {
                    Image(systemName: "pencil")
                        .font(.brand(size: 18, weight: .semibold))
                        .foregroundColor(Color.brandAdaptive(light: apricot, dark: ink))
                }
                .padding(.horizontal, 22)
                .frame(minHeight: 56)
                .foregroundColor(Color.brandAdaptive(light: ivory, dark: ink))
                .background(Capsule().fill(Color.brandAdaptive(light: forest, dark: apricot)))
                .shadow(color: ink.opacity(0.22), radius: 8, y: 4)
            }
            .padding(20)
        }
        .sheet(isPresented: $showInfos) { BrandInfosView() }
        .fullScreenCover(isPresented: $showAntennaRoom) {
            BrandRoomView(onClose: { showAntennaRoom = false }) { peerID in
                showAntennaRoom = false
                onOpenChat(peerID)
            }
        }
        // A code scanned in the antenna screens opens its conversation here.
        .onChange(of: mesh.pendingConversation) { peerID in
            guard let peerID else { return }
            mesh.pendingConversation = nil
            onOpenChat(peerID)
        }
        #if DEBUG
        // Demo mode (BrandDemo.swift) opens "Plus loin" directly for its screenshot.
        .onReceive(BrandDemoNavigator.shared.$request) { screen in
            if screen == .farRoom { showAntennaRoom = true }
        }
        #endif
    }

    private var band: some View {
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 16) {
                HStack(spacing: 10) {
                    Image("PassmotLogoOnForest")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 42, height: 33)
                        // Three quick taps on the logo wipe everything at once.
                        .onTapGesture(count: 3) { appChromeModel.panicClearAllData() }
                        .accessibilityHidden(true)
                    Text("brand.home.title", tableName: "Brand")
                        .font(.brand(size: 26, weight: .heavy))
                        .foregroundColor(ivory)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .accessibilityAddTraits(.isHeader)
                    Spacer()
                    Button { showInfos = true } label: {
                        Image(systemName: "info.circle")
                            .font(.brand(size: 21, weight: .medium))
                            .foregroundColor(ivory)
                            .frame(width: 40, height: 44)
                    }
                    .accessibilityLabel(Text("brand.info.title", tableName: "Brand"))
                    // The name is at the top of the settings (Brand/BrandSettings.swift), the wipe at the bottom.
                    Button(action: onOpenSettings) {
                        Image(systemName: "gearshape.fill")
                            .font(.brand(size: 20))
                            .foregroundColor(ivory)
                            .frame(width: 44, height: 44)
                    }
                    .accessibilityLabel(Text("brand.home.settings", tableName: "Brand"))
                }
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 14)
            .background(forest.ignoresSafeArea(edges: .top))

            Image(colorScheme == .dark ? "passmot_bandeau_bord_dark" : "passmot_bandeau_bord")
                .resizable(resizingMode: .tile)
                .frame(height: 20)
                // Overlap the band by a point so no hairline shows between them.
                .padding(.top, -1)
                .accessibilityHidden(true)
        }
    }

    /// One conversation on plain paper; a thin line separates it from the next.
    private func conversationRow(_ row: Row, showDivider: Bool) -> some View {
        let key = peerListModel.brandIdentityKey(for: row.peerID)
        return BrandSwipeRow(
            rowID: row.id,
            openRowID: $openSwipeRowID,
            leading: [
                BrandPaperAction(
                    id: "read",
                    title: String(localized: row.unread ? "brand.swipe.read" : "brand.swipe.unread", table: "Brand"),
                    systemImage: row.unread ? "envelope.open" : "envelope.badge",
                    note: "passmot_billet_abricot_2",
                    ink: ink,
                    action: { peerListModel.brandSetUnread(!row.unread, for: row.peerID) }
                ),
            ],
            trailing: [
                BrandPaperAction(
                    id: "pin",
                    title: String(localized: row.isPinned ? "brand.swipe.unpin" : "brand.swipe.pin", table: "Brand"),
                    systemImage: row.isPinned ? "pin.slash" : "pin",
                    note: "passmot_billet_foret_2",
                    ink: ivory,
                    action: { pinned.toggle(key) }
                ),
                BrandPaperAction(
                    id: "delete",
                    title: String(localized: "brand.swipe.delete", table: "Brand"),
                    systemImage: "trash",
                    note: "passmot_billet_brique_2",
                    ink: .white,
                    action: { pendingDelete = row.peerID }
                ),
            ],
            background: BrandColor.page,
            onTap: { onOpenChat(row.peerID) }
        ) {
            HStack(spacing: 14) {
                BrandNoteView(name: row.name, size: 48)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 4) {
                        Text(verbatim: row.name)
                            .font(.brand(size: 16, weight: row.unread ? .heavy : .semibold))
                            .foregroundColor(BrandColor.text)
                            .lineLimit(1)
                        if row.isPinned {
                            Image(systemName: "pin.fill")
                                .font(.brand(size: 11))
                                .foregroundColor(BrandColor.rust)
                                .accessibilityLabel(Text("brand.info.symbol.pinned", tableName: "Brand"))
                        }
                    }
                    Text(verbatim: row.preview)
                        .font(.brand(size: 15))
                        .foregroundColor(BrandColor.muted)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                VStack(alignment: .trailing, spacing: 6) {
                    Text(row.date, style: Calendar.current.isDateInToday(row.date) ? .time : .date)
                        .font(.brand(size: 12, weight: row.unread ? .semibold : .regular))
                        .foregroundColor(row.unread ? BrandColor.rust : BrandColor.faint)
                    if row.unread {
                        Circle().fill(apricot).frame(width: 12, height: 12)
                    } else if row.byAntenna {
                        // Same mark as the "Plus loin" room row.
                        Text("brand.antenna.title", tableName: "Brand")
                            .font(.brand(size: 11, weight: .bold))
                            .foregroundColor(rust)
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .frame(minHeight: 72)
            .contentShape(Rectangle())
            .brandChatActions(peerID: row.peerID, hasUnread: row.unread)
        }
        .overlay(alignment: .bottom) {
            if showDivider {
                // Starts under the name, past the note, as in the approved mockup A.
                BrandColor.line
                    .frame(height: 1)
                    .padding(.leading, 82)
                    .padding(.trailing, 20)
            }
        }
    }

    // MARK: - Public rooms

    /// Public rooms listed like conversations. "Around me" (Bluetooth mesh) always comes first;
    /// then the Internet area open in the room selector, if it is not a favorite, then
    /// bitchat's bookmarks as favorites.
    private var rooms: some View {
        let current: GeohashChannel? = {
            if case .location(let area) = locationChannelsModel.selectedChannel { return area }
            return nil
        }()
        let favorites = locationChannelsModel.bookmarks
        return VStack(alignment: .leading, spacing: 0) {
            Text("brand.rooms.section", tableName: "Brand")
                .font(.title2.weight(.heavy))
                .foregroundColor(BrandColor.title)
                .padding(.horizontal, 20)
                .padding(.top, 18)
                .padding(.bottom, 8)
                .accessibilityAddTraits(.isHeader)
            publicRoomRow(
                icon: roomIcon(systemName: "dot.radiowaves.left.and.right", background: forest, tint: apricot),
                title: String(localized: "brand.room.title", table: "Brand"),
                channel: .mesh,
                network: String.localizedStringWithFormat(String(localized: "brand.rooms.bluetooth", table: "Brand"), peerListModel.reachableMeshPeerCount),
                networkColor: BrandColor.accent,
                open: { locationChannelsModel.select(.mesh) }
            )
            // "Plus loin": the public room carried by the antenna, while one is linked.
            if mesh.antenna.rememberedAntenna != nil {
                divider
                let last = antennaRoom.messages.last
                let format = String(localized: "brand.rooms.preview", table: "Brand")
                roomRow(
                    icon: roomIcon(systemName: "antenna.radiowaves.left.and.right", background: apricot, tint: ink),
                    title: String(localized: "brand.far_room.title", table: "Brand"),
                    preview: last.map {
                        String.localizedStringWithFormat(format, BrandRoom.author(of: $0, ownNickname: mesh.transport.myNickname, contactNames: BrandRoom.contactNames()), $0.text)
                    } ?? String(localized: "brand.rooms.no_message", table: "Brand"),
                    time: last?.timestamp,
                    network: String(localized: "brand.antenna.title", table: "Brand"),
                    networkColor: rust,
                    action: { showAntennaRoom = true }
                )
            }
            if let current, !favorites.contains(current.geohash) {
                divider
                publicRoomRow(
                    icon: roomIcon(systemName: "globe", background: apricot, tint: ink),
                    title: "#\(current.geohash)",
                    channel: .location(current),
                    network: String.localizedStringWithFormat(String(localized: "brand.rooms.internet", table: "Brand"), peerListModel.participantCount(for: current.geohash)),
                    networkColor: rust,
                    open: {}
                )
            }
            ForEach(favorites, id: \.self) { geohash in
                divider
                let level = GeohashChannelLevel.allCases.first { $0.precision == geohash.count } ?? .city
                publicRoomRow(
                    icon: roomIcon(systemName: "star.fill", background: BrandColor.field, tint: rust),
                    title: locationChannelsModel.bookmarkNames[geohash] ?? "#\(geohash)",
                    channel: .location(GeohashChannel(level: level, geohash: geohash)),
                    network: String.localizedStringWithFormat(String(localized: "brand.rooms.internet", table: "Brand"), peerListModel.participantCount(for: geohash)),
                    networkColor: rust,
                    open: { locationChannelsModel.openLocationChannel(for: geohash) }
                )
            }
        }
    }

    private var rust: Color { BrandColor.rust }

    private var divider: some View {
        BrandColor.line
            .frame(height: 1)
            .padding(.leading, 82)
            .padding(.trailing, 20)
    }

    /// One public room: last message, time, network and people count; tapping selects it
    /// through bitchat's own channel model, then shows the room.
    private func publicRoomRow(icon: some View, title: String, channel: ChannelID, network: String, networkColor: Color, open: @escaping () -> Void) -> some View {
        let last = peerListModel.brandPublicMessages(for: channel).last { $0.sender != "system" }
        let preview = last.map { String.localizedStringWithFormat(String(localized: "brand.rooms.preview", table: "Brand"), $0.sender, self.preview(of: $0)) }
            ?? String(localized: "brand.rooms.no_message", table: "Brand")
        return roomRow(icon: icon, title: title, preview: preview, time: last?.timestamp, network: network,
                       networkColor: networkColor) {
            open()
            onOpenRoom()
        }
    }

    private func roomRow(icon: some View, title: String, preview: String, time: Date?, network: String,
                         networkColor: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                icon
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title)
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.text)
                        .lineLimit(1)
                    Text(verbatim: preview)
                        .font(.brand(size: 14))
                        .foregroundColor(BrandColor.muted)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                VStack(alignment: .trailing, spacing: 4) {
                    if let time {
                        Text(time, style: Calendar.current.isDateInToday(time) ? .time : .date)
                            .font(.brand(size: 12))
                            .foregroundColor(BrandColor.faint)
                    }
                    Text(verbatim: network)
                        .font(.brand(size: 11, weight: .bold))
                        .foregroundColor(networkColor)
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .frame(minHeight: 72)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func roomIcon(systemName: String, background: Color, tint: Color) -> some View {
        Image(systemName: systemName)
            .font(.brand(size: 20, weight: .semibold))
            .foregroundColor(tint)
            .frame(width: 44, height: 44)
            .background(Circle().fill(background))
    }

    private var empty: some View {
        VStack(spacing: 12) {
            Image("passmot_illustration_personne_a_portee")
                .resizable()
                .scaledToFit()
                .frame(maxHeight: 170)
                .accessibilityHidden(true)
            Text("brand.home.empty", tableName: "Brand")
                .font(.body)
                .foregroundColor(BrandColor.muted)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 32)
        .padding(.vertical, 16)
    }
}
