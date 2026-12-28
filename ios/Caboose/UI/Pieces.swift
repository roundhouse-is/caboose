import SwiftData
import SwiftUI
import UIKit

/// The arch of the headhouse: the mark of the app and the way into Live.
nonisolated struct Arch: Shape {
    func path(in r: CGRect) -> Path {
        let foot = r.width * 0.06, round = r.width / 2
        var p = Path()
        p.move(to: CGPoint(x: r.minX + foot, y: r.maxY))
        p.addQuadCurve(to: CGPoint(x: r.minX, y: r.maxY - foot), control: CGPoint(x: r.minX, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX, y: r.minY + round))
        p.addArc(center: CGPoint(x: r.midX, y: r.minY + round), radius: round, startAngle: .degrees(180), endAngle: .degrees(0), clockwise: false)
        p.addLine(to: CGPoint(x: r.maxX, y: r.maxY - foot))
        p.addQuadCurve(to: CGPoint(x: r.maxX - foot, y: r.maxY), control: CGPoint(x: r.maxX, y: r.maxY))
        p.closeSubpath()
        return p
    }
}

struct ArchMark: View {
    let width: CGFloat
    var body: some View {
        Arch().fill(Ink.red).frame(width: width, height: width * 1.19)
            .overlay(alignment: .bottom) {
                VStack(spacing: width * 0.09) { ForEach(0..<2, id: \.self) { _ in Rectangle().fill(Ink.onRed).frame(width: width * 0.31, height: width * 0.09) } }.padding(.bottom, width * 0.2)
            }
            .accessibilityHidden(true)
    }
}

struct Lamp: View {
    let color: Color
    var pulse = false
    var size: CGFloat = 9
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        // Driven by the clock and not by an animation that repeats, which outlives the view and keeps the app from being idle.
        TimelineView(.animation(minimumInterval: 1 / 20, paused: !pulse || still)) { t in
            Circle().fill(color).frame(width: size, height: size).opacity(pulse && !still ? 0.68 + 0.32 * cos(t.date.timeIntervalSinceReferenceDate * .pi / 0.7) : 1)
        }
        .accessibilityHidden(true)
    }
}

struct Rule: View {
    var heavy = false
    var body: some View { Rectangle().fill(heavy ? Ink.text : Ink.line).frame(height: heavy ? 2 : 1).accessibilityHidden(true) }
}

extension View {
    /// Under the box at the foot and the lines on it. The page shows right above and beside the first of them, and goes out behind its upper part,
    /// so that no cut line of words stands between two of them or under the box. The whole ground stays for a person who asked iOS for less transparency or for more contrast.
    /// With a `row` of switches on top the ground is whole there: the page ends above it, so nothing of it stands under a switch or beside one.
    func boxGround(row: Bool = false) -> some View { modifier(BoxGround(row: row)) }
    /// The box with its edge. A finger on it does not reach what lies under it.
    func box(typing: Bool = false) -> some View {
        background(Ink.surface, in: .rect(cornerRadius: 27, style: .circular)).overlay { RoundedRectangle(cornerRadius: 27, style: .circular).strokeBorder(typing ? Ink.text : Ink.edge, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: 27, style: .circular))
    }
}
/// A list draws past its frame. It is cut there, but not at the foot where a box lies over it.
private nonisolated struct Cut: Shape {
    let box: Bool
    func path(in r: CGRect) -> Path { Path(CGRect(x: r.minX, y: r.minY, width: r.width, height: r.height + (box ? 400 : 0))) }
}
extension View {
    func cutAbove(box: Bool) -> some View { clipShape(Cut(box: box)) }
}
private struct BoxGround: ViewModifier {
    let row: Bool
    @Environment(\.accessibilityReduceTransparency) private var plain
    @Environment(\.colorSchemeContrast) private var contrast
    func body(content: Content) -> some View {
        let solid = row || plain || contrast == .increased
        content.background {
            VStack(spacing: 0) {
                if solid { Rule() } else { LinearGradient(colors: [Ink.ground.opacity(0), Ink.ground], startPoint: .top, endPoint: .bottom).frame(height: 16).padding(.top, 8) }
                Color.clear.background { Ink.ground.ignoresSafeArea(edges: .bottom) }
            }
            .allowsHitTesting(solid)
        }
    }
}

/// The heading of a letter or bill card: kind, lamp and state on one line, or on two whole-word lines at the largest text.
struct CardHead: View {
    let kind: String, word: String
    var color: Color
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
        layout {
            HStack(spacing: 8) { Stencil(kind); Lamp(color: color) }
            Stencil(word, Ink.text)
        }
    }
}

struct MainButton: ButtonStyle {
    @Environment(\.isEnabled) private var on
    @Environment(\.dynamicTypeSize) private var type
    /// A label of three lines does not fit a pill, so at the largest text the corners are smaller.
    private var radius: CGFloat { type.isAccessibilitySize ? 20 : 25 }
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.voice(.strong, on ? Ink.onRed : Ink.soft).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true).padding(.horizontal, type.isAccessibilitySize ? 12 : 20).padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 50).background(on ? Ink.button : Ink.raised, in: .rect(cornerRadius: radius, style: .circular))
            .overlay { if !on { RoundedRectangle(cornerRadius: radius, style: .circular).strokeBorder(Ink.edge, lineWidth: 2) } }
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}
struct OutlineButton: ButtonStyle {
    var fill = false
    /// Beside other words on one line, as an Undo beside what it takes back; full width elsewhere.
    var inline = false
    @Environment(\.dynamicTypeSize) private var type
    /// A label of three lines does not fit a pill, so at the largest text the corners are smaller.
    private var radius: CGFloat { type.isAccessibilitySize ? 20 : 25 }
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.voice(.strong).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true).padding(.horizontal, inline ? 12 : 20).padding(.vertical, inline ? 8 : 12)
            .frame(maxWidth: inline ? nil : .infinity, minHeight: inline ? 44 : 50, maxHeight: fill ? .infinity : nil).overlay { RoundedRectangle(cornerRadius: radius, style: .circular).strokeBorder(Ink.text, lineWidth: 2) }
            .contentShape(.rect(cornerRadius: radius, style: .circular)).opacity(configuration.isPressed ? 0.6 : 1)
    }
}
/// A quiet action in words.
struct WordButton: ButtonStyle {
    var color = Ink.redText
    @Environment(\.isEnabled) private var on
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.voice(.smallStrong, on ? color : Ink.faint).target().opacity(configuration.isPressed ? 0.6 : 1)
    }
}
/// The page of Caboose in the Settings app, for what iOS refused.
struct OpenSettings: View {
    var title = "Open Settings"
    @Environment(\.openURL) private var open
    var body: some View { Button { if let u = URL(string: UIApplication.openSettingsURLString) { open(u) } } label: { Text(title).frame(minHeight: 48) } }
}

/// Search at the thumb. The field of the system has light grey words that stay small in large text.
struct SearchBox: View {
    let label: String
    @Binding var words: String
    var focus: FocusState<Bool>.Binding? = nil
    @FocusState private var own: Bool
    @Environment(\.dynamicTypeSize) private var type
    private var active: Bool { focus?.wrappedValue ?? own }
    @ViewBuilder private var field: some View {
        if let focus { TextField("", text: $words).voice(.body).focused(focus) }
        else { TextField("", text: $words).voice(.body).focused($own) }
    }
    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").font(.system(size: 20)).foregroundStyle(Ink.soft).accessibilityHidden(true)
            ZStack(alignment: .leading) {
                if words.isEmpty {
                    // One placeholder at every size: it wraps at the largest text instead of changing its words.
                    Text(label).voice(.body, Ink.faint).lineLimit(type.isAccessibilitySize ? 2 : 1).minimumScaleFactor(type.isAccessibilitySize ? 1 : 0.6).fixedSize(horizontal: false, vertical: type.isAccessibilitySize).allowsHitTesting(false)
                }
                field.submitLabel(.search).autocorrectionDisabled().accessibilityLabel(label).accessibilityAddTraits(.isSearchField)
            }
            if !words.isEmpty { Button("Clear", systemImage: "xmark") { words = "" }.labelStyle(.iconOnly).font(.system(size: 18, weight: .semibold)).buttonStyle(.plain).foregroundStyle(Ink.text).target() }
        }
        // The bar stays a bar: from here its words stop growing, so the whole placeholder fits in two lines.
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .padding(.leading, 16).padding(.trailing, words.isEmpty ? 16 : 4).padding(.vertical, type.isAccessibilitySize ? 10 : 2).frame(minHeight: 48)
        .background(Ink.surface, in: .rect(cornerRadius: 24, style: .circular)).overlay { RoundedRectangle(cornerRadius: 24, style: .circular).strokeBorder(active ? Ink.text : Ink.edge, lineWidth: 2) }
        .contentShape(.rect).onTapGesture { if let focus { focus.wrappedValue = true } else { own = true } }
    }
}

struct Chip: View {
    let text: String
    var icon: String?
    let on: Bool
    /// For what stays on until somebody turns it off: filled in the colour of its lamp.
    enum Lit { case amber, green }
    var lit: Lit?
    /// For an answer that has to be given, with more room for the finger.
    var tall = false
    /// With less room at its sides, for a row that has to fit.
    var slim = false
    let action: () -> Void
    @ScaledMetric(relativeTo: .subheadline) private var padH: CGFloat = 14
    @ScaledMetric(relativeTo: .subheadline) private var padV: CGFloat = 8
    @ScaledMetric(relativeTo: .subheadline) private var radius: CGFloat = 18
    private var lamp: Color? { switch lit { case .amber: Ink.amber; case .green: Ink.green; case nil: nil } }
    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let lamp { Lamp(color: lamp) }
                if let icon { Image(systemName: icon).imageScale(.small) }
                Text(text).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
            }
            .voice(.smallStrong, on ? Ink.ground : Ink.text).multilineTextAlignment(.leading).padding(.horizontal, slim ? 10.5 : min(padH, 24)).padding(.vertical, min(padV, 16)).frame(minHeight: 36)
            .background(on ? Ink.text : lit == .amber ? Ink.amberFill : lit == .green ? Ink.greenFill : .clear, in: .rect(cornerRadius: min(radius, 24), style: .circular)).overlay { RoundedRectangle(cornerRadius: min(radius, 24), style: .circular).strokeBorder(on ? Ink.text : lamp ?? Ink.edge, lineWidth: 2) }
            .padding(.vertical, tall ? 6 : 4).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// The frame of a sheet with a few things to read or to fill in.
struct SheetPage<Content: View>: View {
    let title: String
    var showClose = true
    @ViewBuilder let content: Content
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            ScrollView { VStack(alignment: .leading, spacing: 16) { content }.padding(20).frame(maxWidth: .infinity, alignment: .leading) }
                .scrollDismissesKeyboard(.interactively).scrollIndicators(.visible).grounded().navigationTitle(title).toolbarTitleDisplayMode(.inline)
                .toolbar { if showClose { ToolbarItem(placement: .cancellationAction) { Button("Close", systemImage: "xmark") { dismiss() }.tint(Ink.text) } } }
        }
    }
}

/// One thing to choose on a sheet.
struct Choice: Identifiable {
    let label: String
    var detail: String?, icon: String?
    var red = false, on = false
    /// It cannot be used now, and `detail` says why.
    var dim = false
    /// Tells apart two with the same label, such as two folders of one name.
    var key: String?
    /// What VoiceOver says, when the label alone lacks its object.
    var spoken: String?
    var act: () -> Void = {}
    var id: String { key ?? label }
}

extension View {
    /// A question or a few things to do, on a sheet of the app. The menus and alerts of the system let the page show through, so they are
    /// hard to read. Without `choices` it only says something.
    func choices(_ shown: Binding<Bool>, _ title: String, note: String? = nil, _ choices: @escaping () -> [Choice] = { [] }) -> some View {
        modifier(Choosing(shown: shown, title: title, note: note, choices: choices))
    }
    /// Asks before it opens `link`. One is never followed on sight: the whole address comes first.
    func opens(_ asks: Binding<Bool>, _ link: URL?) -> some View { modifier(Opening(asks: asks, link: link)) }
}
private struct Opening: ViewModifier {
    let asks: Binding<Bool>, link: URL?
    @Environment(\.openURL) private var open
    func body(content: Content) -> some View {
        content.choices(asks, "Open this in your browser?", note: link?.absoluteString) { link.map { u in [Choice(label: "Open", icon: "safari") { open(u) }] } ?? [] }
    }
}
private struct Choosing: ViewModifier {
    @Binding var shown: Bool
    let title: String, note: String?, choices: () -> [Choice]
    @State private var next: (() -> Void)?
    @State private var high: CGFloat = 300
    @State private var headerHigh: CGFloat = 76
    @Environment(\.dynamicTypeSize) private var type
    func body(content: Content) -> some View {
        // What was chosen starts when this sheet is gone, because it may show one of its own.
        content.sheet(isPresented: $shown) { let act = next; next = nil; act?() } content: {
            VStack(spacing: 0) {
                VStack(spacing: 10) {
                    Capsule().fill(Ink.edge).frame(width: 36, height: 5).padding(.top, 10).accessibilityHidden(true)
                    HStack(alignment: .center, spacing: 8) {
                        Text(title).voice(.title).accessibilityAddTraits(.isHeader).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                        Button("Close", systemImage: "xmark") { shown = false }.labelStyle(.iconOnly).font(.system(size: 20, weight: .bold)).foregroundStyle(Ink.text).target()
                    }
                    .padding(.horizontal, 20).padding(.bottom, 8)
                }
                .background(Ink.ground)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { headerHigh = $0 }
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if let note { Text(note).voice(.body).textSelection(.enabled) }
                        let all = choices()
                        if !all.isEmpty { VStack(spacing: 0) { ForEach(all) { c in if c.id != all[0].id { Rule() }; row(c) } }.card(Ink.edge) }
                    }
                    .padding(.horizontal, 20).padding(.bottom, 16)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { high = $0 }
                }
                .clipped()
                // The detent includes the bottom safe area; the ground inset keeps rows clear of the home indicator while they scroll.
                .scrollBounceBehavior(.basedOnSize).scrollIndicatorsFlash(onAppear: true)
            }
            .grounded()
            // At large text the list opens full height and flashes its scroll bar.
            .presentationDetents(type.isAccessibilitySize ? [.large] : [.height(headerHigh + high)]).presentationBackground(Ink.ground).presentationDragIndicator(.hidden)
            .underLock(false, .menu)
        }
    }
    @ViewBuilder private func row(_ c: Choice) -> some View {
        let b = Button { next = c.act; shown = false } label: {
            ChoiceLine(choice: c)
        }
        .buttonStyle(.plain).disabled(c.dim).accessibilityAddTraits(c.on ? .isSelected : [])
        if let spoken = c.spoken { b.accessibilityLabel(spoken) } else { b }
    }
}

/// What one choice looks like.
struct ChoiceLine: View {
    let choice: Choice
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        HStack(spacing: 14) {
            // In large text the words need the line.
            if !type.isAccessibilitySize, let i = choice.icon { Image(systemName: i).foregroundStyle(choice.red ? Ink.redText : Ink.text).frame(minWidth: 26).accessibilityHidden(true) }
            VStack(alignment: .leading, spacing: 4) { Text(choice.label).voice(.strong, choice.red ? Ink.redText : choice.dim ? Ink.faint : Ink.text); if let d = choice.detail { Text(d).voice(.small, Ink.soft) } }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            if choice.on { Image(systemName: "checkmark").font(.body.bold()).foregroundStyle(Ink.redText).accessibilityHidden(true) }
        }
        .padding(.horizontal, 16).padding(.vertical, 12).frame(minHeight: 50).contentShape(.rect)
    }
}

/// A row with its name on the left and its value pinned to the right edge.
/// At accessibility text sizes every row puts its value on its own line aligned right.
struct TrailingValueRow<Name: View, Value: View>: View {
    @Environment(\.dynamicTypeSize) private var type
    var spacing: CGFloat = 12
    var stackedSpacing: CGFloat = 4
    @ViewBuilder let name: Name
    @ViewBuilder let value: Value

    var body: some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: stackedSpacing) {
                name
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                value
                    .multilineTextAlignment(.trailing)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            HStack(alignment: .center, spacing: spacing) {
                name
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                value
                    .multilineTextAlignment(.trailing)
                    .fixedSize(horizontal: false, vertical: true)
                    .layoutPriority(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// A row that says what is chosen and opens the list of the others.
struct ChoiceRow<V: Hashable, Name: View>: View {
    let title: String, all: [(V, String)], value: V
    let pick: (V) -> Void
    @ViewBuilder let name: Name
    @State private var open = false
    var body: some View {
        Button { open = true } label: {
            let now = HStack(spacing: 6) {
                Text(all.first { $0.0 == value }?.1 ?? "").voice(.small, Ink.soft)
                Image(systemName: "chevron.up.chevron.down").font(.caption.bold()).foregroundStyle(Ink.soft).accessibilityHidden(true)
            }
            TrailingValueRow { name } value: { now }
                .contentShape(.rect)
        }
        .buttonStyle(.plain).choices($open, title) { all.map { v, word in Choice(label: word, on: v == value) { pick(v) } } }
    }
}
extension ChoiceRow where Name == AnyView {
    init(_ title: String, _ all: [(V, String)], _ value: V, _ pick: @escaping (V) -> Void) { self.init(title: title, all: all, value: value, pick: pick) { AnyView(Text(title).voice(.body)) } }
}

/// Rows of chips that wrap, for any text size.
nonisolated struct Wrap: Layout {
    var gap: CGFloat = 8
    private func rows(_ width: CGFloat, _ views: Subviews) -> [(CGRect)] {
        var x = 0.0, y = 0.0, high = 0.0
        return views.map { v in
            let s = v.sizeThatFits(ProposedViewSize(width: width, height: nil))
            if x > 0, x + s.width > width { x = 0; y += high + gap; high = 0 }
            defer { x += s.width + gap; high = max(high, s.height) }
            return CGRect(x: x, y: y, width: min(s.width, width), height: s.height)
        }
    }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let r = rows(proposal.width ?? .infinity, subviews)
        return CGSize(width: proposal.width ?? r.map(\.maxX).max() ?? 0, height: r.map(\.maxY).max() ?? 0)
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (v, r) in zip(subviews, rows(bounds.width, subviews)) {
            v.place(at: CGPoint(x: bounds.minX + r.minX, y: bounds.minY + r.minY), proposal: ProposedViewSize(width: r.width, height: r.height))
        }
    }
}

/// A part of a page or of a list, drawn on its own and not inside the page: the page holds only this closure. The main thread of an iPhone has
/// 1 MB of stack, and a page that builds all its parts in one go needs more.
/// SwiftUI may draw it once more before the page knows that its folder was erased, and to read an erased record ends the app. So it is told the
/// records that `content` reads and draws nothing without them. The page then says itself that the folder is gone.
struct Rows<Content: View>: View {
    private let records: [any PersistentModel], content: () -> Content
    init(of records: (any PersistentModel)?..., @ViewBuilder content: @escaping () -> Content) { self.records = records.compactMap(\.self); self.content = content }
    var body: some View { if records.allSatisfy(\.isThere) { content() } }
}
extension PersistentModel {
    /// False from the moment it is deleted. Any other property of an erased record ends the app.
    var isThere: Bool { modelContext != nil && !isDeleted }
}

/// Side by side, or under each other when the text is too large for it.
struct Pair<Content: View>: View {
    @Environment(\.dynamicTypeSize) private var type
    @ViewBuilder let content: Content
    var body: some View {
        let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
        l { content }
    }
}

/// Side by side at equal width when every label fits on one line, else stacked full width.
nonisolated struct ButtonRowLayout: Layout {
    var gap: CGFloat = 8
    var stacked = false
    /// When stacked, the last subview (the main action) takes the top row.
    var mainLast = false

    private func isHorizontal(width: CGFloat, subviews: Subviews) -> Bool {
        guard !stacked, subviews.count > 1, width.isFinite else { return false }
        let totalGap = gap * CGFloat(subviews.count - 1)
        let each = (width - totalGap) / CGFloat(subviews.count)
        guard each > 0 else { return false }
        return subviews.allSatisfy { $0.sizeThatFits(.unspecified).width <= each + 0.5 }
    }
    private func order(_ count: Int) -> [Int] { mainLast ? Array((0..<count).reversed()) : Array(0..<count) }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard !subviews.isEmpty else { return .zero }
        let width = proposal.width ?? .infinity
        if isHorizontal(width: width, subviews: subviews) {
            let totalGap = gap * CGFloat(subviews.count - 1)
            let each = (width - totalGap) / CGFloat(subviews.count)
            let maxH = subviews.map { $0.sizeThatFits(ProposedViewSize(width: each, height: nil)).height }.max() ?? 0
            return CGSize(width: width, height: maxH)
        }
        let targetW = width.isFinite ? width : subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
        let heights = subviews.map { $0.sizeThatFits(ProposedViewSize(width: targetW, height: nil)).height }
        let totalH = heights.reduce(0, +) + gap * CGFloat(max(0, subviews.count - 1))
        return CGSize(width: targetW, height: totalH)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard !subviews.isEmpty else { return }
        if isHorizontal(width: bounds.width, subviews: subviews) {
            let totalGap = gap * CGFloat(subviews.count - 1)
            let each = (bounds.width - totalGap) / CGFloat(subviews.count)
            let maxH = subviews.map { $0.sizeThatFits(ProposedViewSize(width: each, height: nil)).height }.max() ?? 0
            var x = bounds.minX
            for v in subviews {
                v.place(at: CGPoint(x: x, y: bounds.minY), proposal: ProposedViewSize(width: each, height: maxH))
                x += each + gap
            }
        } else {
            var y = bounds.minY
            for i in order(subviews.count) {
                let v = subviews[i]
                let h = v.sizeThatFits(ProposedViewSize(width: bounds.width, height: nil)).height
                v.place(at: CGPoint(x: bounds.minX, y: y), proposal: ProposedViewSize(width: bounds.width, height: h))
                y += h + gap
            }
        }
    }
}

/// Equal-width button row that stacks full width when labels would wrap or at accessibility sizes.
struct ButtonPairView<Content: View>: View {
    @Environment(\.dynamicTypeSize) private var type
    var gap: CGFloat = 8
    @ViewBuilder let content: Content
    var body: some View {
        ButtonRowLayout(gap: gap, stacked: type.isAccessibilitySize) { content }
    }
}

/// A dismissive action at the left and the main action at the right; stacked, the main action stands on top.
struct ActionPair<Secondary: View, Main: View>: View {
    @Environment(\.dynamicTypeSize) private var type
    var gap: CGFloat = 8
    let secondary: Secondary
    let main: Main

    init(gap: CGFloat = 8, @ViewBuilder secondary: () -> Secondary, @ViewBuilder main: () -> Main) {
        self.gap = gap
        self.secondary = secondary()
        self.main = main()
    }

    var body: some View {
        ButtonRowLayout(gap: gap, stacked: type.isAccessibilitySize, mainLast: true) {
            secondary
            main
        }
    }
}

/// A labelled field whose placeholder stays readable and wraps rather than shrinking.
struct LabelledField: View {
    let label: String
    let placeholder: String
    @Binding var text: String
    var keyboard: UIKeyboardType = .default
    var capitalization: TextInputAutocapitalization = .sentences
    var autocorrect = true
    /// More than 1: what does not fit on a line goes on below, up to this many, and return ends the typing.
    var lines = 1
    /// The first field of a form, which is ready to type in.
    var first = false
    @FocusState private var typing: Bool
    @Environment(\.dynamicTypeSize) private var type

    private var shown: String {
        guard placeholder.contains("://") || placeholder.contains("/") else { return placeholder }
        return placeholder.replacingOccurrences(of: "://", with: "://\u{200B}")
            .replacingOccurrences(of: "/", with: "/\u{200B}")
            .replacingOccurrences(of: ".", with: ".\u{200B}")
            .replacingOccurrences(of: "-", with: "-\u{200B}")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).voice(.smallStrong, Ink.soft)
            ZStack(alignment: .topLeading) {
                if text.isEmpty {
                    Text(shown).voice(.body, Ink.faint).lineLimit(type.isAccessibilitySize ? 4 : 1).fixedSize(horizontal: false, vertical: true).allowsHitTesting(false).accessibilityHidden(true)
                }
                TextField("", text: $text, axis: lines > 1 ? .vertical : .horizontal).lineLimit(1...lines).focused($typing).onAppear { if first { typing = true } }.submitLabel(lines > 1 ? .done : .return)
                    .onChange(of: text) { if lines > 1, text.contains(where: \.isNewline) { text = text.split(whereSeparator: \.isNewline).joined(separator: " "); typing = false } }
                    .voice(.body).keyboardType(keyboard).textInputAutocapitalization(capitalization).autocorrectionDisabled(!autocorrect).accessibilityLabel(label)
            }
            .padding(12).frame(maxWidth: .infinity, alignment: .leading).card(Ink.edge)
        }
    }
}

struct PictureView: View {
    let store: Store, file: String
    var label: String
    var most: CGFloat = 1200
    /// It fills its place and loses its edges, instead of being seen as a whole.
    var fills = false
    @State private var image: UIImage?
    @State private var missing = false
    private struct Seen: Equatable { let file: String, turns: Int }
    private var seen: Seen { Seen(file: file, turns: Pictures.turned.times[file] ?? 0) }
    @Environment(AppModel.self) private var app: AppModel?
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        // Here and not where it is shown, so that no page can show a private one while the lock is shut.
        Covered(covered: app?.store.privates.asks(store.media.appending(path: file)) == true) { picture } shut: {
            if fills { LockTile(name: PrivacyWords.photo) } else { LockTile(name: PrivacyWords.photo).frame(width: type.isAccessibilitySize ? 250 : 190).frame(minHeight: 150) }
        }
    }
    private var picture: some View {
        Group {
            if let image { Image(uiImage: image).resizable().aspectRatio(contentMode: fills ? .fill : .fit) } else {
                Ink.raised.aspectRatio(1, contentMode: .fit).overlay { if missing { Text("This picture is gone.").voice(.small, Ink.soft) } }
            }
        }
        .clipShape(.rect(cornerRadius: 14))
        .accessibilityElement().accessibilityLabel(label).accessibilityAddTraits(.isImage)
        .task(id: seen) {
            let url = store.media.appending(path: file)
            image = await Pictures.load(url, most: most)
            missing = image == nil
        }
    }
}

/// The keyboard, let go before a page is replaced. A page that goes while the keyboard slides away can leave that slide unfinished for iOS, and the app is not idle again until it leaves the screen.
enum Keyboard {
    private static var up = false
    private static var leaving = false
    private static var gone: [CheckedContinuation<Void, Never>] = []
    private static var watching: [NSObjectProtocol] = []
    /// Once, at the start.
    static func watch() {
        guard watching.isEmpty else { return }
        let center = NotificationCenter.default
        watching = [
            center.addObserver(forName: UIResponder.keyboardWillShowNotification, object: nil, queue: .main) { _ in MainActor.assumeIsolated { up = true; leaving = false } },
            center.addObserver(forName: UIResponder.keyboardWillHideNotification, object: nil, queue: .main) { _ in MainActor.assumeIsolated { leaving = true } },
            center.addObserver(forName: UIResponder.keyboardDidHideNotification, object: nil, queue: .main) { _ in MainActor.assumeIsolated { up = false; leaving = false; done() } },
        ]
    }
    /// Hides the keyboard and returns when it is gone.
    static func away() async {
        guard up else { return }
        // iOS says at once that the keyboard will go. When it does not, nothing had it and no end will come.
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        guard leaving else { up = false; return }
        // The word that it is gone may not come, as when its slide is held up, and the page must change all the same.
        let late = Task { try? await Task.sleep(for: .seconds(2)); if !Task.isCancelled { done() } }
        defer { late.cancel() }
        await withCheckedContinuation { gone.append($0) }
    }
    private static func done() { let waiting = gone; gone = []; waiting.forEach { $0.resume() } }
}

nonisolated enum WrapWords {
    /// Allows an email address to wrap at "@" or "." without splitting words mid-token.
    static func email(_ text: String) -> String {
        guard text.contains("@"), !text.contains(where: \.isWhitespace) else { return text }
        return text
            .replacingOccurrences(of: "@", with: "@\u{200B}")
            .replacingOccurrences(of: ".", with: "\u{200B}.")
    }
    /// Allows a host name to wrap after its dots instead of inside a label.
    static func host(_ text: String) -> String {
        guard text.contains("."), !text.contains("@"), !text.contains(where: \.isWhitespace) else { return text }
        return text.replacingOccurrences(of: ".", with: ".\u{200B}")
    }
    /// Allows dots in a host name inside a longer line to break after the dot, never inside a label.
    static func hostBreaks(_ text: String) -> String {
        guard text.contains(".") else { return text }
        return text.replacingOccurrences(of: #"\.(?=\p{L})"#, with: ".\u{200B}", options: .regularExpression)
    }
    /// Keeps trailing punctuation with the word before it, so a period never stands alone at the start of a line.
    static func tightPunctuation(_ text: String) -> String {
        var out = ""
        let marks: Set<Character> = [".", ",", ";", ":", "!", "?"]
        var previous: Character? = nil
        for ch in text {
            if marks.contains(ch), let p = previous, !p.isWhitespace, p != "\u{2060}" { out.append("\u{2060}") }
            out.append(ch)
            previous = ch
        }
        return out
    }
    /// Keeps the address whole when it fits the width; otherwise breaks after "@" only.
    @MainActor static func emailFitted(_ address: String, width: CGFloat, voice: Voice) -> String {
        guard width > 0, address.contains("@") else { return address }
        let ui: UIFont.TextStyle
        switch voice {
        case .display: ui = .largeTitle
        case .lead, .title: ui = .title3
        case .body, .strong: ui = .body
        case .small, .smallStrong: ui = .subheadline
        case .label, .monoSmall: ui = .caption1
        case .mono: ui = .callout
        }
        let size = UIFontMetrics(forTextStyle: ui).scaledValue(for: voice.size)
        let font = Face.words(size)
        let needed = (address as NSString).size(withAttributes: [.font: font]).width
        if needed <= width {
            return address.map { String($0) }.joined(separator: "\u{2060}")
        }
        return address.replacingOccurrences(of: "@", with: "@\u{200B}")
    }
}

private struct FirstLineAlign: ViewModifier {
    let voice: Voice
    @ScaledMetric private var fontSize: CGFloat
    init(_ voice: Voice) {
        self.voice = voice
        _fontSize = ScaledMetric(wrappedValue: voice.size, relativeTo: voice.style)
    }
    private var capHeight: CGFloat {
        let weight: Int = switch voice {
        case .display: 900
        case .label: 800
        case .title, .strong, .smallStrong: 700
        case .lead, .body, .small, .mono, .monoSmall: 400
        }
        return Face.capHeight(fontSize, weight)
    }
    func body(content: Content) -> some View {
        content.alignmentGuide(.firstTextBaseline) { d in
            d[VerticalAlignment.center] + capHeight / 2
        }
    }
}

extension View {
    func firstLine(of voice: Voice) -> some View { modifier(FirstLineAlign(voice)) }
}
