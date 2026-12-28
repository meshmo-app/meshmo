import SwiftUI

/// The info page behind the "i" on home: the journey of a message in seven cards, the questions
/// people ask, then the symbols Meshmo's screens show.
struct BrandInfosView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var card = 0
    @State private var openQuestion: Int?
    /// Only the text part of a card grows with the text size; the drawing keeps its height.
    @ScaledMetric(relativeTo: .body) private var cardText: CGFloat = 190

    private let cards: [(drawing: BrandInfoDrawing.Kind, title: String, body: String)] = [
        (.bluetooth, "brand.info.card1", "brand.info.card1.body"),
        (.relays, "brand.info.card2", "brand.info.card2.body"),
        (.sealed, "brand.info.card3", "brand.info.card3.body"),
        (.antenna, "brand.info.card_antenna", "brand.info.card_antenna.body"),
        (.zones, "brand.info.card4", "brand.info.card4.body"),
        (.favorites, "brand.info.card5", "brand.info.card5.body"),
        (.wipe, "brand.info.card6", "brand.info.card6.body")
    ]

    /// Each answer may carry a yes/no stamp and one of the card drawings.
    private let questions: [(question: String, answer: String, stamp: Bool?, drawing: BrandInfoDrawing.Kind?)] = [
        ("brand.info.q1", "brand.info.a1", false, .bluetooth),
        ("brand.info.q2", "brand.info.a2", false, .sealed),
        ("brand.info.q3", "brand.info.a3", false, nil),
        ("brand.info.q4", "brand.info.a4", nil, .relays),
        ("brand.info.q5", "brand.info.a5", nil, .wipe),
        ("brand.info.q6", "brand.info.a6", true, nil)
    ]

    /// Only the symbols Meshmo's own screens show. No icon name for "Around me": its 2 phones.
    private let symbols: [(icon: String?, text: LocalizedStringKey)] = [
        (nil, "brand.info.symbol.mesh"),
        ("globe", "brand.info.symbol.internet"),
        ("lock.fill", "brand.info.symbol.encrypted"),
        ("star.fill", "brand.info.symbol.favorite"),
        ("pin.fill", "brand.info.symbol.pinned"),
        ("nosign", "brand.info.symbol.blocked")
    ]

    private let text = BrandColor.text

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                label("brand.info.journey").padding(.top, 4)
                TabView(selection: $card) {
                    ForEach(cards.indices, id: \.self) { index in
                        cardView(index).tag(index).padding(.horizontal, 16)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
                .frame(height: 160 + min(cardText, 380))
                dots

                label("brand.info.questions").padding(.top, 18)
                VStack(spacing: 10) {
                    ForEach(questions.indices, id: \.self) { questionView($0) }
                }
                .padding(.horizontal, 16)

                BrandSettingsSection("brand.info.symbols") {
                    LazyVGrid(columns: [GridItem(.flexible(), alignment: .leading), GridItem(.flexible(), alignment: .leading)], spacing: 4) {
                        ForEach(symbols.indices, id: \.self) { index in
                            HStack(spacing: 10) {
                                Group {
                                    if let icon = symbols[index].icon {
                                        Image(systemName: icon).font(.brand(size: 14))
                                    } else {
                                        BrandPhonesIcon(size: 18)
                                    }
                                }
                                .foregroundColor(BrandColor.accent)
                                .frame(width: 24)
                                .accessibilityHidden(true)
                                Text(symbols[index].text, tableName: "Brand")
                                    .font(.brand(size: 13))
                                    .foregroundColor(text)
                            }
                            .padding(.vertical, 5)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                }
            }
            .padding(.bottom, 32)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            BrandSettingsBand(title: "brand.info.title", onClose: { dismiss() })
        }
        .background(BrandColor.page.ignoresSafeArea())
    }

    private func label(_ key: LocalizedStringKey) -> some View {
        Text(key, tableName: "Brand")
            .font(.brand(size: 13, weight: .bold))
            .kerning(0.5)
            .textCase(.uppercase)
            .foregroundColor(BrandSettingsStyle.muted)
            .padding(.horizontal, 20)
            .padding(.bottom, 8)
            .accessibilityAddTraits(.isHeader)
    }

    private func cardView(_ index: Int) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            BrandInfoDrawing(kind: cards[index].drawing)
            Text(verbatim: String.brandFormat("brand.info.step", index + 1, cards.count))
                .font(.brand(size: 12, weight: .bold))
                .kerning(0.6)
                .textCase(.uppercase)
                .foregroundColor(BrandSettingsStyle.rust)
            Text(LocalizedStringKey(cards[index].title), tableName: "Brand")
                .font(.brand(size: 19, weight: .heavy))
                .foregroundColor(text)
                .fixedSize(horizontal: false, vertical: true)
            Text(LocalizedStringKey(cards[index].body), tableName: "Brand")
                .font(.brand(size: 14))
                .foregroundColor(BrandSettingsStyle.muted)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
        }
        .padding(14)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(RoundedRectangle(cornerRadius: 20).fill(BrandColor.card))
        .overlay(RoundedRectangle(cornerRadius: 20).stroke(BrandSettingsStyle.line, lineWidth: 1))
        .padding(.vertical, 4)
    }

    private var dots: some View {
        HStack(spacing: 6) {
            ForEach(cards.indices, id: \.self) { index in
                Capsule()
                    .fill(index == card ? BrandColor.accent : BrandColor.field)
                    .frame(width: index == card ? 22 : 8, height: 8)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 8)
        .animation(.easeInOut(duration: 0.2), value: card)
        .accessibilityHidden(true)
    }

    private func questionView(_ index: Int) -> some View {
        let item = questions[index]
        let isOpen = openQuestion == index
        return VStack(alignment: .leading, spacing: 10) {
            Button {
                withAnimation(.easeInOut(duration: 0.25)) { openQuestion = isOpen ? nil : index }
            } label: {
                HStack(alignment: .top, spacing: 10) {
                    Text(LocalizedStringKey(item.question), tableName: "Brand")
                        .font(.brand(size: 16, weight: .heavy))
                        .foregroundColor(text)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                    Spacer(minLength: 0)
                    if isOpen, let yes = item.stamp {
                        stamp(yes)
                    } else {
                        Image(systemName: "chevron.down")
                            .font(.brand(size: 14, weight: .bold))
                            .foregroundColor(BrandSettingsStyle.rust)
                            .rotationEffect(.degrees(isOpen ? 180 : 0))
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if isOpen {
                if let drawing = item.drawing {
                    BrandInfoDrawing(kind: drawing)
                }
                Text(LocalizedStringKey(item.answer), tableName: "Brand")
                    .font(.brand(size: 14))
                    .foregroundColor(BrandSettingsStyle.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
        .background(RoundedRectangle(cornerRadius: 18).fill(BrandColor.card))
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(BrandSettingsStyle.line, lineWidth: 1))
    }

    /// A rubber stamp, as on a letter: OUI in forest, NON in brick.
    private func stamp(_ yes: Bool) -> some View {
        let color = yes ? BrandColor.accent : Color.brandAdaptive(light: BrandColor.brick, dark: Color(red: 255/255, green: 138/255, blue: 128/255))
        return Text(yes ? "brand.info.yes" : "brand.info.no", tableName: "Brand")
            .font(.brand(size: 17, weight: .black))
            .kerning(1)
            .foregroundColor(color)
            .padding(.horizontal, 8)
            .padding(.vertical, 1)
            .overlay(RoundedRectangle(cornerRadius: 6).stroke(color, lineWidth: 3))
            .rotationEffect(.degrees(-10))
            .padding(.trailing, 4)
    }
}

/// The small drawings of the info page, drawn in a 250 × 120 space and scaled to fit.
struct BrandInfoDrawing: View {
    enum Kind { case bluetooth, relays, sealed, antenna, zones, favorites, wipe }
    let kind: Kind

    // The drawings keep their light colors in dark mode.
    private let forest = BrandColor.forest
    private let apricot = BrandColor.apricot
    private let ivory = BrandColor.ivory
    private let rust = BrandColor.rustLight
    private let pale = BrandColor.paleLight
    private let sand = BrandColor.sand
    private let ink = BrandColor.ink

    @ViewBuilder
    var body: some View {
        if kind == .wipe {
            BrandInfoWipeScene()
        } else {
            canvas
        }
    }

    private var canvas: some View {
        Canvas { ctx, size in
            ctx.scaleBy(x: size.width / 250, y: size.height / 120)
            ctx.fill(Path(roundedRect: CGRect(x: 0, y: 0, width: 250, height: 120), cornerRadius: 12), with: .color(pale))
            switch kind {
            case .bluetooth: bluetooth(&ctx)
            case .relays: relays(&ctx)
            case .sealed: sealed(&ctx)
            case .antenna: antenna(&ctx)
            case .zones: zones(&ctx)
            case .favorites: favorites(&ctx)
            case .wipe: break
            }
        }
        .aspectRatio(250 / 120, contentMode: .fit)
        .accessibilityHidden(true)
    }

    private func phone(_ ctx: inout GraphicsContext, _ x: CGFloat, _ y: CGFloat, _ w: CGFloat = 26, _ h: CGFloat = 44) {
        ctx.fill(Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: w * 0.23), with: .color(forest))
    }

    private func dashed(_ ctx: inout GraphicsContext, _ path: Path, _ color: Color, width: CGFloat = 2.5, dash: [CGFloat] = [4, 4]) {
        ctx.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: width, lineCap: .round, dash: dash))
    }

    private func label(_ ctx: inout GraphicsContext, _ key: String, at point: CGPoint, color: Color, anchor: UnitPoint = .center, bold: Bool = false) {
        let text = Text(LocalizedStringKey(key), tableName: "Brand").font(.system(size: 10, weight: bold ? .bold : .regular)).foregroundColor(color)
        ctx.draw(text, at: point, anchor: anchor)
    }

    private func bluetooth(_ ctx: inout GraphicsContext) {
        phone(&ctx, 50, 36)
        phone(&ctx, 174, 36)
        var waves = Path()
        waves.move(to: CGPoint(x: 84, y: 52)); waves.addQuadCurve(to: CGPoint(x: 84, y: 64), control: CGPoint(x: 92, y: 58))
        waves.move(to: CGPoint(x: 92, y: 46)); waves.addQuadCurve(to: CGPoint(x: 92, y: 70), control: CGPoint(x: 106, y: 58))
        waves.move(to: CGPoint(x: 166, y: 52)); waves.addQuadCurve(to: CGPoint(x: 166, y: 64), control: CGPoint(x: 158, y: 58))
        waves.move(to: CGPoint(x: 158, y: 46)); waves.addQuadCurve(to: CGPoint(x: 158, y: 70), control: CGPoint(x: 144, y: 58))
        ctx.stroke(waves, with: .color(apricot), style: StrokeStyle(lineWidth: 3, lineCap: .round))
        var note = ctx
        note.translateBy(x: 125, y: 55)
        note.rotate(by: .degrees(-6))
        note.fill(Path(roundedRect: CGRect(x: -17, y: -11, width: 34, height: 22), cornerRadius: 3), with: .color(apricot))
    }

    private func relays(_ ctx: inout GraphicsContext) {
        let center = CGPoint(x: 110, y: 64)
        dashed(&ctx, Path(ellipseIn: CGRect(x: center.x - 50, y: center.y - 50, width: 100, height: 100)), sand, width: 1.2, dash: [4, 6])
        let inner = Path(ellipseIn: CGRect(x: center.x - 28, y: center.y - 28, width: 56, height: 56))
        ctx.fill(inner, with: .color(ivory))
        ctx.stroke(inner, with: .color(forest), lineWidth: 1.2)
        ctx.fill(Path(ellipseIn: CGRect(x: center.x - 13, y: center.y - 13, width: 26, height: 26)), with: .color(forest))
        label(&ctx, "brand.info.draw.you", at: center, color: ivory, bold: true)
        phone(&ctx, 140, 44, 10, 16)
        phone(&ctx, 204, 82, 10, 16)
        phone(&ctx, 46, 20, 10, 16)
        var hops = Path()
        hops.move(to: CGPoint(x: 150, y: 54)); hops.addQuadCurve(to: CGPoint(x: 206, y: 80), control: CGPoint(x: 194, y: 58))
        hops.move(to: CGPoint(x: 98, y: 52)); hops.addQuadCurve(to: CGPoint(x: 58, y: 30), control: CGPoint(x: 72, y: 32))
        dashed(&ctx, hops, apricot, width: 2)
        label(&ctx, "brand.info.draw.range", at: CGPoint(x: 110, y: 103), color: forest)
        label(&ctx, "brand.info.draw.relay", at: CGPoint(x: 209, y: 108), color: rust, bold: true)
    }

    private func sealed(_ ctx: inout GraphicsContext) {
        phone(&ctx, 30, 36)
        phone(&ctx, 194, 36)
        var line = Path()
        line.move(to: CGPoint(x: 62, y: 58)); line.addLine(to: CGPoint(x: 188, y: 58))
        dashed(&ctx, line, apricot, width: 3, dash: [6, 6])
        var shackle = Path()
        shackle.move(to: CGPoint(x: 115, y: 46)); shackle.addLine(to: CGPoint(x: 115, y: 38))
        shackle.addCurve(to: CGPoint(x: 135, y: 38), control1: CGPoint(x: 115, y: 25), control2: CGPoint(x: 135, y: 25))
        shackle.addLine(to: CGPoint(x: 135, y: 46))
        ctx.stroke(shackle, with: .color(rust), lineWidth: 4)
        ctx.fill(Path(roundedRect: CGRect(x: 105, y: 44, width: 40, height: 30), cornerRadius: 6), with: .color(rust))
    }

    /// A phone linked to its radio box, whose waves go far (Android: InfoPainter.antenna).
    private func antenna(_ ctx: inout GraphicsContext) {
        phone(&ctx, 18, 38)
        var link = Path()
        link.move(to: CGPoint(x: 51, y: 60)); link.addLine(to: CGPoint(x: 79, y: 60))
        dashed(&ctx, link, forest, width: 2.5, dash: [1, 6])
        ctx.fill(Path(roundedRect: CGRect(x: 86, y: 44, width: 34, height: 36), cornerRadius: 5), with: .color(apricot))
        ctx.fill(Path(roundedRect: CGRect(x: 92, y: 51, width: 22, height: 12), cornerRadius: 2), with: .color(ink))
        var mast = Path()
        mast.move(to: CGPoint(x: 112, y: 44)); mast.addLine(to: CGPoint(x: 112, y: 20))
        ctx.stroke(mast, with: .color(ink), style: StrokeStyle(lineWidth: 3, lineCap: .round))
        ctx.fill(Path(ellipseIn: CGRect(x: 108, y: 14, width: 8, height: 8)), with: .color(ink))
        var waves = Path()
        waves.move(to: CGPoint(x: 132, y: 48)); waves.addQuadCurve(to: CGPoint(x: 132, y: 72), control: CGPoint(x: 144, y: 60))
        waves.move(to: CGPoint(x: 144, y: 39)); waves.addQuadCurve(to: CGPoint(x: 144, y: 81), control: CGPoint(x: 162, y: 60))
        waves.move(to: CGPoint(x: 156, y: 30)); waves.addQuadCurve(to: CGPoint(x: 156, y: 90), control: CGPoint(x: 178, y: 60))
        ctx.stroke(waves, with: .color(forest), style: StrokeStyle(lineWidth: 3, lineCap: .round))
        label(&ctx, "brand.info.draw.far", at: CGPoint(x: 213, y: 60), color: rust, bold: true)
    }

    private func zones(_ ctx: inout GraphicsContext) {
        dashed(&ctx, Path(roundedRect: CGRect(x: 20, y: 14, width: 210, height: 92), cornerRadius: 10), sand, width: 1.2, dash: [4, 5])
        dashed(&ctx, Path(roundedRect: CGRect(x: 60, y: 30, width: 130, height: 60), cornerRadius: 8), rust, width: 1.2, dash: [4, 5])
        ctx.fill(Path(roundedRect: CGRect(x: 98, y: 46, width: 54, height: 28), cornerRadius: 6), with: .color(apricot))
        ctx.fill(Path(ellipseIn: CGRect(x: 119, y: 54, width: 12, height: 12)), with: .color(forest))
        label(&ctx, "brand.info.draw.region", at: CGPoint(x: 28, y: 22), color: sand, anchor: .leading)
        label(&ctx, "brand.info.draw.city", at: CGPoint(x: 67, y: 38), color: rust, anchor: .leading)
        label(&ctx, "brand.info.draw.neighborhood", at: CGPoint(x: 125, y: 82), color: ink)
    }

    private func favorites(_ ctx: inout GraphicsContext) {
        phone(&ctx, 40, 44)
        phone(&ctx, 184, 44)
        for x in [53.0, 197.0] {
            ctx.draw(Text(Image(systemName: "star.fill")).font(.system(size: 13)).foregroundColor(rust), at: CGPoint(x: x, y: 32))
        }
        ctx.fill(Path(ellipseIn: CGRect(x: 91, y: 27, width: 68, height: 34)), with: .color(apricot))
        var links = Path()
        links.move(to: CGPoint(x: 70, y: 66)); links.addQuadCurve(to: CGPoint(x: 108, y: 56), control: CGPoint(x: 96, y: 72))
        links.move(to: CGPoint(x: 180, y: 66)); links.addQuadCurve(to: CGPoint(x: 142, y: 56), control: CGPoint(x: 154, y: 72))
        dashed(&ctx, links, apricot)
    }
}

/// The home band in miniature, with rings around the logo: three quick taps there erase everything.
private struct BrandInfoWipeScene: View {
    private let forest = BrandColor.forest
    private let apricot = BrandColor.apricot
    private let ivory = BrandColor.ivory
    private let brick = BrandColor.brick
    private let pale = BrandColor.paleLight

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Spacer(minLength: 0)
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    Image("PassmotLogoOnForest")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 34, height: 27)
                        .background(rings)
                    Text("brand.home.title", tableName: "Brand")
                        .font(.system(size: 17, weight: .heavy))
                        .foregroundColor(ivory)
                        .lineLimit(1)
                        .fixedSize()
                    Spacer(minLength: 4)
                    Image(systemName: "info.circle")
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(ivory)
                    Image(systemName: "gearshape.fill")
                        .font(.system(size: 13))
                        .foregroundColor(ivory)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .background(TopRoundedRectangle(radius: 10).fill(forest))
                Image("passmot_bandeau_bord")
                    .resizable(resizingMode: .tile)
                    .frame(height: 12)
                    .padding(.top, -1)
            }
            .padding(.horizontal, 12)

            HStack(spacing: 6) {
                Image(systemName: "arrow.turn.left.up")
                    .font(.system(size: 13, weight: .bold))
                Text("brand.info.draw.wipe", tableName: "Brand")
                    .font(.system(size: 13, weight: .heavy))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .foregroundColor(brick)
            .padding(.leading, 24)
            .padding(.top, 8)
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .frame(height: 156)
        .background(RoundedRectangle(cornerRadius: 12).fill(pale))
        .accessibilityHidden(true)
    }

    /// Rings centered on the logo, where the three taps go.
    private var rings: some View {
        ZStack {
            ForEach([(40.0, 1.0), (54.0, 0.6), (68.0, 0.3)], id: \.0) { size, opacity in
                Circle()
                    .stroke(apricot.opacity(opacity), lineWidth: 2)
                    .frame(width: size, height: size)
            }
        }
    }
}

/// A rectangle rounded at the top only, so the torn edge can hang from its bottom.
private struct TopRoundedRectangle: Shape {
    let radius: CGFloat

    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX, y: rect.maxY))
        path.addLine(to: CGPoint(x: rect.minX, y: rect.minY + radius))
        path.addQuadCurve(to: CGPoint(x: rect.minX + radius, y: rect.minY), control: CGPoint(x: rect.minX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX - radius, y: rect.minY))
        path.addQuadCurve(to: CGPoint(x: rect.maxX, y: rect.minY + radius), control: CGPoint(x: rect.maxX, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.maxX, y: rect.maxY))
        path.closeSubpath()
        return path
    }
}
