import SwiftUI

/// Shows one research run in the thread: plan card with depth and avenues, parallel lines while running, and light-report actions when thin.
struct ResearchCard: View {
    let entry: Entry
    let run: ResearchRun
    let desk: ResearchDesk

    @Environment(AppModel.self) private var app
    @State private var answers = ""
    @State private var editing = false
    @State private var lines: [String] = []
    @State private var pickModel = false
    @State private var needsNotices = false
    @State private var settings = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            head
            if run.status == .prep {
                Text(run.stage.isEmpty ? "Drafting sub-questions and search avenues..." : run.stage)
                    .voice(.small, Ink.soft)
            } else if run.status == .clarify {
                clarifyView
            } else if run.status == .plan {
                planView
            } else if run.active {
                runningView
            } else if run.status == .done {
                doneView
            } else {
                stoppedView
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .card(border, fill: Ink.surface)
        .sheet(isPresented: $settings) { SettingsView(focus: .server) }
        .task { needsNotices = await Bell.needsAsk() }
        .sheet(isPresented: $pickModel) {
            NavigationStack {
                ModelPicker(job: .research)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Close", systemImage: "xmark") { pickModel = false }.tint(Ink.text)
                        }
                    }
            }
        }
    }

    private var border: Color {
        switch run.status {
        case .done: (run.gaps || run.light) ? Ink.amber : Ink.green
        case .failed: Ink.red
        case .queued where run.keyRefused: Ink.red
        case .working, .writing: Ink.amber
        default: Ink.line
        }
    }

    private var lampColor: Color {
        switch run.status {
        case .done: (run.gaps || run.light) ? Ink.amber : Ink.green
        case .failed: Ink.red
        case .queued where run.keyRefused: Ink.red
        case .working, .writing, .prep: Ink.amber
        default: Ink.faint
        }
    }

    private var head: some View {
        HStack(spacing: 8) {
            Lamp(color: lampColor, pulse: !run.keyRefused && (run.active || run.status == .prep), size: 8)
            Stencil(run.word, run.status == .done && !(run.gaps || run.light) ? Ink.green : (run.light ? Ink.amberText : Ink.soft))
            if run.status == .plan || run.active || run.status == .done {
                Text(run.parsedDepth.label)
                    .voice(.label, Ink.soft)
                    .padding(.horizontal, 7)
                    .padding(.vertical, 2)
                    .background(Ink.raised, in: .capsule)
            }
            Spacer(minLength: 4)
            // Only the time at work counts, so no clock runs while it waits.
            if run.status == .queued {
                EmptyView()
            } else if run.active, let s = run.started {
                TimelineView(.periodic(from: s, by: 1)) { ctx in
                    Text(run.time(ctx.date)).voice(.monoSmall, Ink.faint)
                }
            } else if run.started != nil {
                Text(run.time()).voice(.monoSmall, Ink.faint)
            }
        }
    }

    @ViewBuilder private var clarifyView: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(run.questions.enumerated()), id: \.offset) { idx, q in
                Text("\(idx + 1). \(q)").voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true)
            }
            TextField("Short answer", text: $answers, axis: .vertical)
                .voice(.body)
                .lineLimit(1...4)
                .padding(10)
                .background(Ink.ground, in: .rect(cornerRadius: 10))
                .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(Ink.edge, lineWidth: 1) }
            Wrap(gap: 10) {
                Button("Continue") { desk.answer(entry, answers) }
                    .buttonStyle(WordButton(color: Ink.redText))
                Button("Skip questions") { desk.answer(entry, "") }
                    .buttonStyle(WordButton(color: Ink.soft))
                Button("Cancel") { desk.cancel(entry) }
                    .buttonStyle(WordButton(color: Ink.faint))
            }
        }
    }

    @ViewBuilder private var planView: some View {
        VStack(alignment: .leading, spacing: 10) {
            depthSelector
            if !run.expected.isEmpty {
                Text(run.expected).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            if !run.priceNote.isEmpty {
                Text(run.priceNote).voice(.small, Ink.faint).fixedSize(horizontal: false, vertical: true)
            }
            if !run.perspectives.isEmpty {
                Text("Perspectives: " + run.perspectives.joined(separator: " · "))
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Rule()
            if editing {
                ForEach(lines.indices, id: \.self) { idx in
                    TextField("Sub-question", text: $lines[idx], axis: .vertical)
                        .voice(.small)
                        .padding(8)
                        .background(Ink.ground, in: .rect(cornerRadius: 8))
                        .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(Ink.edge, lineWidth: 1) }
                }
                Button("Add line") { lines.append("") }.buttonStyle(WordButton(color: Ink.soft))
            } else {
                VStack(alignment: .leading, spacing: 8) {
                    if !run.lines.isEmpty {
                        ForEach(run.lines) { line in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(line.question).voice(.smallStrong, Ink.text).fixedSize(horizontal: false, vertical: true)
                                let avs = line.avenues.prefix(run.parsedDepth.avenuesPerLine)
                                    .map { $0.label.isEmpty ? ResearchPrep.avenueLabel($0.kind) : $0.label }
                                    .joined(separator: " · ")
                                if !avs.isEmpty {
                                    Text(avs).voice(.label, Ink.faint).fixedSize(horizontal: false, vertical: true)
                                }
                            }
                        }
                    } else {
                        ForEach(Array(run.subs.enumerated()), id: \.offset) { _, s in
                            Text("· \(s)").voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
            }
            if !run.forYou.isEmpty {
                Text(run.forYou).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            if run.paidBy == SearchKind.kagi.label {
                let lineCount = max(1, run.lines.isEmpty ? run.subs.count : run.lines.count)
                let est = lineCount * run.parsedDepth.avenuesPerLine + 1
                Text(KagiPrice.planLine(est))
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
            } else if !run.paidBy.isEmpty {
                Text("\(run.paidBy) bills each web search to your account.")
                    .voice(.small, Ink.faint)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if needsNotices {
                HStack(spacing: 8) {
                    Text("Caboose tells you when the report is ready.").voice(.small, Ink.soft)
                    Spacer(minLength: 4)
                    Button("Allow") { Task { await Bell.ask(); needsNotices = await Bell.needsAsk() } }.buttonStyle(WordButton(color: Ink.text))
                }
            }
            Wrap(gap: 10) {
                Button(editing ? "Save lines" : "Start research") {
                    if editing {
                        desk.edit(entry, lines)
                        editing = false
                    } else {
                        if needsNotices { Task { await Bell.ask(); needsNotices = await Bell.needsAsk() } }
                        desk.start(entry)
                    }
                }
                .buttonStyle(MainButton())
                if !editing {
                    Button("Edit lines") {
                        lines = run.lines.isEmpty ? run.subs : run.lines.map(\.question)
                        editing = true
                    }
                    .buttonStyle(WordButton(color: Ink.soft))
                } else {
                    Button("Cancel edit") { editing = false }
                        .buttonStyle(WordButton(color: Ink.faint))
                }
                Button("Remove") { desk.cancel(entry) }
                    .buttonStyle(WordButton(color: Ink.faint))
            }
        }
    }

    private var depthSelector: some View {
        let selected = run.parsedDepth
        return Wrap(gap: 8) {
            ForEach(ResearchDepth.allCases, id: \.key) { d in
                let active = d == selected
                Button {
                    desk.setDepth(entry, d)
                } label: {
                    Text(d.label)
                        .voice(.smallStrong, active ? Ink.onRed : Ink.text)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .frame(minHeight: 36)
                        .background(active ? Ink.button : Ink.raised, in: .capsule)
                        .overlay {
                            if !active {
                                Capsule().strokeBorder(Ink.line, lineWidth: 1)
                            }
                        }
                }
                .buttonStyle(.plain)
                .target()
                .accessibilityAddTraits(active ? .isSelected : [])
            }
        }
    }

    @ViewBuilder private var runningView: some View {
        VStack(alignment: .leading, spacing: 8) {
            let total = max(1, run.lines.count)
            let doneCount = run.lines.filter(\.ended).count
            let fraction = run.lines.isEmpty ? 0.15 : max(0.08, Double(doneCount) / Double(total))
            ProgressView(value: min(1.0, fraction))
                .tint(Ink.amber)
            if !run.stage.isEmpty, !run.keyRefused {
                Text(run.stage).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            if !run.lines.isEmpty {
                Rule()
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(run.lines) { line in
                        lineRow(line)
                    }
                }
            }
            // At the end of the card, where the chat opens, as on Android.
            if run.keyRefused {
                Text(run.stage).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true)
                Button("Settings") { settings = true }.buttonStyle(WordButton())
            }
            Button("Stop all") { desk.cancel(entry) }
                .buttonStyle(WordButton(color: Ink.redText))
        }
    }

    private func lineRow(_ line: ResearchLineState) -> some View {
        HStack(alignment: .top, spacing: 8) {
            Group {
                switch line.status {
                case ResearchLineState.done:
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(Ink.green)
                case ResearchLineState.working:
                    Lamp(color: Ink.amber, pulse: true, size: 8).padding(.top, 5)
                case ResearchLineState.stopped, ResearchLineState.spent:
                    Image(systemName: "minus.circle").foregroundStyle(Ink.faint)
                default:
                    Image(systemName: "circle").foregroundStyle(Ink.faint)
                }
            }
            .font(.subheadline)
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 2) {
                Text(line.question).voice(.smallStrong, line.status == ResearchLineState.stopped ? Ink.faint : Ink.text)
                    .fixedSize(horizontal: false, vertical: true)
                if !line.detail.isEmpty {
                    Text(line.detail).voice(.label, Ink.faint).fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if (line.status == ResearchLineState.working || line.status == ResearchLineState.waiting) && !line.stopKey.isEmpty {
                Button("Stop") { desk.stopLine(line.stopKey) }
                    .buttonStyle(WordButton(color: Ink.redText))
                    .accessibilityLabel("Stop \(line.question)")
            }
        }
    }

    @ViewBuilder private var doneView: some View {
        VStack(alignment: .leading, spacing: 8) {
            let summary = [
                run.checkedClaims > 0 ? "\(run.checkedClaims) checked \(run.checkedClaims == 1 ? "claim" : "claims")" : ResearchRun.sources(run.found),
                run.found > 0 && run.checkedClaims > 0 ? ResearchRun.sources(run.found) : nil,
                run.disagreements > 0 ? "\(run.disagreements) disagreement\(run.disagreements == 1 ? "" : "s")" : nil,
            ].compactMap(\.self).joined(separator: " · ")
            Text(summary).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)

            if run.light {
                VStack(alignment: .leading, spacing: 6) {
                    let why = run.lightReasons.isEmpty ? "Thin source coverage." : run.lightReasons.joined(separator: ", ") + "."
                    Text("Light report: \(why)")
                        .voice(.small, Ink.amberText)
                        .fixedSize(horizontal: false, vertical: true)
                    Wrap(gap: 12) {
                        if let chat = entry.chat, run.parsedDepth != .deep {
                            Button("Run deeper") { desk.runDeeper(run, in: chat) }
                                .buttonStyle(WordButton(color: Ink.redText))
                        }
                        if app.showsResearchModel {
                            Button("Choose a research model") { pickModel = true }
                                .buttonStyle(WordButton(color: Ink.text))
                        }
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Ink.amberFill, in: .rect(cornerRadius: 10))
                .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(Ink.amber, lineWidth: 1) }
            }
        }
    }

    @ViewBuilder private var stoppedView: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !run.reason.isEmpty {
                Text(run.reason).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            Wrap(gap: 12) {
                Button("Try again") { desk.again(entry) }
                    .buttonStyle(WordButton(color: Ink.redText))
                Button("Remove") { desk.cancel(entry) }
                    .buttonStyle(WordButton(color: Ink.faint))
            }
        }
    }
}
