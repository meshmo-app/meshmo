import BitFoundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

/// The public antenna room "Plus loin", laid out like "Autour de moi": header, bubbles with
/// the author's name above, a line above the composer that says who can read the room or
/// why a message cannot leave, text-only composer. Tapping a message opens its actions.
struct BrandRoomView: View {
    let onClose: () -> Void
    /// Opens the private conversation with an author (lxmf_<address>).
    let openConversation: (PeerID) -> Void

    @ObservedObject private var room = BrandRoom.shared
    @ObservedObject private var mesh = BrandMesh.shared
    @ObservedObject private var relay = BrandRelay.shared
    @StateObject private var draft = BrandRoomDraft()
    @State private var selected: BrandRoomMessage?
    /// "Write privately" opens the conversation once the actions sheet is gone.
    @State private var chatAfterSheet: PeerID?
    /// "Report" opens the report once the actions sheet is gone.
    @State private var reportAfterSheet: BrandRoomMessage?
    @State private var reported: BrandRoomMessage?
    /// The newest message is on screen: only then do arrivals and the keyboard move the list.
    @State private var isAtBottom = true
    /// Ticks once a second while the 30 s spacing runs.
    @State private var now = Date()

    private var online: Bool { mesh.isLongRangeOnline }

    private var addressReady: Bool {
        if case .running = mesh.status { return true }
        return false
    }

    private var gate: BrandRoom.Gate {
        BrandRoom.gate(draft.text.trimmingCharacters(in: .whitespacesAndNewlines), online: online, addressReady: addressReady,
                       sinceLastSend: room.lastSent.map { now.timeIntervalSince($0) })
    }

    var body: some View {
        // Read once per render, not for each bubble.
        let contactNames = BrandRoom.contactNames()
        VStack(spacing: 0) {
            header
            GeometryReader { geometry in
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 6) {
                            ForEach(room.messages) { message in
                                bubble(message, name: name(of: message, contactNames: contactNames)).id(message.id)
                                    .onAppear { if message.id == room.messages.last?.id { isAtBottom = true } }
                                    .onDisappear { if message.id == room.messages.last?.id { isAtBottom = false } }
                            }
                        }
                        .padding(12)
                    }
                    // The room opens on its latest message, once the list is laid out.
                    .onAppear {
                        guard let id = room.messages.last?.id else { return }
                        DispatchQueue.main.async { proxy.scrollTo(id, anchor: .bottom) }
                    }
                    // An arrival leaves a reader further up where they are; my own message shows.
                    .onChange(of: room.messages.last?.id) { id in
                        guard let id, isAtBottom || room.messages.last?.isMine == true else { return }
                        withAnimation { proxy.scrollTo(id, anchor: .bottom) }
                    }
                    .brandKeepsBottom(height: geometry.size.height, isAtBottom: isAtBottom) {
                        if let id = room.messages.last?.id { proxy.scrollTo(id, anchor: .bottom) }
                    }
                    .scrollDismissesKeyboard(.interactively)
                }
            }
            notice
            composer
        }
        .background(BrandColor.page.ignoresSafeArea())
        .sheet(item: $selected, onDismiss: openAfterSheet) { message in
            BrandRoomActions(message: message, name: name(of: message, contactNames: contactNames), onDone: { selected = nil },
                             onWritePrivately: { writePrivately(to: message) },
                             onReport: {
                                 reportAfterSheet = message
                                 selected = nil
                             },
                             onBlock: { block(message) })
        }
        .sheet(item: $reported) { message in
            let name = name(of: message, contactNames: contactNames)
            BrandReportView(message: BrandReportedMessage(id: message.id, name: name, sender: name, words: message.text,
                                                          place: String(localized: "brand.far_room.title", table: "Brand"),
                                                          date: message.timestamp),
                            block: { block(message) }, onDone: { reported = nil })
        }
        .task(id: room.notice) {
            guard room.notice != nil else { return }
            try? await Task.sleep(nanoseconds: UInt64(BrandRoom.noticeDuration * 1_000_000_000))
            if !Task.isCancelled { room.clearNotice() }
        }
        .task(id: room.lastSent) {
            guard let lastSent = room.lastSent else { return }
            while !Task.isCancelled, Date().timeIntervalSince(lastSent) < BrandRoom.sendInterval {
                now = Date()
                try? await Task.sleep(nanoseconds: 1_000_000_000)
            }
            now = Date()
        }
    }

    /// Opens the private conversation with the author, or returns the name of the Bluetooth
    /// contact their address already belongs to.
    private func writePrivately(to message: BrandRoomMessage) -> String? {
        switch try? mesh.openScanned(message.address) {
        case .conversation(let peerID):
            // The sheet leaves at once, so the conversation coming up is the only move on screen.
            chatAfterSheet = peerID
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) { selected = nil }
            return nil
        case .linked(let name): return name
        case nil: return nil
        }
    }

    private func openAfterSheet() {
        if let message = reportAfterSheet {
            reportAfterSheet = nil
            reported = message
            return
        }
        guard let peerID = chatAfterSheet else { return }
        chatAfterSheet = nil
        openConversation(peerID)
    }

    private func block(_ message: BrandRoomMessage) {
        room.block(message.publicKey, note: BrandAntennaBlockNote(
            name: BrandAntennaBlock.noteName(message.nickname), fromConversation: false))
        selected = nil
    }

    /// Through our antenna, or a nearby Meshmo's and how far it is.
    private var subtitle: String {
        if mesh.antenna.rememberedAntenna == nil, let nearby = relay.nearby {
            return String.brandFormat("brand.far_room.nearby", BrandRelayText.distance(nearby))
        }
        return String(localized: "brand.far_room.subtitle", table: "Brand")
    }

    private var header: some View {
        HStack(spacing: 10) {
            Button(action: onClose) {
                Image(systemName: "chevron.left")
                    .font(.brand(size: 20, weight: .bold))
                    // Ivory on the forest band, as the home band's buttons.
                    .foregroundColor(BrandColor.ivory)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(Text("brand.header.back_home", tableName: "Brand"))
            BrandRoomDisc(paper: .apricot, systemName: "antenna.radiowaves.left.and.right")
            VStack(alignment: .leading, spacing: 1) {
                Text("brand.far_room.title", tableName: "Brand")
                    .font(.brand(size: 20, weight: .heavy))
                    .foregroundColor(BrandColor.title)
                    .lineLimit(1)
                    .accessibilityAddTraits(.isHeader)
                Text(verbatim: subtitle)
                    .font(.brand(size: 14))
                    .foregroundColor(BrandColor.muted)
                    .lineLimit(1)
            }
            Spacer()
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .brandForestHeader()
    }

    private func name(of message: BrandRoomMessage, contactNames: [String]) -> String {
        BrandRoom.author(of: message, ownNickname: mesh.transport.myNickname, contactNames: contactNames)
    }

    private func bubble(_ message: BrandRoomMessage, name: String) -> some View {
        Button { selected = message } label: {
            VStack(alignment: message.isMine ? .trailing : .leading, spacing: 2) {
                if !message.isMine {
                    Text(verbatim: name)
                        .font(.brand(size: 12, weight: .bold))
                        .foregroundColor(BrandNameColor.color(for: name.lowercased()))
                        .padding(.leading, 14)
                }
                BrandMessageBubble(isSelf: message.isMine) {
                    Text(verbatim: message.text)
                        .font(.brand(size: 16))
                        .foregroundColor(BrandColor.text)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                        .brandMessageFooter(BrandMessageFooter(timestamp: message.timestamp, isMine: message.isMine))
                }
            }
            .frame(maxWidth: .infinity, alignment: message.isMine ? .trailing : .leading)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }

    /// Seconds left before the next message may leave.
    private var waitLeft: Int {
        guard let lastSent = room.lastSent else { return 0 }
        return max(1, Int((BrandRoom.sendInterval - now.timeIntervalSince(lastSent)).rounded(.up)))
    }

    /// The reason a message cannot leave, nil when nothing stops it.
    private var warning: String? {
        let text = { (key: String) in String(localized: String.LocalizationValue(key), table: "Brand") }
        switch (gate, room.notice) {
        case (.offline, _): return text("brand.far_room.offline")
        case (.preparing, _): return text("brand.antenna.address_preparing")
        case (.tooLong, _): return text("brand.far_room.too_long")
        case (.wait, _): return String(format: text("brand.far_room.wait_countdown"), waitLeft)
        case (_, .command): return text("brand.far_room.no_commands")
        case (_, .wait): return text("brand.far_room.wait")
        case (_, .failed): return text("brand.far_room.failed")
        default: return nil
        }
    }

    /// Who can read the room, or why a message cannot leave (Android's BrandFarRoomNotice).
    private var notice: some View {
        let warning = warning
        return Text(verbatim: warning ?? String(localized: "brand.far_room.reminder", table: "Brand"))
            .font(.brand(size: 13, weight: warning == nil ? .regular : .semibold))
            // Rust on light paper, apricot on dark only.
            .foregroundColor(warning == nil ? BrandColor.muted : BrandColor.rust)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .overlay(alignment: .top) { BrandColor.line.frame(height: 1) }
            .onChange(of: gate == .wait ? "wait" : warning) { _ in
                // The countdown is announced once, not every second.
                #if os(iOS)
                if let warning { UIAccessibility.post(notification: .announcement, argument: warning) }
                #endif
            }
    }

    private var composer: some View {
        HStack(spacing: 10) {
            TextField(String(localized: "content.input.placeholder.mesh"), text: $draft.text, axis: .vertical)
                .font(.brand(size: 17))
                .lineLimit(1...5)
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(Capsule().fill(BrandColor.card))
            let enabled = !BrandRoom.blocksComposer(gate) && gate != .empty && !room.sending
            Button(action: send) {
                Image(systemName: "arrow.up")
                    .font(.brand(size: 20, weight: .bold))
                    .foregroundColor(BrandColor.ivory)
                    .frame(width: 44, height: 44)
                    .background(Circle().fill(BrandColor.forest))
            }
            .disabled(!enabled)
            .opacity(enabled ? 1 : 0.4)
            .accessibilityLabel(Text("content.accessibility.send_message"))
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
    }

    private func send() {
        draft.send(to: room, nickname: mesh.transport.myNickname, online: online, addressReady: addressReady)
    }
}

/// Actions on a message of the room: copy it and, for someone else's message, write privately
/// to its author by antenna, report the message or block the author.
private struct BrandRoomActions: View {
    let message: BrandRoomMessage
    let name: String
    let onDone: () -> Void
    /// Opens the conversation, or returns the Bluetooth contact the address belongs to.
    let onWritePrivately: () -> String?
    let onReport: () -> Void
    let onBlock: () -> Void
    @State private var linkedName: String?

    var body: some View {
        // Scrolls when large text makes the actions taller than the sheet.
        ScrollView {
            actions
        }
        .background(BrandColor.page.ignoresSafeArea())
        .presentationDetents([.height(message.isMine ? 180 : linkedName == nil ? 376 : 426), .large])
        .presentationDragIndicator(.visible)
    }

    private var actions: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: name)
                .font(.brand(size: 20, weight: .heavy))
                .foregroundColor(BrandColor.title)
                .lineLimit(1)
                .accessibilityAddTraits(.isHeader)
                .padding(.horizontal, 20)
            Text(verbatim: message.text)
                .font(.brand(size: 14))
                .foregroundColor(BrandColor.muted)
                .lineLimit(2)
                .padding(.horizontal, 20)
                .padding(.top, 4)
                .padding(.bottom, 8)
            action(icon: "doc.on.doc", title: "brand.far_room.copy") {
                #if os(iOS)
                UIPasteboard.general.string = message.text
                #endif
                onDone()
            }
            if !message.isMine {
                action(icon: "antenna.radiowaves.left.and.right", title: "brand.far_room.write_private",
                       hint: "brand.far_room.write_private_hint") { linkedName = onWritePrivately() }
                if let linkedName {
                    Text(verbatim: String.brandFormat("brand.lxmf.address_linked", linkedName))
                        .font(.brand(size: 13, weight: .semibold))
                        .foregroundColor(BrandColor.rust)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 20)
                        .padding(.leading, 40)
                }
                action(icon: "flag", title: "brand.report.action", hint: "brand.report.action.hint", action: onReport)
                action(icon: "hand.raised", title: "brand.far_room.block", hint: "brand.far_room.block_hint",
                       danger: true, action: onBlock)
            }
        }
        .padding(.top, 24)
        .padding(.bottom, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func action(icon: String, title: LocalizedStringKey, hint: LocalizedStringKey? = nil,
                        danger: Bool = false, action: @escaping () -> Void) -> some View {
        BrandSheetAction(icon: icon, title: Text(title, tableName: "Brand"), hint: hint.map { Text($0, tableName: "Brand") },
                         danger: danger, action: action)
    }
}

/// One row of an action sheet: icon, title and an optional hint; red when it is destructive.
struct BrandSheetAction: View {
    let icon: String
    let title: Text
    var hint: Text? = nil
    var danger = false
    let action: () -> Void

    var body: some View {
        let ink = danger ? BrandColor.danger : BrandColor.text
        Button(action: action) {
            HStack(spacing: 16) {
                Image(systemName: icon)
                    .font(.brand(size: 20))
                    .foregroundColor(ink)
                    .frame(width: 24)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    title
                        .font(.brand(size: 16, weight: .semibold))
                        .foregroundColor(ink)
                    if let hint {
                        hint
                            .font(.brand(size: 13))
                            .foregroundColor(BrandColor.muted)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                Spacer(minLength: 0)
            }
            .frame(minHeight: 56)
            .padding(.horizontal, 20)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
