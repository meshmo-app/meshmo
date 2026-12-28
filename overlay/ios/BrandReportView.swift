import BitFoundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

/// "Report" in the long-press menu of a message.
struct BrandReportButton: View {
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text("brand.report.action", tableName: "Brand")
        }
    }
}

extension View {
    /// The report of a message of this list, over the list: a row can leave the screen meanwhile.
    func brandReportSheet(_ message: Binding<BitchatMessage?>, privatePeer: PeerID?) -> some View {
        modifier(BrandReportSheet(message: message, privatePeer: privatePeer))
    }
}

private struct BrandReportSheet: ViewModifier {
    @Binding var message: BitchatMessage?
    let privatePeer: PeerID?
    @EnvironmentObject private var conversationUIModel: ConversationUIModel
    @EnvironmentObject private var privateConversationModel: PrivateConversationModel
    @EnvironmentObject private var locationChannelsModel: LocationChannelsModel

    func body(content: Content) -> some View {
        content.sheet(isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })) {
            if let message {
                BrandReportView(message: reported(message), block: block(message)) { self.message = nil }
            }
        }
    }

    private var header: String? { privateConversationModel.selectedHeaderState?.displayName }

    private func reported(_ message: BitchatMessage) -> BrandReportedMessage {
        BrandReportedMessage(
            id: message.id,
            name: name(of: message),
            sender: message.sender,
            words: BrandReportRules.words(message, media: conversationUIModel.mediaAttachment(for: message)),
            place: place,
            date: message.timestamp
        )
    }

    /// The header's name in a conversation with 1 person; the author's own everywhere else.
    private func name(of message: BitchatMessage) -> String {
        guard let privatePeer, !privatePeer.isGroup, !privatePeer.isGeoDM else { return message.sender }
        if BrandAntennaBlock.address(of: privatePeer) != nil {
            return BrandAntennaBlock.label(for: privatePeer, header: header, room: .shared)
        }
        return header ?? message.sender
    }

    private var place: String {
        if let privatePeer {
            return BrandReportRules.text(privatePeer.isGroup ? "brand.report.place.group" : "brand.report.place.private")
        }
        if case .location(let channel) = locationChannelsModel.selectedChannel { return "#\(channel.geohash)" }
        return BrandReportRules.text("brand.room.title")
    }

    /// The block of the message's own menu; nil when the author is already blocked.
    private func block(_ message: BitchatMessage) -> (() -> Void)? {
        guard BrandAntennaBlock.address(of: privatePeer) != nil else {
            return { conversationUIModel.block(peerID: message.senderPeerID, displayName: message.sender) }
        }
        let room = BrandRoom.shared
        guard BrandAntennaBlock.blockedKey(for: privatePeer, room: room) == nil else { return nil }
        return {
            BrandAntennaBlock.block(privatePeer, name: BrandAntennaBlock.name(for: privatePeer, header: header, room: room),
                                    room: room)
        }
    }
}

/// The reason of a report, then what the team will receive. Nothing leaves without the person:
/// the e-mail opens in their own app, ready to send.
struct BrandReportView: View {
    /// As it was when the sheet opened: blocking its author can change the names around it.
    @State private var message: BrandReportedMessage
    /// Blocks the author, nil when that is already done.
    private let block: (() -> Void)?
    private let onDone: () -> Void

    @State private var reason: BrandReportReason?
    @State private var detail = ""
    @State private var alsoBlock = true
    @State private var blockAsked = false
    @State private var previewing = false
    /// Where to send a copied report, or why the e-mail did not open.
    @State private var notice: String?
    @Environment(\.openURL) private var openURL

    init(message: BrandReportedMessage, block: (() -> Void)?, onDone: @escaping () -> Void) {
        _message = State(initialValue: message)
        self.block = block
        self.onDone = onDone
    }

    var body: some View {
        Group {
            if previewing, let reason {
                preview(BrandReportRules.rows(message, reason: reason, detail: detail))
            } else {
                reasons
            }
        }
        .background(BrandColor.page.ignoresSafeArea())
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }

    // MARK: Reason

    private var reasons: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    title(Text(verbatim: String.brandFormat("brand.report.title", message.name)))
                    note(Text(verbatim: String.brandFormat("brand.report.quote", message.words))).lineLimit(2)
                    ForEach(BrandReportReason.allCases, id: \.self) { reasonRow($0) }
                    detailField
                    if block != nil { blockToggle }
                }
                .padding(.horizontal, 20)
                .padding(.top, 32)
                .padding(.bottom, 20)
            }
            .scrollDismissesKeyboard(.interactively)
            mainButton("brand.report.continue") { previewing = true }
                .disabled(reason == nil)
                .opacity(reason == nil ? 0.4 : 1)
                .padding(.bottom, 12)
        }
    }

    private func reasonRow(_ choice: BrandReportReason) -> some View {
        let selected = reason == choice
        return Button { reason = choice } label: {
            HStack(spacing: 14) {
                Circle()
                    .strokeBorder(selected ? BrandColor.accent : BrandColor.muted, lineWidth: selected ? 7 : 2)
                    .frame(width: 22, height: 22)
                Text(verbatim: BrandReportRules.text(choice.key))
                    .font(.brand(size: 16))
                    .foregroundColor(BrandColor.text)
                    .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .frame(minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var detailField: some View {
        TextField(BrandReportRules.text("brand.report.detail"), text: $detail,
                  prompt: Text("brand.report.detail", tableName: "Brand").foregroundColor(BrandColor.muted), axis: .vertical)
            .font(.brand(size: 16))
            .foregroundColor(BrandColor.text)
            .lineLimit(1...4)
            .padding(14)
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(BrandColor.line))
            .padding(.vertical, 12)
            .onChange(of: detail) { detail = BrandReportRules.clip($0, BrandReportRules.maxDetail) }
    }

    private var blockToggle: some View {
        Toggle(isOn: $alsoBlock) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: String.brandFormat("brand.report.also_block", message.name))
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandColor.text)
                Text("brand.report.also_block.hint", tableName: "Brand")
                    .font(.brand(size: 14))
                    .foregroundColor(BrandColor.muted)
            }
        }
        .tint(BrandColor.accent)
    }

    // MARK: Preview

    private func preview(_ rows: [BrandReportRow]) -> some View {
        VStack(spacing: 0) {
            Button {
                notice = nil
                previewing = false
            } label: {
                Image(systemName: "chevron.left")
                    .font(.brand(size: 18, weight: .semibold))
                    .foregroundColor(BrandColor.accent)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .accessibilityLabel(Text("brand.report.back", tableName: "Brand"))
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, 6)
            .padding(.top, 12)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    title(Text("brand.report.preview.title", tableName: "Brand"))
                    note(Text("brand.report.preview.body", tableName: "Brand"))
                    card(rows)
                    note(Text("brand.report.privacy", tableName: "Brand"))
                    danger
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 20)
            }
            if let notice {
                Text(verbatim: notice)
                    .font(.brand(size: 14, weight: .semibold))
                    .foregroundColor(BrandColor.rust)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 8)
            }
            mainButton("brand.report.open_mail") { openMail(rows) }
            Button { copy(rows) } label: {
                Text("brand.report.copy", tableName: "Brand")
                    .font(.brand(size: 16, weight: .semibold))
                    .foregroundColor(BrandColor.accent)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .contentShape(Rectangle())
            }
        }
    }

    private func card(_ rows: [BrandReportRow]) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            ForEach(rows, id: \.label) { row in
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: row.label)
                        .font(.brand(size: 13))
                        .foregroundColor(BrandColor.muted)
                    Text(verbatim: row.value)
                        .font(.brand(size: 16, weight: .semibold))
                        .foregroundColor(BrandColor.text)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .accessibilityElement(children: .combine)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(RoundedRectangle(cornerRadius: 18).fill(BrandColor.card))
        .padding(.vertical, 6)
    }

    /// The text holds its own link to Pharos.
    private var danger: some View {
        let lead = Text("brand.report.danger", tableName: "Brand").bold().foregroundColor(BrandColor.text)
        var body = (try? AttributedString(markdown: BrandReportRules.text("brand.report.danger.body")))
            ?? AttributedString(BrandReportRules.text("brand.report.danger.body"))
        for run in body.runs where run.link != nil { body[run.range].underlineStyle = .single }
        return note(lead + Text(verbatim: " ") + Text(body)).tint(BrandColor.accent)
    }

    // MARK: Leaving the app

    private func openMail(_ rows: [BrandReportRow]) {
        guard let link = BrandReportRules.mailLink(subject: BrandReportRules.text("brand.report.subject"),
                                                   body: BrandReportRules.body(rows)) else { return }
        openURL(link) { opened in
            if opened {
                blockWithReport()
                onDone()
            } else {
                show(String.brandFormat("brand.report.no_mail", BrandReportRules.address))
            }
        }
    }

    private func copy(_ rows: [BrandReportRow]) {
        #if os(iOS)
        UIPasteboard.general.string = BrandReportRules.body(rows)
        #endif
        show(String.brandFormat("brand.report.copied", BrandReportRules.address))
        blockWithReport()
    }

    private func show(_ text: String) {
        notice = text
        #if os(iOS)
        UIAccessibility.post(notification: .announcement, argument: text)
        #endif
    }

    /// The block chosen with the report: once, when the report leaves the app.
    private func blockWithReport() {
        guard let block, alsoBlock, !blockAsked else { return }
        blockAsked = true
        block()
    }

    // MARK: Pieces

    private func title(_ text: Text) -> some View {
        text
            .font(.brand(size: 21, weight: .heavy))
            .foregroundColor(BrandColor.text)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityAddTraits(.isHeader)
    }

    private func note(_ text: Text) -> some View {
        text
            .font(.brand(size: 15))
            .foregroundColor(BrandColor.muted)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.top, 4)
            .padding(.bottom, 10)
    }

    private func mainButton(_ title: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title, tableName: "Brand")
                .font(.brand(size: 16, weight: .semibold))
                .foregroundColor(BrandColor.onAccent)
                .frame(maxWidth: .infinity, minHeight: 52)
                .background(Capsule().fill(BrandColor.accent))
        }
        .padding(.horizontal, 20)
        .padding(.top, 12)
    }
}
