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
        // A single extended grapheme can exceed even the entire field.
        return end == text.startIndex ? "…" : String(text[..<end])
    }
}
