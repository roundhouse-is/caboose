import SwiftUI

/// The top body of the Your shopping folder page.
struct ShopFolderPart: View {
    let folder: Folder
    let page: ShopPage
    let open: Bool
    var onFindOrders: () -> Void = {}
    var onAddWatch: () -> Void = {}
    var onOpenOrder: (UUID) -> Void = { _ in }
    var onAllOrders: () -> Void = {}

    @Environment(AppModel.self) private var app

    private var hasMailbox: Bool { app.shop.hasMailbox }
    private var canFind: Bool { app.shop.canFindOrders }
    private var orders: [(Folder, ShopPage)] { app.store.orderPages(parent: folder.id) }
    private var watches: [ShopWatch] { app.store.shopWatches(for: folder.id).filter(\.isOn) }

    var body: some View {
        let _ = app.shop.revision
        VStack(alignment: .leading, spacing: 16) {
            if hasMailbox {
                Text("New order and shipping mails are read by your server until you close Your shopping.")
                    .voice(.small, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if app.shop.finding {
                HStack(spacing: 8) {
                    Lamp(color: Ink.amber, pulse: true)
                    Text("Looking for orders in your mail...").voice(.small, Ink.soft)
                }
                .accessibilityElement(children: .combine)
            }
            if !app.shop.findFault.isEmpty {
                NoteCard(color: Ink.amber, title: app.shop.findFault)
            }

            if open && hasMailbox && canFind && page.findAsked == 0 && (orders.isEmpty || orders.count == 1) {
                VStack(alignment: .leading, spacing: 12) {
                    Text(orders.isEmpty ? "Find your orders in your mail?" : "Find your other orders in your mail?")
                        .voice(.lead)
                        .fixedSize(horizontal: false, vertical: true)
                    Pair {
                        Button("Find them", action: onFindOrders)
                            .buttonStyle(MainButton())
                        Button("No") { app.shop.dismissFindOrders() }
                            .buttonStyle(OutlineButton())
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card()
            } else if orders.isEmpty && watches.isEmpty && open && !hasMailbox {
                VStack(alignment: .leading, spacing: 12) {
                    Text("Add a watch to hear when a price drops.")
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                    Button("Add a watch", action: onAddWatch)
                        .buttonStyle(OutlineButton())
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card()
            }

            if !orders.isEmpty {
                ordersSection
            }
        }
    }

    private var ordersSection: some View {
        let shown = Array(orders.prefix(5))
        return VStack(alignment: .leading, spacing: 8) {
            Stencil("Orders", Ink.soft).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(shown.enumerated()), id: \.element.0.id) { idx, pair in
                    if idx > 0 { Rule() }
                    let (f, p) = pair
                    let summary = OrderSummary.build(folder: f, page: p, state: FolderState(f.mails, f.entries))
                    let sub = [summary.shopName, summary.step.label].filter { !$0.isEmpty }.joined(separator: " · ")
                    let dayLine: String = {
                        if summary.isDeliveredOrReceived {
                            let ret = ReturnDay.of(
                                shop: summary.shopName,
                                returns: ReturnDay.Spec.from(summary.returnsEntry),
                                ordered: summary.orderedDay,
                                arrived: summary.arrivedDay,
                                region: Locale.current.region?.identifier ?? "",
                                today: Day(.now, .current),
                                keeping: p.keepingAt != nil
                            )
                            return ret.lastDay != nil && p.keepingAt == nil ? ret.line : ""
                        }
                        if let exp = summary.expected {
                            return "\(exp.by) expects it \(OrderWords.spanText(exp.from, exp.to))"
                        }
                        return ""
                    }()
                    Button { onOpenOrder(f.id) } label: {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(summary.firstItemName.isEmpty ? f.shown : summary.firstItemName).voice(.strong)
                            Text(sub).voice(.small, Ink.soft)
                            if !dayLine.isEmpty {
                                Text(dayLine).voice(.small, Ink.soft)
                            }
                        }
                        .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                        .multilineTextAlignment(.leading)
                        .padding(14)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityElement(children: .combine)
                }
            }
            .card(Ink.edge)
            Button("All orders", action: onAllOrders)
                .buttonStyle(WordButton(color: Ink.text))
                .frame(minHeight: 44)
        }
    }
}
