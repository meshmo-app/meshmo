import SwiftUI

/// One action on a torn paper note, revealed by swiping a conversation.
struct BrandPaperAction: Identifiable {
    let id: String
    let title: String
    let systemImage: String
    let note: String
    let ink: Color
    let action: () -> Void
}

/// Signal-like swipe for rows inside a ScrollView, where `.swipeActions` is unavailable:
/// dragging right reveals `leading`, dragging left reveals `trailing`. Only one row stays
/// open at a time through `openRowID`; a tap on an open row closes it. The row handles its
/// own tap (`onTap`) instead of wrapping a Button, so a swipe never opens the conversation.
struct BrandSwipeRow<Content: View>: View {
    let rowID: String
    @Binding var openRowID: String?
    let leading: [BrandPaperAction]
    let trailing: [BrandPaperAction]
    let background: Color
    let onTap: () -> Void
    @ViewBuilder let content: () -> Content

    @State private var offset: CGFloat = 0
    @State private var dragStart: CGFloat?
    /// When the last horizontal drag ended; a tap arriving with the same touch is ignored.
    @State private var lastDragEnd = Date.distantPast

    private let noteWidth: CGFloat = 92
    private let noteHeight: CGFloat = 66
    /// A tap this soon after a drag belongs to the drag.
    private let tapGuard: TimeInterval = 0.3
    private let settle = Animation.spring(response: 0.3, dampingFraction: 0.85)
    private var leadingWidth: CGFloat { CGFloat(leading.count) * (noteWidth + 4) + 8 }
    private var trailingWidth: CGFloat { CGFloat(trailing.count) * (noteWidth + 4) + 8 }

    var body: some View {
        ZStack {
            // Only the side being revealed is drawn, so no note peeks out on the other side.
            HStack(spacing: 4) {
                if offset > 0 {
                    ForEach(Array(leading.enumerated()), id: \.element.id) { index, action in note(action, index: index) }
                }
                Spacer(minLength: 0)
                if offset < 0 {
                    ForEach(Array(trailing.enumerated()), id: \.element.id) { index, action in note(action, index: index + 1) }
                }
            }
            .padding(.horizontal, 4)

            content()
                .contentShape(Rectangle())
                .background(background)
                .offset(x: offset)
                .onTapGesture {
                    guard dragStart == nil, Date().timeIntervalSince(lastDragEnd) > tapGuard else { return }
                    if offset != 0 { close() } else { onTap() }
                }
                .accessibilityAddTraits(.isButton)
                .accessibilityAction { onTap() }
                .simultaneousGesture(
                    DragGesture(minimumDistance: 10)
                        .onChanged { value in
                            guard dragStart != nil || abs(value.translation.width) > abs(value.translation.height) else { return }
                            let start = dragStart ?? offset
                            dragStart = start
                            offset = min(leadingWidth, max(-trailingWidth, start + value.translation.width))
                        }
                        .onEnded { _ in
                            guard dragStart != nil else { return }
                            dragStart = nil
                            lastDragEnd = Date()
                            withAnimation(settle) {
                                if offset > leadingWidth / 2 {
                                    offset = leadingWidth
                                } else if offset < -trailingWidth / 2 {
                                    offset = -trailingWidth
                                } else {
                                    offset = 0
                                }
                            }
                            if offset != 0 {
                                openRowID = rowID
                            } else if openRowID == rowID {
                                openRowID = nil
                            }
                        }
                )
        }
        .clipped()
        .onChange(of: openRowID) { newValue in
            if newValue != rowID && offset != 0 { close() }
        }
    }

    private func close() {
        withAnimation(settle) { offset = 0 }
        if openRowID == rowID { openRowID = nil }
    }

    private func note(_ action: BrandPaperAction, index: Int) -> some View {
        Button {
            close()
            action.action()
        } label: {
            VStack(spacing: 3) {
                Image(systemName: action.systemImage)
                    .font(.brand(size: 17, weight: .semibold))
                Text(verbatim: action.title)
                    .font(.brand(size: 12, weight: .bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    .padding(.horizontal, 6)
            }
            .foregroundColor(action.ink)
            .frame(width: noteWidth, height: noteHeight)
            .background(Image(action.note).resizable())
            .rotationEffect(.degrees(index % 2 == 0 ? -2 : 1.5))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(verbatim: action.title))
    }
}
