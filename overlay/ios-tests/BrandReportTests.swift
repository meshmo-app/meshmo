import BitFoundation
import XCTest
@testable import bitchat

final class BrandReportTests: XCTestCase {
    private func rows(_ words: String, detail: String = "") -> [BrandReportRow] {
        let message = BrandReportedMessage(id: "1", name: "Sam du marché", sender: "Sam", words: words, place: "#u09t",
                                           date: Date(timeIntervalSince1970: 1_798_378_320))
        return BrandReportRules.rows(message, reason: .scam, detail: detail)
    }

    private func value(_ rows: [BrandReportRow], _ key: String) -> String? {
        rows.first { $0.label == BrandReportRules.text("brand.report.row.\(key)") }?.value
    }

    func testTheEmailHoldsEveryRowShownAndNothingElse() {
        let rows = rows("Send 50 € & win 100 %", detail: " Third time ")
        XCTAssertEqual(rows.count, 6)
        XCTAssertEqual(value(rows, "reason"), BrandReportRules.text("brand.report.reason.scam"))
        XCTAssertEqual(value(rows, "name"), "Sam")
        XCTAssertEqual(value(rows, "place"), "#u09t")
        XCTAssertEqual(value(rows, "detail"), "Third time")
        XCTAssertEqual(value(rows, "message"), "Send 50 € & win 100 %")
        XCTAssertEqual(BrandReportRules.body(rows), rows.map { "\($0.label)\n\($0.value)" }.joined(separator: "\n\n"))
    }

    func testTheDetailRowIsAbsentWhenNothingWasTyped() {
        let rows = rows("Hi", detail: "  \n")
        XCTAssertEqual(rows.count, 5)
        XCTAssertNil(value(rows, "detail"))
    }

    func testAPhotoOrAVoiceMessageNeverGivesItsPathAway() {
        let message = BitchatMessage(id: "1", sender: "Sam", content: "[image] private.jpg", timestamp: Date(), isRelay: false)
        let file = URL(fileURLWithPath: "/files/private.jpg")
        XCTAssertEqual(BrandReportRules.words(message, media: .image(file)), BrandReportRules.text("brand.report.photo"))
        XCTAssertEqual(BrandReportRules.words(message, media: .voice(file)), BrandReportRules.text("brand.report.voice"))
    }

    func testTheMailLinkSurvivesAccentsLineBreaksAndSeparators() throws {
        let subject = "Signalement d’un message"
        let body = "Motif\nArnaque & spam ? #1 100 % + 1=2"
        let link = try XCTUnwrap(BrandReportRules.mailLink(subject: subject, body: body))
        let parts = try XCTUnwrap(URLComponents(url: link, resolvingAgainstBaseURL: false))
        XCTAssertEqual(parts.scheme, "mailto")
        XCTAssertEqual(parts.path, "contact@meshmo.app")
        XCTAssertEqual(parts.queryItems, [URLQueryItem(name: "subject", value: subject), URLQueryItem(name: "body", value: body)])
        XCTAssertFalse(link.absoluteString.contains("+"), "Some mail apps read a plus sign as a space")
    }

    func testALongMessageIsCutWithoutBreakingAnEmoji() throws {
        XCTAssertEqual(BrandReportRules.clip("aa😀", 3), "aa")
        XCTAssertEqual(BrandReportRules.clip("aa😀", 4), "aa😀")
        XCTAssertEqual(BrandReportRules.clip("a👨‍👩‍👧b", 5), "a")
        let shown = try XCTUnwrap(value(rows(String(repeating: "a", count: 5_000)), "message"))
        XCTAssertEqual(shown.count, BrandReportRules.maxMessage + 1)
        XCTAssertTrue(shown.hasSuffix("…"))
    }

    func testEveryTextOfAReportIsTranslated() throws {
        let keys = BrandReportReason.allCases.map(\.key)
            + ["reason", "detail", "name", "place", "date", "message"].map { "brand.report.row.\($0)" }
            + ["brand.report.place.private", "brand.report.place.group", "brand.report.photo", "brand.report.voice"]
        for language in ["en", "fr"] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"))
            let bundle = try XCTUnwrap(Bundle(path: path))
            for key in keys {
                XCTAssertNotEqual(bundle.localizedString(forKey: key, value: nil, table: "Brand"), key, language)
            }
        }
    }

    func testAcceptingTheTermsKeepsTheirVersion() throws {
        let suite = "BrandReportTests.terms"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.removePersistentDomain(forName: suite)
        XCTAssertLessThan(defaults.integer(forKey: BrandTerms.key), BrandTerms.version)
        BrandTerms.accept(defaults)
        XCTAssertEqual(defaults.integer(forKey: BrandTerms.key), BrandTerms.version)
    }
}
