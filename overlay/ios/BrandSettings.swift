import SwiftUI

/// The user's name, at the top of the settings pane.
struct BrandNameSetting: View {
    @EnvironmentObject private var appChromeModel: AppChromeModel
    @State private var editing = false
    @State private var draft = ""

    @State private var reviewing = false
    private var parsed: BrandNicknameDraft { BrandNicknameDraft(draft, existing: appChromeModel.nickname) }

    private func save() {
        guard parsed.canSave else { return }
        appChromeModel.setNickname(parsed.value)
        appChromeModel.validateAndSaveNickname()
        reviewing = false
    }

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("brand.name.label", tableName: "Brand")
                    .font(.brand(size: 13))
                    .foregroundColor(.secondary)
                Text(verbatim: appChromeModel.nickname)
                    .font(.brand(size: 17, weight: .bold))
            }
            Spacer()
            Button {
                if !reviewing { draft = appChromeModel.nickname }
                editing = true
            } label: {
                Text("brand.settings.change", tableName: "Brand")
                    .font(.brand(size: 15, weight: .semibold))
            }
        }
        .alert(Text("brand.name.title", tableName: "Brand"), isPresented: $editing) {
            TextField(String(localized: "brand.name.label", table: "Brand"), text: $draft)
            Button(String(localized: "brand.name.continue", table: "Brand")) {
                if parsed.needsReview { reviewing = true } else { save() }
            }
            Button(String(localized: "brand.menu.cancel", table: "Brand"), role: .cancel) { reviewing = false }
        }
        if reviewing {
            VStack(alignment: .leading, spacing: 8) {
                if parsed.canSave { Text(verbatim: parsed.value).bold() }
                BrandNicknameFeedback(draft: parsed, requireName: true)
                if parsed.canSave {
                    Button(String(localized: "brand.menu.save", table: "Brand"), action: save)
                }
                Button(String(localized: "brand.menu.cancel", table: "Brand")) { reviewing = false }
            }
            .buttonStyle(.borderless)
        }
    }
}

struct BrandNicknameFeedback: View {
    let draft: BrandNicknameDraft
    var requireName = false

    var body: some View {
        VStack(alignment: .leading) {
            switch draft.problem {
            case .length:
                Text("brand.name.length", tableName: "Brand")
            case .announcement:
                Text("brand.name.bytes", tableName: "Brand")
            case nil:
                if requireName && draft.value.isEmpty {
                    Text("brand.name.empty", tableName: "Brand")
                }
                if draft.room != draft.value {
                    Text(verbatim: String(format: String(localized: "brand.name.room", table: "Brand"), draft.room))
                }
                if draft.roster != draft.value {
                    Text(verbatim: String(format: String(localized: "brand.name.roster", table: "Brand"), draft.roster))
                }
            }
        }
        .font(.footnote)
        .fixedSize(horizontal: false, vertical: true)
    }
}
