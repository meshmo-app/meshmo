import CoreText
import SwiftUI
#if os(iOS)
import UIKit
#endif

/// The hand holding a blank note, with the nickname handwritten on it as it is typed.
/// A long name shrinks, then goes onto two lines rather than becoming too small to read.
struct BrandNameNote: View {
    let name: String

    // Where the blank note sits in passmot_illustration_choix_du_nom, as fractions of the image.
    private let noteLeft: CGFloat = 0.175
    private let noteTop: CGFloat = 0.21
    private let noteWidth: CGFloat = 0.49
    private let noteHeight: CGFloat = 0.41
    private let handwriting = BrandColor.forest

    var body: some View {
        Image("passmot_illustration_choix_du_nom")
            .resizable()
            .aspectRatio(1.5, contentMode: .fit)
            .overlay(GeometryReader { proxy in
                let width = proxy.size.width * noteWidth
                let height = proxy.size.height * noteHeight
                let trimmed = name.trimmingCharacters(in: .whitespaces)
                let text = trimmed.isEmpty ? String(localized: "brand.name.placeholder", table: "Brand") : trimmed
                let fit = BrandNoteFit.fit(text, width: width, height: height)
                Text(text)
                    .font(.custom(BrandNoteFit.fontName, fixedSize: fit.size))
                    .lineSpacing(0)
                    .multilineTextAlignment(.center)
                    .lineLimit(fit.lines)
                    .foregroundColor(trimmed.isEmpty ? handwriting.opacity(0.3) : handwriting)
                    .rotationEffect(.degrees(-4))
                    .frame(width: width, height: height)
                    .offset(x: proxy.size.width * noteLeft, y: proxy.size.height * noteTop)
            })
            .accessibilityHidden(true)
    }
}

/// Picks the largest handwriting size that fits the note: one line first, two lines for long names.
enum BrandNoteFit {
    static let fontName = "Caveat-Bold"

    private static let registered: Bool = {
        guard let url = Bundle.main.url(forResource: fontName, withExtension: "ttf") else { return false }
        return CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
    }()

    static func fit(_ text: String, width: CGFloat, height: CGFloat) -> (size: CGFloat, lines: Int) {
        _ = registered
        let maxWidth = width * 0.9
        let maxHeight = height * 0.9
        let largest = width * 0.36
        let smallest = width * 0.11
        var size = largest
        while size > smallest && !fits(text, size: size, lines: 1, maxWidth: maxWidth, maxHeight: maxHeight) { size -= 1 }
        if size < largest * 0.65 && text.contains(" ") {
            var wrapped = largest
            while wrapped > smallest && !fits(text, size: wrapped, lines: 2, maxWidth: maxWidth, maxHeight: maxHeight) { wrapped -= 1 }
            if wrapped > size { return (wrapped, 2) }
        }
        return (size, 1)
    }

    private static func fits(_ text: String, size: CGFloat, lines: Int, maxWidth: CGFloat, maxHeight: CGFloat) -> Bool {
        #if os(iOS)
        let font = UIFont(name: fontName, size: size) ?? .systemFont(ofSize: size, weight: .bold)
        let attributes: [NSAttributedString.Key: Any] = [.font: font]
        // Every word must fit on its own line, so no word is ever cut in the middle.
        let words = lines == 1 ? [text] : text.split(separator: " ").map(String.init)
        guard words.allSatisfy({ ($0 as NSString).size(withAttributes: attributes).width <= maxWidth }) else { return false }
        let bounds = (text as NSString).boundingRect(
            with: CGSize(width: maxWidth, height: .greatestFiniteMagnitude),
            options: [.usesLineFragmentOrigin], attributes: attributes, context: nil)
        return bounds.height <= maxHeight && bounds.height <= font.lineHeight * CGFloat(lines) + 1
        #else
        return true
        #endif
    }
}
