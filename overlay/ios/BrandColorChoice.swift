import SwiftUI

/// The colors a person can pick in the settings. Each choice has a light and a dark set, so it
/// follows the appearance chosen above it. The forest band and its torn edge never change.
enum BrandColorChoice: String, CaseIterable {
    case meshmo, kraft, forest, blue
    static let storageKey = "passmot.colors"

    static var current: BrandColorChoice {
        UserDefaults.standard.string(forKey: storageKey).flatMap(BrandColorChoice.init) ?? .meshmo
    }

    var titleKey: LocalizedStringKey {
        switch self {
        case .meshmo: return "brand.settings.colors.meshmo"
        case .kraft: return "brand.settings.colors.kraft"
        case .forest: return "brand.settings.colors.forest"
        case .blue: return "brand.settings.colors.blue"
        }
    }

    func shades(dark: Bool) -> BrandShades {
        switch self {
        case .meshmo: return dark ? .graphite : .ivory
        case .kraft: return dark ? .kraftDark : .kraftLight
        case .forest: return dark ? .forestDark : .forestLight
        case .blue: return dark ? .blueDark : .blueLight
        }
    }
}

/// What a set of colors decides. The roles that stay the same in every choice are in `BrandColor`.
struct BrandShades {
    let page: Color
    let card: Color
    let text: Color
    let title: Color
    let accent: Color
    let rust: Color
    let muted: Color
    let faint: Color
    let line: Color
    let field: Color
    let pale: Color
    /// Tells a Bluetooth room from an Internet or antenna one, which take `rust`.
    let network: Color
    let theirs: Color
    let theirsBorder: Color
    let mine: Color
    /// Which half of the colors reads on each bubble, whatever the mode around it.
    let onTheirs: ColorScheme
    let onMine: ColorScheme
    /// The forest notes are drawn paler, or they vanish into a page almost as dark or as green.
    let paleNotes: Bool

    static let ivory = light(
        page: BrandColor.ivory, card: .white, muted: BrandColor.mutedLight, faint: Color(brandHex: 0x6A6F66),
        line: BrandColor.forest.opacity(0.1), field: Color(brandHex: 0xEDE8DC), pale: BrandColor.paleLight,
        border: Color(brandHex: 0xE4E6DA))
    static let kraftLight = light(
        page: Color(brandHex: 0xEDE0C9), card: Color(brandHex: 0xFBF4E7), muted: Color(brandHex: 0x5E5443),
        faint: Color(brandHex: 0x6B5F4C), line: Color(brandHex: 0xD6C5A8), field: Color(brandHex: 0xE0D0B4),
        pale: Color(brandHex: 0xEFE4CF), border: Color(brandHex: 0xDCCBAE),
        mine: forestBubble, onMine: .dark)
    static let forestLight = light(
        page: Color(brandHex: 0xDDE9DF), card: Color(brandHex: 0xF8FBF7), muted: Color(brandHex: 0x47594E),
        faint: Color(brandHex: 0x566A5D), line: Color(brandHex: 0xC3D5C8), field: Color(brandHex: 0xD0E0D4),
        pale: Color(brandHex: 0xE4EEE7), border: Color(brandHex: 0xC9DACD))
    static let blueLight = light(
        page: Color(brandHex: 0xDDE5EE), card: Color(brandHex: 0xF9FBFD), muted: Color(brandHex: 0x47566A),
        faint: Color(brandHex: 0x56657A), line: Color(brandHex: 0xC4D0DD), field: Color(brandHex: 0xD0DBE7),
        pale: Color(brandHex: 0xE6ECF3), border: Color(brandHex: 0xC8D4E1))

    static let graphite = BrandShades(
        page: BrandColor.graphite, card: BrandColor.graphiteCard, text: BrandColor.textDark,
        title: BrandColor.apricot, accent: BrandColor.mint, rust: BrandColor.apricot,
        muted: BrandColor.mutedDark, faint: Color(brandHex: 0x949A97), line: .white.opacity(0.1),
        field: Color(brandHex: 0x333735), pale: BrandColor.graphiteCard, network: BrandColor.mint,
        theirs: BrandColor.graphiteCard, theirsBorder: Color(brandHex: 0x3A3E3C), mine: BrandColor.apricot,
        onTheirs: .dark, onMine: .light, paleNotes: true)
    static let kraftDark = dark(
        page: Color(brandHex: 0x211B15), card: Color(brandHex: 0x30281F), text: Color(brandHex: 0xF5EDDF),
        muted: Color(brandHex: 0xB8AB98), faint: Color(brandHex: 0x9D9083), line: Color(brandHex: 0x3B3228),
        field: Color(brandHex: 0x3A3126), theirs: Color(brandHex: 0x30281F), border: Color(brandHex: 0x43382C),
        mine: forestBubble, onMine: .dark, paleNotes: false)
    static let forestDark = dark(
        page: Color(brandHex: 0x0E231C), card: Color(brandHex: 0x18362B), text: Color(brandHex: 0xF3EFE4),
        muted: Color(brandHex: 0xA5BBAF), faint: Color(brandHex: 0x8DA599), line: Color(brandHex: 0x214437),
        field: Color(brandHex: 0x214437), theirs: Color(brandHex: 0x1B3B30), border: Color(brandHex: 0x2A5042),
        paleNotes: true)
    static let blueDark = dark(
        page: Color(brandHex: 0x1B2430), card: Color(brandHex: 0x263140), text: Color(brandHex: 0xF3EFE6),
        muted: Color(brandHex: 0xA9B4C0), faint: Color(brandHex: 0x8F9BA9), line: Color(brandHex: 0x2F3B4B),
        field: Color(brandHex: 0x2F3B4B), theirs: Color(brandHex: 0xF3EDE0), border: Color(brandHex: 0xF3EDE0),
        onTheirs: .light, paleNotes: false)

    private static let forestBubble = Color(brandHex: 0x1F5A48)

    private static func light(page: Color, card: Color, muted: Color, faint: Color, line: Color, field: Color,
                              pale: Color, border: Color, mine: Color = BrandColor.apricot,
                              onMine: ColorScheme = .light) -> BrandShades {
        BrandShades(page: page, card: card, text: BrandColor.ink, title: BrandColor.forest,
                    accent: BrandColor.forest, rust: BrandColor.rustLight, muted: muted, faint: faint,
                    line: line, field: field, pale: pale, network: BrandColor.forest, theirs: card,
                    theirsBorder: border, mine: mine, onTheirs: .light, onMine: onMine, paleNotes: false)
    }

    private static func dark(page: Color, card: Color, text: Color, muted: Color, faint: Color, line: Color,
                             field: Color, theirs: Color, border: Color, mine: Color = BrandColor.apricot,
                             onTheirs: ColorScheme = .dark, onMine: ColorScheme = .light,
                             paleNotes: Bool) -> BrandShades {
        BrandShades(page: page, card: card, text: text, title: text, accent: BrandColor.apricot,
                    rust: BrandColor.apricot, muted: muted, faint: faint, line: line, field: field, pale: card,
                    network: Color(brandHex: 0x9CCFB4), theirs: theirs, theirsBorder: border, mine: mine,
                    onTheirs: onTheirs, onMine: onMine, paleNotes: paleNotes)
    }
}

extension Color {
    init(brandHex hex: UInt32) {
        self.init(red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }

    /// A color of the current choice, looked up each time it is drawn.
    static func brandShade(_ role: KeyPath<BrandShades, Color>) -> Color {
        #if os(iOS)
        return Color(UIColor {
            UIColor(BrandColorChoice.current.shades(dark: $0.userInterfaceStyle == .dark)[keyPath: role])
        })
        #else
        return BrandColorChoice.current.shades(dark: false)[keyPath: role]
        #endif
    }
}

/// Four small conversations, each in its own colors, under the light or dark choice.
struct BrandColorPicker: View {
    @AppStorage(BrandColorChoice.storageKey) private var choice = BrandColorChoice.meshmo.rawValue
    @Environment(\.colorScheme) private var colorScheme

    private var selected: BrandColorChoice { BrandColorChoice(rawValue: choice) ?? .meshmo }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("brand.settings.colors", tableName: "Brand")
                .font(.brand(size: 16, weight: .bold))
                .foregroundColor(BrandColor.text)
            HStack(alignment: .top, spacing: 10) {
                ForEach(BrandColorChoice.allCases, id: \.self) { option in
                    let isSelected = option == selected
                    Button { choice = option.rawValue } label: {
                        VStack(spacing: 7) {
                            tile(option.shades(dark: colorScheme == .dark), isSelected: isSelected)
                            Text(option.titleKey, tableName: "Brand")
                                .font(.brand(size: 13, weight: isSelected ? .bold : .semibold))
                                .foregroundColor(isSelected ? BrandColor.text : BrandColor.muted)
                                .lineLimit(1)
                                .minimumScaleFactor(0.7)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityElement(children: .combine)
                    .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
                }
            }
        }
    }

    private func tile(_ shades: BrandShades, isSelected: Bool) -> some View {
        let shape = RoundedRectangle(cornerRadius: 12)
        return VStack(spacing: 0) {
            BrandColor.band.frame(height: 13)
            BrandTornEdge()
            VStack(spacing: 5) {
                bubble(shades.theirs, width: 34, border: shades.theirsBorder)
                    .frame(maxWidth: .infinity, alignment: .leading)
                bubble(shades.mine, width: 30, border: .clear)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
            .padding(.horizontal, 8)
            .frame(maxHeight: .infinity)
        }
        .frame(maxWidth: .infinity)
        .frame(height: 72)
        .background(shades.page)
        .clipShape(shape)
        .overlay(shape.stroke(isSelected ? BrandColor.accent : BrandColor.faint.opacity(0.5), lineWidth: isSelected ? 3 : 1))
        .overlay(alignment: .bottomTrailing) {
            if isSelected {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 18, weight: .bold))
                    .symbolRenderingMode(.palette)
                    .foregroundStyle(BrandColor.page, BrandColor.accent)
                    .offset(x: 5, y: 5)
                    .accessibilityHidden(true)
            }
        }
    }

    private func bubble(_ color: Color, width: CGFloat, border: Color) -> some View {
        Capsule().fill(color)
            .overlay(Capsule().stroke(border, lineWidth: 1))
            .frame(width: width, height: 11)
    }
}
