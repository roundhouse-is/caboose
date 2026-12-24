import SwiftUI
import WebKit

/// Opens the browser panel over the app when the person asks for it. The panel never opens by itself.
struct BrowserPanelHost: ViewModifier {
    func body(content: Content) -> some View {
        content.fullScreenCover(isPresented: Binding(get: { Browser.shared.shown != nil }, set: { if !$0 { Browser.shared.hide() } })) {
            BrowserPanel()
        }
    }
}

/// The page of the task that is shown over the app. Switching tasks swaps the page inside the same panel.
struct BrowserPanel: View {
    var body: some View {
        if let task = Browser.shared.shown {
            BrowserPanelPage(task: task).id(task.id)
        } else {
            Ink.ground.ignoresSafeArea()
        }
    }
}

private struct BrowserPanelPage: View {
    let task: BrowserTask
    @Environment(\.dynamicTypeSize) private var type
    @Environment(AppModel.self) private var app: AppModel?
    @State private var listed = false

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
                } else if let errand = task.errand {
                    // Caboose does nothing here, so there is no lamp and no step.
                    Text(errand.what).voice(.body).fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).background(Ink.surface)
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
                if task.mode != .yours, task.approval == nil, task.errand == nil { trace }
            }
            controls
        }
        .background(Ink.ground.ignoresSafeArea())
        .sensoryFeedback(.warning, trigger: task.approval?.id, condition: { _, now in now != nil })
        .onAppear { BrowserJar.prepare() }
        .sheet(isPresented: $listed) {
            BrowserTasksSheet { Browser.shared.show($0); listed = false }
        }
    }

    private var top: some View {
        let many = Browser.shared.activeTasks.count > 1
        let page = task.title.isEmpty ? task.host : task.title
        return VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 8) {
                Button("Close", systemImage: "xmark") { Browser.shared.hide() }
                    .labelStyle(.iconOnly).font(.system(size: 17, weight: .semibold)).foregroundStyle(Ink.text).target()
                    .accessibilityLabel("Close the browser")
                if type.isAccessibilitySize {
                    Spacer(minLength: 0)
                    if many {
                        Button("Tasks") { listed = true }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Browser tasks")
                    }
                    lock
                } else {
                    labels(many: many, page: page)
                    if many {
                        Button("Tasks") { listed = true }.buttonStyle(WordButton(color: Ink.text)).accessibilityLabel("Browser tasks")
                    }
                    lock
                }
            }
            if type.isAccessibilitySize { labels(many: many, page: page).padding(.horizontal, 8) }
        }
        .padding(.horizontal, 8)
        .padding(.top, 4)
        .background(Ink.ground)
    }

    private func labels(many: Bool, page: String) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            // With one task there is nothing to mix up.
            if many, task.name != page {
                Text(task.shownName(app)).voice(.smallStrong).lineLimit(type.isAccessibilitySize ? 2 : 1)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !task.host.isEmpty {
                Text(page).voice(.smallStrong).lineLimit(type.isAccessibilitySize ? 2 : 1)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if !task.url.isEmpty {
                Text(task.url.replacingOccurrences(of: "https://", with: "").replacingOccurrences(of: "http://", with: "").prefix(64))
                    .voice(.monoSmall, Ink.soft).lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var lock: some View {
        Image(systemName: task.mode == .yours || task.openedByUser ? "lock.open" : "lock")
            .font(.footnote.weight(.semibold)).foregroundStyle(Ink.soft)
            .accessibilityLabel(task.mode == .yours || task.openedByUser ? "You have the page" : "Read only while the agent drives")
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
        default: task.doing
        }
        return Group {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 10) { Lamp(color: color, pulse: task.mode == .running); Stencil(tag, Ink.text).fixedSize(horizontal: false, vertical: true) }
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
                Button(task.errand?.back ?? "Back to the chat") { Browser.shared.hide() }.buttonStyle(MainButton())
            case .waiting, .queued:
                EmptyView()
            }
            if task.mode.active {
                BrowserStopPill(height: 56, label: "Stop Caboose") { task.stop() }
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
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let lamp = task.mode == .running ? Ink.amber : task.mode == .yours || task.mode == .waiting ? Ink.amber : Ink.faint
        let kind = task.privateTask ? "Private browser" : "Browser"
        VStack(alignment: .leading, spacing: 8) {
            if type.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 10) {
                        Lamp(color: lamp, pulse: task.mode == .running)
                        Stencil(kind, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    }
                    Stencil(task.mode.tag, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
            } else {
                HStack(spacing: 10) {
                    Lamp(color: lamp, pulse: task.mode == .running)
                    Stencil(kind, Ink.soft)
                    Spacer(minLength: 0)
                    Stencil(task.mode.tag, Ink.soft)
                }
            }
            if task.privateTask, task.approval == nil {
                Text(PrivateWords.card).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            if let a = task.approval {
                BrowserApprovalWords(a: a)
                Pair {
                    Button("Not now") { task.answer(a, BrowserTask.no) }.buttonStyle(OutlineButton())
                    Button("Allow once") { task.answer(a, BrowserTask.once) }.buttonStyle(MainButton())
                }
                if a.always {
                    Button { task.answer(a, BrowserTask.always) } label: {
                        Text("Always for this site").voice(.smallStrong, Ink.text).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
                    }.buttonStyle(WordButton(color: Ink.text))
                }
            } else {
                if !task.site.isEmpty { Text(task.site).voice(.mono, Ink.soft).lineLimit(2) }
                Text(task.doing).voice(task.mode.needsYou ? .strong : .small)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Pair {
                Button("Open") { Browser.shared.show(task) }.buttonStyle(OutlineButton())
                if task.mode.active {
                    BrowserStopPill(height: 44, label: "Stop Caboose") { task.stop() }
                }
            }
        }
        .padding(12).card(Ink.amber, fill: Ink.surface)
        .accessibilityElement(children: .contain)
    }
}
