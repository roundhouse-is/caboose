import SwiftUI

/// The card that offers to look for orders in the mail. `working` are the ids of the mailboxes that work now, `chosen` those the person
/// turned on.
nonisolated struct ShopFindCard {
    /// The mailbox it looks in without a choice: the only one read, when it works.
    let one: Mailbox?
    /// Find them may go: there is that one, or a working mailbox was turned on. Several mailboxes start off.
    let ready: Bool
    let title: String
    init(boxes: [Mailbox], working: Set<Int>, chosen: Set<Int>, orders: Int) {
        let one = boxes.count == 1 && working.contains(boxes[0].id) ? boxes[0] : nil
        self.one = one
        ready = one != nil || boxes.contains { working.contains($0.id) && chosen.contains($0.id) }
        if let one {
            let name = MailName.of(MailName.Box(address: one.address, provider: one.provider), boxes.map { MailName.Box(address: $0.address, provider: $0.provider) })
            title = "Find your orders in \(name)?"
        } else {
            title = orders == 0 ? "Find your orders in your mail?" : "Find your other orders in your mail?"
        }
    }
}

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
    var onUndo: (String, @escaping () -> Void) -> Void = { _, _ in }
    var onFoodRides: () -> Void = {}
    var onOpenGift: (UUID) -> Void = { _ in }

    @Environment(AppModel.self) private var app
    @State private var adding = false

    private var hasMailbox: Bool { app.shop.hasMailbox }
    private var canFind: Bool { app.shop.canFindOrders }
    private var orders: [(Folder, ShopPage)] { app.store.parcelPages(parent: folder.id) }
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
                Button("Add receipt or watch") { adding = true }
                    .buttonStyle(OutlineButton())
                    .background {
                        Color.clear.choices($adding, "Add to Your shopping") {
                            [Choice(label: "A receipt or invoice", detail: "A photo or a PDF", icon: "doc.text") { onAddReceipt() },
                             Choice(label: "A watch", detail: "A product page whose price you want to follow", icon: "tag") { onAddWatch() }]
                        }
                    }
            }

            if !app.shop.sortedMoved.isEmpty {
                VStack(alignment: .leading, spacing: 12) {
                    Text(FoodRides.moved(app.shop.sortedMoved.count))
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                    ActionPair {
                        Button("Undo") { app.shop.undoSort() }
                            .buttonStyle(OutlineButton())
                    } main: {
                        Button("Done") { app.shop.sortedMoved = [] }
                            .buttonStyle(MainButton())
                    }
                }
                .padding(14)
                .frame(maxWidth: .infinity, alignment: .leading)
                .card()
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
                let card = ShopFindCard(boxes: boxes, working: Set(boxes.filter { app.mail.works($0) }.map(\.id)), chosen: chosen, orders: orders.count)
                let one = card.one, ready = card.ready
                VStack(alignment: .leading, spacing: 12) {
                    Text(card.title)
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
                    ActionPair {
                        Button("No") { app.shop.dismissFindOrders() }
                            .buttonStyle(OutlineButton())
                    } main: {
                        Button("Find them") {
                            let use: Set<Int> = one.map { [$0.id] } ?? chosen
                            if one != nil { folder.setBoxes(use); try? app.store.context.save(); app.shop.bump() }
                            onFindOrders(use)
                        }
                        .buttonStyle(MainButton())
                        .disabled(!ready)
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

            if !watches.isEmpty || (open && !orders.isEmpty && hasMailbox) {
                watchingSection
            }

            let gifts = app.store.shopGifts(for: folder.id)
            if !gifts.isEmpty || open {
                GiftListsSection(folderId: folder.id, open: open, gifts: gifts, onOpen: onOpenGift, onUndo: onUndo)
            }

            foodRidesSection
        }
        .task {
            app.shop.mergeSameOrders()
            await app.shop.checkWatchesIfStale()
            await app.shop.sortOnce()
            await app.shop.sellersAgain()
        }
    }

    private var groups: [[ShopWatch]] {
        var byKey: [UUID: [ShopWatch]] = [:]
        for w in watches { byKey[w.groupId ?? w.id, default: []].append(w) }
        return byKey.values.map { $0.sorted { $0.createdAt < $1.createdAt } }
            .sorted { ($0.first?.createdAt ?? .distantPast) > ($1.first?.createdAt ?? .distantPast) }
    }
    private func best(_ group: [ShopWatch]) -> ShopWatch {
        group.min { ($0.latestPrice?.totalCents ?? Int.max) < ($1.latestPrice?.totalCents ?? Int.max) } ?? group[0]
    }

    private var watchingSection: some View {
        let all = groups
        return VStack(alignment: .leading, spacing: 8) {
            Stencil("Watching", Ink.soft).accessibilityAddTraits(.isHeader)
            if open && watches.isEmpty {
                Text("Nothing watched yet. Caboose tells you when a price drops or an item is back in stock.")
                    .voice(.body, Ink.soft)
                    .fixedSize(horizontal: false, vertical: true)
                Button("Add a watch", action: onAddWatch)
                    .buttonStyle(OutlineButton())
            }
            if !all.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(all.enumerated()), id: \.element[0].id) { idx, group in
                        if idx > 0 { Rule() }
                        watchRow(group)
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

    private func watchRow(_ group: [ShopWatch]) -> some View {
        let best = best(group)
        let multi = group.count > 1
        let latest = best.latestPrice
        let shopLabel = ShopName.of(best.host)
        let priceLine: String = {
            guard let latest else { return "No price yet" }
            let now = multi
                ? "\(ShopMoney.euro(latest.totalCents)) at \(shopLabel) now, \(group.count) shops"
                : "\(ShopMoney.euro(latest.totalCents)) now"
            return best.markCents >= 0 ? "\(now). You said \(ShopMoney.euro(best.markCents))" : now
        }()
        let faultLine = ShopCheck.faultText(best)
        let statusLine: String = {
            if !faultLine.isEmpty { return faultLine }
            guard let at = best.checkedAt else { return "Not checked yet" }
            let clock = ActionRules.timeText(Moment(at, .current).minute)
            return latest?.source == "browser" ? WatchFaults.browserChecked(clock) : "Checked \(clock)"
        }()
        let ids = Set(group.map(\.id))
        let asked = app.store.allShopAlerts.filter { $0.state == "asked" && ($0.watchId.map { ids.contains($0) } ?? false) }
        return VStack(alignment: .leading, spacing: 6) {
            Button { onOpenWatch(best) } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(best.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(priceLine).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true)
                    Text(statusLine).voice(.small, faultLine.isEmpty ? Ink.soft : Ink.amberText).fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading).multilineTextAlignment(.leading)
                .padding(14).contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .contextMenu {
                if open {
                    Button("Stop watching", systemImage: "stop.circle") { app.shop.stopWatch(best) }
                }
            }
            ForEach(asked) { alert in
                VStack(alignment: .leading, spacing: 8) {
                    Text("Is this price alert from \(ShopName.ofSender(alert.sender)) about \(best.title)?").voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text("\"\(alert.title)\"").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                    if open {
                        ActionPair {
                            Button("No") { Task { await app.shop.answerAlert(alert, yes: false) } }.buttonStyle(OutlineButton())
                        } main: {
                            Button("Yes") { Task { await app.shop.answerAlert(alert, yes: true) } }.buttonStyle(MainButton())
                        }
                    }
                }
                .padding(12).frame(maxWidth: .infinity, alignment: .leading)
                .background(Ink.amberFill, in: .rect(cornerRadius: 12)).overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Ink.amber, lineWidth: 2) }
                .padding(.horizontal, 14).padding(.bottom, 10)
            }
        }
    }

    @ViewBuilder private var foodRidesSection: some View {
        let items = app.store.spendItems(parent: folder.id).map(\.2.item)
        if let row = FoodRides.row(items, today: Day(.now, .current)) {
            VStack(alignment: .leading, spacing: 8) {
                Stencil("Food and rides", Ink.soft).accessibilityAddTraits(.isHeader)
                Button(action: onFoodRides) {
                    HStack(alignment: .center, spacing: 8) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(row.title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                            if !row.line.isEmpty {
                                Text(row.line).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Image(systemName: "chevron.right").font(.system(size: 14, weight: .semibold)).foregroundStyle(Ink.soft).accessibilityHidden(true)
                    }
                    .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                    .multilineTextAlignment(.leading)
                    .padding(14)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityElement(children: .combine)
                .card(Ink.edge)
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
                    let shopLabel = ShopName.of(w.host)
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
                    let summary = OrderSummary.build(folder: f, page: p, state: FolderState(f.mails, f.entries), waiting: app.store.shopWaiting(for: p.folderId) != nil)
                    let sub = OrderSummary.rowLine(shop: summary.named, step: summary.rowStep, title: summary.rowTitle)
                    let dayLine: String = {
                        if summary.isReceipt {
                            return ""
                        }
                        if summary.isDeliveredOrReceived {
                            let ret = ReturnDay.of(
                                shop: summary.named,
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
                            Text(summary.rowTitle).voice(.strong)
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
