import SwiftUI

/// The band under the header while Bluetooth or Tor is down: what is wrong, what it means, and an
/// arrow when a tap leads to where it is fixed. `ConnectivityStatusBanner` owns the tap.
struct BrandAlertBanner: View {
    let issue: ConnectivityIssue
    let leadsToFix: Bool
    /// Read by VoiceOver in place of the texts shown: it also says what a tap does.
    let spokenMessage: String

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: issue == .torBlocked ? "network.slash" : "antenna.radiowaves.left.and.right.slash")
                .font(.brand(size: 18, weight: .semibold))
            VStack(alignment: .leading, spacing: 2) {
                Text(title, tableName: "Brand")
                    .font(.brand(size: 15, weight: .bold))
                Text(detail, tableName: "Brand")
                    .font(.brand(size: 13))
            }
            .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            if leadsToFix {
                Image(systemName: "chevron.forward")
                    .font(.brand(size: 15, weight: .semibold))
            }
        }
        .foregroundColor(BrandColor.danger)
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            // Goes up behind the header's torn edge, whose gaps show it.
            ZStack {
                BrandColor.page
                BrandColor.danger.opacity(0.12)
            }
            .padding(.top, 1 - BrandTornEdge.height)
        }
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: spokenMessage))
    }

    private var title: LocalizedStringKey {
        switch issue {
        case .bluetoothOff: "brand.alert.bluetooth_off"
        case .bluetoothDenied: "brand.alert.bluetooth_denied"
        case .bluetoothUnsupported: "brand.alert.bluetooth_unsupported"
        case .torBlocked: "brand.alert.tor_blocked"
        }
    }

    private var detail: LocalizedStringKey {
        switch issue {
        case .bluetoothOff, .bluetoothDenied: "brand.alert.unreachable"
        case .bluetoothUnsupported: "brand.alert.internet_only"
        case .torBlocked: "brand.alert.bluetooth_only"
        }
    }
}
