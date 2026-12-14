import SwiftUI
#if os(iOS)
import UIKit
#endif

/// Settings › Blocked people: everyone blocked, by Bluetooth, in location rooms and by antenna.
struct BrandBlockedPeopleView: View {
    @ObservedObject var people: BrandBlockedPeople
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private var nearby: [BrandBlockedEntry] { people.entries.filter { $0.section == .nearby } }
    private var antenna: [BrandBlockedEntry] { people.entries.filter { $0.section == .antenna } }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                BrandSettingsNote("brand.blocked.intro")
                    .padding(.horizontal, 20)
                    .padding(.top, 8)
                if people.entries.isEmpty {
                    Text("brand.blocked.empty", tableName: "Brand")
                        .font(.brand(size: 16, weight: .semibold))
                        .foregroundColor(BrandSettingsStyle.muted)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 48)
                }
                if !nearby.isEmpty {
                    BrandSettingsSection("brand.blocked.section_nearby") { rows(nearby) }
                }
                if !antenna.isEmpty {
                    BrandSettingsSection("brand.blocked.section_antenna") { rows(antenna) }
                }
            }
            .padding(.bottom, 32)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(title: "brand.blocked.title", onBack: { dismiss() })
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let entry = people.undoable {
                BrandUndoBanner(entry: entry) { people.undo() }
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: 0.2), value: people.undoable)
        .background(BrandSettingsStyle.page(colorScheme).ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .onAppear { people.reload() }
        .onDisappear { people.dismissUndo() }
        .task(id: people.undoable?.id) {
            guard people.undoable != nil else { return }
            try? await Task.sleep(nanoseconds: UInt64(BrandBlockedPeople.undoDuration * 1_000_000_000))
            if !Task.isCancelled { people.dismissUndo() }
        }
    }

    private func rows(_ entries: [BrandBlockedEntry]) -> some View {
        ForEach(Array(entries.enumerated()), id: \.element.id) { index, entry in
            if index > 0 { BrandSettingsDivider() }
            BrandBlockedRow(entry: entry) {
                withAnimation { people.unblock(entry) }
                #if os(iOS)
                UIAccessibility.post(notification: .announcement, argument: BrandUndoBanner.text(entry))
                #endif
            }
        }
    }
}

private struct BrandBlockedRow: View {
    let entry: BrandBlockedEntry
    let onUnblock: () -> Void

    private var subtitle: String {
        switch entry.detail {
        case .key: return entry.shortKey
        case .room: return String(localized: "brand.blocked.detail_room", table: "Brand")
        case .conversation: return String(localized: "brand.blocked.detail_conversation", table: "Brand")
        }
    }

    var body: some View {
        HStack(spacing: 12) {
            BrandInitialAvatar(name: entry.name)
            VStack(alignment: .leading, spacing: 2) {
                Group {
                    if let name = entry.name {
                        Text(verbatim: name)
                    } else {
                        Text("brand.blocked.no_name", tableName: "Brand")
                    }
                }
                .font(.brand(size: 16, weight: .bold))
                .foregroundColor(BrandColor.text)
                .lineLimit(1)
                Text(verbatim: subtitle)
                    .font(.brand(size: 13))
                    .foregroundColor(BrandSettingsStyle.muted)
                    .lineLimit(1)
            }
            .accessibilityElement(children: .combine)
            Spacer(minLength: 8)
            BrandUnblockButton(name: entry.label, action: onUnblock)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }
}

/// A round initial, or a silhouette for someone without a name.
private struct BrandInitialAvatar: View {
    let name: String?

    var body: some View {
        ZStack {
            Circle().fill(BrandColor.apricot)
            if let initial = name?.first {
                Text(verbatim: String(initial).uppercased())
                    .font(.brand(size: 17, weight: .bold))
                    .foregroundColor(BrandColor.ink)
            } else {
                Image(systemName: "person.fill")
                    .font(.brand(size: 16, weight: .semibold))
                    .foregroundColor(BrandColor.ink.opacity(0.8))
            }
        }
        .frame(width: 40, height: 40)
        .accessibilityHidden(true)
    }
}

/// The outlined "Unblock" pill, 44 points tall to tap.
struct BrandUnblockButton: View {
    let name: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text("brand.blocked.unblock", tableName: "Brand")
                .font(.brand(size: 14, weight: .bold))
                .foregroundColor(BrandColor.accent)
                .lineLimit(1)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .overlay(Capsule().stroke(BrandColor.accent, lineWidth: 1.5))
                .frame(minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(verbatim: String.brandFormat("brand.blocked.unblock_named", name)))
    }
}

/// "<name> is unblocked", with Undo, at the bottom of the screen.
private struct BrandUndoBanner: View {
    let entry: BrandBlockedEntry
    let onUndo: () -> Void

    static func text(_ entry: BrandBlockedEntry) -> String {
        String.brandFormat("brand.blocked.unblocked", entry.label)
    }

    var body: some View {
        HStack(spacing: 12) {
            Text(verbatim: Self.text(entry))
                .font(.brand(size: 15, weight: .semibold))
                .foregroundColor(BrandColor.ivory)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 8)
            Button(action: onUndo) {
                Text("brand.blocked.undo", tableName: "Brand")
                    .font(.brand(size: 15, weight: .heavy))
                    .foregroundColor(BrandColor.apricot)
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.leading, 18)
        .padding(.trailing, 10)
        .padding(.vertical, 4)
        .background(RoundedRectangle(cornerRadius: 14).fill(BrandColor.band))
        .padding(.horizontal, 16)
        .padding(.bottom, 12)
    }
}
