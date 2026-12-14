import SwiftUI

/// How one piece of research stands: its questions, the plan that a person starts, and the stops on the way to the report. It is drawn by the app
/// and what a model wrote stands in it as plain words, see docs/design/research.md.
struct ResearchCard: View {
    let entry: Entry, run: ResearchRun, desk: ResearchDesk
    @State private var answers = ""
    /// The questions while they are being changed.
    @State private var subs: [String]?
    @State private var new = ""

    private var color: Color {
        switch run.status {
        case .prep, .clarify, .plan, .queued, .working, .writing: Ink.amber
        case .done: run.gaps ? Ink.amber : Ink.green
        case .failed: Ink.red
        case .stopped: Ink.faint
        }
    }
    private var calls: Bool { run.status == .clarify || run.status == .plan }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Wrap(gap: 10) {
                Stencil("Research")
                HStack(spacing: 8) { Lamp(color: color, pulse: [.prep, .working, .writing].contains(run.status) && run.stage != ResearchRun.away); Stencil(run.word, Ink.text) }
            }
            .padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, alignment: .leading).background(calls ? Ink.amberFill : .clear)
            .accessibilityElement(children: .ignore).accessibilityLabel("Research. \(run.word)").accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 10) {
                Text(run.question).voice(.strong)
                content
            }
            .padding([.horizontal, .bottom], 14).padding(.top, calls ? 14 : 0).frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.surface).clipShape(.rect(cornerRadius: 14)).overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(calls ? Ink.amber : Ink.edge, lineWidth: 2) }
        .accessibilityElement(children: .contain)
        .onChange(of: run.word) { AccessibilityNotification.Announcement("Research. \(run.word)").post() }
    }

    @ViewBuilder private var content: some View {
        switch run.status {
        case .prep:
            line(run.stage.isEmpty ? "Checking the question. Nothing is searched yet." : run.stage)
            cancel
        case .clarify:
            line("Answer what you can. These change what is searched.")
            list(run.questions)
            field("Your answers", $answers)
            Button("Continue") { desk.answer(entry, answers) }.buttonStyle(MainButton()).disabled(answers.isBlank)
            Pair { Button("Skip") { desk.answer(entry, "") }.buttonStyle(OutlineButton()); Button("Cancel") { desk.cancel(entry) }.buttonStyle(OutlineButton()) }
        case .plan: if let subs { change(subs) } else { plan }
        case .queued:
            line(run.stage)
            cancel
        case .working, .writing:
            TrackView(steps: stops, live: true, open: true)
            TimelineView(.periodic(from: .now, by: 1)) { t in Text(run.time(t.date)).voice(.monoSmall, Ink.soft).accessibilityLabel("Time").accessibilityValue(run.time(t.date)) }
            cancel
        case .done:
            line("Report ready. \(ResearchRun.sources(run.found)), \(run.time()).")
            if run.gaps { line("Some sources could not be read; the report says so.") }
        case .failed, .stopped:
            line(run.status == .stopped ? "Stopped." : run.reason)
            if !run.subs.isEmpty { paid }
            Button("Run again") { desk.again(entry) }.buttonStyle(OutlineButton())
        }
    }
    private var plan: some View {
        Group {
            list(run.subs)
            line("\(desk.budget.words) It goes on if you leave the app.")
            paid
            Button("Start research") { desk.start(entry) }.buttonStyle(MainButton())
            Pair { Button("Change") { subs = run.subs; new = "" }.buttonStyle(OutlineButton()); Button("Cancel") { desk.cancel(entry) }.buttonStyle(OutlineButton()) }
        }
    }
    @ViewBuilder private func change(_ all: [String]) -> some View {
        VStack(spacing: 0) {
            ForEach(Array(all.enumerated()), id: \.element) { i, q in
                if i > 0 { Rule() }
                HStack(spacing: 8) {
                    Text(q).voice(.body).padding(.vertical, 8).frame(maxWidth: .infinity, alignment: .leading)
                    // A plan has at least one question.
                    if all.count > 1 { Button("Remove \(q)", systemImage: "xmark") { subs?.remove(at: i) }.labelStyle(.iconOnly).font(.system(size: 20, weight: .bold)).foregroundStyle(Ink.text).buttonStyle(.plain).frame(width: 48, height: 48).contentShape(.rect) }
                }
                .padding(.leading, 12).frame(minHeight: 48)
            }
        }
        .card(Ink.line, fill: Ink.ground)
        if all.count < ResearchPlan.most {
            field("Add a question", $new)
            if new.trimmingCharacters(in: .whitespacesAndNewlines).count >= 3 { Button("Add") { add() }.buttonStyle(OutlineButton()) }
        }
        if !run.sources.isEmpty { about("Sources to try", run.sources.joined(separator: ", ")) }
        if !run.expected.isEmpty { about("The report", run.expected) }
        Button("Done") { add(); desk.edit(entry, subs ?? all); subs = nil }.buttonStyle(MainButton())
    }
    /// What is typed and not added yet counts too.
    private func add() { if let s = subs { subs = ResearchPlan.edited(s + [new]) }; new = "" }

    private var stops: [Step] {
        func stop(_ name: String, _ now: Bool) -> Step { var s = Step(id: name, tool: "", arguments: "", state: now ? .running : .done); s.title = name; return s }
        let searching = ResearchNotes(run.subs).searching, searches = run.status == .working && run.total == 0
        return [stop(searching, searches)] + (searches || run.total == 0 ? [] : [stop("\(run.read) of \(ResearchRun.sources(run.total)) read", run.status == .working)]) + (run.status == .writing ? [stop(ResearchNotes.writing, true)] : [])
    }
    @ViewBuilder private var paid: some View {
        let n = run.subs.count
        if !desk.paid.isEmpty { line("Searches with \(desk.paid), on your key. \(n) paid \(n == 1 ? "search" : "searches").") }
    }
    private var cancel: some View { Button("Cancel") { desk.cancel(entry) }.buttonStyle(OutlineButton()).accessibilityLabel("Cancel research") }
    private func line(_ words: String) -> some View { Text(words).voice(.small, Ink.soft) }
    private func about(_ name: String, _ words: String) -> some View { VStack(alignment: .leading, spacing: 2) { Text(name).voice(.smallStrong); line(words) }.accessibilityElement(children: .combine) }
    private func list(_ all: [String]) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(all.enumerated()), id: \.offset) { i, q in HStack(alignment: .firstTextBaseline, spacing: 8) { Text("\(i + 1).").voice(.body, Ink.soft); Text(q).voice(.body) }.accessibilityElement(children: .combine) }
        }
    }
    private func field(_ name: String, _ words: Binding<String>) -> some View {
        TextField(name, text: words, prompt: Text(name).foregroundStyle(Ink.faint), axis: .vertical).voice(.body).lineLimit(1...5).padding(.horizontal, 12).padding(.vertical, 10).frame(minHeight: 48)
            .card(Ink.edge, fill: Ink.ground).accessibilityLabel(name)
    }
}
