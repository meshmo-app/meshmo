import SwiftUI
#if os(iOS)
import UIKit

/// iOS turns off the swipe-from-the-left-edge back gesture when a navigation bar is hidden.
/// Meshmo hides it under its paper band (settings, advanced settings), so the gesture is turned
/// back on for any navigation stack that has a page to go back to.
extension UINavigationController: @retroactive UIGestureRecognizerDelegate {
    override open func viewDidLoad() {
        super.viewDidLoad()
        interactivePopGestureRecognizer?.delegate = self
    }

    public func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        gestureRecognizer !== interactivePopGestureRecognizer || viewControllers.count > 1
    }
}
#endif

/// What counts as a swipe back from the left edge, in points.
private enum BrandEdgeSwipe {
    /// The drag starts within this distance of the edge.
    static let edgeWidth: CGFloat = 28
    static let minimumDistance: CGFloat = 20
    /// It travels at least this far to the right,
    static let minimumTravel: CGFloat = 80
    /// and this many times farther sideways than up or down.
    static let sidewaysRatio: CGFloat = 1.5
}

extension View {
    /// A swipe from the left edge runs `action`, like going back in a navigation stack.
    /// Used where the screen is swapped in place rather than pushed (private chats).
    func brandEdgeSwipeBack(enabled: Bool = true, _ action: @escaping () -> Void) -> some View {
        simultaneousGesture(
            DragGesture(minimumDistance: BrandEdgeSwipe.minimumDistance, coordinateSpace: .global)
                .onEnded { value in
                    let fromEdge = enabled && value.startLocation.x >= 0 && value.startLocation.x < BrandEdgeSwipe.edgeWidth
                    let sideways = value.translation.width > BrandEdgeSwipe.minimumTravel
                        && value.translation.width > abs(value.translation.height) * BrandEdgeSwipe.sidewaysRatio
                    if fromEdge && sideways { action() }
                }
        )
    }
}

#if os(iOS)
/// Leaving a private chat: the screen goes out to the right, toward home, instead of the
/// sheet dropping down. A drag from the left edge carries it along; past a third of the
/// width, or on the back arrow, it slides out and `leave` runs without the sheet's own
/// animation.
enum BrandSlideAway {
    static var width: CGFloat {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.screen.bounds.width }.first ?? 430
    }

    @MainActor
    static func slideOut(offset: Binding<CGFloat>, leave: @escaping () -> Void) {
        withAnimation(.easeOut(duration: 0.22)) { offset.wrappedValue = width }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.22) {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) { leave() }
            offset.wrappedValue = 0
        }
    }
}

private struct BrandSlideAwayModifier: ViewModifier {
    @Binding var offset: CGFloat
    let leave: () -> Void
    @State private var tracking = false

    func body(content: Content) -> some View {
        content
            .offset(x: offset)
            .background(clearSheet)
            .simultaneousGesture(
                DragGesture(minimumDistance: BrandEdgeSwipe.minimumDistance, coordinateSpace: .global)
                    .onChanged { value in
                        if !tracking {
                            guard value.startLocation.x >= 0, value.startLocation.x < BrandEdgeSwipe.edgeWidth,
                                  value.translation.width > abs(value.translation.height) * BrandEdgeSwipe.sidewaysRatio
                            else { return }
                            tracking = true
                        }
                        offset = max(0, value.translation.width)
                    }
                    .onEnded { value in
                        guard tracking else { return }
                        tracking = false
                        let third = BrandSlideAway.width / 3
                        if value.translation.width > third || value.predictedEndTranslation.width > BrandSlideAway.width / 2 {
                            BrandSlideAway.slideOut(offset: $offset, leave: leave)
                        } else {
                            withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) { offset = 0 }
                        }
                    }
            )
    }

    /// Home shows behind the chat while it moves, rather than the sheet's own background.
    @ViewBuilder private var clearSheet: some View {
        if #available(iOS 16.4, *) {
            Color.clear.presentationBackground(.clear)
        } else {
            Color.clear
        }
    }
}

extension View {
    /// See `BrandSlideAway`.
    func brandSlideAway(offset: Binding<CGFloat>, _ leave: @escaping () -> Void) -> some View {
        modifier(BrandSlideAwayModifier(offset: offset, leave: leave))
    }
}
#endif
