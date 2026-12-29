import SwiftUI

/// Meshmo's settings, replacing bitchat's Settings/Info sheet. The preferences are bitchat's
/// own (same stores, same calls as `AppInfoView`); only their presentation changes.
struct BrandSettingsView: View {
    var topologyProvider: (@MainActor () -> MeshTopologyDisplayModel)?
    var onPanicWipe: (@MainActor () -> Void)?

    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var locationChannelsModel: LocationChannelsModel
    @ObservedObject private var bridgeService = BridgeService.shared
    @State private var liveVoiceEnabled = PTTSettings.liveVoiceEnabled
    @State private var hideMessagePreviews = NotificationPrivacySettings.hideMessagePreviews
    @AppStorage(BrandReadReceipts.key) private var readReceiptsOn = true
    @AppStorage(BrandPhotoBlur.key) private var blursPhotos = true
    @AppStorage(AppLanguageSettings.overrideKey) private var languageOverride = ""
    @State private var showLanguageRestartNote = false
    @State private var showPanicConfirmation = false
    @StateObject private var blockedPeople = BrandBlockedPeople.live()

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    BrandSettingsSection("brand.settings.me") {
                        BrandNameSetting()
                            .tint(BrandSettingsStyle.rust)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 12)
                    }

                    BrandSettingsSection("brand.settings.appearance") {
                        BrandAppearancePicker()
                            .padding(14)
                        BrandColorPicker()
                            .padding(.horizontal, 14)
                            .padding(.bottom, 16)
                        BrandSettingsDivider()
                        languageRow
                    }

                    BrandSettingsSection("brand.settings.messages") {
                        BrandSettingsToggle(
                            title: "brand.settings.live_voice",
                            hint: "brand.settings.live_voice.hint",
                            isOn: Binding(
                                get: { liveVoiceEnabled },
                                set: { liveVoiceEnabled = $0; PTTSettings.liveVoiceEnabled = $0 }
                            )
                        )
                        BrandSettingsDivider()
                        BrandSettingsToggle(
                            title: "brand.settings.blur_photos",
                            hint: "brand.settings.blur_photos.hint",
                            isOn: $blursPhotos
                        )
                        BrandSettingsDivider()
                        BrandSettingsToggle(
                            title: "brand.settings.hide_previews",
                            hint: "brand.settings.hide_previews.hint",
                            isOn: Binding(
                                get: { hideMessagePreviews },
                                set: { hideMessagePreviews = $0; NotificationPrivacySettings.hideMessagePreviews = $0 }
                            )
                        )
                        BrandSettingsDivider()
                        BrandSettingsToggle(
                            title: "brand.settings.read_receipts",
                            hint: "brand.settings.read_receipts.hint",
                            isOn: $readReceiptsOn
                        )
                        BrandSettingsDivider()
                        NavigationLink {
                            BrandBlockedPeopleView(people: blockedPeople)
                        } label: {
                            BrandSettingsLink(title: "brand.blocked.title", hint: "brand.blocked.settings_hint",
                                              value: "\(blockedPeople.entries.count)")
                        }
                        .buttonStyle(.plain)
                        .onAppear { blockedPeople.reload() }
                    }

                    BrandSettingsSection("brand.settings.network") {
                        NavigationLink {
                            BrandAntennaView(pushed: true) { peerID in
                                BrandMesh.shared.pendingConversation = peerID
                                dismiss()
                            }
                        } label: {
                            BrandSettingsLink(title: "brand.antenna.title", hint: "brand.antenna.settings_hint")
                        }
                        .buttonStyle(.plain)
                        BrandSettingsDivider()
                        BrandSettingsToggle(
                            title: "brand.settings.tor",
                            hint: "brand.settings.tor.hint",
                            isOn: Binding(
                                get: { locationChannelsModel.userTorEnabled },
                                set: { locationChannelsModel.setUserTorEnabled($0) }
                            )
                        ) {
                            if !locationChannelsModel.userTorEnabled {
                                BrandSettingsNote("brand.settings.tor.off", color: BrandSettingsStyle.danger)
                            }
                        }
                        BrandSettingsDivider()
                        BrandSettingsToggle(
                            title: "brand.settings.bridge",
                            hint: "brand.settings.bridge.hint",
                            isOn: Binding(
                                get: { bridgeService.isEnabled },
                                set: { bridgeService.setEnabled($0) }
                            )
                        ) {
                            if bridgeService.isEnabled {
                                if let cell = bridgeService.activeCell {
                                    BrandSettingsNote(verbatim: String.brandFormat("brand.settings.bridge.cell", cell))
                                } else {
                                    BrandSettingsNote("brand.settings.bridge.no_cell")
                                }
                            }
                        }
                        BrandSettingsDivider()
                        NavigationLink {
                            BrandAdvancedSettingsView(topologyProvider: topologyProvider)
                                .environmentObject(locationChannelsModel)
                        } label: {
                            BrandSettingsLink(title: "brand.settings.advanced", hint: "brand.settings.advanced.hint")
                        }
                        .buttonStyle(.plain)
                    }

                    BrandSettingsSection("brand.settings.help.section") {
                        Link(destination: BrandSite.url(BrandSite.helpPath)) {
                            BrandSettingsLink(title: "brand.settings.help", hint: "brand.settings.help.hint")
                        }
                        .buttonStyle(.plain)
                        BrandSettingsDivider()
                        Link(destination: BrandSite.contactURL) {
                            BrandSettingsLink(title: "brand.settings.contact", hint: "brand.settings.contact.hint")
                        }
                        .buttonStyle(.plain)
                        BrandSettingsDivider()
                        Link(destination: BrandSite.url(BrandSite.termsPath)) {
                            BrandSettingsLink(title: "brand.settings.terms", hint: "brand.settings.terms.hint")
                        }
                        .buttonStyle(.plain)
                    }

                    if let onPanicWipe {
                        wipe(onPanicWipe)
                    }

                    Text(verbatim: versionLine)
                        .font(.brand(size: 12))
                        .foregroundColor(BrandSettingsStyle.faint)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 20)
                }
            }
            .safeAreaInset(edge: .top, spacing: 0) {
                BrandSettingsBand(title: "brand.settings.title", onClose: { dismiss() })
            }
            .background(BrandColor.page.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
        }
        .tint(BrandColor.accent)
    }

    // MARK: - Rows

    private var languageRow: some View {
        VStack(alignment: .leading, spacing: 6) {
            Menu {
                Button { selectLanguage(nil) } label: {
                    checked(String(localized: "brand.settings.language.system", table: "Brand"), languageOverride.isEmpty)
                }
                Divider()
                ForEach(AppLanguageSettings.availableLanguages, id: \.self) { code in
                    Button { selectLanguage(code) } label: {
                        checked(AppLanguageSettings.endonym(for: code), languageOverride == code)
                    }
                }
            } label: {
                HStack {
                    Text("brand.settings.language", tableName: "Brand")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.text)
                    Spacer()
                    Group {
                        if languageOverride.isEmpty {
                            Text("brand.settings.language.system", tableName: "Brand")
                        } else {
                            Text(verbatim: AppLanguageSettings.endonym(for: languageOverride))
                        }
                    }
                    .font(.brand(size: 15))
                    .foregroundColor(BrandSettingsStyle.muted)
                    Image(systemName: "chevron.up.chevron.down")
                        .font(.brand(size: 11, weight: .semibold))
                        .foregroundColor(BrandSettingsStyle.muted)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if showLanguageRestartNote {
                BrandSettingsNote("brand.settings.language.restart")
            }
        }
        .padding(14)
    }

    private func checked(_ title: String, _ isSelected: Bool) -> some View {
        HStack {
            Text(verbatim: title)
            if isSelected { Image(systemName: "checkmark") }
        }
    }

    private func selectLanguage(_ code: String?) {
        let previous = languageOverride
        AppLanguageSettings.setOverride(code)
        languageOverride = code ?? ""
        if languageOverride != previous { showLanguageRestartNote = true }
    }

    private func wipe(_ action: @escaping @MainActor () -> Void) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Button { showPanicConfirmation = true } label: {
                Text("brand.menu.wipe", tableName: "Brand")
                    .font(.brand(size: 15, weight: .heavy))
                    .foregroundColor(BrandSettingsStyle.danger)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 13)
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(BrandSettingsStyle.danger, lineWidth: 1.5))
            }
            .buttonStyle(.plain)
            .confirmationDialog(
                Text("brand.settings.wipe.confirm", tableName: "Brand"),
                isPresented: $showPanicConfirmation,
                titleVisibility: .visible
            ) {
                Button(String(localized: "brand.settings.wipe.action", table: "Brand"), role: .destructive) { action() }
                Button(String(localized: "brand.menu.cancel", table: "Brand"), role: .cancel) {}
            }
            BrandSettingsNote("brand.settings.wipe.note")
                .padding(.horizontal, 4)
        }
        .padding(.horizontal, 16)
        .padding(.top, 24)
    }

    private var versionLine: String {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        return String.brandFormat("brand.settings.version", version)
    }
}

/// The technical settings bitchat shows up front: relays, location notes, location access, the mesh map.
struct BrandAdvancedSettingsView: View {
    var topologyProvider: (@MainActor () -> MeshTopologyDisplayModel)?

    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var locationChannelsModel: LocationChannelsModel
    @State private var locationNotesEnabled = LocationNotesSettings.enabled
    @State private var customRelays = NostrRelaySettings.customRelays()
    @State private var relayInput = ""
    @State private var relayError: String?
    @State private var showTopology = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                BrandSettingsSection("brand.settings.relays") {
                    relays
                }

                BrandSettingsSection("brand.settings.location") {
                    BrandSettingsToggle(
                        title: "brand.settings.notes",
                        hint: "brand.settings.notes.hint",
                        isOn: Binding(
                            get: { locationNotesEnabled },
                            set: { newValue in
                                locationNotesEnabled = newValue
                                LocationNotesSettings.enabled = newValue
                                if newValue { LocationChannelManager.shared.enableLocationChannels() }
                            }
                        )
                    )
                    BrandSettingsDivider()
                    locationAccess
                }

                if topologyProvider != nil {
                    BrandSettingsSection("brand.settings.diagnostics") {
                        Button { showTopology = true } label: {
                            BrandSettingsLink(title: "brand.settings.map", hint: "brand.settings.map.hint")
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.bottom, 32)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(title: "brand.settings.advanced", onBack: { dismiss() })
        }
        .background(BrandColor.page.ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .sheet(isPresented: $showTopology) {
            if let topologyProvider {
                MeshTopologyView(provider: topologyProvider)
            }
        }
        // A panic wipe clears the relay list from outside this view.
        .onReceive(NotificationCenter.default.publisher(for: NostrRelaySettings.didChangeNotification)) { _ in
            customRelays = NostrRelaySettings.customRelays()
        }
    }

    private var relays: some View {
        VStack(alignment: .leading, spacing: 10) {
            BrandSettingsNote("brand.settings.relays.hint")
            ForEach(NostrRelayManager.builtInRelayURLs.sorted(), id: \.self) { relay in
                HStack(spacing: 6) {
                    relayText(relay, color: BrandSettingsStyle.muted)
                    Spacer(minLength: 4)
                    Text("brand.settings.relays.built_in", tableName: "Brand")
                        .font(.brand(size: 12))
                        .foregroundColor(BrandSettingsStyle.faint)
                }
            }
            ForEach(customRelays, id: \.self) { relay in
                HStack(spacing: 6) {
                    relayText(relay, color: BrandColor.text)
                    Spacer(minLength: 4)
                    Button {
                        NostrRelaySettings.remove(relay)
                        customRelays = NostrRelaySettings.customRelays()
                    } label: {
                        Image(systemName: "minus.circle.fill")
                            .foregroundColor(BrandSettingsStyle.danger)
                            .frame(minWidth: 44, minHeight: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("brand.settings.relays.remove", tableName: "Brand"))
                }
            }
            if customRelays.count < NostrRelaySettings.maxCustomRelays {
                HStack(spacing: 8) {
                    TextField("wss://relay.example.com", text: $relayInput)
                        .font(.brand(size: 15))
                        .autocorrectionDisabled(true)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                        .onSubmit(addRelay)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 10)
                        .background(RoundedRectangle(cornerRadius: 10).fill(BrandColor.field))
                    Button(action: addRelay) {
                        Text("brand.settings.relays.add", tableName: "Brand")
                            .font(.brand(size: 15, weight: .bold))
                            .foregroundColor(BrandSettingsStyle.rust)
                    }
                    .buttonStyle(.plain)
                    .disabled(relayInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            if let relayError {
                BrandSettingsNote(verbatim: relayError, color: BrandSettingsStyle.danger)
            }
        }
        .padding(14)
    }

    private func relayText(_ relay: String, color: Color) -> some View {
        Text(verbatim: relay)
            .font(.brand(size: 14))
            .foregroundColor(color)
            .lineLimit(1)
            .truncationMode(.middle)
    }

    private func addRelay() {
        switch NostrRelaySettings.add(relayInput, builtIn: NostrRelayManager.builtInRelayURLs) {
        case .success:
            relayInput = ""
            relayError = nil
            customRelays = NostrRelaySettings.customRelays()
        case .failure(let failure):
            switch failure {
            case .malformed: relayError = String(localized: "brand.settings.relays.error.malformed", table: "Brand")
            case .alreadyPresent: relayError = String(localized: "brand.settings.relays.error.duplicate", table: "Brand")
            case .limitReached: relayError = String.brandFormat("brand.settings.relays.error.limit", NostrRelaySettings.maxCustomRelays)
            }
        }
    }

    /// The app may only prompt while never asked; afterwards the switch lives in the system settings.
    @ViewBuilder
    private var locationAccess: some View {
        switch locationChannelsModel.permissionState {
        case .authorized:
            Button(action: SystemSettings.location.open) {
                BrandSettingsLink(title: "brand.settings.location.on", hint: "brand.settings.location.on.hint")
            }
            .buttonStyle(.plain)
        case .notDetermined:
            Button {
                BrandLocationChoice.reset()
                locationChannelsModel.enableLocationChannels()
            } label: {
                BrandSettingsLink(title: "brand.settings.location.ask", hint: "brand.settings.location.ask.hint")
            }
            .buttonStyle(.plain)
        case .denied, .restricted:
            Button {
                BrandLocationChoice.reset()
                SystemSettings.location.open()
            } label: {
                BrandSettingsLink(title: "brand.settings.location.off", hint: "brand.settings.location.off.hint")
            }
            .buttonStyle(.plain)
        }
    }
}

// MARK: - Building blocks

enum BrandSettingsStyle {
    static let forest = BrandColor.band
    static let ivory = BrandColor.ivory
    static let rust = BrandColor.rust
    static let muted = BrandColor.muted
    static let faint = BrandColor.faint
    static let danger = BrandColor.danger

    static let line = BrandColor.line
}

/// The forest band with its torn edge, as on the home screen. It stays put; pages scroll under it.
struct BrandSettingsBand: View {
    private let title: Text
    private let onClose: (() -> Void)?
    private let onBack: (() -> Void)?

    init(title: LocalizedStringKey, onClose: (() -> Void)? = nil, onBack: (() -> Void)? = nil) {
        self.init(title: Text(title, tableName: "Brand"), onClose: onClose, onBack: onBack)
    }

    /// A name someone chose, shown as it is: no Markdown, so no link in it.
    init(verbatim name: String, onClose: (() -> Void)? = nil) {
        self.init(title: Text(verbatim: name), onClose: onClose, onBack: nil)
    }

    private init(title: Text, onClose: (() -> Void)?, onBack: (() -> Void)?) {
        self.title = title
        self.onClose = onClose
        self.onBack = onBack
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                if let onBack {
                    roundButton("chevron.left", label: "brand.settings.back", action: onBack)
                }
                title
                    .font(.brand(size: 26, weight: .heavy))
                    .foregroundColor(BrandSettingsStyle.ivory)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                if let onClose {
                    roundButton("xmark", label: "brand.settings.close", action: onClose)
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 24)
            .padding(.bottom, 16)
            .background(BrandSettingsStyle.forest.ignoresSafeArea(edges: .top))

            BrandTornEdge()
        }
    }

    private func roundButton(_ systemName: String, label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.brand(size: 16, weight: .bold))
                .foregroundColor(BrandSettingsStyle.ivory)
                .frame(width: 44, height: 44)
                .background(Circle().fill(BrandSettingsStyle.ivory.opacity(0.14)))
        }
        .accessibilityLabel(Text(label, tableName: "Brand"))
    }
}

/// The torn paper edge that hangs under a forest band.
struct BrandTornEdge: View {
    @Environment(\.colorScheme) private var colorScheme

    /// The edge is drawn 20 points high; it shows at this height, scaled down as a whole.
    static let height: CGFloat = 11
    private static let drawnHeight: CGFloat = 20

    var body: some View {
        let scale = Self.height / Self.drawnHeight
        Color.clear
            .frame(height: Self.height)
            .overlay(alignment: .topLeading) {
                GeometryReader { proxy in
                    Image(colorScheme == .dark ? "passmot_bandeau_bord_dark" : "passmot_bandeau_bord")
                        .resizable(resizingMode: .tile)
                        .frame(width: proxy.size.width / scale, height: Self.drawnHeight)
                        .scaleEffect(scale, anchor: .topLeading)
                }
            }
            .clipped()
            // Overlap the band by a point so no hairline shows between them.
            .padding(.top, -1)
            .accessibilityHidden(true)
    }
}

/// A conversation or room header on the forest band, with the torn edge under it, as on home.
/// Its text and icons take their dark-mode colors, which read on the forest in both modes.
private struct BrandForestHeader: ViewModifier {
    @Environment(\.colorScheme) private var pageScheme

    func body(content: Content) -> some View {
        VStack(spacing: 0) {
            content
                .environment(\.colorScheme, .dark)
                .environment(\.brandOnForest, true)
                .environment(\.brandPageScheme, pageScheme)
                .background(BrandColor.band.ignoresSafeArea(edges: .top))
            BrandTornEdge()
        }
        // Above an alert banner, which goes up behind the edge.
        .zIndex(1)
    }
}

private struct BrandOnForestKey: EnvironmentKey {
    static let defaultValue = false
}

private struct BrandPageSchemeKey: EnvironmentKey {
    static let defaultValue: ColorScheme? = nil
}

/// See `brandOffForest`.
private struct BrandOffForest: ViewModifier {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.brandPageScheme) private var pageScheme

    func body(content: Content) -> some View {
        content
            .environment(\.colorScheme, pageScheme ?? colorScheme)
            .environment(\.brandOnForest, false)
    }
}

extension EnvironmentValues {
    /// The light or dark mode of the page under the forest band, nil outside a band.
    var brandPageScheme: ColorScheme? {
        get { self[BrandPageSchemeKey.self] }
        set { self[BrandPageSchemeKey.self] = newValue }
    }

    /// Drawn on the forest band, where a forest note needs its pale version in every mode.
    var brandOnForest: Bool {
        get { self[BrandOnForestKey.self] }
        set { self[BrandOnForestKey.self] = newValue }
    }
}

extension View {
    /// See `BrandForestHeader`.
    func brandForestHeader() -> some View {
        modifier(BrandForestHeader())
    }

    /// For a sheet opened from inside a forest band: it takes over the band's dark-mode colors,
    /// and this gives it back those of the page.
    func brandOffForest() -> some View {
        modifier(BrandOffForest())
    }
}

/// An uppercase label over a white card.
struct BrandSettingsSection<Content: View>: View {
    let title: LocalizedStringKey
    let content: Content

    init(_ title: LocalizedStringKey, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title, tableName: "Brand")
                .font(.brand(size: 13, weight: .bold))
                .kerning(0.5)
                .textCase(.uppercase)
                .foregroundColor(BrandSettingsStyle.muted)
                .padding(.horizontal, 20)
                .accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) { content }
                .background(RoundedRectangle(cornerRadius: 16).fill(BrandColor.card))
                .overlay(RoundedRectangle(cornerRadius: 16).stroke(BrandSettingsStyle.line, lineWidth: 1))
                .padding(.horizontal, 16)
        }
        .padding(.top, 18)
    }
}

struct BrandSettingsDivider: View {
    var body: some View {
        Rectangle().fill(BrandSettingsStyle.line).frame(height: 1).padding(.leading, 14)
    }
}

struct BrandSettingsNote: View {
    private let text: Text
    private let color: Color

    init(_ key: LocalizedStringKey, color: Color = BrandSettingsStyle.muted) {
        text = Text(key, tableName: "Brand")
        self.color = color
    }

    init(verbatim: String, color: Color = BrandSettingsStyle.muted) {
        text = Text(verbatim: verbatim)
        self.color = color
    }

    var body: some View {
        text
            .font(.brand(size: 13))
            .foregroundColor(color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

struct BrandSettingsToggle<Extra: View>: View {
    let title: LocalizedStringKey
    let hint: LocalizedStringKey
    @Binding var isOn: Bool
    let extra: Extra

    init(title: LocalizedStringKey, hint: LocalizedStringKey, isOn: Binding<Bool>, @ViewBuilder extra: () -> Extra) {
        self.title = title
        self.hint = hint
        _isOn = isOn
        self.extra = extra()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Toggle(isOn: $isOn) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title, tableName: "Brand")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.text)
                    BrandSettingsNote(hint)
                }
            }
            .tint(BrandColor.accent)
            extra
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
    }
}

struct BrandSettingsLink: View {
    let title: LocalizedStringKey
    let hint: LocalizedStringKey
    /// A short value before the chevron, such as a count.
    var value: String? = nil

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title, tableName: "Brand")
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandColor.text)
                BrandSettingsNote(hint)
            }
            Spacer()
            if let value {
                Text(verbatim: value)
                    .font(.brand(size: 15))
                    .foregroundColor(BrandSettingsStyle.muted)
            }
            Image(systemName: "chevron.right")
                .font(.brand(size: 14, weight: .semibold))
                .foregroundColor(BrandSettingsStyle.muted)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .contentShape(Rectangle())
    }
}

extension BrandSettingsToggle where Extra == EmptyView {
    init(title: LocalizedStringKey, hint: LocalizedStringKey, isOn: Binding<Bool>) {
        self.init(title: title, hint: hint, isOn: isOn) { EmptyView() }
    }
}

/// System, light or dark, as on Android. Stored for `BrandAppearanceModifier` at the app root.
struct BrandAppearancePicker: View {
    @AppStorage(BrandAppearance.storageKey) private var appearance = BrandAppearance.system.rawValue

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("brand.settings.theme", tableName: "Brand")
                .font(.brand(size: 16, weight: .bold))
                .foregroundColor(BrandColor.text)
            HStack(spacing: 4) {
                ForEach(BrandAppearance.allCases, id: \.self) { option in
                    let selected = appearance == option.rawValue
                    Button { appearance = option.rawValue } label: {
                        Text(label(for: option), tableName: "Brand")
                            .font(.brand(size: 14, weight: selected ? .bold : .semibold))
                            .foregroundColor(selected ? BrandColor.page : BrandColor.text)
                            .frame(maxWidth: .infinity, minHeight: 36)
                            .background(RoundedRectangle(cornerRadius: 10).fill(selected ? BrandColor.accent : Color.clear))
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selected ? .isSelected : [])
                }
            }
            .padding(4)
            .background(RoundedRectangle(cornerRadius: 13).fill(BrandColor.field))
        }
    }

    private func label(for option: BrandAppearance) -> LocalizedStringKey {
        switch option {
        case .system: return "brand.settings.theme.system"
        case .light: return "brand.settings.theme.light"
        case .dark: return "brand.settings.theme.dark"
        }
    }
}

/// Meshmo's website pages, in the phone's language: help and abuse reports, terms, contact.
enum BrandSite {
    private static let origin = "https://meshmo.app"
    static let contactURL = URL(string: "mailto:contact@meshmo.app")!
    private static var isFrench: Bool { Locale.preferredLanguages.first?.hasPrefix("fr") ?? false }
    static var helpPath: String { isFrench ? "/aide/" : "/en/help/" }
    static var antennasPath: String { isFrench ? "/antennes/" : "/en/antennas/" }
    static var termsPath: String { isFrench ? "/conditions/" : "/en/terms/" }
    static func url(_ path: String) -> URL { URL(string: origin + path)! }
}
