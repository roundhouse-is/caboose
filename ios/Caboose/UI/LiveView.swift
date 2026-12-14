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
    @Environment(\.scenePhase) private var scene
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(spacing: 12) {
            HStack(spacing: 8) {
                Lamp(color: live.deaf ? Ink.faint : live.muted ? Ink.amber : Ink.red, pulse: !live.deaf && !live.muted && live.phase != .fault)
                if live.deaf { Stencil("Mic off") } else { TimelineView(.periodic(from: live.started, by: 1)) { t in
                    let s = max(0, Int(t.date.timeIntervalSince(live.started)))
                    Stencil("\(live.phase == .fault ? "Mic off" : live.muted ? "Muted" : "On air") · \(s / 60):\(String(format: "%02d", s % 60))", live.muted ? Ink.amberText : Ink.text)
                } }
                Spacer()
            }
            .frame(minHeight: 44)
            if live.deaf { offer } else { GeometryReader { g in
                // The words come first. The turntable gets smaller for them and then goes, and only what is still too long scrolls.
                let dial = min(g.size.width * 0.78, g.size.height * 0.52)
                ViewThatFits(in: .vertical) {
                    content(dial: dial)
                    content(dial: dial * 0.45)
                    content(dial: nil)
                    ScrollView { content(dial: nil).frame(maxWidth: .infinity) }.scrollIndicatorsFlash(onAppear: true).scrollIndicatorsFlash(trigger: live.caption)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } }
            HStack(spacing: 24) {
                if !live.deaf { Button { live.muted.toggle() } label: {
                    Image(systemName: live.muted ? "mic.slash.fill" : "mic").font(.system(size: 22)).foregroundStyle(live.muted ? Ink.ground : Ink.text).frame(width: 64, height: 64)
                        .background(live.muted ? Ink.text : .clear, in: .circle).overlay { Circle().strokeBorder(Ink.text, lineWidth: 2) }
                }
                .accessibilityLabel("Mute microphone").accessibilityAddTraits(live.muted ? [.isToggle, .isSelected] : .isToggle) }
                Button { end() } label: { Image(systemName: "xmark").font(.system(size: 28, weight: .bold)).foregroundStyle(Ink.onRed).frame(width: 80, height: 80).background(Ink.red, in: .circle) }.accessibilityLabel("End Live")
            }
            .buttonStyle(.plain)
            if !type.isAccessibilitySize, !live.deaf { note }
        }
        .padding(.horizontal, 20).padding(.bottom, 8).background(Ink.coal).environment(\.colorScheme, .dark).preferredColorScheme(.dark)
        .sheet(item: Binding { live.chat.approval } set: { if $0 == nil { live.chat.resolve(.no) } }) { a in
            ScrollView { ApprovalCard(approval: a) { live.chat.resolve($0) }.padding(16) }.scrollBounceBehavior(.basedOnSize).background(Ink.ground).presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
        }
        .sensoryFeedback(trigger: live.phase) { _, now in switch now { case .listening: .selection; case .thinking: .impact(weight: .light); case .speaking: .impact(weight: .medium); default: nil } }
        .onAppear { live.start(); UIApplication.shared.isIdleTimerDisabled = true }
        // Also when a Shortcut opens another chat while this one is on.
        .onDisappear { live.end(); UIApplication.shared.isIdleTimerDisabled = false }
        .onChange(of: scene) { if scene == .background { live.muted = true } }
    }

    private var offer: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Display("Listen on this iPhone", 30)
                EarOffer(why: "Your server cannot listen.", then: "Start talking") { live.start() }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .scrollBounceBehavior(.basedOnSize).scrollIndicatorsFlash(onAppear: true).frame(maxHeight: .infinity)
    }
    private func content(dial: CGFloat?) -> some View {
        VStack(spacing: 18) {
            if let dial { Turntable(level: live.level, thinking: live.phase == .thinking, muted: live.muted, size: dial) }
            if !phase.isEmpty || !type.isAccessibilitySize { Stencil(phase).opacity(phase.isEmpty ? 0 : 1) }
            words.multilineTextAlignment(.center)
            if !live.chat.steps.isEmpty { TrackView(steps: Array(live.chat.steps.suffix(3)), live: true) }
            if type.isAccessibilitySize, live.muted { note }
        }
    }
    /// The largest text has room for it only when nobody is talking. Leaving Caboose mutes, so it stands there when somebody comes back.
    private var note: some View { Text("The microphone is off while Caboose is not on the screen.").voice(.small, Ink.faint).multilineTextAlignment(.center) }
    private func end() { live.end(); dismiss() }
    private var phase: String {
        if live.muted { return "" }
        return switch live.phase { case .listening: "Listening"; case .thinking: "Thinking"; case .speaking: "Speaking"; default: "" }
    }
    @ViewBuilder private var words: some View {
        if live.denied {
            Display("Microphone off", 36)
            Text("Allow the microphone for Caboose in the Settings app to talk.").voice(.body, Ink.soft)
            OpenSettings().buttonStyle(WordButton())
        } else if !live.caption.isEmpty {
            // The whole sentence is on the screen while it is heard, so a long one stops growing before the largest size.
            Display(live.caption, live.caption.count > 110 ? 24 : 30).dynamicTypeSize(...(live.caption.count > 50 ? DynamicTypeSize.accessibility2 : .accessibility5))
        } else if live.phase == .thinking, !live.chat.streaming.isEmpty {
            Display(String(spoken(live.chat.streaming).suffix(160)), 24).dynamicTypeSize(...DynamicTypeSize.accessibility2)
        } else if live.said.isEmpty, live.problem == nil, live.note == nil || !type.isAccessibilitySize {
            Display("Say something", 40)
        }
        if let n = live.note { Text(n).voice(.body, Ink.soft) }
        if let p = live.problem { Text(p).voice(.body, Ink.redText) }
        if live.phase == .fault, !live.denied { Button("Try again") { live.start() }.buttonStyle(WordButton()) }
        if !live.said.isEmpty, live.caption.isEmpty || !type.isAccessibilitySize { Text("\"\(live.said)\"").voice(.small, Ink.faint).lineLimit(3) }
    }
}
