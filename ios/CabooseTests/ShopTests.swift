import Foundation
import SwiftData
import Testing
@testable import Caboose

@MainActor @Suite struct ShopTests {
    private func makeApp() throws -> (AppModel, UserDefaults) {
        let store = try Store.temporary()
        let defaults = UserDefaults(suiteName: "shop-\(UUID().uuidString)")!
        let app = AppModel(store: store, defaults: defaults, secrets: Secrets(saved: false))
        return (app, defaults)
    }

    @Test func openOrCreateShoppingMakesOneKeptFolderAndReusesIt() throws {
        let (app, _) = try makeApp()
        #expect(app.store.shoppingFolder() == nil)

        let first = app.shop.openOrCreateShopping()
        #expect(first.name == "Your shopping")
        #expect(first.state == .kept)
        let page = try #require(app.store.shopPage(for: first.id))
        #expect(page.role == "shopping")
        #expect(page.parentId == nil)
        #expect(page.findAsked == 0)
        #expect(page.paused == false)

        let second = app.shop.openOrCreateShopping()
        #expect(second.id == first.id)
        #expect(app.store.shopPages.filter { $0.role == "shopping" }.count == 1)
    }

    @Test func orderPagesStayOutOfOrderListFilter() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let order = Folder(name: "Voltwerk: Halden Arc 7700 16 GB", at: .now)
        order.state = .kept
        app.store.context.insert(order)
        app.store.number(order)
        app.store.context.insert(ShopPage(folderId: order.id, role: "order", parentId: shopping.id, number: "VW-418833", shop: "voltwerk.example"))
        try app.store.context.save()

        let orderIds = app.store.orderFolderIds()
        #expect(orderIds.contains(order.id))
        #expect(!orderIds.contains(shopping.id))
    }

    @Test func shopDataJoinsLockedBackupOnly() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let page = try #require(app.store.shopPage(for: shopping.id))
        page.findAsked = 2
        page.paused = true

        let watch = ShopWatch(
            folderId: shopping.id,
            url: "https://bytehaus.example/p/tern-nv2-2tb",
            host: "bytehaus.example",
            title: "Tern NV2 2 TB",
            currency: "EUR",
            markCents: 9000
        )
        watch.prices = [
            ShopPrice(id: 1, at: Date(timeIntervalSince1970: 1_765_800_000), cents: 10490, deliveryCents: 490, listCents: -1, currency: "EUR", source: "page"),
            ShopPrice(id: 2, at: Date(timeIntervalSince1970: 1_765_886_400), cents: 8490, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page"),
        ]
        app.store.context.insert(watch)

        let deal = ShopDeal(watchId: watch.id, priceId: 2, cents: 8490, at: Date(timeIntervalSince1970: 1_765_886_400), verdict: "mark")
        app.store.context.insert(deal)
        app.store.settleWatches()

        var makeUnlocked = BackupMake(app)
        let unlocked = makeUnlocked.doc(keys: false)
        #expect(unlocked.shop == nil)

        var makeLocked = BackupMake(app)
        let locked = makeLocked.doc(keys: true)
        let copy = try #require(locked.shop)
        #expect(copy.pages.count == 1)
        #expect(copy.watches.count == 1 && copy.priceWatches?.count == 1)
        #expect(copy.prices.count == 2)
        #expect(copy.deals.count == 1)

        let (restoredApp, _) = try makeApp()
        let restoredFolder = Folder(name: "Your shopping", at: .now)
        restoredFolder.code = shopping.code
        restoredFolder.state = .kept
        restoredApp.store.context.insert(restoredFolder)
        try restoredApp.store.context.save()

        copy.restore(into: restoredApp.store, folders: [restoredFolder])
        let rPage = try #require(restoredApp.store.shopPage(for: restoredFolder.id))
        #expect(rPage.role == "shopping")
        #expect(rPage.findAsked == 2)
        #expect(rPage.paused == true)
        let rWatches = restoredApp.store.allShopWatches, group = try #require(restoredApp.store.priceWatches.first)
        #expect(group.folderId == restoredFolder.id && rWatches[0].groupId == group.id && group.targetCents == 9000)
        #expect(rWatches.count == 1)
        #expect(rWatches[0].title == "Tern NV2 2 TB")
        #expect(rWatches[0].prices.count == 2)
        let rDeals = restoredApp.store.shopDeals(for: rWatches[0].id)
        #expect(rDeals.count == 1)
        #expect(rDeals[0].cents == 8490)
        #expect(rDeals[0].verdict == "mark")
    }

    @Test func orderSummaryWritesItsOwnWordsAndKeepsInvoiceLink() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-19T10:00")
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833", at: now, text: "Order VW-418833")
        var paper = FolderMail()
        paper.id = 2
        paper.part = 1
        paper.paper = .mail
        paper.subject = "Invoice VW-418833.pdf"
        paper.text = "Invoice VW-418833"
        paper.place = .inside
        paper.at = now
        let link = "https://voltwerk.example/orders/VW-418833/invoice"
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: now),
            FolderEntry(id: 2, kind: .item, label: "1", words: "Halden Arc 7700 16 GB", value: "549.00 EUR", quote: "Halden Arc 7700 16 GB", mail: 1, at: now),
            FolderEntry(id: 3, kind: .stage, value: "packed", quote: "Packed", mail: 1, at: now),
            FolderEntry(id: 4, kind: .expect, value: "2026-12-21", due: "2026-12-23", quote: "Expected", mail: 1, at: now),
            FolderEntry(id: 5, kind: .invoice, label: "link", value: link, quote: link, mail: 1, at: now),
        ]
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Halden Arc 7700 16 GB", mails: [mail, paper], entries: entries, foundAt: nil)
        let page = try #require(app.store.shopPage(for: folder.id))

        // A model's sentence could claim what no mail says, so the order page always writes its own.
        folder.said = "Voltwerk has packed your graphics card and handed it to its depot."
        let withModel = OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries))
        #expect(withModel.sentences.hasPrefix("Packed at Voltwerk"))
        #expect(withModel.invoiceLink == link)
        #expect(withModel.invoicePaper?.subject == "Invoice VW-418833.pdf")

        folder.said = Folder.none
        let own = OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries))
        #expect(own.sentences.hasPrefix("Packed at Voltwerk"))
    }

    @Test func carrierCheckedNeedsCarrierSenderParcelAndGoodSender() throws {
        let order = OrderFit.Order(id: "o", parcel: "PW 0148 2271 9935", carrierDomains: ["parcelway.example"])
        #expect(OrderFit.carrierChecked(sender: "news@parcelway.example", text: "Parcel number: PW 0148 2271 9935", failed: false, orders: [order]))
        #expect(OrderFit.carrierChecked(sender: "news@news.parcelway.example", text: "Parcel number: PW 0148 2271 9935", failed: false, orders: [order]))
        #expect(!OrderFit.carrierChecked(sender: "news@parcelway.example", text: "Parcel number: PW 0148 2271 9935", failed: true, orders: [order]))
        #expect(!OrderFit.carrierChecked(sender: "news@parcelway.example", text: "Parcel number: PW 0000 0000 0000", failed: false, orders: [order]))
        #expect(!OrderFit.carrierChecked(sender: "orders@voltwerk.example", text: "Parcel number: PW 0148 2271 9935", failed: false, orders: [order]))
    }

    @Test func orderTurnRowsComeFromLateMissingCarrierAndMailbox() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let desk = FolderDesk(app)
        let utc = TimeZone(identifier: "UTC")!
        let today = try #require(Day("2026-12-24"))
        let packedAt = try localDate("2026-12-17T14:02")
        let missingAt = try localDate("2026-12-24T09:00")
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "news@parcelway.example", name: "Parcelway", subject: "Customs", at: missingAt, text: "Your parcel PW 0148 2271 9935 is held. Please pay customs by Thu 24 Dec.\nParcel number: PW 0148 2271 9935\nTrack it here: https://parcelway.example/track?parcel=PW014822719935")
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: packedAt),
            FolderEntry(id: 2, kind: .item, label: "1", words: "Halden Arc 7700 16 GB", value: "549.00 EUR", quote: "Halden Arc 7700 16 GB", mail: 1, at: packedAt),
            FolderEntry(id: 3, kind: .stage, value: "packed", quote: "Packed", mail: 1, at: packedAt),
            FolderEntry(id: 4, kind: .expect, value: "2026-12-21", due: "2026-12-23", quote: "Expected", mail: 1, at: packedAt),
            FolderEntry(id: 5, kind: .number, label: "tracking", value: "PW 0148 2271 9935", quote: "PW 0148 2271 9935", mail: 1, at: packedAt, who: "Parcelway"),
            FolderEntry(id: 6, kind: .act, words: "Please pay customs by Thu 24 Dec.", value: "customs", due: "2026-12-24", quote: "Please pay customs by Thu 24 Dec.", mail: 1, at: missingAt),
        ]
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Halden Arc 7700 16 GB", mails: [mail], entries: entries, foundAt: nil)
        let page = try #require(app.store.shopPage(for: folder.id))
        page.missingAt = missingAt
        try app.store.context.save()
        let laterStore = LaterStore(defaults: UserDefaults(suiteName: "shop-turn-\(UUID().uuidString)")!, clock: { Moment(today, 600).date(.current) })

        func collected(hasMailbox: Bool = true) -> [ActionInput] {
            ActionsDesk.collect(
                store: app.store,
                remind: { desk.work.remind($0) },
                looked: { _, _ in false },
                busy: { _ in false },
                timetable: nil,
                chats: [],
                laterStore: laterStore,
                today: today,
                zone: utc,
                hasMailbox: hasMailbox,
                moment: Moment(today, 600)
            )
        }
        let inputs = collected()
        let late = try #require(inputs.first { $0.kind == .orderLate })
        let missing = try #require(inputs.first { $0.kind == .orderMissing })
        let carrier = try #require(inputs.first { $0.kind == .carrierAsk })
        #expect(late.title == "Ask Voltwerk about your order" && late.dueDay == today)
        #expect(missing.title == "Tell Voltwerk it did not come" && missing.dueDay == today)
        #expect(carrier.title == "Parcelway asks for customs" && carrier.dueDay == today)
        #expect(!collected(hasMailbox: false).contains { $0.kind == .orderLate })

        let actions = ActionsDesk(laterStore: laterStore)
        let board = ActionRules.build(inputs, today: today)
        let lateRow = try #require(board.rows.first { $0.kind == .orderLate })
        #expect(lateRow.button == "Write the mail")
        #expect(ActionRules.secondButton(lateRow.kind) == "I have it")
        #expect(lateRow.menu.contains("Later"))
        let undoLater = try #require(actions.later(lateRow, store: app.store, folders: desk, now: Moment(today, 600)))
        #expect(page.lateAt == nil)
        #expect(!ActionRules.build(collected(), today: today).rows.contains { $0.kind == .orderLate })
        undoLater()
        #expect(ActionRules.build(collected(), today: today).rows.contains { $0.kind == .orderLate })

        let undoAsked = try #require(app.shop.markAsked(folder))
        #expect(page.lateAt != nil)
        #expect(OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries)).asked)
        #expect(!collected().contains { $0.kind == .orderLate })
        #expect(!collected().contains { $0.kind == .orderMissing })
        undoAsked()
        #expect(page.lateAt == nil)
        #expect(collected().contains { $0.kind == .orderLate })

        let missingRow = try #require(board.rows.first { $0.kind == .orderMissing })
        #expect(ActionRules.secondButton(missingRow.kind) == "I have it")
        #expect(!missingRow.menu.contains("Done"))
        let undoHave = try #require(actions.markOrderReceived(missingRow, shop: app.shop))
        #expect(page.missingAt == nil && page.receivedAt != nil)
        undoHave()
        #expect(page.missingAt == missingAt && page.receivedAt == nil)

        let actId = try #require(folder.entries.first { $0.kind == .act }?.id)
        let carrierRow = try #require(board.rows.first { $0.kind == .carrierAsk })
        #expect(carrierRow.button == "Track")
        let undoCarrier = try #require(actions.done(carrierRow, store: app.store, folders: desk, today: today))
        #expect(folder.entries.first { $0.id == actId }?.gone == true)
        #expect(!collected().contains { $0.kind == .carrierAsk })
        undoCarrier()
        #expect(folder.entries.first { $0.id == actId }?.gone == false)
    }

    @Test func orderSeedSaidSurvivesSaveAndRefetch() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-16T10:00")
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order", at: now, text: "Order VW-418833")
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: now),
            FolderEntry(id: 2, kind: .stage, value: "packed", quote: "Packed", mail: 1, at: now),
            FolderEntry(id: 3, kind: .expect, value: "2026-12-21", due: "2026-12-23", quote: "Expected", mail: 1, at: now),
        ]
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Halden Arc 7700 16 GB", mails: [mail], entries: entries, foundAt: nil)
        var invoice = FolderMail()
        invoice.id = folder.numbered()
        invoice.subject = "Invoice VW-418833.pdf"
        invoice.paper = .mail
        invoice.part = 1
        invoice.text = "Invoice"
        invoice.place = .inside
        invoice.at = now
        invoice.read = true
        invoice.filed = now
        folder.mails = folder.mails + [invoice]
        let tracked = Folder(name: folder.shown, at: now)
        tracked.state = .kept
        app.store.context.insert(tracked)
        app.store.number(tracked)
        if let p = app.store.shopPage(for: folder.id) { p.trackId = tracked.id }
        folder.said = "Voltwerk has packed your graphics card. Parcelway expects to bring it by Wed 23 Dec."
        try app.store.context.save()
        let again = try #require(app.store.folder(folder.id))
        #expect(again.said == folder.said)
        #expect(app.store.shopPage(for: folder.id)?.trackId == tracked.id)
        let summary = OrderSummary.build(folder: again, page: try #require(app.store.shopPage(for: folder.id)), state: FolderState(again.mails, again.entries))
        #expect(summary.sentences.hasPrefix("Packed at Voltwerk"))
    }

    @Test func receiptOrderPageShowsReceivedOnItsDayWithoutDeliveryParts() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let utc = TimeZone(identifier: "UTC")!
        let stageAt = try localDate("2026-12-18T00:00")
        let at = try localDate("2026-12-18T12:00")
        var paper = FolderMail()
        paper.id = 1
        paper.subject = "Receipt"
        paper.paper = .camera
        paper.place = .inside
        paper.byPerson = true
        paper.at = at
        paper.text = "Kornhaus GmbH\nReceipt\n18 December 2026\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\nPaid by card ending 4417"
        paper.filed = at
        paper.read = true
        paper.readAt = at
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .stage, words: "Your receipt", value: "received", quote: "Your receipt", mail: 1, at: stageAt),
            FolderEntry(id: 2, kind: .item, label: "1", words: "Desk lamp", value: "24.90 EUR", quote: "Desk lamp, 1 x 24.90 EUR", mail: 1, at: stageAt),
            FolderEntry(id: 3, kind: .money, label: "paid", words: "card ending 4417", value: "24.90 EUR", quote: "Total 24.90 EUR", mail: 1, at: stageAt),
        ]
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Kornhaus", shopDomain: "", orderNumber: "", firstItem: "Desk lamp", mails: [paper], entries: entries, foundAt: nil)
        let page = try #require(app.store.shopPage(for: folder.id))
        let summary = OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries, zone: utc), zone: utc)
        #expect(summary.isReceipt)
        #expect(summary.step.step == "received" && summary.step.label == "Received")
        #expect(summary.step.line == "Your receipt" && summary.arrivedDay == Day("2026-12-18"))
        #expect(summary.address.isEmpty && summary.parcels.isEmpty && summary.expected == nil)
        #expect(summary.sentences.isEmpty)
        #expect(summary.timeline.isEmpty, "the receipt page already shows the card, item and total")
    }

    @Test func orderAndReceiptTimelinesLeaveOutFactsThePageShows() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let at = try localDate("2026-12-18T10:00")
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833", at: at, text: "Order VW-418833")
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: at),
            FolderEntry(id: 2, kind: .item, label: "1", words: "Halden Arc 7700 16 GB", value: "549.00 EUR", quote: "Halden Arc 7700 16 GB", mail: 1, at: at),
            FolderEntry(id: 3, kind: .money, label: "paid", words: "card ending 4417", value: "554.90 EUR", quote: "554.90 EUR", mail: 1, at: at),
            FolderEntry(id: 4, kind: .stage, value: "ordered", quote: "Ordered", mail: 1, at: at),
            FolderEntry(id: 5, kind: .stage, value: "packed", quote: "Packed and ready for dispatch", mail: 1, at: at),
            FolderEntry(id: 6, kind: .expect, value: "2026-12-21", due: "2026-12-23", quote: "Expected", mail: 1, at: at),
            FolderEntry(id: 7, kind: .returns, label: "delivery", value: "30", quote: "30 days", mail: 1, at: at),
            FolderEntry(id: 8, kind: .invoice, label: "link", value: "https://voltwerk.example/invoice/VW-418833", quote: "https://voltwerk.example/invoice/VW-418833", mail: 1, at: at),
            FolderEntry(id: 9, kind: .event, words: "You said it did not come, Thu 24 Dec", quote: "", mail: 0, at: at),
            FolderEntry(id: 10, kind: .act, words: "Please pay customs by Thu 24 Dec.", value: "customs", due: "2026-12-24", quote: "Please pay customs by Thu 24 Dec.", mail: 1, at: at),
        ]
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Halden Arc 7700 16 GB", mails: [mail], entries: entries, foundAt: nil)
        let page = try #require(app.store.shopPage(for: folder.id))
        let summary = OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries))
        #expect(summary.timeline.count == 2)
        #expect(Set(summary.timeline.map(\.kind)) == [.event, .act])
        #expect(!summary.timeline.contains { [.stage, .item, .money, .expect, .returns, .invoice].contains($0.kind) })
        let stage = try #require(entries.first { $0.id == 5 })
        let expect = try #require(entries.first { $0.id == 6 })
        let returns = try #require(entries.first { $0.id == 7 })
        #expect(FolderWords.label(stage) == "Step")
        #expect(FolderWords.label(expect) == "Expected")
        #expect(FolderWords.label(returns) == "Return")
        #expect(FolderWords.value(stage) == "Packed")
        #expect(FolderWords.value(expect).contains("Mon 21") && !FolderWords.value(expect).contains("2026-12-21"))
        #expect(FolderWords.value(returns) == "30 days after delivery")
    }

    @Test func markReceivedClearsDidNotComeFromTheOrderPage() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let at = try localDate("2026-12-18T10:00")
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833", at: at, text: "Order VW-418833")
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: at),
            FolderEntry(id: 2, kind: .stage, value: "packed", quote: "Packed", mail: 1, at: at),
        ]
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Halden Arc 7700 16 GB", mails: [mail], entries: entries, foundAt: nil)
        let page = try #require(app.store.shopPage(for: folder.id))
        _ = try #require(app.shop.markMissing(folder))
        #expect(page.missingAt != nil && folder.entries.contains { ShopDesk.didNotCome($0) })
        let missing = page.missingAt
        let undo = try #require(app.shop.markReceived(folder))
        #expect(page.receivedAt != nil && page.missingAt == nil)
        #expect(!folder.entries.contains { ShopDesk.didNotCome($0) })
        undo()
        #expect(page.receivedAt == nil && page.missingAt == missing)
        #expect(folder.entries.contains { ShopDesk.didNotCome($0) })
    }

    @Test func orderCalendarMakesOneAllDayEventAcrossEveryExpectedDay() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let at = try localDate("2026-12-18T10:00")
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833", at: at, text: "Order VW-418833")
        let entries: [FolderEntry] = [
            FolderEntry(id: 1, kind: .number, label: "order", value: "VW-418833", quote: "VW-418833", mail: 1, at: at),
            FolderEntry(id: 2, kind: .stage, value: "packed", quote: "Packed", mail: 1, at: at),
            FolderEntry(id: 3, kind: .expect, value: "2026-12-21", due: "2026-12-23", quote: "Expected", mail: 1, at: at),
        ]
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Halden Arc 7700 16 GB", mails: [mail], entries: entries, foundAt: nil)
        let page = try #require(app.store.shopPage(for: folder.id))
        let summary = OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries))
        let stops = OrderCalendar.stops(summary)
        #expect(stops.count == 1)
        let event = try #require(TripEvents.call(stops)["events"]?.items?.first)
        #expect(event["title"]?.text == "Parcel from Voltwerk")
        #expect(event["start"]?.text == "2026-12-21")
        #expect(event["end"]?.text == "2026-12-23")
        let args = try #require(TripEvents.arguments(stops))
        let plan = try EventPlan(args)
        let planned = try #require(plan.events.first)
        #expect(planned.span.allDay && plan.when(planned).contains("all day"))
    }

    // MARK: Slice 2 vectors (orderReads, steps, words, track, carrier)

    private func localDate(_ iso: String) throws -> Date {
        let m = try #require(Moment(iso))
        return m.date(TimeZone(identifier: "UTC")!)
    }

    @Test func orderReadsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["orderReads"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let sender = c["sender"]?.text ?? ""
            let sentAt = try localDate(c["sentAt"]?.text ?? "")
            let text = c["text"]?.text ?? ""
            let answerJson = try #require(c["answer"])
            let answer = try #require(OrderRead.decode(answerJson.encoded))
            let result = OrderRead.accept(text: text, sender: sender, sentAt: sentAt, answer: answer)
            let expect = try #require(c["expect"])

            #expect(result.doubt == (expect["doubt"]?.text ?? ""), Comment(rawValue: "\(name): doubt"))
            #expect(Set(result.dropped) == Set(expect["dropped"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "\(name): dropped \(result.dropped)"))

            let expectedItems = expect["kept"]?.items ?? []
            #expect(result.kept.count == expectedItems.count, Comment(rawValue: "\(name): count \(result.kept.count) vs \(expectedItems.count)"))
            for exp in expectedItems {
                let kind = exp["kind"]?.text ?? ""
                let label = exp["label"]?.text ?? ""
                let value = exp["value"]?.text ?? ""
                let quote = exp["quote"]?.text
                let words = exp["words"]?.text
                let due = exp["due"]?.text
                let who = exp["who"]?.text
                let matched = result.kept.contains { e in
                    e.kind.rawValue == kind
                        && e.label == label
                        && e.value == value
                        && (quote == nil || e.quote == quote)
                        && (words == nil || e.words == words)
                        && (due == nil || e.due == due)
                        && (who == nil || (e.who ?? "") == who)
                }
                #expect(matched, Comment(rawValue: "\(name): missing \(kind)/\(label)/\(value) in \(result.kept)"))
            }
        }
    }

    @Test func theOrderGateMatchesSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["orderGate"]?["cases"]?.items)
        #expect(cases.count >= 8)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let expect = try #require(c["expect"])
            let text = c["text"]?.text ?? ""
            let v = ShopGate.view(subject: c["subject"]?.text ?? "", sender: c["sender"]?.text ?? "", name: c["senderName"]?.text ?? "", text: text)
            #expect(v.forwarded == (expect["forwarded"]?.flag ?? false), Comment(rawValue: "\(name): forwarded"))
            #expect(v.sender == (expect["sender"]?.text ?? ""), Comment(rawValue: "\(name): sender \(v.sender)"))
            #expect(v.seller == (expect["seller"]?.text ?? ""), Comment(rawValue: "\(name): seller \(v.seller)"))
            let answerJson = try #require(c["answer"])
            let answer = try #require(OrderRead.decode(answerJson.encoded))
            if let want = expect["shop"]?.text {
                let shop = ShopGate.seller(answer: answer.shop, view: v, text: text)
                #expect(shop == want, Comment(rawValue: "\(name): shop \(shop)"))
                #expect(ShopGate.shopDomain(view: v, shop: shop) == (expect["shopDomain"]?.text ?? ""), Comment(rawValue: "\(name): shopDomain"))
            }
            let got = OrderRead.accept(text: text, sender: v.sender, sentAt: Date(), answer: answer)
            if let want = expect["paidWith"]?.text {
                #expect(got.kept.first { $0.kind == .money && $0.label == "paid" }?.words == want, Comment(rawValue: "\(name): paidWith"))
            }
            #expect(got.rejected == (expect["rejected"]?.flag ?? false), Comment(rawValue: "\(name): rejected"))
            #expect(got.delivery == (expect["delivery"]?.flag ?? false), Comment(rawValue: "\(name): delivery"))
            if got.rejected { #expect(got.kept.isEmpty, Comment(rawValue: "\(name): keeps nothing")) }
        }
    }

    @Test func rowLineNeverShowsPayment() throws {
        let cases = try #require(try vectors("shopping")["orderRow"]?["cases"]?.items)
        #expect(cases.count == 4)
        for c in cases {
            let line = OrderSummary.rowLine(shop: c["shop"]?.text ?? "", step: c["step"]?.text ?? "", title: c["title"]?.text ?? "")
            #expect(line == (c["expect"]?["line"]?.text ?? ""), Comment(rawValue: "\(c["name"]?.text ?? ""): \(line)"))
        }
    }

    @Test func theShopOfAnOrderIsNeverThePersonsNameForIt() throws {
        let cases = try #require(try vectors("shopping")["orderName"]?["cases"]?.items)
        #expect(cases.count == 6)
        let at = try localDate("2026-12-15T10:00"), today = try #require(Day("2026-12-24"))
        for c in cases {
            let name = c["name"]?.text ?? "", item = c["item"]?.text ?? "", e = c["expect"], note = Comment(rawValue: name)
            let (app, _) = try makeApp()
            let shopping = app.shop.openOrCreateShopping()
            let entries: [FolderEntry] = [
                FolderEntry(id: 1, kind: .stage, value: "ordered", quote: "Ordered", mail: 0, at: at),
                FolderEntry(id: 2, kind: .item, words: item, quote: item, mail: 0, at: at),
                FolderEntry(id: 3, kind: .returns, label: "none", value: "0", quote: "cannot be returned", mail: 0, at: at),
            ]
            let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Any", shopDomain: "", orderNumber: "", firstItem: item, mails: [], entries: entries, foundAt: nil)
            folder.name = c["folder"]?.text ?? ""; folder.given = c["given"]?.text ?? ""
            let page = try #require(app.store.shopPage(for: folder.id))
            let s = OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries))
            #expect(s.named == e?["shop"]?.text, note)
            #expect(s.rowTitle == e?["title"]?.text, note)
            #expect(OrderSummary.rowLine(shop: s.named, step: s.rowStep, title: s.rowTitle) == e?["line"]?.text, note)
            let ret = ReturnDay.of(shop: s.named, returns: ReturnDay.Spec.from(s.returnsEntry), ordered: s.orderedDay, arrived: s.arrivedDay, region: "DE", today: today, keeping: false)
            #expect(ret.line == e?["returns"]?.text, note)
            #expect(ShopLook.piece(folder, page).shop == e?["shop"]?.text, "a new mail joins it by the app's name")
        }
    }

    @Test func mailsAboutOneOrderAreOneOrderAndAParcelOnlyJoins() throws {
        let cases = try #require(try vectors("shopping")["orderGroups"]?["cases"]?.items)
        #expect(cases.count >= 10)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let pieces = (c["pieces"]?.items ?? []).map { p in
                OrderGroup.Piece(id: p["id"]?.text ?? "", shop: p["shop"]?.text ?? "", number: p["number"]?.text ?? "", item: p["item"]?.text ?? "",
                                 day: p["day"]?.text ?? "", parcel: p["parcel"]?.text ?? "", delivery: p["delivery"]?.flag ?? false, doubt: p["doubt"]?.flag ?? false, received: p["received"]?.text ?? "")
            }
            let got = OrderGroup.group(pieces)
            let expect = try #require(c["expect"])
            let want = (expect["groups"]?.items ?? []).map { "\($0["ids"]?.items?.compactMap(\.text) ?? [])|\($0["number"]?.text ?? "")|\($0["doubt"]?.flag ?? false)" }
            #expect(got.groups.map { "\($0.ids)|\($0.number)|\($0.doubt)" } == want, Comment(rawValue: "\(name): groups \(got.groups)"))
            #expect(got.left == (expect["left"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "\(name): left \(got.left)"))
        }
    }

    @Test func theFoundOrdersCardCountsItsRowsAndTicksOnlyTheSureOnes() throws {
        let cases = try #require(try vectors("shopping")["findCard"]?["cases"]?.items)
        #expect(cases.count >= 3)
        for c in cases {
            let rows = (c["rows"]?.items ?? []).map { FindCard.Row(id: $0["id"]?.text ?? "", doubt: $0["doubt"]?.flag ?? false) }
            let name = c["name"]?.text ?? ""
            #expect(FindCard.heading(rows) == (c["expect"]?["heading"]?.text ?? ""), Comment(rawValue: name))
            #expect(FindCard.ticked(rows) == Set(c["expect"]?["ticked"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: name))
            #expect(FindCard.keepLabel(FindCard.ticked(rows).count) == (c["expect"]?["keep"]?.text ?? ""), Comment(rawValue: name))
        }
    }

    @Test func theFindCardNamesItsOneMailboxAndSeveralStartOff() {
        func box(_ id: Int, _ address: String, _ provider: String) -> Mailbox { var b = Mailbox(address, Provider(name: provider, imap: "i", smtp: "s")); b.id = id; return b }
        let example = box(1, "mara@example.test", "Example")
        let one = ShopFindCard(boxes: [example], working: [1], chosen: [], orders: 0)
        #expect(one.one?.id == 1 && one.ready && one.title == "Find your orders in Example?")
        let broken = ShopFindCard(boxes: [example], working: [], chosen: [], orders: 0)
        #expect(broken.one == nil && !broken.ready && broken.title == "Find your orders in your mail?")
        let several = [example, box(2, "mara@posteo.test", "Posteo"), box(3, "mara@outlook.test", "Outlook")]
        let off = ShopFindCard(boxes: several, working: [1, 2, 3], chosen: [], orders: 0)
        #expect(off.one == nil && !off.ready && off.title == "Find your orders in your mail?", "several mailboxes start off, so Find them waits")
        #expect(ShopFindCard(boxes: several, working: [1, 2, 3], chosen: [2], orders: 0).ready)
        #expect(!ShopFindCard(boxes: several, working: [1, 3], chosen: [2], orders: 0).ready, "only a mailbox that works can be looked in")
        #expect(ShopFindCard(boxes: several, working: [1, 2, 3], chosen: [2], orders: 1).title == "Find your other orders in your mail?")
    }

    @Test func orderReads2MatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["orderReads2"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let sender = c["sender"]?.text ?? ""
            let sentAt = try localDate(c["sentAt"]?.text ?? "")
            let text = c["text"]?.text ?? ""
            let answerJson = try #require(c["answer"])
            let answer = try #require(OrderRead.decode(answerJson.encoded))
            let carrierChecked = c["carrierChecked"]?.flag ?? false
            let result = OrderRead.accept(text: text, sender: sender, sentAt: sentAt, answer: answer, carrierChecked: carrierChecked)
            let expect = try #require(c["expect"])
            let expectedDoubt = expect["doubt"]?.text ?? ""
            let wantDoubt: FolderEntry.Doubt? = expectedDoubt.isEmpty ? nil : FolderEntry.Doubt(rawValue: expectedDoubt)

            #expect(result.doubt == expectedDoubt, Comment(rawValue: "\(name): doubt"))
            #expect(Set(result.dropped) == Set(expect["dropped"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "\(name): dropped \(result.dropped)"))

            let expectedItems = expect["kept"]?.items ?? []
            #expect(result.kept.count == expectedItems.count, Comment(rawValue: "\(name): count \(result.kept.count) vs \(expectedItems.count)"))
            for exp in expectedItems {
                let kind = exp["kind"]?.text ?? ""
                let label = exp["label"]?.text ?? ""
                let value = exp["value"]?.text ?? ""
                let quote = exp["quote"]?.text
                let words = exp["words"]?.text
                let due = exp["due"]?.text
                let who = exp["who"]?.text
                let matched = result.kept.contains { e in
                    e.kind.rawValue == kind
                        && e.label == label
                        && e.value == value
                        && (quote == nil || e.quote == quote)
                        && (words == nil || e.words == words)
                        && (due == nil || e.due == due)
                        && (who == nil || (e.who ?? "") == who)
                        && e.doubt == wantDoubt
                }
                #expect(matched, Comment(rawValue: "\(name): missing \(kind)/\(label)/\(value) in \(result.kept)"))
            }
        }
    }

    @Test func mailDraftsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["mailDrafts"]?["cases"]?.items)
        let utc = TimeZone(identifier: "UTC")!
        for c in cases {
            let name = c["name"]?.text ?? ""
            let kindText = c["kind"]?.text ?? "late"
            let kind = OrderMailDraft.Kind(rawValue: kindText) ?? .late
            let f = try #require(c["facts"])
            let expected: OrderWords.Expected? = {
                guard let from = f["expectedFrom"]?.text.flatMap(Day.init), let to = f["expectedTo"]?.text.flatMap(Day.init) else { return nil }
                return OrderWords.Expected(from: from, to: to, by: f["shop"]?.text ?? "")
            }()
            let order = OrderMailDraft.Order(
                shopName: f["shop"]?.text ?? "",
                number: f["orderNumber"]?.text ?? "",
                ordered: f["orderedDay"]?.text.flatMap(Day.init),
                expected: expected,
                carrier: f["carrier"]?.text ?? "",
                parcel: f["parcel"]?.text ?? "",
                delivered: f["deliveredDay"]?.text.flatMap(Day.init),
                replyTo: f["replyTo"]?.text ?? "",
                sender: f["sender"]?.text ?? ""
            )
            let got = OrderMailDraft.of(order, kind, zone: utc)
            let exp = try #require(c["expect"])
            let wantTo = exp["to"]?.text ?? ""
            let wantSubject = exp["subject"]?.text ?? ""
            let wantBody = exp["body"]?.text ?? ""
            let wantNote = exp["note"]?.text ?? ""
            #expect(got.address == wantTo, Comment(rawValue: "\(name): to '\(got.address)'"))
            #expect(got.subject == wantSubject, Comment(rawValue: "\(name): subject"))
            #expect(got.body == wantBody, Comment(rawValue: "\(name): body '\(got.body)'"))
            #expect(got.note == wantNote, Comment(rawValue: "\(name): note '\(got.note)'"))
        }
    }

    @Test func latesMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["lates"]?["cases"]?.items)
        let utc = TimeZone(identifier: "UTC")!
        for c in cases {
            let name = c["name"]?.text ?? ""
            let shop = c["shop"]?.text ?? ""
            let expected: OrderWords.Expected? = {
                guard let from = c["expectedFrom"]?.text.flatMap(Day.init), let to = c["expectedTo"]?.text.flatMap(Day.init) else { return nil }
                return OrderWords.Expected(from: from, to: to, by: shop)
            }()
            let stages: [OrderStep.Stage] = try (c["stages"]?.items ?? []).map { st in
                OrderStep.Stage(
                    step: st["step"]?.text ?? "",
                    at: try localDate(st["at"]?.text ?? ""),
                    from: st["from"]?.text ?? "shop",
                    words: st["words"]?.text ?? ""
                )
            }
            let receivedAt = try (c["receivedAt"]?.text).flatMap { $0.isEmpty ? nil : try localDate($0) }
            let lateAt = try (c["lateAt"]?.text).flatMap { $0.isEmpty ? nil : try localDate($0) }
            let today = try #require(c["today"]?.text.flatMap(Day.init))
            let got = OrderLate.of(shop: shop, expected: expected, stages: stages, receivedAt: receivedAt, lateAt: lateAt, today: today, zone: utc)
            let exp = try #require(c["expect"])
            let wantRow = exp["row"]?.flag ?? false
            #expect(got.isLate == wantRow, Comment(rawValue: "\(name): row '\(got.kind)'"))
            #expect((got.dueDay?.iso ?? "") == (exp["dueDay"]?.text ?? ""), Comment(rawValue: "\(name): dueDay '\(got.dueDay?.iso ?? "")'"))
            #expect(got.line == (exp["line"]?.text ?? ""), Comment(rawValue: "\(name): line '\(got.line)'"))
        }
    }

    @Test func receiptsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["receipts"]?["cases"]?.items)
        let utc = TimeZone(identifier: "UTC")!
        for c in cases {
            let name = c["name"]?.text ?? ""
            let text = c["text"]?.text ?? ""
            let answerJson = try #require(c["answer"])
            let answer = try #require(ReceiptRead.decode(answerJson.encoded))
            let got = ReceiptRead.accept(text: text, answer: answer, at: Date(timeIntervalSince1970: 0), zone: utc)
            let exp = try #require(c["expect"])
            #expect(got.shop == (exp["shop"]?.text ?? ""), Comment(rawValue: "\(name): shop '\(got.shop)'"))
            #expect(Set(got.dropped) == Set(exp["dropped"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "\(name): dropped \(got.dropped)"))
            let expected = exp["kept"]?.items ?? []
            #expect(got.entries.count == expected.count, Comment(rawValue: "\(name): count \(got.entries.count) vs \(expected.count)"))
            for expEntry in expected {
                let kind = expEntry["kind"]?.text ?? ""
                let label = expEntry["label"]?.text ?? ""
                let value = expEntry["value"]?.text ?? ""
                let words = expEntry["words"]?.text
                let quote = expEntry["quote"]?.text
                let matched = got.entries.contains { e in
                    e.kind.rawValue == kind && e.label == label && e.value == value
                        && (words == nil || e.words == words)
                        && (quote == nil || e.quote == quote)
                }
                #expect(matched, Comment(rawValue: "\(name): missing \(kind)/\(label)/\(value) in \(got.entries)"))
            }
        }
    }

    @Test func orderStepsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["steps"]?["cases"]?.items)
        let utc = TimeZone(identifier: "UTC")!
        for c in cases {
            let name = c["name"]?.text ?? ""
            let shop = c["shop"]?.text ?? ""
            let carrier = c["carrier"]?.text ?? ""
            let receivedAt = try (c["receivedAt"]?.text).map { try localDate($0) }
            let stages: [OrderStep.Stage] = try (c["stages"]?.items ?? []).map { s in
                OrderStep.Stage(
                    step: s["step"]?.text ?? "",
                    at: try localDate(s["at"]?.text ?? ""),
                    from: s["from"]?.text ?? "",
                    words: s["words"]?.text ?? "",
                    amount: s["amount"]?.text ?? ""
                )
            }
            let got = OrderStep.of(stages: stages, receivedAt: receivedAt, shop: shop, carrier: carrier, zone: utc)
            let exp = try #require(c["expect"])
            #expect(got.step == (exp["step"]?.text ?? ""), Comment(rawValue: "\(name): step"))
            #expect(got.label.replacingOccurrences(of: ShopMoney.nbsp, with: " ") == (exp["label"]?.text ?? ""), Comment(rawValue: "\(name): label \(got.label)"))
            if let w = exp["words"]?.text {
                #expect(got.words == w, Comment(rawValue: "\(name): words"))
            }
            if let line = exp["line"]?.text {
                #expect(got.line == line, Comment(rawValue: "\(name): line \(got.line)"))
            }
            if let furthest = exp["furthest"]?.text {
                #expect(got.furthest == furthest, Comment(rawValue: "\(name): furthest"))
            }
            let expReached = exp["reached"]?.items?.compactMap(\.text) ?? []
            #expect(got.reached == expReached, Comment(rawValue: "\(name): reached \(got.reached)"))
        }
    }

    @Test func orderStepStatesDistinguishReachedNoMailAndNotYet() {
        let delivered = OrderStep.stepStates(reached: ["ordered", "delivered"])
        #expect(delivered.map(\.key) == OrderStep.six)
        #expect(delivered.map(\.state) == [.reached, .noMail, .noMail, .noMail, .noMail, .reached])

        let packed = OrderStep.stepStates(reached: ["ordered", "packed"])
        #expect(packed.map(\.state) == [.reached, .noMail, .reached, .notYet, .notYet, .notYet])

        let ordered = OrderStep.stepStates(reached: ["ordered"])
        #expect(ordered.map(\.state) == [.reached, .notYet, .notYet, .notYet, .notYet, .notYet])

        let empty = OrderStep.stepStates(reached: [])
        #expect(empty.map(\.state) == [.notYet, .notYet, .notYet, .notYet, .notYet, .notYet])

        let onlyDelivered = OrderStep.stepStates(reached: ["delivered"])
        #expect(onlyDelivered.map(\.state) == [.noMail, .noMail, .noMail, .noMail, .noMail, .reached])
    }

    @Test func aParcelThatWaitsNamesNoMissingCarrierOrDay() throws {
        for c in try #require(try vectors("shopping")["missing"]?["cases"]?.items) {
            let here = c["here"]?.flag ?? false, name = Comment(rawValue: c["name"]?.text ?? "")
            #expect(OrderWords.noCarrier(c["shop"]?.text ?? "", here: here) == c["carrier"]?.text, name)
            #expect(OrderWords.noDay(here: here) == c["day"]?.text, name)
        }
    }

    @Test func orderWordsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["words"]?["cases"]?.items)
        let utc = TimeZone(identifier: "UTC")!
        for c in cases {
            let name = c["name"]?.text ?? ""
            let shop = c["shop"]?.text ?? ""
            let carrier = c["carrier"]?.text ?? ""
            let step = c["step"]?.text ?? ""
            let stageAt = try (c["stageAt"]?.text).map { try localDate($0) }
            let expected: OrderWords.Expected? = c["expected"].flatMap { ej in
                guard let from = ej["from"]?.text.flatMap(Day.init), let to = ej["to"]?.text.flatMap(Day.init) else { return nil }
                return OrderWords.Expected(from: from, to: to, by: ej["by"]?.text ?? shop)
            }
            let arrived = c["arrived"]?.text.flatMap(Day.init)
            let lastReturn = c["lastReturnDay"]?.text.flatMap(Day.init)
            let got = OrderWords.of(shop: shop, carrier: carrier, step: step, stageAt: stageAt, expected: expected, arrived: arrived, lastReturnDay: lastReturn, here: c["here"]?.flag ?? false, zone: utc)
            #expect(got == (c["expect"]?.text ?? ""), Comment(rawValue: "\(name): got '\(got)'"))
        }
    }

    @Test func orderWordsExpectedTextMatchesSingleAndSpan() throws {
        let mon = try #require(Day("2026-12-21"))
        let wed = try #require(Day("2026-12-23"))
        let thu = try #require(Day("2026-12-31"))
        let jan = try #require(Day("2027-01-04"))
        #expect(OrderWords.expectedText(.init(from: mon, to: mon, by: "Parcelway")) == "Parcelway expects it Mon 21 Dec")
        #expect(OrderWords.expectedText(.init(from: mon, to: wed, by: "Voltwerk")) == "Voltwerk expects delivery between Mon 21 and Wed 23 Dec")
        #expect(OrderWords.expectedText(.init(from: thu, to: jan, by: "Voltwerk")) == "Voltwerk expects delivery between Thu 31 Dec and Mon 4 Jan")
        #expect(OrderWords.expectedText(.init(from: mon, to: wed, by: ""), fallbackShop: "Voltwerk") == "Voltwerk expects delivery between Mon 21 and Wed 23 Dec")
    }

    @Test func shopMoneyUsesNoBreakSpaceForDisplay() throws {
        #expect(ShopMoney.euro(9000) == "90\u{00A0}€")
        #expect(ShopMoney.euro(8490) == "84.90\u{00A0}€")
        #expect(ShopMoney.display("554.90 EUR") == "554.90\u{00A0}€")
        #expect(ShopMoney.display("59.90 USD") == "59.90\u{00A0}USD")
        let refund = OrderStep.of(
            stages: [.init(step: "refunded", at: try localDate("2027-01-07T09:00"), from: "shop", words: "Refunded", amount: "554.90 EUR")],
            receivedAt: nil,
            shop: "Voltwerk",
            carrier: "",
            zone: TimeZone(identifier: "UTC")!
        )
        #expect(refund.label.contains("554.90\u{00A0}€"))
    }

    @Test func trackLinksMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["track"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let links = c["links"]?.items?.compactMap(\.text) ?? []
            let domains = c["senderDomains"]?.items?.compactMap(\.text) ?? []
            let carrier = c["carrier"]?.text ?? ""
            let parcel = c["parcel"]?.text ?? ""
            let order = c["order"]?.text ?? ""
            let got = TrackLink.of(links: links, senderDomains: domains, carrier: carrier, parcel: parcel, order: order)
            let exp = try #require(c["expect"])
            #expect(got.url == (exp["url"]?.text ?? ""), Comment(rawValue: "\(name): url \(got.url)"))
            #expect(got.source == (exp["source"]?.text ?? ""), Comment(rawValue: "\(name): source \(got.source)"))
        }
    }

    @Test func orderIdsMatchSharedVectors() throws {
        let cases = try #require(try vectors("shopping")["orderIds"]?["cases"]?.items)
        for c in cases {
            let value = c["value"]?.text ?? ""
            #expect(OrderRead.isId(value) == (c["expect"]?.flag ?? false), Comment(rawValue: value))
        }
    }

    @Test func carrierGuessMatchesSharedVectors() throws {
        let cases = try #require(try vectors("shopping")["carrierGuess"]?["cases"]?.items)
        for c in cases {
            let number = c["number"]?.text ?? ""
            #expect(Tracking.guess(number) == (c["expect"]?.text ?? ""), Comment(rawValue: number))
        }
    }

    @Test func pricesMatchSharedVectors() throws {
        let cases = try #require(try vectors("shopping")["prices"]?["cases"]?.items)
        for c in cases {
            let amount = c["amount"]?.text ?? ""
            #expect(ShopMoney.parseCents(amount) == c["expect"]?.count, Comment(rawValue: amount))
        }
    }

    @Test func moneyIsWrittenInThePhonesOwnWay() {
        func plain(_ s: String) -> String { s.replacingOccurrences(of: "\u{00A0}", with: " ").replacingOccurrences(of: "\u{202F}", with: " ") }
        let de = Locale(identifier: "de_DE"), us = Locale(identifier: "en_US")
        #expect(plain(ShopMoney.local("1.350,00 €", locale: de)) == "1.350 €")
        #expect(plain(ShopMoney.local("1.350 €", locale: de)) == "1.350 €")
        #expect(plain(ShopMoney.local("84,90 €", locale: de)) == "84,90 €")
        #expect(ShopMoney.local("1,350.00 EUR", locale: us) == "€1,350")
        #expect(ShopMoney.local("59.90 USD", locale: us) == "$59.90")
        #expect(ShopMoney.local("£12", locale: us) == "£12")
        #expect(ShopMoney.local(" free ", locale: us) == "free")
        #expect(plain(OrderSummary.itemLine(qty: "1", amount: "1.344,00 €", locale: de)) == "Quantity 1 · Price 1.344 €")
        #expect(OrderSummary.shopLine(named: "", domain: "") == "Not known")
        #expect(OrderSummary.shopLine(named: "Voltwerk", domain: "voltwerk.example").hasPrefix("Voltwerk, "))
    }

    @Test func theNextStepsFoldIntoOneLine() {
        let states = OrderStep.stepStates(reached: ["paid"])
        #expect(states.map(\.state) == [.noMail, .reached, .notYet, .notYet, .notYet, .notYet])
        #expect(OrderStep.next(states) == "packed, with the carrier, out for delivery, delivered")
        #expect(OrderStep.next(OrderStep.stepStates(reached: ["delivered"])) == "")
        for over in ["received", "cancelled", "return_sent", "refunded"] { #expect(OrderStep.next(states, now: over) == "", "\(over)") }
    }

    @Test func aPaymentReceiptReadsWithItsDeliveryAndNoOrderNumber() throws {
        let text = "You paid 1.350,00 € to Marktfeld.\nLumen Kettle K2, condition: new\nQuantity: 1\nAmount: 1.344,00 €\nDelivery: 6,00 €\n"
        let raw = #"{"kind":"payment","order":"Lumen Kettle K2","shop":"Marktfeld","paid_with":"Paywell","step":"paid","words":"You paid 1.350,00 € to Marktfeld.","items":[{"name":"Lumen Kettle K2","qty":1,"amount":"1.344,00 €"}],"delivery":"6,00 €","paid":{"amount":"1.350,00 €","method":""}}"#
        let answer = try #require(OrderRead.decode(raw))
        let at = try localDate("2026-12-20T18:40")
        let read = OrderRead.accept(text: text, sender: "service@paywell.example", sentAt: at, answer: answer)
        #expect(read.dropped == ["order"])
        #expect(!read.kept.contains { $0.kind == .number && $0.label == "order" })
        #expect(read.kept.contains { $0.kind == .money && $0.label == "delivery" && $0.value == "6,00 €" })
        #expect(read.kept.contains { $0.kind == .item && $0.label == "1" && $0.words == "Lumen Kettle K2" && $0.value == "1.344,00 €" })
        #expect(OrderRead.system.contains("never a product title or name"))
        #expect(!OrderRead.system.hasPrefix("You read one email about a shopping order"))
        #expect(OrderRead.system.contains("may not be an order"))

        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "service@paywell.example", name: "Paywell", subject: "Receipt for your payment", at: at, text: text)
        // An order page kept before this fix may hold the title as its number.
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Marktfeld", shopDomain: "", orderNumber: "Lumen Kettle K2", firstItem: "Lumen Kettle K2", mails: [mail], entries: read.kept, foundAt: nil)
        let page = try #require(app.store.shopPage(for: folder.id))
        let utc = TimeZone(identifier: "UTC")!
        let s = OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries, zone: utc), zone: utc)
        #expect(s.orderNumber.isEmpty && s.shopDomain.isEmpty && s.named == "Marktfeld")
        #expect(s.deliveryEntry?.value == "6,00 €" && s.paidEntry?.value == "1.350,00 €")
        #expect(s.sentences == "Paid on Sun 20 Dec. Waiting for Marktfeld to send it.")
        #expect(s.stageWriter == "Paywell" && s.reachedSources["paid"] == "Paywell's mail")
    }

    @Test func lookTermsAndWindowAreOneListForBothPhones() throws {
        let doc = try vectors("shopping")
        let terms = doc["lookTerms"]?["terms"]?.items?.compactMap(\.text) ?? []
        #expect(ShopLook.terms == terms)
        let iso = ISO8601DateFormatter()
        for c in doc["lookWindow"]?["cases"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let last = try #require(iso.date(from: c["last"]?.text ?? ""))
            let zone = try #require(TimeZone(identifier: c["zone"]?.text ?? ""))
            #expect(ShopLook.since(last: last, zone: zone) == (c["expect"]?.text ?? ""), Comment(rawValue: name))
        }
    }

    @Test func waitingRetriesHourDayThenStopsAndOrdersGivenFirst() throws {
        let doc = try vectors("shopping")
        let w = try #require(doc["waiting"])
        let iso = ISO8601DateFormatter()
        let now = try #require(iso.date(from: w["now"]?.text ?? ""))
        for c in w["afterNoUse"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let got = ShopWaitRules.afterNoUse(failures: c["failures"]?.count ?? 0, now: now)
            let e = try #require(c["expect"])
            #expect(got.failures == (e["failures"]?.count ?? 0), Comment(rawValue: name))
            if let after = e["afterSeconds"]?.double, let next = got.nextAt {
                #expect(next.timeIntervalSince(now) == after, Comment(rawValue: name))
            } else {
                #expect(got.nextAt == nil, Comment(rawValue: name))
            }
        }
        for c in w["due"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let next = (c["next"]?.text).flatMap { iso.date(from: $0) }
            let got = ShopWaitRules.due(failures: c["failures"]?.count ?? 0, nextAt: next, now: now)
            #expect(got == (c["expect"]?.flag ?? false), Comment(rawValue: name))
        }
        for c in w["order"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let raw = c["items"]?.items ?? []
            var ids: [String: UUID] = [:]
            let inputs: [ShopWaitRules.OrderInput] = raw.map { o in
                let label = o["id"]?.text ?? ""
                let id = ids[label] ?? {
                    let made = UUID()
                    ids[label] = made
                    return made
                }()
                let since = iso.date(from: o["since"]?.text ?? "") ?? now
                return ShopWaitRules.OrderInput(kind: o["kind"]?.text ?? "", since: since, id: id)
            }
            let order = ShopWaitRules.ordered(inputs)
            let labelOf = Dictionary(uniqueKeysWithValues: ids.map { ($0.value, $0.key) })
            let labels = order.compactMap { labelOf[$0] }
            #expect(labels == (c["expect"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: name))
        }
    }

    @Test func theSameReceiptFileTwiceIsOneWaitingReceipt() async throws {
        let (app, _) = try makeApp()
        let png = try #require(Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="))
        let first = try await app.shop.addReceipt([png], how: .shared, name: "receipt.png")
        #expect(!first.existed && first.folder.state == .kept)
        #expect(app.store.allShopWaiting.count == 1)
        #expect(app.store.shopWaiting(for: first.folder.id)?.failures == 0)
        let second = try await app.shop.addReceipt([png], how: .shared, name: "receipt.png")
        #expect(second.existed && second.folder.id == first.folder.id)
        let shopping = app.shop.openOrCreateShopping()
        #expect(app.store.orderPages(parent: shopping.id).count == 1)
        #expect(app.store.allShopWaiting.count == 1)
        #expect(first.undo != nil)
    }

    @Test func aWaitingReceiptRowSaysWaitsToBeRead() async throws {
        let (app, _) = try makeApp()
        let png = try #require(Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="))
        let kept = try await app.shop.addReceipt([png], how: .shared, name: "receipt.png")
        let page = try #require(app.store.shopPage(for: kept.folder.id))
        let summary = OrderSummary.build(folder: kept.folder, page: page, state: FolderState(kept.folder.mails, kept.folder.entries, zone: .current), zone: .current, waiting: true)
        let paper = try #require(kept.folder.mails.first { $0.isPaper })
        #expect(summary.waiting)
        #expect(summary.rowStep == "Waits to be read")
        #expect(summary.rowTitle == OrderSummary.receiptTitle(at: paper.at))
    }

    @Test func takingOutAWaitingReceiptRemovesItsEntryAndUndoRestoresIt() async throws {
        let (app, _) = try makeApp()
        let png = try #require(Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="))
        let kept = try await app.shop.addReceipt([png], how: .shared, name: "receipt.png")
        let undo = try #require(app.shop.takeOutWaiting(kept.folder))
        #expect(kept.folder.state == .removed)
        #expect(app.store.shopWaiting(for: kept.folder.id) == nil)
        undo()
        #expect(kept.folder.state == .kept)
        #expect(app.store.shopWaiting(for: kept.folder.id) != nil)
    }

    @Test func aWaitingRoundDoesNotCountTheServerBeingAwayAndKeepsABadItemAtOneHour() async throws {
        let (app, _) = try makeApp()
        let f = Folder(name: "Receipt", at: .now)
        f.state = .kept
        app.store.context.insert(f)
        let item = ShopWaitItem(kind: "receipt", folderId: f.id, key: "k", since: .now, failures: 0, nextAt: .now)
        app.store.context.insert(item)
        try app.store.context.save()
        let wait = ShopWait(app)
        wait.reachable = { false }
        await wait.runDue(now: .now.addingTimeInterval(1))
        #expect(item.failures == 0 && item.nextAt != nil, "server away counts no failure")
        let t0 = Date.now
        wait.reachable = { true }
        wait.read = { _ in .noUse }
        await wait.runDue(now: t0.addingTimeInterval(2))
        #expect(item.failures == 1)
        #expect(item.nextAt.map { abs($0.timeIntervalSince(t0.addingTimeInterval(2)) - 3_600) < 2 } == true)
    }

    @Test func anInvoiceDoesNotMarkTheOrderReceived() {
        let text = "Kornhaus GmbH\nInvoice\n18 December 2026\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n"
        let answer = ReceiptRead.Answer(shop: "Kornhaus", day: "2026-12-18",
            items: [.init(name: "Desk lamp", qty: 1, amount: "24.90 EUR")], total: "24.90 EUR", method: "")
        let got = ReceiptRead.accept(text: text, answer: answer)
        #expect(!got.entries.contains { $0.kind == .stage && $0.value == "received" }, "an invoice is no receipt yet")
    }

    @Test func aParcelNumberAddedByHandTracksOnTheCarriersPage() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let at = try localDate("2026-12-20T18:40")
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "service@paywell.example", name: "Paywell", subject: "Receipt", at: at, text: "You paid 1.350,00 € to Marktfeld.")
        let folder = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Marktfeld", shopDomain: "", orderNumber: "", firstItem: "Lumen Kettle K2", mails: [mail],
                                                entries: [FolderEntry(id: 1, kind: .stage, value: "paid", quote: "You paid 1.350,00 € to Marktfeld.", mail: 1, at: at)], foundAt: nil)
        let page = try #require(app.store.shopPage(for: folder.id))
        func summary() -> OrderSummary { OrderSummary.build(folder: folder, page: page, state: FolderState(folder.mails, folder.entries)) }
        #expect(summary().parcels.isEmpty && summary().handTracking == nil)

        app.shop.setTracking(folder, number: " 1Z999AA10123456784 ", carrier: "UPS")
        #expect(summary().parcels.first?.track == TrackLink.Result(url: "https://www.ups.com/track?tracknum=1Z999AA10123456784", source: "table"))
        #expect(summary().handTracking?.value == "1Z999AA10123456784" && summary().carrier == "UPS")

        // A link the person pasted counts only on the carrier's own site with the number in it.
        let own = "https://www.dhl.de/en/privatkunden/pakete-empfangen/verfolgen.html?piececode=00340434161234567890"
        app.shop.setTracking(folder, number: "00340434161234567890", carrier: "DHL", link: own)
        #expect(folder.entries.filter { $0.kind == .number && $0.label == "tracking" }.count == 1)
        #expect(summary().parcels.first?.track == TrackLink.Result(url: own, source: "mail"))
        let other = app.shop.setTracking(folder, number: "00340434161234567890", carrier: "DHL", link: "https://parcel-tracker.example/00340434161234567890")
        #expect(other.words.isEmpty)
        #expect(summary().parcels.first?.track.source == "table")

        #expect(app.shop.removeTracking(folder))
        #expect(summary().parcels.isEmpty && !app.shop.removeTracking(folder))
    }

    @Test func aChatTurnSetsTheParcelNumberOfAKeptOrder() async throws {
        let args = #"{"action":"track","order":"Lumen Kettle","parcel":"00340434161234567890","carrier":"DHL"}"#
        let s = try StandIn(.call(ShopTool.name, args), .words("It is on the order now."))
        let (a, c) = try saved(s)
        let shopping = a.shop.openOrCreateShopping()
        var mail = FolderMail(id: 1, box: 1, uid: 1, sender: "service@paywell.example", name: "Paywell", subject: "Receipt", at: .now, text: "You paid 1.350,00 € to Marktfeld.")
        mail.read = true
        mail.readAt = .now
        let folder = a.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Marktfeld", shopDomain: "", orderNumber: "", firstItem: "Lumen Kettle K2", mails: [mail], entries: [], foundAt: nil)
        _ = a.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Halden Arc 7700 16 GB", mails: [], entries: [], foundAt: nil)
        c.submit("Can you add the parcel number 00340434161234567890 with DHL to my kettle order?"); await c.wait()
        let e = try #require(ShopTracking.given(folder.entries), Comment(rawValue: "\(s.chats.count) requests, tool: \(String(s.chats.last?.body.components(separatedBy: #""role":"tool""#).last?.prefix(700) ?? ""))"))
        #expect(e.value == "00340434161234567890" && e.who == "DHL")
        #expect(s.chats.count == 2)
        #expect(s.chats[1].body.contains("Parcel 00340434161234567890 with DHL is now on the order Marktfeld: Lumen Kettle K2. The order page shows Track the parcel."))
    }

    @Test func aRequestToTheAssistantIsNoFactOfTheMatter() async {
        let asked = FolderEntry(kind: .event, words: "Add the tracking number", quote: "Can you update my shopping folder with the tracking number?", mail: 1, at: .now)
        let told = FolderEntry(kind: .event, words: "Parcel handed to the courier", quote: "The seller handed it to the courier today.", mail: 1, at: .now)
        let kept = await FolderRead.unasked([asked, told]) { $0.hasPrefix("Can you") }
        #expect(kept.map(\.quote) == [told.quote])
        #expect(await FolderRead.unasked([asked]) { _ in nil }.count == 1, "no answer of the decision model drops nothing")
    }

    @Test func theShopToolSetsNothingItCannotFind() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        _ = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Marktfeld", shopDomain: "", orderNumber: "", firstItem: "Lumen Kettle K2", mails: [], entries: [], foundAt: nil)
        _ = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Marktfeld", shopDomain: "", orderNumber: "", firstItem: "Lumen Kettle K3", mails: [], entries: [], foundAt: nil)
        let orders = app.store.orderPages()
        #expect(ShopTracking.find("kettle", in: orders).count == 2)
        #expect(ShopTracking.find("Kettle K3", in: orders).map(\.shown) == ["Marktfeld: Lumen Kettle K3"])
        #expect(ShopTracking.find("bicycle", in: orders).isEmpty)
        #expect(ShopTracking.carrier(named: "", number: "1Z 999 AA1 01 2345 6784") == "UPS")
        #expect(ShopTracking.carrier(named: "dhl", number: "") == "DHL")
        #expect(ShopTracking.carrier(named: "Rocket Mail", number: "PW 0148 2271 9935") == "")
    }

    @Test func carrierFitMatchesSharedVectors() throws {
        let doc = try vectors("shopping")
        let orders: [OrderFit.Order] = (doc["carrier"]?["orders"]?.items ?? []).map { o in
            OrderFit.Order(
                id: o["id"]?.text ?? "",
                parcel: o["parcel"]?.text ?? "",
                carrierDomains: o["carrierDomains"]?.items?.compactMap(\.text) ?? []
            )
        }
        for c in doc["carrier"]?["cases"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let sender = c["sender"]?.text ?? ""
            let text = c["text"]?.text ?? ""
            let got = OrderFit.carrier(sender: sender, text: text, orders: orders)
            #expect(got == (c["expect"]?.text ?? ""), Comment(rawValue: "\(name): got '\(got)'"))
        }
    }

    // MARK: Slice 3 (ShopLook routing & ShopOrderOffers)

    @Test func shopLookRoutesKnownCarrierAndNewOrders() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-18T12:00")

        var existingMail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833", at: now, text: "Order VW-418833\nParcel PW 0148 2271 9935\nhttps://parcelway.example/track?parcel=PW014822719935")
        existingMail.place = .inside
        existingMail.number = "VW-418833"
        let trackingEntry = FolderEntry(id: 1, kind: .number, label: "tracking", value: "PW 0148 2271 9935", quote: "PW 0148 2271 9935", mail: 1, at: now, who: "Parcelway")
        let orderFolder = app.shop.createOrderFolder(
            shoppingId: shopping.id,
            shopName: "Voltwerk",
            shopDomain: "voltwerk.example",
            orderNumber: "VW-418833",
            firstItem: "Halden Arc 7700 16 GB",
            mails: [existingMail],
            entries: [trackingEntry],
            foundAt: nil
        )
        let existing = app.store.orderPages(parent: shopping.id)

        // 1. Known order number routes to existing order folder.
        let updateMail = FolderMail(id: 2, box: 1, uid: 2, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Packed VW-418833", at: now, text: "Order VW-418833\nStatus: Packed and ready for dispatch")
        let updateAns = OrderRead.Answer(kind: "dispatch", order: "VW-418833", shop: "Voltwerk", step: "packed", words: "Packed and ready for dispatch")
        let updateAcc = OrderRead.accept(text: updateMail.text, sender: updateMail.sender, sentAt: now, answer: updateAns, mailId: 2)
        #expect(ShopLook.route(mail: updateMail, accepted: updateAcc, answer: updateAns, existing: existing) == .existing(orderFolder.id))

        // 2. Carrier mail joins by parcel number.
        let carrierMail = FolderMail(id: 3, box: 1, uid: 3, sender: "news@parcelway.example", name: "Parcelway", subject: "On the way", at: now, text: "Your parcel PW 0148 2271 9935 is on its way.")
        let carrierAns = OrderRead.Answer(kind: "carrier", step: "carrier", words: "Your parcel PW 0148 2271 9935 is on its way.", carrier: "Parcelway", parcel: "PW 0148 2271 9935")
        let carrierAcc = OrderRead.accept(text: carrierMail.text, sender: carrierMail.sender, sentAt: now, answer: carrierAns, mailId: 3)
        #expect(ShopLook.route(mail: carrierMail, accepted: carrierAcc, answer: carrierAns, existing: existing) == .carrier(orderFolder.id))

        // 3. New order number makes a new order route.
        let newMail = FolderMail(id: 4, box: 1, uid: 4, sender: "orders@fjellbrook.example", name: "Fjellbrook", subject: "Order FB-20931", at: now, text: "Order FB-20931\nMerino socks, 1 x 59.90 EUR")
        let newAns = OrderRead.Answer(kind: "order", order: "FB-20931", shop: "Fjellbrook", step: "ordered", words: "Order FB-20931", items: [.init(name: "Merino socks", qty: 1, amount: "59.90 EUR")])
        let newAcc = OrderRead.accept(text: newMail.text, sender: newMail.sender, sentAt: now, answer: newAns, mailId: 4)
        #expect(ShopLook.route(mail: newMail, accepted: newAcc, answer: newAns, existing: existing) == .newOrder(shopName: "Fjellbrook", shopDomain: "fjellbrook.example", number: "FB-20931", firstItem: "Merino socks"))
    }

    @Test func keptUpdatesOfOneOrderMergeWhenTheFolderIsRead() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-18T12:00")
        func mail(_ uid: Int, _ subject: String, _ days: Double) -> FolderMail {
            var m = FolderMail(id: 1, box: 1, uid: uid, sender: "orders@kornhaus.example", name: "Kornhaus", subject: subject, at: now.addingTimeInterval(-86_400 * days), text: "Espresso beans 1 kg, 1 x 18.90 EUR")
            m.place = .inside
            return m
        }
        for (uid, subject, days) in [(1, "Payment received", 3.0), (2, "Payment received", 3.0), (3, "Payment received", 2.0)] {
            let entry = FolderEntry(id: 1, kind: .stage, value: "paid", quote: "Payment received", mail: 1, at: now)
            app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Kornhaus", shopDomain: "kornhaus.example", orderNumber: "", firstItem: "Espresso beans 1 kg", mails: [mail(uid, subject, days)], entries: [entry], foundAt: nil)
        }
        app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Voltwerk", shopDomain: "voltwerk.example", orderNumber: "VW-418833", firstItem: "Halden Arc 7700 16 GB", mails: [mail(9, "Order VW-418833", 1)], entries: [], foundAt: nil)
        #expect(app.store.orderPages(parent: shopping.id).count == 4)
        app.shop.mergeSameOrders()
        let left = app.store.orderPages(parent: shopping.id)
        #expect(left.count == 2)
        let kornhaus = try #require(left.first { $0.0.shown.hasPrefix("Kornhaus") }?.0)
        #expect(kornhaus.mails.count == 3)
        #expect(kornhaus.entries.filter { $0.kind == .stage }.count == 3)
        #expect(Set(kornhaus.entries.map(\.mail)).isSubset(of: Set(kornhaus.mails.map(\.id))))
    }

    @Test func aPaymentReceiptWithoutTheNumberJoinsItsKeptOrder() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-18T12:00")
        var first = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@fjellbrook.example", name: "Fjellbrook", subject: "Order FB-20931", at: now.addingTimeInterval(-86_400), text: "Order FB-20931\nMerino socks, 3 pairs, 1 x 59.90 EUR")
        first.place = .inside
        let order = app.shop.createOrderFolder(shoppingId: shopping.id, shopName: "Fjellbrook", shopDomain: "fjellbrook.example", orderNumber: "FB-20931", firstItem: "Merino socks, 3 pairs", mails: [first], entries: [], foundAt: nil)
        let receipt = FolderMail(id: 2, box: 1, uid: 2, sender: "service@pay-beispiel.example", name: "service@pay-beispiel.example", subject: "Receipt", at: now, text: "You paid 59.90 EUR to Fjellbrook.\nMerino socks, 3 pairs, 1 x 59.90 EUR")
        let ans = OrderRead.Answer(kind: "payment", shop: "Fjellbrook", step: "paid", words: "You paid 59.90 EUR to Fjellbrook.", items: [.init(name: "Merino socks, 3 pairs", qty: 1, amount: "59.90 EUR")])
        let acc = OrderRead.accept(text: receipt.text, sender: receipt.sender, sentAt: now, answer: ans, mailId: 2)
        #expect(ShopLook.route(mail: receipt, accepted: acc, answer: ans, existing: app.store.orderPages(parent: shopping.id)) == .existing(order.id))
    }

    @Test func chatOrderOfferKeepsAndDismissesPerChat() throws {
        let (app, _) = try makeApp()
        let chatId = UUID()
        let answerId = UUID()
        let now = try localDate("2026-12-18T12:00")
        let mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-418833", at: now, text: "Order VW-418833\nHalden Arc 7700 16 GB, 1 x 549.00 EUR")
        let ans = OrderRead.Answer(kind: "order", order: "VW-418833", shop: "Voltwerk", step: "ordered", words: "Order VW-418833", items: [.init(name: "Halden Arc 7700 16 GB", qty: 1, amount: "549.00 EUR")])
        let acc = OrderRead.accept(text: mail.text, sender: mail.sender, sentAt: now, answer: ans, mailId: 1)

        app.shop.chatOffers.put(
            chatId: chatId,
            answerId: answerId,
            shopName: "Voltwerk",
            shopDomain: "voltwerk.example",
            orderNumber: "VW-418833",
            firstItem: "Halden Arc 7700 16 GB",
            mails: [mail],
            entries: acc.kept,
            existingFolderId: nil
        )
        let shown = try #require(app.shop.chatOffers.offer(for: chatId, answerId: answerId))
        #expect(shown.existingFolderId == nil)
        #expect(shown.keptFolderId == nil)

        // Keeping starts Your shopping and creates the order folder.
        let undo = app.shop.keepChatOffer(chatId: chatId)
        #expect(app.store.shoppingFolder() != nil)
        let afterKeep = try #require(app.shop.chatOffers.offer(for: chatId, answerId: answerId))
        let createdId = try #require(afterKeep.keptFolderId)
        #expect(app.store.folder(createdId)?.state == .kept)

        // Undo removes the order folder.
        undo()
        #expect(app.store.folder(createdId)?.state == .removed)

        // Dismiss hides the line for this chat.
        app.shop.chatOffers.dismiss(chatId: chatId)
        #expect(app.shop.chatOffers.offer(for: chatId, answerId: answerId) == nil)
    }

    // MARK: Slice 4 vectors (returns)

    @Test func returnDaysMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["returns"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let shop = c["shop"]?.text ?? ""
            let returns: ReturnDay.Spec? = c["returns"].flatMap { rj in
                guard rj.fields != nil else { return nil }
                return ReturnDay.Spec(
                    days: rj["days"]?.count ?? 0,
                    from: rj["from"]?.text ?? "",
                    none: rj["none"]?.flag ?? false
                )
            }
            let ordered = c["ordered"]?.text.flatMap(Day.init)
            let arrived = c["arrived"]?.text.flatMap(Day.init)
            let region = c["region"]?.text ?? ""
            let today = try #require(c["today"]?.text.flatMap(Day.init))
            let keeping = c["keeping"]?.flag ?? false

            let got = ReturnDay.of(shop: shop, returns: returns, ordered: ordered, arrived: arrived, region: region, today: today, keeping: keeping)
            let exp = try #require(c["expect"])
            #expect((got.lastDay?.iso ?? "") == (exp["lastDay"]?.text ?? ""), Comment(rawValue: "\(name): lastDay"))
            #expect(got.source == (exp["source"]?.text ?? ""), Comment(rawValue: "\(name): source"))
            #expect(got.line == (exp["line"]?.text ?? ""), Comment(rawValue: "\(name): line '\(got.line)'"))
            #expect(got.row == (exp["row"]?.flag ?? false), Comment(rawValue: "\(name): row"))
        }
    }

    // MARK: Slice 5 vectors (robots, offers) & URLProtocol stub tests

    @Test func robotsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["robots"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let status = c["status"]?.count ?? 0
            let body = c["body"]?.text ?? ""
            let path = c["path"]?.text ?? "/"
            let got = Robots.allows(body: body, status: status, path: path)
            #expect(got.rawValue == (c["expect"]?.text ?? ""), Comment(rawValue: "\(name): got \(got.rawValue)"))
        }
    }

    @Test func offersMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["offers"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let pageUrl = c["pageUrl"]?.text ?? ""
            let html = c["html"]?.text ?? ""
            let got = PriceRead.of(html: html, pageUrl: pageUrl)
            let exp = c["expect"]
            if exp == nil || exp?.fields == nil {
                #expect(got == nil, Comment(rawValue: "\(name): expected nil, got \(String(describing: got))"))
            } else {
                let offer = try #require(got, Comment(rawValue: "\(name): expected offer"))
                #expect(offer.cents == (exp?["cents"]?.count ?? -1), Comment(rawValue: "\(name): cents"))
                #expect(offer.currency == (exp?["currency"]?.text ?? ""), Comment(rawValue: "\(name): currency"))
                #expect(offer.deliveryCents == (exp?["deliveryCents"]?.count ?? -1), Comment(rawValue: "\(name): deliveryCents"))
                #expect(offer.listCents == (exp?["listCents"]?.count ?? -1), Comment(rawValue: "\(name): listCents"))
                #expect(offer.gone == (exp?["gone"]?.flag ?? false), Comment(rawValue: "\(name): gone"))
                if let to = exp?["shipsTo"]?.items { #expect(offer.shipsTo == to.compactMap(\.text), Comment(rawValue: "\(name): shipsTo")) }
                if let a = exp?["availability"]?.text { #expect(offer.availability == a, Comment(rawValue: "\(name): availability")) }
                if let u = exp?["used"]?.flag { #expect(offer.used == u, Comment(rawValue: "\(name): used")) }
                if let f = exp?["facts"]?.items { #expect(offer.facts == f.compactMap(\.text), Comment(rawValue: "\(name): facts")) }
            }
        }
    }

    @Test func aNameFindsShopsForThePersonsCountry() async throws {
        let doc = try vectors("shop-finds")
        for q in doc["queries"]?.items ?? [] { #expect(ShopNameSearch.shopQuery(q["name"]?.text ?? "", q["language"]?.text ?? "") == q["expect"]?.text) }
        for c in try #require(doc["cases"]?.items) {
            let name = c["name"]?.text ?? ""
            let got = await ShopNameSearch.find(name: c["product"]?.text ?? "", language: c["language"]?.text ?? "", home: .of(c["country"]?.text ?? ""), search: { q in
                guard let l = c["lists"]?[q] else { throw SearchRefused() }
                return WebFound(hits: (l["links"]?.items ?? []).compactMap(\.text).map { WebHit(title: "", url: $0, snippet: "") }, wikipedia: l["wikipedia"]?.flag ?? false)
            }, read: { u in
                guard let html = c["pages"]?[u]?.text, let url = URL(string: u) else { return .failure(.failed) }
                return await ShopCheck.priced(html, url: url, host: url.host ?? "", drawn: false, read: nil) ?? .failure(.noPrice)
            }, score: { c["scores"]?[$0]?.double }, wants: {
                // Null: nobody could read the words. Without the field they name nothing.
                guard let w = c["wants"] else { return Wants() }
                return w.fields == nil ? nil : Wants.accept(c["product"]?.text ?? "", w)
            }, look: { p in c["looks"]?[p.url].map { PageKind(many: $0["many"]?.double, used: $0["used"]?.double, privately: $0["private"]?.double) } })
            let kind = switch got { case .found: "found"; case .nothing: "nothing"; case .refused: "refused" }
            #expect(kind == c["expect"]?["kind"]?.text, Comment(rawValue: name))
            var draft: ShopNameSearch.Draft?
            if case .found(let d) = got { draft = d }
            #expect((draft?.picks ?? []).map(\.host) == c["expect"]?["picks"]?.items?.compactMap(\.text), Comment(rawValue: "\(name): picks"))
            #expect((draft?.doubts ?? []).map(\.host) == c["expect"]?["doubts"]?.items?.compactMap(\.text), Comment(rawValue: "\(name): doubts"))
            for f in c["expect"]?["currencies"]?.fields ?? [] { #expect(draft?.all.first { $0.host == f.key }?.offer.currency == f.value.text, Comment(rawValue: "\(name): currency of \(f.key)")) }
            for f in c["expect"]?["notes"]?.fields ?? [] { #expect(draft?.all.first { $0.host == f.key }?.note == f.value.text, Comment(rawValue: "\(name): note of \(f.key)")) }
        }
    }

    @Test func aRowSaysWhatThePageDidNotState() throws {
        for c in try #require(vectors("shop-fit")["notes"]?.items) {
            let got = Wants.accept(c["words"]?.text ?? "", try #require(c["answer"])).note(title: c["title"]?.text ?? "", url: c["url"]?.text ?? "", facts: c["facts"]?.items?.compactMap(\.text) ?? [], pieces: c["pieces"]?.count ?? 0)
            #expect(got == c["expect"]?.text, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func aUsedOneCountsOnlyWhereItIsWanted() throws {
        for c in try #require(vectors("shop-fit")["used"]?.items) {
            #expect(ShopCheck.takes(c["takes"]?.count ?? 0, used: c["used"]?.flag == true) == (c["expect"]?.flag == true ? c["then"]?.count : nil), Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    /// The plain check and the visit in the browser give no price for a day on which the page sells a used one. A page from before learns it.
    @Test func aUsedOneIsNoPriceOfANewOne() async throws {
        let (app, defaults) = try makeApp()
        let shopping = app.shop.openOrCreateShopping(), utc = TimeZone(identifier: "UTC")!
        func page(_ price: String, _ condition: String) -> String { #"<script type="application/ld+json">{"@type":"Product","name":"T3","offers":{"@type":"Offer","price":"\#(price)","priceCurrency":"EUR","itemCondition":"https://schema.org/\#(condition)"}}</script>"# }
        for (takes, prices, fault, then) in [(0, 1, "used", 0), (1, 2, "", 1), (-1, 2, "", 1)] {
            for visit in [false, true] {
                let watch = ShopWatch(folderId: shopping.id, url: "https://a\(takes + 1).example/p", host: "a\(takes + 1).example", title: "T3", takesUsed: takes)
                watch.prices = [ShopPrice(id: 1, at: .now.addingTimeInterval(-86_400), cents: 10000, deliveryCents: -1, listCents: -1, currency: "EUR", source: "page")]
                app.store.context.insert(watch)
                let html = page("80", "UsedCondition"), checker = ShopCheck(session: makeStubSession { req in (200, ["Content-Type": "text/html"], Data((req.url?.path == "/robots.txt" ? "" : html).utf8)) }, defaults: defaults)
                let got = visit ? await checker.visit(watch, read: nil, draw: { _ in html }) : await checker.check(watch, zone: utc)
                #expect(got == (prices == 2) && watch.prices.count == prices && watch.fault == fault && watch.takesUsed == then, "\(takes) \(visit)")
            }
        }
    }

    @Test func aSumKeepsItsCurrency() throws {
        for c in try #require(vectors("shop-fit")["sums"]?.items) {
            let cents = c["cents"]?.count ?? -1
            #expect(ShopMoney.sum(c["text"]?.text ?? "", home: c["home"]?.text ?? "") == (cents < 0 ? nil : ShopMoney.Sum(cents: cents, currency: c["currency"]?.text ?? "")), Comment(rawValue: c["text"]?.text ?? ""))
        }
    }

    @Test func aPageTurnedAwayIsReadInTheBrowserAndOnlyWhileOpen() async throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        app.shop.checker = ShopCheck(session: makeStubSession { _ in (403, [:], Data()) }, defaults: app.defaults)
        let html = #"<script type="application/ld+json">{"@type":"Product","name":"Tern","offers":{"@type":"Offer","price":"50.00","priceCurrency":"EUR"}}</script>"#
        var drawn = 0
        app.shop.draw = { _ in drawn += 1; return html }
        guard case .success(let d) = await app.shop.readPage("https://bytehaus.example/p/tern") else { Issue.record("not read"); return }
        #expect(d.source == "browser")
        let watch = ShopWatch(folderId: shopping.id, url: d.url, host: d.host, title: "Tern", currency: "EUR", markCents: -1)
        watch.prices = [ShopPrice(id: 1, at: .now, cents: 5000, deliveryCents: -1, listCents: -1, currency: "EUR", source: "browser", stated30Cents: -1)]
        app.store.context.insert(watch)
        await app.shop.checkWatches([watch])
        #expect(drawn == 1, "the background never draws a page")
        await app.shop.checkWatches([watch], open: true)
        #expect(drawn == 2 && watch.prices.count == 2)
        app.shop.draw = { _ in #"<script type="application/ld+json">{"@type":"Product","offers":{"price":"50","availability":"https://schema.org/SoldOut"}}</script>"# }
        await app.shop.checkWatches([watch], open: true)
        #expect(watch.fault == "gone" && WatchFaults.page(watch).hasPrefix("No longer listed"))
    }

    private func makeStubSession(_ handler: @escaping @Sendable (URLRequest) -> (Int, [String: String], Data)) -> URLSession {
        ShopURLStub.handler = handler
        let cfg = URLSessionConfiguration.ephemeral
        cfg.protocolClasses = [ShopURLStub.self]
        return URLSession(configuration: cfg)
    }

    @Test func checkSendsIfNoneMatchAndHandles304WithoutReadingBody() async throws {
        let (app, defaults) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let watch = ShopWatch(
            folderId: shopping.id,
            url: "https://bytehaus.example/p/tern-nv2-2tb",
            host: "bytehaus.example",
            title: "Tern NV2 2 TB",
            currency: "EUR",
            markCents: 9000
        )
        app.store.context.insert(watch)
        try app.store.context.save()

        let box = ShopStubLog()
        let html = #"<script type="application/ld+json">{"@type":"Product","name":"Tern NV2 2 TB","offers":{"@type":"Offer","price":"104.90","priceCurrency":"EUR","shippingDetails":{"shippingRate":{"value":"4.90","currency":"EUR"}}}}</script>"#
        let session1 = makeStubSession { req in
            box.record(req)
            if req.url?.path == "/robots.txt" {
                return (200, ["Content-Type": "text/plain"], Data("User-agent: *\nDisallow:\n".utf8))
            }
            return (200, ["Content-Type": "text/html", "ETag": "\"v1\"", "Last-Modified": "Fri, 18 Dec 2026 07:00:00 GMT"], Data(html.utf8))
        }
        let checker = ShopCheck(session: session1, defaults: defaults)
        let now1 = try localDate("2026-12-18T07:15")
        await checker.check(watch, now: now1, zone: TimeZone(identifier: "UTC")!)
        #expect(watch.prices.count == 1)
        #expect(watch.prices[0].cents == 10490)
        #expect(watch.prices[0].source == "page")
        #expect(watch.etag == "\"v1\"")

        // Second check on same day: robots should be cached (no /robots.txt call), If-None-Match sent, 304 -> source "same".
        let reqCountBefore = box.requests.count
        let session2 = makeStubSession { req in
            box.record(req)
            return (304, [:], Data("SHOULD NOT READ".utf8))
        }
        let checker2 = ShopCheck(session: session2, defaults: defaults)
        let now2 = try localDate("2026-12-18T19:30")
        await checker2.check(watch, now: now2, zone: TimeZone(identifier: "UTC")!)

        let secondBatch = Array(box.requests.dropFirst(reqCountBefore))
        #expect(secondBatch.count == 1)
        #expect(secondBatch[0].url?.path == "/p/tern-nv2-2tb")
        #expect(secondBatch[0].value(forHTTPHeaderField: "If-None-Match") == "\"v1\"")
        #expect(secondBatch[0].value(forHTTPHeaderField: "User-Agent") == Web.appAgent)
        #expect(watch.prices.count == 2)
        #expect(watch.prices[1].cents == 10490)
        #expect(watch.prices[1].deliveryCents == 490)
        #expect(watch.prices[1].source == "same")
        #expect(watch.fault.isEmpty)
    }

    @Test func robotsFetchedOncePerDayPerHostAnd503SkipsProductPage() async throws {
        let (app, defaults) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let w1 = ShopWatch(folderId: shopping.id, url: "https://pixelmarkt.example/a", host: "pixelmarkt.example", title: "A")
        let w2 = ShopWatch(folderId: shopping.id, url: "https://pixelmarkt.example/b", host: "pixelmarkt.example", title: "B")
        let w503 = ShopWatch(folderId: shopping.id, url: "https://downshop.example/item", host: "downshop.example", title: "Down")
        app.store.context.insert(w1)
        app.store.context.insert(w2)
        app.store.context.insert(w503)
        try app.store.context.save()

        let box = ShopStubLog()
        let html = #"<script type="application/ld+json">{"@type":"Product","offers":{"@type":"Offer","price":"50.00","priceCurrency":"EUR"}}</script>"#
        let session = makeStubSession { req in
            box.record(req)
            let host = req.url?.host ?? ""
            if host == "downshop.example" && req.url?.path == "/robots.txt" {
                return (503, [:], Data())
            }
            if req.url?.path == "/robots.txt" {
                return (200, [:], Data("User-agent: *\nDisallow:\n".utf8))
            }
            return (200, ["Content-Type": "text/html"], Data(html.utf8))
        }
        let checker = ShopCheck(session: session, defaults: defaults)
        let now = try localDate("2026-12-18T08:00")
        let utc = TimeZone(identifier: "UTC")!

        await checker.check(w1, now: now, zone: utc)
        await checker.check(w2, now: now, zone: utc)
        await checker.check(w503, now: now, zone: utc)

        let pixelRobots = box.requests.filter { $0.url?.host == "pixelmarkt.example" && $0.url?.path == "/robots.txt" }
        #expect(pixelRobots.count == 1)
        let downProduct = box.requests.filter { $0.url?.host == "downshop.example" && $0.url?.path == "/item" }
        #expect(downProduct.isEmpty)
        #expect(w503.prices.isEmpty)
    }

    // MARK: Slice 6 vectors (verdicts, notices) & end-to-end deal/bell flow

    @Test func theVerdictNamesThePiecePriceAndTheRaisedPrice() throws {
        for c in try #require(vectors("shopping")["verdicts"]?["cases"]?.items) {
            let name = Comment(rawValue: c["name"]?.text ?? ""), e = try #require(c["expect"])
            func n(_ key: String, _ none: Int = -1) -> Int { c[key]?.count ?? none }
            func plain(_ s: String) -> String { s.replacingOccurrences(of: ShopMoney.nbsp, with: " ") }
            let record = try (c["record"]?.items ?? []).map { r in Verdict.Point(day: try #require(Day(r["day"]?.text ?? "")), cents: r["cents"]?.count ?? 0, deliveryCents: r["deliveryCents"]?.count ?? -1) }
            let got = Verdict.of(record: record, listCents: n("listCents"), stated30Cents: n("stated30Cents"), pieces: n("pieces", 0), unit: c["unit"]?.text ?? "", orderTotalCents: n("orderTotalCents"),
                orderPieces: n("orderPieces", 1), orderDay: c["orderDay"]?.text ?? "")
            #expect([plain(got.piece), plain(got.flag)] == [e["piece"]?.text, e["flag"]?.text] && got.void == e["void"]?.flag, name)
        }
    }

    @Test func noticesMatchSharedVectors() throws {
        for c in try #require(vectors("shopping")["notices"]?["cases"]?.items) {
            let now = try #require(Moment(c["now"]?.text ?? "")), got = DealNotice.at(lastNoticeDay: c["lastNoticeDay"]?.text.flatMap(Day.init), now: now), e = c["expect"], name = Comment(rawValue: c["name"]?.text ?? "")
            #expect((got == nil ? "none" : got == now ? "now" : "at") == e?["send"]?.text, name)
            if let at = e?["at"]?.text { #expect(got?.iso == at, name) }
        }
    }

    @Test func dealCreatedOnceMarkedGoneAndNotifiedOncePerDay() async throws {
        let (app, defaults) = try makeApp()
        let kept = KeptNotices()
        let prevCenter = Notices.center
        Notices.center = kept
        defer { Notices.center = prevCenter }

        let shopping = app.shop.openOrCreateShopping()
        let watch = ShopWatch(
            folderId: shopping.id,
            url: "https://pixelmarkt.example/tern-nv2",
            host: "pixelmarkt.example",
            title: "Tern NV2 2 TB",
            currency: "EUR",
            markCents: 9000
        )
        watch.prices = [
            ShopPrice(id: 1, at: try localDate("2026-12-16T08:00"), cents: 10490, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page"),
        ]
        app.store.context.insert(watch)
        app.store.settleWatches()

        let utc = TimeZone(identifier: "UTC")!
        let dealHtml = #"<script type="application/ld+json">{"@type":"Product","name":"Tern NV2 2 TB","offers":{"@type":"Offer","price":"84.90","priceCurrency":"EUR","shippingDetails":{"shippingRate":{"value":0,"currency":"EUR"}}}}</script>"#
        let highHtml = #"<script type="application/ld+json">{"@type":"Product","name":"Tern NV2 2 TB","offers":{"@type":"Offer","price":"99.90","priceCurrency":"EUR","shippingDetails":{"shippingRate":{"value":0,"currency":"EUR"}}}}</script>"#

        let mode = ShopStubMode()
        let session = makeStubSession { req in
            if req.url?.path == "/robots.txt" {
                return (200, [:], Data("User-agent: *\nDisallow:\n".utf8))
            }
            return (200, ["Content-Type": "text/html"], Data((mode.high ? highHtml : dealHtml).utf8))
        }
        app.shop.checker = ShopCheck(session: session, defaults: defaults)

        // Check 1: price drops to 84.90 <= 90.00 -> creates 1 deal and posts 1 notice.
        await app.shop.checkWatches([watch], now: try localDate("2026-12-17T09:00"), zone: utc)
        let deals1 = app.store.shopDeals(for: watch.id)
        #expect(deals1.count == 1)
        #expect(deals1[0].cents == 8490)
        #expect(deals1[0].verdict == "mark")
        #expect(deals1[0].gone == false)
        #expect(defaults.string(forKey: ShopBell.noticeDayKey) == "2026-12-17")
        #expect(kept.showing.count + kept.waiting.count == 1)

        // Check 2: price rises to 99.90 -> previous deal marked gone.
        mode.high = true
        await app.shop.checkWatches([watch], now: try localDate("2026-12-17T12:00"), zone: utc)
        let deals2 = app.store.shopDeals(for: watch.id)
        #expect(deals2.count == 1)
        #expect(deals2[0].gone == true)

        // Check 3: price drops back to 84.90 -> never told twice at same total cents, no second deal, no second notice.
        mode.high = false
        await app.shop.checkWatches([watch], now: try localDate("2026-12-17T15:00"), zone: utc)
        #expect(app.store.shopDeals(for: watch.id).count == 1)
        #expect(kept.showing.count + kept.waiting.count == 1)
    }

    @Test func pageReadsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["pageReads"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let answer = try #require(c["answer"])
            let got = PageRead.accept(text: c["text"]?.text ?? "", answer: answer)
            let e = try #require(c["expect"])
            #expect(got.title == (e["title"]?.text ?? ""), Comment(rawValue: "\(name): title"))
            #expect(got.cents == (e["priceCents"]?.count ?? -1), Comment(rawValue: "\(name): price"))
            #expect(got.currency == (e["currency"]?.text ?? ""), Comment(rawValue: "\(name): currency"))
            #expect(got.deliveryCents == (e["deliveryCents"]?.count ?? -1), Comment(rawValue: "\(name): delivery"))
            #expect(got.listCents == (e["listCents"]?.count ?? -1), Comment(rawValue: "\(name): list"))
            #expect(got.stated30Cents == (e["stated30Cents"]?.count ?? -1), Comment(rawValue: "\(name): stated30"))
            #expect(got.stated30Words == (e["stated30Words"]?.text ?? ""), Comment(rawValue: "\(name): stated30Words"))
            #expect(got.pieces == (e["pieces"]?.count ?? 0), Comment(rawValue: "\(name): pieces"))
            #expect(got.unit == (e["unit"]?.text ?? ""), Comment(rawValue: "\(name): unit"))
            #expect(got.gone == (e["gone"]?.flag ?? false), Comment(rawValue: "\(name): gone"))
            #expect(got.delivers == (e["delivers"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "\(name): delivers"))
            #expect(got.stock == (e["stock"]?.text ?? ""), Comment(rawValue: "\(name): stock"))
            #expect(got.many == (e["many"]?.flag ?? false), Comment(rawValue: "\(name): many"))
            #expect(got.used == (e["used"]?.flag ?? false), Comment(rawValue: "\(name): used"))
            #expect(Set(got.dropped) == Set(e["dropped"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "\(name): dropped \(got.dropped)"))
        }
    }

    @Test func alertsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["alerts"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let read = AlertRead.accept(text: c["text"]?.text ?? "", answer: try #require(c["answer"]))
            let e = try #require(c["expect"])
            #expect(read.product == (e["product"]?.text ?? ""), Comment(rawValue: "\(name): product"))
            #expect(read.cents == (e["cents"]?.count ?? -1), Comment(rawValue: "\(name): cents"))
            #expect(read.currency == (e["currency"]?.text ?? ""), Comment(rawValue: "\(name): currency"))
            #expect(read.shop == (e["shop"]?.text ?? ""), Comment(rawValue: "\(name): shop"))
            #expect(read.link == (e["link"]?.text ?? ""), Comment(rawValue: "\(name): link"))
            #expect(Set(read.dropped) == Set(e["dropped"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "\(name): dropped"))
            let watches = (c["watches"]?.items ?? []).map { AlertMatch.Watch(id: $0["id"]?.text ?? "", title: $0["title"]?.text ?? "", url: $0["url"]?.text ?? "") }
            let remembered = (c["remembered"]?.items ?? []).map { AlertMatch.Remembered(sender: $0["sender"]?.text ?? "", title: $0["title"]?.text ?? "", state: $0["state"]?.text ?? "", watchId: $0["watchId"]?.text ?? "") }
            let got = AlertMatch.of(read: read, sender: c["sender"]?.text ?? "", subject: c["subject"]?.text ?? "", watches: watches, remembered: remembered,
                modelWatchId: c["modelWatchId"]?.text ?? "", modelScore: c["modelScore"]?.double ?? 0)
            #expect(got.state == (e["state"]?.text ?? ""), Comment(rawValue: "\(name): state"))
            #expect(got.watchId == (e["watchId"]?.text ?? ""), Comment(rawValue: "\(name): watchId"))
            #expect(got.reason == (e["reason"]?.text ?? ""), Comment(rawValue: "\(name): reason"))
        }
    }

    @Test func listingsMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["listings"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let fields = ListingRead.accept(text: c["text"]?.text ?? "", answer: try #require(c["answer"]))
            let e = try #require(c["expect"])
            #expect(fields.title == (e["title"]?.text ?? ""), Comment(rawValue: "\(name): title"))
            #expect(fields.priceCents == (e["priceCents"]?.count ?? -1), Comment(rawValue: "\(name): price"))
            #expect(fields.currency == (e["currency"]?.text ?? ""), Comment(rawValue: "\(name): currency"))
            #expect(fields.seller.kind == (e["sellerKind"]?.text ?? ""), Comment(rawValue: "\(name): kind"))
            #expect(fields.place == (e["place"]?.text ?? ""), Comment(rawValue: "\(name): place"))
            #expect(Set(fields.dropped) == Set(e["dropped"]?.items?.compactMap(\.text) ?? []), Comment(rawValue: "\(name): dropped \(fields.dropped)"))
            let got = ListingCheck.of(fields, today: c["today"]?.text ?? "", knownCents: c["knownCents"]?.count ?? -1, marketplace: c["marketplace"]?.flag ?? false)
            let want = (e["lines"]?.items ?? []).map { ListingCheck.Line(level: $0["level"]?.text ?? "", text: ($0["text"]?.text ?? "").replacingOccurrences(of: ShopMoney.nbsp, with: " ")) }
            let plain = got.lines.map { ListingCheck.Line(level: $0.level, text: $0.text.replacingOccurrences(of: ShopMoney.nbsp, with: " ")) }
            #expect(plain == want, Comment(rawValue: "\(name): lines \(plain)"))
        }
    }

    @Test func closedListMatchesSharedVectors() throws {
        let doc = try vectors("shopping")
        for c in try #require(doc["closed"]?["cases"]?.items) {
            #expect(Closed.isClosed(c["host"]?.text ?? "") == (c["expect"]?.flag ?? false), Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func stillWantMatchesSharedVectors() throws {
        let doc = try vectors("shopping")
        for c in try #require(doc["still"]?["cases"]?.items) {
            let name = c["name"]?.text ?? ""
            let watches = (c["watches"]?.items ?? []).map { w in WatchStill.Watch(id: w["id"]?.text ?? "", groupId: w["groupId"]?.text ?? "", title: w["title"]?.text ?? "", createdAt: w["createdAt"]?.text ?? "", stillAt: w["stillAt"]?.text ?? "", state: w["state"]?.text ?? "on") }
            let deals = (c["deals"]?.items ?? []).map { WatchStill.Deal(watchId: $0["watchId"]?.text ?? "", at: $0["at"]?.text ?? "") }
            let got = WatchStill.of(watches: watches, deals: deals, today: c["today"]?.text ?? "")
            let e = try #require(c["expect"])
            #expect(got.row == (e["row"]?.flag ?? false), Comment(rawValue: "\(name): row"))
            #expect(got.watchId == (e["watchId"]?.text ?? ""), Comment(rawValue: "\(name): watchId"))
            #expect(got.title == (e["title"]?.text ?? ""), Comment(rawValue: "\(name): title"))
            #expect(got.why == (e["why"]?.text ?? ""), Comment(rawValue: "\(name): why"))
        }
    }

    @Test func giftDaysMatchSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["giftDays"]?["cases"]?.items)
        for c in cases {
            let name = c["name"]?.text ?? ""
            let events = (c["events"]?.items ?? []).map { o in
                GiftDays.Event(calendar: o["calendar"]?.text ?? "", id: o["id"]?.text ?? "", title: o["title"]?.text ?? "",
                    day: o["day"]?.text ?? "", yearly: o["yearly"]?.flag ?? false, allDay: o["allDay"]?.flag ?? false)
            }
            let states = (c["states"]?.items ?? []).map { o in
                GiftDays.State(eventKey: o["eventKey"]?.text ?? "", occasion: o["occasion"]?.text ?? "", title: o["title"]?.text ?? "",
                    day: o["day"]?.text ?? "", person: o["person"]?.text ?? "", state: o["state"]?.text ?? "")
            }
            let got = GiftDays.rows(events: events, picked: Set(c["pickedCalendars"]?.items?.compactMap(\.text) ?? []),
                states: states, today: c["today"]?.text ?? "", people: (c["people"]?.items ?? []).map { GiftDays.Known(key: $0["key"]?.text ?? "", name: $0["name"]?.text ?? "", day: $0["day"]?.text ?? "") })
            let want = (c["expect"]?.items ?? []).map { o in
                GiftDays.Row(eventKey: o["eventKey"]?.text ?? "", occasion: o["occasion"]?.text ?? "", title: o["title"]?.text ?? "",
                    label: o["label"]?.text ?? "", day: o["day"]?.text ?? "", dueDay: o["dueDay"]?.text ?? "", person: o["person"]?.text ?? "")
            }
            #expect(got == want, Comment(rawValue: name))
        }
    }

    @Test func giftIdeasKnowWhatThePersonLikes() throws {
        for c in try #require(try vectors("shopping")["giftLikes"]?["cases"]?.items) {
            let whom = GiftIdeas.whom(GiftTarget(occasion: GiftWord.birthday, title: c["title"]?.text ?? "", person: c["person"]?.text ?? ""))
            #expect(whom == c["whom"]?.text); #expect(GiftIdeas.about(whom, (c["likes"]?.items ?? []).compactMap(\.text)) == c["expect"]?.text)
        }
    }

    @Test func likesGoAlongOnlyWithThePersonTheGiftIsFor() throws {
        let all = try #require(try vectors("shopping")["giftWhose"]), today = try #require(Day(all["today"]?.text ?? ""))
        let book = People.Book((all["entries"]?.items ?? []).map { o in
            let id = Int(o["id"]?.double ?? 0)
            var e = FolderEntry(kind: FolderEntry.Kind(rawValue: o["kind"]?.text ?? "")!, label: o["label"]?.text ?? "", value: o["value"]?.text ?? "", quote: "", mail: 0, at: Date(timeIntervalSince1970: Double(id)))
            e.id = id; e.about = o["about"]?.double.map { Int($0) }; return e
        }, today: today, zone: .gmt)
        let cases = try #require(all["cases"]?.items)
        #expect(cases.count > 5)
        for c in cases {
            let t = GiftTarget(occasion: GiftWord.birthday, title: c["title"]?.text ?? "", day: c["day"]?.text ?? "", eventKey: c["eventKey"]?.text ?? "")
            #expect(GiftDays.whose(t, book)?.name ?? "" == c["expect"]?.text, "\(t)")
        }
        let sam = try #require(book.people.first { $0.name == "Sam Okafor" })
        #expect(GiftDays.whose(GiftDays.target(sam, book), book)?.id == sam.id)
    }

    @Test func giftStopMatchesSharedVectors() throws {
        let doc = try vectors("shopping")
        let cases = try #require(doc["giftStop"]?["cases"]?.items)
        for c in cases {
            let e = c["expect"]
            let want = GiftStop.Words(person: e?["person"]?.text ?? "", menu: e?["menu"]?.text ?? "", said: e?["said"]?.text ?? "", listed: e?["listed"]?.text ?? "")
            #expect(GiftStop.of(occasion: c["occasion"]?.text ?? "", title: c["title"]?.text ?? "") == want, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func aGiftRowMenuHoldsTheStopForItsOccasion() throws {
        let today = try #require(Day("2027-01-02")), due = try #require(Day("2027-01-16"))
        func row(_ id: String, _ occasion: String, _ title: String) -> ActionInput {
            ActionInput(id: id, kind: .gift, title: "t", fromKind: "Gift", fromName: "", at: 0, dueDay: due,
                target: .shopGift(GiftTarget(occasion: occasion, title: title, day: due.iso, eventKey: "cal1:e1", person: "")))
        }
        let board = ActionRules.build([row("k", GiftWord.birthday, "Mia's birthday"), row("c", GiftWord.christmas, GiftDays.endTitle)], today: today)
        let menus = Dictionary(uniqueKeysWithValues: board.rows.map { ($0.id, $0.menu) })
        #expect(menus == ["k": ["No gifts for Mia"], "c": ["Stop end-of-year reminders"]])
        #expect(board.rows.allSatisfy { $0.fromText.isEmpty })
        let whens = Dictionary(uniqueKeysWithValues: board.rows.map { ($0.id, $0.whenText) })
        #expect(whens == ["k": "", "c": "By Sat 16 Jan"])
        #expect(!ActionRules.groupHeadings(board))
    }

    @Test func aStoppedGiftSurvivesALockedBackupAndRemindAgainBringsItBack() async throws {
        let (a, _) = try makeApp(), (b, _) = try makeApp()
        let target = GiftTarget(occasion: GiftWord.birthday, title: "Mia's birthday", day: "2027-01-16", eventKey: "cal1:e1", person: "")
        let undo = try #require(a.shop.stopGift(target))
        #expect(a.shop.stopGift(target) == nil)
        #expect(a.shop.stoppedGifts.map(\.person) == ["Mia"])
        let mia = GiftDays.Event(calendar: "cal1", id: "e1", title: "Mia's birthday", day: "2020-01-16")
        func rows(_ app: AppModel) -> [GiftDays.Row] {
            GiftDays.rows(events: [mia], picked: ["cal1"], states: app.store.allShopGifts.map {
                GiftDays.State(eventKey: $0.eventKey, occasion: $0.occasion, title: $0.title, day: $0.day, person: $0.person, state: $0.state)
            }, today: "2027-01-02")
        }
        #expect(rows(a).isEmpty)

        let dir = URL.temporaryDirectory.appending(path: "gift-stop-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let file = dir.appending(path: "backup.cbk")
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: file)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        #expect(b.shop.stoppedGifts.map(\.eventKey) == ["cal1:e1"])
        #expect(rows(b).isEmpty)

        b.shop.remindAgain(try #require(b.shop.stoppedGifts.first))
        #expect(rows(b).map(\.label) == ["A gift: Mia's birthday, Sat 16 Jan"])
        undo()
        #expect(a.shop.stoppedGifts.isEmpty)
    }

    @Test func giftOfferMatchesSharedVectors() throws {
        let doc = try vectors("shopping")
        let utc = TimeZone(identifier: "UTC")!
        let cases = try #require(doc["giftOffer"]?["cases"]?.items)
        for c in cases {
            let id = c["id"]?.text ?? ""
            let ledgerObj = c["ledger"]
            let records = (ledgerObj?["records"]?.items ?? []).map { r in
                SuggestionRecord(kind: r["kind"]?.text ?? "", offeredAt: Int64(r["offeredAt"]?.count ?? 0),
                    chatId: r["chatId"]?.text ?? "", messageId: r["messageId"]?.text ?? "", status: r["status"]?.text ?? "shown")
            }
            let ledger = SuggestionLedger(records: records)
            let o = c["context"]
            let ctx = SuggestionContext(
                suggestionsEnabled: o?["suggestionsEnabled"]?.flag ?? false, relevant: o?["relevant"]?.flag ?? false,
                alreadySetUp: o?["alreadySetUp"]?.flag ?? false, canWork: o?["canWork"]?.flag ?? false,
                isNewestAnswer: o?["isNewestAnswer"]?.flag ?? false, hasCompletedFirstAnswer: o?["hasCompletedFirstAnswer"]?.flag ?? false,
                temporary: o?["temporary"]?.flag ?? false, surface: SuggestionSurface(rawValue: o?["surface"]?.text ?? "") ?? .chat,
                answering: o?["answering"]?.flag ?? false, approvalWaiting: o?["approvalWaiting"]?.flag ?? false,
                researchRunning: o?["researchRunning"]?.flag ?? false, runGoing: o?["runGoing"]?.flag ?? false,
                composerTextNotEmpty: o?["composerTextNotEmpty"]?.flag ?? false, composerFocused: o?["composerFocused"]?.flag ?? false,
                chatId: o?["chatId"]?.text ?? "", messageId: o?["messageId"]?.text ?? "",
                alreadyHasCardOnAnswer: o?["alreadyHasCardOnAnswer"]?.flag ?? false)
            let got = GiftOffer.decide(ledger: ledger, context: ctx, nowMs: Int64(c["nowMs"]?.count ?? 0), timeZone: utc)
            let e = c["expect"]
            #expect(got.shown == (e?["shown"]?.flag ?? false), Comment(rawValue: "\(id) shown"))
            #expect(got.countsAsNewOffer == (e?["countsAsNewOffer"]?.flag ?? false), Comment(rawValue: "\(id) counts"))
        }
    }

    @Test func purchaseGateMatchesSharedVectors() throws {
        let doc = try vectors("shopping")
        let pg = try #require(doc["purchaseGate"])
        #expect(ShopPurchase.hideBelow == pg["hideBelow"]?.double)
        #expect(ShopPurchase.options.map(\.0) == (pg["options"]?.items?.compactMap(\.text) ?? []))
        for c in pg["judgeCases"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let odds: [String: Double]? = c["odds"]?.fields.map { fields in
                Dictionary(uniqueKeysWithValues: fields.compactMap { f in f.value.double.map { (f.key, $0) } })
            }
            #expect(ShopPurchase.judge(odds).rawValue == (c["expect"]?.text ?? ""), Comment(rawValue: name))
        }
        for c in pg["allowsUnsureCases"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            var mail = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Notice", at: .now, text: "Body")
            mail.newsletter = c["newsletter"]?.flag ?? false
            let verdict = try #require(ShopPurchase.Verdict(rawValue: c["verdict"]?.text ?? ""))
            let got = ShopPurchase.allowsUnsure(mail: mail, kind: c["kind"]?.text ?? "", order: c["order"]?.text ?? "", item: c["item"]?.text ?? "", verdict: verdict)
            #expect(got == (c["expect"]?.flag ?? false), Comment(rawValue: name))
        }
        for c in pg["stateCases"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let expect = try #require(c["expect"])
            var mail = FolderMail(id: 1, box: 1, uid: 1, sender: c["sender"]?.text ?? "", name: c["senderName"]?.text ?? "", subject: c["subject"]?.text ?? "", at: .now, text: c["text"]?.text ?? "")
            mail.newsletter = c["newsletter"]?.flag ?? false
            let state = ShopPurchase.state(mail)
            let sender = state["sender"]?.text ?? ""
            #expect(sender == (expect["sender"]?.text ?? ""), Comment(rawValue: "\(name): sender"))
            #expect(!sender.contains("@"), Comment(rawValue: "\(name): sender hides @"))
            #expect((state["subject"]?.text ?? "") == (expect["subject"]?.text ?? ""), Comment(rawValue: "\(name): subject"))
            #expect((state["forwarded"]?.flag ?? false) == (expect["forwarded"]?.flag ?? false), Comment(rawValue: "\(name): forwarded"))
            #expect((state["mailing_list"]?.flag ?? false) == (expect["mailing_list"]?.flag ?? false), Comment(rawValue: "\(name): mailing_list"))
        }
    }

    @Test func orderReadSystemCoversMarketingPlainReceiptsAndForwards() {
        #expect(OrderRead.system.contains("marketing, newsletters, promotional offers"))
        #expect(OrderRead.system.contains("cloud service, hosting, software service"))
        #expect(OrderRead.system.contains("forwarded order or invoice"))
    }

    @Test func shopLookRouteAlignsNumberlessAndPurchaseGateWithAndroid() throws {
        let now = try localDate("2026-12-18T12:00")
        let numberlessOrder = FolderMail(id: 1, box: 1, uid: 1, sender: "orders@ceramic.example", name: "Ceramic Shop", subject: "Thanks for ordering", at: now, text: "Ceramic mug is being prepared.")
        let orderAns = OrderRead.Answer(kind: "order", shop: "Ceramic Shop", step: "ordered", words: "Ceramic mug is being prepared.", items: [.init(name: "Ceramic mug", qty: 1, amount: "")])
        let orderAcc = OrderRead.accept(text: numberlessOrder.text, sender: numberlessOrder.sender, sentAt: now, answer: orderAns, mailId: 1)
        #expect(ShopLook.route(mail: numberlessOrder, accepted: orderAcc, answer: orderAns, existing: [], purchase: .unknown) == .unsure(.unsure))
        #expect(ShopLook.route(mail: numberlessOrder, accepted: orderAcc, answer: orderAns, existing: [], purchase: .keep) == .unsure(.unsure))
        #expect(ShopLook.route(mail: numberlessOrder, accepted: orderAcc, answer: orderAns, existing: [], purchase: .hide) == .ignore)

        var newsletter = numberlessOrder
        newsletter.newsletter = true
        #expect(ShopLook.route(mail: newsletter, accepted: orderAcc, answer: orderAns, existing: [], purchase: .unknown) == .ignore)
        #expect(ShopLook.route(mail: newsletter, accepted: orderAcc, answer: orderAns, existing: [], purchase: .keep) == .unsure(.unsure))

        let plainReceipt = FolderMail(id: 2, box: 1, uid: 2, sender: "billing@cloudhost.example", name: "CloudHost", subject: "Payment receipt", at: now, text: "Payment received: 12.00 USD.")
        let payAns = OrderRead.Answer(kind: "payment", shop: "CloudHost", step: "paid", words: "Payment received: 12.00 USD.")
        let payAcc = OrderRead.accept(text: plainReceipt.text, sender: plainReceipt.sender, sentAt: now, answer: payAns, mailId: 2)
        #expect(ShopLook.route(mail: plainReceipt, accepted: payAcc, answer: payAns, existing: [], purchase: .unknown) == .ignore)
        #expect(ShopLook.route(mail: plainReceipt, accepted: payAcc, answer: payAns, existing: [], purchase: .hide) == .ignore)

        let itemReceipt = FolderMail(id: 3, box: 1, uid: 3, sender: "service@paywell.example", name: "Paywell", subject: "Payment receipt", at: now, text: "Lumen Kettle K2, 1 x 49.00 EUR")
        let itemPayAns = OrderRead.Answer(kind: "payment", shop: "Marktfeld", step: "paid", words: "Lumen Kettle K2, 1 x 49.00 EUR", items: [.init(name: "Lumen Kettle K2", qty: 1, amount: "49.00 EUR")])
        let itemPayAcc = OrderRead.accept(text: itemReceipt.text, sender: itemReceipt.sender, sentAt: now, answer: itemPayAns, mailId: 3)
        #expect(ShopLook.route(mail: itemReceipt, accepted: itemPayAcc, answer: itemPayAns, existing: [], purchase: .unknown) == .unsure(.unsure))

        var failedOrder = numberlessOrder
        failedOrder.failed = true
        #expect(ShopLook.route(mail: failedOrder, accepted: orderAcc, answer: orderAns, existing: [], purchase: .keep) == .unsure(.failed))
        #expect(ShopLook.route(mail: failedOrder, accepted: orderAcc, answer: orderAns, existing: [], purchase: .hide) == .ignore)

        let asksOrder = FolderMail(id: 4, box: 1, uid: 4, sender: "orders@voltwerk.example", name: "Voltwerk", subject: "Order VW-1122", at: now, text: "Order VW-1122\nPlease confirm your address.")
        let asksAns = OrderRead.Answer(kind: "order", order: "VW-1122", shop: "Voltwerk", asks: "address")
        let asksAcc = OrderRead.accept(text: asksOrder.text, sender: asksOrder.sender, sentAt: now, answer: asksAns, mailId: 4)
        #expect(ShopLook.route(mail: asksOrder, accepted: asksAcc, answer: asksAns, existing: [], purchase: .keep) == .unsure(.unsure))

        let fwdOrder = FolderMail(id: 5, box: 1, uid: 5, sender: "sam@mail.example", name: "Sam Example", subject: "Fwd: Invoice VW-418833", at: now, text: "---------- Forwarded message ---------\nFrom: Voltwerk <billing@voltwerk.example>\nSubject: Invoice VW-418833\n\nOrder VW-418833\nKettle, 1 x 49.00 EUR")
        let fwdAns = OrderRead.Answer(kind: "order", order: "VW-418833", shop: "Voltwerk", step: "ordered", words: "Order VW-418833", items: [.init(name: "Kettle", qty: 1, amount: "49.00 EUR")])
        let fwdAcc = OrderRead.accept(text: fwdOrder.text, sender: fwdOrder.sender, sentAt: now, answer: fwdAns, mailId: 5)
        #expect(ShopLook.route(mail: fwdOrder, accepted: fwdAcc, answer: fwdAns, existing: [], purchase: .keep) == .newOrder(shopName: "Voltwerk", shopDomain: "voltwerk.example", number: "VW-418833", firstItem: "Kettle"))

        let fwdAd = FolderMail(id: 6, box: 1, uid: 6, sender: "sam@mail.example", name: "Sam Example", subject: "Fwd: Weekend sale 30% off", at: now, text: "---------- Forwarded message ---------\nFrom: MiniBox <news@minibox.example>\nSubject: Weekend sale 30% off\n\nSave 30%.")
        let fwdAdAns = OrderRead.Answer(kind: "order", shop: "MiniBox", step: "ordered", words: "Save 30%.")
        let fwdAdAcc = OrderRead.accept(text: fwdAd.text, sender: fwdAd.sender, sentAt: now, answer: fwdAdAns, mailId: 6)
        #expect(ShopLook.route(mail: fwdAd, accepted: fwdAdAcc, answer: fwdAdAns, existing: [], purchase: .hide) == .ignore)
    }

    @Test func applyLookMailAddsUnsureOnceAndRecheckWaitingHidesNoise() async throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-18T12:00")
        let m = FolderMail(id: 1, box: 1, uid: 1, messageId: "<m1@ceramic.example>", sender: "orders@ceramic.example", name: "Ceramic Shop", subject: "Thanks for ordering", at: now, text: "Ceramic mug is ready.")
        let ans = OrderRead.Answer(kind: "order", shop: "Ceramic Shop", step: "ordered", words: "Ceramic mug is ready.", items: [.init(name: "Ceramic mug", qty: 1, amount: "")])
        let acc = OrderRead.accept(text: m.text, sender: m.sender, sentAt: now, answer: ans, mailId: 1)

        #expect(app.shop.applyLookMail(m, accepted: acc, answer: ans, start: now, purchase: .unknown))
        #expect(!app.shop.applyLookMail(m, accepted: acc, answer: ans, start: now, purchase: .unknown))
        #expect(shopping.mails.count == 1)
        #expect(shopping.mails[0].place == .waits && shopping.mails[0].why == .unsure)

        var noise = FolderMail(id: shopping.numbered(), box: 1, uid: 2, messageId: "<m2@minibox.example>", sender: "offers@minibox.example", name: "MiniBox", subject: "Weekend sale", at: now, text: "30% off.")
        noise.place = .waits; noise.why = .unsure; noise.fits = .unsure
        var keptByPerson = FolderMail(id: shopping.numbered(), box: 1, uid: 3, messageId: "<m3@user.example>", sender: "offers@user.example", name: "User Pick", subject: "Keep me", at: now, text: "Kept.")
        keptByPerson.place = .waits; keptByPerson.why = .unsure; keptByPerson.byPerson = true
        shopping.mails = shopping.mails + [noise, keptByPerson]
        try app.store.context.save()

        #expect(await app.shop.recheckWaiting() == 0)

        app.shop.lookPurchase = { mail in
            mail.messageId == "<m2@minibox.example>" || mail.messageId == "<m3@user.example>" ? .hide : .keep
        }
        #expect(await app.shop.recheckWaiting() == 1)
        let byId = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.messageId, $0) })
        #expect(byId["<m1@ceramic.example>"]?.place == .waits)
        #expect(byId["<m2@minibox.example>"]?.place == .out && byId["<m2@minibox.example>"]?.why == nil && byId["<m2@minibox.example>"]?.byPerson == false)
        #expect(byId["<m3@user.example>"]?.place == .waits && byId["<m3@user.example>"]?.byPerson == true)
    }

    @Test func recheckWaitingCallsSystemOneAndCachesKeepVerdicts() async throws {
        let withDecider = StandIn.models.replacingOccurrences(
            of: #""data":["#,
            with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#
        )
        let s = try StandIn(models: withDecider)
        let (app, _) = try makeApp()
        try app.connect(url: s.url, key: "", list: ModelList.parse(Data(withDecider.utf8), url: s.url), chatModel: "auto")
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-18T12:00")
        var fwdAd = FolderMail(id: shopping.numbered(), box: 1, uid: 1, messageId: "<fwd-ad@mail.example>", sender: "sam@mail.example", name: "Sam Example", subject: "Fwd: Flash sale 30% off", at: now, text: "---------- Forwarded message ---------\nFrom: MiniBox <news@minibox.example>\nSubject: Flash sale 30% off\n\nSave 30%.")
        fwdAd.place = .waits; fwdAd.why = .unsure; fwdAd.fits = .unsure
        var realOrder = FolderMail(id: shopping.numbered(), box: 1, uid: 2, messageId: "<real@ceramic.example>", sender: "orders@ceramic.example", name: "Ceramic Shop", subject: "Order confirmation", at: now, text: "Your mug is packed.")
        realOrder.place = .waits; realOrder.why = .unsure; realOrder.fits = .unsure
        shopping.mails = [fwdAd, realOrder]
        try app.store.context.save()

        s.on("/v1/systemone") { r in
            let isAd = r.body.contains("MiniBox")
            let probs = isAd
                ? #"{"purchase":0.04,"parcel":0.0,"billing":0.0,"software":0.01,"advert":0.88,"other":0.07}"#
                : #"{"purchase":0.72,"parcel":0.0,"billing":0.0,"software":0.0,"advert":0.0,"other":0.28}"#
            return .json(200, #"{"answers":{"answer":{"probabilities":\#(probs)}}}"#)
        }

        #expect(await app.shop.recheckWaiting() == 1)
        let decideReqs = s.requests.filter { $0.path == "/v1/systemone" }
        #expect(decideReqs.count == 2)
        let adReq = try #require(decideReqs.first { $0.body.contains("Flash sale 30% off") })
        let parsed = try #require(JSON.parse(adReq.body))
        let sender = parsed["state"]?["sender"]?.text ?? ""
        #expect(sender == "MiniBox")
        #expect(!sender.contains("@"))
        #expect(parsed["state"]?["subject"]?.text == "Flash sale 30% off")
        #expect(parsed["state"]?["forwarded"]?.flag == true)

        let byId = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.messageId, $0) })
        #expect(byId["<fwd-ad@mail.example>"]?.place == .out)
        #expect(byId["<real@ceramic.example>"]?.place == .waits)

        #expect(await app.shop.recheckWaiting() == 0)
        #expect(s.requests.filter { $0.path == "/v1/systemone" }.count == 2)
    }

    @Test func lookForNewOrdersSkipsPurchaseVerdictWhenRefused() async throws {
        let (app, _) = try makeApp()
        _ = try app.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        let shopping = app.shop.openOrCreateShopping()
        shopping.checked = .now.addingTimeInterval(-3600)
        let box = try #require(app.mail.all.first)
        let adMail = Mail(uid: 11, from: "news@minibox.example", name: "MiniBox", to: "me@example.test", subject: "Weekend sale", date: .now.addingTimeInterval(-60), id: "<11@minibox.example>", unread: true, parsed: Mime.parse(Data("Subject: Weekend sale\r\n\r\nSave 30% today.".utf8)))
        let orderMail = Mail(uid: 12, from: "orders@ceramic.example", name: "Ceramic Shop", to: "me@example.test", subject: "Order confirmation", date: .now.addingTimeInterval(-30), id: "<12@ceramic.example>", unread: true, parsed: Mime.parse(Data("Subject: Order confirmation\r\n\r\nYour ceramic mug is ready.".utf8)))
        app.shop.lookMail = { _, _ in (found: [(box, adMail), (box, orderMail)], missed: []) }
        app.shop.lookAsk = { _, user in
            user.contains("Weekend sale")
                ? #"{"kind":"none","order":"","shop":"","booking":"none"}"#
                : #"{"kind":"order","order":"","shop":"Ceramic Shop","booking":"none","items":[{"name":"Ceramic mug","qty":1,"amount":""}]}"#
        }
        var judged: [String] = []
        app.shop.lookPurchase = { mail in
            judged.append(mail.messageId)
            return .keep
        }
        await app.shop.lookForNewOrders()
        #expect(judged == ["<12@ceramic.example>"])
        #expect(shopping.mails.count == 1)
        #expect(shopping.mails[0].messageId == "<12@ceramic.example>")
    }

    @Test func applyLookMailGroupsDuplicateWaitingMailsBySenderAndReason() throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-18T12:00")
        let ans = OrderRead.Answer(kind: "order", shop: "Registry", step: "ordered", words: "Package ready.", items: [.init(name: "Package", qty: 1, amount: "")])
        func add(_ uid: Int, messageId: String, sender: String, subject: String, failed: Bool = false) -> Bool {
            var m = FolderMail(id: uid, box: 1, uid: uid, messageId: messageId, sender: sender, name: "Sender", subject: subject, at: now.addingTimeInterval(Double(uid)), text: "Package ready.")
            m.failed = failed
            let acc = OrderRead.accept(text: m.text, sender: m.sender, sentAt: m.at, answer: ans, mailId: uid)
            return app.shop.applyLookMail(m, accepted: acc, answer: ans, start: now, purchase: .keep)
        }

        #expect(add(1, messageId: "<1@registry.example>", sender: "npm@registry.example", subject: "First unsure"))
        #expect(add(2, messageId: "<2@registry.example>", sender: "info@registry.example", subject: "Second unsure"))
        #expect(add(3, messageId: "<3@registry.example>", sender: "npm@registry.example", subject: "First failed", failed: true))
        #expect(add(4, messageId: "<4@registry.example>", sender: "info@registry.example", subject: "Second failed", failed: true))
        #expect(add(5, messageId: "<5@gmail.com>", sender: "alice@gmail.com", subject: "Gmail one"))
        #expect(add(6, messageId: "<6@gmail.com>", sender: "bob@gmail.com", subject: "Gmail two"))
        #expect(add(7, messageId: "<7@solo.example>", sender: "orders@solo.example", subject: "Single waiting"))

        let byId = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.messageId, $0) })
        let m1 = try #require(byId["<1@registry.example>"])
        let m2 = try #require(byId["<2@registry.example>"])
        let m3 = try #require(byId["<3@registry.example>"])
        let m4 = try #require(byId["<4@registry.example>"])
        let m5 = try #require(byId["<5@gmail.com>"])
        let m6 = try #require(byId["<6@gmail.com>"])
        let m7 = try #require(byId["<7@solo.example>"])

        #expect(m1.place == .waits && m1.why == .unsure && m1.fits == .unsure)
        #expect(m2.place == .out && m2.why == .grouped("unsure") && m2.fits == .unsure && !m2.byPerson)
        #expect(m3.place == .waits && m3.why == .failed && m3.fits == .unsure)
        #expect(m4.place == .out && m4.why == .grouped("failed") && m4.fits == .unsure && !m4.byPerson)
        #expect(m5.place == .waits && m5.why == .unsure)
        #expect(m6.place == .waits && m6.why == .unsure)
        #expect(m7.place == .waits && m7.why == .unsure)

        #expect(FolderMail.Why(rawValue: "grouped:unsure") == .grouped("unsure"))
        #expect(m2.why?.rawValue == "grouped:unsure")
        let roundTrip = try JSONDecoder().decode(FolderMail.Why.self, from: JSONEncoder().encode(FolderMail.Why.grouped("failed")))
        #expect(roundTrip == .grouped("failed"))
        #expect(FolderWords.why(m2) == "")
    }

    @Test func recheckWaitingHidesGroupedNoisePromotesRealSiblingAndKeepsUnchanged() async throws {
        let (app, _) = try makeApp()
        let shopping = app.shop.openOrCreateShopping()
        let now = try localDate("2026-12-18T12:00")
        func row(_ id: Int, _ msgId: String, _ sender: String, _ place: FolderMail.Place, _ why: FolderMail.Why) -> FolderMail {
            var m = FolderMail(id: id, box: 1, uid: id, messageId: msgId, sender: sender, name: "Shop", subject: msgId, at: now.addingTimeInterval(Double(id)), text: "Notice.")
            m.place = place; m.why = why; m.fits = .unsure
            return m
        }

        shopping.mails = [
            row(1, "<1@noise.example>", "offers@noise.example", .waits, .unsure),
            row(2, "<2@noise.example>", "news@noise.example", .out, .grouped("unsure")),
            row(3, "<3@noise.example>", "promo@noise.example", .out, .grouped("unsure")),
            row(4, "<4@mix.example>", "info@mix.example", .waits, .unsure),
            row(5, "<5@mix.example>", "info@mix.example", .out, .grouped("unsure")),
            row(6, "<6@mix.example>", "orders@mix.example", .out, .grouped("unsure")),
            row(7, "<7@keep.example>", "orders@keep.example", .waits, .unsure),
            row(8, "<8@keep.example>", "info@keep.example", .out, .grouped("unsure")),
            row(9, "<9@solo.example>", "orders@solo.example", .waits, .unsure),
        ]
        try app.store.context.save()

        app.shop.lookPurchase = { mail in
            switch mail.messageId {
            case "<1@noise.example>", "<2@noise.example>", "<3@noise.example>", "<4@mix.example>", "<5@mix.example>": .hide
            default: .keep
            }
        }
        #expect(await app.shop.recheckWaiting() == 5)
        let byId = Dictionary(uniqueKeysWithValues: shopping.mails.map { ($0.messageId, $0) })
        for id in ["<1@noise.example>", "<2@noise.example>", "<3@noise.example>", "<4@mix.example>", "<5@mix.example>"] {
            #expect(byId[id]?.place == .out && byId[id]?.why == nil && byId[id]?.byPerson == false, Comment(rawValue: id))
        }
        #expect(byId["<6@mix.example>"]?.place == .waits && byId["<6@mix.example>"]?.why == .unsure && byId["<6@mix.example>"]?.byPerson == false)
        #expect(byId["<7@keep.example>"]?.place == .waits && byId["<7@keep.example>"]?.why == .unsure)
        #expect(byId["<8@keep.example>"]?.place == .out && byId["<8@keep.example>"]?.why == .grouped("unsure"))
        #expect(byId["<9@solo.example>"]?.place == .waits && byId["<9@solo.example>"]?.why == .unsure)
    }
}

private nonisolated final class ShopStubMode: @unchecked Sendable {
    private let lock = NSLock()
    private var flag = false
    var high: Bool {
        get { lock.withLock { flag } }
        set { lock.withLock { flag = newValue } }
    }
}

private nonisolated final class ShopStubLog: @unchecked Sendable {
    private let lock = NSLock()
    private var storage: [URLRequest] = []
    var requests: [URLRequest] { lock.withLock { storage } }
    func record(_ req: URLRequest) { lock.withLock { storage.append(req) } }
}

private nonisolated final class ShopURLStub: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var handler: (@Sendable (URLRequest) -> (Int, [String: String], Data))?

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let h = Self.handler
        let (status, headers, data) = h?(request) ?? (404, [:], Data())
        let url = request.url ?? URL(string: "https://invalid.example/")!
        let resp = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: headers)!
        client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
        if !data.isEmpty { client?.urlProtocol(self, didLoad: data) }
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
