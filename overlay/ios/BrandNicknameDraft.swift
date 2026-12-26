import Foundation

/// Validation never writes into the field while the keyboard is composing.
struct BrandNicknameDraft {
    enum Problem { case length, announcement }

    let value: String
    var problem: Problem? {
        if value.count > BrandNicknames.maxLength { return .length }
        if value.utf8.count > 255 { return .announcement }
        return nil
    }
    var canSave: Bool { problem == nil && !value.isEmpty }
    var room: String { BrandNicknameWire.room(value) }
    var roster: String { BrandNicknameWire.roster(value) }
    var needsReview: Bool { !canSave || room != value || roster != value }

    init(_ raw: String, existing: String? = nil) {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        // AppChromeModel keeps the original bytes for canonically equivalent edits.
        if let existing, existing == trimmed {
            value = existing
        } else {
            value = trimmed
        }
    }
}

enum BrandNicknameWire {
    static let roomBytes = 24
    static let rosterBytes = 64

    static func room(_ text: String) -> String { prefix(text, limit: roomBytes) }
    /// What groups carry, as GroupProtocol cuts it; it leaves the name empty when the first character
    /// alone exceeds the field, which no real character does.
    static func roster(_ text: String) -> String { prefix(text, limit: rosterBytes) }

    private static func prefix(_ text: String, limit: Int) -> String {
        guard !text.isEmpty else { return text }
        var end = text.startIndex
        var remaining = limit
        while end < text.endIndex {
            let next = text.index(after: end)
            let size = text[end..<next].utf8.count
            guard size <= remaining else { break }
            remaining -= size
            end = next
        }
        guard end == text.startIndex else { return String(text[..<end]) }
        // The first character alone exceeds the field, such as a family of 4: keep its first
        // code points, without the joiner or the tags that would announce the missing rest.
        var kept = String.UnicodeScalarView()
        for scalar in text.unicodeScalars {
            let size = String(scalar).utf8.count
            guard size <= remaining else { break }
            remaining -= size
            kept.append(scalar)
        }
        while let last = kept.last, last.value == 0x200D || (0xE0020...0xE007F).contains(last.value) { kept.removeLast() }
        return String(kept)
    }
}
