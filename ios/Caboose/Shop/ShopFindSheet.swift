import SwiftUI

/// Start card sheet showing orders discovered in the mailbox from the last 60 days.
struct ShopFindSheet: View {
    let result: ShopDesk.FindResult
    let onKeep: (Set<String>) -> Void
    let onDismiss: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(AppModel.self) private var app
    @State private var selected: Set<String> = []
    /// Set by Keep these: the orders are kept once the card has shown that it is keeping them.
    @State private var asked = false

    private var keeping: Int { app.shop.keepingFound }

    private var rows: [FindCard.Row] {
        result.orders.map { o in FindCard.Row(id: o.id, doubt: !o.sure, mails: o.mails.map { $0.messageId.isEmpty ? "\($0.box):\($0.uid):\($0.at.timeIntervalSince1970)" : $0.messageId }) }
    }

    var body: some View {
        SheetPage(title: "Find your orders") {
            Text(FindCard.heading(rows)).voice(.lead).accessibilityAddTraits(.isHeader)

            if result.orders.isEmpty {
                Text("No orders were found in the last 60 days.")
                    .voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }
            let sure = result.orders.filter(\.sure), doubt = result.orders.filter { !$0.sure }
            if !sure.isEmpty {
                VStack(spacing: 0) {
                    ForEach(Array(sure.enumerated()), id: \.element.id) { idx, o in
                        if idx > 0 { Rule() }
                        row(o)
                    }
                }
                .card(Ink.edge)
            }
            if !doubt.isEmpty {
                Stencil("Not sure about", Ink.amberText)
                    .padding(.top, 8)
                    .accessibilityAddTraits(.isHeader)
                VStack(spacing: 0) {
                    ForEach(Array(doubt.enumerated()), id: \.element.id) { idx, o in
                        if idx > 0 { Rule() }
                        row(o)
                    }
                }
                .card(Ink.amber)
            }

            if keeping > 0 {
                HStack(spacing: 10) {
                    Lamp(color: Ink.amber, pulse: true, size: 10)
                    Text(keeping == 1 ? "Keeping 1 order" : "Keeping \(keeping) orders").voice(.body)
                }
                .accessibilityElement(children: .combine)
                .padding(.top, 6)
            }
            Pair {
                Button("Not now") {
                    onDismiss()
                    dismiss()
                }
                .buttonStyle(OutlineButton())
                .disabled(keeping > 0)

                Button("Keep these") {
                    app.shop.keepingFound = selected.count
                    asked = true
                }
                .buttonStyle(MainButton())
                .disabled(selected.isEmpty || keeping > 0)
            }
            .padding(.top, 6)
        }
        .interactiveDismissDisabled(keeping > 0)
        .task(id: asked) {
            guard asked else { return }
            onKeep(selected)
            dismiss()
        }
        .onAppear {
            if selected.isEmpty {
                selected = FindCard.ticked(rows)
            }
        }
    }

    /// One order with a tick the person can change, and for one not sure about, the reason.
    private func row(_ o: ShopDesk.FoundOrder) -> some View {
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
                    if o.forged {
                        Text("Your mail provider says this sender may be forged.").voice(.small, Ink.amberText)
                    } else if o.entries.contains(where: { $0.doubt != nil }) {
                        Text("This mail asks for extra details or money. Check directly on the shop's own site.").voice(.small, Ink.amberText)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
            }
            .padding(14)
            .frame(minHeight: 56)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .disabled(keeping > 0)
        .accessibilityAddTraits(selected.contains(o.id) ? .isSelected : [])
    }
}
