import SwiftUI

/// Who gets the height of Live between the head and the buttons, once a word was said. The words start at one place and the cards stand on
/// the buttons, so neither pushes the other. Both phones follow it: `live-room.json` holds them to the same numbers.
nonisolated enum LiveRoom {
    static let gap: CGFloat = 14
    /// Under this height of the window the turntable is smaller and the words keep fewer lines.
    private static let low: CGFloat = 700
    /// What is lower than this shows nothing of a card.
    private static let least: CGFloat = 48
    private static let few = 2
    /// What a card that asks needs to say what the yes is for, over its buttons.
    private static let needs: CGFloat = 250
    /// The turntable beside the words. In the largest text it goes.
    static func dial(_ window: CGFloat, big: Bool) -> CGFloat { big ? 0 : window < low ? 72 : 96 }
    /// So many lines of the words stay in sight whatever card stands under them, as long as there is room for it.
    static func lines(_ window: CGFloat) -> Int { window < low ? few : 3 }

    /// `picture` is false when the turntable, or the picture of the camera, gives way. `top` is where the words start.
    struct Place: Equatable { var picture: Bool, top: CGFloat, words: CGFloat, rest: CGFloat }

    private static func top(_ picture: CGFloat, _ tag: CGFloat) -> CGFloat { let h = max(picture, tag); return h > 0 ? h + gap : 0 }
    /// The most that a card that asks may have. Then its own words scroll, and its buttons stay whole. In the largest text it may have all of the room, or the day and the time would not be seen.
    static func most(room: CGFloat, tag: CGFloat, line: CGFloat, big: Bool) -> CGFloat {
        let free = room - top(0, tag)
        return max(free - gap - CGFloat(few) * line, big ? free : min(free, needs))
    }

    /// `tag` is the height of the state and of what the person said, beside the `picture`. `asks` is the card that asks, `rest` are the others.
    static func place(room: CGFloat, picture: CGFloat, tag: CGFloat, line: CGFloat, lines: Int, asks: CGFloat, rest: CGFloat) -> Place {
        let pin = asks > 0 ? asks + gap : 0
        func left(_ p: Bool) -> CGFloat { room - top(p ? picture : 0, tag) - pin }
        let ways = [(true, lines), (true, few)] + (asks > 0 ? [(false, few)] : [])
        let (shown, n) = ways.first { left($0.0) >= CGFloat($0.1) * line } ?? ways[ways.count - 1]
        let more = min(rest, left(shown) - CGFloat(n) * line - gap), kept = more < min(rest, least) ? 0 : more
        let words = max(0, left(shown) - (kept > 0 ? kept + gap : 0))
        // Less than a line of them would only be a strip.
        return Place(picture: shown, top: top(shown ? picture : 0, tag), words: asks > 0 && words < line ? 0 : words, rest: kept)
    }
}

/// The middle of Live, in this order: the turntable or the picture of the camera, the state with what the person said, the words, the cards,
/// and the card that asks. Before the first word (`up` is false) the turntable is large and the words have all of the room. With it the
/// turntable goes to the top left, once: `gone` goes from 0 to 1.
nonisolated struct LiveStage: Layout {
    var up: Bool, gone: CGFloat
    /// The turntable at the start and beside the words. 0 leaves it out.
    var start: CGFloat, small: CGFloat
    /// The first place is the camera's, whose size is its own.
    var films: Bool
    /// The largest text.
    var big: Bool
    /// The height of the bar under the turntable, without motion. The picture of the camera keeps its place, so the words stay where they are.
    var level: CGFloat
    var line: CGFloat, lines: Int
    static let startTop: CGFloat = 10
    var animatableData: CGFloat { get { gone } set { gone = newValue } }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize { proposal.replacingUnspecifiedDimensions() }
    func placeSubviews(in b: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let (dial, tag, words, rest, pin) = (subviews[0], subviews[1], subviews[2], subviews[3], subviews[4])
        let away = CGPoint(x: b.minX, y: b.maxY + 4_000), first = dial.sizeThatFits(.unspecified)
        guard up else {
            dial.place(at: CGPoint(x: films ? b.minX : b.midX - first.width / 2, y: b.minY + (films ? 0 : Self.startTop)), proposal: .unspecified)
            words.place(at: b.origin, proposal: ProposedViewSize(b.size))
            for s in [tag, rest, pin] { s.place(at: away, proposal: .zero) }
            return
        }
        // While it moves the turntable is larger than its place.
        let own = films ? first.width : small, high = max(films ? first.height : 0, small > 0 ? small + level : 0)
        let beside = ProposedViewSize(width: max(0, own > 0 ? b.width - own - LiveRoom.gap - 2 : b.width), height: nil), guess = tag.sizeThatFits(beside)
        // Where the card needs it the picture goes, and the state has the whole width.
        let asks = pin.sizeThatFits(ProposedViewSize(width: b.width, height: LiveRoom.most(room: b.height, tag: tag.sizeThatFits(ProposedViewSize(width: b.width, height: nil)).height, line: line, big: big))).height
        let shown = LiveRoom.place(room: b.height, picture: high, tag: guess.height, line: line, lines: lines, asks: asks, rest: 0).picture
        // Without the picture beside it the state has the whole width.
        let wide = shown ? beside : ProposedViewSize(width: b.width, height: nil), g = tag.sizeThatFits(wide)
        func place(_ r: CGFloat) -> LiveRoom.Place { LiveRoom.place(room: b.height, picture: shown ? high : 0, tag: g.height, line: line, lines: lines, asks: asks, rest: r) }
        let more = rest.sizeThatFits(ProposedViewSize(width: b.width, height: place(b.height).rest)).height, at = place(more), strip = max(0, at.top - LiveRoom.gap)
        let from = CGPoint(x: b.midX - first.width / 2, y: b.minY + Self.startTop), to = CGPoint(x: b.minX, y: b.minY + max(0, strip - high) / 2)
        dial.place(at: !shown ? away : films ? b.origin : CGPoint(x: from.x + (to.x - from.x) * gone, y: from.y + (to.y - from.y) * gone), proposal: .unspecified)
        tag.place(at: CGPoint(x: b.minX + (shown && own > 0 ? own + LiveRoom.gap + 2 : 0), y: b.minY + (strip - g.height) / 2), proposal: wide)
        words.place(at: CGPoint(x: b.minX, y: b.minY + at.top), proposal: ProposedViewSize(width: b.width, height: at.words))
        pin.place(at: CGPoint(x: b.minX, y: b.maxY - asks), proposal: ProposedViewSize(width: b.width, height: asks))
        rest.place(at: at.rest > 0 ? CGPoint(x: b.minX, y: b.maxY - (asks > 0 ? asks + LiveRoom.gap : 0) - at.rest) : away, proposal: ProposedViewSize(width: b.width, height: at.rest))
    }
}

/// A scroll view that is as high as what is in it, until it has less room. By itself it takes all the room there is. A second view is the
/// sign that there is more, and stands under the first one then.
nonisolated struct Snug: Layout {
    static let sign: CGFloat = 28
    func sizeThatFits(proposal p: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let s = subviews.first else { return .zero }
        let all = s.sizeThatFits(ProposedViewSize(width: p.width, height: nil))
        return CGSize(width: p.width ?? all.width, height: min(all.height, p.height ?? all.height))
    }
    func placeSubviews(in b: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let s = subviews.first else { return }
        let more = subviews.count > 1 && s.sizeThatFits(ProposedViewSize(width: b.width, height: nil)).height > b.height + 0.5
        s.place(at: b.origin, proposal: ProposedViewSize(width: b.width, height: max(0, b.height - (more ? Self.sign : 0))))
        if subviews.count > 1 { subviews[1].place(at: CGPoint(x: b.minX, y: b.maxY - Self.sign), proposal: ProposedViewSize(width: b.width, height: Self.sign)) }
    }
}

/// How tall the top and bottom fades may be: up to `maxFade`, or a third of the viewport when only one edge has hidden text so a two-line
/// view still shows there is more above or below. When both edges scroll, a fifth keeps both lines legible.
nonisolated enum LiveFade {
    static func edges(height: CGFloat, over: CGFloat, under: CGFloat, maxFade: CGFloat = 28) -> (over: CGFloat, under: CGFloat) {
        let overWant = max(0, over), underWant = max(0, under)
        let most = min(maxFade, overWant >= 0.5 && underWant >= 0.5 ? height / 5 : height / 3)
        return (min(most, overWant).rounded(), min(most, underWant).rounded())
    }
}

/// What scrolls fades out at the edge where there is more of it. What does not scroll is whole.
private struct Fades: ViewModifier {
    nonisolated struct Hidden: Equatable { var over: CGFloat = 0, under: CGFloat = 0 }
    @State private var hidden = Hidden()
    func body(content: Content) -> some View {
        content
            .onScrollGeometryChange(for: Hidden.self) { g in
                let (over, under) = LiveFade.edges(
                    height: g.containerSize.height,
                    over: g.contentOffset.y + g.contentInsets.top,
                    under: g.contentSize.height - g.contentOffset.y - g.containerSize.height
                )
                return Hidden(over: over, under: under)
            } action: { _, now in hidden = now }
            .mask {
                VStack(spacing: 0) {
                    LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom).frame(height: hidden.over)
                    Rectangle()
                    LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom).frame(height: hidden.under)
                }
            }
    }
}
extension View {
    /// For a scroll view.
    func fades() -> some View { modifier(Fades()) }
}

/// One answer as it comes in: `first` is what it began with, so its size stays while it grows.
nonisolated struct LiveAnswer: Equatable {
    private(set) var first: String, last: String, turn = 0
    init(_ text: String) { first = text; last = text }
    var grew: Bool { last.count > first.count }
    /// The same answer when `text` goes on with it, else a new one.
    mutating func next(_ text: String) {
        if last.isBlank || !text.hasPrefix(last) { first = text; turn += 1 }
        last = text
    }
}

/// True when something other than `FollowedWords` moved the scroll back (such as VoiceOver), ignoring clamps and turn resets.
nonisolated enum LiveFollow {
    static func scrolledBack(from: CGFloat, to: CGFloat, maxOffset: CGFloat, resetting: Bool) -> Bool {
        !resetting && to < from - 1 && to < maxOffset - 1
    }
}

/// The words of Live in a scroll view. It starts at the top with each new answer. While the answer grows the view follows its end, until the
/// person scrolls: then it stays there. What came whole is read from its beginning.
struct FollowedWords<Content: View>: View {
    let answer: LiveAnswer
    /// Where the words end, from the top of the content.
    let bottom: CGFloat
    var revealId: String? = nil
    var revealToken: Int = 0
    @ViewBuilder let content: Content
    @State private var position = ScrollPosition(edge: .top)
    @State private var held = false
    @State private var resetting = false
    @State private var offsetY: CGFloat = 0
    @State private var height: CGFloat = 0
    /// The height of all that scrolls.
    @State private var all: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        ScrollViewReader { proxy in
            ScrollView { content.onGeometryChange(for: CGFloat.self) { $0.size.height } action: { all = $0 } }
                .scrollPosition($position).scrollBounceBehavior(.basedOnSize).fades()
                .onScrollPhaseChange { _, now in if now == .interacting { held = true } }
                .onScrollGeometryChange(for: [CGFloat].self) { g in
                    [g.contentOffset.y + g.contentInsets.top, max(0, g.contentSize.height - g.containerSize.height)]
                } action: { was, now in
                    let prev = was[0], y = now[0], maxY = now[1]
                    offsetY = y
                    if resetting {
                        if y <= 1 { resetting = false }
                    } else if LiveFollow.scrolledBack(from: prev, to: y, maxOffset: maxY, resetting: false) {
                        held = true
                    }
                }
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0; follow() }
                .onChange(of: answer.turn) { held = false; resetting = offsetY > 1; position.scrollTo(edge: .top) }
                .onChange(of: bottom) { follow() }
                .onChange(of: revealToken) {
                    guard !held, let revealId else { return }
                    withAnimation(still ? nil : .easeOut(duration: 0.2)) {
                        proxy.scrollTo(revealId, anchor: .top)
                    }
                }
        }
    }
    private func follow() {
        guard answer.grew, !held, height > 0, bottom > height else { return }
        let target = max(0, min(bottom + 28, all) - height)
        guard target > offsetY else { return }
        // The last line is clear of the edge, where what goes on fades out.
        withAnimation(still ? nil : .easeOut(duration: 0.2)) { position.scrollTo(y: target) }
    }
}

/// Comes when the turntable is nearly in its place, so it never stands on it.
struct Last: ViewModifier, Animatable {
    var gone: CGFloat
    nonisolated var animatableData: CGFloat { get { gone } set { gone = newValue } }
    func body(content: Content) -> some View { content.opacity(min(1, max(0, (gone - 0.85) / 0.15))) }
}

/// The turntable while it changes its size.
struct MovingTurntable: View, Animatable {
    let loud: () -> Double, phase: LiveModel.Phase, muted: Bool
    var size: CGFloat
    let wave: LiveWave
    nonisolated var animatableData: CGFloat { get { size } set { size = newValue } }
    var body: some View { if size > 1 { Turntable(loud: loud, phase: phase, muted: muted, size: size, wave: wave) } }
}
