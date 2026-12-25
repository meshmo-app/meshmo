import BitFoundation
import SwiftUI

/// Every request behind one row of home, whatever their number: who, never what they wrote.
struct BrandRequestsHomeRow: View {
    let requests: [BrandRequest]
    let onTap: () -> Void

    private var subtitle: String {
        guard let named = requests.compactMap(\.name).first else {
            return requests.count == 1 ? String(localized: "brand.request.unknown", table: "Brand")
                : String.brandFormat("brand.requests.unknown_other", requests.count)
        }
        switch requests.count - 1 {
        case 0: return named
        case 1: return String.brandFormat("brand.requests.and_one", named)
        case let others: return String.brandFormat("brand.requests.and_other", named, others)
        }
    }

    var body: some View {
        BrandRequestRow(cut: 1, mark: String(requests.count), title: String(localized: "brand.requests.title", table: "Brand"),
                        subtitle: subtitle, date: requests.map(\.latest).max() ?? .distantPast,
                        isNew: requests.contains { !$0.seen }, onTap: onTap)
    }
}

/// The people who wrote by antenna without being in my contacts, then the messages of the one
/// picked, to accept, delete or block. `onOpen` gets the conversation once accepted.
struct BrandRequestsSheet: View {
    let onOpen: (PeerID) -> Void
    @ObservedObject private var requests = BrandRequests.shared
    @Environment(\.dismiss) private var dismiss
    /// The address of the request on screen, nil for the list.
    @State private var picked: String?
    /// The dots stay while the list is on screen, for what was new when it opened.
    @State private var newOnes: Set<String> = []
    @State private var failed = false

    var body: some View {
        Group {
            // The latest version: more messages may come while this one is read.
            if let request = requests.all.first(where: { $0.address == picked }) {
                requestScreen(request)
            } else {
                list
            }
        }
        .background(BrandColor.page.ignoresSafeArea())
        .onAppear(perform: note)
        .onChange(of: requests.all) { _ in note() }
    }

    private func note() {
        let unseen = requests.all.filter { !$0.seen }.map(\.address)
        if !unseen.isEmpty {
            newOnes.formUnion(unseen)
            requests.markSeen()
        }
        if requests.all.isEmpty { dismiss() }
    }

    // MARK: List

    private var list: some View {
        VStack(spacing: 0) {
            band {
                back("brand.header.back_home") { dismiss() }
                VStack(alignment: .leading, spacing: 1) {
                    Text("brand.requests.title", tableName: "Brand")
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.text)
                        .lineLimit(1)
                        .accessibilityAddTraits(.isHeader)
                    Text("brand.requests.subtitle", tableName: "Brand")
                        .font(.brand(size: 12))
                        .foregroundColor(BrandColor.muted)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(requests.all.enumerated()), id: \.element.id) { index, request in
                        BrandRequestRow(
                            cut: BrandRequestNote.cut(for: request.address), mark: BrandRequestNote.mark(for: request.name),
                            title: name(of: request),
                            subtitle: request.name != nil ? String(localized: "brand.request.spoke", table: "Brand")
                                : String.brandFormat("brand.request.address", BrandBlocked.shortKey(request.address)),
                            date: request.latest, isNew: newOnes.contains(request.address)
                        ) {
                            failed = false
                            picked = request.address
                        }
                        .overlay(alignment: .bottom) {
                            if index < requests.all.count - 1 {
                                BrandColor.line.frame(height: 1).padding(.leading, 82).padding(.trailing, 20)
                            }
                        }
                    }
                    Text("brand.requests.note", tableName: "Brand")
                        .font(.brand(size: 13))
                        .foregroundColor(BrandColor.muted)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(20)
                }
                .padding(.top, 8)
            }
        }
    }

    // MARK: One request

    private func requestScreen(_ request: BrandRequest) -> some View {
        VStack(spacing: 0) {
            band {
                back("brand.settings.back") { picked = nil }
                BrandRequestNote(cut: BrandRequestNote.cut(for: request.address), mark: BrandRequestNote.mark(for: request.name), size: 38)
                VStack(alignment: .leading, spacing: 1) {
                    Text(verbatim: name(of: request))
                        .font(.brand(size: 16, weight: .bold))
                        .foregroundColor(BrandColor.text)
                        .lineLimit(1)
                        .accessibilityAddTraits(.isHeader)
                    HStack(spacing: 4) {
                        Image(systemName: "lock.fill")
                            .font(.brand(size: 10))
                            .foregroundColor(BrandColor.rust)
                            .accessibilityHidden(true)
                        Text("brand.dm.status_antenna", tableName: "Brand")
                            .font(.brand(size: 12))
                            .foregroundColor(BrandColor.muted)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                }
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(request.messages) { bubble($0) }
                }
                .padding(.horizontal, 12)
                .padding(.top, 3)
                .padding(.bottom, 12)
            }
            choices(request)
        }
    }

    /// Their words as in a conversation: plain paper, the time after the last one.
    private func bubble(_ message: BrandRequest.Message) -> some View {
        BrandMessageBubble(isSelf: false) {
            (Text(verbatim: message.text)
                .font(.brand(size: 15))
                .foregroundColor(BrandColor.text)
             + Text(verbatim: "  " + message.date.formatted(date: .omitted, time: .shortened))
                .font(.brand(size: 11))
                .foregroundColor(BrandColor.faint))
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                .textSelection(.enabled)
        }
    }

    private func choices(_ request: BrandRequest) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(verbatim: request.name.map { String.brandFormat("brand.request.wants", $0) }
                 ?? String(localized: "brand.request.wants_unknown", table: "Brand"))
                .font(.brand(size: 17, weight: .bold))
                .foregroundColor(BrandColor.text)
                .fixedSize(horizontal: false, vertical: true)
            Text(request.name != nil ? "brand.request.about" : "brand.request.about_unknown", tableName: "Brand")
                .font(.brand(size: 15))
                .foregroundColor(BrandColor.muted)
                .fixedSize(horizontal: false, vertical: true)
            if failed {
                Text("brand.request.failed", tableName: "Brand")
                    .font(.brand(size: 14))
                    .foregroundColor(BrandColor.danger)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Button {
                if let peerID = BrandMesh.shared.accept(request) { onOpen(peerID) } else { failed = true }
            } label: {
                Text("brand.request.accept", tableName: "Brand")
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandColor.onAccent)
                    .frame(maxWidth: .infinity, minHeight: 48)
                    .background(Capsule().fill(BrandColor.accent))
            }
            .buttonStyle(.plain)
            .padding(.top, 8)
            HStack(spacing: 0) {
                choice("brand.swipe.delete", color: BrandColor.accent) { requests.remove(request.address) }
                choice("brand.request.block", color: BrandColor.danger) { requests.block(request) }
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 16)
        .padding(.bottom, 8)
        .background(RoundedRectangle(cornerRadius: 20).fill(BrandColor.card))
        .overlay(RoundedRectangle(cornerRadius: 20).stroke(BrandColor.line, lineWidth: 1))
        .padding(12)
    }

    private func choice(_ key: LocalizedStringKey, color: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(key, tableName: "Brand")
                .font(.brand(size: 16, weight: .bold))
                .foregroundColor(color)
                .frame(maxWidth: .infinity, minHeight: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// The measures of a conversation's header, so nothing moves once the request is accepted.
    private func band<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        HStack(spacing: 12) {
            content()
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 12)
        .brandForestHeader()
    }

    private func back(_ label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: "chevron.left")
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(BrandColor.ivory)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(label, tableName: "Brand"))
    }

    private func name(of request: BrandRequest) -> String {
        request.name ?? String(localized: "brand.request.unknown", table: "Brand")
    }
}

/// A row in the look of the conversations.
private struct BrandRequestRow: View {
    let cut: Int
    let mark: String
    let title: String
    let subtitle: String
    let date: Date
    let isNew: Bool
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 14) {
                BrandRequestNote(cut: cut, mark: mark, size: 48)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title)
                        .font(.brand(size: 16, weight: isNew ? .heavy : .semibold))
                        .foregroundColor(BrandColor.text)
                        .lineLimit(1)
                    Text(verbatim: subtitle)
                        .font(.brand(size: 15))
                        .foregroundColor(BrandColor.muted)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                VStack(alignment: .trailing, spacing: 6) {
                    Text(date, style: Calendar.current.isDateInToday(date) ? .time : .date)
                        .font(.brand(size: 12, weight: isNew ? .semibold : .regular))
                        .foregroundColor(isNew ? BrandColor.rust : BrandColor.faint)
                    if isNew {
                        Circle()
                            .fill(BrandColor.apricot)
                            .frame(width: 12, height: 12)
                            .accessibilityElement()
                            .accessibilityLabel(Text("brand.request.new", tableName: "Brand"))
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
            .frame(minHeight: 72)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// Always apricot, so a request never looks like a contact's forest note; the cut follows the
/// address, as on Android.
struct BrandRequestNote: View {
    /// 1, 2 or 3.
    let cut: Int
    let mark: String
    let size: CGFloat

    static func cut(for address: String) -> Int { BrandNoteView.variant(for: address) % 3 + 1 }

    static func mark(for name: String?) -> String {
        name?.trimmingCharacters(in: .whitespaces).first.map { String($0).uppercased() } ?? "?"
    }

    var body: some View {
        ZStack {
            Image("passmot_billet_abricot_\(cut)")
                .resizable()
                .scaledToFit()
                .rotationEffect(.degrees(-4))
            Text(verbatim: mark)
                .font(.brand(size: size * 0.4, weight: .bold))
                .foregroundColor(BrandColor.ink)
        }
        .frame(width: size, height: size)
        // The row already says how many or who.
        .accessibilityHidden(true)
    }
}
