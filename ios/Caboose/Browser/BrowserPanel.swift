import SwiftUI
import WebKit

/// Opens the browser panel over the app when the person asks for it. The panel never opens by itself.
struct BrowserPanelHost: ViewModifier {
    func body(content: Content) -> some View {
        let task = Browser.shared.shown
        return content.fullScreenCover(item: Binding(get: { task }, set: { next in
            if next == nil { Browser.shared.hide() }
        })) { shown in
            BrowserPanel(task: shown)
        }
    }
}

/// The page of one task over the app. Only the person opens it.
struct BrowserPanel: View {
    let task: BrowserTask
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(spacing: 0) {
            top
            if let approval = task.approval, type.isAccessibilitySize {
                // Where the window is too short for the whole card, the question scrolls and Stop keeps its place.
                approvalCard(approval)
            } else {
                if let approval = task.approval {
                    approvalCard(approval)
                } else if let turn = task.turn {
                    turnCard(turn)
                } else {
                    strip
                }
                ZStack(alignment: .topLeading) {
                    BrowserWebView(task: task)
                    if !task.drawn {
                        Ink.ground
                    }
                    // Touching the page while the agent drives pauses it, so the person can take over.
                    if task.mode == .running {
                        Color.clear.contentShape(Rectangle()).onTapGesture { task.takeOver() }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()
                .overlay(alignment: .top) {
                    if let note = task.blockedNote, !note.isEmpty {
                        Text(note).voice(.small, Ink.redText).padding(.horizontal, 12).padding(.vertical, 8)
                            .frame(maxWidth: .infinity, alignment: .leading).background(Ink.raised)
                    }
                }
                if task.mode != .yours, task.approval == nil { trace }
            }
            controls
        }
        .background(Ink.ground.ignoresSafeArea())
        .sensoryFeedback(.warning, trigger: task.approval?.id, condition: { _, now in now != nil })
        .onAppear { BrowserJar.prepare() }
    }

    private var top: some View {
        HStack(spacing: 8) {
            Button("Close", systemImage: "xmark") { Browser.shared.hide() }
                .labelStyle(.iconOnly).font(.system(size: 17, weight: .semibold)).foregroundStyle(Ink.text).target()
                .accessibilityLabel("Close the browser")
            VStack(alignment: .leading, spacing: 0) {
                if !task.host.isEmpty { Text(task.title.isEmpty ? task.host : task.title).voice(.smallStrong).lineLimit(2) }
                if !task.url.isEmpty {
                    Text(task.url.replacingOccurrences(of: "https://", with: "").replacingOccurrences(of: "http://", with: "").prefix(64))
                        .voice(.monoSmall, Ink.soft).lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Image(systemName: task.mode == .yours || task.openedByUser ? "lock.open" : "lock")
                .font(.footnote.weight(.semibold)).foregroundStyle(Ink.soft)
                .accessibilityLabel(task.mode == .yours || task.openedByUser ? "You have the page" : "Read only while the agent drives")
        }
        .padding(.horizontal, 8)
        .padding(.top, 4)
        .background(Ink.ground)
    }

    private var strip: some View {
        let color: Color = switch task.mode {
        case .running, .waiting, .yours: Ink.amber
        default: Ink.faint
        }
        let base = task.mode == .idle ? "Done" : task.mode.tag
        let tag = task.privateTask ? "Private · \(base)" : base
        let copy: String = switch task.mode {
        case .idle: task.privateTask ? PrivateWords.panelIdle : "The answer is in the chat."
        case .running: "Step \(task.step)."
        case .waiting: "Needs your OK."
        case .yours: task.turn.map { $0.copy("page", "tap Continue") } ?? BrowserUiWords.driving
        case .queued: "Waiting for its turn."
        case .stopped: "Stopped. Nothing more will be done."
        }
        return Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 10) { Lamp(color: color, pulse: task.mode == .running); Stencil(tag, Ink.text) }
                    Text(copy).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            } else {
                HStack(spacing: 10) {
                    Lamp(color: color, pulse: task.mode == .running)
                    Stencil(tag, Ink.text)
                    Text(copy).voice(.small, Ink.soft).frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .padding(.horizontal, 14).padding(.vertical, 8).frame(maxWidth: .infinity, alignment: .leading)
        .background(color == Ink.amber ? Ink.amberFill : Ink.surface)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(tag). \(copy)")
    }

    private func turnCard(_ turn: YourTurn) -> some View {
        let copy = turn.copy("page", "tap Continue")
        return VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) { Lamp(color: Ink.amber); Stencil(turn.title, Ink.text).fixedSize(horizontal: false, vertical: true) }
                .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).background(Ink.amberFill)
            Text(copy).voice(.small).fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading)
        }
        .card(Ink.amber, fill: Ink.surface)
        .padding(10)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(turn.title). \(task.host). \(copy)")
    }

    private func approvalCard(_ a: BrowserApproval) -> some View {
        let showHost = a.act != nil && !a.host.isEmpty && !a.lines.contains { $0.contains(a.host) }
        let spoken = ([a.title] + (showHost ? [a.host] : []) + a.lines + [a.consequence]).joined(separator: ". ")
        return VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true); Stencil(a.title, Ink.text).fixedSize(horizontal: false, vertical: true) }
                .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).background(Ink.amberFill)
            if type.isAccessibilitySize {
                ScrollView { approvalText(a, showHost: showHost) }.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            } else {
                approvalText(a, showHost: showHost)
            }
            VStack(spacing: 2) {
                Pair {
                    Button("Not now") { task.answer(a, BrowserTask.no) }.buttonStyle(OutlineButton())
                    Button("Allow once") { task.answer(a, BrowserTask.once) }.buttonStyle(MainButton())
                }
                if a.always {
                    Button { task.answer(a, BrowserTask.always) } label: {
                        Text("Always for this site").voice(.smallStrong, Ink.text).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
                    }.buttonStyle(WordButton(color: Ink.text))
                }
                else { Color.clear.frame(height: 8) }
            }
            .padding([.horizontal, .bottom], 14).padding(.bottom, -8)
        }
        .frame(maxWidth: .infinity, maxHeight: type.isAccessibilitySize ? .infinity : nil, alignment: .top)
        .card(Ink.amber, fill: Ink.surface)
        .padding(10)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(spoken)
    }

    private func approvalText(_ a: BrowserApproval, showHost: Bool) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if showHost { Text(a.host).voice(.mono, Ink.soft) }
            ForEach(Array(a.lines.enumerated()), id: \.offset) { idx, line in
                Text(line).voice(idx == 0 ? .strong : .body).fixedSize(horizontal: false, vertical: true)
            }
            Text(a.consequence).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder private var trace: some View {
        let steps = task.trace.suffix(3)
        if !steps.isEmpty {
            VStack(alignment: .leading, spacing: 2) {
                Stencil("Steps", Ink.faint)
                ForEach(Array(steps.enumerated()), id: \.offset) { _, s in
                    Text("\(s.verb) \(s.target), \(s.state)").voice(.small, Ink.soft).lineLimit(2)
                        .accessibilityLabel("\(s.verb) \(s.target), \(s.state)")
                }
            }
            .padding(.horizontal, 14).padding(.vertical, 6).frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var controls: some View {
        Pair {
            switch task.mode {
            case .yours:
                Button(task.turn != nil ? "Continue" : "Hand back") { task.handBack() }.buttonStyle(MainButton())
            case .running:
                Button("Take over") { task.takeOver() }.buttonStyle(OutlineButton())
            case .idle, .stopped:
                Button("Back to the chat") { Browser.shared.hide() }.buttonStyle(MainButton())
            case .waiting, .queued:
                EmptyView()
            }
            if task.mode.active {
                Button { task.stop() } label: {
                    Text("STOP").voice(.strong, Ink.onRed).frame(maxWidth: .infinity, minHeight: 56)
                        .background(Ink.button, in: .capsule)
                }
                .buttonStyle(.plain).accessibilityLabel("Stop Caboose")
            }
        }
        .padding(10)
        .background(Ink.ground)
    }
}

enum BrowserUiWords {
    static let driving = "You have the page. Caboose goes on when you tap Hand back or close it."
}

enum PrivateWords {
    static let card = "No saved sign-ins. Nothing is kept after."
    static let panelIdle = "Nothing is kept when you close this."
}

/// The card in chat while a reply uses the browser: site, step, Open and Stop.
struct BrowserCard: View {
    let task: BrowserTask
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                Lamp(color: task.mode == .running ? Ink.amber : task.mode == .yours || task.mode == .waiting ? Ink.amber : Ink.faint, pulse: task.mode == .running)
                Stencil(task.privateTask ? "Private browser" : "Browser", Ink.soft)
                Spacer(minLength: 0)
            }
            if task.privateTask, task.approval == nil {
                Text(PrivateWords.card).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            Text(task.mode == .running ? "Working in \(task.host.isEmpty ? "a page" : task.host). Step \(task.step)."
                 : task.mode == .waiting ? "Needs your OK in \(task.host)."
                 : task.mode == .yours ? (task.turn?.title ?? "You have the page.").capitalized
                 : task.mode == .stopped ? "Stopped. Nothing more will be done."
                 : "The answer is in the chat.")
                .voice(.small).fixedSize(horizontal: false, vertical: true)
            Pair {
                Button("Open") { Browser.shared.show(task) }.buttonStyle(OutlineButton())
                if task.mode.active {
                    Button { task.stop() } label: {
                        Text("STOP").voice(.strong, Ink.onRed).frame(maxWidth: .infinity, minHeight: 44).background(Ink.button, in: .capsule)
                    }.buttonStyle(.plain).accessibilityLabel("Stop Caboose")
                }
            }
        }
        .padding(12).card(Ink.amber, fill: Ink.surface)
        .accessibilityElement(children: .contain)
    }
}
