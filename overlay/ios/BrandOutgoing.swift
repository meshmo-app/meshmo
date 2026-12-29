import BitFoundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

/// My failed messages on their way again, until their new bubble replaces them. Not saved.
@MainActor
final class BrandResends: ObservableObject {
    static let shared = BrandResends()
    @Published private(set) var ids: Set<String> = []

    /// False when the message is already on its way.
    func start(_ id: String) -> Bool { ids.insert(id).inserted }
    func finish(_ id: String) { ids.remove(id) }
}

enum BrandOutgoingRules {
    /// `text` as typed. bitchat runs what starts with "/" as a command: a space keeps it a message.
    static func plain(_ text: String) -> String { text.hasPrefix("/") ? " " + text : text }

    /// A name of its own for a voice note sent again: bitchat makes the ID of a private file from
    /// its name, and the failed bubble still has that ID.
    static func copyName(of url: URL) -> String {
        "voice_\(UUID().uuidString).\(url.pathExtension.isEmpty ? "m4a" : url.pathExtension)"
    }
}

/// What leaves a conversation beside the composer: the words that follow a photo, and the
/// messages that did not leave the first time.
extension ConversationUIModel {
    /// Longer than bitchat takes to prepare a photo on an old phone.
    private static var bubbleWait: Duration { .seconds(20) }
    private static var step: Duration { .milliseconds(50) }

    #if os(iOS)
    /// Sends `image` where the person is, then `words` as a message of their own once the photo
    /// has its bubble.
    func sendPhoto(_ image: UIImage, words: String) {
        let peer = chatViewModel.selectedPrivateChatPeer
        let channel = chatViewModel.activeChannel
        let before = mediaIDs(.image)
        processSelectedImage(image)
        let text = BrandOutgoingRules.plain(words.trimmingCharacters(in: .whitespacesAndNewlines))
        guard !text.isEmpty else { return }
        Task { @MainActor in
            let shown = await newMedia(.image, before: before)
            if let peer {
                chatViewModel.sendPrivateMessage(text, to: peer)
                return
            }
            // bitchat sends a public message to whatever is open: never to a person instead of the room.
            let inRoom = await wait { [chatViewModel] in
                chatViewModel.selectedPrivateChatPeer == nil && chatViewModel.activeChannel == channel
            }
            if shown, inRoom { chatViewModel.sendMessage(text) }
        }
    }
    #endif

    /// One of my messages that did not leave, still in the conversation or the room it was for.
    func canResend(_ message: BitchatMessage) -> Bool {
        guard case .failed(let reason) = message.deliveryStatus,
              isSentByCurrentUser(message),
              message.isPrivate == (chatViewModel.selectedPrivateChatPeer != nil) else { return false }
        switch mediaAttachment(for: message) {
        case nil:
            return message.isPrivate
        case .voice(let url), .image(let url):
            // An unconfirmed file did leave the phone: sent again, it could arrive twice.
            return BrandMediaFailure(reason: reason)?.isWarning != true
                && chatViewModel.canSendMediaInCurrentContext
                && FileManager.default.fileExists(atPath: url.path)
        }
    }

    /// Sends a failed message again. Its new bubble takes the place of the failed one, which stays
    /// when nothing could leave.
    func resend(_ message: BitchatMessage) {
        guard canResend(message), BrandResends.shared.start(message.id) else { return }
        switch mediaAttachment(for: message) {
        case nil:
            resendText(message)
            BrandResends.shared.finish(message.id)
        case .image(let url):
            resendMedia(message, .image) { chatViewModel.sendImage(from: url) }
        case .voice(let url):
            let copy = url.deletingLastPathComponent().appendingPathComponent(BrandOutgoingRules.copyName(of: url))
            guard (try? FileManager.default.copyItem(at: url, to: copy)) != nil else {
                BrandResends.shared.finish(message.id)
                return
            }
            resendMedia(message, .audio) { chatViewModel.sendVoiceNote(at: copy) }
        }
    }

    private func resendText(_ message: BitchatMessage) {
        // As bitchat does before it sends: the person may have come back under another ID.
        chatViewModel.updatePrivateChatPeerIfNeeded()
        guard let peer = chatViewModel.selectedPrivateChatPeer else { return }
        let before = Set(myMessages.map(\.id))
        chatViewModel.sendPrivateMessage(BrandOutgoingRules.plain(message.content), to: peer)
        // The new one first: a conversation left empty would close, and the message go to the room.
        if myMessages.contains(where: { $0.isPrivate && !before.contains($0.id) }) {
            chatViewModel.removePrivateMessage(withID: message.id)
        }
    }

    private func resendMedia(_ message: BitchatMessage, _ kind: MimeType.Category, send: () -> Void) {
        let before = mediaIDs(kind)
        send()
        Task { @MainActor in
            if await newMedia(kind, before: before) { chatViewModel.removeOutgoingMediaMessage(withID: message.id) }
            BrandResends.shared.finish(message.id)
        }
    }

    private var myMessages: [BitchatMessage] {
        chatViewModel.conversations.conversationsByID.values.flatMap(\.messages).filter(isSentByCurrentUser)
    }

    private func mediaIDs(_ kind: MimeType.Category) -> Set<String> {
        Set(myMessages.lazy.filter { $0.content.hasPrefix(kind.messagePrefix) }.map(\.id))
    }

    /// Waits for a bubble of mine that shows a file sent after `before` was read.
    private func newMedia(_ kind: MimeType.Category, before: Set<String>) async -> Bool {
        await wait { !mediaIDs(kind).isSubset(of: before) }
    }

    private func wait(until done: () -> Bool) async -> Bool {
        let end = ContinuousClock.now + Self.bubbleWait
        while !done() {
            guard ContinuousClock.now < end else { return false }
            try? await Task.sleep(for: Self.step)
        }
        return true
    }
}

/// Beside one of my bubbles that did not leave: sends it again.
struct BrandResendButton: View {
    static let size: CGFloat = 44
    let message: BitchatMessage
    @EnvironmentObject private var conversationUIModel: ConversationUIModel
    @ObservedObject private var resends = BrandResends.shared

    var body: some View {
        // Its place stays while the message is on its way again, so that the bubble does not move.
        let isBusy = resends.ids.contains(message.id)
        Button { conversationUIModel.resend(message) } label: {
            Image(systemName: "arrow.clockwise")
                .font(.system(size: 19, weight: .semibold))
                .foregroundColor(BrandColor.accent)
                .frame(width: Self.size, height: Self.size)
                .background(Circle().fill(BrandColor.card))
                .overlay(Circle().stroke(BrandColor.line, lineWidth: 1))
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .opacity(isBusy ? 0 : 1)
        .disabled(isBusy)
        .accessibilityHidden(isBusy)
        .accessibilityLabel(Text("brand.resend", tableName: "Brand"))
    }
}

/// Under the words of one of my messages that did not leave.
struct BrandTextFailure: View {
    static var text: String { String(localized: "brand.message.failed", table: "Brand") }

    var body: some View {
        Text(verbatim: Self.text)
            .font(.brand(size: 14, weight: .medium))
            .foregroundColor(BrandColor.dangerOnBubble)
            .padding(.top, 5)
    }
}

/// Actions on one of my messages: send it again when it did not leave, copy its words.
struct BrandOwnMessageActions: View {
    let message: BitchatMessage
    let canResend: Bool
    let canCopy: Bool
    let onResend: () -> Void
    let onDone: () -> Void
    @State private var height: CGFloat = 240

    var body: some View {
        // Scrolls when large text makes the actions taller than the sheet.
        ScrollView {
            actions
                .background(GeometryReader { proxy in
                    Color.clear.preference(key: BrandSheetHeightKey.self, value: proxy.size.height)
                })
        }
        .onPreferenceChange(BrandSheetHeightKey.self) { height = $0 }
        .background(BrandColor.page.ignoresSafeArea())
        .presentationDetents([.height(height)])
        .presentationDragIndicator(.visible)
    }

    private var actions: some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: String.brandFormat("brand.message.mine", message.timestamp.formatted(date: .omitted, time: .shortened)))
                if canCopy { Text(verbatim: message.content).lineLimit(3) }
            }
            .font(.brand(size: 14))
            .foregroundColor(BrandColor.muted)
            .padding(.horizontal, 4)
            .padding(.bottom, 10)
            if canResend { row("arrow.clockwise", "brand.resend", action: onResend) }
            if canCopy {
                row("doc.on.doc", "brand.far_room.copy") {
                    #if os(iOS)
                    UIPasteboard.general.string = message.content
                    #endif
                    onDone()
                }
            }
        }
        .padding(.horizontal, 18)
        .padding(.top, 34)
        .padding(.bottom, 12)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func row(_ icon: String, _ title: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon)
                    .font(.system(size: 19, weight: .medium))
                    .foregroundColor(BrandColor.accent)
                    .frame(width: 24)
                    .accessibilityHidden(true)
                Text(title, tableName: "Brand")
                    .font(.brand(size: 17, weight: .semibold))
                    .foregroundColor(BrandColor.text)
                Spacer(minLength: 0)
            }
            .padding(16)
            .background(RoundedRectangle(cornerRadius: 16).fill(BrandColor.card))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct BrandSheetHeightKey: PreferenceKey {
    static let defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}
