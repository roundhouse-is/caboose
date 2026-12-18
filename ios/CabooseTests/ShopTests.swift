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
}
