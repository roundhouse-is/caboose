import EventKit
import EventKitUI
import SwiftUI
import UIKit

/// Which chip was copied a moment ago, and which one is held. Both are drawn on the chip.
@Observable final class ChipState {
    var copied: String?
    var held: String?
    @ObservationIgnored private var fade: Task<Void, Never>?

    /// Copies at once, with a tick, and the chip stays green for a moment. VoiceOver hears what was copied.
    func copy(_ words: String) {
        UIPasteboard.general.string = words
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        copied = words
        AccessibilityNotification.Announcement(Chips.copied(words)).post()
        fade?.cancel()
        fade = Task { [weak self] in
            // How long the green stays is the design's, not a wait for something.
            try? await Task.sleep(for: .seconds(1.5))
            if !Task.isCancelled { self?.copied = nil }
        }
    }
}

private struct ChipStateKey: EnvironmentKey { static let defaultValue: ChipState? = nil }
private struct ChipSpotsKey: EnvironmentKey { static let defaultValue: ChipSpots? = nil }
extension EnvironmentValues {
    var chipState: ChipState? { get { self[ChipStateKey.self] } set { self[ChipStateKey.self] = newValue } }
    var chipSpots: ChipSpots? { get { self[ChipSpotsKey.self] } set { self[ChipSpotsKey.self] = newValue } }
}

/// Marks the words of a chip in a text, so the renderer finds them.
nonisolated struct ChipMark: TextAttribute { let words: String, at: Int }

/// Where the chips of one text were drawn, in the text's own space. The renderer writes it while drawing, a hold reads it.
nonisolated final class ChipSpot: @unchecked Sendable {
    private let lock = NSLock()
    private var _rects: [(CGRect, String)] = [], _origin = CGPoint.zero
    var rects: [(CGRect, String)] { get { lock.withLock { _rects } } set { lock.withLock { _rects = newValue } } }
    var origin: CGPoint { get { lock.withLock { _origin } } set { lock.withLock { _origin = newValue } } }
}

/// The chips of one part, in the space of the part, so that a hold can tell a chip from the words around it.
final class ChipSpots {
    let space = UUID()
    private var spots: [ObjectIdentifier: ChipSpot] = [:]
    func add(_ s: ChipSpot) { spots[ObjectIdentifier(s)] = s }
    func remove(_ s: ChipSpot) { spots[ObjectIdentifier(s)] = nil }
    /// A finger is wider than a line is high, so a hold a little off the box still counts.
    func chip(at p: CGPoint) -> String? {
        for s in spots.values { for (r, w) in s.rects where r.offsetBy(dx: s.origin.x, dy: s.origin.y).insetBy(dx: -4, dy: -4).contains(p) { return w } }
        return nil
    }
}

/// A line of an answer, with its chips boxed. A tap on a chip opens its link of the app's own, which copies.
struct ChipWords: View {
    let spans: [Span], size: CGFloat, strong: Bool
    @Environment(\.chipState) private var state
    @Environment(\.chipSpots) private var spots
    @State private var spot = ChipSpot()
    @State private var wide: CGFloat = .infinity

    var body: some View {
        // The room a renderer asks for moves words that end at the right, so words without a chip are drawn as they are.
        drawn(spans.contains { $0.code && $0.url == nil })
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { wide = $0 }
            .onGeometryChange(for: CGPoint.self) { g in spots.map { g.frame(in: .named($0.space)).origin } ?? .zero } action: { spot.origin = $0 }
            .onAppear { spots?.add(spot) }
            .onDisappear { spots?.remove(spot) }
    }

    @ViewBuilder private func drawn(_ chips: Bool) -> some View {
        let plain = words.lineSpacing(3).fixedSize(horizontal: false, vertical: true)
        if chips { plain.textRenderer(ChipRenderer(copied: state?.copied, held: state?.held, wide: wide, spot: spot)) } else { plain }
    }

    private var words: Text {
        var out: Text?, run = AttributedString(), n = 0
        func join(_ t: Text) { out = out.map { Text("\($0)\(t)") } ?? t }
        func flush() { if !run.characters.isEmpty { join(Text(run)); run = AttributedString() } }
        for span in spans {
            let chip = span.text.trimmingCharacters(in: .whitespaces)
            if span.code, span.url == nil, !chip.isEmpty {
                flush()
                // A narrow space that does not break, inside the box on each side, so the words do not touch its edge.
                var pad = AttributedString("\u{202F}"); pad.font = Face.text(size)
                var a = AttributedString(chip); a.font = Face.mono(size * 0.9); a.foregroundColor = Ink.text
                if let u = Chips.link(chip) { a.link = u }
                join(Text(pad + a + pad).customAttribute(ChipMark(words: chip, at: n)))
                n += 1
                continue
            }
            var a = AttributedString(span.text)
            a.font = span.code ? Face.mono(size * 0.9) : Face.text(size, span.bold || strong ? 700 : 400, slant: span.italic)
            if span.code { a.backgroundColor = Ink.raised }
            if span.soft { a.foregroundColor = Ink.soft; a.font = Face.text(size) }
            if let u = span.url.flatMap(URL.init(string:)) { a.link = u; a.foregroundColor = Ink.redText; a.underlineStyle = .single }
            run += a
        }
        flush()
        return out ?? Text("")
    }
}

/// Draws a box behind each line piece of a chip: on raised with an edge, green once copied, red tinted while held.
nonisolated struct ChipRenderer: TextRenderer {
    let copied: String?, held: String?, wide: CGFloat, spot: ChipSpot

    /// The pads give the ends of a chip their room; a piece that a line break made gets the same room, past the edge of the words.
    static let pad: CGFloat = 3
    var displayPadding: EdgeInsets { EdgeInsets(top: 0, leading: Self.pad, bottom: 0, trailing: Self.pad) }

    func draw(layout: Text.Layout, in ctx: inout GraphicsContext) {
        var pieces: [(CGRect, ChipMark)] = []
        for line in layout {
            var open: (CGRect, ChipMark)?
            for run in line {
                if let m = run[ChipMark.self] {
                    let r = run.typographicBounds.rect
                    if let o = open, o.1.at == m.at { open = (o.0.union(r), m) } else { if let o = open { pieces.append(o) }; open = (r, m) }
                } else if let o = open { pieces.append(o); open = nil }
            }
            if let o = open { pieces.append(o) }
        }
        // A piece that ends where the line breaks carries the space before the break, which may stand past the edge.
        let found: [(CGRect, String)] = pieces.enumerated().map { i, p in
            let (r, m) = p
            let before: CGFloat = i > 0 && pieces[i - 1].1.at == m.at ? Self.pad : 0
            let after: CGFloat = i < pieces.count - 1 && pieces[i + 1].1.at == m.at ? Self.pad : 0
            let left = max(r.minX, 0) - before, right = min(r.maxX, wide) + after
            return (CGRect(x: left, y: r.minY, width: max(right - left, 0), height: r.height), m.words)
        }
        for (r, w) in found {
            let (fill, edge) = w == held ? (Ink.redFill, Ink.red) : w == copied ? (Ink.greenFill, Ink.green) : (Ink.raised, Ink.edge)
            let box = RoundedRectangle(cornerRadius: 6).path(in: r.insetBy(dx: 0, dy: -1))
            ctx.fill(box, with: .color(fill))
            ctx.stroke(box, with: .color(edge), lineWidth: 1)
        }
        for line in layout { ctx.draw(line) }
        spot.rects = found
    }
}

/// A long press that knows where it was, and lets the list scroll on.
struct HoldRecognizer: UIGestureRecognizerRepresentable {
    let action: (CGPoint) -> Void
    func makeUIGestureRecognizer(context: Context) -> UILongPressGestureRecognizer {
        let g = UILongPressGestureRecognizer()
        g.delegate = context.coordinator
        return g
    }
    func handleUIGestureRecognizerAction(_ g: UILongPressGestureRecognizer, context: Context) {
        if g.state == .began { action(context.converter.localLocation) }
    }
    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
    }
}

/// A held chip: its words, the part it stands in, and what the phone's own detector found it to be.
struct ChipHeld: Identifiable {
    let id = UUID()
    let words: String, parts: Parts, part: Int
    let found: Chips.Found?
    /// The answer's pages and the places not for the person, when the chip stands in an answer.
    var places: AnswerPlaces? = nil
    /// Where the chip stands in all the words, for Select text.
    var at: NSRange {
        let p = parts.at.indices.contains(part) ? parts.at[part] : NSRange(location: 0, length: 0)
        let inside = (parts.part(part) as NSString).range(of: words)
        return inside.location == NSNotFound ? p : NSRange(location: p.location + inside.location, length: inside.length)
    }
}

/// What a held chip offers. Each row does its work once the sheet is gone, as `done` is told.
struct ChipSheet: View {
    let held: ChipHeld, ask: String?, searches: Bool
    /// What it is, above its text, and the rows of the place it stands in, such as those of a folder, under a rule.
    var kind = "", more: [Choice] = []
    let done: (ChipSheet.Act) -> Void
    enum Act { case copy, open(URL), search, ask, select, notForMe(String, () -> Void), run(() -> Void) }
    @Environment(\.dismiss) private var dismiss
    @Environment(AppModel.self) private var app
    @State private var source: (title: String, url: String)?
    @Environment(\.dynamicTypeSize) private var type
    @State private var high: CGFloat = 320
    @ScaledMetric(relativeTo: .title3) private var head = 22
    @State private var event: EventDraft?

    private var rows: [Chips.Row] {
        Chips.rows(held.found?.kind, app: can(held.found), search: searches, ask: ask != nil)
    }
    private func can(_ f: Chips.Found?) -> Bool {
        guard let f else { return false }
        if f.kind == .date { return f.date != nil }
        return f.url.map { UIApplication.shared.canOpenURL($0) } ?? false
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Capsule().fill(Ink.edge).frame(width: 36, height: 5).frame(maxWidth: .infinity).padding(.top, 10).padding(.bottom, 14).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    if !kind.isEmpty { Stencil(kind, Ink.soft) }
                    Text(held.words).font(Face.mono(head)).foregroundStyle(Ink.text).textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.isHeader).accessibilitySortPriority(1)
                    if let k = held.found?.kind { Text(k.label).voice(.small, Ink.soft) }
                }
                .padding(.horizontal, 20).padding(.bottom, 14)
                ForEach(rows, id: \.self) { r in Rule(); row(r) }
                if let source {
                    let place = NotForMeChip.place(held.words, source, kind: held.found?.kind)
                    Rule()
                    Button {
                        let undo = NotSuggestedStore(context: app.store.context).add(place)
                        done(.notForMe(NotForMe.note(place.name), undo)); dismiss()
                    } label: {
                        ChoiceLine(choice: Choice(label: NotForMe.notForMe, detail: NotForMe.sheetLine(place.name), icon: "hand.raised"))
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("chip-notForMe")
                }
                ForEach(Array(more.enumerated()), id: \.offset) { i, c in
                    if i == 0 { Rectangle().fill(Ink.edge).frame(height: 2).accessibilityHidden(true) } else { Rule() }
                    Button { done(.run(c.act)); dismiss() } label: { ChoiceLine(choice: Choice(label: c.label, red: c.red)) }.buttonStyle(.plain)
                }
            }
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { high = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .grounded()
        .presentationDetents(type.isAccessibilitySize ? [.large] : [.height(high + 12)]).presentationBackground(Ink.ground).presentationDragIndicator(.hidden)
        .task(id: held.id) { if let p = held.places { source = await NotForMeChip.find(app, held.words, p) } }
        .sheetUnderLock(item: $event) { e in EventEditor(start: e.start, duration: e.duration) { event = nil; dismiss() }.ignoresSafeArea() }
    }

    private func icon(_ r: Chips.Row) -> String {
        switch r {
        case .copy: "doc.on.doc"; case .call: "phone"; case .map: "map"; case .mail: "envelope"; case .calendar: "calendar.badge.plus"
        case .search: "magnifyingglass"; case .ask: "text.bubble"; case .select: "character.cursor.ibeam"
        }
    }
    private func row(_ r: Chips.Row) -> some View {
        Button { act(r) } label: {
            ChoiceLine(choice: Choice(label: r == .ask ? ask ?? r.label : r.label, icon: icon(r)))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("chip-\(r)")
    }
    private func act(_ r: Chips.Row) {
        switch r {
        case .copy: done(.copy)
        case .call, .map, .mail: if let u = held.found?.url { done(.open(MapLink.app(u))) }
        case .calendar: if let d = held.found?.date { event = EventDraft(start: d, duration: held.found?.duration ?? 0) }; return
        case .search: done(.search)
        case .ask: done(.ask)
        case .select: done(.select)
        }
        dismiss()
    }
}

struct EventDraft: Identifiable { let id = UUID(); let start: Date, duration: TimeInterval }

/// The calendar's own new event screen, filled in. The person saves there; it needs no access to the calendar.
private struct EventEditor: UIViewControllerRepresentable {
    let start: Date, duration: TimeInterval, done: () -> Void
    func makeCoordinator() -> Coordinator { Coordinator(done: done) }
    func makeUIViewController(context: Context) -> EKEventEditViewController {
        let store = EKEventStore(), e = EKEvent(eventStore: store)
        e.startDate = start; e.endDate = start.addingTimeInterval(duration > 0 ? duration : 3600)
        let v = EKEventEditViewController()
        v.eventStore = store; v.event = e; v.editViewDelegate = context.coordinator
        return v
    }
    func updateUIViewController(_ v: EKEventEditViewController, context: Context) {}
    final class Coordinator: NSObject, EKEventEditViewDelegate {
        let done: () -> Void
        init(done: @escaping () -> Void) { self.done = done }
        func eventEditViewController(_ c: EKEventEditViewController, didCompleteWith action: EKEventEditViewAction) { done() }
    }
}

/// Over the text box for a moment after a tap: what was copied, on one line, so it grows only so far. VoiceOver hears it as an announcement.
struct CopiedNote: View {
    let state: ChipState
    @ScaledMetric(relativeTo: .subheadline) private var size = 15
    var body: some View {
        if let w = state.copied {
            HStack(spacing: 8) {
                Image(systemName: "checkmark").font(.body.bold())
                Text("\(Text("Copied ").font(Face.text(size, 700)))\(Text(w).font(Face.mono(size * 0.95)))")
            }
            .lineLimit(1).truncationMode(.tail)
            .foregroundStyle(Ink.ground)
            .padding(.horizontal, 16).padding(.vertical, 10)
            .background(Ink.text, in: .capsule)
            // Clear of the round button to the end of the chat, which stands at the bottom corner.
            .padding(.horizontal, 64).padding(.bottom, 10)
            .accessibilityElement(children: .ignore).accessibilityLabel(Chips.copied(w))
            .accessibilityIdentifier("chip-copied")
            .allowsHitTesting(false)
        }
    }
}
