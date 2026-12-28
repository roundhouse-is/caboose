import SwiftUI

extension LiveModel: Identifiable {}

private nonisolated struct Ties: Shape {
    func path(in rect: CGRect) -> Path {
        let k = rect.width / 280, c = CGPoint(x: rect.midX, y: rect.midY)
        var p = Path(ellipseIn: rect.insetBy(dx: 1.5 * k, dy: 1.5 * k))
        for i in 0..<24 {
            let a = Double(i) * .pi / 12
            p.move(to: CGPoint(x: c.x + 112 * k * cos(a), y: c.y + 112 * k * sin(a)))
            p.addLine(to: CGPoint(x: c.x + 138 * k * cos(a), y: c.y + 138 * k * sin(a)))
        }
        return p
    }
}

/// The bars of one colour.
private nonisolated struct Bars: Shape {
    let boxes: [WaveLook.Box], red: Bool
    func path(in rect: CGRect) -> Path {
        let k = rect.width / 280
        var p = Path()
        for b in boxes where b.red == red {
            let r = b.round ? min(2, b.h / 2) * k : 0
            p.addRoundedRect(in: CGRect(x: rect.midX + b.x * k, y: rect.midY + b.y * k, width: b.w * k, height: b.h * k), cornerSize: CGSize(width: r, height: r))
        }
        return p
    }
}

/// The turntable: a ring with ties that turns, and the wave of the voice in its middle. `loud` is asked for each picture, and `LiveWave`
/// says what the picture is. It is made of shapes: a canvas of this size, painted anew for each picture, took more processor time.
struct Turntable: View {
    let loud: () -> Double, phase: LiveModel.Phase, muted: Bool
    let size: CGFloat
    let wave: LiveWave
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.scenePhase) private var scene
    var body: some View {
        // 30 pictures a second, and none while the iPhone is locked or another app is in front.
        TimelineView(.animation(minimumInterval: 1 / 30, paused: scene == .background)) { t in
            let look = look(t.date.timeIntervalSinceReferenceDate), k = size / 280
            VStack(spacing: 12) {
                ZStack {
                    Ties().stroke(Ink.line, lineWidth: 3 * k).rotationEffect(.degrees(look.turn))
                    Circle().stroke(Ink.red.opacity(muted ? 0.3 : 0.9), lineWidth: 3 * k).frame(width: (still ? 183 : 176.2 + 28 * look.ring) * k)
                    Circle().stroke(Ink.text, lineWidth: 2 * k).frame(width: 171.6 * k)
                    Bars(boxes: look.boxes, red: false).fill(Ink.text)
                    Bars(boxes: look.boxes, red: true).fill(Ink.red)
                }
                .frame(width: size, height: size)
                // With motion off the ring stays put, so the level reads from a bar below it.
                if still { Capsule().fill(Ink.line).frame(width: min(200, size), height: 8).overlay(alignment: .leading) { Ink.red.frame(width: min(200, size) * look.level) }.clipShape(.capsule) }
            }
        }
        .accessibilityHidden(true)
    }
    private func look(_ at: Double) -> WaveLook {
        wave.hear(at, loud(), .of(phase, muted: muted))
        return wave.look(at, small: size < LiveWave.smallUnder, still: still)
    }
}

struct LiveView: View {
    @State var live: LiveModel
    @Environment(\.dismiss) private var dismiss
    @Environment(Router.self) private var router
    @Environment(\.scenePhase) private var scene
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.verticalSizeClass) private var height
    @State private var large = false
    /// Kept here, so that the wave goes on when the turntable gets another size.
    @State private var wave = LiveWave()
    @State private var voice: PowerSheet?
    @State private var choosing = false
    @State private var pickingModel = false

    // In several parts with a function for each action, because the compiler of Xcode 26 gives up on one long expression.
    var body: some View {
        watched
            .underLock(health, .words, page: true)
            .onAppear(perform: begin)
            // Also when a Shortcut opens another chat while this one is on.
            .onDisappear(perform: leave)
            .onChange(of: scene, moved)
            .onChange(of: live.over, over)
    }
    private var watched: some View {
        asking
            .sensoryFeedback(trigger: live.phase, touch)
            .onChange(of: sees, seeing)
            .onChange(of: filming, smaller)
            .onChange(of: live.look.state.lamp, tellLamp)
            .onChange(of: live.look.line, tellLine)
            .onChange(of: hidden) { live.cards.unlocked() }
            .simultaneousGesture(
                DragGesture(minimumDistance: 30)
                    .onEnded { v in
                        if LiveBack.isBackSwipe(startX: v.startLocation.x, dx: v.translation.width, dy: v.translation.height) {
                            handleBack()
                        }
                    }
            )
            .accessibilityAction(.escape) { handleBack() }
            .onKeyPress(.escape) { handleBack(); return .handled }
    }
    private var asking: some View {
        page
            .sheet(isPresented: introduces) { LookSheet(look: live.look) }
            .sheet(item: $voice) { $0 }
            .sheet(isPresented: $choosing) {
                LiveWaySheet(way: way, names: names, onPickModel: { pickingModel = true }) { live.drive.pick($0); choosing = false }
                    .sheet(isPresented: $pickingModel) {
                        NavigationStack {
                            ModelPicker(job: .live, fromSheet: true) { before in
                                let after = live.chat.app.talkerRoute()
                                if let after, before.map({ $0 != (after.server.id, after.model.id) }) ?? true {
                                    live.drive.restart("Now using \(RealtimePicker.displayName(after.model)).")
                                }
                            }
                        }
                        .background(Ink.coal).environment(\.colorScheme, .dark).preferredColorScheme(.dark)
                    }
            }
    }
    /// The talk writes into a chat on a health folder, which is under the lock.
    private var health: Bool {
        let c = live.chat, app = c.app
        return app.lock.healthFolder(for: c.chat?.id, about: c.about, person: c.secret, store: app.store, links: app.links) != nil
    }
    /// The lock is shut over it: the talk goes on, and nothing of its words is on the screen.
    private var hidden: Bool {
        guard health else { return false }
        _ = live.chat.app.lock.revision
        return live.chat.app.lock.isShut
    }
    private var backState: LiveBack.State {
        LiveBack.State(
            waySheetOpen: choosing,
            voiceSheetOpen: voice != nil,
            lookSheetOpen: live.look.asks
        )
    }
    private func handleBack() {
        switch LiveBack.decide(backState) {
        case .closeWaySheet: choosing = false
        case .closeVoiceSheet: voice = nil
        case .closeLookSheet: live.look.decline()
        case .endTalk: end()
        }
    }
    private var introduces: Binding<Bool> { Binding { live.look.asks } set: { if !$0, live.look.asks { live.look.decline() } } }
    private func begin() { live.start(); UIApplication.shared.isIdleTimerDisabled = true }
    private func leave() { live.end(); UIApplication.shared.isIdleTimerDisabled = false }
    private func moved(_ was: ScenePhase, _ now: ScenePhase) { if now == .background { live.left() } else if now == .active { live.back() } }
    private func over(_ was: Bool, _ now: Bool) { if now { dismiss() } }
    private func seeing(_ was: Bool, _ now: Bool) { if !now { live.look.off() } }
    private func smaller(_ was: Bool, _ now: Bool) { large = false; live.camera(now) }
    private func tellLamp(_ was: LiveLook.Lamp, _ now: LiveLook.Lamp) { tell(now == .off ? "Camera off" : now == .sending ? "Camera sending" : "Camera on") }
    private func tellLine(_ was: String?, _ now: String?) { if let now { tell(now) } }
    private func touch(_ was: LiveModel.Phase, _ now: LiveModel.Phase) -> SensoryFeedback? {
        switch now { case .listening: .selection; case .thinking: .impact(weight: .light); case .speaking: .impact(weight: .medium); default: nil }
    }
    private var page: some View {
        VStack(spacing: 12) {
            header
            if live.askingMic { micAsk } else if live.deaf { offer } else { stage }
            tools
            if !type.isAccessibilitySize, !live.deaf, !(short && filming) { note }
        }
        .padding(.horizontal, 20).padding(.bottom, 8).background(Ink.coal).environment(\.colorScheme, .dark).preferredColorScheme(.dark)
    }
    private var header: some View {
        HStack(alignment: .top, spacing: 12) {
            VStack(alignment: .leading, spacing: 6) {
                Text(hidden ? "In this chat" : live.into).voice(.small, Ink.soft).lineLimit(type.isAccessibilitySize ? 2 : 1)
                HStack(spacing: 8) {
                    Lamp(color: live.deaf ? Ink.faint : live.muted ? Ink.amber : Ink.red, pulse: !live.deaf && !live.muted && live.phase != .fault)
                    if live.deaf { Stencil("Mic off") } else { TimelineView(.periodic(from: live.started, by: 1)) { t in
                        let s = max(0, Int(t.date.timeIntervalSince(live.started)))
                        Stencil("\(live.phase == .fault ? "Mic off" : live.muted ? "Muted" : "On air") · \(s / 60):\(String(format: "%02d", s % 60))", live.muted ? Ink.amberText : Ink.text)
                    } }
                    // Beside the clock while it fits, else on a line of its own, so it never crowds it.
                    if choice, !type.isAccessibilitySize { Spacer(minLength: 12); chip }
                }
                if choice, type.isAccessibilitySize { chip }
                LookLamp(look: live.look)
                if beside { LiveAnswer(live.caption, cap: .accessibility2, align: .leading) }
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            if filming, !inMiddle { LookPreview(look: live.look, height: short ? 96 : 128, large: $large) }
        }
        .padding(.top, 8)
    }
    /// Only where both ways can run is there a choice (invariant 2). The way shown is the one that runs, else the one kept.
    private var choice: Bool { !live.deaf && live.chat.app.liveWayOffered }
    private var way: LiveWay { live.drive.now ?? live.chat.app.settings.liveWay }
    private var names: LiveWaySheet.Names {
        let app = live.chat.app, answered = live.chat.entries.last { $0.roleName == Turn.Role.assistant.rawValue && $0.model?.isEmpty == false }?.model
        let resolved = app.realtimeResolved(), route = resolved?.resolved.model
        let from = route.map { RealtimePicker.from($0.realtimeProbed == true) } ?? ""
        return .init(anytime: live.talker ?? route.map { $0.named ?? $0.id } ?? "", turns: LiveWay.turnsModel(app.model(.chat), models: app.list?.models ?? [], answered: answered), from: from, gone: resolved?.resolved.note ?? "")
    }
    private var chip: some View { LiveWayChip(way: way, model: names.of(way)) { choosing = true } }
    private var stage: some View {
        let done = !live.cards.list.isEmpty && !live.cards.list.contains(where: \.asks)
        return GeometryReader { g in
            // The words come first. The turntable gets smaller for them and then goes, and only what is still too long scrolls.
            let dial = min(g.size.width * 0.78, g.size.height * 0.52)
            ViewThatFits(in: .vertical) {
                content(dial: dial)
                content(dial: dial * 0.45)
                if !inMiddle { content(dial: nil) }
                // The newest words are at the end, so it starts there and follows the answer as it grows, and never runs under the buttons.
                // Behind the lock there is one line, which is first.
                // Nothing waits for an answer once a card is done, so the words come first again and are not cut. The small picture makes room for them.
                ScrollView { content(dial: inMiddle && (large || live.cards.list.isEmpty) ? 128 : nil).frame(maxWidth: .infinity) }.defaultScrollAnchor(hidden || done || (live.waits ?? live.note) != nil && live.said.isEmpty && live.caption.isEmpty ? .top : .bottom).defaultScrollAnchor(hidden || done ? .top : .bottom, for: .sizeChanges)
                    .id(done ? live.cards.list.last?.head : nil)
                    .scrollIndicatorsFlash(onAppear: true).scrollIndicatorsFlash(trigger: live.caption)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }
    private var tools: some View {
        (short ? AnyLayout(HStackLayout(spacing: 20)) : AnyLayout(VStackLayout(spacing: 12))) {
            if sees { VStack(spacing: 8) { if !type.isAccessibilitySize { LookWords(look: live.look) }; if filming { LookButton(look: live.look) } } }
            buttons
        }
    }
    private func tell(_ words: String) { AccessibilityNotification.Announcement(words).post() }

    /// The camera is there only when a picture can be sent.
    private var sees: Bool { !live.deaf && live.chat.app.caps.vision }
    private var filming: Bool { live.look.state.camera }
    /// The preview stands where the turntable is.
    private var inMiddle: Bool { filming && (large || type.isAccessibilitySize && !short) }
    private var short: Bool { height == .compact }
    /// A card that asks fills the place under the picture, so its question stands beside the picture and stays in sight.
    private var beside: Bool { filming && !inMiddle && !short && !hidden && !live.denied && live.tookBack == nil && !live.caption.isEmpty && live.cards.list.contains(where: \.asks) }

    private var buttons: some View {
        HStack(spacing: type.isAccessibilitySize ? 16 : 24) {
            if sees, !live.look.declined || filming {
                round(filming ? "camera.fill" : "camera", on: filming) { live.look.toggle() }.accessibilityLabel("Camera")
            }
            if !live.deaf { round(live.muted ? "mic.slash.fill" : "mic", on: live.muted) { live.mute(!live.muted) }.accessibilityLabel("Mute microphone") }
            Button { end() } label: { Image(systemName: "xmark").font(.system(size: 28, weight: .bold)).foregroundStyle(Ink.onRed).frame(width: 80, height: 80).background(Ink.red, in: .circle) }.accessibilityLabel("End Live")
        }
        .buttonStyle(.plain)
    }
    private func round(_ icon: String, on: Bool, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            Image(systemName: icon).font(.system(size: 22)).foregroundStyle(on ? Ink.ground : Ink.text).frame(width: 64, height: 64)
                .background(on ? Ink.text : .clear, in: .circle).overlay { Circle().strokeBorder(Ink.text, lineWidth: 2) }.contentShape(.circle)
        }
        .accessibilityAddTraits(on ? [.isToggle, .isSelected] : .isToggle)
    }

    private var micAsk: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Display("Microphone", 30)
                Text(PermissionTiming.mic).voice(.body, Ink.soft)
                Pair {
                    Button("Not now") { end() }.buttonStyle(OutlineButton())
                    Button("Allow") { live.allowMic() }.buttonStyle(MainButton())
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize).frame(maxHeight: .infinity)
    }
    private var offer: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Display(live.chat.app.ear.title, 30)
                EarChoice(then: "Start talking", service: { voice = .add(.hear) }) { live.start() }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize).scrollIndicatorsFlash(onAppear: true).frame(maxHeight: .infinity)
    }
    private func content(dial: CGFloat?) -> some View {
        VStack(spacing: 18) {
            if let dial, inMiddle { LookPreview(look: live.look, height: max(dial, 128), large: $large) } else if let dial {
                Turntable(loud: { live.loud }, phase: live.phase, muted: live.muted, size: dial, wave: wave).contentShape(.circle)
                    .onTapGesture { if live.speaksOver { live.speakOver() } }
                    .accessibilityAction(named: "Speak over the answer") { if live.speaksOver { live.speakOver() } }
            }
            if !phase.isEmpty || !type.isAccessibilitySize { Stencil(phase).opacity(phase.isEmpty ? 0 : 1) }
            // Without echo cancelling the iPhone would hear its own answer, so it does not listen while it speaks. The circle is not drawn in
            // every layout, so the same is a button too.
            if live.speaksOver { Button("Speak over the answer") { live.speakOver() }.buttonStyle(WordButton(color: Ink.text)) }
            if !hidden { spokenPart } else if live.denied { micOff.multilineTextAlignment(.center) } else { lockedWords.multilineTextAlignment(.center) }
            if live.look.state.sent > 0 { HStack(spacing: 8) { Lamp(color: Ink.green); Text("Looked at \(LiveLook.pictures(live.look.state.sent))").voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
            if type.isAccessibilitySize, sees { LookWords(look: live.look) }
            if type.isAccessibilitySize, (live.waits ?? live.note) == nil, live.said.isEmpty || live.muted { note }
        }
    }
    /// Everything on the screen that the talk said or did.
    @ViewBuilder private var spokenPart: some View {
        words.multilineTextAlignment(.center)
        // The forecast stands in for the steps once they are done.
        if let w = weather { WeatherCardView(card: w) } else if !track.isEmpty { TrackView(steps: Array(track.suffix(3)), live: true) }
        if !live.cards.list.isEmpty { LiveCardList(cards: live.cards) { live.cards.resolve($0, $1) } undo: { c in Task { await live.undo(c.id) } } }
        if !live.chat.busy { LiveFolder(chat: live.chat) { id in
            if router.live === live { router.endLive(toFolder: id, openChat: id == nil) }
            else { end(); if let id { router.path.append(.folder(id)) } }
        } }
    }
    /// What asks or was done has a card of its own.
    private var track: [Step] { let own = Set(live.cards.list.map(\.id)); return live.chat.steps.filter { !own.contains($0.id) } }
    /// What stands in its place while the lock is shut. Why the microphone stopped is not a word of the talk.
    @ViewBuilder private var lockedWords: some View {
        Text(!live.cards.list.contains(where: \.asks) ? HealthWords.liveHidden : HealthWords.liveHiddenAsks).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
        Button(HealthWords.unlock) { Task { _ = await live.chat.app.lock.unlock() } }.buttonStyle(OutlineButton())
        if let p = live.problem { Text(p).voice(.body, Ink.redText) }
        if live.phase == .fault { Button("Try again") { live.start() }.buttonStyle(WordButton()) }
    }
    @ViewBuilder private var micOff: some View {
        Display("Microphone off", 36)
        Text("Allow the microphone for Caboose in the Settings app to talk.").voice(.body, Ink.soft)
        OpenSettings().buttonStyle(WordButton())
    }
    /// The weather of the turn, from its steps while it runs, then from the answer that it made in this call.
    private var weather: WeatherCard? {
        let steps = live.chat.steps
        if !steps.isEmpty { return steps.contains { $0.state == .running || $0.state == .waiting } ? nil : WeatherTool.card(steps) }
        guard let last = live.chat.entries.last, last.role == .assistant, last.created >= live.started else { return nil }
        return WeatherTool.card(last.steps)
    }
    /// The largest text has room for it only when nobody is talking.
    private var note: some View { Text("Goes on with the screen off. Ends after 5 minutes without a word.").voice(.small, Ink.faint).multilineTextAlignment(.center) }
    private func end() {
        if router.live === live { router.endLive() } else { live.end(); dismiss() }
    }
    private var phase: String {
        if live.muted { return "" }
        return switch live.phase { case .starting: "Starting"; case .listening: "Listening"; case .thinking: "Thinking"; case .speaking: "Speaking"; default: "" }
    }
    @ViewBuilder private var words: some View {
        if live.denied {
            micOff
        } else if let t = live.tookBack {
            LiveAnswer(t, cap: t.count > 40 ? .accessibility2 : .accessibility5)
        } else if beside {
        } else if !live.caption.isEmpty {
            // The whole sentence is on the screen while it is heard, so a long one stops growing before the largest size.
            LiveAnswer(live.caption, cap: live.caption.count > 40 ? .accessibility2 : .accessibility5)
        } else if live.phase == .thinking, !live.chat.streaming.isEmpty {
            LiveAnswer(String(spoken(live.chat.streaming).suffix(160)), cap: .accessibility2)
        } else if live.said.isEmpty, live.problem == nil, (live.waits ?? live.note) == nil || !type.isAccessibilitySize {
            Display(live.phase == .starting ? "One moment" : "Say something", 40)
        }
        if let n = live.waits ?? live.note { Text(n).voice(.body, Ink.soft) }
        if let p = live.problem { Text(p).voice(.body, Ink.redText) }
        if live.phase == .fault, !live.denied { Button("Try again") { live.start() }.buttonStyle(WordButton()) }
        if !live.said.isEmpty, live.caption.isEmpty || !type.isAccessibilitySize { Text("\"\(live.said)\"").voice(.small, Ink.faint).lineLimit(3) }
    }
}

/// An answer in Live in the body face, never in the stencil capitals of the state word.
private struct LiveAnswer: View {
    let text: String
    let cap: DynamicTypeSize
    @ScaledMetric(relativeTo: .title3) private var points: CGFloat = 28
    let align: TextAlignment
    init(_ text: String, cap: DynamicTypeSize, align: TextAlignment = .center) { self.text = text; self.cap = cap; self.align = align }
    var body: some View {
        Text(text).font(Face.text(points, 700)).foregroundStyle(Ink.text).multilineTextAlignment(align)
            .fixedSize(horizontal: false, vertical: true).dynamicTypeSize(...cap).accessibilityLabel(text)
    }
}
