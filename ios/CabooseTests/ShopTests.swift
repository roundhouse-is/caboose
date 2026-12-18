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
        try app.store.context.save()

        var makeUnlocked = BackupMake(app)
        let unlocked = makeUnlocked.doc(keys: false)
        #expect(unlocked.shop == nil)

        var makeLocked = BackupMake(app)
        let locked = makeLocked.doc(keys: true)
        let copy = try #require(locked.shop)
        #expect(copy.pages.count == 1)
        #expect(copy.watches.count == 1)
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
        let rWatches = restoredApp.store.shopWatches(for: restoredFolder.id)
        #expect(rWatches.count == 1)
        #expect(rWatches[0].title == "Tern NV2 2 TB")
        #expect(rWatches[0].prices.count == 2)
        let rDeals = restoredApp.store.shopDeals(for: rWatches[0].id)
        #expect(rDeals.count == 1)
        #expect(rDeals[0].cents == 8490)
        #expect(rDeals[0].verdict == "mark")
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
            #expect(got.label == (exp["label"]?.text ?? ""), Comment(rawValue: "\(name): label \(got.label)"))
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
            let got = OrderWords.of(shop: shop, carrier: carrier, step: step, stageAt: stageAt, expected: expected, arrived: arrived, lastReturnDay: lastReturn, zone: utc)
            #expect(got == (c["expect"]?.text ?? ""), Comment(rawValue: "\(name): got '\(got)'"))
        }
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
}
