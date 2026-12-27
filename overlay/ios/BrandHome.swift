import BitFoundation
import SwiftUI

/// Shared switch between the Meshmo home and the public room underneath it.
@MainActor
final class BrandHomeState: ObservableObject {
    static let shared = BrandHomeState()
    @Published var isPresented = true
    /// How far the room sits to the right while home slides away, from 1 (shifted) to 0.
    @Published var roomShift: CGFloat = 0
    /// The antenna room "Plus loin" is the room under home, in place of the public room.
    @Published private(set) var antennaRoomShown = false

    /// How long a page turn takes; a private chat slides out at the same pace.
    static let pageTurn: Double = 0.25

    /// Home slides away to the left while the room comes in from the right, as a page turns.
    func openRoom() {
        antennaRoomShown = false
        turnToRoom()
    }

    func openAntennaRoom() {
        antennaRoomShown = true
        turnToRoom()
    }

    /// Home slides back in from the left, over the room; the antenna room leaves once covered.
    /// The keyboard goes first: the room's composer stays underneath and would keep the focus.
    func returnHome() {
        #if os(iOS)
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        #endif
        withAnimation(.easeInOut(duration: Self.pageTurn)) { isPresented = true }
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.pageTurn) {
            if self.isPresented { self.antennaRoomShown = false }
        }
    }

    private func turnToRoom() {
        roomShift = 1
        DispatchQueue.main.async {
            withAnimation(.easeInOut(duration: Self.pageTurn)) {
                self.isPresented = false
                self.roomShift = 0
            }
        }
    }
}

/// Meshmo home: who is in range and the private conversations, drawn over the public room.
/// It only reads existing models and calls the same navigation the people sheet uses.
struct BrandHomeView: View {
    @EnvironmentObject private var peerListModel: PeerListModel
    @EnvironmentObject private var privateInboxModel: PrivateInboxModel
    @EnvironmentObject private var appChromeModel: AppChromeModel
    @EnvironmentObject private var conversationUIModel: ConversationUIModel
    @EnvironmentObject private var locationChannelsModel: LocationChannelsModel
    @EnvironmentObject private var verificationModel: VerificationModel
    @ObservedObject private var pinned = BrandPinnedChats.shared
    @ObservedObject private var archive = BrandPrivateArchive.shared
    @ObservedObject private var mesh = BrandMesh.shared
    @ObservedObject private var relay = BrandRelay.shared
    @ObservedObject private var antennaRoom = BrandRoom.shared
    @ObservedObject private var routes = BrandRoutes.shared
    @ObservedObject private var requests = BrandRequests.shared
    @State private var openSwipeRowID: String?
    @State private var pendingDelete: PeerID?
    @State private var showInfos = false
    @State private var showRoomsSheet = false
    @State private var showScan = false
    @State private var showAntenna = false
    @State private var showRequests = false
    /// A conversation asked for from a sheet, opened once that sheet is gone.
    @State private var chatAfterSheet: PeerID?
    /// A room was picked in the selector, even the one already selected: it opens.
    @State private var roomPicked = false
    /// "No thanks" on the position card: it stays hidden (BrandLocationChoice).
    @AppStorage(BrandLocationChoice.declinedKey) private var locationDeclined = false

    let onOpenRoom: () -> Void
    let onOpenChat: (PeerID) -> Void
    let onWrite: () -> Void
    let onOpenSettings: () -> Void

    private struct Row: Identifiable {
        let peerID: PeerID
        let name: String
        let preview: String
        let date: Date
        let unread: Bool
        let isPinned: Bool
        /// The latest exchange went by antenna.
        let byAntenna: Bool
        /// Members of a private group; nil for a conversation with one person.
        var groupSize: Int?
        var id: String { peerID.id }
    }

    /// bitchat's private groups, shown among the conversations. Without a message yet, a group
    /// comes last.
    private var groupRows: [Row] {
        peerListModel.groupRows.map { group in
            let last = privateInboxModel.messages(for: group.peerID).last
            return Row(peerID: group.peerID, name: group.name, preview: last.map(preview(of:)) ?? "",
                       date: last?.timestamp ?? .distantPast, unread: group.hasUnread, isPinned: false,
                       byAntenna: false, groupSize: group.memberCount)
        }
    }

    /// Every private conversation as Android lists them: pinned first, then newest first.
    private var rows: [Row] {
        let all = rowsNewestFirst
        let others = (all.filter { !$0.isPinned } + groupRows).sorted { $0.date > $1.date }
        return all.filter(\.isPinned) + others
    }

    /// Every private conversation, newest first.
    private var rowsNewestFirst: [Row] {
        peerListModel.allChatRows.map { chat in
            let messages = privateInboxModel.messages(for: chat.peerID)
            // After a restart bitchat may not know the name of a restored chat yet; the
            // person's own last message still carries it.
            var name = chat.displayName
            if BrandNoteView.isDefaultName(name) || BrandContactName.usable(name, for: chat.peerID) == nil,
               let restored = BrandContactName.restoredName(in: messages, for: chat.peerID, localNickname: appChromeModel.nickname) {
                name = restored
            }
            let isPinned = pinned.isPinned(peerListModel.brandIdentityKey(for: chat.peerID))
            return Row(peerID: chat.peerID, name: name, preview: messages.last.map(preview(of:)) ?? "", date: chat.lastActivity,
                       unread: chat.hasUnread, isPinned: isPinned, byAntenna: routes.wentByAntenna(chat.peerID))
        }
    }

    /// The sheet leaves at once, so the conversation coming up is the only move on screen.
    private func openChat(_ peerID: PeerID, closing sheet: Binding<Bool>) {
        chatAfterSheet = peerID
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) { sheet.wrappedValue = false }
    }

    private func openChatAfterSheet() {
        guard let peerID = chatAfterSheet else { return }
        chatAfterSheet = nil
        onOpenChat(peerID)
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
                    if let peerID = pendingDelete { peerListModel.brandDeleteChatAndPin(with: peerID, pinned: pinned) }
                    pendingDelete = nil
                }
                Button(String(localized: "brand.menu.cancel", table: "Brand"), role: .cancel) { pendingDelete = nil }
            }
    }

    private var homeContent: some View {
        // Built once per render: every row looks up its conversation's messages.
        let rows = rows
        let hasRequests = !requests.all.isEmpty
        return ZStack(alignment: .bottomTrailing) {
            BrandColor.page
                .ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    BrandBitchatNoticeCard()
                    Text("brand.home.conversations", tableName: "Brand")
                        .font(.title2.weight(.heavy))
                        .foregroundColor(BrandColor.title)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 8)
                        .accessibilityAddTraits(.isHeader)
                    if rows.isEmpty {
                        // Not while the saved conversations are still being read at launch.
                        if !archive.isLoading, !hasRequests { empty }
                    } else {
                        ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                            if let size = row.groupSize {
                                groupRow(row, size: size, showDivider: index < rows.count - 1 || hasRequests)
                            } else {
                                conversationRow(row, showDivider: index < rows.count - 1 || hasRequests)
                            }
                        }
                    }
                    if hasRequests {
                        BrandRequestsHomeRow(requests: requests.all) { showRequests = true }
                    }
                    rooms
                }
                .padding(.bottom, 110)
            }
            // The band stays put; the list scrolls under its torn edge.
            .safeAreaInset(edge: .top, spacing: 0) { band }

            HStack(spacing: 12) {
                // Face to face: show my code, scan theirs, and the conversation opens.
                Button { showScan = true } label: {
                    Image(systemName: "qrcode.viewfinder")
                        .font(.brand(size: 22, weight: .semibold))
                        .foregroundColor(BrandColor.accent)
                        .frame(width: 56, height: 56)
                        .background(Circle().fill(BrandColor.card))
                        .overlay(Circle().stroke(BrandColor.accent.opacity(0.35), lineWidth: 1))
                        .shadow(color: BrandColor.ink.opacity(0.16), radius: 8, y: 4)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("brand.scan.title", tableName: "Brand"))
                Button(action: onWrite) {
                    Label {
                        Text("brand.home.write", tableName: "Brand").font(.headline)
                    } icon: {
                        Image(systemName: "pencil")
                            .font(.brand(size: 18, weight: .semibold))
                            .foregroundColor(Color.brandAdaptive(light: BrandColor.apricot, dark: BrandColor.ink))
                    }
                    .padding(.horizontal, 22)
                    .frame(minHeight: 56)
                    .foregroundColor(BrandColor.onAccent)
                    .background(Capsule().fill(Color.brandAdaptive(light: BrandColor.forest, dark: BrandColor.apricot)))
                    .shadow(color: BrandColor.ink.opacity(0.22), radius: 8, y: 4)
                }
            }
            .padding(20)
        }
        .sheet(isPresented: $showInfos) { BrandInfosView() }
        .sheet(isPresented: $showScan, onDismiss: openChatAfterSheet) {
            BrandScanSheet { peerID in openChat(peerID, closing: $showScan) }
                .environmentObject(verificationModel)
        }
        .sheet(isPresented: $showRoomsSheet, onDismiss: {
            if roomPicked { onOpenRoom() }
        }) {
            BrandRoomsSheet(isPresented: $showRoomsSheet, elsewhereFirst: true) { roomPicked = true }
                .environmentObject(locationChannelsModel)
                .environmentObject(peerListModel)
        }
        .sheet(isPresented: $showAntenna, onDismiss: openChatAfterSheet) {
            BrandAntennaView(onClose: { showAntenna = false }) { peerID in
                openChat(peerID, closing: $showAntenna)
            }
        }
        .sheet(isPresented: $showRequests, onDismiss: openChatAfterSheet) {
            BrandRequestsSheet { peerID in openChat(peerID, closing: $showRequests) }
        }
        // The area tiles follow where the phone is, once the position is allowed.
        .onAppear {
            if locationChannelsModel.permissionState == .authorized { locationChannelsModel.refreshChannels() }
        }
        #if DEBUG
        // Demo mode (BrandDemo.swift) opens these screens directly for its screenshots.
        .onReceive(BrandDemoNavigator.shared.$request) { screen in
            if screen == .farRoom { BrandHomeState.shared.openAntennaRoom() }
            if screen == .antenna { showAntenna = true }
        }
        #endif
    }

    private var band: some View {
        VStack(spacing: 0) {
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
                    .foregroundColor(BrandColor.ivory)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Button { showInfos = true } label: {
                    Image(systemName: "info.circle")
                        .font(.brand(size: 21, weight: .medium))
                        .foregroundColor(BrandColor.ivory)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(Text("brand.info.title", tableName: "Brand"))
                // The name is at the top of the settings (Brand/BrandSettings.swift), the wipe at the bottom.
                Button(action: onOpenSettings) {
                    Image(systemName: "gearshape.fill")
                        .font(.brand(size: 20))
                        .foregroundColor(BrandColor.ivory)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(Text("brand.home.settings", tableName: "Brand"))
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 14)
            .background(BrandColor.forest.ignoresSafeArea(edges: .top))

            BrandTornEdge()
                .zIndex(1)
            alerts
        }
    }

    /// bitchat's own banners, which its room header shows: home covers that header.
    @ViewBuilder
    private var alerts: some View {
        let issue = ConnectivityIssue.resolve(bluetoothState: appChromeModel.bluetoothState,
                                              torBlocked: appChromeModel.torBlocked)
        if appChromeModel.panicWipeBlocked || issue != nil {
            VStack(spacing: 0) {
                if appChromeModel.panicWipeBlocked { PanicWipeBlockedBanner() }
                if let issue { ConnectivityStatusBanner(issue: issue) }
            }
            .background(BrandColor.page)
        }
    }

    /// One conversation on plain paper; a thin line separates it from the next.
    /// A private group among the conversations: bitchat's groups have no swipe actions here.
    private func groupRow(_ row: Row, size: Int, showDivider: Bool) -> some View {
        Button { onOpenChat(row.peerID) } label: {
            HStack(spacing: 14) {
                BrandGroupNote(size: 48)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: row.name)
                        .font(.brand(size: 16, weight: row.unread ? .heavy : .semibold))
                        .foregroundColor(BrandColor.text)
                        .lineLimit(1)
                    Text(verbatim: row.preview.isEmpty ? String(localized: "brand.rooms.no_message", table: "Brand") : row.preview)
                        .font(.brand(size: 15))
                        .foregroundColor(BrandColor.muted)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                VStack(alignment: .trailing, spacing: 6) {
                    if row.date != .distantPast {
                        Text(row.date, style: Calendar.current.isDateInToday(row.date) ? .time : .date)
                            .font(.brand(size: 12, weight: row.unread ? .semibold : .regular))
                            .foregroundColor(row.unread ? BrandColor.rust : BrandColor.faint)
                    }
                    if row.unread {
                        BrandUnreadDot()
                    } else {
                        Text(verbatim: String.brandFormat("brand.group.tag", size))
                            .font(.brand(size: 11, weight: .bold))
                            .foregroundColor(BrandColor.accent)
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .frame(minHeight: 72)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .overlay(alignment: .bottom) {
            if showDivider { divider }
        }
    }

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
                    ink: BrandColor.ink,
                    action: { peerListModel.brandSetUnread(!row.unread, for: row.peerID) }
                ),
            ],
            trailing: [
                BrandPaperAction(
                    id: "pin",
                    title: String(localized: row.isPinned ? "brand.swipe.unpin" : "brand.swipe.pin", table: "Brand"),
                    systemImage: row.isPinned ? "pin.slash" : "pin",
                    note: "passmot_billet_foret_2",
                    ink: BrandColor.ivory,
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
                        BrandUnreadDot()
                    } else if row.byAntenna {
                        // Same mark as the "Plus loin" room row.
                        Text("brand.antenna.title", tableName: "Brand")
                            .font(.brand(size: 11, weight: .bold))
                            .foregroundColor(BrandColor.rust)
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
            if showDivider { divider }
        }
    }

    // MARK: - Public rooms

    /// The Internet rooms of the place where the phone is, smallest area first.
    private static let areaLevels: [GeohashChannelLevel] = [.block, .neighborhood, .city, .province, .region]

    private var nearbyAreas: [GeohashChannel] {
        Self.areaLevels.compactMap { level in locationChannelsModel.availableChannels.first { $0.level == level } }
    }

    /// Public rooms. "Around me" (Bluetooth mesh) and "Farther away" (antenna) are listed like
    /// conversations; the Internet rooms of the area are tiles, with "Elsewhere" for the room
    /// selector; then a place opened from there and bitchat's bookmarks as favorites.
    private var rooms: some View {
        let nearby = nearbyAreas
        let listed = Set(nearby.map(\.geohash))
        let current: GeohashChannel? = {
            if case .location(let area) = locationChannelsModel.selectedChannel { return area }
            return nil
        }()
        let favorites = locationChannelsModel.bookmarks.filter { !listed.contains($0) }
        return VStack(alignment: .leading, spacing: 0) {
            Text("brand.rooms.section", tableName: "Brand")
                .font(.title2.weight(.heavy))
                .foregroundColor(BrandColor.title)
                .padding(.horizontal, 20)
                .padding(.top, 18)
                .padding(.bottom, 8)
                .accessibilityAddTraits(.isHeader)
            publicRoomRow(
                icon: BrandRoomDisc(paper: .forest, systemName: "dot.radiowaves.left.and.right"),
                title: String(localized: "brand.room.title", table: "Brand"),
                channel: .mesh,
                network: String.brandFormat("brand.rooms.bluetooth", peerListModel.reachableMeshPeerCount),
                networkColor: BrandColor.network,
                open: { locationChannelsModel.select(.mesh) }
            )
            divider
            farRoomRow
            areaTiles(nearby, current: current)
            if let current, !listed.contains(current.geohash), !locationChannelsModel.bookmarks.contains(current.geohash) {
                publicRoomRow(
                    icon: BrandRoomDisc(paper: .apricot, systemName: "globe"),
                    title: "#\(current.geohash)",
                    channel: .location(current),
                    network: String.brandFormat("brand.rooms.internet", peerListModel.participantCount(for: current.geohash)),
                    networkColor: BrandColor.rust,
                    open: {}
                )
                if !favorites.isEmpty { divider }
            }
            ForEach(Array(favorites.enumerated()), id: \.element) { index, geohash in
                let level = GeohashChannelLevel.allCases.first { $0.precision == geohash.count } ?? .city
                publicRoomRow(
                    icon: BrandRoomDisc(paper: .forest, systemName: "star.fill"),
                    title: locationChannelsModel.bookmarkNames[geohash] ?? "#\(geohash)",
                    channel: .location(GeohashChannel(level: level, geohash: geohash)),
                    network: String.brandFormat("brand.rooms.internet", peerListModel.participantCount(for: geohash)),
                    networkColor: BrandColor.rust,
                    open: { locationChannelsModel.openLocationChannel(for: geohash) }
                )
                if index < favorites.count - 1 { divider }
            }
        }
    }

    /// "Plus loin", the public room carried by the antenna: ours, or the antenna of a nearby
    /// Meshmo (BrandRelay). With neither, the row is greyed and opens the antenna screen.
    @ViewBuilder
    private var farRoomRow: some View {
        let title = String(localized: "brand.far_room.title", table: "Brand")
        let network = String(localized: "brand.antenna.title", table: "Brand")
        if mesh.antenna.rememberedAntenna != nil || relay.nearby != nil {
            let last = antennaRoom.messages.last
            roomRow(
                icon: BrandRoomDisc(paper: .apricot, systemName: "antenna.radiowaves.left.and.right"),
                title: title,
                preview: last.map {
                    String.brandFormat("brand.rooms.preview", BrandRoom.author(of: $0, ownNickname: mesh.transport.myNickname, contactNames: BrandRoom.contactNames()), $0.text)
                } ?? nearbyText ?? String(localized: "brand.rooms.no_message", table: "Brand"),
                time: last?.timestamp,
                network: network,
                networkColor: BrandColor.rust,
                action: { BrandHomeState.shared.openAntennaRoom() }
            )
        } else {
            roomRow(
                icon: BrandRoomDisc(paper: .apricot, systemName: "antenna.radiowaves.left.and.right.slash", dimmed: true),
                title: title,
                preview: String(localized: "brand.far_room.no_antenna", table: "Brand"),
                time: nil,
                network: network,
                networkColor: BrandColor.faint,
                action: { showAntenna = true }
            )
        }
    }

    /// How far the nearby antenna is, when we use one.
    private var nearbyText: String? {
        guard mesh.antenna.rememberedAntenna == nil, let nearby = relay.nearby else { return nil }
        return String.brandFormat("brand.far_room.nearby", BrandRelayText.distance(nearby))
    }

    // MARK: - Area tiles

    /// The rooms of the street, neighborhood, city, region and country as square tiles, three
    /// per line, then "Elsewhere". They need the approximate position; until it is allowed,
    /// a card asks for it.
    private func areaTiles(_ nearby: [GeohashChannel], current: GeohashChannel?) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("brand.rooms.sheet.nearby", tableName: "Brand")
                .font(.brand(size: 13, weight: .bold))
                .foregroundColor(BrandColor.muted)
                .accessibilityAddTraits(.isHeader)
            if !locationChannelsModel.userTorEnabled {
                // Without Tor, relays see the IP address: say it where people join.
                Text("brand.rooms.sheet.tor_off", tableName: "Brand")
                    .font(.brand(size: 12))
                    .foregroundColor(BrandColor.danger)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if nearby.isEmpty && !locationDeclined { positionCard }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
                ForEach(nearby, id: \.geohash) { area in
                    let count = peerListModel.participantCount(for: area.geohash)
                    tile(
                        systemName: Self.areaIcon(area.level),
                        title: String(localized: String.LocalizationValue(Self.areaKey(area.level)), table: "Brand"),
                        caption: Self.people(count),
                        selected: current == area
                    ) {
                        locationChannelsModel.select(.location(area))
                        onOpenRoom()
                    }
                }
                tile(
                    systemName: "mappin.and.ellipse",
                    title: String(localized: "brand.rooms.elsewhere", table: "Brand"),
                    caption: String(localized: "brand.rooms.elsewhere.hint", table: "Brand"),
                    selected: false,
                    dashed: true
                ) {
                    roomPicked = false
                    showRoomsSheet = true
                }
            }
        }
        .padding(.horizontal, 20)
        .padding(.top, 10)
        .padding(.bottom, 8)
    }

    private func tile(systemName: String, title: String, caption: String, selected: Bool, dashed: Bool = false,
                      action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 5) {
                Image(systemName: systemName)
                    .font(.brand(size: 17, weight: .semibold))
                    .foregroundColor(BrandColor.accent)
                    .frame(width: 38, height: 38)
                    .background(Circle().fill(dashed ? Color.clear : BrandColor.field))
                    .accessibilityHidden(true)
                Text(verbatim: title)
                    .font(.brand(size: 14, weight: .bold))
                    .foregroundColor(BrandColor.text)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                Text(verbatim: caption)
                    .font(.brand(size: 12))
                    .foregroundColor(BrandColor.muted)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .padding(6)
            .frame(maxWidth: .infinity, minHeight: 104)
            .background(RoundedRectangle(cornerRadius: 16).fill(dashed ? Color.clear : BrandColor.card))
            .overlay(
                RoundedRectangle(cornerRadius: 16).stroke(
                    selected ? BrandColor.apricot : (dashed ? BrandColor.faint : BrandColor.line),
                    style: StrokeStyle(lineWidth: selected ? 2 : 1, dash: dashed ? [4, 4] : [])
                )
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    /// Internet rooms need the approximate position once; a refusal is fixed in Settings.
    @ViewBuilder
    private var positionCard: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("brand.rooms.sheet.location_explainer", tableName: "Brand")
                .font(.brand(size: 14))
                .foregroundColor(BrandColor.muted)
                .fixedSize(horizontal: false, vertical: true)
            switch locationChannelsModel.permissionState {
            case .notDetermined:
                HStack(spacing: 18) {
                    positionButton("brand.rooms.enable_location") { locationChannelsModel.enableAndRefresh() }
                    declineButton
                }
            case .denied, .restricted:
                HStack(spacing: 18) {
                    positionButton("brand.rooms.sheet.open_settings", action: SystemSettings.location.open)
                    declineButton
                }
            case .authorized:
                ProgressView()
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 16).fill(BrandColor.card))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(BrandColor.line, lineWidth: 1))
        .onChange(of: locationChannelsModel.permissionState) { state in
            if state == .authorized { locationChannelsModel.refreshChannels() }
        }
    }

    private var declineButton: some View {
        Button { locationDeclined = true } label: {
            Text("brand.location.decline", tableName: "Brand")
                .font(.brand(size: 14, weight: .bold))
                .foregroundColor(BrandColor.accent)
                .frame(minHeight: 40)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func positionButton(_ key: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(key, tableName: "Brand")
                .font(.brand(size: 14, weight: .bold))
                .foregroundColor(BrandColor.page)
                .padding(.horizontal, 14)
                .frame(minHeight: 40)
                .background(Capsule().fill(BrandColor.accent))
        }
        .buttonStyle(.plain)
    }

    private static func areaIcon(_ level: GeohashChannelLevel) -> String {
        switch level {
        case .building, .block: return "road.lanes"
        case .neighborhood: return "house.fill"
        case .city: return "building.2.fill"
        case .province: return "map.fill"
        case .region: return "flag.fill"
        }
    }

    private static func areaKey(_ level: GeohashChannelLevel) -> String {
        switch level {
        case .building, .block: return "brand.rooms.level.block"
        case .neighborhood: return "brand.rooms.level.neighborhood"
        case .city: return "brand.rooms.level.city"
        case .province: return "brand.rooms.level.province"
        case .region: return "brand.rooms.level.region"
        }
    }

    /// "0 personne", "1 personne", "14 personnes": the strings table has no plural rules.
    private static func people(_ count: Int) -> String {
        let key = count == 0 ? "brand.rooms.people.zero" : (count == 1 ? "brand.rooms.people.one" : "brand.rooms.people.other")
        return String.brandFormat(String.LocalizationValue(key), count)
    }

    /// Starts under the name, past the note, as in the approved mockup A.
    private var divider: some View {
        BrandColor.line
            .frame(height: 1)
            .padding(.leading, 82)
            .padding(.trailing, 20)
    }

    /// One public room: last message, time, network and people count; tapping selects it
    /// through bitchat's own channel model, then shows the room.
    private func publicRoomRow(icon: some View, title: String, channel: ChannelID, network: String, networkColor: Color, open: @escaping () -> Void) -> some View {
        let last = peerListModel.brandPublicMessages(for: channel).last { !$0.brandIsSystem }
        let preview = last.map { String.brandFormat("brand.rooms.preview", $0.sender, self.preview(of: $0)) }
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
            HStack(spacing: 14) {
                icon
                    .frame(width: 48)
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

/// The mark of a conversation with unread messages, spoken by VoiceOver.
struct BrandUnreadDot: View {
    var body: some View {
        Circle()
            .fill(BrandColor.apricot)
            .frame(width: 12, height: 12)
            .accessibilityElement()
            .accessibilityLabel(Text("brand.swipe.unread", tableName: "Brand"))
    }
}

/// "No thanks" on the home position card hides it for good. Location stays available in
/// Settings, under Location, which brings the card back.
enum BrandLocationChoice {
    static let declinedKey = "meshmo.location.declined"

    static func reset() {
        UserDefaults.standard.set(false, forKey: declinedKey)
    }
}
