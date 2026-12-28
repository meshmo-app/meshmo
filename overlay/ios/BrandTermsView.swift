import SwiftUI

/// The terms of use, over the whole app, for a person who installed Meshmo before the app asked
/// for them. Nothing once they are accepted.
struct BrandTermsGate: View {
    @AppStorage(BrandTerms.key) private var accepted = 0

    var body: some View {
        if accepted < BrandTerms.version, !AppRuntime.brandDemo {
            VStack(alignment: .leading, spacing: 20) {
                ScrollView { BrandTermsText(title: BrandColor.text, note: BrandColor.muted) }
                BrandTermsButtons(tint: BrandColor.accent, onTint: BrandColor.onAccent) { BrandTerms.accept() }
            }
            .padding(24)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(BrandColor.page.ignoresSafeArea())
            .accessibilityAddTraits(.isModal)
        }
    }
}

struct BrandTermsText: View {
    let title: Color
    let note: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("brand.settings.terms", tableName: "Brand")
                .font(.largeTitle.weight(.heavy))
                .foregroundColor(title)
                .accessibilityAddTraits(.isHeader)
            Text("brand.terms.once", tableName: "Brand")
                .font(.body)
                .foregroundColor(note)
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// "Read the terms" opens them on the website; the other button accepts them.
struct BrandTermsButtons: View {
    let tint: Color
    let onTint: Color
    let onAccept: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            Link(destination: BrandSite.url(BrandSite.termsPath)) {
                Text("brand.terms.read", tableName: "Brand")
                    .font(.headline)
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .foregroundColor(tint)
                    .background(Capsule().stroke(tint, lineWidth: 1.5))
                    .contentShape(Capsule())
            }
            Button(action: onAccept) {
                Text("brand.terms.accept", tableName: "Brand")
                    .font(.headline)
                    .frame(maxWidth: .infinity, minHeight: 52)
                    .foregroundColor(onTint)
                    .background(Capsule().fill(tint))
            }
        }
    }
}
