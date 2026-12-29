import Foundation

/// Keeps 1 outgoing connection per Android phone, whatever its current Bluetooth address.
///
/// An Android phone changes its address every few minutes, and each time it restarts its
/// advertising. It then looks like a new device, but a 2nd connection to it breaks the 1st:
/// Android drops everything that arrives on the older one, while this phone keeps sending there.
/// Bitchat for Android advertises the first 8 bytes of its peer ID, which stay the same.
/// Devices that advertise none, iPhones included, connect as they always did.
///
/// The advertised ID only decides whether to open a connection. It is not signed and is never
/// used to tell who a peer is.
struct BrandDuplicateLinks {
    struct Link {
        let isConnected: Bool
        let isWritable: Bool
        /// The last connect or connection attempt. Nil for a connect left pending in the background.
        let since: Date?
    }

    enum Verdict: Equatable {
        case connect
        case skip
        /// The ID comes in a 2nd advertising packet: look again after this delay.
        case retry(after: TimeInterval)
    }

    /// Longest advertising interval of an Android phone in the background, with a margin.
    static let idGrace: TimeInterval = 3
    /// Time given to a link to become usable. After it, the link no longer keeps another one away.
    static let setupGrace: TimeInterval = 10
    private static let maxAge: TimeInterval = 30 * 60
    private static let idLength = 8

    private var advertisedIDs: [String: (id: Data, seenAt: Date)] = [:]
    private var firstSeenWithoutID: [String: Date] = [:]

    mutating func verdict(
        for peripheralID: String,
        serviceData: Data?,
        links: [String: Link],
        now: Date
    ) -> Verdict {
        prune(keeping: links, now: now)
        if let serviceData, serviceData.count == Self.idLength {
            advertisedIDs[peripheralID] = (serviceData, now)
            firstSeenWithoutID[peripheralID] = nil
        }
        // The rules for a device already linked are the scheduler's.
        guard links[peripheralID] == nil else { return .connect }
        if advertisedIDs[peripheralID] != nil {
            return isDuplicate(peripheralID, links: links, now: now) ? .skip : .connect
        }
        guard links.contains(where: { advertisedIDs[$0.key] != nil && Self.holds($0.value, now: now) }) else {
            return .connect
        }
        guard let firstSeen = firstSeenWithoutID[peripheralID] else {
            firstSeenWithoutID[peripheralID] = now
            return .retry(after: Self.idGrace)
        }
        return now.timeIntervalSince(firstSeen) < Self.idGrace ? .skip : .connect
    }

    /// Whether another link already reaches the phone that advertises here.
    func isDuplicate(_ peripheralID: String, links: [String: Link], now: Date) -> Bool {
        guard let id = advertisedIDs[peripheralID]?.id else { return false }
        return links.contains { other, link in
            other != peripheralID && advertisedIDs[other]?.id == id && Self.holds(link, now: now)
        }
    }

    mutating func reset() {
        advertisedIDs.removeAll()
        firstSeenWithoutID.removeAll()
    }

    private static func holds(_ link: Link, now: Date) -> Bool {
        if link.isConnected && link.isWritable { return true }
        guard let since = link.since else { return false }
        return now.timeIntervalSince(since) < setupGrace
    }

    private mutating func prune(keeping links: [String: Link], now: Date) {
        advertisedIDs = advertisedIDs.filter {
            links[$0.key] != nil || now.timeIntervalSince($0.value.seenAt) < Self.maxAge
        }
        firstSeenWithoutID = firstSeenWithoutID.filter { now.timeIntervalSince($0.value) < Self.maxAge }
    }
}

extension BLELinkStateStore {
    /// The outgoing links, connected or being connected, by peripheral.
    var brandLinks: [String: BrandDuplicateLinks.Link] {
        var links: [String: BrandDuplicateLinks.Link] = [:]
        for state in peripheralStates where state.isConnected || state.isConnecting {
            links[state.peripheral.identifier.uuidString] = .init(
                isConnected: state.isConnected,
                isWritable: state.characteristic != nil,
                since: state.lastConnectedAt ?? state.lastConnectionAttempt
            )
        }
        return links
    }
}
