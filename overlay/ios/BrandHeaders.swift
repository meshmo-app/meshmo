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
                    .foregroundColor(palette.accent)
                    .frame(width: 32, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("brand.header.back_home", tableName: "Brand"))

            ZStack {
                Circle().fill(BrandColor.apricot)
                Image(systemName: "person.2.fill")
                    .font(.brand(size: 14, weight: .semibold))
                    .foregroundColor(BrandColor.ink)
            }
            .frame(width: 36, height: 36)
            .accessibilityHidden(true)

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
                                .foregroundColor(palette.accent)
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
/// Tapping it opens the fingerprint screen, as the upstream info button did.
struct BrandConversationTitle: View {
    let headerState: PrivateConversationHeaderState
    let onTap: () -> Void
    @ThemedPalette private var palette
    @ObservedObject private var routes = BrandRoutes.shared
    @ObservedObject private var room = BrandRoom.shared
    @State private var showGroup = false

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
        Button(action: { if headerState.isGroupConversation { showGroup = true } else { onTap() } }) {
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
        }
    }
}

/// Initial on a small torn paper note, as on the home screen.
struct BrandNoteView: View {
    let name: String
    let size: CGFloat
    @Environment(\.colorScheme) private var colorScheme

    /// The random "anonNNNN" names bitchat assigns, and names not announced yet.
    static func isDefaultName(_ name: String) -> Bool {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        return trimmed.isEmpty || trimmed == "?"
            || trimmed.range(of: "^anon[0-9]{3,}(#\\w+)?$", options: [.regularExpression, .caseInsensitive]) != nil
    }

    /// Which note a name gets: 3 colours by 3 cuts. Kotlin's `String.hashCode()`, so the note
    /// is the same at every launch and on the Android client (`brandNoteVariant`).
    static func variant(for name: String) -> Int {
        let hash = name.utf16.reduce(Int32(0)) { $0 &* 31 &+ Int32($1) }
        return hash == .min ? 0 : Int(abs(hash))
    }

    var body: some View {
        let variant = Self.variant(for: name)
        let color = variant % 3
        let cut = variant / 3 % 3 + 1
        // Ivory on the forest note, ink on the apricot and ivory ones.
        let ink = color == 0 ? BrandColor.ivory : BrandColor.ink
        let image: String = {
            switch color {
            case 0: return colorScheme == .dark ? "passmot_billet_foret_\(cut)_dark" : "passmot_billet_foret_\(cut)"
            case 1: return "passmot_billet_abricot_\(cut)"
            default: return "passmot_billet_ivoire_\(cut)"
            }
        }()
        return ZStack {
            Image(image)
                .resizable()
                .scaledToFit()
                .rotationEffect(.degrees(variant % 2 == 0 ? -4 : 3))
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
