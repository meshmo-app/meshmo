import AVFoundation
import BitFoundation
import Combine
import SwiftUI

/// "Se scanner", from the round button beside "Write": my bitchat verification code, which
/// the camera replaces in the same card when the button below is tapped. Scanning someone's
/// code runs bitchat's own QR verification (they must be in Bluetooth range); a Meshmo antenna
/// code opens its antenna conversation, as in the antenna screens.
///
/// Both ways: after scanning someone, my code comes back for them to scan, and their phone,
/// told by `BrandScanSignal`, turns to its camera. Once they have scanned mine, the
/// conversation opens on both phones.
struct BrandScanSheet: View {
    @EnvironmentObject private var verificationModel: VerificationModel
    @Environment(\.dismiss) private var dismiss
    @State private var camera = AVCaptureDevice.authorizationStatus(for: .video)
    /// The camera only starts, and asks for permission, once the person taps "Scan".
    @State private var scanning = false
    @State private var problem: String?
    /// One scan at a time: the camera keeps reporting the same code.
    @State private var handled = false
    /// I scanned them and show my code for their turn.
    @State private var waitingFor: PeerID?
    /// They scanned me: my turn to scan theirs.
    @State private var scannedBy: PeerID?
    /// Called with the conversation to open; the caller closes the sheet.
    let onOpen: (PeerID) -> Void

    /// The code's side; the card around it, the button and the text below share its width.
    private static let codeSide: CGFloat = 290
    private static let column = codeSide + 32

    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                if let waitingFor {
                    banner(String.brandFormat("brand.scan.their_turn", name(of: waitingFor)), icon: "checkmark.circle")
                } else if let scannedBy {
                    banner(String.brandFormat("brand.scan.my_turn", name(of: scannedBy)), icon: "qrcode.viewfinder")
                } else {
                    BrandSettingsNote("brand.scan.intro")
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                card
                if let waitingFor {
                    openButton(waitingFor)
                } else {
                    toggleButton
                }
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
        .background(BrandColor.page.ignoresSafeArea())
        .onReceive(BrandScanSignal.shared.scannedBy) { peerID in
            guard !handled || waitingFor != nil else { return }
            switch BrandScanRules.actionOnSignal(from: peerID, waitingFor: waitingFor) {
            case .open: open(peerID)
            case .ignore: return
            case .scan:
                withAnimation(.easeInOut(duration: 0.2)) {
                    scannedBy = peerID
                    scanning = true
                    handled = false
                    problem = nil
                }
            }
        }
    }

    /// A note above the card when it is someone's turn to scan.
    private func banner(_ text: String, icon: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.brand(size: 18, weight: .semibold))
                .accessibilityHidden(true)
            Text(verbatim: text)
                .font(.brand(size: 14))
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
        }
        .foregroundColor(BrandColor.accent)
        .padding(12)
        .background(RoundedRectangle(cornerRadius: 12).fill(BrandColor.accent.opacity(0.1)))
        .accessibilityElement(children: .combine)
    }

    /// While the other person scans my code, the button opens our conversation.
    private func openButton(_ peerID: PeerID) -> some View {
        Button { open(peerID) } label: {
            Text("brand.scan.open", tableName: "Brand")
                .font(.brand(size: 17, weight: .bold))
                .foregroundColor(BrandColor.ivory)
                .frame(maxWidth: .infinity, minHeight: 56)
                .background(RoundedRectangle(cornerRadius: 16).fill(BrandColor.forest))
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func name(of peerID: PeerID) -> String {
        let short = peerID.toShort()
        let nickname = BrandMesh.shared.chatViewModel?.unifiedPeers.first { $0.peerID.toShort() == short }?.nickname
        return nickname.flatMap { $0.isEmpty ? nil : $0 } ?? String(short.id.prefix(8))
    }

    private func open(_ peerID: PeerID) {
        handled = true
        problem = nil
        onOpen(peerID)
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
        case .verifying(let peerID):
            BrandScanSignal.shared.send(to: peerID)
            if BrandScanRules.opensAfterScan(peerID, scannedBy: scannedBy) {
                open(peerID)
            } else {
                handled = true
                withAnimation(.easeInOut(duration: 0.2)) {
                    waitingFor = peerID
                    scannedBy = nil
                    scanning = false
                    problem = nil
                }
            }
        case .open(let peerID):
            open(peerID)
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
        /// bitchat's verification of this peer has started.
        case verifying(PeerID)
        /// An antenna conversation.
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
            return .verifying(peer.peerID)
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

/// "I just scanned your code", carried by the Meshmo channel (BrandRelay, kind `scanned`). It
/// only moves the other phone's scan screen along: verification stays bitchat's own.
@MainActor
final class BrandScanSignal {
    static let shared = BrandScanSignal()
    /// Right after a scan the Noise session may still be opening: try for this long.
    private static let tries = 10

    /// The peers that just scanned my code.
    let scannedBy = PassthroughSubject<PeerID, Never>()

    func received(from peerID: PeerID) {
        scannedBy.send(peerID)
    }

    func send(to peerID: PeerID) {
        Task { @MainActor in
            for _ in 0..<Self.tries {
                if BrandRelay.shared.sendScanned(to: peerID.toShort()) { return }
                try? await Task.sleep(nanoseconds: 1_000_000_000)
            }
        }
    }
}

/// What the scan screen decides, kept apart from the camera for the tests.
enum BrandScanRules {
    /// After my scan: open at once when they scanned me first, else show my code for them.
    static func opensAfterScan(_ scanned: PeerID, scannedBy: PeerID?) -> Bool {
        scannedBy.map { $0.toShort() == scanned.toShort() } ?? false
    }

    enum SignalAction { case scan, open, ignore }

    /// Keep waiting for the person we scanned if another notice arrives.
    static func actionOnSignal(from peerID: PeerID, waitingFor: PeerID?) -> SignalAction {
        guard let waitingFor else { return .scan }
        return waitingFor.toShort() == peerID.toShort() ? .open : .ignore
    }
}
