import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI

/// Meshmo's own QR code: round forest dots on white, rounded corner marks and the logo in
/// the middle. Error correction "Q" recovers a quarter of the code, far more than the logo
/// covers, while keeping bitchat's long verification code less dense than the highest level
/// would; dots stay dark on light, which every camera reads.
struct BrandQRCode: View {
    let data: String
    let size: CGFloat

    var body: some View {
        if let matrix = BrandQRMatrix.cached(data) {
            Canvas { context, canvasSize in
                draw(matrix, in: &context, side: canvasSize.width)
            }
            .frame(width: size, height: size)
            .overlay(logo(cell: size / CGFloat(matrix.count + 2 * BrandQRMatrix.quietZone), matrix: matrix))
            .accessibilityHidden(true)
        } else {
            RoundedRectangle(cornerRadius: 12)
                .stroke(BrandColor.line, lineWidth: 1)
                .frame(width: size, height: size)
        }
    }

    private func draw(_ matrix: BrandQRMatrix, in context: inout GraphicsContext, side: CGFloat) {
        let quiet = BrandQRMatrix.quietZone
        let cell = side / CGFloat(matrix.count + 2 * quiet)
        let forest = GraphicsContext.Shading.color(BrandColor.forest)
        context.fill(Path(roundedRect: CGRect(x: 0, y: 0, width: side, height: side), cornerRadius: cell * 3), with: .color(.white))
        let logoCells = matrix.logoCells
        for row in 0..<matrix.count {
            for column in 0..<matrix.count where matrix.isDark(row, column)
                && !matrix.isFinder(row, column) && !logoCells.contains(row, column) {
                let x = CGFloat(column + quiet) * cell, y = CGFloat(row + quiet) * cell
                context.fill(Path(ellipseIn: CGRect(x: x, y: y, width: cell, height: cell).insetBy(dx: cell * 0.04, dy: cell * 0.04)), with: forest)
            }
        }
        for (row, column) in matrix.finderOrigins {
            let x = CGFloat(column + quiet) * cell, y = CGFloat(row + quiet) * cell
            let outer = CGRect(x: x, y: y, width: cell * 7, height: cell * 7).insetBy(dx: cell / 2, dy: cell / 2)
            context.stroke(Path(roundedRect: outer, cornerRadius: cell * 1.8), with: forest, lineWidth: cell)
            let inner = CGRect(x: x + cell * 2, y: y + cell * 2, width: cell * 3, height: cell * 3)
            context.fill(Path(roundedRect: inner, cornerRadius: cell * 0.9), with: forest)
        }
    }

    private func logo(cell: CGFloat, matrix: BrandQRMatrix) -> some View {
        let side = CGFloat(matrix.logoCells.width) * cell - cell
        return Image("PassmotLogoOnForest")
            .resizable()
            .scaledToFit()
            .padding(side * 0.16)
            .frame(width: side, height: side)
            .background(RoundedRectangle(cornerRadius: side * 0.26).fill(BrandColor.forest))
    }
}

/// The modules of a QR code with error correction "Q" (about 25 % may be covered).
struct BrandQRMatrix {
    static let quietZone = 2
    let count: Int
    private let dark: [Bool]

    private static let renderer = CIContext()
    @MainActor private static var last: (text: String, matrix: BrandQRMatrix)?

    /// The code on screen is asked for at every redraw: the last one is kept.
    @MainActor
    static func cached(_ text: String) -> BrandQRMatrix? {
        if let last, last.text == text { return last.matrix }
        guard let matrix = BrandQRMatrix(text) else { return nil }
        last = (text, matrix)
        return matrix
    }

    init?(_ text: String) {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "Q"
        guard let image = filter.outputImage,
              let cg = Self.renderer.createCGImage(image, from: image.extent) else { return nil }
        let width = cg.width, height = cg.height
        var pixels = [UInt8](repeating: 0, count: width * height)
        guard let bitmap = CGContext(data: &pixels, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width,
                                     space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)
        else { return nil }
        bitmap.draw(cg, in: CGRect(x: 0, y: 0, width: width, height: height))
        // Core Image adds a light margin: keep only the code itself.
        var first = width, last = -1
        for row in 0..<height {
            for column in 0..<width where pixels[row * width + column] < 128 {
                first = min(first, column)
                last = max(last, column)
            }
        }
        guard last >= first else { return nil }
        count = last - first + 1
        var modules = [Bool](repeating: false, count: count * count)
        for row in 0..<count {
            for column in 0..<count {
                modules[row * count + column] = pixels[(row + first) * width + (column + first)] < 128
            }
        }
        dark = modules
    }

    func isDark(_ row: Int, _ column: Int) -> Bool { dark[row * count + column] }

    var finderOrigins: [(Int, Int)] { [(0, 0), (0, count - 7), (count - 7, 0)] }

    func isFinder(_ row: Int, _ column: Int) -> Bool {
        finderOrigins.contains { row >= $0.0 && row < $0.0 + 7 && column >= $0.1 && column < $0.1 + 7 }
    }

    /// The square left free for the logo: about a fifth of the side, so 4 % of the code,
    /// well under what correction level "Q" recovers.
    var logoCells: (start: Int, width: Int, contains: (Int, Int) -> Bool) {
        var width = max(7, count / 5)
        if (count - width) % 2 != 0 { width += 1 }
        let start = (count - width) / 2
        return (start, width, { row, column in
            row >= start && row < start + width && column >= start && column < start + width
        })
    }
}

