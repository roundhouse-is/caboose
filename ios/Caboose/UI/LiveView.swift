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
    /// A part of a card that a tap opens grows under the finger, so from the first touch on the cards stay where they are, until the next card comes.
    @State private var held = false
    /// The keyboard is up. Who types into a card needs its field and its button over it, so the buttons of Live give their room and come back with the keyboard closed.
    @State private var types = false
    /// From the first word of the talk on the turntable is small. It does not grow again, so nothing moves a second time.
    @State private var begun = false
    /// 0 while the turntable is large, 1 once it is small, and what is between while it moves.
    @State private var gone: CGFloat = 0
    @State private var answer = LiveAnswer("")
    /// Where the words of the answer end.
    @State private var bottom: CGFloat = 0
    /// The height of the window.
    @State private var tall: CGFloat = 800
    @ScaledMetric(relativeTo: .body) private var unit: CGFloat = 1
    @Environment(\.accessibilityReduceMotion) private var still
    /// Kept here, so that the wave goes on when the turntable gets another size.
    @State private var wave = LiveWave()
    @State private var voice: PowerSheet?
    @State private var choosing = false
    @State private var pickingModel = false
    @State private var tagHeight: CGFloat = 0
    @State private var asksHeight: CGFloat = 0
    @State private var chartLook = ChartLook()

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
            .onChange(of: spokeOnce, initial: true) { if spokeOnce { begun = true } }
            .onChange(of: up, initial: true) { withAnimation(still ? nil : .timingCurve(0.2, 0.7, 0.2, 1, duration: 0.3)) { gone = up ? 1 : 0 } }
            .onChange(of: text, initial: true) { answer.next(text) }
            // A picture that was made large would push the question away.
            .onChange(of: question?.id) {
                if question != nil {
                    large = false
                    live.rich.onAskArrived()
                }
            }
            .onChange(of: live.chat.entries.count) { live.refreshRichFiles() }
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
            .viewerUnderLock(item: fullScreenViewer, covered: viewerCovered) { viewerContent($0) }
            .sheetUnderLock(item: docViewer, covered: { _ in health }) { v in
                if case .document(_, let docId) = v {
                    DocumentSheet(chat: live.chat, removal: live.chat.removal, reading: .init(doc: docId))
                }
            }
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
            lookSheetOpen: live.look.asks,
            viewerOpen: live.rich.viewer != nil
        )
    }
    private func handleBack() {
        switch LiveBack.decide(backState) {
        case .closeWaySheet: choosing = false
        case .closeVoiceSheet: voice = nil
        case .closeLookSheet: live.look.decline()
        case .closeViewer:
            live.rich.closeViewer()
            live.refreshRichFiles()
        case .endTalk: end()
        }
    }
    private var fullScreenViewer: Binding<LiveViewer?> {
        Binding(
            get: { live.rich.viewer?.isDocumentSheet == false ? live.rich.viewer : nil },
            set: { if $0 == nil, live.rich.viewer?.isDocumentSheet == false { live.rich.closeViewer(); live.refreshRichFiles() } }
        )
    }
    private var docViewer: Binding<LiveViewer?> {
        Binding(
            get: { live.rich.viewer?.isDocumentSheet == true ? live.rich.viewer : nil },
            set: { if $0 == nil, live.rich.viewer?.isDocumentSheet == true { live.rich.closeViewer() } }
        )
    }
    private func viewerCovered(_ v: LiveViewer) -> Bool {
        if health { return true }
        let app = live.chat.app
        switch v {
        case .picture(_, _, let startId):
            return live.chat.entries.first { $0.id == startId }.map { app.asks($0, in: live.chat.store) } ?? false
        case .chart, .document:
            return false
        case .paper(_, _, let file, let paperHealth, let medical):
            return paperHealth || app.store.privates.asks(live.chat.store.media.appending(path: file), medical: medical)
        }
    }
    @ViewBuilder private func viewerContent(_ v: LiveViewer) -> some View {
        switch v {
        case .picture(_, let entryIds, let startId):
            let ready = entryIds.compactMap { id in live.chat.entries.first { $0.id == id } }
            if let start = ready.first(where: { $0.id == startId }) ?? ready.first {
                PictureSheet(store: live.chat.store, entry: start, removal: live.chat.removal, all: ready, marks: !health, residue: live.chat.residue)
            } else {
                Ink.coal.onAppear { live.rich.closeViewer(); live.refreshRichFiles() }
            }
        case .chart(_, let chart):
            LargeChart(chart: chart, look: $chartLook)
        case .paper(_, let name, let file, let paperHealth, let medical):
            CardPages(paper: CardPages.Paper(name: name, file: file, store: live.chat.store, health: paperHealth, medical: medical))
        case .document:
            Ink.ground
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
        Group {
            // A short window has no height for all of it in one column: the turntable and the buttons go to the left, and the words have the
            // whole height.
            if short {
                HStack(alignment: .top, spacing: 30) {
                    VStack(spacing: 0) { header; side; if !types { buttons } }.frame(width: 300).accessibilityElement(children: .contain).accessibilitySortPriority(1)
                    VStack(spacing: 8) { middle; camera }.padding(.top, 8).accessibilityElement(children: .contain)
                }
            } else {
                VStack(spacing: 0) {
                    if !types || !big { header }
                    middle.padding(.top, LiveRoom.gap)
                    if !types { camera.padding(.top, 8); buttons.padding(.top, 12) }
                }
            }
        }
        .padding(.horizontal, 20).padding(.bottom, 8).onGeometryChange(for: CGFloat.self) { $0.size.height } action: { tall = $0 }
        .background(Ink.coal).environment(\.colorScheme, .dark).preferredColorScheme(.dark)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in types = true }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in types = false }
    }
    @ViewBuilder private var middle: some View { if live.askingMic { micAsk } else if live.deaf { offer } else { stage } }
    private var header: some View {
        VStack(alignment: .leading, spacing: 6) {
            // The camera is told beside the place, so that it moves nothing under it.
            HStack(spacing: 12) {
                Text(hidden ? "In this chat" : live.into).voice(.small, Ink.soft).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                if !big { LookLamp(look: live.look) }
            }
            HStack(spacing: 8) {
                Lamp(color: live.deaf ? Ink.faint : live.muted ? Ink.amber : Ink.red, pulse: !live.deaf && !live.muted && live.phase != .fault)
                if live.deaf { Stencil("Mic off") } else { TimelineView(.periodic(from: live.started, by: 1)) { t in
                    let s = max(0, Int(t.date.timeIntervalSince(live.started)))
                    Stencil("\(live.phase == .fault ? "Mic off" : live.muted ? "Muted" : "On air") · \(s / 60):\(String(format: "%02d", s % 60))", live.muted ? Ink.amberText : Ink.text)
                } }
                // Large text leaves no room for it here, so it scrolls with the words.
                if choice, !big { Spacer(minLength: 12); chip }
            }
            if big { LookLamp(look: live.look) }
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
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
    /// Beside the words in a short window: nothing of it moves.
    private var side: some View {
        GeometryReader { g in
            VStack(spacing: 6) {
                let room = min(150, g.size.height - 8 - 18 * unit - (still ? 20 : 0))
                if filming { LookPreview(look: live.look, height: max(72, room), large: .constant(false)) } else if room >= 60, !live.deaf { dial(room) }
                Stencil(phase).opacity(phase.isEmpty ? 0 : 1)
            }
            .frame(width: g.size.width, height: g.size.height)
        }
    }
    private func dial(_ size: CGFloat) -> some View {
        MovingTurntable(loud: { live.loud }, phase: live.phase, muted: live.muted, size: size, wave: wave).contentShape(.circle)
            .onTapGesture { if live.speaksOver { live.speakOver() } }
    }
    private var stage: some View {
        GeometryReader { g in
            let beside = short ? 0 : LiveRoom.dial(tall, big: big), room = g.size.height - LiveStage.startTop - 28 - 130 * unit
            // At the start it leaves the room that the words under it need.
            let first: CGFloat = short || big && hasNote || room < 96 ? 0 : min(280, room, g.size.width)
            let pictureH = short ? 0 : (filming ? (large ? 260 : 96) : beside + (still ? 20 : 0))
            let restBudget = LiveRoom.place(
                room: g.size.height,
                picture: pictureH,
                tag: short ? 0 : tagHeight,
                line: points * 1.25,
                lines: LiveRoom.lines(tall),
                asks: question == nil ? 0 : asksHeight,
                rest: g.size.height
            ).rest
            LiveStage(up: up, gone: gone, start: first, small: beside, films: filming && !short, big: big, level: still ? 20 : 0, line: points * 1.25, lines: LiveRoom.lines(tall)) {
                ZStack { if filming, !short { LookPreview(look: live.look, height: large ? 260 : 96, large: $large) } else if !short { dial(first + (beside - first) * gone) } }
                ZStack { if up, !short { tag(beside).onGeometryChange(for: CGFloat.self) { $0.size.height } action: { tagHeight = $0 } } }.modifier(Last(gone: up ? gone : 1))
                FollowedWords(answer: answer, bottom: bottom, revealId: big ? live.rich.revealId : nil, revealToken: big ? live.rich.revealToken : 0) {
                    if up { spokenPart } else { hello.padding(.top, first > 0 ? LiveStage.startTop + first + 28 + (still ? 20 : 0) : 0) }
                }
                // The words come where the turntable has left.
                .modifier(Last(gone: up ? gone : 1))
                ZStack { if up, !big, !hidden { Snug { ScrollView { others(restBudget: restBudget) }.defaultScrollAnchor(live.cards.list.isEmpty && live.rich.isEmpty || held ? .top : .bottom).scrollBounceBehavior(.basedOnSize).fades().simultaneousGesture(TapGesture().onEnded { held = true }).onChange(of: live.cards.list.last?.id) { held = false }.onChange(of: live.rich.items.last?.id) { held = false }.onChange(of: live.rich.work.isVisible) { held = false } } } }
                ZStack { if up, !hidden, let c = question { LiveAsks(cards: live.cards, card: c) { live.cards.resolve($0, $1) }.id(c.id).onGeometryChange(for: CGFloat.self) { $0.size.height } action: { asksHeight = $0 } } }
            }
            .clipped()
        }
    }
    /// The state, and what the person said, beside the turntable.
    private func tag(_ beside: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if !phase.isEmpty { Stencil(phase) }
            if !big { over }
            if !big, !hidden, !live.said.isEmpty {
                Text("“\(live.said)”").voice(.small, Ink.soft).multilineTextAlignment(.leading).lineLimit(live.speaksOver ? 1 : beside < 96 || unit > 1.15 ? 2 : 3)
            }
        }
    }
    /// Without echo cancelling the iPhone would hear its own answer, so it does not listen while it speaks. The circle is not drawn in every
    /// layout, so the same is a button too.
    @ViewBuilder private var over: some View { if live.speaksOver { Button("Speak over the answer") { live.speakOver() }.buttonStyle(WordButton(color: Ink.text)) } }
    /// Before the first word.
    @ViewBuilder private var hello: some View {
        VStack(spacing: 10) {
            if hidden, !live.denied { lockedWords } else if live.denied { micOff } else {
                if !(big && hasNote) { Display(live.phase == .starting || live.phase == .thinking ? "One moment" : "Say something", 40) }
                if let n = live.waits ?? live.note { Text(n).voice(.body, Ink.soft) }
                // Only here: that is when a person needs to know it.
                if !(big && hasNote) { Text("Goes on with the screen off.").voice(.small, Ink.soft) }
            }
            if big { more }
        }
        .multilineTextAlignment(.center).frame(maxWidth: .infinity)
    }
    /// What large text has no room for on the edges.
    @ViewBuilder private var more: some View { if choice { chip }; if sees, question == nil { LookWords(look: live.look) } }
    @ViewBuilder private var camera: some View {
        if sees {
            // A short window has the height for one row of it only. In the largest text a card that asks needs the room of the button.
            let row = short && !big ? AnyLayout(HStackLayout(spacing: 16)) : AnyLayout(VStackLayout(spacing: 8))
            row { if !big { LookWords(look: live.look) }; if filming, !(big && question != nil) { LookButton(look: live.look) } }
        }
    }
    private func tell(_ words: String) { AccessibilityNotification.Announcement(words).post() }

    /// The camera is there only when a picture can be sent.
    private var sees: Bool { !live.deaf && live.chat.app.caps.vision }
    private var filming: Bool { live.look.state.camera }
    private var big: Bool { type.isAccessibilitySize }
    private var hasNote: Bool { (live.waits ?? live.note) != nil }
    private var question: LiveCard? { live.cards.list.first(where: \.asks) }
    /// Something was said, done or went wrong.
    private var spokeOnce: Bool {
        !live.denied && (!live.said.isEmpty || !live.caption.isEmpty || live.tookBack != nil || live.problem != nil || !live.chat.steps.isEmpty || !live.cards.list.isEmpty || !live.rich.isEmpty)
    }
    private var up: Bool { !live.denied && (begun || spokeOnce || filming) }
    /// The answer that stands in Live.
    private var text: String {
        if hidden || !up { return "" }
        if let t = live.tookBack { return t }
        if !live.caption.isEmpty { return live.caption }
        return live.phase == .thinking ? spoken(live.chat.streaming) : ""
    }
    /// The first words of an answer give the size, so one that grows does not get smaller while somebody reads it. It grows with the text of
    /// the iPhone, less than the small print does, for it is large from the start.
    private var points: CGFloat {
        if big { return min(max(36, 17 * unit), 44) }
        return (short || tall < 700 ? 24 : answer.first.count > 110 ? 22 : 28) * min(max(unit, 0.9), 1.3)
    }
    private var short: Bool { height == .compact }
    private var buttons: some View {
        HStack(spacing: big ? 16 : 24) {
            if sees, !live.look.declined || filming {
                round(filming ? "camera.fill" : "camera", on: filming) { live.look.toggle() }.accessibilityLabel("Camera").accessibilitySortPriority(3)
            }
            if !live.deaf { round(live.muted ? "mic.slash.fill" : "mic", on: live.muted) { live.mute(!live.muted) }.accessibilityLabel("Mute microphone").accessibilitySortPriority(2) }
            Button { end() } label: { Image(systemName: "xmark").font(.system(size: 28, weight: .bold)).foregroundStyle(Ink.onRed).frame(width: 80, height: 80).background(Ink.red, in: .circle) }.accessibilityLabel("End Live").accessibilitySortPriority(1)
        }
        // By itself VoiceOver reads the largest one first, because its edge is higher.
        .buttonStyle(.plain).accessibilityElement(children: .contain)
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
    /// The words of the talk. In large text the cards are as high as the screen, so all of it scrolls as one.
    private var spokenPart: some View {
        VStack(alignment: .leading, spacing: 10) {
            if hidden { lockedWords } else {
                VStack(alignment: .leading, spacing: 10) {
                    // On its side the turntable strip is hidden, so keep what was heard above the answer.
                    if short, !live.said.isEmpty { Text("“\(live.said)”").voice(.small, Ink.soft).lineLimit(2, reservesSpace: true) }
                    words
                    // On its side there is no turntable to tap. It is followed with the words, or a long answer would hide it.
                    if big || short { over }
                }
                .frame(maxWidth: .infinity, alignment: .leading).onGeometryChange(for: CGFloat.self) { $0.size.height } action: { bottom = $0 }
                if let n = live.waits ?? live.note { Text(n).voice(.small, Ink.soft) }
                if let p = live.problem, !text.isEmpty { Text(p).voice(.small, Ink.redText) }
                if live.phase == .fault { Button("Try again") { live.start() }.buttonStyle(WordButton()) }
                if big { others(restBudget: tall).padding(.top, 4) }
            }
            if big { more }
        }
        .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
    }
    @ViewBuilder private var words: some View {
        if !text.isEmpty {
            // In the body face, never in the stencil capitals of the state word.
            Text(text).font(Face.text(points, 700)).foregroundStyle(Ink.text).lineHeight(.multiple(factor: 1.25)).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("live-answer")
        } else if let p = live.problem { Text(p).voice(.body, Ink.redText) } else if !live.said.isEmpty {
            // Where it does not stand beside the turntable it stands for the answer until that comes.
            if big && !short { Text("“\(live.said)”").voice(.body, Ink.soft) }
        } else if !begun, live.cards.list.isEmpty, live.rich.isEmpty { Text(live.phase == .starting ? "One moment" : "Say something").font(Face.text(points, 700)).foregroundStyle(Ink.text) }
    }
    /// The cards that ask nothing. The newest stands on the buttons.
    private func others(restBudget: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if live.look.state.sent > 0 { HStack(spacing: 8) { Lamp(color: Ink.green); Text("Looked at \(LiveLook.pictures(live.look.state.sent))").voice(.small, Ink.soft) }.accessibilityElement(children: .combine) }
            // The forecast stands in for the steps once they are done.
            if let w = weather { WeatherCardView(card: w, talk: true) } else if !track.isEmpty { TrackView(steps: Array(track.suffix(3)), live: true) }
            if !live.chat.busy { LiveFolder(chat: live.chat) { id in
                if router.live === live { router.endLive(toFolder: id, openChat: id == nil) }
                else { end(); if let id { router.path.append(.folder(id)) } }
            } }
            let hasCards = live.cards.list.contains(where: { $0.id != question?.id })
            let hasRich = !live.rich.isEmpty
            let lastCardTurn = live.cards.list.last(where: { $0.id != question?.id })?.turn ?? 0
            let cardsBelow = hasCards && hasRich && LiveRichOrder.cardsAreNewer(
                lastCardTurn: lastCardTurn,
                lastRichTurn: live.rich.items.last?.turn ?? 0,
                workVisible: live.rich.work.isVisible
            )
            if cardsBelow {
                richStack(restBudget: restBudget, foldAll: true)
                cardList(foldAll: false)
            } else {
                if hasCards { cardList(foldAll: hasRich) }
                if hasRich { richStack(restBudget: restBudget, foldAll: false) }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    private func cardList(foldAll: Bool) -> some View {
        LiveCardList(cards: live.cards, but: question?.id, foldAll: foldAll) { live.cards.resolve($0, $1) } undo: { c in Task { await live.undo(c.id) } }
    }
    private func richStack(restBudget: CGFloat, foldAll: Bool) -> some View {
        LiveRichStack(
            rich: live.rich,
            store: live.chat.store,
            windowHeight: tall,
            restBudget: restBudget,
            big: big,
            short: short,
            foldAll: foldAll,
            stopWork: { live.stopWork() }
        )
    }
    /// What asks, works in the working row, or has a card of its own stays out of the step line.
    private var track: [Step] {
        let own = Set(live.cards.list.map(\.id)).union(live.rich.hiddenStepIds)
        return live.chat.steps.filter { !own.contains($0.id) }
    }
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
    private func end() {
        if router.live === live { router.endLive() } else { live.end(); dismiss() }
    }
    private var phase: String {
        if live.muted { return "" }
        return switch live.phase { case .starting: "Starting"; case .listening: "Listening"; case .thinking: "Thinking"; case .speaking: "Speaking"; default: "" }
    }
}
