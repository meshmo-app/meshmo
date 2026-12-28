import SwiftUI

extension View {
    /// Runs `scroll` when the list loses height while its newest message is on screen: the
    /// keyboard opens, or the composer grows a line. A reader further up stays where they are.
    func brandKeepsBottom(height: CGFloat, isAtBottom: Bool, scroll: @escaping () -> Void) -> some View {
        modifier(BrandKeepsBottom(height: height, isAtBottom: isAtBottom, scroll: scroll))
    }
}

private struct BrandKeepsBottom: ViewModifier {
    let height: CGFloat
    let isAtBottom: Bool
    let scroll: () -> Void
    @State private var lastHeight: CGFloat?

    func body(content: Content) -> some View {
        content
            .onAppear { lastHeight = height }
            .onChange(of: height) { newHeight in
                let shrank = newHeight < (lastHeight ?? newHeight)
                lastHeight = newHeight
                // No animation of its own: the list already rises with the keyboard, and a second
                // one makes the last row vanish on the way.
                if shrank && isAtBottom { scroll() }
            }
    }
}
