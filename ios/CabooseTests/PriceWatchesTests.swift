import Foundation
import os
import SwiftData
import Testing
@testable import Caboose

/// A watch from its start to a drop. All shops are invented and none is asked: the pages and the search are given.
@MainActor struct PriceWatchesTests {
    private let app: AppModel, s: StandIn, folder: UUID
    /// How sure the model is of each question. Nil: it does not answer.
    private let wide = OSAllocatedUnfairLock<Double?>(initialState: 0.1), one = OSAllocatedUnfairLock<Double?>(initialState: 0.9)

    init() throws {
        let models = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
        s = try StandIn(models: models)
        app = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: "watches-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        try app.connect(url: s.url, key: "", list: ModelList.parse(Data(models.utf8), url: s.url), chatModel: "auto")
        s.on("/v1/systemone") { [wide, one] r in
            guard let p = (r.body.contains(WatchRules.wideQuestion.prefix(30)) ? wide : one).withLock({ $0 }) else { return .json(500, "{}") }
            return .json(200, #"{"answers":{"same":{"noul":\#(p)}}}"#)
        }
        folder = app.shop.openOrCreateShopping().id
    }

    private final class Log { var searched: [String] = [], opened: [String] = [] }
    private let log = Log()
    private func hit(_ host: String, _ name: String, _ cents: Int, _ delivery: Int = 0, doubt: Bool = false, note: String = "", currency: String = "EUR") -> ShopDesk.Pick {
        ShopDesk.Pick(host: host, url: "https://\(host)/p", title: name, offer: .init(cents: cents, currency: currency, deliveryCents: delivery, listCents: -1, title: name), doubt: doubt || !note.isEmpty, note: note)
    }
    private func net(_ found: ShopDesk.Pick..., refused: Bool = false) {
        app.shop.watchNet = .init(open: { [log] url in
            log.opened.append(url)
            return url.contains("noprice") ? .failure(.noPrice) : .success(.init(title: "Teapot Alma", host: Closed.host(of: url), url: url, offer: .init(cents: 3690, currency: "EUR", deliveryCents: 0, listCents: -1, title: "Teapot Alma")))
        }, find: { [log] words, _ in
            log.searched.append(words)
            return refused ? .refused : found.isEmpty ? .nothing(read: 8) : .found(.init(name: words, picks: found.filter { !$0.doubt }, doubts: found.filter(\.doubt), read: 9))
        }, closed: { _ in false })
    }
    private func row(_ words: String = "Orrin T3 headphones, black", link: String = "", target: Int = -1, currency: String = "EUR") -> UUID {
        let w = PriceWatch(folderId: folder, name: words, words: link.isEmpty ? words : "", link: link, targetCents: target, targetCurrency: currency, kind: link.isEmpty ? "" : WatchRules.one, more: link.isEmpty, fault: WatchRules.stopped)
        app.store.context.insert(w); try? app.store.context.save()
        return w.id
    }
    private func w(_ id: UUID) -> PriceWatch { app.store.priceWatch(id)! }
    private func on(_ id: UUID) -> [ShopWatch] { app.store.pages(of: id).filter(\.isOn) }
    private func day(_ n: Int) -> String { Day(.now, .current).plus(days: n).iso }
    private func searchOff() { app.settings.searchOff = Set(SearchTable.freeOrder.map(\.id) + [SearchKind.wikipedia.id]) }
    private func plain(_ s: String) -> String { s.replacingOccurrences(of: ShopMoney.nbsp, with: " ") }

    @Test func aLookWatchesTheCheapestOfEachShopAndKeepsTheDoubtful() async throws {
        let id = row()
        net(hit("bytehaus.example", "Orrin T3", 9250, 490), hit("pixelmarkt.example", "Orrin T3 \u{202E}black", 8990), hit("pixelmarkt.example", "Orrin T3", 9900), hit("copperlane.example", "Case for T3", 990, doubt: true))
        await app.shop.runLook(id)
        let state = try #require(app.shop.watchState(id))
        #expect(state.on.map(\.host) == ["pixelmarkt.example", "bytehaus.example"] && state.on[0].prices.map(\.cents) == [8990] && state.on[0].title == "Orrin T3 black")
        #expect(state.doubts.count == 1 && w(id).kind == WatchRules.one && w(id).fault == "" && w(id).read == 9 && w(id).nextDay == day(7))
        // The question if it is one product goes to the decision model with only the words.
        let asked = try #require(s.requests.last { $0.path == "/v1/systemone" }?.body)
        #expect(asked.contains(#""words":"Orrin T3 headphones, black""#) && !asked.contains("pixelmarkt"))
    }

    @Test func onlyWideWordsAreAskedAboutAndWatchAnywayLooks() async {
        wide.withLock { $0 = 0.9 }; net(hit("a.example", "Pan", 2000))
        let id = row("Something for the kitchen")
        await app.shop.runLook(id)
        #expect(w(id).fault == WatchRules.broad && log.searched.isEmpty)
        await app.shop.runLook(id, anyway: true)
        #expect(on(id).count == 1 && w(id).fault == "")
        // Without an answer it just looks.
        wide.withLock { $0 = nil }; net()
        let two = row("Anything")
        await app.shop.runLook(two)
        #expect(w(two).fault == WatchRules.nothing)
    }

    @Test func nothingFoundASilentSearchAndNoSearchAreThreeThings() async {
        net(); let id = row(), before = app.settings.searchOff
        await app.shop.runLook(id)
        #expect(w(id).fault == WatchRules.nothing && w(id).read == 8 && w(id).nextDay == day(1))
        await app.shop.runLook(id)
        #expect(w(id).nextDay == day(7), "then once a week")
        net(refused: true)
        await app.shop.runLook(id)
        #expect(w(id).fault == WatchRules.silent && w(id).nextDay == day(1))
        searchOff(); log.searched = []; net(hit("a.example", "T3", 100))
        await app.shop.runLook(id)
        #expect(w(id).fault == WatchRules.off && log.searched.isEmpty)
        app.settings.searchOff = before
        await app.shop.runLook(id, words: "Orrin T3 Café Straße 東京 🎧")
        #expect(w(id).words == "Orrin T3 Café Straße 東京 🎧" && on(id).count == 1 && w(id).name == "Orrin T3 headphones, black", "the name stays")
    }

    /// One page, named after itself. It looks for no other shops until the person asks, and a page without a price is said and not guessed.
    @Test func aLinkIsReadAndNothingIsSearched() async throws {
        net(hit("b.example", "Alma", 1))
        let id = row("Teehaus", link: "https://teehaus.example/alma")
        await app.shop.runLook(id)
        #expect(w(id).name == "Teapot Alma" && on(id).map(\.url) == ["https://teehaus.example/alma"] && log.searched.isEmpty)
        let bad = row("Shop", link: "https://shop.example/noprice")
        await app.shop.runLook(bad)
        #expect(w(bad).fault == "noprice" && app.store.pages(of: bad).isEmpty && app.shop.watchState(bad)?.shows(live: false, searchOn: true) == .link)
    }

    @Test func aSecondLookAddsNewShopsOnlyAndNeverWhatWasTakenOut() async throws {
        let id = row()
        net(hit("a.example", "T3", 9000), hit("b.example", "T3", 9100))
        await app.shop.runLook(id)
        app.shop.setPage(try #require(on(id).first { $0.host == "b.example" }), ShopWatch.out)
        net(hit("a.example", "T3", 8000), hit("b.example", "T3", 7000), hit("c.example", "T3", 9200))
        await app.shop.runLook(id)
        let pages = try #require(app.shop.watchState(id)).on
        #expect(pages.map(\.host) == ["a.example", "c.example"] && pages.map { $0.foundAt == nil } == [true, false])
        #expect(pages[0].prices.map(\.cents) == [9000], "a known page keeps its price")
        app.shop.setPage(pages[1], ShopWatch.out)()
        #expect(on(id).count == 2)
    }

    @Test func undoLeavesNothingAndStopCanBeTakenBack() async {
        let id = row(); net(hit("a.example", "T3", 9000))
        await app.shop.runLook(id)
        let back = app.shop.stopWatch(id)
        #expect(w(id).state == "stopped" && app.store.watched.isEmpty)
        back()
        #expect(app.store.watched.count == 1)
        app.shop.undoWatch(id)
        #expect(app.store.priceWatches.isEmpty && app.store.allShopWatches.isEmpty)
        await app.shop.runLook(id)
        #expect(app.store.allShopWatches.isEmpty)
    }

    /// Undo while Caboose looks: the look that ends later writes nothing back. A look that the phone cut short goes on later.
    @Test func anUndoneLookWritesNothingAndACutOneGoesOn() async throws {
        let (reading, started) = AsyncStream<Void>.makeStream(), (gate, go) = AsyncStream<Void>.makeStream(), found = hit("a.example", "T3", 9000)
        app.shop.watchNet = .init(open: { _ in .failure(.failed) }, find: { words, _ in
            started.yield()
            for await _ in gate {}
            return .found(.init(name: words, picks: [found], doubts: [], read: 1))
        }, closed: { _ in false })
        let id = app.shop.startWatch("Orrin T3"), work = try #require(app.shop.watchJobs[id])
        for await _ in reading { break }
        #expect(w(id).fault == WatchRules.stopped && app.shop.watchLive[id] != nil && app.shop.lookInShops(id) == nil, "one look at a time")
        app.shop.undoWatch(id); go.finish(); await work.value
        #expect(app.store.priceWatches.isEmpty && app.store.allShopWatches.isEmpty && app.shop.watchLive.isEmpty)
        net(found)
        let cut = row()
        app.shop.resumeWatches()
        await app.shop.lookDone(cut)
        #expect(on(cut).count == 1 && w(cut).fault == "")
    }

    @Test func addOneTakesALinkOrANameAndSaysWhyNot() async {
        let id = row(); net(hit("a.example", "T3", 9000))
        await app.shop.runLook(id)
        #expect(await app.shop.addOwnPage(id, "https://b.example/t3") == nil && on(id).count == 2)
        #expect(await app.shop.addOwnPage(id, "https://b.example/t3") == "That page is already watched here.")
        #expect(await app.shop.addOwnPage(id, "https://b.example/noprice") == WatchFaults.link(.noPrice))
        net(hit("c.example", "T3 grey", 8000))
        #expect(await app.shop.addOwnPage(id, "T3 grey") == nil && on(id).count == 3)
        net()
        #expect(await app.shop.addOwnPage(id, "T3 blue") == "No new shop with a price found for T3 blue.")
        net(refused: true)
        #expect(await app.shop.addOwnPage(id, "T3 blue") == WatchFaults.refused)
        for i in 4...10 { _ = await app.shop.addOwnPage(id, "https://s\(i).example/t3") }
        #expect(await app.shop.addOwnPage(id, "https://last.example/t3") == WatchFaults.full && on(id).count == WatchRules.most)
    }

    /// One search a day over all watches, and only for one whose turn it is.
    @Test func oneSearchADayForOneWatch() async throws {
        net()
        let a = row("Orrin T3"), b = row("Tern NV2")
        for id in [a, b] { await app.shop.runLook(id) }
        w(a).nextDay = day(0); w(b).nextDay = day(-1)
        var asked: [String] = []
        let search: @MainActor (String) async throws -> WebFound = { asked.append($0); throw SearchRefused() }
        await app.shop.findMore(search: search); await app.shop.findMore(search: search)
        #expect(asked.count == 1 && asked[0].hasPrefix("Tern NV2") && w(b).fault == WatchRules.silent && w(b).nextDay == day(1))
        app.defaults.removeObject(forKey: ShopDesk.searchDayKey)
        await app.shop.findMore(search: search)
        #expect(asked.last?.hasPrefix("Orrin T3") == true)
        // Not while the watches are paused.
        app.defaults.removeObject(forKey: ShopDesk.searchDayKey); w(a).nextDay = day(0); app.store.shopPage(for: folder)?.paused = true
        await app.shop.findMore(search: search)
        #expect(asked.count == 2)
    }

    private func checked(_ id: UUID, _ cents: [String: Int], daysAgo: Int = 0, only: Bool = false) {
        for p in on(id) {
            guard let c = cents[p.host] else { continue }
            let last = only ? [] : p.prices
            p.prices = last + [ShopPrice(id: last.count + 1, at: .now.addingTimeInterval(Double(-daysAgo) * 86_400), cents: c, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page")]
        }
    }

    /// 5 percent under its lowest price is told once, with the item's price in Your turn and the notice, and opening the watch takes it off.
    @Test func aDropIsToldOnceAndLookedAtOnce() async throws {
        one.withLock { $0 = 0.1 }
        let id = row("Glass teapot with a warmer")
        net(hit("a.example", "Teapot Alma", 3950), hit("b.example", "Teapot Fjord", 6200))
        await app.shop.runLook(id)
        #expect(w(id).kind == WatchRules.each)
        checked(id, ["a.example": 3950, "b.example": 6200], daysAgo: 8, only: true)
        checked(id, ["a.example": 3800, "b.example": 6200])
        app.shop.judge(w(id))
        #expect(app.store.openDeals.isEmpty, "4 percent is no news")
        checked(id, ["a.example": 3150, "b.example": 5700])
        app.shop.judge(w(id)); app.shop.judge(w(id))
        let told = ShopDesk.told(app.store, app.store.openDeals), big = try #require(told.first.flatMap { WatchRules.biggest($0.all, { $0.told }) })
        #expect(told.count == 1 && told[0].all.count == 2 && plain(WatchRules.turnTitle(big.told)) == "Cheaper: Teapot Alma, 31.50 €")
        app.shop.watchLooked(id)
        #expect(app.store.openDeals.isEmpty)
    }

    /// What the page does not state waits for the person, and its row says so after they took it too.
    @Test func aSizeNobodyCheckedDoesNotStartByItself() async throws {
        let id = row("Halden Air 44")
        net(hit("a.example", "Halden Air", 9000, note: "Size not checked"))
        await app.shop.runLook(id)
        let s = try #require(app.shop.watchState(id)), one = try #require(s.doubts.first)
        #expect(on(id).isEmpty && s.shows(live: false, searchOn: true) == .doubt && s.doubts.map(\.note) == ["Size not checked"])
        #expect(app.shop.keepPage(one) != nil && on(id).map(\.note) == ["Size not checked"])
        // The same for one that the person looks for by its name.
        net(hit("b.example", "Halden Air", 9000, note: "Size not checked"))
        #expect(await app.shop.addOwnPage(id, "Halden Air 45") == WatchFaults.unsure)
        #expect(app.shop.watchState(id).map { [$0.on.count, $0.doubts.count] } == [1, 1])
    }

    /// A price in dollars is reached in dollars only, and the page says when no shop has them.
    @Test func aPriceInDollarsIsNotComparedWithEuros() async throws {
        let id = row(target: 15000, currency: "USD")
        net(hit("a.example", "T3", 16000))
        await app.shop.runLook(id)
        checked(id, ["a.example": 16000], daysAgo: 1, only: true)
        checked(id, ["a.example": 14000]); app.shop.judge(w(id))
        #expect(app.store.openDeals.isEmpty && app.shop.watchState(id)?.apart == ["EUR"])
        net(hit("b.example", "T3", 15900, currency: "USD"))
        _ = await app.shop.addOwnPage(id, "T3 US")
        let s = try #require(app.shop.watchState(id))
        #expect(s.best?.host == "b.example" && s.apart.isEmpty, "the shop in dollars leads")
        let copy = try JSONEncoder().encode(try #require(ShopCopy.of(app.store)))
        try JSONDecoder().decode(ShopCopy.self, from: copy).restore(into: app.store, folders: app.store.folders)
        #expect(app.store.priceWatches.map(\.targetCurrency) == ["USD"], "a backup keeps it")
    }

    @Test func aPriceOfThePersonIsTheOnlyMarkOnceItIsSet() async {
        let id = row(target: 9000); net(hit("a.example", "T3", 9900))
        await app.shop.runLook(id)
        checked(id, ["a.example": 9900], daysAgo: 1, only: true)
        checked(id, ["a.example": 9100]); app.shop.judge(w(id))
        #expect(app.store.openDeals.isEmpty)
        checked(id, ["a.example": 8990]); app.shop.judge(w(id))
        #expect(app.store.openDeals.map(\.verdict) == [ShopDeal.mark])
        let words = WatchRules.notice(ShopDesk.told(app.store, app.store.openDeals).flatMap(\.all).map(\.told))
        #expect(plain(words.title) == "Orrin T3 headphones, black: 89.90 €")
    }

    /// The watches of an earlier release: a group of pages is one watch, a page alone one more, and a second start changes nothing.
    @Test func watchesOfAnEarlierReleaseGoOn() throws {
        let first = ShopWatch(folderId: folder, url: "https://a.example/t3", host: "a.example", title: "T3", markCents: 9000), second = ShopWatch(folderId: folder, url: "https://b.example/t3", host: "b.example", title: "T3 black", markCents: 9000)
        first.groupId = first.id; second.groupId = first.id
        let alone = ShopWatch(folderId: folder, url: "https://c.example/socks", host: "c.example", title: "Socks", currency: "USD", etag: "x")
        let sources = [("page", 0), ("browser", 3000), ("same", 0), ("model", 3000), ("same", 3000), ("page", 499), ("same", 499)]
        alone.prices = sources.enumerated().map { ShopPrice(id: $0.offset + 1, at: .now, cents: 900, deliveryCents: $0.element.1, listCents: -1, currency: "USD", source: $0.element.0) }
        for x in [first, second, alone] { app.store.context.insert(x) }
        let gift = ShopGift(folderId: folder, occasion: ShopGift.birthday, title: "Mia's birthday", day: "2027-01-16", eventKey: "m", person: "Mia", idea: "Socks"); gift.watchId = alone.id
        app.store.context.insert(gift)
        app.store.settleWatches(); app.store.settleWatches()
        #expect(app.store.priceWatches.count == 2 && on(first.id).count == 2 && w(first.id).targetCents == 9000 && !w(first.id).more && w(first.id).kind == WatchRules.one)
        #expect(alone.groupId.map { w($0).name } == "Socks" && gift.watchId == alone.groupId)
        // A model may have read a day as the price of delivery, so that page is read again in full, and what it said is not known. Its
        // copies on days without a change, and what the browser gave, can have it too. What the shop's data said stays.
        #expect(alone.prices.map(\.deliveryCents) == [0, -1, -1, -1, -1, 499, 499] && alone.takesUsed == -1)
        #expect(alone.groupId.map { w($0).targetCurrency } == "USD" && alone.etag == "" && first.etag == "")
    }

    /// The same sum with its true delivery is no drop.
    @Test func whatAModelReadAsDeliveryIsForgotten() throws {
        let page = ShopWatch(folderId: folder, url: "https://a.example/p", host: "a.example", title: "T3", markCents: 5000)
        let then = Date.now.addingTimeInterval(-86_400)
        page.prices = [ShopPrice(id: 1, at: then.addingTimeInterval(-8 * 86_400), cents: 4399, deliveryCents: 3000, listCents: -1, currency: "EUR", source: "model"), ShopPrice(id: 2, at: then, cents: 4399, deliveryCents: 3000, listCents: -1, currency: "EUR", source: "same")]
        app.store.context.insert(page)
        // As a backup from an earlier release has it.
        var copy = try #require(ShopCopy.of(app.store)); copy.priceWatches = nil
        copy.restore(into: app.store, folders: app.store.shelf)
        let kept = try #require(app.store.allShopWatches.first), watch = try #require(app.store.priceWatches.first)
        #expect(kept.prices.map(\.deliveryCents) == [-1, -1])
        for target in [5000, -1] { for delivery in [499, 0] {
            watch.targetCents = target
            kept.prices.append(ShopPrice(id: kept.prices.count + 1, at: .now, cents: 4399, deliveryCents: delivery, listCents: -1, currency: "EUR", source: "page")); app.shop.judge(watch)
            #expect(app.store.allShopDeals.isEmpty, "\(target) \(delivery)")
        } }
    }

    /// The watch knows if it takes a used one, and a drop names the page when it sells something else than was asked.
    @Test func aDropNamesThePageWhenItSellsSomethingElse() async throws {
        var used = hit("b.example", "Halden GSR 12V-15", 9900); used.takesUsed = 1
        net(hit("a.example", "Halden GSR 12V-15 drill set, 39 pieces", 9900), used)
        let id = row("Halden GSR 12V-15", target: 9000); await app.shop.runLook(id)
        let page = try #require(on(id).first { $0.host == "a.example" })
        #expect(on(id).first { $0.host == "b.example" }?.takesUsed == 1)
        page.prices = [ShopPrice(id: 1, at: .now.addingTimeInterval(-86_400), cents: 9900, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page"), ShopPrice(id: 2, at: .now, cents: 8990, deliveryCents: 0, listCents: -1, currency: "EUR", source: "page")]
        for p in on(id) where p.id != page.id { p.state = ShopWatch.out }
        app.shop.judge(w(id))
        #expect(ShopDesk.told(app.store, app.store.openDeals).flatMap(\.all).map(\.told.page) == ["Halden GSR 12V-15 drill set, 39 pieces"])
    }

    /// A chat gives the watch at once with its card, waits for the look, and says what is watched. Taken back meanwhile, nothing is.
    @Test func aSentenceStartsTheWatchWithItsCard() async throws {
        net(hit("a.example", "T3", 9000), hit("b.example", "T3", 9100))
        let m = ChatModel(app), args = try #require(Arguments(#"{"action":"watch","name":"Orrin T3 for Müller","mark":"80 EUR"}"#))
        var drawn: [FactCard] = [], acted = 0
        let said = try await m.shopAction(args, show: { drawn.append($0); #expect(app.store.allShopWatches.isEmpty, "the card is there before the look") }) { acted += 1 }
        #expect(plain(said) == #"The watch "Orrin T3 for Müller" has started. Caboose looks once a day. Now: 90 € at A, the cheapest of 2 shops. The user hears when one costs 80 € or less."#, "\(said)")
        #expect(drawn.map(\.state) == [FactCard.set] && acted == 1 && w(app.store.priceWatches[0].id).targetCents == 8000)
        let taken = try await m.shopAction(args, show: { c in if c.state == FactCard.set { app.shop.undoWatch(UUID(uuidString: c.ref)!) }; drawn.append(c) })
        #expect(taken == "The user took the watch back. Nothing is watched." && drawn.last?.state == FactCard.out && app.store.priceWatches.count == 1)
    }

    /// A card is found by the moment its watch began, since a backup gives the watch another id.
    @Test func aCardFindsItsWatchAfterABackup() async throws {
        net(hit("a.example", "T3", 9000))
        let id = row(); await app.shop.runLook(id)
        var card = FactCard(FactCard.watch, at: w(id).createdAt); card.ref = UUID().uuidString
        #expect(app.shop.watch(of: card)?.watch.id == id)
        card.at += 1
        #expect(app.shop.watch(of: card) == nil)
    }
}
