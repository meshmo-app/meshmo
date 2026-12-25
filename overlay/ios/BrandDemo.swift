#if DEBUG
import BitFoundation
import Combine
import CoreBluetooth
import Foundation

// Demo mode for store screenshots, compiled in Debug builds only.
//
// Off unless the app is launched with `-MeshmoDemo YES` (docs/STORES.md). The app then runs
// on fictional, in-memory content: an in-memory keychain, a transport that never transmits
// (BrandDemoTransport), no Tor, Nostr, Python or antenna start (AppRuntime.start and
// BrandMesh.startIfConfigured return early), no encrypted archive. `-MeshmoDemoScreen N`
// opens one of the six store screens directly.

/// Launch arguments of the demo mode.
enum BrandDemoLaunch {
    static let flag = "-MeshmoDemo"
    static let screenFlag = "-MeshmoDemoScreen"
    static let antennaFlag = "-MeshmoDemoAntenna"
    static let requestsFlag = "-MeshmoDemoRequests"

    /// Whose antenna carries "Plus loin": ours, a nearby Meshmo's, or none.
    enum Antenna: String, Equatable {
        case own, nearby, none
    }

    struct Settings: Equatable {
        var enabled = false
        var screen: BrandDemoScreen?
        var antenna = Antenna.own
        var requests = false
    }

    /// `-MeshmoDemo YES` turns the mode on; `-MeshmoDemoScreen 1…6` picks the opening screen;
    /// `-MeshmoDemoAntenna own|nearby|none` picks the antenna; `-MeshmoDemoRequests YES` adds
    /// message requests, which the store screenshots leave out.
    static func parse(_ arguments: [String]) -> Settings {
        func value(after flag: String) -> String? {
            guard let index = arguments.firstIndex(of: flag), index + 1 < arguments.count else { return nil }
            return arguments[index + 1]
        }
        func isOn(_ flag: String) -> Bool { ["yes", "true", "1"].contains(value(after: flag)?.lowercased() ?? "") }
        let on = isOn(flag)
        let screen = value(after: screenFlag).flatMap(Int.init).flatMap(BrandDemoScreen.init(rawValue:))
        let antenna = value(after: antennaFlag).flatMap { Antenna(rawValue: $0.lowercased()) } ?? .own
        return Settings(enabled: on, screen: on ? screen : nil, antenna: antenna, requests: on && isOn(requestsFlag))
    }

    static let current = parse(ProcessInfo.processInfo.arguments)
    static var isEnabled: Bool { current.enabled }
}

/// The six store screens, in store order (docs/STORES.md).
enum BrandDemoScreen: Int, CaseIterable {
    case home = 1, privateChat, aroundMe, antenna, antennaChat, farRoom
}

// MARK: - Content

/// The fictional content, built from the device language. Pure data: no app state involved.
struct BrandDemoScript: Equatable {
    struct Line: Equatable {
        /// nil for my own messages.
        let author: String?
        let text: String
        /// Minutes before the demo time (9:41 today).
        let minutesAgo: Int
    }

    let language: String
    let me: String
    /// People in Bluetooth range, in the order of the room.
    let nearby: [String]
    let lea: [Line]
    let karim: [Line]
    let sami: [Line]
    let aroundMe: [Line]
    let farRoom: [Line]

    static let leaName = "Léa"
    static let karimName = "Karim"
    static let samiName = "Sami"

    /// French for a French device, English otherwise.
    static func make(language: String) -> BrandDemoScript {
        language.lowercased().hasPrefix("fr") ? french : english
    }

    private static func line(_ author: String?, _ text: String, _ minutesAgo: Int) -> Line {
        Line(author: author, text: text, minutesAgo: minutesAgo)
    }

    private static var french: BrandDemoScript {
        let fr = { (author: String?, text: String, minutes: Int) in line(author, frenchTypography(text), minutes) }
        return BrandDemoScript(
            language: "fr",
            me: "Camille",
            nearby: [leaName, samiName, "Inès", "Noé"],
            lea: [
                fr(leaName, "Le réseau est mort ici, tu me reçois ?", 9),
                fr(nil, "5 sur 5 ! Tu es où ?", 8),
                fr(leaName, "Je suis à l'entrée, côté scène B", 7),
                fr(nil, "J'arrive, garde-moi une place", 6),
                fr(leaName, "D'accord, juste devant la régie", 5),
                fr(nil, "Parfait, à tout de suite !", 3),
            ],
            karim: [
                fr(karimName, "Bien arrivés au col, pas de réseau du tout", 61),
                fr(nil, "Super ! Vous redescendez quand ?", 49),
                fr(karimName, "On se retrouve au refuge à 18 h", 36),
                fr(nil, "Parfait, je préviens les autres. Bonne montée !", 21),
            ],
            sami: [
                fr(samiName, "Panne de courant au camping, tout est noir", 14),
                fr(nil, "Pareil ici. On se rejoint à la tente ?", 12),
                fr(samiName, "Ça marche, j'apporte la lampe frontale", 10),
            ],
            aroundMe: [
                fr("Noé", "Quelqu'un a vu un porte-clés bleu près de la buvette ?", 39),
                fr("Inès", "La scène B commence avec 20 minutes de retard", 33),
                fr(samiName, "Merci pour l'info !", 31),
                fr(nil, "Point d'eau gratuit à côté du stand des bénévoles", 27),
                fr(leaName, "Qui a de la place en covoiturage ce soir ?", 18),
                fr("Noé", "Moi, 2 places, départ du parking nord à 23 h", 16),
            ],
            farRoom: [
                fr("Refuge des Lacs", "Météo : orage prévu vers 16 h, redescendez avant", 75),
                fr(karimName, "Bien reçu, on passe par le col ce matin", 66),
                fr("Marion", "Sentier du lac fermé après le pont, prenez la variante", 44),
                fr(nil, "Merci pour les infos, bonne journée à tous !", 25),
            ]
        )
    }

    private static var english: BrandDemoScript {
        BrandDemoScript(
            language: "en",
            me: "Camille",
            nearby: [leaName, samiName, "Inès", "Noé"],
            lea: [
                line(leaName, "The network's dead here, can you hear me?", 9),
                line(nil, "Loud and clear! Where are you?", 8),
                line(leaName, "I'm at the entrance, by stage B", 7),
                line(nil, "On my way, save me a spot", 6),
                line(leaName, "Sure, right in front of the sound desk", 5),
                line(nil, "Perfect, see you in a minute!", 3),
            ],
            karim: [
                line(karimName, "Made it to the pass, no signal at all", 61),
                line(nil, "Great! When are you heading down?", 49),
                line(karimName, "Let's meet at the hut at 6 pm", 36),
                line(nil, "Perfect, I'll tell the others. Enjoy the climb!", 21),
            ],
            sami: [
                line(samiName, "Power cut at the campsite, everything's dark", 14),
                line(nil, "Same here. Meet at the tent?", 12),
                line(samiName, "OK, I'll bring the headlamp", 10),
            ],
            aroundMe: [
                line("Noé", "Has anyone seen a blue keyring near the bar?", 39),
                line("Inès", "Stage B is starting 20 minutes late", 33),
                line(samiName, "Thanks for the heads-up!", 31),
                line(nil, "Free water point next to the volunteers' stand", 27),
                line(leaName, "Anyone with a spare seat in a car tonight?", 18),
                line("Noé", "Me, 2 seats, leaving the north car park at 11 pm", 16),
            ],
            farRoom: [
                line("Lakes Hut", "Weather: storm expected around 4 pm, head down before", 75),
                line(karimName, "Copy that, we're crossing the pass this morning", 66),
                line("Marion", "Lake trail closed after the bridge, take the detour", 44),
                line(nil, "Thanks for the updates, have a good day all!", 25),
            ]
        )
    }

    /// French typography: typographic apostrophe, non-breaking space before : ; ? ! and %,
    /// inside « », and between a number and "h" or "minutes".
    static func frenchTypography(_ text: String) -> String {
        let nbsp = "\u{00A0}"
        var result = text.replacingOccurrences(of: "'", with: "’")
        for mark in [":", ";", "?", "!", "%", "»"] {
            result = result.replacingOccurrences(of: " " + mark, with: nbsp + mark)
        }
        result = result.replacingOccurrences(of: "« ", with: "«" + nbsp)
        result = result.replacingOccurrences(of: #"(\d) (h\b|minutes\b|places\b)"#, with: "$1" + nbsp + "$2",
                                             options: .regularExpression)
        return result
    }

    /// Every text, for checks.
    var allLines: [Line] { lea + karim + sami + aroundMe + farRoom }
}

// MARK: - Transport that never transmits

/// Stands in for Bluetooth in demo mode: reports the people of the script in range, with an
/// established session, and drops everything it is asked to send.
final class BrandDemoTransport: Transport, BluetoothStateReporting, @unchecked Sendable {
    weak var delegate: BitchatDelegate?
    weak var eventDelegate: TransportEventDelegate?
    weak var peerEventsDelegate: TransportPeerEventsDelegate?

    struct Person {
        let peerID: PeerID
        let name: String
        let nearby: Bool
        /// A fixed, fake Noise key: the peer ID four times.
        var noiseKey: Data { Data(Array(repeating: Data(hexString: peerID.id) ?? Data(), count: 4).joined()) }
    }

    let myPeerID = PeerID(str: "c0ffee00c0ffee00")
    private(set) var myNickname = ""
    private let lock = NSLock()
    private var people: [Person] = []

    func setPeople(_ people: [Person]) {
        lock.withLock { self.people = people }
        DispatchQueue.main.async {
            MainActor.assumeIsolated {
                self.peerEventsDelegate?.didUpdatePeerSnapshots(self.currentPeerSnapshots())
                self.eventDelegate?.didReceiveTransportEvent(.bluetoothStateUpdated(.poweredOn))
                self.eventDelegate?.didReceiveTransportEvent(.peerListUpdated(self.nearby.map(\.peerID)))
            }
        }
    }

    private var nearby: [Person] { lock.withLock { people.filter(\.nearby) } }
    private func person(_ peerID: PeerID) -> Person? { lock.withLock { people.first { $0.peerID == peerID } } }

    func currentPeerSnapshots() -> [TransportPeerSnapshot] {
        nearby.map {
            TransportPeerSnapshot(peerID: $0.peerID, nickname: $0.name, isConnected: true,
                                  noisePublicKey: $0.noiseKey, lastSeen: Date(), isVerified: true)
        }
    }

    func getCurrentBluetoothState() -> CBManagerState { .poweredOn }

    func setNickname(_ nickname: String) { lock.withLock { myNickname = nickname } }
    func startServices() {}
    func stopServices() {}
    func emergencyDisconnectAll() {}

    func isPeerConnected(_ peerID: PeerID) -> Bool { person(peerID)?.nearby == true }
    func isPeerReachable(_ peerID: PeerID) -> Bool { isPeerConnected(peerID) }
    func peerNickname(peerID: PeerID) -> String? { person(peerID)?.name }
    /// People in range only: names met by antenna must not count as Bluetooth contacts.
    func getPeerNicknames() -> [PeerID: String] {
        Dictionary(uniqueKeysWithValues: nearby.map { ($0.peerID, $0.name) })
    }

    func getFingerprint(for peerID: PeerID) -> String? { person(peerID)?.noiseKey.sha256Fingerprint() }
    func getNoiseSessionState(for peerID: PeerID) -> LazyHandshakeState {
        isPeerConnected(peerID) ? .established : .none
    }
    func triggerHandshake(with peerID: PeerID) {}

    // Nothing ever leaves.
    func sendMessage(_ content: String, mentions: [String]) {}
    func sendPrivateMessage(_ content: String, to peerID: PeerID, recipientNickname: String, messageID: String) {}
    func sendReadReceipt(_ receipt: ReadReceipt, to peerID: PeerID) {}
    func sendFavoriteNotification(to peerID: PeerID, isFavorite: Bool) {}
    func sendBroadcastAnnounce() {}
    func sendDeliveryAck(for messageID: String, to peerID: PeerID) {}
}

// MARK: - Installing the content

/// Builds the demo view model and fills the in-memory stores.
@MainActor
enum BrandDemo {
    /// Peer IDs of the script. Karim's starts with digits, so a missing name reads as a
    /// default one and the home falls back to his own messages' sender.
    static let leaID = PeerID(str: "1ea0000000000001")
    static let samiID = PeerID(str: "5a00000000000001")
    static let inesID = PeerID(str: "1e50000000000003")
    static let noeID = PeerID(str: "70e0000000000001")
    static let karimID = PeerID(str: "4521000000000005")

    static let transport = BrandDemoTransport()

    /// The chat view model of demo mode, nil when the mode is off.
    static func makeChatViewModel(conversations: ConversationStore, peerIdentityStore: PeerIdentityStore,
                                  locationPresenceStore: LocationPresenceStore,
                                  locationManager: LocationChannelManager) -> ChatViewModel? {
        guard BrandDemoLaunch.isEnabled else { return nil }
        let keychain = PreviewKeychainManager()
        return ChatViewModel(
            keychain: keychain,
            idBridge: NostrIdentityBridge(keychain: keychain),
            identityManager: SecureIdentityStateManager(keychain),
            transport: transport,
            conversations: conversations,
            peerIdentityStore: peerIdentityStore,
            locationPresenceStore: locationPresenceStore,
            locationManager: locationManager
        )
    }

    /// The demo time: 9:41 today, as in the status bar of the screenshots.
    static var now: Date {
        Calendar.current.date(bySettingHour: 9, minute: 41, second: 0, of: Date()) ?? Date()
    }

    static func install(chatViewModel: ChatViewModel, conversations: ConversationStore) {
        let script = BrandDemoScript.make(language: Bundle.main.preferredLocalizations.first ?? "en")
        let now = now
        func date(_ line: BrandDemoScript.Line) -> Date { now.addingTimeInterval(TimeInterval(-60 * line.minutesAgo)) }
        let ids = [script.nearby[0]: leaID, script.nearby[1]: samiID, script.nearby[2]: inesID, script.nearby[3]: noeID]

        transport.setPeople(script.nearby.compactMap { name in ids[name].map { BrandDemoTransport.Person(peerID: $0, name: name, nearby: true) } }
                            + [BrandDemoTransport.Person(peerID: karimID, name: BrandDemoScript.karimName, nearby: false)])
        chatViewModel.nickname = script.me
        BrandMesh.shared.transport.setNickname(script.me)

        // Private conversations: my last message delivered, with its route.
        func privateChat(_ lines: [BrandDemoScript.Line], with peerID: PeerID, name: String, byAntenna: Bool, unread: Bool) {
            let id = ConversationID.directPeer(peerID)
            var lastMine: String?
            for line in lines {
                let mine = line.author == nil
                let message = BitchatMessage(
                    sender: mine ? script.me : name, content: line.text, timestamp: date(line), isRelay: false,
                    isPrivate: true, recipientNickname: mine ? name : script.me,
                    senderPeerID: mine ? transport.myPeerID : peerID,
                    deliveryStatus: mine ? .delivered(to: name, at: date(line).addingTimeInterval(4)) : nil)
                _ = conversations.append(message, to: id)
                if mine { lastMine = message.id } else if byAntenna { BrandRoutes.shared.receivedByAntenna(message.id, peer: peerID) }
            }
            if let lastMine {
                if byAntenna {
                    BrandRoutes.shared.antennaResult(lastMine, delivered: true, peer: peerID)
                } else {
                    BrandRoutes.shared.routed(lastMine, bluetooth: true, peer: peerID)
                }
            }
            if unread { conversations.markUnread(id) } else { conversations.markRead(id) }
        }
        privateChat(script.lea, with: leaID, name: BrandDemoScript.leaName, byAntenna: false, unread: false)
        privateChat(script.karim, with: karimID, name: BrandDemoScript.karimName, byAntenna: true, unread: false)
        privateChat(script.sami, with: samiID, name: BrandDemoScript.samiName, byAntenna: false, unread: true)

        // "Autour de moi".
        let mesh = ConversationID(channelID: .mesh)
        for line in script.aroundMe {
            let author = line.author ?? script.me
            _ = conversations.append(BitchatMessage(
                sender: author, content: line.text, timestamp: date(line), isRelay: false,
                senderPeerID: line.author.flatMap { ids[$0] } ?? transport.myPeerID), to: mesh)
        }

        // "Plus loin", the antenna and its room.
        // Only our own antenna comes with room messages: the other two show the empty row.
        switch BrandDemoLaunch.current.antenna {
        case .own:
            BrandMesh.shared.showDemo(antennaName: "RNode 7F3A", battery: 82, airtime: 3.4)
            BrandRoom.shared.showDemo(script.farRoom.map { line in
                let author = line.author ?? script.me
                return BrandRoomMessage(id: UUID().uuidString, timestamp: date(line), publicKey: demoKey(author),
                                        nickname: author, text: line.text, isMine: line.author == nil)
            })
        case .nearby:
            BrandRelay.shared.showDemo(hops: 1)
        case .none:
            break
        }

        if BrandDemoLaunch.current.requests { BrandRequests.shared.showDemo(requests(language: script.language)) }

        if let screen = BrandDemoLaunch.current.screen {
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) { open(screen, chatViewModel: chatViewModel) }
        }
    }

    /// Two people who are not contacts: Marion, heard in "Plus loin", and someone unknown.
    private static func requests(language: String) -> [BrandRequest] {
        let french = language == "fr"
        func request(_ address: String, key: Data, name: String?, _ text: String, minutesAgo: Double) -> BrandRequest {
            let message = BrandRequest.Message(id: UUID().uuidString, text: french ? BrandDemoScript.frenchTypography(text) : text,
                                               date: now.addingTimeInterval(-60 * minutesAgo))
            return BrandRequest(address: address, publicKey: key.hexEncodedString(), name: name, messages: [message])
        }
        let marion = demoKey("Marion")
        return [
            request(BrandLXMFAddressCodec.deliveryHash(marion).hexEncodedString(), key: marion, name: "Marion",
                    french ? "Salut, tu es toujours au refuge ? On arrive par le sentier du lac." : "Hi, are you still at the hut? We're coming up the lake trail.",
                    minutesAgo: 4),
            request("3f9a81c4" + String(repeating: "0", count: 24), key: demoKey("?"), name: nil,
                    french ? "Bonjour, ton antenne porte jusqu'au col, bravo !" : "Hello, your antenna reaches the pass, well done!", minutesAgo: 52),
        ]
    }

    /// A fixed, fake 64-byte room key per author: their address in the room.
    private static func demoKey(_ name: String) -> Data {
        var bytes = [UInt8](repeating: 0, count: 64)
        for (index, byte) in name.utf8.enumerated() { bytes[index % 64] ^= byte &+ UInt8(index) }
        bytes[63] = 0xA5
        return Data(bytes)
    }

    /// Opens one store screen through the app's own navigation.
    static func open(_ screen: BrandDemoScreen, chatViewModel: ChatViewModel) {
        switch screen {
        case .home:
            break
        case .privateChat:
            chatViewModel.startPrivateChat(with: leaID)
        case .antennaChat:
            chatViewModel.startPrivateChat(with: karimID)
        case .aroundMe:
            BrandHomeState.shared.openRoom()
        case .antenna, .farRoom:
            BrandDemoNavigator.shared.request = screen
        }
    }
}

/// Screens held in a view's own state (the antenna sheet, the "Plus loin" room) open from here.
@MainActor
final class BrandDemoNavigator: ObservableObject {
    static let shared = BrandDemoNavigator()
    @Published var request: BrandDemoScreen?
}
#endif
