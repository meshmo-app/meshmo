import SwiftUI

/// First-launch welcome: what Meshmo is, its terms of use, then the name people see.
/// Shown once; it only keeps the answer to the terms and the nickname, and never starts or
/// gates a service.
struct BrandOnboardingView: View {
    let onFinish: (String?) -> Void

    private enum Step: Int, CaseIterable { case welcome, terms, name }

    @State private var step = Step.welcome
    @State private var name = ""
    @FocusState private var nameFocused: Bool

    private var draft: BrandNicknameDraft { BrandNicknameDraft(name) }
    private let forest = BrandColor.forest

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            HStack(spacing: 8) {
                ForEach(Step.allCases, id: \.self) { dot in
                    Capsule()
                        .fill(dot == step ? forest : forest.opacity(0.25))
                        .frame(width: dot == step ? 24 : 8, height: 8)
                }
            }
            .accessibilityHidden(true)

            ScrollView {
                if step == .terms {
                    BrandTermsText(title: forest, note: BrandColor.mutedLight)
                } else {
                    page
                }
            }

            switch step {
            case .welcome: mainButton("brand.welcome.action") { step = .terms }
            case .terms:
                BrandTermsButtons(tint: forest, onTint: BrandColor.ivory) {
                    BrandTerms.accept()
                    step = .name
                    nameFocused = true
                }
            case .name:
                mainButton("brand.name.action", action: finish)
                    .disabled(draft.problem != nil)
                    .opacity(draft.problem != nil ? 0.5 : 1)
                Button { name = BrandNicknames.random(current: name) } label: {
                    Label {
                        Text("brand.name.random", tableName: "Brand")
                    } icon: {
                        Image(systemName: "dice")
                    }
                    .font(.body.weight(.semibold))
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .foregroundColor(forest)
                }
            }
        }
        .padding(24)
        .background(BrandColor.ivory.ignoresSafeArea())
        .environment(\.colorScheme, .light)
    }

    /// The welcome and the name: a drawing, a title and a text.
    private var page: some View {
        VStack(alignment: .leading, spacing: 16) {
            Group {
                if step == .welcome {
                    Image("passmot_illustration_mains_transmission")
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: .infinity, maxHeight: 220)
                } else {
                    BrandNameNote(name: draft.problem == nil ? name : "")
                        .frame(maxHeight: 196)
                        .frame(maxWidth: .infinity)
                        .padding(12)
                        // The ivory note needs a tinted backdrop to stand out from the ivory screen.
                        .background(RoundedRectangle(cornerRadius: 20).fill(forest.opacity(0.12)))
                }
            }
            .accessibilityHidden(true)
            Text(step == .welcome ? "brand.welcome.title" : "brand.name.title", tableName: "Brand")
                .font(.largeTitle.weight(.heavy))
                .foregroundColor(forest)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            Text(step == .welcome ? "brand.welcome.body" : "brand.name.body", tableName: "Brand")
                .font(.body)
                .foregroundColor(forest)
                .fixedSize(horizontal: false, vertical: true)
            if step == .name {
                TextField(String(localized: "brand.name.label", table: "Brand"), text: $name)
                    .textInputAutocapitalization(.words)
                    .autocorrectionDisabled()
                    .submitLabel(.done)
                    .focused($nameFocused)
                    .onSubmit(finish)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 52)
                    .background(RoundedRectangle(cornerRadius: 14).fill(Color.white))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(forest.opacity(0.3)))
                    .foregroundColor(forest)
                BrandNicknameFeedback(draft: draft)
            }
        }
    }

    private func mainButton(_ title: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title, tableName: "Brand")
                .font(.headline)
                .frame(maxWidth: .infinity, minHeight: 52)
                .foregroundColor(BrandColor.ivory)
                .background(Capsule().fill(forest))
        }
    }

    private func finish() {
        guard draft.problem == nil else { return }
        let trimmed = draft.value
        onFinish(trimmed.isEmpty ? nil : trimmed)
    }
}
