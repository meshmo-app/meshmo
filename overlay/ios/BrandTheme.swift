import SwiftUI
#if os(iOS)
import UIKit
#endif

extension Color {
    /// One color for light mode, another for dark; SwiftUI picks per view, sheets included.
    static func brandAdaptive(light: Color, dark: Color) -> Color {
        #if os(iOS)
        return Color(UIColor { $0.userInterfaceStyle == .dark ? UIColor(dark) : UIColor(light) })
        #else
        return light
        #endif
    }
}

/// Meshmo's colors by role. Dark mode is graphite (approved mockup G, 2026-11-03): a neutral
/// dark grey under the forest band, apricot for titles and own messages, mint for controls.
enum BrandColor {
    static let forest = Color(red: 23/255, green: 75/255, blue: 60/255)
    static let ivory = Color(red: 246/255, green: 243/255, blue: 236/255)
    static let apricot = Color(red: 243/255, green: 164/255, blue: 107/255)
    static let ink = Color(red: 16/255, green: 44/255, blue: 35/255)
    static let mint = Color(red: 138/255, green: 198/255, blue: 167/255)
    static let graphite = Color(red: 28/255, green: 30/255, blue: 29/255)
    static let graphiteCard = Color(red: 42/255, green: 45/255, blue: 43/255)
    /// Dots and stars that are switched off, dashed outlines in the drawings.
    static let sand = Color(red: 184/255, green: 180/255, blue: 159/255)
    /// The dot of someone connected.
    static let online = Color(red: 46/255, green: 139/255, blue: 87/255)
    /// The "no" stamp and the wipe caption of the info page.
    static let brick = Color(red: 185/255, green: 69/255, blue: 47/255)

    // One half of an adaptive color below, for the places that pick the mode themselves
    // (upstream's palette) or keep the light look in both modes (the info drawings).
    static let textDark = Color(red: 242/255, green: 242/255, blue: 239/255)
    static let rustLight = Color(red: 156/255, green: 79/255, blue: 29/255)
    static let mutedLight = Color(red: 83/255, green: 99/255, blue: 87/255)
    static let mutedDark = Color(red: 169/255, green: 174/255, blue: 171/255)
    static let paleLight = Color(red: 238/255, green: 243/255, blue: 239/255)

    /// The forest band keeps its color in both modes; everything else adapts.
    static let band = forest
    static let page = Color.brandAdaptive(light: ivory, dark: graphite)
    static let card = Color.brandAdaptive(light: .white, dark: graphiteCard)
    static let text = Color.brandAdaptive(light: ink, dark: textDark)
    static let title = Color.brandAdaptive(light: forest, dark: apricot)
    static let accent = Color.brandAdaptive(light: forest, dark: mint)
    static let rust = Color.brandAdaptive(light: rustLight, dark: apricot)
    static let muted = Color.brandAdaptive(light: mutedLight, dark: mutedDark)
    static let faint = Color.brandAdaptive(light: Color(red: 138/255, green: 143/255, blue: 134/255), dark: Color(red: 127/255, green: 133/255, blue: 130/255))
    static let danger = Color.brandAdaptive(light: Color(red: 179/255, green: 38/255, blue: 30/255), dark: Color(red: 255/255, green: 138/255, blue: 128/255))
    static let line = Color.brandAdaptive(light: forest.opacity(0.1), dark: Color.white.opacity(0.1))
    static let field = Color.brandAdaptive(light: Color(red: 237/255, green: 232/255, blue: 220/255), dark: Color(red: 51/255, green: 55/255, blue: 53/255))
    static let pale = Color.brandAdaptive(light: paleLight, dark: graphiteCard)
}

/// The color of a person's name in the rooms: shades of the logo's forest and apricot, the same
/// for a given seed at every launch (Android `brandNameColor`). Several shades, so that people
/// stay easy to tell apart.
enum BrandNameColor {
    private static let onPaper: [UInt32] = [0x174B3C, 0x9C4F1D, 0x2F7355, 0xB9452F, 0x5C6B24, 0x6E4A2A]
    private static let onGraphite: [UInt32] = [0x8AC6A7, 0xF3A46B, 0xC3E3D0, 0xF0907A, 0xB9C98A, 0xF8D0AE]

    static func index(for seed: String) -> Int {
        Int(seed.djb2() % UInt64(onPaper.count))
    }

    static func color(for seed: String, isDark: Bool) -> Color {
        let hex = (isDark ? onGraphite : onPaper)[index(for: seed)]
        return Color(red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
}

/// The appearance chosen in Meshmo's settings: follow the phone, or force light or dark.
enum BrandAppearance: String, CaseIterable {
    case system, light, dark
    static let storageKey = "passmot.appearance"

    var colorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

struct BrandAppearanceModifier: ViewModifier {
    @AppStorage(BrandAppearance.storageKey) private var appearance = BrandAppearance.system.rawValue
    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        #if os(iOS)
        // Set on the windows rather than with preferredColorScheme: a sheet that is already
        // open keeps the scheme it was presented with, so the settings stayed light.
        content
            .onAppear { apply(appearance) }
            .onChange(of: appearance) { apply($0) }
            .onChange(of: scenePhase) { _ in apply(appearance) }
        #else
        content.preferredColorScheme((BrandAppearance(rawValue: appearance) ?? .system).colorScheme)
        #endif
    }

    #if os(iOS)
    private func apply(_ choice: String) {
        let style: UIUserInterfaceStyle
        switch BrandAppearance(rawValue: choice) ?? .system {
        case .system: style = .unspecified
        case .light: style = .light
        case .dark: style = .dark
        }
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows { window.overrideUserInterfaceStyle = style }
        }
    }
    #endif
}

/// Forest and apricot palette, matching the Android overlay.
enum BrandTheme {
    // Stand-ins for the system colors upstream views use directly.
    static let forest = BrandColor.accent
    static let rust = BrandColor.rust
    static let apricot = BrandColor.apricot
    static let muted = BrandColor.muted
    static let danger = BrandColor.danger

    static func palette(_ scheme: ColorScheme) -> ThemePalette {
        let dark = scheme == .dark
        let accent = dark ? BrandColor.mint : BrandColor.forest
        return ThemePalette(
            background: dark ? BrandColor.graphite : BrandColor.ivory,
            primary: dark ? BrandColor.textDark : Color(red: 23/255, green: 56/255, blue: 45/255),
            secondary: dark ? BrandColor.mutedDark : BrandColor.mutedLight,
            accent: accent,
            locationAccent: dark ? BrandColor.apricot : BrandColor.rustLight,
            accentBlue: accent,
            alertRed: danger,
            divider: dark ? Color.white.opacity(0.12) : Color.black.opacity(0.08)
        )
    }
}

extension Font {
    /// A system font that grows with the reader's text size setting. Large sizes (titles in the
    /// forest band) grow less, so the band keeps a single line.
    static func brand(size: CGFloat, weight: Font.Weight = .regular, design: Font.Design = .default) -> Font {
        #if os(iOS)
        let ceiling = size * (size >= 22 ? 1.3 : 2)
        let scaled = UIFontMetrics.default.scaledValue(for: size)
        return .system(size: min(scaled, ceiling), weight: weight, design: design)
        #else
        return .system(size: size, weight: weight, design: design)
        #endif
    }
}

extension String {
    /// A string of the "Brand" table with its arguments filled in, numbers written as the
    /// phone's region writes them.
    static func brandFormat(_ key: String.LocalizationValue, _ arguments: CVarArg...) -> String {
        String(format: String(localized: key, table: "Brand"), locale: .current, arguments: arguments)
    }
}
