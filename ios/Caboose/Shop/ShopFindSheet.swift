import SwiftUI

/// Start card sheet showing orders discovered in the mailbox from the last 60 days.
struct ShopFindSheet: View {
    let result: ShopDesk.FindResult
    let onKeep: (Set<String>) -> Void
    let onDismiss: () -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<String> = []

    private var headerText: String {
        let orders = result.orders.count == 1 ? "1 order" : "\(result.orders.count) orders"
        let mails = result.mailCount == 1 ? "1 mail" : "\(result.mailCount) mails"
        return "\(orders), \(mails)"
    }

    var body: some View {
        SheetPage(title: "Find your orders") {
            Text(headerText).voice(.lead).accessibilityAddTraits(.isHeader)
            Text("New order and shipping mails are read by your server until you close Your shopping.")
                .voice(.small, Ink.soft)
                .fixedSize(horizontal: false, vertical: true)

            if result.orders.isEmpty {
                Text("No orders were found in the last 60 days.")
                    .voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(result.orders.enumerated()), id: \.element.id) { idx, o in
                        if idx > 0 { Rule() }
                        Button {
                            if selected.contains(o.id) { selected.remove(o.id) } else { selected.insert(o.id) }
                        } label: {
                            HStack(alignment: .top, spacing: 12) {
                                Image(systemName: selected.contains(o.id) ? "checkmark.circle.fill" : "circle")
                                    .font(.title3)
                                    .foregroundStyle(selected.contains(o.id) ? Ink.text : Ink.soft)
                                    .accessibilityHidden(true)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(o.title).voice(.strong)
                                    Text([o.shopName, o.orderedDay.map { ActionRules.dayText($0) }].compactMap(\.self).joined(separator: ", "))
                                        .voice(.small, Ink.soft)
                                    if !o.number.isEmpty {
                                        Text(o.number).voice(.monoSmall, Ink.soft)
                                    }
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .multilineTextAlignment(.leading)
                            }
                            .padding(14)
                            .frame(minHeight: 56)
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(selected.contains(o.id) ? .isSelected : [])
                    }
                }
                .card(Ink.edge)
            }

            if !result.unsure.isEmpty {
                Stencil("Not sure about", Ink.amberText)
                    .padding(.top, 8)
                    .accessibilityAddTraits(.isHeader)
                VStack(spacing: 0) {
                    ForEach(Array(result.unsure.enumerated()), id: \.element.id) { idx, m in
                        if idx > 0 { Rule() }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(m.subject.isBlank ? "No subject" : m.subject).voice(.strong)
                            Text(m.sender).voice(.small, Ink.soft)
                            Text(m.failed ? "Your mail provider says this sender may be forged." : "This mail asks for extra details or money. Check directly on the shop's own site.")
                                .voice(.small, Ink.amberText)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(14)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                .card(Ink.amber)
            }

            Pair {
                Button("Not now") {
                    onDismiss()
                    dismiss()
                }
                .buttonStyle(OutlineButton())

                Button("Keep these") {
                    onKeep(selected)
                    dismiss()
                }
                .buttonStyle(MainButton())
                .disabled(selected.isEmpty)
            }
            .padding(.top, 6)
        }
        .onAppear {
            if selected.isEmpty {
                selected = Set(result.orders.filter(\.sure).map(\.id))
            }
        }
    }
}
