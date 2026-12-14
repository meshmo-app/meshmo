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
