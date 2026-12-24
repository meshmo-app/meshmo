import SwiftUI

/// Signal-like composer pieces: a glass "+" circle, a glass pill around the text field
/// and a filled circle for send or voice. Real Liquid Glass on iOS 26, frosted material
/// below.
struct BrandGlass<S: Shape>: ViewModifier {
    let shape: S

    @ViewBuilder
    func body(content: Content) -> some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, macOS 26.0, *) {
            content.glassEffect(.regular.interactive(), in: shape)
        } else {
            fallback(content)
        }
        #else
        fallback(content)
        #endif
    }

    private func fallback(_ content: Content) -> some View {
        content
            .background(shape.fill(.ultraThinMaterial))
            .overlay(shape.stroke(Color.brandAdaptive(light: Color.white.opacity(0.7), dark: Color.white.opacity(0.12)), lineWidth: 1))
            .shadow(color: BrandColor.ink.opacity(0.14), radius: 7, y: 4)
    }
}

/// Filled circle behind the send and voice glyphs.
struct BrandComposerAction: ViewModifier {
    let color: Color
    @Environment(\.isEnabled) private var isEnabled

    func body(content: Content) -> some View {
        content
            .font(.brand(size: 18, weight: .semibold))
            // Switched off, the circle is grey in both modes.
            .foregroundColor(isEnabled ? BrandColor.onAccent : BrandColor.ivory)
            .frame(width: 44, height: 44)
            .background(Circle().fill(color))
            .contentShape(Circle())
    }
}

extension View {
    func brandGlassCapsule() -> some View { modifier(BrandGlass(shape: Capsule())) }
    func brandGlassCircle() -> some View { modifier(BrandGlass(shape: Circle())) }
    func brandComposerAction(_ color: Color) -> some View { modifier(BrandComposerAction(color: color)) }
}
