import BitFoundation
import Foundation

/// Why a message is reported, in the order shown.
enum BrandReportReason: String, CaseIterable {
    case threats, hate, sexual, scam, impersonation, other

    var key: String { "brand.report.reason.\(rawValue)" }
}

/// One line of a report: shown before it leaves, then written in the e-mail.
struct BrandReportRow: Equatable {
    let label: String
    let value: String
}

/// The message a person reports, whichever room or conversation it comes from.
struct BrandReportedMessage: Identifiable, Equatable {
    let id: String
    /// The name this phone shows for the author.
    let name: String
    /// The name the author gave themselves.
    let sender: String
    let words: String
    let place: String
    let date: Date
}

/// What a report says. Meshmo has no server: it leaves from the person's own mail app.
enum BrandReportRules {
    static let address = "contact@meshmo.app"
    static let maxDetail = 500
    /// A mail app opens from a link, which cannot carry a message of any length.
    static let maxMessage = 2_000

    /// `text` cut to `max` UTF-16 units, as on Android, never in the middle of an emoji.
    static func clip(_ text: String, _ max: Int) -> String {
        guard text.utf16.count > max else { return text }
        var length = 0
        return String(text.prefix { character in
            length += character.utf16.count
            return length <= max
        })
    }

    /// The words of a message; for a photo or a voice message, what it is and never its path.
    static func words(_ message: BitchatMessage, media: BitchatMessage.Media?) -> String {
        switch media {
        case .image: return text("brand.report.photo")
        case .voice: return text("brand.report.voice")
        case nil: return message.content
        }
    }

    static func rows(_ message: BrandReportedMessage, reason: BrandReportReason, detail: String) -> [BrandReportRow] {
        let detail = detail.trimmingCharacters(in: .whitespacesAndNewlines)
        let words = clip(message.words, maxMessage)
        var rows = [BrandReportRow(label: text("brand.report.row.reason"), value: text(reason.key))]
        if !detail.isEmpty { rows.append(BrandReportRow(label: text("brand.report.row.detail"), value: detail)) }
        rows += [
            BrandReportRow(label: text("brand.report.row.name"), value: message.sender),
            BrandReportRow(label: text("brand.report.row.place"), value: message.place),
            BrandReportRow(label: text("brand.report.row.date"),
                           value: message.date.formatted(date: .long, time: .shortened)),
            BrandReportRow(label: text("brand.report.row.message"), value: words == message.words ? words : words + "…"),
        ]
        return rows
    }

    /// The text of the e-mail: every row shown to the person, and nothing else.
    static func body(_ rows: [BrandReportRow]) -> String {
        rows.map { "\($0.label)\n\($0.value)" }.joined(separator: "\n\n")
    }

    static func mailLink(subject: String, body: String) -> URL? {
        let plain = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
        guard let subject = subject.addingPercentEncoding(withAllowedCharacters: plain),
              let body = body.addingPercentEncoding(withAllowedCharacters: plain) else { return nil }
        return URL(string: "mailto:\(address)?subject=\(subject)&body=\(body)")
    }

    static func text(_ key: String) -> String {
        String(localized: String.LocalizationValue(key), table: "Brand")
    }
}

/// Which version of the terms of use the person accepted, on this phone.
enum BrandTerms {
    /// Raise it when the terms change enough to ask everyone again.
    static let version = 1
    static let key = "meshmo.terms.accepted_version"

    static func accept(_ defaults: UserDefaults = .standard) {
        defaults.set(version, forKey: key)
    }
}
