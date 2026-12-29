import BitFoundation
import SwiftUI

/// Message bubble in the Meshmo conversation style: a solid color on the right for
/// your own messages, plain paper with a hairline on the left for everyone else.
struct BrandMessageBubble<Content: View>: View {
    let isSelf: Bool
    /// My message, when it did not leave: a button beside the bubble sends it again.
    var resend: BitchatMessage? = nil
    @ViewBuilder let content: Content
    @Environment(\.colorScheme) private var colorScheme

    /// The mode of what the bubble holds (text, time, delivery marks). A bubble can be light on a
    /// dark page, where dark-mode colors would vanish, or the other way round.
    private var contentScheme: ColorScheme {
        let shades = BrandColorChoice.current.shades(dark: colorScheme == .dark)
        return isSelf ? shades.onMine : shades.onTheirs
    }

    var body: some View {
        HStack(spacing: 8) {
            if let resend { BrandResendButton(message: resend) }
            bubble
        }
        .padding(isSelf ? .leading : .trailing, resend == nil ? 48 : 0)
        .frame(maxWidth: .infinity, alignment: isSelf ? .trailing : .leading)
        .padding(.vertical, 2)
    }

    private var bubble: some View {
        content
            .environment(\.colorScheme, contentScheme)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(isSelf ? BrandColor.myBubble : BrandColor.theirBubble))
            .overlay(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .stroke(isSelf ? .clear : BrandColor.theirBubbleBorder, lineWidth: 1)
            )
    }
}
