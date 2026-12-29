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
        address(of: privatePeer) != nil && !isMine && !message.brandIsSystem
    }

    /// A room nickname as a block note keeps it: cleaned, nil when nothing is left.
    @MainActor
    static func noteName(_ nickname: String) -> String? {
        let clean = BrandRoom.displayName(nickname, address: "", ownNickname: nil)
        return clean.isEmpty ? nil : clean
    }

    /// The name to show for the person of an antenna-only conversation: the one kept when
    /// they were blocked, the one given here, the one they use in the room, or the conversation
    /// header's, unless that is bitchat's "unknown" or the start of the address.
    @MainActor
    static func name(for peerID: PeerID?, header: String?, room: BrandRoom,
                     given: @MainActor (PeerID) -> String? = { BrandMesh.shared.antennaNames[$0] }) -> String? {
        guard let peerID, let address = address(of: peerID) else { return nil }
        if let key = room.blockedKey(forAddress: address), let name = room.blockedNotes[key]?.name {
            return name
        }
        if let name = given(peerID) { return name }
        if let message = room.messages.last(where: { !$0.isMine && $0.address.hex == address }),
           let name = noteName(message.nickname) {
            return name
        }
        let header = header?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if header.isEmpty || [String(localized: "common.unknown"), BrandBlocked.shortKey(address)].contains(header) { return nil }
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
    /// The blocked identities only.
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
        var entries = store.blockedIdentities().map { identity in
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
    private var chat: ChatViewModel? { BrandMesh.shared.chatViewModel }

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

// MARK: - Antenna-only conversations: menu, sheet, composer

extension View {
    /// bitchat's long-press menu on a message, or, for a received message of an antenna-only
    /// conversation, the antenna actions (copy, report, block). `onReport` opens the report of the
    /// message, over the list. My own messages open theirs (BrandOutgoing.swift).
    func brandMessageMenu<Menu: View>(_ message: BitchatMessage, privatePeer: PeerID?, isMine: Bool,
                                      onReport: @escaping () -> Void, @ViewBuilder menu: @escaping () -> Menu) -> some View {
        modifier(BrandMessageMenu(message: message, privatePeer: privatePeer, isMine: isMine, onReport: onReport, menu: menu))
    }
}

private struct BrandMessageMenu<Menu: View>: ViewModifier {
    let message: BitchatMessage
    let privatePeer: PeerID?
    let isMine: Bool
    let onReport: () -> Void
    let menu: () -> Menu
    @EnvironmentObject private var privateConversationModel: PrivateConversationModel
    @State private var showingActions = false
    /// "Report" opens once the actions sheet is gone.
    @State private var reportAfterSheet = false
    /// The message goes again once its sheet is gone: its row leaves with it.
    @State private var resendAfterSheet = false
    @EnvironmentObject private var conversationUIModel: ConversationUIModel

    func body(content: Content) -> some View {
        if BrandAntennaBlock.handlesMessage(message, privatePeer: privatePeer, isMine: isMine) {
            content
                .onLongPressGesture { showingActions = true }
                .accessibilityAction(named: Text("brand.blocked.message_actions", tableName: "Brand")) {
                    showingActions = true
                }
                .sheet(isPresented: $showingActions, onDismiss: {
                    guard reportAfterSheet else { return }
                    reportAfterSheet = false
                    onReport()
                }, content: {
                    BrandAntennaMessageActions(message: message, peerID: privatePeer,
                                               header: privateConversationModel.selectedHeaderState?.displayName,
                                               onReport: {
                                                   reportAfterSheet = true
                                                   showingActions = false
                                               }, onDone: { showingActions = false })
                })
        } else if isMine {
            let canResend = conversationUIModel.canResend(message)
            let canCopy = conversationUIModel.mediaAttachment(for: message) == nil
            content
                .onLongPressGesture { showingActions = canResend || canCopy }
                .accessibilityActions {
                    if canResend || canCopy {
                        Button { showingActions = true } label: { Text("brand.blocked.message_actions", tableName: "Brand") }
                    }
                }
                .sheet(isPresented: $showingActions, onDismiss: {
                    guard resendAfterSheet else { return }
                    resendAfterSheet = false
                    conversationUIModel.resend(message)
                }, content: {
                    BrandOwnMessageActions(message: message, canResend: canResend, canCopy: canCopy,
                                           onResend: {
                                               resendAfterSheet = true
                                               showingActions = false
                                           }, onDone: { showingActions = false })
                })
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
    let onReport: () -> Void
    let onDone: () -> Void
    @ObservedObject private var room = BrandRoom.shared
    private var blocked: Bool { BrandAntennaBlock.blockedKey(for: peerID, room: room) != nil }

    var body: some View {
        // Scrolls when large text makes the actions taller than the sheet.
        ScrollView {
            actions
        }
        .background(BrandColor.page.ignoresSafeArea())
        .presentationDetents([.height(blocked ? 256 : 356), .large])
        .presentationDragIndicator(.visible)
    }

    private var actions: some View {
        let label = BrandAntennaBlock.label(for: peerID, header: header, room: room)
        return VStack(alignment: .leading, spacing: 0) {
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
            BrandSheetAction(icon: "flag", title: Text("brand.report.action", tableName: "Brand"),
                             hint: Text("brand.report.action.hint", tableName: "Brand"), action: onReport)
            if !blocked {
                BrandSheetAction(icon: "hand.raised",
                                 title: Text(verbatim: String.brandFormat("brand.blocked.block_named", label)),
                                 hint: Text("brand.blocked.block_hint", tableName: "Brand"), danger: true) {
                    BrandAntennaBlock.block(peerID, name: BrandAntennaBlock.name(for: peerID, header: header, room: room), room: room)
                    onDone()
                }
            }
        }
        .padding(.top, 24)
        .padding(.bottom, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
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
                Text(verbatim: String.brandFormat("brand.blocked.composer", label))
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
