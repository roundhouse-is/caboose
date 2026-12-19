import SwiftUI

/// The top body of the Your shopping folder page.
struct ShopFolderPart: View {
    let folder: Folder
    let page: ShopPage
    let open: Bool
    var onFindOrders: (Set<Int>?) -> Void = { _ in }
    var onAddWatch: () -> Void = {}
    var onOpenOrder: (UUID) -> Void = { _ in }
    var onAllOrders: () -> Void = {}
    var onOpenWatch: (ShopWatch) -> Void = { _ in }
    var onOpenDeal: (ShopWatch, ShopDeal) -> Void = { _, _ in }
    var onAddReceipt: () -> Void = {}

    @Environment(AppModel.self) private var app
    @State private var adding = false

    private var hasMailbox: Bool { app.shop.hasMailbox }
    private var canFind: Bool { app.shop.canFindOrders }
    private var orders: [(Folder, ShopPage)] { app.store.orderPages(parent: folder.id) }
    private var watches: [ShopWatch] { app.store.shopWatches(for: folder.id).filter(\.isOn) }
    private var openDeals: [(ShopWatch, ShopDeal)] {
        let byId = Dictionary(uniqueKeysWithValues: watches.map { ($0.id, $0) })
        return app.store.allShopDeals.compactMap { d in
            guard !d.gone, d.lookedAt == nil, let w = byId[d.watchId] else { return nil }
            return (w, d)
        }
    }

    var body: some View {
        let _ = app.shop.revision
        VStack(alignment: .leading, spacing: 16) {
            if !openDeals.isEmpty {
                dealsSection
            }

            if open {
                Button("Add") { adding = true }
                    .buttonStyle(OutlineButton())
                    .background {
                        Color.clear.choices($adding, "Add to Your shopping") {
                            [Choice(label: "A receipt", detail: "A photo or a PDF of a receipt", icon: "doc.text") { onAddReceipt() }]
                        }
                    }
            }

            if app.shop.finding {
                HStack(spacing: 8) {
                    Lamp(color: Ink.amber, pulse: true)
                    Text("Looking for orders in your mail...").voice(.small, Ink.soft)
                }
                .accessibilityElement(children: .combine)
            }
            if open && hasMailbox && canFind && page.findAsked == 0 && (orders.isEmpty || orders.count == 1) {
                let boxes = app.mail.all.filter(\.read), chosen = folder.boxIds
                let one = boxes.count == 1 && app.mail.works(boxes[0]) ? boxes[0] : nil
                let ready = one != nil || boxes.contains { app.mail.works($0) && chosen.contains($0.id) }
                VStack(alignment: .leading, spacing: 12) {
                    let title: String = {
                        if let one {
                            let name = MailName.of(MailName.Box(address: one.address, provider: one.provider), boxes.map { MailName.Box(address: $0.address, provider: $0.provider) })
                            return "Find your orders in \(name)?"
                        }
                        return orders.isEmpty ? "Find your orders in your mail?" : "Find your other orders in your mail?"
                    }()
                    Text(title)
                        .voice(.lead)
                        .fixedSize(horizontal: false, vertical: true)
                    Text("Caboose copies order and shipping mails from these mailboxes to this phone, and your server reads them. It looks for new ones until you close Your shopping.")
                        .voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    if one == nil {
                        MailboxRows(boxes: boxes, on: chosen, onChange: { id, on in
                            var next = folder.boxIds
                            if on { next.insert(id) } else { next.remove(id) }
                            folder.setBoxes(next)
                            try? app.store.context.save()
                            app.shop.bump()
                        }, usable: { app.mail.works($0) })
                    }
                    Pair {
                        if ready {
                            Button("Find them") {
                                let use: Set<Int> = one.map { [$0.id] } ?? chosen
                                if one != nil { folder.setBoxes(use); try? app.store.context.save(); app.shop.bump() }
                                onFindOrders(use)
                            }
                            .buttonStyle(MainButton())
                        }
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

            if !watches.isEmpty || (open && (!orders.isEmpty || hasMailbox)) {
                watchingSection
            }
        }
        .task {
            await app.shop.checkWatchesIfStale()
        }
    }

    private var watchingSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Stencil("Watching", Ink.soft).accessibilityAddTraits(.isHeader)
                Spacer()
                if open {
                    Button("Add a watch", action: onAddWatch)
                        .buttonStyle(WordButton(color: Ink.text))
                        .frame(minHeight: 44)
                }
            }
            if !watches.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(watches.enumerated()), id: \.element.id) { idx, w in
                        if idx > 0 { Rule() }
                        watchRow(w)
                    }
                }
                .card(Ink.edge)
            }
            if open && !watches.isEmpty {
                Button(page.paused ? "Watch again" : "Pause all watches") {
                    app.shop.togglePauseWatches()
                }
                .buttonStyle(OutlineButton())
            }
        }
    }

    private func watchRow(_ w: ShopWatch) -> some View {
        let priceLine: String = {
            guard let latest = w.latestPrice else { return "No price yet" }
            let now = "\(ShopMoney.euro(latest.totalCents)) now"
            if w.markCents >= 0 {
                return "\(now). You said \(ShopMoney.euro(w.markCents))"
            }
            return now
        }()
        let faultLine = ShopCheck.faultText(w)
        let statusLine: String = {
            if !faultLine.isEmpty { return faultLine }
            guard let at = w.checkedAt else { return "Not checked yet" }
            return "Checked \(ActionRules.timeText(Moment(at, .current).minute))"
        }()
        return Button { onOpenWatch(w) } label: {
            VStack(alignment: .leading, spacing: 3) {
                Text(w.title)
                    .voice(.strong)
                    .fixedSize(horizontal: false, vertical: true)
                Text(priceLine)
                    .voice(.small, Ink.text)
                    .fixedSize(horizontal: false, vertical: true)
                Text(statusLine)
                    .voice(.small, faultLine.isEmpty ? Ink.soft : Ink.amberText)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
            .multilineTextAlignment(.leading)
            .padding(14)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .contextMenu {
            if open {
                Button("Stop watching", systemImage: "stop.circle") {
                    app.shop.stopWatch(w)
                }
            }
        }
    }

    private var dealsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Stencil(openDeals.count == 1 ? "A deal came in today" : "\(openDeals.count) deals came in today", Ink.green)
                .accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(openDeals.enumerated()), id: \.element.1.id) { idx, pair in
                    if idx > 0 { Rule() }
                    let (w, d) = pair
                    let shopLabel = w.host.split(separator: ".").first.map { String($0).capitalized } ?? w.host
                    Button { onOpenDeal(w, d) } label: {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(w.title)
                                .voice(.strong)
                                .fixedSize(horizontal: false, vertical: true)
                            Text("\(ShopMoney.euro(d.cents)) at \(shopLabel)")
                                .voice(.small, Ink.soft)
                                .fixedSize(horizontal: false, vertical: true)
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
            .card(Ink.green)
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
                        if summary.isReceipt {
                            return ""
                        }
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
                            return OrderWords.expectedText(exp, fallbackShop: summary.shopName)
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
