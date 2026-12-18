import SwiftUI

/// A job in parts: a list that ticks itself off while the answer is on its way, and one line above the answer after it. See
/// docs/design/subtasks.md. It follows `PartsUi.kt` on Android.
struct PartsView: View {
    let step: Step
    let live: Bool
    @State private var open = false
    @Environment(\.dynamicTypeSize) private var type

    private var parts: [Part] { step.parts ?? [] }

    var body: some View {
        if !live {
            let bad = parts.contains { $0.state != Part.done }
            Button { open.toggle() } label: {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Lamp(color: bad ? Ink.amber : Ink.green).firstLine(of: .small)
                    Text(PartWords.folded(step) + took).voice(.small, Ink.soft).multilineTextAlignment(.leading)
                    Text(open ? "hide" : "show").voice(.small, Ink.faint)
                }
                .target()
            }
            .buttonStyle(.plain).accessibilityValue(open ? "Expanded" : "Collapsed")
            if open { panel.padding(.bottom, 10) }
        } else {
            panel
        }
    }

    private var took: String {
        step.seconds * 1_000 < 100 ? "" : ", " + String(format: "%.1f s", locale: Locale(identifier: "en_US_POSIX"), step.seconds)
    }

    private var panel: some View {
        VStack(alignment: .leading, spacing: 0) {
            if live {
                let title = Text(PartWords.title(step)).voice(.strong)
                let count = Text(PartWords.count(step)).voice(.small, Ink.soft)
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 0) {
                        title.fixedSize(horizontal: false, vertical: true)
                        count.fixedSize(horizontal: false, vertical: true)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 8)
                } else {
                    HStack(alignment: .firstTextBaseline) { title; Spacer(minLength: 8); count }
                        .frame(minHeight: 44).padding(.horizontal, 14).padding(.vertical, 6)
                }
                PartHeard(parts: parts)
            }
            ForEach(Array(parts.enumerated()), id: \.offset) { i, p in
                if live || i > 0 { Rule() }
                PartItemRow(part: p, running: step.state == .running, large: type.isAccessibilitySize)
            }
        }
        .card(Ink.line, fill: Ink.surface)
    }
}

private struct PartItemRow: View {
    let part: Part
    let running: Bool
    let large: Bool
    @State private var open = false

    var body: some View {
        let line = PartWords.line(part, open: running)
        let stop = running && !part.ended && !part.key.isEmpty
        let tells = !part.said.isBlank
        let spoken = "\(part.name), " + (part.site.isEmpty ? "" : "\(part.site), ") + (running && part.state == Part.working ? "working, " : "") + line

        VStack(alignment: .leading, spacing: 0) {
            HStack(alignment: large ? .top : .center, spacing: 12) {
                PartMark(part: part, running: running).padding(.top, 1)
                if tells {
                    Button { open.toggle() } label: {
                        HStack(alignment: .center, spacing: 8) {
                            labels(line)
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.right").font(.caption.bold()).foregroundStyle(Ink.soft)
                                .rotationEffect(.degrees(open ? 90 : 0)).accessibilityHidden(true)
                        }
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel(spoken)
                    .accessibilityHint(open ? "Hide what it reported" : "Show what it reported")
                } else {
                    labels(line).accessibilityElement(children: .ignore).accessibilityLabel(spoken)
                    Spacer(minLength: 0)
                }
                if stop && !large { StopPartButton(name: part.name) { PartStops.stop(part.key) } }
            }
            if stop && large {
                Button("Stop this part") { PartStops.stop(part.key) }
                    .buttonStyle(WordButton(color: Ink.text)).padding(.leading, 34).accessibilityLabel("Stop \(part.name)")
            }
            if open && tells {
                VStack(alignment: .leading, spacing: 4) {
                    Stencil("What it reported")
                    Text(part.said).voice(.body).textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.leading, 34).padding(.trailing, 14).padding(.bottom, 14)
            }
        }
        .padding(.leading, 14).padding(.trailing, 4).padding(.vertical, 10).frame(minHeight: 64)
    }

    @ViewBuilder private func labels(_ line: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(part.name).voice(.strong).multilineTextAlignment(.leading)
            if !part.site.isEmpty { Text(part.site).voice(.mono, Ink.soft) }
            Text(line).voice(.small, part.state == Part.failed ? Ink.text : Ink.soft).multilineTextAlignment(.leading)
        }
    }
}

/// Each state has a shape of its own, so that the colour is not all there is.
private struct PartMark: View {
    let part: Part
    let running: Bool
    var body: some View {
        let state = !running && !part.ended ? Part.stopped : part.state
        Group {
            switch state {
            case Part.waiting:
                Circle().stroke(Ink.faint, style: StrokeStyle(lineWidth: 2, dash: [3, 3])).frame(width: 18, height: 18)
            case Part.working:
                ZStack { Circle().stroke(Ink.amber, lineWidth: 2).frame(width: 20, height: 20); Lamp(color: Ink.amber, pulse: true, size: 8) }
            case Part.done:
                Image(systemName: "checkmark").font(.system(size: 17, weight: .bold)).foregroundStyle(Ink.green)
            case Part.failed:
                Image(systemName: "xmark").font(.system(size: 17, weight: .bold)).foregroundStyle(Ink.redText)
            default:
                Rectangle().fill(Ink.faint).frame(width: 14, height: 2.5)
            }
        }
        .frame(width: 22, height: 22)
        .accessibilityHidden(true)
    }
}

private struct StopPartButton: View {
    let name: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            ZStack {
                Circle().stroke(Ink.faint, lineWidth: 2).frame(width: 30, height: 30)
                Rectangle().fill(Ink.text).frame(width: 9, height: 9)
            }
            .frame(width: 48, height: 48).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityLabel("Stop \(name)")
    }
}

/// A screen reader hears that the parts have begun, and then each one that ends. Not every line in between.
private struct PartHeard: View {
    let parts: [Part]
    @State private var was: [Part] = []

    var body: some View {
        Color.clear.frame(height: 0)
            .onAppear { say(PartWords.heard(was, parts)); was = parts }
            .onChange(of: parts) { _, now in
                say(PartWords.heard(was, now))
                was = now
            }
    }
    private func say(_ words: String) {
        if !words.isEmpty { AccessibilityNotification.Announcement(words).post() }
    }
}
