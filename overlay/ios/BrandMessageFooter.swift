import BitFoundation
import SwiftUI

/// What the end of the footer shows for one of my private messages. One pale check when it is
/// sent, two when it is delivered, two heavier ones in the color of the time when it is read.
enum BrandDeliveryMark: Equatable {
    case sending
    case checks(Int, bold: Bool)
    case carried
    case members(reached: Int, total: Int)

    /// Nil for a message that has not entered any way of sending, or that failed: the bubble says
    /// that in words.
    init?(_ status: DeliveryStatus) {
        switch status {
        case .notSentYet, .failed: return nil
        case .sending: self = .sending
        case .sent: self = .checks(1, bold: false)
        case .delivered: self = .checks(2, bold: false)
        case .read: self = .checks(2, bold: true)
        case .carried: self = .carried
        case .partiallyDelivered(let reached, let total): self = .members(reached: reached, total: total)
        }
    }
}

/// The last line of a bubble, on the right: the time and, for my private messages, the way they
/// went (Bluetooth or antenna) and how far they got.
struct BrandMessageFooter: View {
    private let timestamp: Date
    private let isMine: Bool
    private let messageID: String?
    private let status: DeliveryStatus?
    private let failureText: String?
    @ObservedObject private var routes = BrandRoutes.shared
    @AppStorage(BrandReadReceipts.key) private var readReceiptsOn = true

    /// `status` only counts for my own private messages. `failureText` says why it failed, in
    /// place of upstream's words.
    init(message: BitchatMessage, isMine: Bool, status: DeliveryStatus, failureText: String? = nil) {
        timestamp = message.timestamp
        self.isMine = isMine
        messageID = message.id
        self.status = message.isPrivate && isMine ? status : nil
        self.failureText = failureText
    }

    init(timestamp: Date, isMine: Bool) {
        self.timestamp = timestamp
        self.isMine = isMine
        messageID = nil
        status = nil
        failureText = nil
    }

    var body: some View {
        HStack(spacing: 5) {
            Text(verbatim: time)
                .font(.brand(size: 11.5))
                .foregroundColor(ink.opacity(BrandColor.bubbleTimeOpacity))
            if let route { BrandRouteIcon(route: route) }
            if let status = shownStatus, let mark = BrandDeliveryMark(status) { BrandDeliveryMarkView(mark: mark) }
        }
        .fixedSize()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: spoken))
    }

    private var ink: Color { isMine ? BrandColor.text : BrandColor.messageText }

    private var time: String { timestamp.formatted(date: .omitted, time: .shortened) }

    private var shownStatus: DeliveryStatus? {
        status.map { BrandReadReceipts.shown($0, receiptsOn: readReceiptsOn) }
    }

    private var route: BrandRouteLabel? {
        guard let status, let messageID else { return nil }
        return BrandRouteRules.label(delivered: BrandRouteRules.acknowledged(status), record: routes.records[messageID])
    }

    /// The icons in words: "9:28 AM, Delivered to Léa, by Bluetooth".
    private var spoken: String {
        [
            time,
            shownStatus.flatMap(spokenStatus),
            route.map { String(localized: String.LocalizationValue($0.key), table: "Brand") },
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }

    private func spokenStatus(_ status: DeliveryStatus) -> String? {
        switch status {
        case .notSentYet: return nil
        case .failed: return failureText ?? status.bitchatDescription
        default: return status.bitchatDescription
        }
    }
}

extension View {
    /// Puts `footer` on its own line under the content of a bubble, on the right. The bubble stays
    /// as wide as the wider of the two, with its content on the left.
    func brandMessageFooter(_ footer: BrandMessageFooter) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            self
            footer.hidden()
        }
        .overlay(alignment: .bottomTrailing) { footer }
    }
}

/// The way one of my messages went.
private struct BrandRouteIcon: View {
    let route: BrandRouteLabel
    @ScaledMetric(relativeTo: .caption2) private var size: CGFloat = 11

    var body: some View {
        Group {
            switch route {
            case .deliveredBluetooth:
                BrandBluetoothRune()
                    .stroke(style: StrokeStyle(lineWidth: size * 0.12, lineCap: .round, lineJoin: .round))
                    .frame(width: size * 0.56, height: size)
            case .deliveredAntenna, .antennaPending:
                Image(systemName: "antenna.radiowaves.left.and.right")
                    .font(.system(size: size, weight: .semibold))
            }
        }
        .foregroundColor(BrandColor.text.opacity(BrandColor.bubbleTimeOpacity))
    }
}

/// The Bluetooth sign, which SF Symbols does not have.
private struct BrandBluetoothRune: Shape {
    func path(in rect: CGRect) -> Path {
        func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: rect.minX + rect.width * x, y: rect.minY + rect.height * y)
        }
        var path = Path()
        path.addLines([point(0, 0.27), point(1, 0.73), point(0.5, 1), point(0.5, 0), point(1, 0.27), point(0, 0.73)])
        return path
    }
}

private struct BrandDeliveryMarkView: View {
    let mark: BrandDeliveryMark
    @ScaledMetric(relativeTo: .caption2) private var size: CGFloat = 10

    var body: some View {
        switch mark {
        case .sending:
            symbol("circle").foregroundColor(quiet)
        case .checks(let count, let bold):
            HStack(spacing: size * (bold ? -0.25 : -0.2)) {
                ForEach(0..<count, id: \.self) { _ in symbol("checkmark", weight: bold ? .semibold : .regular) }
            }
            .foregroundColor(bold ? quiet : BrandColor.text.opacity(0.5))
        case .carried:
            symbol("figure.walk").foregroundColor(quiet)
        case .members(let reached, let total):
            HStack(spacing: 1) {
                symbol("checkmark")
                Text(verbatim: "\(reached)/\(total)").font(.system(size: size))
            }
            .foregroundColor(quiet)
        }
    }

    private var quiet: Color { BrandColor.text.opacity(BrandColor.bubbleTimeOpacity) }

    private func symbol(_ name: String, weight: Font.Weight = .regular) -> some View {
        Image(systemName: name).font(.system(size: size, weight: weight))
    }
}
