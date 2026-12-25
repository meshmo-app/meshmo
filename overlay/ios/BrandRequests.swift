import BitLogger
import Combine
import Foundation
#if os(iOS)
import UIKit
import UserNotifications
#endif

/// What someone I do not know sent me by antenna, until I accept, delete or block.
struct BrandRequest: Codable, Equatable, Identifiable {
    struct Message: Codable, Equatable, Identifiable {
        let id: String
        let text: String
        let date: Date
    }

    /// Their LXMF address, 32 hex digits.
    let address: String
    /// Their Reticulum public key, 128 hex digits, which `address` derives from.
    let publicKey: String
    /// The name they had in "Plus loin", nil when they were not heard there.
    var name: String?
    /// Oldest first.
    var messages: [Message]
    /// False until the list of requests was opened since their last message.
    var seen = false

    var id: String { address }
    var latest: Date { messages.map(\.date).max() ?? .distantPast }

    /// nil when the key is not the one of the address.
    var lxmfAddress: BrandLXMFAddress? {
        guard let key = Data(hexString: publicKey), key.count == 64 else { return nil }
        let hash = BrandLXMFAddressCodec.deliveryHash(key)
        return hash.hexEncodedString() == address ? BrandLXMFAddress(destinationHash: hash, publicKey: key) : nil
    }
}

/// Rules of the message requests, identical to Android's MeshmoRequestRules.
enum BrandRequestRules {
    /// Strangers kept at once: past this, the oldest leaves, those never heard in the room first.
    static let maxRequests = 20
    /// Messages kept for each, the latest ones.
    static let maxMessages = 10
    static let maxTextBytes = 2000

    /// `requests` with `message` added, latest first. A copy already received changes nothing.
    static func adding(_ message: BrandRequest.Message, address: String, publicKey: String, name: String?,
                       to requests: [BrandRequest]) -> [BrandRequest] {
        guard !message.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return requests }
        let known = requests.first { $0.address == address }
        guard known?.messages.contains(where: { $0.id == message.id }) != true else { return requests }
        let kept = BrandRequest.Message(id: message.id, text: cut(message.text), date: message.date)
        let messages = ((known?.messages ?? []) + [kept]).sorted { $0.date < $1.date }.suffix(maxMessages)
        let updated = BrandRequest(address: address, publicKey: publicKey, name: name ?? known?.name, messages: Array(messages))
        return bounded(updated, others: requests.filter { $0.address != address })
    }

    /// The stored requests with the ones received while they could not be read.
    static func merging(stored: [BrandRequest], received: [BrandRequest]) -> [BrandRequest] {
        received.reversed().reduce(sorted(stored)) { requests, request in
            request.messages.reduce(requests) {
                adding($1, address: request.address, publicKey: request.publicKey, name: request.name, to: $0)
            }
        }
    }

    static func sorted(_ requests: [BrandRequest]) -> [BrandRequest] {
        requests.sorted { $0.latest > $1.latest }
    }

    private static func bounded(_ kept: BrandRequest, others: [BrandRequest]) -> [BrandRequest] {
        let extra = max(0, others.count + 1 - maxRequests)
        let leaving = others.sorted { a, b in
            (a.name == nil) != (b.name == nil) ? a.name == nil : a.latest < b.latest
        }.prefix(extra).map(\.address)
        return sorted(others.filter { !leaving.contains($0.address) } + [kept])
    }

    /// `text` cut to `maxTextBytes` of UTF-8 without splitting a character.
    private static func cut(_ text: String) -> String {
        guard text.utf8.count > maxTextBytes else { return text }
        var scalars = String.UnicodeScalarView()
        var bytes = 0
        for scalar in text.unicodeScalars {
            bytes += UTF8.width(scalar)
            if bytes > maxTextBytes { break }
            scalars.append(scalar)
        }
        return String(scalars)
    }
}

/// Private messages by antenna from addresses linked to no conversation. They stay out of
/// bitchat's conversations, in the Keychain with the other LXMF items, until I decide:
/// accepting links the address as a scanned code does, and their messages join a normal
/// conversation (BrandMesh.accept).
@MainActor
final class BrandRequests: ObservableObject {
    static let shared = BrandRequests()
    /// A single notification, whatever the number of people waiting.
    private static let notificationID = "meshmo.requests"

    /// Latest first.
    @Published private(set) var all: [BrandRequest] = []

    private let room: BrandRoom
    private var keychain: BrandMeshKeychain?
    /// False until the stored item has been read: nothing is saved over a Keychain item that
    /// could not be read.
    private var loaded = false
    private var blockedWatch: AnyCancellable?

    init(room: BrandRoom? = nil) {
        self.room = room ?? .shared
        blockedWatch = self.room.$blocked.sink { [weak self] blocked in
            MainActor.assumeIsolated { self?.drop(blocked) }
        }
    }

    func attach(_ keychain: BrandMeshKeychain) {
        self.keychain = keychain
        loaded = false
        load()
    }

    /// Adds the stored requests to the ones in memory. After a read error, the next change
    /// tries again.
    private func load() {
        guard let keychain, !loaded else { return }
        do {
            let blocked = room.blockedAddresses
            all = BrandRequestRules.merging(stored: try keychain.requests().filter { !blocked.contains($0.address) }, received: all)
            loaded = true
        } catch {
            SecureLogger.error("Message requests not read: \(error)", category: .session)
        }
    }

    private func replace(_ next: [BrandRequest]) {
        guard next != all else { return }
        all = next
        if next.allSatisfy(\.seen) { clearNotification() }
        guard let keychain, loaded else { return }
        do {
            try keychain.saveRequests(next)
        } catch {
            SecureLogger.error("Message requests not saved: \(error)", category: .session)
        }
    }

    /// Keeps a message from someone linked to no conversation.
    func received(_ stranger: BrandLXMFStranger) {
        load()
        let before = all
        let address = stranger.address.hex
        replace(BrandRequestRules.adding(
            BrandRequest.Message(id: stranger.messageID, text: stranger.text, date: stranger.date),
            address: address, publicKey: stranger.address.publicKey.hexEncodedString(), name: roomName(of: address), to: before))
        // One sound for the first person waiting: a flood of strangers stays silent.
        guard all != before, before.allSatisfy(\.seen), !before.contains(where: { $0.address == address }) else { return }
        notify()
    }

    /// The name `address` last used in "Plus loin", nil when they were not heard there. One
    /// equal to mine or to a contact's gets the start of the address.
    func roomName(of address: String) -> String? {
        guard let message = room.messages.last(where: { !$0.isMine && $0.address.hex == address }),
              BrandAntennaBlock.noteName(message.nickname) != nil else { return nil }
        let mesh = BrandMesh.shared
        let others = mesh.antennaNames.filter { $0.key.id != BrandLXMFTransport.scannedPrefix + address }.values
        return BrandRoom.displayName(message.nickname, address: address, ownNickname: mesh.transport.myNickname,
                                     contactNames: BrandRoom.contactNames() + others)
    }

    /// Someone was heard in the room: their waiting request takes their name.
    func heard(_ address: String) {
        guard let request = all.first(where: { $0.address == address }), let name = roomName(of: address), name != request.name else { return }
        replace(all.map { request in
            var request = request
            if request.address == address { request.name = name }
            return request
        })
    }

    func waiting(_ address: String) -> BrandRequest? {
        load()
        return all.first { $0.address == address }
    }

    /// Forgets a request. The person is not told and may write again.
    func remove(_ address: String) {
        load()
        replace(all.filter { $0.address != address })
    }

    /// Blocks the person, in the room too, as from an antenna conversation. Their request goes
    /// with the block (`drop`).
    func block(_ request: BrandRequest) {
        guard let key = Data(hexString: request.publicKey) else { return }
        room.block(key, note: BrandAntennaBlockNote(name: request.name, fromConversation: true))
        remove(request.address)
    }

    private func drop(_ blocked: Set<Data>) {
        guard !all.isEmpty, !blocked.isEmpty else { return }
        let keys = Set(blocked.map { $0.hexEncodedString() })
        replace(all.filter { !keys.contains($0.publicKey) })
    }

    /// The list of requests is on screen.
    func markSeen() {
        clearNotification()
        replace(all.map { request in
            var request = request
            request.seen = true
            return request
        })
    }

    /// Panic wipe: the stored requests go with the other Keychain items.
    func forget() {
        keychain = nil
        all = []
        clearNotification()
    }

    #if DEBUG
    /// Demo mode (BrandDemo.swift): fictional requests, held in memory.
    func showDemo(_ requests: [BrandRequest]) {
        all = BrandRequestRules.sorted(requests)
    }
    #endif

    // MARK: Notification

    /// Neither the name nor the text: they come from someone I do not know.
    private func notify() {
        #if os(iOS)
        guard UIApplication.shared.applicationState != .active else { return }
        NotificationService.shared.sendLocalNotification(
            title: String(localized: "brand.request.new", table: "Brand"),
            body: String(localized: "brand.request.notification", table: "Brand"),
            identifier: Self.notificationID)
        #endif
    }

    private func clearNotification() {
        #if os(iOS)
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.notificationID])
        #endif
    }
}
