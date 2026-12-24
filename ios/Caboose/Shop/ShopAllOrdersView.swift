import SwiftUI

/// All kept orders grouped by month, newest first, with search once there are 10 or more orders.
struct ShopAllOrdersView: View {
    let parentId: UUID
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @State private var query = ""
    private struct Back: Identifiable { let id = UUID(), said: String, undo: (() -> Void)? }
    @State private var back: Back?

    private var allOrders: [(Folder, ShopPage)] {
        app.store.parcelPages(parent: parentId)
    }

    private var filtered: [(Folder, ShopPage)] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return allOrders }
        return allOrders.filter { Self.finds($0.0, $0.1, q) }
    }
    /// Whether the search finds an order. Shared cases: `orderSearch`.
    static func finds(_ f: Folder, _ p: ShopPage, _ words: String) -> Bool {
        let q = words.trimmingCharacters(in: .whitespacesAndNewlines)
        return q.isEmpty || [f.shown, f.name, p.number, p.shop].contains { $0.localizedStandardContains(q) }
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
        let page = app.store.shopPage(for: parentId)
        let lookBack = app.shop.hasMailbox && (page?.findAsked ?? 0) != 0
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
                        let summary = OrderSummary.build(folder: f, page: p, state: FolderState(f.mails, f.entries), waiting: app.store.shopWaiting(for: p.folderId) != nil)
                        Button {
                            router.path.append(.folder(f.id))
                        } label: {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(summary.rowTitle).voice(.strong)
                                Text(OrderSummary.rowLine(shop: summary.named, step: summary.rowStep, title: summary.rowTitle)).voice(.small, Ink.soft)
                                if let exp = summary.expected {
                                    Text(OrderWords.expectedText(exp, fallbackShop: summary.shopName)).voice(.small, Ink.soft)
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
            if lookBack {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Button("Look further back") {
                            Task { await app.shop.findOrders(days: 730, maxMails: 600) }
                        }
                        .buttonStyle(OutlineButton())
                        .disabled(app.shop.finding)
                        Text("Orders from the last two years").voice(.small, Ink.soft)
                        if app.shop.finding {
                            HStack(spacing: 8) {
                                Lamp(color: Ink.amber, pulse: true)
                                Text("Looking for orders in your mail...").voice(.small, Ink.soft)
                            }
                            .accessibilityElement(children: .combine)
                        }
                        if !app.shop.findFault.isEmpty { NoteCard(color: Ink.amber, title: app.shop.findFault) }
                    }
                    .plainRow()
                    .listRowSeparator(.hidden)
                }
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .grounded()
        .navigationTitle("All orders")
        .toolbarTitleDisplayMode(.inline)
        .sheet(isPresented: Binding(get: { app.shop.findResult != nil }, set: { if !$0 { app.shop.findResult = nil } })) {
            if let res = app.shop.findResult {
                ShopFindSheet(result: res) { picked in
                    app.shop.keepFoundOrders(picked)
                } onDismiss: {
                    app.shop.dismissFindOrders()
                }
            }
        }
        .safeAreaInset(edge: .bottom) {
            if let back {
                UndoBar(said: back.said, undo: back.undo.map { fn in { fn(); self.back = nil } })
            }
        }
    }
}
