import BitFoundation
import SwiftUI

/// Why one of my photos or voice notes did not arrive, in plain words.
enum BrandMediaFailure: String, CaseIterable {
    case unanswered, outdated, tooLarge = "too_large", expired, full, declined
    case unconfirmed, interrupted, encryption, unprepared

    /// Upstream's reasons that mean the same thing to the person who sent the file.
    private var upstreamKeys: [String] {
        switch self {
        case .unanswered: return ["private_media_capability_unresolved"]
        case .outdated: return ["private_media_downgrade_blocked"]
        case .tooLarge: return ["private_media_too_many_fragments", "voice_too_large"]
        case .expired: return ["private_media_admission_expired"]
        case .full: return ["private_media_admission_full"]
        case .declined: return ["legacy_media_declined"]
        case .unconfirmed: return ["private_media_delivery_unconfirmed"]
        case .interrupted: return ["not_delivered"]
        case .encryption: return ["encryption_failed"]
        case .unprepared: return ["media_encoding_failed", "media_signing_failed", "voice_send_failed"]
        }
    }

    /// Upstream only keeps the sentence it would show, so that sentence is what tells the reason.
    /// Nil for one it does not write today, or wrote before the phone changed language.
    init?(reason: String) {
        guard let match = Self.byReason[reason] else { return nil }
        self = match
    }

    private static let byReason: [String: BrandMediaFailure] = {
        let pairs = allCases.flatMap { failure in
            failure.upstreamKeys.map { key in
                (Bundle.main.localizedString(forKey: "content.delivery.reason.\(key)", value: nil, table: nil), failure)
            }
        }
        return Dictionary(pairs, uniquingKeysWith: { first, _ in first })
    }()

    var text: String {
        Bundle.main.localizedString(forKey: "brand.media_failure.\(rawValue)", value: nil, table: "Brand")
    }

    /// The file did leave the phone; only its receipt is missing.
    var isWarning: Bool { self == .unconfirmed }
}

extension DeliveryStatus {
    /// The sentence under a photo or a voice note that failed, nil for any other status.
    var brandMediaFailureText: String? {
        guard case .failed(let reason) = self else { return nil }
        return BrandMediaFailure(reason: reason)?.text ?? bitchatDescription
    }
}

struct BrandMediaFailureText: View {
    let status: DeliveryStatus

    var body: some View {
        if case .failed(let reason) = status, let text = status.brandMediaFailureText {
            let isWarning = BrandMediaFailure(reason: reason)?.isWarning == true
            Text(verbatim: text)
                .font(.brand(size: 14, weight: .medium))
                .foregroundColor(isWarning ? BrandColor.text : BrandColor.dangerOnBubble)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 6)
        }
    }
}
