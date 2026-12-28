import AVFoundation
import BitFoundation
import CoreBluetooth
#if os(iOS)
import SafariServices
#endif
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
        .background(BrandColor.page.ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .tint(BrandColor.accent)
    }
}

// MARK: - First time

private struct BrandAntennaIntro: View {
    let onFind: () -> Void
    @ObservedObject private var relayMesh = BrandMesh.shared
    @ObservedObject private var relay = BrandRelay.shared
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            status
            if let nearby = relay.nearby, relayMesh.canRetryRelay {
                Button { relay.retryManually(nearby.peerID) } label: {
                    Text("brand.antenna.retry_relay", tableName: "Brand")
                }
            }
            ownAntenna
            map
        }
        .padding(.horizontal, 16)
        .padding(.top, 16)
    }

    /// Whether a nearby Meshmo lends us its antenna (BrandRelay).
    private var status: some View {
        let nearby = relay.nearby
        return HStack(spacing: 12) {
            BrandRoomDisc(
                paper: .apricot,
                systemName: nearby == nil ? "antenna.radiowaves.left.and.right.slash" : "antenna.radiowaves.left.and.right",
                size: 46,
                dimmed: nearby == nil
            )
            VStack(alignment: .leading, spacing: 3) {
                Text(nearby == nil ? "brand.antenna.none_title" : "brand.antenna.nearby_title", tableName: "Brand")
                    .font(.brand(size: 17, weight: .heavy))
                    .foregroundColor(BrandColor.text)
                Group {
                    if let nearby {
                        Text(verbatim: String.brandFormat("brand.antenna.nearby_body", BrandRelayText.distance(nearby)))
                    } else {
                        Text("brand.antenna.none_body", tableName: "Brand")
                    }
                }
                .font(.brand(size: 14))
                .foregroundColor(BrandSettingsStyle.muted)
            }
            .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 4)
        .accessibilityElement(children: .combine)
    }

    private var ownAntenna: some View {
        VStack(alignment: .leading, spacing: 0) {
            Image(colorScheme == .dark ? "passmot_antenne_kit_dark" : "passmot_antenne_kit")
                .resizable()
                .scaledToFit()
                .frame(maxWidth: 280)
                .padding(.vertical, 10)
                .frame(maxWidth: .infinity)
                .background(RoundedRectangle(cornerRadius: 12).fill(colorScheme == .dark ? BrandColor.field : BrandColor.pale))
                .accessibilityHidden(true)
            Text("brand.antenna.own_title", tableName: "Brand")
                .font(.brand(size: 22, weight: .heavy))
                .foregroundColor(BrandColor.title)
                .padding(.top, 14)
                .accessibilityAddTraits(.isHeader)
            Text("brand.antenna.own_body", tableName: "Brand")
                .font(.brand(size: 15))
                .foregroundColor(BrandSettingsStyle.muted)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.top, 4)
            BrandAntennaGuideLink(url: BrandAntennaRules.orderURL) {
                Text("brand.antenna.order", tableName: "Brand")
                    .font(.brand(size: 17, weight: .bold))
                    .foregroundColor(BrandColor.ivory)
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .background(RoundedRectangle(cornerRadius: 14).fill(BrandColor.forest))
                    .contentShape(Rectangle())
            }
            .padding(.top, 16)
            Button(action: onFind) {
                Text("brand.antenna.have_one", tableName: "Brand")
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandColor.accent)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.top, 4)
        }
        .padding([.horizontal, .top], 14)
        .padding(.bottom, 6)
        .background(RoundedRectangle(cornerRadius: 18).fill(BrandColor.card))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(BrandSettingsStyle.line, lineWidth: 1))
    }

    /// The community map. The picture is a drawing: its dots are not real antennas.
    private var map: some View {
        BrandAntennaGuideLink(url: BrandAntennaRules.mapURL) {
            VStack(spacing: 0) {
                Color.clear
                    .frame(height: 96)
                    .overlay(
                        Image(colorScheme == .dark ? "passmot_antenne_carte_dark" : "passmot_antenne_carte")
                            .resizable()
                            .scaledToFill()
                    )
                    .clipped()
                    .accessibilityHidden(true)
                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("brand.antenna.map", tableName: "Brand")
                            .font(.brand(size: 16, weight: .bold))
                            .foregroundColor(BrandColor.accent)
                        Text("brand.antenna.map_body", tableName: "Brand")
                            .font(.brand(size: 14))
                            .foregroundColor(BrandSettingsStyle.muted)
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "chevron.right")
                        .font(.brand(size: 13, weight: .bold))
                        .foregroundColor(BrandSettingsStyle.muted)
                        .accessibilityHidden(true)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
            }
            .background(BrandColor.card)
            .clipShape(RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).stroke(BrandSettingsStyle.line, lineWidth: 1))
            .contentShape(Rectangle())
        }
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
        antenna.start()
        antenna.startScanning { [weak self] id, name, rssi in
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.seen(id: id, name: name, rssi: rssi) }
            }
        }
    }

    func stop() {
        BrandMesh.shared.antenna.stopScanning()
    }

    private func seen(id: UUID, name: String?, rssi: Int) {
        found.removeAll { $0.id == id }
        guard !BrandAntennaRules.isOtherDevice(name: name) else { return }
        found.append(Found(id: id, name: BrandAntennaRules.displayName(name, identifier: id), rssi: rssi))
        found.sort { $0.rssi > $1.rssi }
    }
}

private struct BrandAntennaLink: View {
    let onLinked: () -> Void
    @ObservedObject private var mesh = BrandMesh.shared
    @StateObject private var scanner = BrandAntennaScanner()
    @State private var linking: UUID?
    @State private var failed = false
    private static let linkTimeout: TimeInterval = 60

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("brand.antenna.link_intro", tableName: "Brand")
                .font(.brand(size: 16))
                .foregroundColor(BrandColor.text)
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
                        .foregroundColor(BrandColor.text)
                    BrandSettingsNote("brand.antenna.code_body")
                    // An example of the code the antenna shows, as drawn in the mockup.
                    HStack(spacing: 8) {
                        ForEach(Array("482915"), id: \.self) { digit in
                            Text(String(digit))
                                .font(.brand(size: 20, weight: .bold))
                                .foregroundColor(BrandColor.text)
                                .frame(width: 36, height: 44)
                                .background(RoundedRectangle(cornerRadius: 8).fill(BrandColor.field))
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
            BrandAntennaGuideLink {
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
            guard linking != nil, state == BrandAntennaRules.onlineState else { return }
            linking = nil
            onLinked()
        }
        // Gives up on an antenna that does not come on line. Tied to this page: leaving it,
        // or linking, ends the wait.
        .task(id: linking) {
            guard let antennaID = linking else { return }
            try? await Task.sleep(nanoseconds: UInt64(Self.linkTimeout * 1_000_000_000))
            guard !Task.isCancelled, linking == antennaID, !mesh.isRadioOnline else { return }
            failed = true
            mesh.forgetAntenna()
            scanner.start()
            linking = nil
        }
    }

    private func foundRow(_ antenna: BrandAntennaScanner.Found) -> some View {
        let near = BrandAntennaRules.proximity(rssi: antenna.rssi) == .near
        return HStack(spacing: 12) {
            BrandAntennaBadge(near: near)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: antenna.name)
                    .font(.brand(size: 16, weight: .heavy))
                    .foregroundColor(BrandColor.text)
                    .lineLimit(1)
                Text(near ? "brand.antenna.near" : "brand.antenna.far", tableName: "Brand")
                    .font(.brand(size: 13))
                    .foregroundColor(BrandSettingsStyle.muted)
            }
            Spacer()
            BrandAntennaButton(title: "brand.antenna.link", filled: near, compact: true) { link(antenna) }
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
                    BrandAntennaButton(title: "brand.diagnostic.settings", filled: false, compact: true,
                                       action: (state == .off ? SystemSettings.bluetoothPower : SystemSettings.bluetooth).open)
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
    @ObservedObject private var relay = BrandRelay.shared
    @State private var confirmForget = false
    @State private var now = Date()
    private let clock = Timer.publish(every: 5, on: .main, in: .common).autoconnect()

    private var state: BrandAntennaRules.LinkState {
        if case .failed = mesh.status { return .outOfRange }
        return BrandAntennaRules.linkState(radio: mesh.radioState, bluetooth: mesh.bluetoothState,
                                           searching: now.timeIntervalSince(mesh.searchingSince))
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
                            .foregroundColor(BrandColor.text)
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
                        Text(String.brandFormat("brand.antenna.battery", battery))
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
                        .foregroundColor(BrandColor.text)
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
                    if let nearby = relay.nearby, mesh.canRetryRelay {
                        Button { relay.retryManually(nearby.peerID) } label: {
                            Text("brand.antenna.retry_relay", tableName: "Brand")
                        }.padding(14)
                    } else {
                        BrandSettingsNote("brand.antenna.restart", color: BrandSettingsStyle.danger)
                            .padding(14)
                    }
                }
            }

            BrandSettingsSection("brand.antenna.share_section") {
                BrandSettingsToggle(title: "brand.antenna.share", hint: "brand.antenna.share_hint", isOn: $relay.sharing) {
                    EmptyView()
                }
            }

            if let address = BrandAntennaRules.addressState(mesh.status) {
                let preparing = address == .preparing
                BrandSettingsSection("brand.antenna.address") {
                    VStack(alignment: .leading, spacing: 10) {
                        Text(preparing ? "brand.antenna.address_preparing" : "brand.antenna.address_ready", tableName: "Brand")
                            .font(.brand(size: 16, weight: .heavy))
                            .foregroundColor(BrandColor.text)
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
                    .foregroundColor(BrandColor.text)
                Spacer()
                Text(String.brandFormat("brand.antenna.airtime_value", BrandAntennaRules.airtimePercent(airtime),
                                        BrandAntennaRules.airtimePercent(BrandAntennaRules.airtimeLimit)))
                    .font(.brand(size: 14))
                    .foregroundColor(BrandSettingsStyle.muted)
            }
            .accessibilityElement(children: .combine)
            // The text above says the same thing, so the gauge stays out of VoiceOver.
            GeometryReader { geometry in
                ZStack(alignment: .leading) {
                    Capsule().fill(BrandColor.field)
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
                    .foregroundColor(BrandColor.text)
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
                BrandSettingsNote(verbatim: String.brandFormat("brand.lxmf.address_linked", linkedName),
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

/// Filled or outlined button of the antenna screens: as wide as its container, or, when
/// `compact`, as wide as its title, for the end of a row.
struct BrandAntennaButton: View {
    let title: LocalizedStringKey
    let filled: Bool
    var compact = false
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: compact ? 10 : 12)
        Button(action: action) {
            label
                .background(shape.fill(filled ? BrandColor.forest : Color.clear))
                .overlay(shape.stroke(BrandColor.accent, lineWidth: filled ? 0 : 1.5))
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private var label: some View {
        let text = Text(title, tableName: "Brand").foregroundColor(filled ? BrandColor.ivory : BrandColor.accent)
        if compact {
            text
                .font(.brand(size: 14, weight: .bold))
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
        } else {
            text
                .font(.brand(size: 16, weight: .bold))
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity, minHeight: 48)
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
            // Drawn inside my own bubble: its text color reads on it, rust, apricot or grey do not.
            .foregroundColor(BrandColor.text.opacity(0.85))
            // No flexible width here: it would stretch the bubble of a one-letter message.
            .padding(.top, 2)
        }
    }
}

/// The antenna guide of Meshmo's website, shown over the app: Safari's own bar there closes
/// the page or opens it in the browser.
private struct BrandAntennaGuideLink<Label: View>: View {
    @State private var isShown = false
    var url = BrandAntennaRules.guideURL
    @ViewBuilder let label: () -> Label

    var body: some View {
        #if os(iOS)
        Button(action: { isShown = true }, label: label)
            .buttonStyle(.plain)
            .sheet(isPresented: $isShown) {
                BrandWebPage(url: url).ignoresSafeArea()
            }
        #else
        Link(destination: url, label: label)
        #endif
    }
}

#if os(iOS)
private struct BrandWebPage: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> SFSafariViewController { SFSafariViewController(url: url) }
    func updateUIViewController(_ controller: SFSafariViewController, context: Context) {}
}
#endif
