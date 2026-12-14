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
            if !plan.looked { Rule(); Text(EventPlan.blind).voice(.small, Ink.soft) }
            if plan.open > 0 { Text(plan.open == 1 ? "Pick the day of 1 event first." : "Pick the days of \(plan.open) events first.").voice(.smallStrong) }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(14)
    }
}

private struct EventLines: View {
    let plan: EventPlan, event: PlannedEvent
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 4) {
                Text(event.title).voice(.strong)
                Text(plan.when(event)).voice(.small)
                if !event.place.isEmpty { Text(event.place).voice(.small, Ink.soft) }
                if !event.notes.isEmpty { Text(event.notes).voice(.small, Ink.soft) }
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
