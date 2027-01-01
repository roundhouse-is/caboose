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
    var onOpenWatch: (UUID) -> Void = { _ in }
    var onAllWatches: (() -> Void)? = nil
    /// **Add** asked for a gift idea.
    @Binding var addingIdea: Bool
    var onUndo: (String, @escaping () -> Void) -> Void = { _, _ in }
    var onFoodRides: () -> Void = {}
    var onOpenGift: (UUID) -> Void = { _ in }

    @Environment(AppModel.self) private var app

    private var hasMailbox: Bool { app.shop.hasMailbox }
    private var canFind: Bool { app.shop.canFindOrders }
    private var orders: [(Folder, ShopPage)] { app.store.parcelPages(parent: folder.id) }
    var body: some View {
        let _ = app.shop.revision
        VStack(alignment: .leading, spacing: 16) {
            ParcelsPart()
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

            if let moved = app.shop.movedSubscription {
                VStack(alignment: .leading, spacing: 12) {
                    Text(moved.message)
                        .voice(.body)
                        .fixedSize(horizontal: false, vertical: true)
                    ActionPair {
                        Button("Undo") { moved.undo() }
                            .buttonStyle(OutlineButton())
                    } main: {
                        Button("Done") { app.shop.movedSubscription = nil }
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
            }

            if !orders.isEmpty {
                ordersSection
            }

            foodRidesSection

            let gifts = app.store.shopGifts(for: folder.id)
            watching(gifts)
            if !gifts.isEmpty {
                GiftListsSection(folderId: folder.id, open: open, gifts: gifts, adding: $addingIdea, onOpen: onOpenGift, onUndo: onUndo)
            }
        }
        .sheetUnderLock(isPresented: $addingIdea) {
            GiftAddSheet { said, undo in onUndo(said, undo) }
                .environment(app)
        }
        .task {
            app.shop.mergeSameOrders()
            await app.shop.recheckWaiting()
            await app.shop.checkWatchesIfStale()
            await app.shop.sortOnce()
            await app.shop.sellersAgain()
        }
    }

    /// Compact shortcut to Price watches in Watching -> Prices; hidden when empty.
    @ViewBuilder private func watching(_ gifts: [ShopGift]) -> some View {
        let ofGifts = Set(gifts.filter { $0.state == ShopGift.idea && GiftLook.of($0.look).own }.compactMap(\.watchId))
        let all = app.store.priceWatches.filter(\.isOn)
        let rows = all.filter { !ofGifts.contains($0.id) }
        if !all.isEmpty {
            let states = rows.map { WatchState(app.store, $0) }
            let cheaperCount = states.reduce(0) { total, state in
                total + state.on.count { state.drops[$0.id] != nil }
            }
            let alertCount = states.count { state in
                app.store.allShopAlerts.contains { alert in
                    alert.state == "asked" && state.on.contains { $0.id == alert.watchId }
                }
            }
            let looking = rows.contains { app.shop.watchLive[$0.id] != nil }
            let summaryLine = WatchUiRules.shopShortcutSummary(
                activeCount: rows.count,
                cheaperCount: cheaperCount,
                alertCount: alertCount,
                paused: page.paused,
                giftOnly: rows.isEmpty
            )
            VStack(alignment: .leading, spacing: 8) {
                Stencil("Price watches", Ink.soft).accessibilityAddTraits(.isHeader)
                if rows.isEmpty {
                    Text(summaryLine)
                        .voice(.body, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                } else {
                    let shortcutBody = HStack(alignment: .center, spacing: 8) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(summaryLine)
                                .voice(.strong)
                                .fixedSize(horizontal: false, vertical: true)
                            if looking {
                                GiftLampLine(text: "Looking in shops", lamp: .amber)
                            } else if cheaperCount > 0 {
                                GiftLampLine(text: cheaperCount == 1 ? "Cheaper today" : "\(cheaperCount) cheaper today", lamp: .green)
                            } else if alertCount > 0 {
                                GiftLampLine(text: "A price alert mail to look at", lamp: .amber)
                            } else {
                                Text("Managed in Watching with your other watches.")
                                    .voice(.small, Ink.soft)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        if onAllWatches != nil {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(Ink.soft)
                                .accessibilityHidden(true)
                        }
                    }
                    .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                    .multilineTextAlignment(.leading)
                    .padding(14)
                    .contentShape(.rect)

                    if let onAllWatches {
                        Button(action: onAllWatches) { shortcutBody }
                            .buttonStyle(.plain)
                            .accessibilityElement(children: .combine)
                            .accessibilityHint("Opens price watches in Watching")
                            .card(Ink.edge)
                    } else {
                        shortcutBody
                            .accessibilityElement(children: .combine)
                            .card(Ink.edge)
                    }
                }
                if open {
                    if let onAllWatches, !rows.isEmpty {
                        Button("Open in Watching", action: onAllWatches).buttonStyle(OutlineButton())
                    }
                    Button("Add a watch", action: onAddWatch).buttonStyle(OutlineButton())
                    Button(page.paused ? "Watch again" : "Pause all watches") { app.shop.togglePauseWatches() }.buttonStyle(OutlineButton())
                }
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
