import SwiftUI

/// The user's name, at the top of the settings pane.
struct BrandNameSetting: View {
    @EnvironmentObject private var appChromeModel: AppChromeModel
    @State private var editing = false
    @State private var draft = ""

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
                draft = appChromeModel.nickname
                editing = true
            } label: {
                Text("brand.settings.change", tableName: "Brand")
                    .font(.brand(size: 15, weight: .semibold))
            }
        }
        .alert(Text("brand.name.title", tableName: "Brand"), isPresented: $editing) {
            TextField(String(localized: "brand.name.label", table: "Brand"), text: $draft)
            Button(String(localized: "brand.menu.save", table: "Brand")) {
                let name = draft.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { return }
                appChromeModel.setNickname(String(name.prefix(BrandNicknames.maxLength)))
                appChromeModel.validateAndSaveNickname()
            }
            Button(String(localized: "brand.menu.cancel", table: "Brand"), role: .cancel) {}
        }
    }
}
