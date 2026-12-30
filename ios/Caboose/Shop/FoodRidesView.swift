import SwiftUI

/// Food and rides, by month, newest first: this month on top with its total and counts, the newest six and then the rest of the month,
/// earlier months folded to one row each. With `from` and `to` only those of a trip's days, which the trip links to and never copies.
struct FoodRidesView: View {
    var parentId: UUID?
    var from: Day? = nil
    var to: Day? = nil
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dynamicTypeSize) private var type
    @State private var open: Set<Int> = []

    private var rows: [(Folder, ShopPage, SpendSummary)] {
        let all = app.store.spendItems(parent: parentId)
        guard let from, let to else { return all }
        return all.filter { from <= $0.2.day && $0.2.day <= to }
    }

    var body: some View {
        let _ = app.shop.revision
        let rows = rows
        let today = Day(.now, .current)
        let months = FoodRides.months(rows.map { r in var i = r.2.item; i.id = r.0.id; return i }, today: today)
        let byId = Dictionary(rows.map { ($0.0.id, $0) }, uniquingKeysWith: { a, _ in a })
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if months.isEmpty {
                    Text("No food or rides yet.").voice(.body, Ink.soft)
                }
                ForEach(Array(months.enumerated()), id: \.element.label) { idx, m in
                    let key = m.year * 100 + m.month
                    if idx == 0 {
                        head(m)
                        list(Array(m.items.prefix(open.contains(key) ? m.items.count : 6)), byId)
                        if m.items.count > 6, !open.contains(key) {
                            Button("\(m.items.count - 6) more in \(m.label)") { open.insert(key) }
                                .buttonStyle(WordButton(color: Ink.text))
                                .frame(minHeight: 44)
                        }
                    } else if open.contains(key) {
                        head(m)
                        list(m.items, byId)
                    } else {
                        Button { open.insert(key) } label: {
                            HStack(alignment: .center, spacing: 8) {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text("\(m.label): \(m.counts)").voice(.strong).fixedSize(horizontal: false, vertical: true)
                                    if !m.total.isEmpty { Text(m.total).voice(.small, Ink.soft) }
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(Ink.soft).accessibilityHidden(true)
                            }
                            .multilineTextAlignment(.leading)
                            .padding(14)
                            .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .accessibilityElement(children: .combine)
                        .card(Ink.edge)
                    }
                }
            }
            .padding(16)
        }
        .grounded()
        .navigationTitle("Food and rides")
        .toolbarTitleDisplayMode(.inline)
    }

    private func head(_ m: FoodRides.Month) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            if type.isAccessibilitySize {
                Text(m.label).voice(.lead)
                if !m.total.isEmpty { Text(m.total).voice(.lead) }
            } else {
                HStack(alignment: .firstTextBaseline) {
                    Text(m.label).voice(.lead)
                    Spacer(minLength: 8)
                    if !m.total.isEmpty { Text(m.total).voice(.lead) }
                }
            }
            Text("\(m.counts). Only amounts the mails state are counted.")
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    private func list(_ items: [FoodRides.Item], _ byId: [UUID: (Folder, ShopPage, SpendSummary)]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.offset) { idx, item in
                if let id = item.id, let r = byId[id] {
                    if idx > 0 { Rule() }
                    row(r.0, r.2)
                }
            }
        }
        .card(Ink.edge)
    }

    private func row(_ f: Folder, _ s: SpendSummary) -> some View {
        let dayText = ActionRules.dayText(s.day)
        let isCheck = !s.checkReason.isEmpty
        let statusWord = isCheck ? "Check" : "Paid"
        let lamp: BillCase.Lamp = isCheck ? .amber : .green
        let sub = "\(s.shop) · \(dayText) · \(statusWord)"
        let amount = s.cents >= 0 ? FoodRides.money(s.cents, s.currency) : ""
        return Button { router.path.append(.folder(f.id)) } label: {
            Group {
                if type.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(s.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                        LampLine(text: sub, lamp: lamp)
                        if !amount.isEmpty { Text(amount).voice(.strong) }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(s.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                            LampLine(text: sub, lamp: lamp)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        if !amount.isEmpty { Text(amount).voice(.strong).fixedSize() }
                    }
                }
            }
            .multilineTextAlignment(.leading)
            .padding(14)
            .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(s.spoken)
        .accessibilityAddTraits(.isButton)
    }
}
