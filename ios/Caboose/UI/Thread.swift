import SwiftUI

extension Step {
    /// The tool in words. A server's tool also says where it is.
    var label: String { Tools.named(tool)?.label ?? title ?? ToolWords.plain(tool.range(of: "__").map { String(tool[$0.upperBound...]) } ?? tool) }
    /// What the call was for.
    var about: String? { Arguments(arguments).map { a in Tools.named(tool)?.ask(a) ?? ToolWords.values(a.json) } }
    var color: Color { switch state { case .running, .waiting: Ink.amber; case .done: Ink.green; case .failed: Ink.red; case .skipped: Ink.faint } }
    var word: String {
        switch state {
        case .running: "running"
        case .waiting: "needs approval"
        case .failed: "failed"
        case .skipped: "skipped"
        case .done: seconds >= 0.1 ? String(format: "%.1f s", seconds) : "done"
        }
    }
}

/// The steps of a turn as a track: one line when closed, a stop for each call when open.
struct TrackView: View {
    let steps: [Step]
    var live = false
    @State var open = false
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Button { withAnimation(.snappy(duration: 0.22)) { open.toggle() } } label: {
                HStack(spacing: 8) {
                    Lamp(color: lamp, pulse: live && lamp == Ink.amber)
                    Text(summary).voice(.small, Ink.soft).multilineTextAlignment(.leading)
                    Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.faint).rotationEffect(.degrees(open ? 90 : 0)).accessibilityHidden(true)
                }
                .target()
            }
            .buttonStyle(.plain).accessibilityValue(open ? "Expanded" : "Collapsed")
            if open {
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(steps) { s in
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Text(s.label).voice(.smallStrong)
                                Text(s.word).voice(.small, Ink.faint)
                            }
                            if let a = s.about, !a.isEmpty { Text(a).voice(.small, Ink.faint).lineLimit(3) }
                            if !s.result.isEmpty { Text(s.result).voice(.small, Ink.soft).lineLimit(4) }
                        }
                        .accessibilityElement(children: .combine)
                        .overlay(alignment: .topLeading) { Lamp(color: s.color, pulse: s.state == .running, size: 11).offset(x: -25.5, y: 4) }
                    }
                }
                .padding(.leading, 28)
                .background(alignment: .leading) { HStack(spacing: 3) { ForEach(0..<2, id: \.self) { _ in Rectangle().fill(Ink.line).frame(width: 2) } }.padding(.leading, 4).padding(.vertical, 4) }
            }
        }
    }
    private var lamp: Color {
        if steps.contains(where: { $0.state == .running || $0.state == .waiting }) { return Ink.amber }
        return steps.allSatisfy { $0.state == .skipped } ? Ink.faint : steps.allSatisfy { $0.state != .done } ? Ink.red : Ink.green
    }
    private var summary: String {
        if live, let now = steps.last, now.state == .running { return now.label }
        let failed = steps.count { $0.state == .failed }
        return steps.count == 1 ? steps[0].label : "\(steps.count) steps" + (failed > 0 ? ", \(failed) failed" : "")
    }
}

/// The question before a tool does something. It is drawn by the app and nothing the model sends can change how it looks.
struct ApprovalCard: View {
    let approval: Approval
    let answer: (Approval.Answer) -> Void
    @AccessibilityFocusState private var focus: Bool
    var body: some View {
        let lines = approval.summary.split(separator: "\n", maxSplits: 1).map(String.init)
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) { Lamp(color: Ink.amber, pulse: true); Stencil("Needs your OK", Ink.text); Spacer(minLength: 0) }
                .padding(.horizontal, 14).padding(.vertical, 10).background(Ink.amber.opacity(0.16))
            VStack(alignment: .leading, spacing: 4) {
                Text(lines.first ?? approval.step.label).voice(.strong)
                if lines.count > 1 { Text(lines[1]).voice(.small, Ink.soft) }
            }
            .padding(14).accessibilityElement(children: .combine).accessibilityLabel("Permission request. \(approval.summary)").accessibilityFocused($focus)
            VStack(spacing: 2) {
                Pair {
                    Button("Not now") { answer(.no) }.buttonStyle(OutlineButton())
                    Button("Allow once") { answer(.once) }.buttonStyle(MainButton())
                }
                Button("Always for this tool") { answer(.always) }.buttonStyle(WordButton(color: Ink.text))
            }
            .padding([.horizontal, .bottom], 14).padding(.bottom, -8)
        }
        .clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Ink.amber, lineWidth: 2) }
        .sensoryFeedback(.warning, trigger: approval.id, condition: { _, _ in true })
        .onAppear { focus = true }
    }
}

/// What a decided approval leaves behind.
struct ReceiptView: View {
    let step: Step
    @State private var set = false
    var body: some View {
        let edge = step.state == .done ? Ink.green : step.state == .failed ? Ink.red : Ink.line
        HStack(spacing: 10) {
            Lamp(color: step.state == .done ? Ink.green : step.state == .failed ? Ink.red : Ink.faint)
            Text(words).voice(.small).frame(maxWidth: .infinity, alignment: .leading)
            if set, let id = step.alarm { Button("Cancel") { Phone.cancel(id); set = Phone.stillSet(id) }.buttonStyle(WordButton()).accessibilityLabel("Cancel \(step.label.lowercased())") }
        }
        .padding(.horizontal, 14).padding(.vertical, set ? 2 : 10).frame(minHeight: 44).card(edge, fill: step.state == .done ? Ink.green.opacity(0.12) : .clear)
        .accessibilityElement(children: .combine)
        .onAppear { set = step.alarm.map(Phone.stillSet) ?? false }
    }
    private var words: String {
        if step.state == .skipped { return "Skipped. \(step.label)" }
        if step.state == .failed { return "\(step.label): failed. \(step.result)" }
        let how = switch step.decision { case .always: "always allowed"; case .auto: "auto mode"; default: "once" }
        let receipt = Tools.named(step.tool)?.receipt ?? ""
        let what = step.alarm != nil ? (step.result.hasSuffix(".") ? String(step.result.dropLast()) : step.result) : receipt.isEmpty ? "\(step.label): done" : receipt
        return "\(what), \(how)"
    }
}

/// One item of the thread.
struct EntryView: View {
    let entry: Entry, chat: ChatModel, aloud: ReadAloud
    let newest: Bool
    let show: (Entry) -> Void
    @State private var power: PowerSheet?
    var body: some View {
        switch entry.kind {
        case .memory:
            HStack(spacing: 8) {
                VStack(alignment: .leading, spacing: 4) { Stencil("Remembered on this phone"); Text(entry.text).voice(.small) }.frame(maxWidth: .infinity, alignment: .leading)
                Button("Undo") { chat.undoMemory(entry) }.buttonStyle(WordButton())
            }
            .padding(.leading, 14).padding(.trailing, 8).padding(.vertical, 8).background(Ink.surface).overlay(alignment: .leading) { Rectangle().fill(Ink.red).frame(width: 4) }
            .clipShape(.rect(bottomTrailingRadius: 14, topTrailingRadius: 14))
        case .fault:
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) { Lamp(color: Ink.red); Stencil(entry.service?.title ?? (entry.cut ? "Cut off" : "Did not run"), Ink.redText) }
                Text(entry.text).voice(.small)
                if newest, !chat.busy {
                    Wrap(gap: 18) {
                        if entry.service == .signedOut, let s = chat.app.service { Button(s == .openRouter ? "Sign in again" : "Paste a new key") { power = PowerSheet(start: .again(s.api)) }.buttonStyle(WordButton()) }
                        Button("Try again") { chat.regenerate() }.buttonStyle(WordButton())
                        if let why = entry.service, why != .busy, why != .message { Button("Use another server") { power = PowerSheet(start: .choose) }.buttonStyle(WordButton()) }
                    }
                    .padding(.bottom, -12)
                    .sheet(item: $power) { $0 }
                }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.red, fill: .clear)
        case .picture:
            VStack(alignment: .leading, spacing: 6) {
                if let f = entry.file { Button { show(entry) } label: { PictureView(store: chat.store, file: f, label: entry.text) }.buttonStyle(.plain).accessibilityHint("Opens the picture") }
                Text(entry.text).voice(.small, Ink.faint).lineLimit(2)
                if !entry.foot.isEmpty { Text(entry.foot).voice(.monoSmall, Ink.faint) }
                if newest, !chat.busy { HStack { icon("Draw again", "arrow.clockwise") { chat.regenerate() } }.padding(.leading, -10) }
            }
        case .text: entry.role == .user ? AnyView(question) : AnyView(answer)
        }
    }

    private var question: some View {
        VStack(alignment: .trailing, spacing: 6) {
            if let f = entry.file { Button { show(entry) } label: { PictureView(store: chat.store, file: f, label: "Attached photo", most: 800) }.buttonStyle(.plain).frame(maxWidth: 220) }
            if !entry.text.isEmpty {
                Text(entry.text).voice(.body, Ink.ground).padding(.horizontal, 16).padding(.vertical, 11)
                    .background(Ink.text, in: .rect(topLeadingRadius: 18, bottomLeadingRadius: 18, bottomTrailingRadius: 3, topTrailingRadius: 18))
                    .contextMenu { Button("Copy", systemImage: "doc.on.doc") { UIPasteboard.general.string = entry.text } }
            }
        }
        .padding(.leading, 48).frame(maxWidth: .infinity, alignment: .trailing)
    }

    private var answer: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !entry.steps.isEmpty { TrackView(steps: entry.steps) }
            ForEach(entry.steps.filter { $0.decision != nil }) { ReceiptView(step: $0).padding(.bottom, 4) }
            if !entry.text.isEmpty { MarkdownView(text: entry.text) }
            if chat.unsearched(entry) { Text(SearchCheck.note).voice(.small, Ink.soft) }
            if !entry.foot.isEmpty, !entry.text.isEmpty || entry.cost != nil { Text(entry.foot).voice(.monoSmall, Ink.faint) }
            if !entry.text.isEmpty {
                HStack(spacing: 0) {
                    CopyButton(text: entry.text)
                    if chat.app.caps.speak { icon(aloud.reading == entry.id ? "Stop reading" : "Read aloud", aloud.reading == entry.id ? "stop.fill" : "speaker.wave.2") { aloud.toggle(entry, chat.app) } }
                    if newest, !chat.busy { icon("Regenerate", "arrow.clockwise") { chat.regenerate() } }
                    if !chat.temporary { PinButton(text: entry.text, app: chat.app) }
                }
                .padding(.leading, -10)
                if newest, let f = aloud.fault { Text(f).voice(.small, Ink.redText) }
            }
        }
    }

    private func icon(_ label: String, _ name: String, _ act: @escaping () -> Void) -> some View {
        Button(label, systemImage: name, action: act).labelStyle(.iconOnly).foregroundStyle(Ink.soft).target()
    }
}

private struct CopyButton: View {
    let text: String
    @State private var done = false
    var body: some View {
        Button(done ? "Copied" : "Copy", systemImage: done ? "checkmark" : "doc.on.doc") {
            UIPasteboard.general.string = text
            done = true
            Task { try? await Task.sleep(for: .seconds(1.5)); done = false }
        }
        .labelStyle(.iconOnly).foregroundStyle(done ? Ink.green : Ink.soft).target().sensoryFeedback(.success, trigger: done) { $1 }
    }
}

private struct PinButton: View {
    let text: String, app: AppModel
    @State private var done = false
    var body: some View {
        Button(done ? "Saved to memory" : "Save to memory", systemImage: done ? "bookmark.fill" : "bookmark") {
            app.memories.save(String(text.prefix(1000)), learned: false); done = true
        }
        .labelStyle(.iconOnly).foregroundStyle(done ? Ink.green : Ink.soft).target().disabled(done)
    }
}
