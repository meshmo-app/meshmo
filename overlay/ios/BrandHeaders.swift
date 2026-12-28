import BitFoundation
import SwiftUI

/// Leading part of the public room header: back to home, room name, who is in range.
struct BrandRoomTitle: View {
    let geohash: String?
    let inRange: Int
    let onBack: () -> Void
    /// Opens bitchat's room selector (mesh, areas, saved places), as the bitchat/ logo row does.
    var onSelectRoom: (() -> Void)? = nil
    @ThemedPalette private var palette

    private var subtitle: String {
        if geohash != nil { return String(localized: "brand.room.area_subtitle", table: "Brand") }
        switch inRange {
        case 0: return String(localized: "brand.room.subtitle_none", table: "Brand")
        case 1: return String(localized: "brand.room.subtitle_one", table: "Brand")
        default: return String.brandFormat("brand.room.subtitle_other", inRange)
        }
    }

    var body: some View {
        HStack(spacing: 10) {
            Button(action: onBack) {
                Image(systemName: "chevron.left")
                    .font(.brand(size: 18, weight: .semibold))
                    // Ivory on the forest band, as the home band's buttons.
                    .foregroundColor(BrandColor.ivory)
                    .frame(width: 32, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("brand.header.back_home", tableName: "Brand"))

            if geohash == nil {
                BrandRoomDisc(paper: .forest, systemName: nil, size: 38)
            } else {
                BrandRoomDisc(paper: .apricot, systemName: "globe", size: 38)
            }

            Button(action: { onSelectRoom?() }) {
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 4) {
                        Text(geohash.map { "#\($0)" } ?? String(localized: "brand.room.title", table: "Brand"))
                            .font(.brand(size: 16, weight: .bold))
                            .foregroundColor(palette.primary)
                            .lineLimit(1)
                            .accessibilityAddTraits(.isHeader)
                        if onSelectRoom != nil {
                            Image(systemName: "chevron.down")
                                .font(.brand(size: 11, weight: .bold))
                                .foregroundColor(BrandColor.ivory)
                        }
                    }
                    Text(subtitle)
                        .font(.brand(size: 12))
                        .foregroundColor(palette.secondary)
                        .lineLimit(1)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(onSelectRoom == nil)
            .accessibilityHint(Text("brand.room.select", tableName: "Brand"))
            .layoutPriority(1)
        }
    }
}

/// Center of the private conversation header: the person's note, name and connection state.
/// Tapping it opens the fingerprint screen, as the upstream info button did, or the name of an
/// antenna-only contact, who has no fingerprint.
struct BrandConversationTitle: View {
    let headerState: PrivateConversationHeaderState
    let onTap: () -> Void
    @ThemedPalette private var palette
    @ObservedObject private var routes = BrandRoutes.shared
    @ObservedObject private var room = BrandRoom.shared
    @State private var showGroup = false
    @State private var showAntennaContact = false

    /// The latest exchange of this conversation went by antenna (LXMF is end-to-end encrypted).
    private var byAntenna: Bool {
        !headerState.isGroupConversation && routes.wentByAntenna(headerState.conversationPeerID)
    }

    private var secured: Bool {
        headerState.encryptionStatus == .noiseSecured || headerState.encryptionStatus == .noiseVerified
    }

    private var status: String {
        if headerState.isGroupConversation { return String(localized: "brand.dm.status_group", table: "Brand") }
        if BrandAntennaBlock.blockedKey(for: headerState.conversationPeerID, room: room) != nil {
            return String(localized: "brand.blocked.status", table: "Brand")
        }
        if byAntenna { return String(localized: "brand.dm.status_antenna", table: "Brand") }
        let route: BrandConnectionState.Route
        switch headerState.availability {
        case .nostrAvailable: route = .internet
        case .bluetoothConnected, .meshReachable: route = .nearby
        case .offline: route = .offline
        }
        let key = BrandConnectionState.privateStatus(route: route, secured: secured,
            connecting: headerState.encryptionStatus == .noiseHandshaking)
        return NSLocalizedString(key, tableName: "Brand", comment: "Connection state")
    }

    var body: some View {
        // A group has no fingerprint screen: its title opens the members, invitations and leaving.
        Button(action: {
            if headerState.isGroupConversation {
                showGroup = true
            } else if BrandAntennaBlock.address(of: headerState.conversationPeerID) != nil {
                showAntennaContact = true
            } else {
                onTap()
            }
        }) {
            HStack(spacing: 10) {
                BrandNoteView(name: headerState.displayName, size: 38)
                VStack(alignment: .leading, spacing: 1) {
                    Text(verbatim: headerState.displayName)
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(palette.primary)
                        .lineLimit(1)
                    HStack(spacing: 4) {
                        if secured || byAntenna || headerState.isGroupConversation {
                            Image(systemName: "lock.fill")
                                .font(.brand(size: 10))
                                .foregroundColor(BrandColor.rust)
                                .accessibilityHidden(true)
                        }
                        Text(status)
                            .font(.brand(size: 12))
                            .foregroundColor(palette.secondary)
                            .lineLimit(1)
                            // "Chiffré de bout en bout · par antenne" beside the favorite button.
                            .minimumScaleFactor(0.8)
                    }
                }
                Spacer(minLength: 0)
                if headerState.isGroupConversation {
                    Image(systemName: "person.badge.plus")
                        .font(.brand(size: 16, weight: .semibold))
                        .foregroundColor(BrandColor.accent)
                        .accessibilityLabel(Text("brand.group.manage", tableName: "Brand"))
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
        .sheet(isPresented: $showGroup) {
            BrandGroupSheet(group: headerState.conversationPeerID, name: headerState.displayName)
                .brandOffForest()
        }
        .sheet(isPresented: $showAntennaContact) {
            BrandAntennaContactSheet(peerID: headerState.conversationPeerID, name: headerState.displayName)
                .brandOffForest()
        }
    }
}

/// The person of an antenna-only conversation: their address and the name given to them here.
private struct BrandAntennaContactSheet: View {
    let peerID: PeerID
    let name: String
    @Environment(\.dismiss) private var dismiss
    @State private var alias = ""

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 14) {
                    BrandNoteView(name: name, size: 48)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("brand.dm.status_antenna", tableName: "Brand")
                            .font(.brand(size: 15))
                            .foregroundColor(BrandColor.text)
                        if let address = BrandAntennaBlock.address(of: peerID) {
                            Text(verbatim: String.brandFormat("brand.request.address", BrandBlocked.shortKey(address)))
                                .font(.brand(size: 14))
                                .foregroundColor(BrandColor.muted)
                        }
                    }
                }
                .padding(.bottom, 14)
                Text("brand.alias.title", tableName: "Brand")
                    .font(.brand(size: 14, weight: .bold))
                    .foregroundColor(BrandColor.muted)
                TextField(String(localized: "brand.alias.placeholder", table: "Brand"), text: $alias)
                    .font(.brand(size: 16))
                    .foregroundColor(BrandColor.text)
                    .submitLabel(.done)
                    .onSubmit { dismiss() }
                    .padding(.horizontal, 14)
                    .frame(minHeight: 48)
                    .background(RoundedRectangle(cornerRadius: 14).fill(BrandColor.card))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(BrandColor.line, lineWidth: 1))
                    .onChange(of: alias) { value in
                        if value.count > BrandNicknames.maxLength { alias = String(value.prefix(BrandNicknames.maxLength)) }
                    }
                Text("brand.alias.hint", tableName: "Brand")
                    .font(.brand(size: 14))
                    .foregroundColor(BrandColor.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(16)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(verbatim: name, onClose: { dismiss() })
        }
        .background(BrandColor.page.ignoresSafeArea())
        .onAppear { alias = BrandMesh.shared.antennaNames[peerID] ?? "" }
        // Saved however the sheet closes, unless nothing was typed.
        .onDisappear {
            if alias != BrandMesh.shared.antennaNames[peerID] ?? "" { BrandMesh.shared.renameAntennaContact(peerID, to: alias) }
        }
    }
}

/// The two versions of a forest paper image: deep green, and paler to stand out on a dark page or
/// on the forest band.
private enum BrandForestPaper {
    static func image(_ name: String, _ scheme: ColorScheme, onForest: Bool) -> String {
        let pale = onForest || BrandColorChoice.current.shades(dark: scheme == .dark).paleNotes
        return pale ? name + "_dark" : name
    }
}

/// Initial on a small torn paper note, as on the home screen.
struct BrandNoteView: View {
    let name: String
    let size: CGFloat
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.brandOnForest) private var onForest

    /// The random "anonNNNN" names bitchat assigns, and names not announced yet.
    static func isDefaultName(_ name: String) -> Bool {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        return trimmed.isEmpty || trimmed == "?"
            || trimmed.range(of: "^anon[0-9]{3,}(#\\w+)?$", options: [.regularExpression, .caseInsensitive]) != nil
    }

    /// Which note a name gets: 2 colours by 3 cuts. Kotlin's `String.hashCode()`, so the note
    /// is the same at every launch and on the Android client (`brandNoteVariant`).
    static func variant(for name: String) -> Int {
        let hash = name.utf16.reduce(Int32(0)) { $0 &* 31 &+ Int32($1) }
        return hash == .min ? 0 : Int(abs(hash))
    }

    var body: some View {
        let variant = Self.variant(for: name)
        let forest = variant % 2 == 0
        let cut = variant / 2 % 3 + 1
        // Ivory on the forest note, ink on the apricot one.
        let ink = forest ? BrandColor.ivory : BrandColor.ink
        let image = forest
            ? BrandForestPaper.image("passmot_billet_foret_\(cut)", colorScheme, onForest: onForest)
            : "passmot_billet_abricot_\(cut)"
        return ZStack {
            Image(image)
                .resizable()
                .scaledToFit()
                .rotationEffect(.degrees(variant / 6 % 2 == 0 ? -4 : 3))
            if Self.isDefaultName(name) {
                // Default "anonNNNN" names carry no initial worth showing: a plain silhouette instead.
                Image(systemName: "person.fill")
                    .font(.brand(size: size * 0.42, weight: .semibold))
                    .foregroundColor(ink.opacity(0.8))
            } else {
                Text(verbatim: name.trimmingCharacters(in: .whitespaces).first.map { String($0).uppercased() } ?? "?")
                    .font(.brand(size: size * 0.4, weight: .bold))
                    .foregroundColor(ink)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// A room's icon on a round of torn paper, cut from the same paper as the people's notes.
struct BrandRoomDisc: View {
    enum Paper { case forest, apricot }

    let paper: Paper
    /// Nil for "Around me", which has the 2 phones.
    let systemName: String?
    var size: CGFloat = 44
    /// A room that cannot be used yet, such as "Farther away" without an antenna.
    var dimmed = false
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.brandOnForest) private var onForest

    var body: some View {
        ZStack {
            Image(image)
                .resizable()
                .scaledToFit()
                .rotationEffect(.degrees(paper == .forest ? -5 : 4))
            Group {
                if let systemName {
                    Image(systemName: systemName).font(.brand(size: size * 0.42, weight: .semibold))
                } else {
                    BrandPhonesIcon(size: size * 0.52)
                }
            }
            .foregroundColor(paper == .forest ? BrandColor.ivory : BrandColor.ink)
        }
        .frame(width: size, height: size)
        .opacity(dimmed ? 0.45 : 1)
        .accessibilityHidden(true)
    }

    private var image: String {
        switch paper {
        case .forest: return BrandForestPaper.image("passmot_rond_foret", colorScheme, onForest: onForest)
        case .apricot: return "passmot_rond_abricot"
        }
    }
}

/// A private group's mark: its people on a forest paper note, as a person has their initial.
struct BrandGroupNote: View {
    let size: CGFloat
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.brandOnForest) private var onForest

    var body: some View {
        ZStack {
            Image(BrandForestPaper.image("passmot_billet_foret_1", colorScheme, onForest: onForest))
                .resizable()
                .scaledToFit()
                .rotationEffect(.degrees(-3))
            Image(systemName: "person.3.fill")
                .font(.brand(size: size * 0.32, weight: .semibold))
                .foregroundColor(BrandColor.apricot)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}
