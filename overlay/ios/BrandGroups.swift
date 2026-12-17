import BitFoundation
import SwiftUI

/// Creating a private group from home. bitchat's own group code does the work, through the
/// same calls as its /group commands: Meshmo only gives it a screen. Groups travel over
/// Bluetooth only, and a person can only be invited while in range.
struct BrandNewGroupSheet: View {
    @EnvironmentObject private var peerListModel: PeerListModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @State private var name = ""
    @State private var chosen: Set<String> = []
    @State private var problem: String?
    /// The group once bitchat has created it; invitations it refused stay on screen.
    @State private var created: PeerID?
    /// Called with the new group once the sheet closes.
    let onCreated: (PeerID) -> Void

    /// bitchat's own limits: 40 characters, 16 members with the creator.
    private static let maxNameLength = 40
    private static let maxInvited = 15

    private var people: [MeshPeerRow] {
        peerListModel.meshRows.filter { !$0.isMe && $0.isConnected && !$0.isBlocked }
    }

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                label("brand.group.name")
                TextField("", text: $name)
                    .font(.brand(size: 16))
                    .foregroundColor(BrandColor.text)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 48)
                    .background(RoundedRectangle(cornerRadius: 14).fill(BrandSettingsStyle.card(colorScheme)))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(BrandSettingsStyle.line, lineWidth: 1))
                    .disabled(created != nil)
                    .onChange(of: name) { value in
                        if value.count > Self.maxNameLength { name = String(value.prefix(Self.maxNameLength)) }
                    }

                label("brand.group.invite").padding(.top, 8)
                if people.isEmpty {
                    note("brand.group.nobody")
                } else {
                    VStack(spacing: 0) {
                        ForEach(Array(people.enumerated()), id: \.element.id) { index, person in
                            personRow(person)
                            if index < people.count - 1 {
                                BrandSettingsStyle.line.frame(height: 1).padding(.leading, 66)
                            }
                        }
                    }
                    .background(RoundedRectangle(cornerRadius: 16).fill(BrandSettingsStyle.card(colorScheme)))
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(BrandSettingsStyle.line, lineWidth: 1))
                }
                note("brand.group.note")
                if let problem {
                    Text(verbatim: problem)
                        .font(.brand(size: 14))
                        .foregroundColor(BrandColor.danger)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Button(action: created == nil ? create : close) {
                    Text(created == nil ? "brand.group.create" : "brand.group.open", tableName: "Brand")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.ivory)
                        .frame(maxWidth: .infinity, minHeight: 52)
                        .background(RoundedRectangle(cornerRadius: 16).fill(BrandColor.forest))
                }
                .buttonStyle(.plain)
                .disabled(trimmedName.isEmpty)
                .opacity(trimmedName.isEmpty ? 0.5 : 1)
                .padding(.top, 6)
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 32)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(title: "brand.group.new", onClose: close)
        }
        .background(BrandSettingsStyle.page(colorScheme).ignoresSafeArea())
    }

    private func label(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 13, weight: .bold))
            .foregroundColor(BrandSettingsStyle.muted)
            .padding(.horizontal, 4)
            .accessibilityAddTraits(.isHeader)
    }

    private func note(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 13))
            .foregroundColor(BrandSettingsStyle.muted)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 4)
    }

    private func personRow(_ person: MeshPeerRow) -> some View {
        let supported = BrandGroups.supportsGroups(person.peerID)
        let isChosen = chosen.contains(person.id)
        return Button {
            if isChosen {
                chosen.remove(person.id)
            } else if chosen.count < Self.maxInvited {
                chosen.insert(person.id)
            }
        } label: {
            HStack(spacing: 12) {
                BrandNoteView(name: person.displayName, size: 40)
                    .opacity(supported ? 1 : 0.4)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: person.displayName)
                        .font(.brand(size: 16, weight: .semibold))
                        .foregroundColor(supported ? BrandColor.text : BrandColor.faint)
                        .lineLimit(1)
                    if !supported {
                        Text("brand.group.unsupported", tableName: "Brand")
                            .font(.brand(size: 13))
                            .foregroundColor(BrandColor.faint)
                    }
                }
                Spacer(minLength: 4)
                Image(systemName: isChosen ? "checkmark.circle.fill" : "circle")
                    .font(.brand(size: 22))
                    .foregroundColor(isChosen ? BrandColor.accent : BrandColor.faint)
                    .opacity(supported ? 1 : 0.4)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .frame(minHeight: 60)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!supported || created != nil)
        .accessibilityAddTraits(isChosen ? .isSelected : [])
    }

    private func create() {
        let invited = people.filter { chosen.contains($0.id) }.map(\.displayName)
        let result = BrandGroups.create(named: trimmedName, inviting: invited)
        guard let group = result.group else {
            problem = result.problems.first
            return
        }
        created = group
        if result.problems.isEmpty {
            close()
        } else {
            problem = result.problems.joined(separator: "\n")
        }
    }

    private func close() {
        dismiss()
        if let created { onCreated(created) }
    }
}

/// An open group's page: who is in it, inviting someone in range and leaving. Opened from the
/// group's own conversation, which is the one bitchat's group calls act on.
struct BrandGroupSheet: View {
    let group: PeerID
    let name: String
    @ObservedObject private var peerList = BrandGroupPeople.shared
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @State private var message: String?
    @State private var failed = false
    @State private var confirmLeave = false
    /// Bumped after an invitation so the member list is read again.
    @State private var revision = 0

    var body: some View {
        let state = BrandGroups.state(of: group)
        return ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                label("brand.group.members")
                card {
                    ForEach(Array(state.members.enumerated()), id: \.offset) { index, member in
                        HStack(spacing: 12) {
                            BrandNoteView(name: member.name, size: 40)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(verbatim: member.name)
                                    .font(.brand(size: 16, weight: .semibold))
                                    .foregroundColor(BrandColor.text)
                                    .lineLimit(1)
                                if member.isCreator {
                                    Text("brand.group.creator", tableName: "Brand")
                                        .font(.brand(size: 13))
                                        .foregroundColor(BrandSettingsStyle.muted)
                                }
                            }
                            Spacer(minLength: 0)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .frame(minHeight: 60)
                        if index < state.members.count - 1 { rule }
                    }
                }

                label("brand.group.invite_title").padding(.top, 8)
                if !state.iAmCreator {
                    note("brand.group.creator_only")
                } else {
                    let people = peerList.inRange.filter { person in !state.members.contains { $0.name == person.name } }
                    if people.isEmpty {
                        note("brand.group.nobody")
                    } else {
                        card {
                            ForEach(Array(people.enumerated()), id: \.element.id) { index, person in
                                inviteRow(person)
                                if index < people.count - 1 { rule }
                            }
                        }
                    }
                }
                if let message {
                    Text(verbatim: message)
                        .font(.brand(size: 14))
                        .foregroundColor(failed ? BrandColor.danger : BrandSettingsStyle.muted)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 4)
                }

                Button { confirmLeave = true } label: {
                    Text("brand.group.leave", tableName: "Brand")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.danger)
                        .frame(maxWidth: .infinity, minHeight: 52)
                        .overlay(RoundedRectangle(cornerRadius: 16).stroke(BrandColor.danger, lineWidth: 1.5))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(.top, 14)
                note("brand.group.leave_note")
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 32)
            .id(revision)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(title: LocalizedStringKey(name), onClose: { dismiss() })
        }
        .background(BrandSettingsStyle.page(colorScheme).ignoresSafeArea())
        .onAppear { peerList.refresh() }
        .confirmationDialog(Text("brand.group.leave_title", tableName: "Brand"), isPresented: $confirmLeave, titleVisibility: .visible) {
            Button(String(localized: "brand.group.leave", table: "Brand"), role: .destructive) {
                if let refusal = BrandGroups.leave() {
                    message = refusal
                    failed = true
                } else {
                    dismiss()
                }
            }
            Button(String(localized: "brand.menu.cancel", table: "Brand"), role: .cancel) {}
        }
    }

    private var rule: some View {
        BrandSettingsStyle.line.frame(height: 1).padding(.leading, 66)
    }

    private func card<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        VStack(spacing: 0, content: content)
            .background(RoundedRectangle(cornerRadius: 16).fill(BrandSettingsStyle.card(colorScheme)))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(BrandSettingsStyle.line, lineWidth: 1))
    }

    private func label(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 13, weight: .bold))
            .foregroundColor(BrandSettingsStyle.muted)
            .padding(.horizontal, 4)
            .accessibilityAddTraits(.isHeader)
    }

    private func note(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 13))
            .foregroundColor(BrandSettingsStyle.muted)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 4)
    }

    private func inviteRow(_ person: BrandGroupPeople.Person) -> some View {
        HStack(spacing: 12) {
            BrandNoteView(name: person.name, size: 40).opacity(person.supportsGroups ? 1 : 0.4)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: person.name)
                    .font(.brand(size: 16, weight: .semibold))
                    .foregroundColor(person.supportsGroups ? BrandColor.text : BrandColor.faint)
                    .lineLimit(1)
                if !person.supportsGroups {
                    Text("brand.group.unsupported", tableName: "Brand")
                        .font(.brand(size: 13))
                        .foregroundColor(BrandColor.faint)
                }
            }
            Spacer(minLength: 4)
            if person.supportsGroups {
                Button {
                    let result = BrandGroups.invite(person.name)
                    message = result.message
                    failed = result.failed
                    revision += 1
                } label: {
                    Text("brand.group.invite_action", tableName: "Brand")
                        .font(.brand(size: 14, weight: .bold))
                        .foregroundColor(BrandColor.page)
                        .padding(.horizontal, 14)
                        .frame(minHeight: 36)
                        .background(Capsule().fill(BrandColor.accent))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .frame(minHeight: 60)
    }
}

/// The people in Bluetooth range, for the group page (the conversation sheet has no
/// `PeerListModel` in its environment to hand over).
@MainActor
final class BrandGroupPeople: ObservableObject {
    static let shared = BrandGroupPeople()

    struct Person: Identifiable {
        let id: String
        let name: String
        let supportsGroups: Bool
    }

    @Published private(set) var inRange: [Person] = []

    func refresh() {
        guard let chat = BrandMesh.shared.chatViewModel else { return }
        inRange = chat.meshService.getPeerNicknames()
            .filter { $0.key != chat.meshService.myPeerID && chat.meshService.isPeerConnected($0.key) }
            .map { Person(id: $0.key.id, name: $0.value, supportsGroups: BrandGroups.supportsGroups($0.key)) }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }
}

/// bitchat's group calls, as its /group commands make them.
@MainActor
enum BrandGroups {
    /// Whether this person's app announced that it handles groups.
    static func supportsGroups(_ peerID: PeerID) -> Bool {
        BrandMesh.shared.chatViewModel?.meshService.peerCapabilities(peerID).contains(.groups) ?? false
    }

    /// Creates the group, then invites each nickname. `problems` are bitchat's own messages.
    static func create(named name: String, inviting nicknames: [String]) -> (group: PeerID?, problems: [String]) {
        guard let chat = BrandMesh.shared.chatViewModel else { return (nil, []) }
        if case .error(let message) = chat.groupCoordinator.createGroup(named: name) { return (nil, [message]) }
        // bitchat opens the new group's conversation; its invitations go to that open group.
        guard let group = chat.selectedPrivateChatPeer, group.isGroup else { return (nil, []) }
        var problems: [String] = []
        for nickname in nicknames {
            if case .error(let message) = chat.groupCoordinator.inviteMember(nickname: nickname) { problems.append(message) }
        }
        return (group, problems)
    }

    struct Member {
        let name: String
        let isCreator: Bool
    }

    /// Members of a group, creator first, and whether this phone created it.
    static func state(of group: PeerID) -> (members: [Member], iAmCreator: Bool) {
        guard let chat = BrandMesh.shared.chatViewModel,
              let found = chat.groupStore.groups.first(where: { $0.peerID == group }) else { return ([], false) }
        let members = found.members
            .map { Member(name: $0.nickname, isCreator: $0.fingerprint == found.creatorFingerprint) }
            .sorted { $0.isCreator && !$1.isCreator }
        return (members, found.creatorFingerprint == chat.meshService.noiseIdentityFingerprint())
    }

    /// Invites into the open group; the text is bitchat's own answer.
    static func invite(_ nickname: String) -> (message: String?, failed: Bool) {
        guard let chat = BrandMesh.shared.chatViewModel else { return (nil, true) }
        switch chat.groupCoordinator.inviteMember(nickname: nickname) {
        case .error(let message): return (message, true)
        case .success(let message): return (message, false)
        case .handled: return (nil, false)
        }
    }

    /// Leaves the open group; returns bitchat's refusal, if any.
    static func leave() -> String? {
        guard let chat = BrandMesh.shared.chatViewModel else { return nil }
        if case .error(let message) = chat.groupCoordinator.leaveGroup() { return message }
        return nil
    }
}
