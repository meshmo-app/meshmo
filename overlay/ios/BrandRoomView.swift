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
    @State private var draft = ""
    @State private var selected: BrandRoomMessage?

    private var online: Bool { mesh.radioState == "online" }

    private var addressReady: Bool {
        if case .running = mesh.status { return true }
        return false
    }

    private var gate: BrandRoom.Gate {
        BrandRoom.gate(draft.trimmingCharacters(in: .whitespacesAndNewlines), online: online, addressReady: addressReady)
    }

    var body: some View {
        VStack(spacing: 0) {
            header
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 6) {
                        ForEach(room.messages) { message in
                            bubble(message).id(message.id)
                        }
                    }
                    .padding(12)
                }
                .onChange(of: room.messages.last?.id) { id in
                    if let id { withAnimation { proxy.scrollTo(id, anchor: .bottom) } }
                }
            }
            notice
            composer
        }
        .background(BrandColor.page.ignoresSafeArea())
        .sheet(item: $selected) { message in
            BrandRoomActions(message: message, name: name(of: message), onDone: { selected = nil },
                             onWritePrivately: {
                                 selected = nil
                                 if let peerID = try? mesh.openScanned(message.address) { openConversation(peerID) }
                             },
                             onBlock: {
                                 room.block(message.publicKey)
                                 selected = nil
                             })
        }
        .task(id: room.notice) {
            guard room.notice != nil else { return }
            try? await Task.sleep(nanoseconds: UInt64(BrandRoom.noticeDuration * 1_000_000_000))
            if !Task.isCancelled { room.clearNotice() }
        }
    }

    private var header: some View {
        HStack(spacing: 10) {
            Button(action: onClose) {
                Image(systemName: "chevron.left")
                    .font(.brand(size: 20, weight: .bold))
                    .foregroundColor(BrandColor.accent)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(Text("brand.header.back_home", tableName: "Brand"))
            Image(systemName: "antenna.radiowaves.left.and.right")
                .font(.brand(size: 18, weight: .semibold))
                .foregroundColor(BrandColor.ink)
                .frame(width: 44, height: 44)
                .background(Circle().fill(BrandColor.apricot))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text("brand.far_room.title", tableName: "Brand")
                    .font(.brand(size: 20, weight: .heavy))
                    .foregroundColor(BrandColor.title)
                    .lineLimit(1)
                    .accessibilityAddTraits(.isHeader)
                Text("brand.far_room.subtitle", tableName: "Brand")
                    .font(.brand(size: 14))
                    .foregroundColor(BrandColor.muted)
                    .lineLimit(1)
            }
            Spacer()
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .overlay(alignment: .bottom) { BrandColor.line.frame(height: 1) }
    }

    private func name(of message: BrandRoomMessage) -> String {
        BrandRoom.author(of: message, ownNickname: mesh.transport.myNickname)
    }

    private func bubble(_ message: BrandRoomMessage) -> some View {
        Button { selected = message } label: {
            VStack(alignment: message.isMine ? .trailing : .leading, spacing: 2) {
                if !message.isMine {
                    Text(verbatim: name(of: message))
                        .font(.brand(size: 12, weight: .bold))
                        .foregroundColor(BrandColor.rust)
                        .padding(.leading, 14)
                }
                BrandMessageBubble(isSelf: message.isMine) {
                    Text(verbatim: message.text)
                        .font(.brand(size: 16))
                        .foregroundColor(message.isMine ? BrandColor.ink : BrandColor.text)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Text(message.timestamp, style: .time)
                    .font(.brand(size: 11))
                    .foregroundColor(BrandColor.faint)
                    .padding(.horizontal, 14)
            }
            .frame(maxWidth: .infinity, alignment: message.isMine ? .trailing : .leading)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }

    /// Key of the reason a message cannot leave, nil when nothing stops it.
    private var warning: String? {
        switch (gate, room.notice) {
        case (.offline, _): "brand.far_room.offline"
        case (.preparing, _): "brand.antenna.address_preparing"
        case (.tooLong, _): "brand.far_room.too_long"
        case (_, .command): "brand.far_room.no_commands"
        case (_, .wait): "brand.far_room.wait"
        case (_, .failed): "brand.far_room.failed"
        default: nil
        }
    }

    /// Who can read the room, or why a message cannot leave (Android's BrandFarRoomNotice).
    private var notice: some View {
        let warning = warning
        return Text(LocalizedStringKey(warning ?? "brand.far_room.reminder"), tableName: "Brand")
            .font(.brand(size: 13, weight: warning == nil ? .regular : .semibold))
            // Rust on light paper, apricot on dark only.
            .foregroundColor(warning == nil ? BrandColor.muted : BrandColor.rust)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .overlay(alignment: .top) { BrandColor.line.frame(height: 1) }
            .onChange(of: warning) { key in
                #if os(iOS)
                if let key { UIAccessibility.post(notification: .announcement, argument: String(localized: String.LocalizationValue(key), table: "Brand")) }
                #endif
            }
    }

    private var composer: some View {
        HStack(spacing: 10) {
            TextField(String(localized: "content.input.placeholder.mesh"), text: $draft, axis: .vertical)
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
        let result = room.send(draft, nickname: mesh.transport.myNickname, online: online, addressReady: addressReady)
        if result == .ready { draft = "" }
    }
}

/// Actions on a message of the room: copy it and, for someone else's message, write privately
/// to its author by antenna or block the author.
private struct BrandRoomActions: View {
    let message: BrandRoomMessage
    let name: String
    let onDone: () -> Void
    let onWritePrivately: () -> Void
    let onBlock: () -> Void

    var body: some View {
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
                       hint: "brand.far_room.write_private_hint", action: onWritePrivately)
                action(icon: "hand.raised", title: "brand.far_room.block", hint: "brand.far_room.block_hint",
                       danger: true, action: onBlock)
            }
            Spacer(minLength: 0)
        }
        .padding(.top, 24)
        .padding(.bottom, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(BrandColor.page.ignoresSafeArea())
        .presentationDetents([.height(message.isMine ? 180 : 320)])
        .presentationDragIndicator(.visible)
    }

    private func action(icon: String, title: LocalizedStringKey, hint: LocalizedStringKey? = nil,
                        danger: Bool = false, action: @escaping () -> Void) -> some View {
        let ink = danger ? BrandColor.danger : BrandColor.text
        return Button(action: action) {
            HStack(spacing: 16) {
                Image(systemName: icon)
                    .font(.brand(size: 20))
                    .foregroundColor(ink)
                    .frame(width: 24)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title, tableName: "Brand")
                        .font(.brand(size: 16, weight: .semibold))
                        .foregroundColor(ink)
                    if let hint {
                        Text(hint, tableName: "Brand")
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
