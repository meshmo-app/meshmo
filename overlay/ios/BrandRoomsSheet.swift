import SwiftUI

/// Meshmo's room selector, replacing bitchat's location sheet: around me over Bluetooth,
/// the areas near me over the Internet with a favorite star each (bitchat's bookmarks), the
/// favorites, a place code to go elsewhere and the quick join of the region's room.
/// Everything goes through `LocationChannelsModel`, as bitchat's sheet does.
struct BrandRoomsSheet: View {
    @Binding var isPresented: Bool
    /// Opened from home's "Elsewhere" tile, whose rooms are already on home: going to
    /// another place comes first, the usual list follows.
    var elsewhereFirst = false
    /// Called when a room is picked, before the sheet closes.
    var onPick: () -> Void = {}
    @EnvironmentObject private var locationChannelsModel: LocationChannelsModel
    @EnvironmentObject private var peerListModel: PeerListModel
    @Environment(\.colorScheme) private var colorScheme
    @State private var customGeohash = ""
    @State private var customError: String?

    private static let levels: [GeohashChannelLevel] = [.neighborhood, .city, .province, .region]

    private var nearby: [GeohashChannel] {
        Self.levels.compactMap { level in locationChannelsModel.availableChannels.first { $0.level == level } }
    }

    private var favorites: [String] {
        let listed = Set(nearby.map(\.geohash))
        return locationChannelsModel.bookmarks.filter { !listed.contains($0) }
    }

    /// A place opened from a code, the map or a link, neither nearby nor a favorite.
    private var chosenPlace: GeohashChannel? {
        guard case .location(let channel) = locationChannelsModel.selectedChannel,
              !nearby.contains(where: { $0.geohash == channel.geohash }),
              !locationChannelsModel.bookmarks.contains(channel.geohash) else { return nil }
        return channel
    }

    private var isMeshSelected: Bool {
        if case .mesh = locationChannelsModel.selectedChannel { return true }
        return false
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 4) {
                if elsewhereFirst {
                    elsewhereSection
                    Rectangle()
                        .fill(BrandColor.line)
                        .frame(height: 6)
                        .padding(.horizontal, -20)
                        .padding(.vertical, 14)
                } else {
                    Text("brand.rooms.section", tableName: "Brand")
                        .font(.brand(size: 22, weight: .heavy))
                        .foregroundColor(BrandColor.text)
                        .padding(.bottom, 10)
                        .accessibilityAddTraits(.isHeader)
                }

                meshRow

                sectionLabel("brand.rooms.sheet.nearby")
                if !locationChannelsModel.userTorEnabled {
                    // Without Tor, relays see the IP address: say it where people join.
                    Text("brand.rooms.sheet.tor_off", tableName: "Brand")
                        .font(.brand(size: 12))
                        .foregroundColor(BrandColor.danger)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.bottom, 4)
                }
                if nearby.isEmpty {
                    nearbyRoomsStatus
                } else {
                    ForEach(nearby, id: \.geohash) { channel in
                        areaRow(channel)
                    }
                }

                if let chosenPlace {
                    sectionLabel("brand.rooms.sheet.chosen")
                    roomRow(
                        title: "#\(chosenPlace.geohash)",
                        coverage: Self.coverage(forPrecision: chosenPlace.geohash.count),
                        count: peerListModel.participantCount(for: chosenPlace.geohash),
                        isSelected: true,
                        geohash: chosenPlace.geohash,
                        open: {}
                    )
                }

                if !favorites.isEmpty {
                    sectionLabel("brand.rooms.sheet.favorites")
                    ForEach(favorites, id: \.self) { geohash in
                        favoriteRow(geohash)
                    }
                }

                if !elsewhereFirst {
                    sectionLabel("brand.rooms.sheet.elsewhere")
                    placeCodeField

                    if let suggestion = QuickJoinSuggestion.current() {
                        sectionLabel("brand.rooms.sheet.quick_join")
                        quickJoin(suggestion)
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 24)
            .padding(.bottom, 32)
        }
        .background(BrandColor.page.ignoresSafeArea())
        .presentationDetents([.medium, .large])
        .onAppear {
            // Going elsewhere needs no position: only the list of nearby rooms asks for it.
            guard !elsewhereFirst || locationChannelsModel.permissionState == .authorized else { return }
            locationChannelsModel.enableAndRefresh()
            locationChannelsModel.beginLiveRefresh()
        }
        .onDisappear { locationChannelsModel.endLiveRefresh() }
        .onChange(of: locationChannelsModel.permissionState) { newValue in
            if newValue == .authorized {
                locationChannelsModel.refreshChannels()
                locationChannelsModel.beginLiveRefresh()
            }
        }
    }

    /// Going to another place, first and large when the sheet opens from "Elsewhere".
    private var elsewhereSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("brand.rooms.sheet.elsewhere", tableName: "Brand")
                .font(.brand(size: 26, weight: .heavy))
                .foregroundColor(BrandColor.title)
                .accessibilityAddTraits(.isHeader)
            Text("brand.rooms.elsewhere.intro", tableName: "Brand")
                .font(.brand(size: 15))
                .foregroundColor(BrandColor.muted)
                .fixedSize(horizontal: false, vertical: true)
            placeCodeField
            Text("brand.rooms.elsewhere.example", tableName: "Brand")
                .font(.brand(size: 12))
                .foregroundColor(BrandColor.faint)
            if let suggestion = QuickJoinSuggestion.current() {
                quickJoin(suggestion).padding(.top, 6)
            }
        }
    }

    private func pick() {
        onPick()
        isPresented = false
    }

    // MARK: - Rows

    private var meshRow: some View {
        let count = peerListModel.reachableMeshPeerCount
        return Button {
            locationChannelsModel.select(.mesh)
            pick()
        } label: {
            HStack(spacing: 12) {
                BrandRoomDisc(paper: .forest, systemName: "dot.radiowaves.left.and.right", size: 40)
                VStack(alignment: .leading, spacing: 2) {
                    Text("brand.room.title", tableName: "Brand")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.text)
                    Text(String.brandFormat("brand.rooms.sheet.mesh_subtitle", String.brandPeople(count)))
                        .font(.brand(size: 13))
                        .foregroundColor(BrandColor.muted)
                }
                Spacer(minLength: 4)
                if isMeshSelected { checkmark }
            }
            .padding(10)
            .background(RoundedRectangle(cornerRadius: 12).fill(isMeshSelected ? BrandColor.pale : .clear))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isMeshSelected ? .isSelected : [])
        .padding(.horizontal, -10)
    }

    private func areaRow(_ channel: GeohashChannel) -> some View {
        let title: String = {
            let level = String(localized: String.LocalizationValue(Self.levelKey(channel.level)), table: "Brand")
            guard let name = locationChannelsModel.locationName(for: channel.level) else { return level }
            return String.brandFormat("brand.rooms.sheet.area_title", level, name)
        }()
        return roomRow(
            title: title,
            coverage: Self.coverage(forPrecision: channel.geohash.count),
            count: peerListModel.participantCount(for: channel.geohash),
            isSelected: locationChannelsModel.isSelected(channel),
            geohash: channel.geohash,
            open: { locationChannelsModel.select(.location(channel)) }
        )
    }

    private func favoriteRow(_ geohash: String) -> some View {
        roomRow(
            title: locationChannelsModel.bookmarkNames[geohash] ?? "#\(geohash)",
            coverage: Self.coverage(forPrecision: geohash.count),
            count: peerListModel.participantCount(for: geohash),
            isSelected: {
                if case .location(let channel) = locationChannelsModel.selectedChannel { return channel.geohash == geohash }
                return false
            }(),
            geohash: geohash,
            open: { locationChannelsModel.openLocationChannel(for: geohash) }
        )
        .onAppear { locationChannelsModel.resolveBookmarkNameIfNeeded(for: geohash) }
    }

    private func roomRow(title: String, coverage: String, count: Int, isSelected: Bool, geohash: String, open: @escaping () -> Void) -> some View {
        let isFavorite = locationChannelsModel.isBookmarked(geohash)
        return HStack(spacing: 12) {
            Button {
                open()
                pick()
            } label: {
                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: title)
                            .font(.brand(size: 16, weight: .bold))
                            .foregroundColor(BrandColor.text)
                            .lineLimit(1)
                        Text(String.brandFormat("brand.rooms.sheet.people", coverage, String.brandPeople(count)))
                            .font(.brand(size: 13))
                            .foregroundColor(BrandColor.muted)
                    }
                    Spacer(minLength: 4)
                    if isSelected { checkmark }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(isSelected ? .isSelected : [])
            Button { locationChannelsModel.toggleBookmark(geohash) } label: {
                Image(systemName: isFavorite ? "star.fill" : "star")
                    .font(.brand(size: 18))
                    .foregroundColor(isFavorite ? BrandColor.rust : BrandColor.sand)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(isFavorite ? "brand.rooms.sheet.unfavorite" : "brand.rooms.sheet.favorite", tableName: "Brand"))
        }
        .frame(minHeight: 56)
    }

    /// Internet rooms need the approximate position once; a refusal is fixed in Settings.
    @ViewBuilder
    private var nearbyRoomsStatus: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("brand.rooms.sheet.location_explainer", tableName: "Brand")
                .font(.brand(size: 14))
                .foregroundColor(BrandColor.muted)
                .fixedSize(horizontal: false, vertical: true)
            switch locationChannelsModel.permissionState {
            case .denied, .restricted:
                Button(action: SystemSettings.location.open) {
                    actionLabel("brand.rooms.sheet.open_settings")
                }
                .buttonStyle(.plain)
            case .notDetermined:
                Button { locationChannelsModel.enableAndRefresh() } label: {
                    actionLabel("brand.rooms.enable_location")
                }
                .buttonStyle(.plain)
            case .authorized:
                ProgressView()
            }
        }
        .padding(.vertical, 6)
    }

    /// Go to any place by its geohash code, as bitchat's teleport does.
    private var placeCodeField: some View {
        let normalized = customGeohash.trimmingCharacters(in: .whitespaces).lowercased().replacingOccurrences(of: "#", with: "")
        let isValid = Self.isValidGeohash(normalized)
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                HStack(spacing: 2) {
                    Text(verbatim: "#")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.muted)
                    TextField(String(localized: "brand.rooms.sheet.place_code", table: "Brand"), text: $customGeohash)
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.asciiCapable)
                        #endif
                        .autocorrectionDisabled(true)
                        .font(.brand(size: 16))
                        .onChange(of: customGeohash) { newValue in
                            let filtered = String(newValue.lowercased().filter { Self.geohashAlphabet.contains($0) }
                                .prefix(Self.maxGeohashLength))
                            if filtered != newValue { customGeohash = filtered }
                            customError = nil
                        }
                }
                .padding(.horizontal, 12)
                .frame(minHeight: 44)
                .background(RoundedRectangle(cornerRadius: 12).fill(Color.white.opacity(colorScheme == .dark ? 0.08 : 0.7)))
                Button {
                    guard isValid else {
                        customError = String(localized: "brand.rooms.sheet.invalid_code", table: "Brand")
                        return
                    }
                    locationChannelsModel.teleport(to: normalized)
                    pick()
                } label: {
                    Text("brand.rooms.sheet.go", tableName: "Brand")
                        .font(.brand(size: 15, weight: .bold))
                        .foregroundColor(BrandColor.ivory)
                        .padding(.horizontal, 16)
                        .frame(minHeight: 44)
                        .background(RoundedRectangle(cornerRadius: 12).fill(BrandColor.forest))
                }
                .buttonStyle(.plain)
                .opacity(isValid ? 1 : 0.4)
            }
            if let customError {
                Text(verbatim: customError)
                    .font(.brand(size: 12))
                    .foregroundColor(BrandColor.danger)
            }
        }
        .padding(.vertical, 4)
    }

    /// One tap into the room of the device region's main population center, not the
    /// person's location; the caption says plainly that the room is public and watched.
    private func quickJoin(_ suggestion: QuickJoinSuggestion) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Button {
                locationChannelsModel.teleport(to: suggestion.geohash)
                pick()
            } label: {
                HStack {
                    Text(verbatim: "\(suggestion.flag) \(suggestion.localizedName)")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.text)
                    Spacer()
                    Text(verbatim: "#\(suggestion.geohash)")
                        .font(.brand(size: 13))
                        .foregroundColor(BrandColor.muted)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Text(String.brandFormat("brand.rooms.sheet.quick_join_note", suggestion.localizedName))
                .font(.brand(size: 12))
                .foregroundColor(BrandColor.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// The 32 characters of a geohash: digits and lowercase letters without a, i, l and o.
    private static let geohashAlphabet = Set("0123456789bcdefghjkmnpqrstuvwxyz")
    private static let maxGeohashLength = 12

    static func isValidGeohash(_ value: String) -> Bool {
        !value.isEmpty && value.count <= maxGeohashLength && value.allSatisfy { geohashAlphabet.contains($0) }
    }

    // MARK: - Pieces

    private func sectionLabel(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 12, weight: .bold))
            .foregroundColor(BrandColor.muted)
            .textCase(.uppercase)
            .padding(.top, 18)
            .padding(.bottom, 2)
            .accessibilityAddTraits(.isHeader)
    }

    private func actionLabel(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 15, weight: .bold))
            .foregroundColor(BrandColor.ink)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(RoundedRectangle(cornerRadius: 12).fill(BrandColor.apricot))
    }

    private var checkmark: some View {
        Image(systemName: "checkmark")
            .font(.brand(size: 15, weight: .bold))
            .foregroundColor(BrandColor.accent)
    }

    /// Approximate width of a geohash cell, the same table bitchat shows in its own sheet.
    static func coverage(forPrecision length: Int) -> String {
        let meters: Double
        switch length {
        case 2: meters = 1_250_000
        case 3: meters = 156_000
        case 4: meters = 39_100
        case 5: meters = 4_890
        case 6: meters = 1_220
        case 7: meters = 153
        case 8: meters = 38.2
        case 9: meters = 4.77
        case 10: meters = 1.19
        default: meters = length <= 1 ? 5_000_000 : 1.19 * pow(0.25, Double(length - 10))
        }
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        let km = meters / 1000
        if km >= 1 {
            formatter.maximumFractionDigits = km >= 100 ? 0 : 1
            return "~\(formatter.string(from: NSNumber(value: km)) ?? "\(km)") km"
        }
        formatter.maximumFractionDigits = 0
        return "~\(formatter.string(from: NSNumber(value: meters)) ?? "\(meters)") m"
    }

    private static func levelKey(_ level: GeohashChannelLevel) -> String {
        switch level {
        case .building, .block: return "brand.rooms.level.block"
        case .neighborhood: return "brand.rooms.level.neighborhood"
        case .city: return "brand.rooms.level.city"
        case .province: return "brand.rooms.level.province"
        case .region: return "brand.rooms.level.region"
        }
    }
}
