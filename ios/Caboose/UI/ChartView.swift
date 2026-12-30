import SwiftUI

/// How one person looks at one chart. It is not saved with the chat.
struct ChartLook: Equatable {
    var table = false, order = Card.Chart.Order.given, hidden = Set<Int>(), at: Int?
    /// The same way twice turns the order round.
    mutating func byValue() { if case .value(let down) = order { order = .value(down: !down) } else { order = .value(down: true) } }
    mutating func byName() { if case .name(let down) = order { order = .name(down: !down) } else { order = .name(down: false) } }
}

/// A chart of docs/architecture/generative-ui.md. Names go down the side with their value beside them, time goes from left to right.
struct ChartView: View {
    let chart: Card.Chart
    var source: String? = "From the assistant"
    @State private var look = ChartLook()
    @State private var large = false
    var body: some View {
        CardFrame(card: .chart(chart), source: source) { ChartBody(chart: chart, look: $look, whole: false); SortChips(chart: chart, look: $look) } actions: {
            Button(look.table ? "Chart" : "Table") { look.table.toggle() }.buttonStyle(WordButton(color: Ink.text))
            Button("Large") { large = true }.buttonStyle(WordButton(color: Ink.text))
        }
        .viewerUnderLock(isPresented: $large) { LargeChart(chart: chart, look: $look) }
    }
}

struct LargeChart: View {
    let chart: Card.Chart
    @Binding var look: ChartLook
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dynamicTypeSize) private var type
    @State private var width: CGFloat = 360
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) { page; SortChips(chart: chart, look: $look) }.padding(16).onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
            }
            .grounded()
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) }
                ToolbarItem { Button(look.table ? "Chart" : "Table") { look.table.toggle() }.tint(Ink.text) }
                // What is shared is what is seen, with its title. It is drawn when somebody shares it and is in no file of the app.
                ToolbarItem(placement: .primaryAction) { ShareLink(item: ChartPicture(draw: draw), preview: SharePreview(title)) { Label("Share", systemImage: "square.and.arrow.up") }.tint(Ink.text) }
            }
        }
    }
    private var title: String { chart.head.title.isEmpty ? "Chart" : chart.head.title }
    @ViewBuilder private var page: some View {
        if !chart.head.title.isEmpty { Text(chart.head.title).voice(.title).accessibilityAddTraits(.isHeader) }
        ChartBody(chart: chart, look: $look, whole: true)
    }
    private func draw() -> Data? { ChartPicture.png(VStack(alignment: .leading, spacing: 12) { page }.padding(16), width: width, background: Ink.ground, scheme, type) }
}

extension EnvironmentValues {
    /// For a picture of a chart, which nobody can tap.
    @Entry fileprivate var still = false
}

struct ChartPicture: Transferable {
    let draw: @MainActor @Sendable () -> Data?
    /// For paper: dark on white and without a title, which stands above it as text.
    @MainActor static func png(_ c: Card.Chart, width: CGFloat) -> Data? { png(ChartBody(chart: c, look: .constant(ChartLook()), whole: true), width: width, background: .white, .light, .large) }
    @MainActor fileprivate static func png(_ page: some View, width: CGFloat, background: Color, _ scheme: ColorScheme, _ type: DynamicTypeSize) -> Data? {
        let r = ImageRenderer(content: page.frame(width: width, alignment: .leading).background(background).environment(\.colorScheme, scheme).environment(\.dynamicTypeSize, type).environment(\.still, true))
        r.scale = 3
        return r.uiImage?.pngData()
    }
    static var transferRepresentation: some TransferRepresentation { DataRepresentation(exportedContentType: .png) { p in guard let d = await p.draw() else { throw CocoaError(.fileWriteUnknown) }; return d }.suggestedFileName("Chart.png") }
}

private extension Card.Chart {
    /// The names go down the side, so they can be sorted.
    var down: Bool { kind == .pie || kind == .range || (kind == .bar && !ChartData.ordered(x)) }
    func shown(_ look: ChartLook) -> [Int] { series.indices.filter { !look.hidden.contains($0) } }
    /// The values at `i` of every series that is shown, in words.
    func read(_ i: Int, _ shown: [Int]) -> String {
        kind == .range || kind == .pie ? value(i, 0) : shown.map { (series.count > 1 ? name($0) + " " : "") + value(i, $0) }.joined(separator: ", ")
    }
}

private struct ChartBody: View {
    let chart: Card.Chart
    @Binding var look: ChartLook
    let whole: Bool
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if look.table {
            let t = chart.table()
            CardTable(cols: t.cols, rows: t.rows, right: Set(1..<t.cols.count), whole: whole, turns: false)
        } else {
            if chart.series.count > 1, chart.kind != .range { Wrap(gap: 14) { ForEach(chart.series.indices, id: \.self, content: name) } }
            // Large text leaves no room for names under the bars, so they stand above them.
            if chart.down || (chart.kind == .bar && type.isAccessibilitySize) { SideBars(chart: chart, look: $look, whole: whole) } else { Plot(chart: chart, look: $look, whole: whole) }
        }
    }
    /// Its mark looks like its bars or its line, so the names can be told apart without colour. A tap hides it, but never the last one.
    private func name(_ s: Int) -> some View {
        let on = !look.hidden.contains(s)
        return Button { if on, look.hidden.count + 1 < chart.series.count { look.hidden.insert(s) } else { look.hidden.remove(s) } } label: {
            HStack(spacing: 8) {
                Canvas { c, size in
                    let ink = Mark.ink(s, on), box = CGRect(origin: .zero, size: size)
                    switch chart.kind {
                    case .line: c.stroke(Path { $0.move(to: CGPoint(x: 0, y: box.midY)); $0.addLine(to: CGPoint(x: box.maxX, y: box.midY)) }, with: .color(ink), style: Mark.line(s))
                    case .point: Mark.point(c, s, ink, CGPoint(x: box.midX, y: box.midY))
                    default: Mark.bar(c, s, ink, box)
                    }
                }
                .frame(width: 22, height: 12).accessibilityHidden(true)
                Text(chart.name(s)).strikethrough(!on).voice(.small, on ? Ink.text : Ink.faint)
            }
            .target()
        }
        .buttonStyle(.plain).accessibilityAddTraits(.isToggle).accessibilityValue(on ? "On" : "Off")
    }
}

/// Red first, then neutral: a chart is no place for the colours of the lamps. The second series is broken or square and the third an outline, so
/// nothing is told by colour alone.
private enum Mark {
    static func ink(_ s: Int, _ on: Bool = true) -> Color { on ? [Ink.red, Ink.text, Ink.soft][s] : Ink.edge }
    static func line(_ s: Int) -> StrokeStyle { StrokeStyle(lineWidth: 3, dash: [[], [9, 5], [2, 4]][s]) }
    static func bar(_ c: GraphicsContext, _ s: Int, _ ink: Color, _ r: CGRect) {
        if s < 2 { c.fill(Path(r), with: .color(ink)) } else { c.stroke(Path(r.insetBy(dx: min(1, r.width / 2), dy: min(1, r.height / 2))), with: .color(ink), lineWidth: 2) }
    }
    static func point(_ c: GraphicsContext, _ s: Int, _ ink: Color, _ at: CGPoint, big: Bool = false) {
        let r = big ? 7.0 : 4.0, box = CGRect(x: at.x - r, y: at.y - r, width: r * 2, height: r * 2)
        switch s { case 0: c.fill(Path(ellipseIn: box), with: .color(ink)); case 1: c.fill(Path(box), with: .color(ink)); default: c.stroke(Path(ellipseIn: box), with: .color(ink), lineWidth: 2) }
    }
}

private struct SortChips: View {
    let chart: Card.Chart
    @Binding var look: ChartLook
    var body: some View {
        if !look.table, chart.down, chart.x.count > 2 {
            Wrap {
                if case .value(let down) = look.order { chip("By value", down, "Highest first", "Lowest first") { look.byValue() } } else { chip("By value", nil) { look.byValue() } }
                if case .name(let down) = look.order { chip("By name", down, "Z to A", "A to Z") { look.byName() } } else { chip("By name", nil) { look.byName() } }
            }
        }
    }
    private func chip(_ label: String, _ down: Bool?, _ first: String = "", _ last: String = "", _ act: @escaping () -> Void) -> some View {
        Chip(text: label, icon: down.map { $0 ? "arrow.down" : "arrow.up" }, on: down != nil, action: act).accessibilityLabel(label).accessibilityValue(down.map { $0 ? first : last } ?? "Not sorted")
    }
}

// MARK: Names down the side

private struct SideBars: View {
    let chart: Card.Chart
    @Binding var look: ChartLook
    let whole: Bool
    private static let most = 8
    @State private var all = false
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let shown = chart.shown(look), order = chart.order(look.order, hidden: look.hidden), scale = scale(shown)
        VStack(alignment: .leading, spacing: 0) {
            ForEach(whole || all ? order : Array(order.prefix(Self.most)), id: \.self) { i in row(i, shown, scale) }
            // A bar from 10 to 20 says nothing without the ends of what it lies on.
            if chart.kind == .range {
                HStack { Text(end(scale.lo)); Spacer(minLength: 8); Text(end(scale.hi)) }.voice(.monoSmall, Ink.faint)
            }
            if !whole, !all, order.count > Self.most { Button("Show all \(order.count)") { all = true }.buttonStyle(WordButton()) }
        }
    }
    private func end(_ v: Double) -> String { ChartNumbers.with(ChartNumbers.text(v, min(ChartNumbers.decimals(chart.numbers), v == v.rounded() ? 0 : 2)), chart.unit) }
    private func scale(_ shown: [Int]) -> ChartScale {
        let v = shown.flatMap { chart.series[$0].y.compactMap(\.self) }
        if chart.kind == .pie { return ChartScale(lo: 0, hi: v.reduce(0, +)) }
        // The longest bar fills the line: each has its value beside it, so there are no steps to round to.
        if chart.kind == .bar, v.contains(where: { $0 != 0 }) { return ChartScale(lo: min(0, v.min()!), hi: max(0, v.max()!)) }
        return ChartScale(v, base: chart.kind == .bar)
    }
    /// How far it is from the lowest one, for each series.
    private func compared(_ i: Int, _ shown: [Int]) -> [String] {
        shown.compactMap { s in
            let a = chart.against(i, s)
            return a.isEmpty ? nil : shown.count == 1 ? a : "\(chart.name(s)): \(a)"
        }
    }
    private func row(_ i: Int, _ shown: [Int], _ scale: ChartScale) -> some View {
        let on = look.at == i, one = chart.series.count == 1 || chart.kind == .range, said = chart.read(i, shown)
        let more = on ? compared(i, shown) : [], spoken = ([chart.x[i] + ", " + said] + more).joined(separator: ". ")
        return Button { look.at = on ? nil : i } label: {
            VStack(alignment: .leading, spacing: 5) {
                let l = type.isAccessibilitySize || said.count > 18 ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
                l {
                    Text(chart.x[i]).voice(.small).frame(maxWidth: .infinity, alignment: .leading)
                    if one { Text(said).voice(.smallStrong).monospacedDigit() }
                }
                ForEach(chart.kind == .range ? [0] : shown, id: \.self) { s in
                    if !one { Text(chart.value(i, s)).voice(.small, Ink.soft).monospacedDigit() }
                    // Only the bars step back, the numbers stay easy to read.
                    Canvas { c, size in bar(c, size, i, s, scale) }.frame(height: 10).opacity(look.at != nil && !on ? 0.45 : 1)
                }
                ForEach(more, id: \.self) { Text($0).voice(.small, Ink.soft) }
            }
            .multilineTextAlignment(.leading).padding(.vertical, 7).frame(minHeight: 48).contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(spoken).accessibilityAddTraits(on ? .isSelected : []).accessibilityHint(chart.kind == .bar ? "Compares it with the lowest" : "")
    }
    private func bar(_ c: GraphicsContext, _ size: CGSize, _ i: Int, _ s: Int, _ scale: ChartScale) {
        func x(_ v: Double) -> Double { scale.at(v) * size.width }
        func box(_ from: Double, _ to: Double, _ least: Double) -> CGRect { CGRect(x: min(from, size.width - least), y: 0, width: max(to - from, least), height: size.height) }
        if chart.kind != .bar { c.fill(Path(CGRect(origin: .zero, size: size)), with: .color(Ink.raised)) }
        if chart.kind == .range {
            let a = chart.series[0].y[i], b = chart.series[1].y[i]
            if let from = a ?? b, let to = b ?? a { Mark.bar(c, 0, Mark.ink(0), box(x(from), x(to), 3)) }
        } else if let v = chart.series[s].y[i] { Mark.bar(c, s, Mark.ink(s), box(min(x(0), x(v)), max(x(0), x(v)), v == 0 ? 1 : 2)) }
    }
}

// MARK: From left to right

private struct Plot: View {
    let chart: Card.Chart
    @Binding var look: ChartLook
    let whole: Bool
    @ScaledMetric(relativeTo: .caption) private var small = 12
    @State private var width: CGFloat = 320
    @Environment(\.still) private var still
    @Environment(\.dynamicTypeSize) private var type
    private var lines: Int { (chart.series.count > 1 ? 2 : 1) * (type.isAccessibilitySize ? 2 : 1) }

    var body: some View {
        let shown = chart.shown(look), scale = ChartScale(shown.flatMap { chart.series[$0].y.compactMap(\.self) }, base: chart.kind == .bar), d = ChartNumbers.decimals(scale.steps)
        let read = look.at.map { "\(chart.x[$0]): \(chart.read($0, shown))" }
        VStack(alignment: .leading, spacing: 8) {
            // It has its place before anything is picked, so the chart does not move under the finger.
            if read != nil || !still { Text(read ?? "Tap or drag to read a value.").voice(read == nil ? .small : .smallStrong, read == nil ? Ink.faint : Ink.text).lineLimit(lines...(lines + 6)) }
            Canvas { c, size in draw(c, size, shown, scale, d) }
                .frame(height: (whole ? 360 : 200) + small * 2)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
                .contentShape(.rect)
                .onTapGesture { look.at = nearest($0.x, scale, d) }
                .gesture(SidewaysPan { look.at = nearest($0, scale, d) })
                .accessibilityElement().accessibilityLabel(Cards.summary(.chart(chart))).accessibilityValue(read ?? "No value picked")
                .accessibilityAdjustableAction { way in look.at = min(chart.x.count - 1, max(0, (look.at ?? -1) + (way == .increment ? 1 : -1))) }
            if !chart.unit.isEmpty || !scale.zero {
                Text([chart.unit.isEmpty ? "" : "In \(chart.unit).", scale.zero ? "" : "The scale starts at \(ChartNumbers.text(scale.lo, d)), not at 0."].filter { !$0.isEmpty }.joined(separator: " ")).voice(.small, Ink.faint)
            }
        }
    }

    /// For points, what stands along the bottom is a number too.
    private var along: (values: [Double], scale: ChartScale)? {
        guard chart.kind == .point else { return nil }
        let v = chart.x.map { ChartNumbers.one($0) ?? 0 }
        return (v, ChartScale(v, base: false))
    }
    /// The room for the numbers at the side. They are in a face whose signs are all as wide.
    private func side(_ scale: ChartScale, _ d: Int) -> CGFloat { CGFloat(scale.steps.map { ChartNumbers.text($0, d).count }.max() ?? 1) * small * 0.6 + 8 }
    /// The last point stands on the edge of its scale, so there is room for half of it.
    private var edge: CGFloat { chart.kind == .point ? 8 : 0 }
    private func place(_ i: Int, _ side: CGFloat, _ width: CGFloat) -> CGFloat { side + (width - edge - side) * (along.map { $0.scale.at($0.values[i]) } ?? (Double(i) + 0.5) / Double(chart.x.count)) }
    private func nearest(_ x: CGFloat, _ scale: ChartScale, _ d: Int) -> Int? { let s = side(scale, d); return chart.x.indices.min { abs(place($0, s, width) - x) < abs(place($1, s, width) - x) } }

    private func draw(_ c: GraphicsContext, _ size: CGSize, _ shown: [Int], _ scale: ChartScale, _ d: Int) {
        let side = side(scale, d), w = size.width, h = size.height - small * 2, top = small, n = chart.x.count, band = (w - side) / Double(n)
        func y(_ v: Double) -> CGFloat { h - scale.at(v) * (h - top) }
        func words(_ s: String) -> GraphicsContext.ResolvedText { c.resolve(Text(s).font(Face.mono(small)).foregroundStyle(Ink.soft)) }
        func stroke(_ a: CGPoint, _ b: CGPoint, _ ink: Color, _ style: StrokeStyle) { c.stroke(Path { $0.move(to: a); $0.addLine(to: b) }, with: .color(ink), style: style) }
        for v in scale.steps {
            stroke(CGPoint(x: side, y: y(v)), CGPoint(x: w, y: y(v)), v == 0 || v == scale.steps.first ? Ink.faint : Ink.line, StrokeStyle(lineWidth: v == 0 ? 2 : 1))
            c.draw(words(ChartNumbers.text(v, d)), at: CGPoint(x: side - 8, y: y(v)), anchor: .trailing)
        }
        if let ref = chart.reference {
            let ry = y(ref)
            if ry >= top && ry <= h {
                let path = Path { p in p.move(to: CGPoint(x: side, y: ry)); p.addLine(to: CGPoint(x: w, y: ry)) }
                c.stroke(path, with: .color(Ink.amber), style: StrokeStyle(lineWidth: 2, dash: [5, 4]))
            }
        }
        if let i = look.at {
            if chart.kind == .bar { c.fill(Path(CGRect(x: side + band * Double(i), y: top, width: band, height: h - top)), with: .color(Ink.raised)) }
            else { let x = place(i, side, w); stroke(CGPoint(x: x, y: top), CGPoint(x: x, y: h), Ink.faint, StrokeStyle(lineWidth: 2)) }
        }
        // As many names as fit without touching.
        let along = along, marks = along?.scale.steps.map { ChartNumbers.text($0, ChartNumbers.decimals(along!.scale.steps)) } ?? chart.x
        let names = marks.map { s -> (GraphicsContext.ResolvedText, CGFloat) in
            let full = words(s), wide = full.measure(in: CGSize(width: CGFloat.infinity, height: .infinity)).width
            guard wide > w - side else { return (full, wide) }
            let most = max(1, Int((w - side) / (small * 0.6)) - 1)
            let t = words(s.count > most ? s.prefix(most) + "…" : s)
            return (t, t.measure(in: CGSize(width: CGFloat.infinity, height: .infinity)).width)
        }
        let every = max(1, Int(((names.map(\.1).max() ?? 0) + small) / ((w - side) / Double(names.count)) + 0.999))
        var taken = -CGFloat.infinity
        for (i, (t, wide)) in names.enumerated() where i % every == 0 {
            let x = along.map { side + (w - edge - side) * $0.scale.at($0.scale.steps[i]) } ?? place(i, side, w)
            let left = min(max(0, x - wide / 2), w - wide)
            // A name that would touch the one before it stays out.
            guard left >= taken + small else { continue }
            c.draw(t, at: CGPoint(x: left, y: h + 6), anchor: .topLeading)
            taken = left + wide
        }
        for (k, s) in shown.enumerated() {
            let ink = Mark.ink(s), values = chart.series[s].y.enumerated()
            switch chart.kind {
            case .bar:
                let thick = band * 0.72 / Double(shown.count)
                for case (let i, let v?) in values { Mark.bar(c, s, ink, CGRect(x: side + band * (Double(i) + 0.14) + thick * Double(k), y: y(max(0, v)), width: max(1, thick - (shown.count > 1 ? 1 : 0)), height: max(1, y(min(0, v)) - y(max(0, v))))) }
            case .point: for case (let i, let v?) in values { Mark.point(c, s, ink, CGPoint(x: place(i, side, w), y: y(v)), big: look.at == i) }
            default:
                var last: CGPoint?
                for (i, v) in values {
                    let now = v.map { CGPoint(x: place(i, side, w), y: y($0)) }
                    if let last, let now { stroke(last, now, ink, Mark.line(s)) }
                    if let now, n <= 16 || look.at == i { Mark.point(c, s, ink, now, big: look.at == i) }
                    last = now
                }
            }
        }
    }
}

/// A finger that goes sideways. One that goes up or down still moves the chat, which a drag of SwiftUI inside a scroll view does not allow.
private struct SidewaysPan: UIGestureRecognizerRepresentable {
    let moved: (CGFloat) -> Void
    final class Judge: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool { (g as? UIPanGestureRecognizer).map { let v = $0.velocity(in: $0.view); return abs(v.x) > abs(v.y) } ?? false }
    }
    func makeCoordinator(converter: CoordinateSpaceConverter) -> Judge { Judge() }
    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer { let g = UIPanGestureRecognizer(); g.delegate = context.coordinator; return g }
    func handleUIGestureRecognizerAction(_ g: UIPanGestureRecognizer, context: Context) { if g.state == .began || g.state == .changed { moved(context.converter.localLocation.x) } }
}
