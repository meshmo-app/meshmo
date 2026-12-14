import SwiftUI
#if os(iOS)
import UIKit
#endif

/// Installation is only a hint: it does not prove that bitchat is using Bluetooth.
@MainActor
final class BrandBitchatNotice: ObservableObject {
    static let shared = BrandBitchatNotice()
    @Published private(set) var isVisible = false

    private let snoozeKey = "passmot.bitchatNotice.snoozedUntil"
    private static let snooze: TimeInterval = 7 * 24 * 3600

    /// Checked at launch and each time the app comes back, so removing bitchat hides the card.
    func refresh() {
        let snoozedUntil = UserDefaults.standard.double(forKey: snoozeKey)
        isVisible = Self.isBitchatInstalled && Date().timeIntervalSince1970 >= snoozedUntil
    }

    func dismiss() {
        UserDefaults.standard.set(Date().timeIntervalSince1970 + Self.snooze, forKey: snoozeKey)
        isVisible = false
    }

    /// bitchat registers the `bitchat` URL scheme; Meshmo declares it in LSApplicationQueriesSchemes.
    private static var isBitchatInstalled: Bool {
        #if os(iOS)
        guard let url = URL(string: "bitchat://") else { return false }
        return UIApplication.shared.canOpenURL(url)
        #else
        return false
        #endif
    }
}

struct BrandBitchatNoticeCard: View {
    @ObservedObject private var notice = BrandBitchatNotice.shared
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        Group {
            if notice.isVisible {
                VStack(alignment: .leading, spacing: 8) {
                    Text("brand.bitchat_notice.title", tableName: "Brand")
                        .font(.brand(size: 16, weight: .heavy))
                        .foregroundColor(BrandColor.rust)
                        .accessibilityAddTraits(.isHeader)
                    Text("brand.bitchat_notice.body", tableName: "Brand")
                        .font(.brand(size: 15))
                        .foregroundColor(BrandColor.text)
                    Text("brand.bitchat_notice.fix_ios", tableName: "Brand")
                        .font(.brand(size: 15))
                        .foregroundColor(BrandColor.muted)
                    Button { notice.dismiss() } label: {
                        Text("brand.bitchat_notice.ok", tableName: "Brand")
                            .font(.brand(size: 15, weight: .bold))
                            .foregroundColor(BrandColor.ivory)
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .background(Capsule().fill(BrandColor.forest))
                    }
                    .buttonStyle(.plain)
                    .padding(.top, 4)
                }
                .fixedSize(horizontal: false, vertical: true)
                .padding(14)
                .background(RoundedRectangle(cornerRadius: 16).fill(BrandColor.card))
                .overlay(RoundedRectangle(cornerRadius: 16).stroke(BrandColor.rust.opacity(0.35), lineWidth: 1))
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 4)
            }
        }
        .onAppear { notice.refresh() }
        .onChange(of: scenePhase) { phase in
            if phase == .active { notice.refresh() }
        }
    }
}
