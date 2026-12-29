import XCTest
@testable import bitchat

final class BrandDuplicateLinksTests: XCTestCase {
    private let samsung = Data([1, 2, 3, 4, 5, 6, 7, 8])
    private let pixel = Data([8, 7, 6, 5, 4, 3, 2, 1])
    private let start = Date(timeIntervalSince1970: 1_800_000_000)
    private var links = BrandDuplicateLinks()

    private func at(_ seconds: TimeInterval) -> Date { start.addingTimeInterval(seconds) }

    private func link(connected: Bool = true, writable: Bool = true, since: Date?) -> BrandDuplicateLinks.Link {
        .init(isConnected: connected, isWritable: writable, since: since)
    }

    private func verdict(
        _ device: String, _ data: Data?, _ held: [String: BrandDuplicateLinks.Link], _ seconds: TimeInterval
    ) -> BrandDuplicateLinks.Verdict {
        links.verdict(for: device, serviceData: data, links: held, now: at(seconds))
    }

    override func setUp() {
        links = BrandDuplicateLinks()
    }

    func testAPhoneThatChangedItsAddressIsNotConnectedTwice() {
        XCTAssertEqual(verdict("old", samsung, [:], 0), .connect)
        let held = ["old": link(since: at(0))]
        XCTAssertEqual(verdict("new", samsung, held, 30), .skip)
        XCTAssertTrue(links.isDuplicate("new", links: held, now: at(30)))
        // The old address is no longer advertised, the link is still the one to keep.
        XCTAssertEqual(verdict("new", samsung, held, 4 * 3600), .skip)
        XCTAssertEqual(verdict("new", samsung, [:], 4 * 3600 + 1), .connect)
    }

    func testTheIDMayComeWhileConnected() {
        XCTAssertEqual(verdict("old", nil, [:], 0), .connect)
        let held = ["old": link(since: at(0))]
        XCTAssertEqual(verdict("old", samsung, held, 1), .connect)
        XCTAssertEqual(verdict("new", samsung, held, 30), .skip)
    }

    func testAnotherPhoneStillConnects() {
        XCTAssertEqual(verdict("a", samsung, [:], 0), .connect)
        XCTAssertEqual(verdict("b", pixel, ["a": link(since: at(0))], 30), .connect)
    }

    func testTheIDIsAwaitedOnlyNextToAnAndroidLink() {
        XCTAssertEqual(verdict("iphone", nil, ["mac": link(since: at(0))], 5), .connect)

        XCTAssertEqual(verdict("a", samsung, [:], 10), .connect)
        let held = ["a": link(since: at(10))]
        XCTAssertEqual(verdict("b", nil, held, 20), .retry(after: BrandDuplicateLinks.idGrace))
        XCTAssertEqual(verdict("b", nil, held, 21), .skip)
        XCTAssertEqual(verdict("b", samsung, held, 22), .skip)
        XCTAssertEqual(verdict("c", nil, held, 20), .retry(after: BrandDuplicateLinks.idGrace))
        XCTAssertFalse(links.isDuplicate("c", links: held, now: at(23)))
        XCTAssertEqual(verdict("c", nil, held, 23.1), .connect)
    }

    func testALinkThatNeverWorkedDoesNotKeepTheNewOneAway() {
        XCTAssertEqual(verdict("old", samsung, [:], 0), .connect)
        let connecting = ["old": link(connected: false, writable: false, since: at(0))]
        XCTAssertEqual(verdict("new", samsung, connecting, 5), .skip)
        XCTAssertEqual(verdict("new", samsung, connecting, 11), .connect)
        let mute = ["old": link(writable: false, since: at(0))]
        XCTAssertEqual(verdict("new", samsung, mute, 11), .connect)
        let pendingInBackground = ["old": link(connected: false, writable: false, since: nil)]
        XCTAssertEqual(verdict("new", samsung, pendingInBackground, 1), .connect)
    }

    func testMalformedDataAndResetLeaveBitchatRules() {
        XCTAssertEqual(verdict("a", Data([1, 2]), [:], 0), .connect)
        XCTAssertEqual(verdict("b", Data([1, 2]), ["a": link(since: at(0))], 1), .connect)
        XCTAssertEqual(verdict("c", samsung, [:], 2), .connect)
        links.reset()
        XCTAssertEqual(verdict("d", samsung, ["c": link(since: at(2))], 3), .connect)
    }
}
