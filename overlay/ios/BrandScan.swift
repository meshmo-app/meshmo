import AVFoundation
import BitFoundation
import SwiftUI

/// "Se scanner", from the round button beside "Write": my bitchat verification code, which
/// the camera replaces in the same card when the button below is tapped. Scanning someone's
/// code runs bitchat's own QR verification (they must be in Bluetooth range) and opens our
/// conversation; a Meshmo antenna code opens its antenna conversation, as in the antenna
/// screens.
struct BrandScanSheet: View {
    @EnvironmentObject private var verificationModel: VerificationModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @State private var camera = AVCaptureDevice.authorizationStatus(for: .video)
    /// The camera only starts, and asks for permission, once the person taps "Scan".
    @State private var scanning = false
    @State private var problem: String?
    /// One scan at a time: the camera keeps reporting the same code.
    @State private var handled = false
    /// Called with the conversation to open once the sheet has closed.
    let onOpen: (PeerID) -> Void

    /// The code's side; the card around it, the button and the text below share its width.
    private static let codeSide: CGFloat = 290
    private static let column = codeSide + 32

    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                BrandSettingsNote("brand.scan.intro")
                    .frame(maxWidth: .infinity, alignment: .leading)
                card
                toggleButton
                if let problem {
                    BrandSettingsNote(verbatim: problem, color: BrandSettingsStyle.danger)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .frame(maxWidth: Self.column)
            .frame(maxWidth: .infinity)
            .padding(16)
            .padding(.bottom, 24)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(title: "brand.scan.title", onClose: { dismiss() })
        }
        .background(BrandSettingsStyle.page(colorScheme).ignoresSafeArea())
    }

    /// One card: my code, or in its place the camera, the same size, while scanning.
    private var card: some View {
        VStack(spacing: 6) {
            Group {
                if scanning {
                    scanner
                } else {
                    BrandQRCode(data: verificationModel.myQRString(), size: Self.codeSide)
                        .accessibilityElement()
                        .accessibilityLabel(Text("brand.scan.my_code", tableName: "Brand"))
                }
            }
            .frame(width: Self.codeSide, height: Self.codeSide)
            .transition(.opacity)
            Text(verbatim: scanning ? String(localized: "brand.scan.aim", table: "Brand") : verificationModel.currentNickname)
                .font(.brand(size: 15, weight: .bold))
                .foregroundColor(BrandColor.ink)
            Text(scanning ? "brand.scan.aim_hint" : "brand.scan.scan_me", tableName: "Brand")
                .font(.brand(size: 12))
                .foregroundColor(BrandColor.mutedLight)
        }
        .padding(.vertical, 16)
        .frame(maxWidth: .infinity)
        .background(RoundedRectangle(cornerRadius: 16).fill(Color.white))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(BrandSettingsStyle.line, lineWidth: 1))
    }

    /// "Scan a code" turns the card into the camera; "Show my code" brings the code back.
    private var toggleButton: some View {
        Button {
            withAnimation(.easeInOut(duration: 0.2)) {
                scanning.toggle()
                problem = nil
            }
        } label: {
            Label {
                Text(scanning ? "brand.scan.show" : "brand.scan.start", tableName: "Brand")
                    .font(.brand(size: 17, weight: .bold))
            } icon: {
                Image(systemName: scanning ? "qrcode" : "qrcode.viewfinder")
                    .font(.brand(size: 20, weight: .semibold))
            }
            .foregroundColor(BrandColor.ivory)
            .frame(maxWidth: .infinity, minHeight: 56)
            .background(RoundedRectangle(cornerRadius: 16).fill(BrandColor.forest))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private var scanner: some View {
        switch camera {
        case .authorized:
            ZStack {
                CameraScannerView(isActive: !handled, onCode: scanned)
                RoundedRectangle(cornerRadius: 14)
                    .stroke(BrandColor.apricot, lineWidth: 3)
                    .padding(36)
                    .accessibilityHidden(true)
            }
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .accessibilityElement(children: .combine)
            .accessibilityLabel(Text("brand.scan.aim", tableName: "Brand"))
        case .notDetermined:
            ProgressView()
                .onAppear {
                    AVCaptureDevice.requestAccess(for: .video) { _ in
                        DispatchQueue.main.async { camera = AVCaptureDevice.authorizationStatus(for: .video) }
                    }
                }
        default:
            VStack(spacing: 12) {
                BrandSettingsNote("brand.antenna.camera", color: BrandSettingsStyle.danger)
                    .multilineTextAlignment(.center)
                BrandAntennaButton(title: "brand.diagnostic.settings", filled: true) {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }
            }
            .padding(16)
        }
    }

    private func scanned(_ code: String) {
        guard !handled else { return }
        switch BrandScan.open(code, verificationModel: verificationModel) {
        case .open(let peerID):
            handled = true
            problem = nil
            dismiss()
            // The sheet must be gone before the conversation sheet can show.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { onOpen(peerID) }
        case .notInRange:
            problem = String(localized: "brand.scan.not_in_range", table: "Brand")
        case .linked(let name):
            problem = String.brandFormat("brand.lxmf.address_linked", name)
        case .unknownCode:
            problem = String(localized: "brand.scan.unknown", table: "Brand")
        }
    }
}

/// What a scanned code leads to.
@MainActor
enum BrandScan {
    enum Outcome: Equatable {
        case open(PeerID)
        case notInRange
        /// An antenna address that already belongs to this Bluetooth contact.
        case linked(String)
        case unknownCode
    }

    static func open(_ code: String, verificationModel: VerificationModel) -> Outcome {
        if let qr = VerificationService.shared.verifyScannedQR(code) {
            guard case .requested = verificationModel.verifyScannedPayload(code),
                  let peer = BrandMesh.shared.chatViewModel?.unifiedPeers.first(where: {
                      $0.noisePublicKey.hexEncodedString().lowercased() == qr.noiseKeyHex.lowercased()
                  })
            else { return .notInRange }
            return .open(peer.peerID)
        }
        if let address = BrandLXMFAddressCodec.parseQr(code),
           let opened = try? BrandMesh.shared.openScanned(address) {
            switch opened {
            case .conversation(let peerID): return .open(peerID)
            case .linked(let name): return .linked(name)
            }
        }
        return .unknownCode
    }
}
