// The demo mode only exists in Debug builds, and so do its tests.
#if DEBUG
import BitFoundation
import CoreBluetooth
import XCTest
@testable import bitchat

/// Demo mode for store screenshots (Brand/BrandDemo.swift), Debug builds only.
final class BrandDemoTests: XCTestCase {
    func testOffUnlessTheLaunchArgumentSaysYes() {
        XCTAssertEqual(BrandDemoLaunch.parse(["app"]), .init())
        XCTAssertEqual(BrandDemoLaunch.parse(["app", "-MeshmoDemo"]), .init())
        XCTAssertEqual(BrandDemoLaunch.parse(["app", "-MeshmoDemo", "NO"]), .init())
        XCTAssertEqual(BrandDemoLaunch.parse(["app", "-MeshmoDemoScreen", "4"]), .init(), "A screen alone does nothing")
        XCTAssertEqual(BrandDemoLaunch.parse(["app", "-MeshmoDemo", "YES"]), .init(enabled: true))
        XCTAssertEqual(BrandDemoLaunch.parse(["app", "-MeshmoDemo", "YES", "-MeshmoDemoRequests", "YES"]), .init(enabled: true, requests: true))
        XCTAssertEqual(BrandDemoLaunch.parse(["app", "-MeshmoDemoRequests", "YES"]), .init(), "Requests alone do nothing")
        XCTAssertEqual(BrandDemoLaunch.parse(["app", "-MeshmoDemo", "YES", "-MeshmoDemoScreen", "4"]),
                       .init(enabled: true, screen: .antenna))
        XCTAssertEqual(BrandDemoLaunch.parse(["app", "-MeshmoDemo", "true", "-MeshmoDemoScreen", "9"]),
                       .init(enabled: true, screen: nil))
        XCTAssertFalse(BrandDemoLaunch.isEnabled, "Tests never run in demo mode")
    }

    func testScriptFollowsTheDeviceLanguage() {
        XCTAssertEqual(BrandDemoScript.make(language: "fr").language, "fr")
        XCTAssertEqual(BrandDemoScript.make(language: "fr-CA").language, "fr")
        XCTAssertEqual(BrandDemoScript.make(language: "en").language, "en")
        XCTAssertEqual(BrandDemoScript.make(language: "de").language, "en")
    }

    func testBothLanguagesTellTheSameStory() {
        let fr = BrandDemoScript.make(language: "fr")
        let en = BrandDemoScript.make(language: "en")
        for script in [fr, en] {
            XCTAssertEqual(script.nearby.count, 4, "Bluetooth · 4")
            XCTAssertEqual(Set(script.nearby).count, 4)
            XCTAssertTrue(script.nearby.contains(BrandDemoScript.leaName))
            XCTAssertTrue(script.nearby.contains(BrandDemoScript.samiName))
            XCTAssertFalse(script.nearby.contains(BrandDemoScript.karimName), "Karim is reached by antenna only")
            XCTAssertNil(script.lea.last?.author, "My last message to Léa shows its route")
            XCTAssertNil(script.karim.last?.author, "My last message to Karim shows its route")
            XCTAssertTrue((5...6).contains(script.aroundMe.count))
            XCTAssertGreaterThanOrEqual(Set(script.aroundMe.compactMap(\.author)).count, 3)
            XCTAssertTrue(script.aroundMe.compactMap(\.author).allSatisfy(script.nearby.contains))
            // Names in the antenna room must not clash with people in range.
            XCTAssertTrue(script.farRoom.compactMap(\.author).allSatisfy { !script.nearby.contains($0) })
            for lines in [script.lea, script.karim, script.sami, script.aroundMe, script.farRoom] {
                XCTAssertEqual(lines.map(\.minutesAgo), lines.map(\.minutesAgo).sorted(by: >), "Oldest first")
                XCTAssertTrue(lines.allSatisfy { $0.minutesAgo > 0 && !$0.text.isEmpty })
            }
            XCTAssertTrue(script.farRoom.allSatisfy { Data($0.text.utf8).count <= BrandRoomCodec.maxText })
        }
        XCTAssertEqual(fr.allLines.map(\.author), en.allLines.map { $0.author == "Lakes Hut" ? "Refuge des Lacs" : $0.author })
        XCTAssertEqual(fr.allLines.map(\.minutesAgo), en.allLines.map(\.minutesAgo))
    }

    func testTypography() {
        let fr = BrandDemoScript.make(language: "fr")
        let en = BrandDemoScript.make(language: "en")
        for line in fr.allLines + en.allLines {
            XCTAssertFalse(line.text.contains("\u{2014}"), "No em dash: \(line.text)")
            XCTAssertFalse(line.text.contains("\u{2013}"), "No en dash: \(line.text)")
        }
        for line in fr.allLines {
            for mark in [":", ";", "?", "!"] {
                XCTAssertFalse(line.text.contains(" " + mark), "Plain space before \(mark): \(line.text)")
                if let range = line.text.range(of: mark) {
                    XCTAssertEqual(line.text[line.text.index(before: range.lowerBound)], "\u{00A0}", line.text)
                }
            }
            XCTAssertFalse(line.text.contains("'"), "Typographic apostrophe: \(line.text)")
        }
        XCTAssertTrue(en.allLines.allSatisfy { !$0.text.contains("\u{00A0}") && !$0.text.contains("«") })
        XCTAssertEqual(BrandDemoScript.frenchTypography("« Oui » : c'est à 18 h ?"),
                       "«\u{00A0}Oui\u{00A0}»\u{00A0}: c’est à 18\u{00A0}h\u{00A0}?")
    }

    func testTransportShowsPeopleInRangeAndSendsNothing() {
        let transport = BrandDemoTransport()
        let lea = PeerID(str: "1ea0000000000001")
        let karim = PeerID(str: "4521000000000005")
        transport.setPeople([.init(peerID: lea, name: "Léa", nearby: true), .init(peerID: karim, name: "Karim", nearby: false)])
        XCTAssertEqual(transport.currentPeerSnapshots().map(\.peerID), [lea])
        XCTAssertEqual(transport.getPeerNicknames(), [lea: "Léa"])
        XCTAssertEqual(transport.peerNickname(peerID: karim), "Karim")
        XCTAssertTrue(transport.isPeerConnected(lea))
        XCTAssertFalse(transport.isPeerReachable(karim))
        XCTAssertEqual(transport.getCurrentBluetoothState(), .poweredOn)
        XCTAssertNotNil(transport.getFingerprint(for: lea))
        XCTAssertEqual(transport.getFingerprint(for: lea), transport.getFingerprint(for: lea))
        if case .established = transport.getNoiseSessionState(for: lea) {} else { XCTFail("Léa has a session") }
        if case .none = transport.getNoiseSessionState(for: karim) {} else { XCTFail("Karim is out of range") }
    }
}
#endif
