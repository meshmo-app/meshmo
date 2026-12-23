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
/// Leaving a private chat: the chat goes out to the right, toward home, instead of dropping
/// down (up and down scroll the conversation). A drag from the left edge carries the sheet
/// along; past a third of the width, or on the back arrow, it slides out while the shade over
/// home fades. The sheet itself is hidden at once and closes out of sight, and a picture of it
/// makes the slide, so nothing else moves.
enum BrandSlideAway {
    static var width: CGFloat {
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.screen.bounds.width }.first ?? 430
    }

    /// How dark iOS makes the screen under a sheet.
    private static let shadeOpacity: CGFloat = 0.5

    /// Moves the sheet with the finger.
    @MainActor
    static func follow(_ distance: CGFloat) {
        Sheet.current?.card.transform = CGAffineTransform(translationX: distance, y: 0)
    }

    /// Puts the sheet back when the drag stops short.
    @MainActor
    static func settleBack() {
        guard let sheet = Sheet.current else { return }
        UIView.animate(withDuration: 0.3, delay: 0, usingSpringWithDamping: 0.85, initialSpringVelocity: 0) {
            sheet.card.transform = .identity
        }
    }

    @MainActor
    static func slideOut(leave: @escaping () -> Void) {
        withoutAnimation { BrandHomeState.shared.isPresented = true }
        guard let sheet = Sheet.current, let window = sheet.card.window,
              let picture = sheet.card.snapshotView(afterScreenUpdates: false)
        else { return withoutAnimation(leave) }
        picture.frame = sheet.card.convert(sheet.card.bounds, to: window)
        let shade = UIView(frame: window.bounds)
        shade.backgroundColor = UIColor.black.withAlphaComponent(shadeOpacity)
        window.addSubview(shade)
        window.addSubview(picture)
        sheet.container.isHidden = true
        withoutAnimation(leave)
        UIView.animate(withDuration: BrandHomeState.pageTurn, delay: 0, options: .curveEaseOut) {
            picture.frame.origin.x = width
            shade.alpha = 0
        } completion: { _ in
            picture.removeFromSuperview()
            shade.removeFromSuperview()
        }
    }

    @MainActor
    private static func withoutAnimation(_ change: () -> Void) {
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction, change)
    }

    /// The presented sheet: its card, and the container that also holds the shade under it.
    private struct Sheet {
        let card: UIView
        let container: UIView

        @MainActor
        static var current: Sheet? {
            let root = UIApplication.shared.connectedScenes
                .compactMap { $0 as? UIWindowScene }
                .flatMap(\.windows)
                .first { $0.isKeyWindow }?
                .rootViewController
            guard let presentation = root?.presentedViewController?.presentationController,
                  let card = presentation.presentedView,
                  let container = presentation.containerView
            else { return nil }
            return Sheet(card: card, container: container)
        }
    }
}

private struct BrandSlideAwayModifier: ViewModifier {
    let leave: () -> Void
    @State private var tracking = false

    func body(content: Content) -> some View {
        content
            .simultaneousGesture(
                DragGesture(minimumDistance: BrandEdgeSwipe.minimumDistance, coordinateSpace: .global)
                    .onChanged { value in
                        if !tracking {
                            guard value.startLocation.x >= 0, value.startLocation.x < BrandEdgeSwipe.edgeWidth,
                                  value.translation.width > abs(value.translation.height) * BrandEdgeSwipe.sidewaysRatio
                            else { return }
                            tracking = true
                        }
                        BrandSlideAway.follow(max(0, value.translation.width))
                    }
                    .onEnded { value in
                        guard tracking else { return }
                        tracking = false
                        let third = BrandSlideAway.width / 3
                        if value.translation.width > third || value.predictedEndTranslation.width > BrandSlideAway.width / 2 {
                            BrandSlideAway.slideOut(leave: leave)
                        } else {
                            BrandSlideAway.settleBack()
                        }
                    }
            )
    }
}

extension View {
    /// See `BrandSlideAway`.
    func brandSlideAway(_ leave: @escaping () -> Void) -> some View {
        modifier(BrandSlideAwayModifier(leave: leave))
    }
}
#endif
