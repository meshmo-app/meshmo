import BitFoundation
import XCTest
#if os(iOS)
import UIKit
#endif
@testable import bitchat

/// The words that follow a photo, and the messages sent again after a failure.
@MainActor
final class BrandOutgoingTests: XCTestCase {
    private let me = PeerID(str: "a1b2c3d4e5f60718")
    private let lea = PeerID(str: "0f1e2d3c4b5a6978")
    private var transport: MockTransport!
    private var viewModel: ChatViewModel!
    private var model: ConversationUIModel!
    private var files: [URL] = []

    override func setUp() async throws {
        let keychain = MockKeychain()
        let storage = try XCTUnwrap(UserDefaults(suiteName: "BrandOutgoingTests.\(UUID().uuidString)"))
        transport = MockTransport()
        transport.myPeerID = me
        viewModel = ChatViewModel(
            keychain: keychain,
            idBridge: NostrIdentityBridge(keychain: MockKeychainHelper()),
            identityManager: MockIdentityManager(keychain),
            transport: transport,
            locationManager: LocationChannelManager(storage: storage)
        )
        viewModel.nickname = "moi"
        model = ConversationUIModel(
            chatViewModel: viewModel,
            privateConversationModel: PrivateConversationModel(
                chatViewModel: viewModel,
                conversations: viewModel.conversations,
                locationChannelsModel: LocationChannelsModel(manager: viewModel.locationManager)
            ),
            conversations: viewModel.conversations
        )
        transport.simulateConnect(lea, nickname: "Léa")
    }

    override func tearDown() async throws {
        files.forEach { try? FileManager.default.removeItem(at: $0) }
        for message in mine where message.content.hasPrefix("[") { viewModel.removeOutgoingMediaMessage(withID: message.id) }
    }

    private var mine: [BitchatMessage] {
        viewModel.conversations.conversationsByID.values.flatMap(\.messages)
            .filter(model.isSentByCurrentUser)
            .sorted { $0.timestamp < $1.timestamp }
    }

    private func until(_ what: String, _ done: () -> Bool) async {
        for _ in 0..<200 where !done() { try? await Task.sleep(nanoseconds: 50_000_000) }
        XCTAssertTrue(done(), what)
    }

    private func openLea() async {
        viewModel.startPrivateChat(with: lea)
        await until("conversation open") { self.viewModel.selectedPrivateChatPeer != nil }
    }

    /// A message of mine in the open conversation that did not leave.
    @discardableResult
    private func failed(_ content: String, reason: String = "no route", isPrivate: Bool = true) throws -> BitchatMessage {
        let message = BitchatMessage(
            id: UUID().uuidString, sender: "moi", content: content, timestamp: Date(timeIntervalSinceNow: -60),
            isRelay: false, isPrivate: isPrivate, recipientNickname: "Léa", senderPeerID: me,
            deliveryStatus: .failed(reason: reason)
        )
        if isPrivate {
            let peer = try XCTUnwrap(viewModel.selectedPrivateChatPeer)
            XCTAssertTrue(viewModel.appendPrivateMessage(message, to: peer))
        }
        return message
    }

    /// An outgoing media file, as bitchat keeps it.
    private func outgoing(_ folder: String, _ name: String, _ data: Data) throws -> URL {
        let probe = BitchatMessage(
            sender: "moi", content: (folder == "images" ? MimeType.Category.image : .audio).messagePrefix + name,
            timestamp: Date(), isRelay: false, isPrivate: true, senderPeerID: me
        )
        let url: URL
        switch try XCTUnwrap(model.mediaAttachment(for: probe)) {
        case .image(let found), .voice(let found): url = found
        }
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try data.write(to: url)
        files.append(url)
        return url
    }

    func testPlainWordsAreNeverACommand() {
        XCTAssertEqual(BrandOutgoingRules.plain("le lac"), "le lac")
        XCTAssertEqual(BrandOutgoingRules.plain("/w"), " /w")
    }

    func testACopiedVoiceNoteHasANameOfItsOwn() {
        let url = URL(fileURLWithPath: "/tmp/voice_1.m4a")
        let name = BrandOutgoingRules.copyName(of: url)
        XCTAssertTrue(name.hasPrefix("voice_") && name.hasSuffix(".m4a"))
        XCTAssertNotEqual(name, BrandOutgoingRules.copyName(of: url))
    }

    func testAMessageIsSentAgainOnce() {
        XCTAssertTrue(BrandResends.shared.start("once"))
        XCTAssertFalse(BrandResends.shared.start("once"))
        BrandResends.shared.finish("once")
        XCTAssertTrue(BrandResends.shared.start("once"))
        BrandResends.shared.finish("once")
    }

    func testOnlyWhatFailedCanBeSentAgain() async throws {
        await openLea()
        let message = try failed("bonjour")
        XCTAssertTrue(model.canResend(message))
        message.deliveryStatus = .sent
        XCTAssertFalse(model.canResend(message))
        XCTAssertFalse(model.canResend(try failed("bonjour", isPrivate: false)), "a room's text has no failure")

        let url = try outgoing("images", "photo-\(UUID().uuidString).jpg", Data([1]))
        let photo = try failed(MimeType.Category.image.messagePrefix + url.lastPathComponent)
        XCTAssertTrue(model.canResend(photo))
        let unconfirmed = Bundle.main.localizedString(
            forKey: "content.delivery.reason.private_media_delivery_unconfirmed", value: nil, table: nil)
        XCTAssertFalse(
            model.canResend(try failed(photo.content, reason: unconfirmed)), "it may have arrived already")
        try FileManager.default.removeItem(at: url)
        XCTAssertFalse(model.canResend(photo), "nothing left to send")
    }

    func testATextSentAgainTakesThePlaceOfTheFailedOne() async throws {
        await openLea()
        let old = try failed("bonjour")
        model.resend(old)

        XCTAssertEqual(mine.map(\.content), ["bonjour"])
        XCTAssertNotEqual(mine.first?.id, old.id)
        XCTAssertNotNil(viewModel.selectedPrivateChatPeer, "the conversation stays open")
        XCTAssertTrue(transport.sentMessages.isEmpty, "nothing in the room")
        XCTAssertTrue(BrandResends.shared.ids.isEmpty)
    }

    func testAVoiceNoteSentAgainTakesThePlaceOfTheFailedOne() async throws {
        await openLea()
        let url = try outgoing("voicenotes", "voice_\(UUID().uuidString).m4a", Data(repeating: 7, count: 4_000))
        let old = try failed(MimeType.Category.audio.messagePrefix + url.lastPathComponent)
        model.resend(old)
        await until("replaced") { !self.mine.contains { $0.id == old.id } && !self.mine.isEmpty }

        XCTAssertEqual(mine.count, 1)
        XCTAssertNotEqual(mine.first?.content, old.content)
    }

    #if os(iOS)
    private var photo: UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: 60, height: 40)).image { context in
            UIColor.green.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 60, height: 40))
        }
    }

    func testThePhotoSentAgainTakesThePlaceOfTheFailedOne() async throws {
        await openLea()
        let data = try XCTUnwrap(photo.jpegData(compressionQuality: 0.8))
        let url = try outgoing("images", "photo-\(UUID().uuidString).jpg", data)
        let old = try failed(MimeType.Category.image.messagePrefix + url.lastPathComponent)
        model.resend(old)
        XCTAssertTrue(BrandResends.shared.ids.contains(old.id))
        await until("replaced") { !self.mine.contains { $0.id == old.id } && !self.mine.isEmpty }
        await until("done") { BrandResends.shared.ids.isEmpty }

        XCTAssertEqual(mine.count, 1)
        XCTAssertTrue(mine[0].content.hasPrefix(MimeType.Category.image.messagePrefix))
    }

    func testTheWordsFollowThePhotoToTheSamePerson() async {
        await openLea()
        model.sendPhoto(photo, words: " le lac ")
        // The person may leave the conversation at once: the words must not go to the room.
        viewModel.endPrivateChat()
        await until("the words") { self.mine.contains { $0.content == "le lac" } }

        let words = mine.first { $0.content == "le lac" }
        XCTAssertEqual(words?.isPrivate, true)
        XCTAssertTrue(transport.sentMessages.isEmpty)
    }

    func testInTheRoomTheWordsComeAfterThePhoto() async {
        model.sendPhoto(photo, words: "/w")
        await until("both") { self.mine.count == 2 }

        XCTAssertTrue(mine[0].content.hasPrefix(MimeType.Category.image.messagePrefix))
        XCTAssertEqual(mine[1].content.trimmingCharacters(in: .whitespaces), "/w")
        XCTAssertTrue(mine.allSatisfy { !$0.isPrivate })
    }

    func testNoWordsNoMessage() async {
        model.sendPhoto(photo, words: "   ")
        await until("the photo") { self.mine.count == 1 }
        try? await Task.sleep(nanoseconds: 300_000_000)
        XCTAssertEqual(mine.count, 1)
        XCTAssertTrue(transport.sentMessages.isEmpty)
    }
    #endif

    func testOnlyReceivedPhotosStartBlurredAndOnlyWhileTheSettingIsOn() {
        XCTAssertTrue(BrandPhotoBlur.startsBlurred(isFromMe: false, settingOn: true))
        XCTAssertFalse(BrandPhotoBlur.startsBlurred(isFromMe: true, settingOn: true))
        XCTAssertFalse(BrandPhotoBlur.startsBlurred(isFromMe: false, settingOn: false))
    }

    func testTheWordsExistInBothLanguages() throws {
        for language in ["fr", "en"] {
            let path = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"))
            let bundle = try XCTUnwrap(Bundle(path: path))
            for key in ["photo.words", "photo.to_person", "photo.to_room", "photo.private", "photo.public", "photo.label",
                        "resend", "message.mine", "message.failed", "settings.blur_photos", "settings.blur_photos.hint"] {
                XCTAssertNotEqual(bundle.localizedString(forKey: "brand.\(key)", value: "?", table: "Brand"), "?", key)
            }
        }
    }
}
