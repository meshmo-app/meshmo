import SwiftUI

/// Message bubble in the Meshmo conversation style: solid apricot on the right for
/// your own messages, plain paper with a hairline on the left for everyone else.
struct BrandMessageBubble<Content: View>: View {
    let isSelf: Bool
    @ViewBuilder let content: Content
    @Environment(\.colorScheme) private var colorScheme

    private var fill: Color {
        if isSelf { return BrandColor.apricot }
        return colorScheme == .dark ? BrandColor.graphiteCard : .white
    }

    private var border: Color {
        colorScheme == .dark ? Color(red: 58/255, green: 62/255, blue: 60/255) : Color(red: 228/255, green: 230/255, blue: 218/255)
    }

    var body: some View {
        content
            // My bubble is apricot in both modes: what it holds (text, time, delivery marks)
            // keeps its light-mode colors, or dark-mode ones vanish on it.
            .environment(\.colorScheme, isSelf ? .light : colorScheme)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(fill))
            .overlay(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .stroke(isSelf ? .clear : border, lineWidth: 1)
            )
            .padding(isSelf ? .leading : .trailing, 48)
            .frame(maxWidth: .infinity, alignment: isSelf ? .trailing : .leading)
            .padding(.vertical, 2)
    }
}
