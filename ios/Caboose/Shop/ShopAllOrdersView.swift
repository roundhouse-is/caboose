import SwiftUI

/// All kept orders grouped by month, newest first, with search once there are 10 or more orders.
struct ShopAllOrdersView: View {
    let parentId: UUID
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var query = ""

    private var allOrders: [(Folder, ShopPage)] {
        app.store.orderPages(parent: parentId)
    }

    private var filtered: [(Folder, ShopPage)] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return allOrders }
        return allOrders.filter { f, p in
            f.shown.localizedStandardContains(q) || p.number.localizedStandardContains(q) || p.shop.localizedStandardContains(q)
        }
    }

    private var months: [(String, [(Folder, ShopPage)])] {
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.dateFormat = "MMMM yyyy"
        var order: [String] = []
        var grouped: [String: [(Folder, ShopPage)]] = [:]
        for pair in filtered {
            let key = fmt.string(from: pair.0.created)
            if grouped[key] == nil { order.append(key) }
            grouped[key, default: []].append(pair)
        }
        return order.map { ($0, grouped[$0] ?? []) }
    }

    var body: some View {
        let _ = app.shop.revision
        List {
            if allOrders.count >= 10 {
                SearchBox(label: "Search orders", words: $query)
                    .padding(.vertical, 6)
                    .plainRow()
                    .listRowSeparator(.hidden)
            }
            ForEach(months, id: \.0) { title, rows in
                Section {
                    ForEach(rows, id: \.0.id) { f, p in
                        let summary = OrderSummary.build(folder: f, page: p, state: FolderState(f.mails, f.entries))
                        Button {
                            router.path.append(.folder(f.id))
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(summary.firstItemName.isEmpty ? f.shown : summary.firstItemName).voice(.strong)
                                Text("\(summary.shopName) · \(summary.step.label)").voice(.small, Ink.soft)
                                if let exp = summary.expected {
                                    Text("\(exp.by) expects it \(OrderWords.spanText(exp.from, exp.to))").voice(.small, Ink.soft)
                                }
                            }
                            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                            .multilineTextAlignment(.leading)
                            .contentShape(.rect)
                        }
                        .buttonStyle(.plain)
                        .plainRow()
                    }
                } header: {
                    PlainSectionHeader(title)
                }
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .grounded()
        .navigationTitle("All orders")
        .toolbarTitleDisplayMode(.inline)
    }
}
