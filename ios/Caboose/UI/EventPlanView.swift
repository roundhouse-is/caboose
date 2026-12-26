import SwiftUI

/// The events on an approval: all of them, each with its day, what speaks against it and, when its weekday does not fit, the days to pick from.
struct EventPlanView: View {
    let plan: EventPlan
    let focus: AccessibilityFocusState<Bool>.Binding
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(plan.title).voice(.strong).accessibilityLabel("Permission request. \(plan.title)").accessibilityFocused(focus)
            ForEach(plan.events) { e in
                Rule()
                EventLines(plan: plan, event: e)
            }
            ForEach(plan.steps.indices, id: \.self) { i in
                Rule()
                ChangeLines(title: plan.steps[i].was.title, words: CalendarChange.words(plan.steps[i], plan.time), checks: plan.checks(i)).accessibilityElement(children: .combine)
            }
            if !plan.looked { Rule(); Text(EventPlan.blind).voice(.small, Ink.soft) }
            if plan.open > 0 { Text(plan.open == 1 ? "Pick the day of 1 event first." : "Pick the days of \(plan.open) events first.").voice(.smallStrong) }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(14)
    }
}

/// An event that is there: what changes, and what to look at.
private struct ChangeLines: View {
    let title: String, words: [String], checks: [String]
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title.isEmpty ? "(no title)" : title).voice(.strong)
            ForEach(words, id: \.self) { w in Text(w).voice(.small, w.contains(" before: ") || w.hasPrefix("Before: ") ? Ink.soft : Ink.text) }
            ForEach(checks, id: \.self) { n in HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber); Text(n).voice(.small) } }
        }
    }
}

private struct EventLines: View {
    let plan: EventPlan, event: PlannedEvent
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 4) {
                if let s = event.change { ChangeLines(title: event.title, words: CalendarChange.words(s, plan.time), checks: []) } else {
                Text(event.title).voice(.strong)
                Text(plan.when(event)).voice(.small)
                if !event.place.isEmpty { Text(EventPlan.at(event)).voice(.small, Ink.soft) }
                if !event.notes.isEmpty { Text(event.notes).voice(.small, Ink.soft) }
                ForEach(plan.gaps(event), id: \.self) { Text($0).voice(.small, Ink.soft) }
                }
                ForEach(plan.notes(event), id: \.self) { n in
                    HStack(alignment: .firstTextBaseline, spacing: 8) { Lamp(color: Ink.amber); Text(n).voice(.small) }
                }
            }
            .accessibilityElement(children: .combine)
            if event.doubtful { Wrap { ForEach(event.days, id: \.self, content: day) } }
        }
    }
    private func day(_ iso: String) -> some View {
        Chip(text: plan.name(iso), on: plan.picks[event.id] == iso, tall: true) { plan.pick(event.id, iso) }
    }
}
