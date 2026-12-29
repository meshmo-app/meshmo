#if os(iOS)
import SwiftUI

/// The camera or the photo library, then the chosen photo to confirm: nothing leaves before.
struct BrandPhotoPicker: View {
    let sourceType: UIImagePickerController.SourceType
    let onDone: () -> Void
    @State private var chosen: UIImage?

    var body: some View {
        if let chosen {
            BrandPhotoConfirm(photo: chosen, onDone: onDone)
        } else {
            ImagePickerView(sourceType: sourceType) { image in
                if let image { chosen = image } else { onDone() }
            }
            .ignoresSafeArea()
        }
    }
}

/// The whole photo, before anything leaves the phone: the cross cancels, the arrow sends it with
/// the words typed under it, which follow in a message of their own.
struct BrandPhotoConfirm: View {
    let photo: UIImage
    let onDone: () -> Void
    @EnvironmentObject private var conversationUIModel: ConversationUIModel
    @EnvironmentObject private var privateConversationModel: PrivateConversationModel
    @State private var words = ""
    /// One tap, one photo, even while the screen goes away.
    @State private var sent = false
    @FocusState private var isWriting: Bool

    /// Nil in the public room.
    private var person: String? { privateConversationModel.selectedHeaderState?.displayName }

    var body: some View {
        VStack(spacing: 0) {
            header
            Image(uiImage: photo)
                .resizable()
                .scaledToFit()
                .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                .accessibilityLabel(Text("brand.photo.label", tableName: "Brand"))
                .padding(14)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .contentShape(Rectangle())
                .onTapGesture { isWriting = false }
            composer
        }
        .background(BrandColor.page.ignoresSafeArea())
    }

    private var header: some View {
        HStack(spacing: 12) {
            Button(action: onDone) {
                Image(systemName: "xmark")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundColor(BrandColor.ivory)
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("common.cancel"))
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: person.map { String.brandFormat("brand.photo.to_person", $0) }
                     ?? String.brandFormat("brand.photo.to_room", String(localized: "brand.room.title", table: "Brand")))
                    .font(.brand(size: 16, weight: .bold))
                    .foregroundColor(BrandColor.text)
                    .lineLimit(1)
                    .accessibilityAddTraits(.isHeader)
                Text(person == nil ? "brand.photo.public" : "brand.photo.private", tableName: "Brand")
                    .font(.brand(size: 12))
                    .foregroundColor(BrandColor.muted)
                    .lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 12)
        .brandForestHeader()
    }

    private var composer: some View {
        HStack(alignment: .bottom, spacing: 10) {
            TextField("", text: $words, prompt: Text("brand.photo.words", tableName: "Brand").foregroundColor(BrandColor.muted), axis: .vertical)
                .font(.brand(size: 16))
                .foregroundColor(BrandColor.text)
                .tint(BrandColor.accent)
                .lineLimit(1...5)
                .focused($isWriting)
                .accessibilityLabel(Text("brand.photo.words", tableName: "Brand"))
                .padding(.horizontal, 18)
                .padding(.vertical, 12)
                .frame(minHeight: 48)
                .background(RoundedRectangle(cornerRadius: 24, style: .continuous).fill(BrandColor.card))
                .overlay(
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .strokeBorder(isWriting ? BrandColor.accent : BrandColor.line, lineWidth: isWriting ? 2 : 1)
                )
            Button(action: send) {
                Image(systemName: "arrow.up")
                    .font(.system(size: 19, weight: .semibold))
                    .foregroundColor(BrandColor.onAccent)
                    .frame(width: 48, height: 48)
                    .background(Circle().fill(BrandColor.accent))
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(String(localized: "content.accessibility.send_message", comment: "Accessibility label for the send message button"))
        }
        .padding(.horizontal, 14)
        .padding(.top, 10)
        .padding(.bottom, 12)
    }

    private func send() {
        guard !sent else { return }
        sent = true
        conversationUIModel.sendPhoto(photo, words: words)
        onDone()
    }
}
#endif
