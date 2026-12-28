import SwiftUI

/// 2 phones joined by a short bar: what goes from phone to phone, over Bluetooth. Used in
/// place of the Bluetooth logo, a trademark licensed to members of the Bluetooth SIG.
struct BrandPhonesIcon: View {
    let size: CGFloat

    var body: some View {
        BrandPhones()
            .stroke(style: StrokeStyle(lineWidth: size / 12, lineCap: .round, lineJoin: .round))
            .frame(width: size, height: size)
    }
}

/// Drawn on a 24 x 24 grid, as the Android icon.
private struct BrandPhones: Shape {
    func path(in rect: CGRect) -> Path {
        let unit = min(rect.width, rect.height) / 24
        var path = Path()
        for x in [2.5, 14] {
            path.addRoundedRect(in: CGRect(x: x, y: 5, width: 7.5, height: 14), cornerSize: CGSize(width: 2, height: 2))
        }
        path.move(to: CGPoint(x: 10, y: 12))
        path.addLine(to: CGPoint(x: 14, y: 12))
        return path.applying(CGAffineTransform(translationX: rect.minX, y: rect.minY).scaledBy(x: unit, y: unit))
    }
}
