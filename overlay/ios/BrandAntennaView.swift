import AVFoundation
import BitFoundation
import CoreBluetooth
import SwiftUI

/// The antenna screens of the approved mockup (meshmo-maquettes/Antenne.dc.html), as on
/// Android (BrandAntenna.kt): first time, link an antenna, my antenna, my code, scan a code.
/// Opens from the home card and from the settings.
struct BrandAntennaView: View {
    /// Shown as a sheet: the band gets a close button.
    var onClose: (() -> Void)?
    /// Pushed from the settings: the band gets a back button.
    var pushed = false
    /// A scanned code opens this conversation.
    let openConversation: (PeerID) -> Void

    enum Page { case main, link, showCode, scanCode }

    @ObservedObject private var mesh = BrandMesh.shared
    @State private var page = Page.main
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    private var title: LocalizedStringKey {
        switch page {
        case .main: return "brand.antenna.title"
        case .link: return "brand.antenna.link_title"
        case .showCode: return "brand.antenna.show_code"
        case .scanCode: return "brand.antenna.scan_code"
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                switch page {
                case .main:
                    if mesh.antenna.rememberedAntenna == nil {
                        BrandAntennaIntro { page = .link }
                    } else {
                        BrandAntennaLinked(onShowCode: { page = .showCode }, onScanCode: { page = .scanCode })
                    }
                case .link:
                    BrandAntennaLink { page = .main }
                case .showCode:
                    BrandAntennaShowCode()
                case .scanCode:
                    BrandAntennaScanCode(open: openConversation)
                }
            }
            .padding(.bottom, 24)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(
                title: title,
                onClose: page == .main ? onClose : nil,
                onBack: page != .main ? { page = .main } : pushed ? { dismiss() } : nil
            )
        }
        .background(BrandSettingsStyle.page(colorScheme).ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .tint(BrandColor.accent)
    }
}

// MARK: - First time

private struct BrandAntennaIntro: View {
    let onFind: () -> Void
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            BrandAntennaDrawing()
                .frame(maxWidth: .infinity)
                .frame(height: 170)
                .background(RoundedRectangle(cornerRadius: 16).fill(BrandColor.pale))
                .accessibilityElement()
                .accessibilityLabel(Text("brand.antenna.drawing", tableName: "Brand"))
            Text("brand.antenna.intro_title", tableName: "Brand")
                .font(.brand(size: 24, weight: .heavy))
                .foregroundColor(BrandColor.title)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            Text("brand.antenna.intro_body", tableName: "Brand")
                .font(.brand(size: 16))
                .foregroundColor(BrandSettingsStyle.text(colorScheme))
                .fixedSize(horizontal: false, vertical: true)
            VStack(spacing: 0) {
                rangeRow("brand.antenna.range_bluetooth", "brand.antenna.range_bluetooth_value", strong: false)
                BrandSettingsDivider()
                rangeRow("brand.antenna.range_antenna", "brand.antenna.range_antenna_value", strong: true)
            }
            .background(RoundedRectangle(cornerRadius: 16).fill(BrandSettingsStyle.card(colorScheme)))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(BrandSettingsStyle.line, lineWidth: 1))
            BrandAntennaButton(title: "brand.antenna.find", filled: true, action: onFind)
                .padding(.top, 8)
            Link(destination: BrandAntennaRules.guideURL) {
                Text("brand.antenna.which", tableName: "Brand")
                    .font(.brand(size: 15, weight: .bold))
                    .underline()
                    .foregroundColor(BrandColor.accent)
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 16)
    }

    private func rangeRow(_ label: LocalizedStringKey, _ value: LocalizedStringKey, strong: Bool) -> some View {
        HStack {
            Text(label, tableName: "Brand")
                .font(.brand(size: 15, weight: .bold))
                .foregroundColor(BrandSettingsStyle.text(colorScheme))
            Spacer()
            Text(value, tableName: "Brand")
                .font(.brand(size: 15, weight: strong ? .bold : .regular))
                .foregroundColor(strong ? BrandColor.rust : BrandSettingsStyle.muted)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .accessibilityElement(children: .combine)
    }
}

// MARK: - Link an antenna

/// Antennas seen while the link page is open, strongest first.
@MainActor
final class BrandAntennaScanner: ObservableObject {
    struct Found: Identifiable, Equatable {
        let id: UUID
        let name: String
        let rssi: Int
    }

    @Published private(set) var found: [Found] = []

    func start() {
        let antenna = BrandMesh.shared.antenna
        antenna.onDiscover = { [weak self] id, name, rssi in
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.seen(Found(id: id, name: BrandAntennaRules.displayName(name, identifier: id), rssi: rssi)) }
            }
        }
        antenna.start()
        antenna.startScanning()
    }

    func stop() {
        BrandMesh.shared.antenna.stopScanning()
        BrandMesh.shared.antenna.onDiscover = nil
    }

    private func seen(_ antenna: Found) {
        found.removeAll { $0.id == antenna.id }
        found.append(antenna)
        found.sort { $0.rssi > $1.rssi }
    }
}

private struct BrandAntennaLink: View {
    let onLinked: () -> Void
    @ObservedObject private var mesh = BrandMesh.shared
    @StateObject private var scanner = BrandAntennaScanner()
    @State private var linking: UUID?
    @State private var failed = false
    @Environment(\.colorScheme) private var colorScheme
    private static let linkTimeout: TimeInterval = 60

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("brand.antenna.link_intro", tableName: "Brand")
                .font(.brand(size: 16))
                .foregroundColor(BrandSettingsStyle.text(colorScheme))
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 20)
                .padding(.top, 16)

            if let blocker = BrandAntennaRules.blocker(mesh.bluetoothState) {
                BrandAntennaBlocked(state: blocker)
            } else {
                BrandSettingsSection("brand.antenna.found") {
                    ForEach(scanner.found) { antenna in
                        foundRow(antenna)
                        BrandSettingsDivider()
                    }
                    Text(linking == nil ? "brand.antenna.searching" : "brand.antenna.linking", tableName: "Brand")
                        .font(.brand(size: 14))
                        .foregroundColor(BrandSettingsStyle.muted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(14)
                    if failed {
                        BrandSettingsNote("brand.antenna.link_failed", color: BrandSettingsStyle.danger)
                            .padding([.horizontal, .bottom], 14)
                    }
                }
            }

            BrandSettingsSection("brand.antenna.next") {
                VStack(alignment: .leading, spacing: 10) {
                    Text("brand.antenna.code_title", tableName: "Brand")
                        .font(.brand(size: 17, weight: .heavy))
                        .foregroundColor(BrandSettingsStyle.text(colorScheme))
                    BrandSettingsNote("brand.antenna.code_body")
                    // An example of the code the antenna shows, as drawn in the mockup.
                    HStack(spacing: 8) {
                        ForEach(Array("482915"), id: \.self) { digit in
                            Text(String(digit))
                                .font(.brand(size: 20, weight: .bold))
                                .foregroundColor(BrandSettingsStyle.text(colorScheme))
                                .frame(width: 36, height: 44)
                                .background(RoundedRectangle(cornerRadius: 8).fill(BrandSettingsStyle.field(colorScheme)))
                        }
                    }
                    .accessibilityHidden(true)
                }
                .padding(14)
            }

            Text("brand.antenna.missing", tableName: "Brand")
                .font(.brand(size: 14))
                .foregroundColor(BrandSettingsStyle.muted)
                .padding(.horizontal, 20)
                .padding(.top, 16)
            Link(destination: BrandAntennaRules.guideURL) {
                Text("brand.antenna.guide", tableName: "Brand")
                    .font(.brand(size: 14, weight: .bold))
                    .underline()
                    .foregroundColor(BrandColor.accent)
                    .frame(minHeight: 44)
            }
            .padding(.horizontal, 20)
        }
        .onAppear { scanner.start() }
        .onDisappear { scanner.stop() }
        .onChange(of: mesh.radioState) { state in
            if linking != nil, state == "online" { onLinked() }
        }
    }

    private func foundRow(_ antenna: BrandAntennaScanner.Found) -> some View {
        let near = BrandAntennaRules.proximity(rssi: antenna.rssi) == .near
        return HStack(spacing: 12) {
            BrandAntennaBadge(near: near)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: antenna.name)
                    .font(.brand(size: 16, weight: .heavy))
                    .foregroundColor(BrandSettingsStyle.text(colorScheme))
                    .lineLimit(1)
                Text(near ? "brand.antenna.near" : "brand.antenna.far", tableName: "Brand")
                    .font(.brand(size: 13))
                    .foregroundColor(BrandSettingsStyle.muted)
            }
            Spacer()
            BrandAntennaSmallButton(title: "brand.antenna.link", filled: near) { link(antenna) }
                .disabled(linking != nil)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }

    private func link(_ antenna: BrandAntennaScanner.Found) {
        failed = false
        linking = antenna.id
        scanner.stop()
        mesh.link(antenna.id, name: antenna.name)
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.linkTimeout) {
            guard linking == antenna.id, mesh.radioState != "online" else { return }
            linking = nil
            failed = true
            mesh.forgetAntenna()
            scanner.start()
        }
    }
}

/// Bluetooth is missing, refused or off: the diagnostic strings of the home card.
private struct BrandAntennaBlocked: View {
    let state: BrandRadioState

    var body: some View {
        BrandSettingsSection("brand.antenna.found") {
            VStack(alignment: .leading, spacing: 8) {
                Text(LocalizedStringKey(state.titleKey), tableName: "Brand")
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandSettingsStyle.danger)
                BrandSettingsNote(LocalizedStringKey(state.helpKey))
                if state != .unavailable {
                    BrandAntennaSmallButton(title: "brand.diagnostic.settings", filled: false) {
                        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
        }
    }
}

// MARK: - My antenna

private struct BrandAntennaLinked: View {
    let onShowCode: () -> Void
    let onScanCode: () -> Void
    @ObservedObject private var mesh = BrandMesh.shared
    @State private var confirmForget = false
    @State private var now = Date()
    @Environment(\.colorScheme) private var colorScheme
    private let clock = Timer.publish(every: 5, on: .main, in: .common).autoconnect()

    private var state: BrandAntennaRules.LinkState {
        if case .failed = mesh.status { return .outOfRange }
        return BrandAntennaRules.linkState(radio: mesh.radioState, bluetooth: mesh.bluetoothState,
                                           searching: now.timeIntervalSince(mesh.searchingSince))
    }

    private var preparing: Bool {
        switch mesh.status {
        case .running: return false
        default: return true
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            BrandSettingsSection("brand.antenna.mine") {
                HStack(spacing: 12) {
                    BrandAntennaBadge(near: true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: BrandAntennaRules.displayName(mesh.antenna.rememberedName,
                                                                     identifier: mesh.antenna.rememberedAntenna ?? UUID()))
                            .font(.brand(size: 17, weight: .heavy))
                            .foregroundColor(BrandSettingsStyle.text(colorScheme))
                            .lineLimit(1)
                        HStack(spacing: 6) {
                            Circle().fill(stateColor).frame(width: 9, height: 9)
                            stateText
                                .font(.brand(size: 13, weight: .bold))
                                .foregroundColor(stateColor)
                        }
                        .accessibilityElement(children: .combine)
                    }
                    Spacer()
                    // Only when the radio reports its battery; many boards have no gauge.
                    if let battery = mesh.radioStats.battery {
                        Text(String.localizedStringWithFormat(String(localized: "brand.antenna.battery", table: "Brand"), battery))
                            .font(.brand(size: 15))
                            .foregroundColor(BrandSettingsStyle.muted)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                BrandSettingsDivider()
                VStack(alignment: .leading, spacing: 2) {
                    Text("brand.antenna.radio", tableName: "Brand")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandSettingsStyle.text(colorScheme))
                    BrandSettingsNote("brand.antenna.radio_body")
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                if let airtime = mesh.radioStats.airtime {
                    BrandSettingsDivider()
                    airtimeGauge(airtime)
                }
                if case .failed = mesh.status {
                    BrandSettingsDivider()
                    BrandSettingsNote("brand.antenna.restart", color: BrandSettingsStyle.danger)
                        .padding(14)
                }
            }

            BrandSettingsSection("brand.antenna.address") {
                VStack(alignment: .leading, spacing: 10) {
                    Text(preparing ? "brand.antenna.address_preparing" : "brand.antenna.address_ready", tableName: "Brand")
                        .font(.brand(size: 16, weight: .heavy))
                        .foregroundColor(BrandSettingsStyle.text(colorScheme))
                    BrandSettingsNote(preparing ? "brand.antenna.address_preparing_body" : "brand.antenna.address_ready_body")
                    if preparing { BrandIndeterminateBar() }
                    HStack(spacing: 10) {
                        BrandAntennaButton(title: "brand.antenna.show_code", filled: true, action: onShowCode)
                        BrandAntennaButton(title: "brand.antenna.scan_code", filled: false, action: onScanCode)
                    }
                    .disabled(preparing)
                    .opacity(preparing ? 0.45 : 1)
                }
                .padding(14)
            }

            Button { confirmForget = true } label: {
                Text("brand.antenna.forget", tableName: "Brand")
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandSettingsStyle.danger)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(BrandSettingsStyle.danger, lineWidth: 1.5))
            }
            .padding(.horizontal, 16)
            .padding(.top, 22)
            BrandSettingsNote("brand.antenna.forget_note")
                .padding(.horizontal, 20)
                .padding(.top, 8)
        }
        .onReceive(clock) { now = $0 }
        .alert(Text("brand.antenna.forget_title", tableName: "Brand"), isPresented: $confirmForget) {
            Button(role: .destructive) { mesh.forgetAntenna() } label: {
                Text("brand.antenna.forget_confirm", tableName: "Brand")
            }
            Button(role: .cancel) {} label: { Text("brand.menu.cancel", tableName: "Brand") }
        } message: {
            Text("brand.antenna.forget_note", tableName: "Brand")
        }
    }

    /// Airtime used over the long window, against the legal limit that fills the gauge.
    private func airtimeGauge(_ airtime: Double) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Text("brand.antenna.airtime", tableName: "Brand")
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandSettingsStyle.text(colorScheme))
                Spacer()
                Text(String.localizedStringWithFormat(String(localized: "brand.antenna.airtime_value", table: "Brand"),
                                                      BrandAntennaRules.airtimePercent(airtime),
                                                      BrandAntennaRules.airtimePercent(BrandAntennaRules.airtimeLimit)))
                    .font(.brand(size: 14))
                    .foregroundColor(BrandSettingsStyle.muted)
            }
            .accessibilityElement(children: .combine)
            // The text above says the same thing, so the gauge stays out of VoiceOver.
            GeometryReader { geometry in
                ZStack(alignment: .leading) {
                    Capsule().fill(BrandSettingsStyle.field(colorScheme))
                    Capsule().fill(BrandColor.accent)
                        .frame(width: geometry.size.width * BrandAntennaRules.airtimeFraction(airtime))
                }
            }
            .frame(height: 8)
            .accessibilityHidden(true)
        }
        .padding(.horizontal, 14)
        .padding(.top, 12)
        .padding(.bottom, 14)
    }

    private var stateColor: Color {
        switch state {
        case .linked: return BrandColor.accent
        case .searching: return BrandColor.rust
        case .outOfRange, .bluetoothUnavailable: return BrandColor.danger
        }
    }

    private var stateText: Text {
        switch state {
        case .linked: return Text("brand.antenna.state_linked", tableName: "Brand")
        case .searching: return Text("brand.antenna.state_searching", tableName: "Brand")
        case .outOfRange: return Text("brand.antenna.state_out", tableName: "Brand")
        case .bluetoothUnavailable:
            return Text(LocalizedStringKey((BrandAntennaRules.blocker(mesh.bluetoothState) ?? .off).titleKey), tableName: "Brand")
        }
    }
}

/// Moves for as long as the address is being prepared; its duration is unknown.
private struct BrandIndeterminateBar: View {
    @State private var phase: CGFloat = -0.4

    var body: some View {
        GeometryReader { geometry in
            Capsule().fill(BrandColor.line)
                .overlay(alignment: .leading) {
                    Capsule().fill(BrandColor.accent)
                        .frame(width: geometry.size.width * 0.35)
                        .offset(x: geometry.size.width * phase)
                }
                .clipShape(Capsule())
        }
        .frame(height: 6)
        .accessibilityHidden(true)
        .onAppear {
            withAnimation(.linear(duration: 1.4).repeatForever(autoreverses: false)) { phase = 1 }
        }
    }
}

// MARK: - My code, scan a code

private struct BrandAntennaShowCode: View {
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(spacing: 16) {
            BrandSettingsNote("brand.antenna.show_code_body")
                .frame(maxWidth: .infinity, alignment: .leading)
            if let own = BrandMesh.ownAddress {
                QRCodeImage(data: BrandLXMFAddressCodec.qr(own), size: 260)
                    .padding(16)
                    .background(RoundedRectangle(cornerRadius: 16).fill(Color.white))
                    .accessibilityLabel(Text("brand.antenna.address", tableName: "Brand"))
                Text("brand.antenna.address", tableName: "Brand")
                    .font(.brand(size: 13, weight: .bold))
                    .textCase(.uppercase)
                    .foregroundColor(BrandSettingsStyle.muted)
                Text(verbatim: own.hex)
                    .font(.system(size: 13, design: .monospaced))
                    .foregroundColor(BrandSettingsStyle.text(colorScheme))
                    .textSelection(.enabled)
            }
        }
        .padding(16)
    }
}

private struct BrandAntennaScanCode: View {
    let open: (PeerID) -> Void
    @State private var camera = AVCaptureDevice.authorizationStatus(for: .video)
    @State private var invalid = false
    /// The Bluetooth contact a scanned address already belongs to.
    @State private var linkedName: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            BrandSettingsNote("brand.antenna.scan_code_body")
            switch camera {
            case .authorized:
                CameraScannerView(isActive: true, onCode: scanned)
                    .frame(height: 320)
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                    .accessibilityLabel(Text("brand.antenna.scan_code", tableName: "Brand"))
            case .notDetermined:
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 320)
                    .onAppear {
                        AVCaptureDevice.requestAccess(for: .video) { _ in
                            DispatchQueue.main.async { camera = AVCaptureDevice.authorizationStatus(for: .video) }
                        }
                    }
            default:
                BrandSettingsNote("brand.antenna.camera", color: BrandSettingsStyle.danger)
                BrandAntennaButton(title: "brand.diagnostic.settings", filled: true) {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }
            }
            if invalid {
                BrandSettingsNote("brand.antenna.scan_invalid", color: BrandSettingsStyle.danger)
            }
            if let linkedName {
                BrandSettingsNote(verbatim: String(format: String(localized: "brand.lxmf.address_linked", table: "Brand"),
                                                   linkedName),
                                  color: BrandSettingsStyle.rust)
            }
        }
        .padding(16)
    }

    private func scanned(_ code: String) {
        guard let address = BrandLXMFAddressCodec.parseQr(code),
              let opened = try? BrandMesh.shared.openScanned(address) else {
            invalid = true
            return
        }
        invalid = false
        linkedName = nil
        switch opened {
        case .conversation(let peerID): open(peerID)
        case .linked(let name): linkedName = name
        }
    }
}

// MARK: - Shared pieces

/// Antenna glyph on a round badge: apricot when the antenna is close, pale otherwise.
struct BrandAntennaBadge: View {
    let near: Bool

    var body: some View {
        Image(systemName: "antenna.radiowaves.left.and.right")
            .font(.system(size: 15, weight: .bold))
            .foregroundColor(BrandColor.ink)
            .frame(width: 38, height: 38)
            .background(Circle().fill(near ? BrandColor.apricot : BrandColor.field))
            .accessibilityHidden(true)
    }
}

struct BrandAntennaButton: View {
    let title: LocalizedStringKey
    let filled: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title, tableName: "Brand")
                .font(.brand(size: 16, weight: .bold))
                .foregroundColor(filled ? BrandColor.ivory : BrandColor.accent)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity, minHeight: 48)
                .background(RoundedRectangle(cornerRadius: 12).fill(filled ? BrandColor.forest : Color.clear))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(BrandColor.accent, lineWidth: filled ? 0 : 1.5))
        }
        .buttonStyle(.plain)
    }
}

private struct BrandAntennaSmallButton: View {
    let title: LocalizedStringKey
    let filled: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title, tableName: "Brand")
                .font(.brand(size: 14, weight: .bold))
                .foregroundColor(filled ? BrandColor.ivory : BrandColor.accent)
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
                .background(RoundedRectangle(cornerRadius: 10).fill(filled ? BrandColor.forest : Color.clear))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(BrandColor.accent, lineWidth: filled ? 0 : 1.5))
        }
        .buttonStyle(.plain)
    }
}

/// A phone linked to an antenna that transmits far away (first-time drawing).
private struct BrandAntennaDrawing: View {
    var body: some View {
        HStack(spacing: 10) {
            RoundedRectangle(cornerRadius: 10)
                .fill(BrandColor.forest)
                .frame(width: 46, height: 80)
                .overlay(RoundedRectangle(cornerRadius: 4).fill(BrandColor.ivory).padding(7))
            Text(verbatim: "····")
                .font(.system(size: 22, weight: .heavy))
                .foregroundColor(BrandColor.forest)
            ZStack(alignment: .top) {
                Rectangle().fill(BrandColor.forest).frame(width: 4, height: 40).offset(y: -34)
                Circle().fill(BrandColor.forest).frame(width: 10, height: 10).offset(y: -40)
                RoundedRectangle(cornerRadius: 6)
                    .fill(BrandColor.apricot)
                    .frame(width: 66, height: 60)
                    .overlay(RoundedRectangle(cornerRadius: 3).fill(BrandColor.ink).frame(width: 34, height: 16))
            }
            .padding(.top, 34)
            ZStack {
                ForEach(0..<3) { index in
                    Circle()
                        .trim(from: 0.38, to: 0.62)
                        .stroke(BrandColor.forest, style: StrokeStyle(lineWidth: 4, lineCap: .round))
                        .rotationEffect(.degrees(180))
                        .frame(width: CGFloat(30 + index * 26), height: CGFloat(30 + index * 26))
                }
            }
            .frame(width: 70)
        }
    }
}

/// The small line under one of my private messages that says which way it went: Bluetooth,
/// the antenna, or still on its way by antenna. Nothing while the route is unknown.
/// Called from upstream's TextMessageView (patch 0032).
struct BrandDeliveryRoute: View {
    let messageID: String
    let status: DeliveryStatus
    @ObservedObject private var routes = BrandRoutes.shared

    var body: some View {
        if let label = BrandRouteRules.label(delivered: BrandRouteRules.acknowledged(status), record: routes.records[messageID]) {
            let antenna = label == .deliveredAntenna
            HStack(spacing: 4) {
                if antenna {
                    Image(systemName: "antenna.radiowaves.left.and.right")
                        .font(.system(size: 11, weight: .bold))
                        .accessibilityHidden(true)
                }
                Text(LocalizedStringKey(label.key), tableName: "Brand")
                    .font(.brand(size: 12, weight: antenna ? .bold : .regular))
                    .lineLimit(1)
            }
            // Apricot is never text on a light background: rust there, apricot on graphite.
            .foregroundColor(antenna ? BrandColor.rust : BrandColor.muted)
            .frame(maxWidth: .infinity, alignment: .trailing)
            .padding(.top, 2)
        }
    }
}
