import SwiftUI

extension LiveModel: Identifiable {}

private nonisolated struct Ties: Shape {
    func path(in rect: CGRect) -> Path {
        let r = min(rect.width, rect.height) / 2, c = CGPoint(x: rect.midX, y: rect.midY)
        var p = Path(ellipseIn: CGRect(x: c.x - r + 1.5, y: c.y - r + 1.5, width: 2 * r - 3, height: 2 * r - 3))
        for i in 0..<24 {
            let a = Double(i) * .pi / 12
            p.move(to: CGPoint(x: c.x + r * 0.8 * cos(a), y: c.y + r * 0.8 * sin(a)))
            p.addLine(to: CGPoint(x: c.x + (r - 2) * cos(a), y: c.y + (r - 2) * sin(a)))
        }
        return p
    }
}

/// The turntable: a ring with ties that turns, and the level of the voice in its middle.
private struct Turntable: View {
    let level: Double, thinking: Bool, muted: Bool
    let size: CGFloat
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        ZStack {
            TimelineView(.animation(minimumInterval: 1 / 30, paused: still)) { t in
                Ties().stroke(Ink.line, lineWidth: 3)
            .rotationEffect(.degrees(still ? 0 : t.date.timeIntervalSinceReferenceDate * (thinking ? 60 : 15)))
            }
            Circle().strokeBorder(Ink.red.opacity(muted ? 0.3 : 0.9), lineWidth: 3).frame(width: size * (0.64 + 0.1 * (still ? 0 : level)))
            Circle().strokeBorder(Ink.text, lineWidth: 2).frame(width: size * 0.62)
            HStack(spacing: min(5, size * 0.03)) {
                ForEach(0..<7, id: \.self) { i in
                    RoundedRectangle(cornerRadius: 2).fill(i.isMultiple(of: 2) ? Ink.text : Ink.red).frame(width: min(6, size * 0.035), height: min(8, size * 0.05) + size * 0.22 * level * (0.6 + 0.4 * sin(Double(i) * 1.7)))
                }
            }
            .animation(.linear(duration: 0.09), value: level)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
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
    @State private var voice: PowerSheet?
    @State private var choosing = false
    @State private var pickingModel = false
    @State private var hiddenApproval: UUID?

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
            .onChange(of: live.chat.approval?.id) { _, now in
                if now == nil || now != hiddenApproval { hiddenApproval = nil }
            }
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
            .sheetUnderLock(item: approval, covered: { _ in health }, when: .closes, content: card)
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
    /// Closing the sheet hides the question without answering yes or no; the question still waits. The lock closes it too, and it is there
    /// again after the unlock.
    private var approval: Binding<Approval?> {
        Binding {
            guard !hidden, let a = live.chat.approval, a.id != hiddenApproval else { return nil }
            return a
        } set: {
            if $0 == nil, !hidden, let a = live.chat.approval {
                hiddenApproval = a.id
            }
        }
    }
    private var waitingApprovalHidden: Bool {
        live.chat.approval != nil && hiddenApproval == live.chat.approval?.id
    }
    private var backState: LiveBack.State {
        LiveBack.State(
            waySheetOpen: choosing,
            voiceSheetOpen: voice != nil,
            lookSheetOpen: live.look.asks,
            approvalSheetOpen: approval.wrappedValue != nil
        )
    }
    private func handleBack() {
        switch LiveBack.decide(backState) {
        case .closeWaySheet: choosing = false
        case .closeVoiceSheet: voice = nil
        case .closeLookSheet: live.look.decline()
        case .closeApprovalSheet: hiddenApproval = live.chat.approval?.id
        case .endTalk: end()
        }
    }
    private var introduces: Binding<Bool> { Binding { live.look.asks } set: { if !$0, live.look.asks { live.look.decline() } } }
    private func card(_ a: Approval) -> some View {
        ScrollView { ApprovalCard(approval: a) { live.chat.resolve($0) }.padding(16) }
            .scrollBounceBehavior(.basedOnSize).background(Ink.ground).presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
    }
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
        GeometryReader { g in
            // The words come first. The turntable gets smaller for them and then goes, and only what is still too long scrolls.
            let dial = min(g.size.width * 0.78, g.size.height * 0.52)
            ViewThatFits(in: .vertical) {
                content(dial: dial)
                content(dial: dial * 0.45)
                if !inMiddle { content(dial: nil) }
                // The newest words are at the end, so it starts there and follows the answer as it grows, and never runs under the buttons.
                // Behind the lock there is one line, which is first.
                ScrollView { content(dial: inMiddle ? 128 : nil).frame(maxWidth: .infinity) }.defaultScrollAnchor(hidden || (live.waits ?? live.note) != nil && live.said.isEmpty && live.caption.isEmpty ? .top : .bottom).defaultScrollAnchor(hidden ? .top : .bottom, for: .sizeChanges)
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
                Turntable(level: live.level, thinking: live.phase == .thinking || live.phase == .starting, muted: live.muted, size: dial).contentShape(.circle)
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
        if let w = weather { WeatherCardView(card: w) } else if !live.chat.steps.isEmpty { TrackView(steps: Array(live.chat.steps.suffix(3)), live: true) }
        if waitingApprovalHidden {
            Button { hiddenApproval = nil } label: {
                HStack(spacing: 8) {
                    Lamp(color: Ink.amber)
                    Text("Needs your OK").voice(.strong, Ink.text)
                }
            }
            .buttonStyle(OutlineButton())
        }
        if !live.chat.busy { LiveFolder(chat: live.chat) { id in
            if router.live === live { router.endLive(toFolder: id, openChat: id == nil) }
            else { end(); if let id { router.path.append(.folder(id)) } }
        } }
    }
    /// What stands in its place while the lock is shut. Why the microphone stopped is not a word of the talk.
    @ViewBuilder private var lockedWords: some View {
        Text(live.chat.approval == nil ? HealthWords.liveHidden : HealthWords.liveHiddenAsks).voice(.body, Ink.soft).fixedSize(horizontal: false, vertical: true)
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
    init(_ text: String, cap: DynamicTypeSize) { self.text = text; self.cap = cap }
    var body: some View {
        Text(text).font(Face.text(points, 700)).foregroundStyle(Ink.text).multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true).dynamicTypeSize(...cap).accessibilityLabel(text)
    }
}
