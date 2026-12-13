import BitFoundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

// MARK: - Antenna-only conversations

/// Blocking in a private conversation that only exists by antenna (`lxmf_<address>`, opened
/// from a scanned code or from the room). It uses the room's block list (BrandRoom.swift), so
/// the person is hidden by antenna and in the room "Farther away" alike. Conversations with a
/// Bluetooth contact keep bitchat's own block.
enum BrandAntennaBlock {
    /// The LXMF address of an antenna-only conversation, nil for any other conversation.
    static func address(of peerID: PeerID?) -> String? {
        guard let id = peerID?.id, id.hasPrefix(BrandLXMFTransport.scannedPrefix) else { return nil }
        let address = String(id.dropFirst(BrandLXMFTransport.scannedPrefix.count))
        return BrandLXMFTransport.isAddress(address) ? address : nil
    }

    /// The blocked key behind an antenna-only conversation, nil when it is not blocked.
    @MainActor
    static func blockedKey(for peerID: PeerID?, room: BrandRoom) -> Data? {
        address(of: peerID).flatMap { room.blockedKey(forAddress: $0) }
    }

    /// Long press on this message opens the antenna actions instead of bitchat's menu.
    static func handlesMessage(_ message: BitchatMessage, privatePeer: PeerID?, isMine: Bool) -> Bool {
        address(of: privatePeer) != nil && !isMine && message.sender != "system"
    }

    /// A room nickname as a block note keeps it: cleaned, nil when nothing is left.
    @MainActor
    static func noteName(_ nickname: String) -> String? {
        let clean = BrandRoom.displayName(nickname, address: "", ownNickname: nil)
        return clean.isEmpty ? nil : clean
    }

    /// The name to show for the person of an antenna-only conversation: the one kept when
    /// they were blocked, the one they use in the room, or the conversation header's, unless
    /// that is bitchat's "unknown".
    @MainActor
    static func name(for peerID: PeerID?, header: String?, room: BrandRoom) -> String? {
        guard let address = address(of: peerID) else { return nil }
        if let key = room.blockedKey(forAddress: address), let name = room.blockedNotes[key]?.name {
            return name
        }
        if let message = room.messages.last(where: { !$0.isMine && $0.address.hex == address }),
           let name = noteName(message.nickname) {
            return name
        }
        let header = header?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if header.isEmpty || header == String(localized: "common.unknown") { return nil }
        return header
    }

    /// The name, or the start of the address when there is none.
    @MainActor
    static func label(for peerID: PeerID?, header: String?, room: BrandRoom) -> String {
        name(for: peerID, header: header, room: room) ?? BrandBlocked.shortKey(address(of: peerID) ?? "")
    }

    /// Blocks the person of an antenna-only conversation; false when their key is unknown.
    @MainActor
    @discardableResult
    static func block(_ peerID: PeerID?, name: String?, room: BrandRoom,
                      publicKey: @MainActor (PeerID) -> Data? = { BrandMesh.shared.scannedPublicKey($0) }) -> Bool {
        guard let peerID, address(of: peerID) != nil, let key = publicKey(peerID) else { return false }
        room.block(key, note: BrandAntennaBlockNote(name: name, fromConversation: true))
        return true
    }
}

// MARK: - Blocked people: entries

/// One person on the "Blocked people" screen.
struct BrandBlockedEntry: Identifiable, Equatable {
    enum Kind: Hashable {
        /// Blocked in bitchat: Bluetooth (Noise identity), by fingerprint.
        case bluetooth(fingerprint: String)
        /// Blocked in a location room (geohash, Nostr), by public key.
        case location(pubkey: String)
        /// Blocked in the room "Farther away" or an antenna conversation, by Reticulum key.
        case antenna(publicKey: Data)
    }

    enum Section: Int, Comparable {
        case nearby, antenna
        static func < (lhs: Section, rhs: Section) -> Bool { lhs.rawValue < rhs.rawValue }
    }

    /// What the line under the name says.
    enum Detail: Equatable {
        /// The start of the key.
        case key
        /// Blocked in the room "Farther away".
        case room
        /// Blocked in a private conversation by antenna.
        case conversation
    }

    let kind: Kind
    /// Petname or claimed nickname; nil shows "No name".
    let name: String?
    /// The first 8 hex characters of the key, as "a1b2 c3d4".
    let shortKey: String
    let detail: Detail
    /// For an antenna block, the note to put back on undo.
    var note: BrandAntennaBlockNote? = nil

    var id: Kind { kind }

    var section: Section {
        if case .antenna = kind { return .antenna }
        return .nearby
    }

    /// The name, or the start of the key when there is none (undo banner, VoiceOver).
    var label: String { name ?? shortKey }
}

/// Where the blocks live: bitchat's identity store for Bluetooth and location rooms, the
/// antenna room's list for antenna blocks. A protocol so the logic can be tested.
@MainActor
protocol BrandBlockStore: AnyObject {
    func blockedIdentities() -> [SocialIdentity]
    func setIdentityBlocked(_ fingerprint: String, _ blocked: Bool)
    func blockedLocationKeys() -> Set<String>
    func locationNickname(_ pubkey: String) -> String?
    func setLocationBlocked(_ pubkey: String, _ blocked: Bool)
    var room: BrandRoom { get }
}

enum BrandBlocked {
    /// The nickname bitchat gives an identity it creates only to block or favorite it.
    static let placeholderNickname = "Unknown"

    /// Petname first, then the claimed nickname; nil when neither says anything.
    static func name(petname: String?, nickname: String?) -> String? {
        for candidate in [petname, nickname] {
            let clean = candidate?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !clean.isEmpty, clean != placeholderNickname { return clean }
        }
        return nil
    }

    /// The first 8 hex characters of a key, in 2 groups of 4: "a1b2 c3d4".
    static func shortKey(_ hex: String) -> String {
        let start = hex.lowercased().prefix(8)
        guard start.count > 4 else { return String(start) }
        return "\(start.prefix(4)) \(start.dropFirst(4))"
    }

    /// Every block, Bluetooth and location rooms first, then antenna; by name within each
    /// section, people without a name last.
    @MainActor
    static func entries(_ store: BrandBlockStore) -> [BrandBlockedEntry] {
        var entries = store.blockedIdentities().filter(\.isBlocked).map { identity in
            BrandBlockedEntry(kind: .bluetooth(fingerprint: identity.fingerprint),
                              name: name(petname: identity.localPetname, nickname: identity.claimedNickname),
                              shortKey: shortKey(identity.fingerprint), detail: .key)
        }
        entries += store.blockedLocationKeys().map { pubkey in
            BrandBlockedEntry(kind: .location(pubkey: pubkey.lowercased()),
                              name: name(petname: nil, nickname: store.locationNickname(pubkey)),
                              shortKey: shortKey(pubkey), detail: .key)
        }
        let room = store.room
        entries += room.blocked.map { key in
            let note = room.blockedNotes[key]
            return BrandBlockedEntry(kind: .antenna(publicKey: key), name: name(petname: nil, nickname: note?.name),
                                     shortKey: shortKey(BrandLXMFAddressCodec.deliveryHash(key).hexEncodedString()),
                                     detail: note?.fromConversation == true ? .conversation : .room, note: note)
        }
        return entries.sorted { a, b in
            if a.section != b.section { return a.section < b.section }
            switch (a.name, b.name) {
            case let (x?, y?) where x.localizedCaseInsensitiveCompare(y) != .orderedSame:
                return x.localizedCaseInsensitiveCompare(y) == .orderedAscending
            case (.some, nil): return true
            case (nil, .some): return false
            default: return a.shortKey < b.shortKey
            }
        }
    }

    /// Blocks or unblocks through the same call the block was made with.
    @MainActor
    static func set(_ entry: BrandBlockedEntry, blocked: Bool, in store: BrandBlockStore) {
        switch entry.kind {
        case .bluetooth(let fingerprint): store.setIdentityBlocked(fingerprint, blocked)
        case .location(let pubkey): store.setLocationBlocked(pubkey, blocked)
        case .antenna(let key):
            if blocked { store.room.block(key, note: entry.note) } else { store.room.unblock(key) }
        }
    }
}

/// bitchat's stores as the running app holds them.
@MainActor
final class BrandLiveBlockStore: BrandBlockStore {
    private var chat: ChatViewModel? { BrandMesh.shared.transport.eventDelegate as? ChatViewModel }

    var room: BrandRoom { BrandRoom.shared }

    func blockedIdentities() -> [SocialIdentity] {
        (chat?.identityManager as? SecureIdentityStateManager)?.blockedSocialIdentities() ?? []
    }

    /// As `/block` and `/unblock` do, then the people list is rebuilt.
    func setIdentityBlocked(_ fingerprint: String, _ blocked: Bool) {
        guard let chat else { return }
        chat.identityManager.setBlocked(fingerprint, isBlocked: blocked)
        chat.unifiedPeerService.refreshPeers()
    }

    func blockedLocationKeys() -> Set<String> {
        chat?.identityManager.getBlockedNostrPubkeys() ?? []
    }

    func locationNickname(_ pubkey: String) -> String? {
        chat?.geoNicknames[pubkey.lowercased()]
    }

    /// As `/block` and `/unblock` do in a location room.
    func setLocationBlocked(_ pubkey: String, _ blocked: Bool) {
        guard let chat else { return }
        chat.identityManager.setNostrBlocked(pubkey, isBlocked: blocked)
        chat.geohashBlockListDidChange()
    }
}

/// The list the settings screen shows, with the last unblock that can still be undone.
@MainActor
final class BrandBlockedPeople: ObservableObject {
    /// How long "Undo" stays on screen.
    static let undoDuration: TimeInterval = 8

    @Published private(set) var entries: [BrandBlockedEntry] = []
    @Published private(set) var undoable: BrandBlockedEntry?
    private let store: BrandBlockStore

    init(store: BrandBlockStore) {
        self.store = store
        reload()
    }

    static func live() -> BrandBlockedPeople {
        BrandBlockedPeople(store: BrandLiveBlockStore())
    }

    func reload() {
        entries = BrandBlocked.entries(store)
    }

    func unblock(_ entry: BrandBlockedEntry) {
        BrandBlocked.set(entry, blocked: false, in: store)
        undoable = entry
        reload()
    }

    /// Blocks the last unblocked person again, through the same store.
    func undo() {
        guard let entry = undoable else { return }
        BrandBlocked.set(entry, blocked: true, in: store)
        undoable = nil
        reload()
    }

    func dismissUndo() {
        undoable = nil
    }
}

// MARK: - Blocked people: screen

/// Settings › Blocked people: everyone blocked, by Bluetooth, in location rooms and by antenna.
struct BrandBlockedPeopleView: View {
    @ObservedObject var people: BrandBlockedPeople
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private var nearby: [BrandBlockedEntry] { people.entries.filter { $0.section == .nearby } }
    private var antenna: [BrandBlockedEntry] { people.entries.filter { $0.section == .antenna } }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                BrandSettingsNote("brand.blocked.intro")
                    .padding(.horizontal, 20)
                    .padding(.top, 8)
                if people.entries.isEmpty {
                    Text("brand.blocked.empty", tableName: "Brand")
                        .font(.brand(size: 16, weight: .semibold))
                        .foregroundColor(BrandSettingsStyle.muted)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 48)
                }
                if !nearby.isEmpty {
                    BrandSettingsSection("brand.blocked.section_nearby") { rows(nearby) }
                }
                if !antenna.isEmpty {
                    BrandSettingsSection("brand.blocked.section_antenna") { rows(antenna) }
                }
            }
            .padding(.bottom, 32)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(title: "brand.blocked.title", onBack: { dismiss() })
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let entry = people.undoable {
                BrandUndoBanner(entry: entry) { people.undo() }
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: 0.2), value: people.undoable)
        .background(BrandSettingsStyle.page(colorScheme).ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .onAppear { people.reload() }
        .onDisappear { people.dismissUndo() }
        .task(id: people.undoable?.id) {
            guard people.undoable != nil else { return }
            try? await Task.sleep(nanoseconds: UInt64(BrandBlockedPeople.undoDuration * 1_000_000_000))
            if !Task.isCancelled { people.dismissUndo() }
        }
    }

    private func rows(_ entries: [BrandBlockedEntry]) -> some View {
        ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
            if index > 0 { BrandSettingsDivider() }
            BrandBlockedRow(entry: entry) {
                withAnimation { people.unblock(entry) }
                #if os(iOS)
                UIAccessibility.post(notification: .announcement, argument: BrandUndoBanner.text(entry))
                #endif
            }
        }
    }
}

private struct BrandBlockedRow: View {
    let entry: BrandBlockedEntry
    let onUnblock: () -> Void

    private var subtitle: String {
        switch entry.detail {
        case .key: return entry.shortKey
        case .room: return String(localized: "brand.blocked.detail_room", table: "Brand")
        case .conversation: return String(localized: "brand.blocked.detail_conversation", table: "Brand")
        }
    }

    var body: some View {
        HStack(spacing: 12) {
            BrandInitialAvatar(name: entry.name)
            VStack(alignment: .leading, spacing: 2) {
                Group {
                    if let name = entry.name {
                        Text(verbatim: name)
                    } else {
                        Text("brand.blocked.no_name", tableName: "Brand")
                    }
                }
                .font(.brand(size: 16, weight: .bold))
                .foregroundColor(BrandColor.text)
                .lineLimit(1)
                Text(verbatim: subtitle)
                    .font(.brand(size: 13))
                    .foregroundColor(BrandSettingsStyle.muted)
                    .lineLimit(1)
            }
            .accessibilityElement(children: .combine)
            Spacer(minLength: 8)
            BrandUnblockButton(name: entry.label, action: onUnblock)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }
}

/// A round initial, or a silhouette for someone without a name.
private struct BrandInitialAvatar: View {
    let name: String?

    var body: some View {
        ZStack {
            Circle().fill(BrandColor.apricot)
            if let initial = name?.first {
                Text(verbatim: String(initial).uppercased())
                    .font(.brand(size: 17, weight: .bold))
                    .foregroundColor(BrandColor.ink)
            } else {
                Image(systemName: "person.fill")
                    .font(.brand(size: 16, weight: .semibold))
                    .foregroundColor(BrandColor.ink.opacity(0.8))
            }
        }
        .frame(width: 40, height: 40)
        .accessibilityHidden(true)
    }
}

/// The outlined "Unblock" pill, 44 points tall to tap.
struct BrandUnblockButton: View {
    let name: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text("brand.blocked.unblock", tableName: "Brand")
                .font(.brand(size: 14, weight: .bold))
                .foregroundColor(BrandColor.accent)
                .lineLimit(1)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .overlay(Capsule().stroke(BrandColor.accent, lineWidth: 1.5))
                .frame(minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(verbatim: String(format: String(localized: "brand.blocked.unblock_named", table: "Brand"), name)))
    }
}

/// "<name> is unblocked", with Undo, at the bottom of the screen.
private struct BrandUndoBanner: View {
    let entry: BrandBlockedEntry
    let onUndo: () -> Void

    static func text(_ entry: BrandBlockedEntry) -> String {
        String(format: String(localized: "brand.blocked.unblocked", table: "Brand"), entry.label)
    }

    var body: some View {
        HStack(spacing: 12) {
            Text(verbatim: Self.text(entry))
                .font(.brand(size: 15, weight: .semibold))
                .foregroundColor(BrandColor.ivory)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 8)
            Button(action: onUndo) {
                Text("brand.blocked.undo", tableName: "Brand")
                    .font(.brand(size: 15, weight: .heavy))
                    .foregroundColor(BrandColor.apricot)
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.leading, 18)
        .padding(.trailing, 10)
        .padding(.vertical, 4)
        .background(RoundedRectangle(cornerRadius: 14).fill(BrandColor.band))
        .padding(.horizontal, 16)
        .padding(.bottom, 12)
    }
}

// MARK: - Antenna-only conversations: menu, sheet, composer

extension View {
    /// bitchat's long-press menu on a message, or, for a received message of an antenna-only
    /// conversation, the antenna actions (copy, block).
    func brandMessageMenu<Menu: View>(_ message: BitchatMessage, privatePeer: PeerID?, isMine: Bool,
                                      @ViewBuilder menu: @escaping () -> Menu) -> some View {
        modifier(BrandMessageMenu(message: message, privatePeer: privatePeer, isMine: isMine, menu: menu))
    }
}

private struct BrandMessageMenu<Menu: View>: ViewModifier {
    let message: BitchatMessage
    let privatePeer: PeerID?
    let isMine: Bool
    let menu: () -> Menu
    @EnvironmentObject private var privateConversationModel: PrivateConversationModel
    @State private var showingActions = false

    func body(content: Content) -> some View {
        if BrandAntennaBlock.handlesMessage(message, privatePeer: privatePeer, isMine: isMine) {
            content
                .onLongPressGesture { showingActions = true }
                .accessibilityAction(named: Text("brand.blocked.message_actions", tableName: "Brand")) {
                    showingActions = true
                }
                .sheet(isPresented: $showingActions) {
                    BrandAntennaMessageActions(message: message, peerID: privatePeer,
                                               header: privateConversationModel.selectedHeaderState?.displayName) {
                        showingActions = false
                    }
                }
        } else {
            content.contextMenu { menu() }
        }
    }
}

/// Actions on a received message of an antenna-only conversation, as in the room.
private struct BrandAntennaMessageActions: View {
    let message: BitchatMessage
    let peerID: PeerID?
    /// The conversation header's name, a fallback for the person's name.
    let header: String?
    let onDone: () -> Void
    @ObservedObject private var room = BrandRoom.shared
    private var blocked: Bool { BrandAntennaBlock.blockedKey(for: peerID, room: room) != nil }

    var body: some View {
        let label = BrandAntennaBlock.label(for: peerID, header: header, room: room)
        VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: label)
                .font(.brand(size: 20, weight: .heavy))
                .foregroundColor(BrandColor.title)
                .lineLimit(1)
                .accessibilityAddTraits(.isHeader)
                .padding(.horizontal, 20)
            Text(verbatim: message.content)
                .font(.brand(size: 14))
                .foregroundColor(BrandColor.muted)
                .lineLimit(3)
                .padding(.leading, 12)
                .overlay(alignment: .leading) { BrandColor.apricot.frame(width: 3) }
                .padding(.horizontal, 20)
                .padding(.top, 8)
                .padding(.bottom, 10)
            BrandSheetAction(icon: "doc.on.doc", title: Text("brand.far_room.copy", tableName: "Brand")) {
                #if os(iOS)
                UIPasteboard.general.string = message.content
                #endif
                onDone()
            }
            if !blocked {
                BrandSheetAction(icon: "hand.raised",
                                 title: Text(verbatim: String(format: String(localized: "brand.blocked.block_named", table: "Brand"), label)),
                                 hint: Text("brand.blocked.block_hint", tableName: "Brand"), danger: true) {
                    BrandAntennaBlock.block(peerID, name: BrandAntennaBlock.name(for: peerID, header: header, room: room), room: room)
                    onDone()
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.top, 24)
        .padding(.bottom, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(BrandColor.page.ignoresSafeArea())
        .presentationDetents([.height(blocked ? 200 : 300)])
        .presentationDragIndicator(.visible)
    }
}

/// The composer of a private conversation, or, once its antenna-only contact is blocked, a bar
/// that says so with an "Unblock" button.
struct BrandBlockedComposerGate<Content: View>: View {
    let peerID: PeerID?
    let headerName: String?
    let content: Content
    @ObservedObject private var room = BrandRoom.shared

    init(peerID: PeerID?, headerName: String?, @ViewBuilder content: () -> Content) {
        self.peerID = peerID
        self.headerName = headerName
        self.content = content()
    }

    var body: some View {
        if let key = BrandAntennaBlock.blockedKey(for: peerID, room: room) {
            let label = BrandAntennaBlock.label(for: peerID, header: headerName, room: room)
            HStack(spacing: 12) {
                Text(verbatim: String(format: String(localized: "brand.blocked.composer", table: "Brand"), label))
                    .font(.brand(size: 14))
                    .foregroundColor(BrandColor.muted)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                BrandUnblockButton(name: label) { room.unblock(key) }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(BrandColor.page)
            .overlay(alignment: .top) { BrandColor.line.frame(height: 1) }
        } else {
            content
        }
    }
}
