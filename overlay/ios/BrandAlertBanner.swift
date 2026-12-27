import SwiftUI

/// Large accessibility sizes use a short disclosure instead of pushing the conversation offscreen.
struct BrandAlertBanner: View {
    let issue: ConnectivityIssue
    let destination: SystemSettings?
    let spokenMessage: String
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var showingDetails = false

    // The sheet hangs on the outside so it stays open, and closes for good, across a text size change.
    var body: some View {
        banner.sheet(isPresented: $showingDetails) { details }
    }

    @ViewBuilder
    private var banner: some View {
        if typeSize.isAccessibilitySize {
            Button { showingDetails = true } label: {
                band {
                    Text(summary, tableName: "Brand")
                        .font(.footnote.weight(.semibold))
                        .underline()
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(title, tableName: "Brand") + Text(". ") + Text(detail, tableName: "Brand"))
            .accessibilityHint(Text("brand.alert.details", tableName: "Brand"))
        } else if let destination {
            Button { destination.open() } label: { standard }
                .buttonStyle(.plain)
        } else {
            standard
        }
    }

    private var standard: some View {
        band {
            standardContent
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(verbatim: spokenMessage))
    }

    private var standardContent: some View {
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
            if destination != nil {
                Image(systemName: "chevron.forward")
                    .font(.brand(size: 15, weight: .semibold))
            }
        }
    }

    private func band<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        content()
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
    }

    // Only the permission failure opens Settings. Power uses the system Bluetooth prompt.
    var details: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                Text(title, tableName: "Brand")
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
                Text(detail, tableName: "Brand")
                if let destination {
                    Button {
                        showingDetails = false
                        destination.open()
                    } label: {
                        capsuleLabel(issue == .bluetoothDenied ? "brand.home.settings" : "brand.alert.enable")
                            .foregroundColor(BrandColor.onAccent)
                            .background(Capsule().fill(Self.buttonColor))
                    }
                    .buttonStyle(.plain)
                }
                Button { showingDetails = false } label: {
                    capsuleLabel("brand.settings.close")
                        .foregroundColor(Self.buttonColor)
                        .overlay(Capsule().strokeBorder(Self.buttonColor, lineWidth: 2))
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
            }
            .font(.body)
            .foregroundColor(BrandColor.text)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding()
        }
        .background(BrandColor.page.ignoresSafeArea())
    }

    private static let buttonColor = Color.brandAdaptive(light: BrandColor.forest, dark: BrandColor.apricot)

    private func capsuleLabel(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .fontWeight(.semibold)
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 24)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity)
    }

    private var summary: LocalizedStringKey {
        switch issue {
        case .bluetoothOff: "brand.alert.short.off"
        case .bluetoothDenied: "brand.alert.short.denied"
        case .bluetoothUnsupported: "brand.alert.short.unsupported"
        case .torBlocked: "brand.alert.short.tor"
        }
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
