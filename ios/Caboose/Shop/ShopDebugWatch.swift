#if DEBUG
import Foundation

/// The states of a price watch, each with invented shops. The same as on Android.
extension ShopDebug {
    static let watchModes: Set = ["shops", "items", "watch_cheaper", "watch_none", "watch_silent", "watch_off", "watch_doubt", "watch_broad", "watch_link", "watch_apart", "watches", "watch_card", "watch_card_looking", "draft"]

    /// One shop of a watch. `cents`: a price for each check, one a day, the last of today.
    struct SeedShop {
        var host: String, title: String, cents: [Int], delivery = -1, state = "on", newDays = 0, note = ""
        init(_ host: String, _ title: String, _ cents: [Int], _ delivery: Int = -1, _ state: String = "on", newDays: Int = 0, note: String = "") {
            self.host = host; self.title = title; self.cents = cents; self.delivery = delivery; self.state = state; self.newDays = newDays; self.note = note
        }
        var url: String { "https://\(host)/p/\(title.lowercased().replacing(/[^a-z0-9]+/, with: "-"))" }
    }

    @discardableResult static func seedWatch(_ app: AppModel, _ folder: UUID, _ name: String, _ kind: String, _ shops: [SeedShop], now: Date, set: (PriceWatch) -> Void = { _ in }) -> PriceWatch {
        func ago(_ days: Int) -> Date { now.addingTimeInterval(-300 - Double(days) * 86_400) }
        let began = ago((shops.map(\.cents.count).max() ?? 1) - 1).addingTimeInterval(-300)
        let w = PriceWatch(folderId: folder, name: name, words: name, kind: kind, createdAt: began)
        w.lookedAt = ago(0); w.nextDay = Day(now, .current).plus(days: 5).iso
        set(w)
        app.store.context.insert(w)
        for x in shops {
            let page = ShopWatch(folderId: folder, url: x.url, host: x.host, title: x.title, state: x.state, createdAt: began, checkedAt: ago(0), groupId: w.id, orderId: w.orderId, unit: w.unit, foundAt: x.newDays > 0 ? ago(x.newDays) : nil, note: x.note)
            page.prices = x.cents.enumerated().map { ShopPrice(id: $0 + 1, at: ago(x.cents.count - 1 - $0), cents: $1, deliveryCents: x.delivery, listCents: -1, currency: "EUR", source: "page") }
            app.store.context.insert(page)
        }
        app.shop.judge(w, now: now)
        try? app.store.context.save()
        return w
    }
    private static func steady(_ c: Int, _ days: Int = 12) -> [Int] { Array(repeating: c, count: days) }
    private static let headphones = [
        SeedShop("pixelmarkt.example", "Orrin T3 headphones, black", steady(9900, 4) + steady(9400, 4) + steady(8990, 4), 0),
        SeedShop("bytehaus.example", "Orrin T3 over-ear, black", steady(9250), 490),
        SeedShop("voltwerk.example", "ORRIN T3 black", steady(9900), 0),
    ]
    private static let teapots = [
        SeedShop("teehaus.example", "Teapot Alma, glass, 1 l, with warmer", steady(3690, 9), 0),
        SeedShop("kanneundkrug.example", "Glass teapot Fjord, 1.2 l, with warmer", steady(3950, 9), 490),
        SeedShop("millstreet.example", "Teapot set Lumi, glass, candle warmer", steady(4800, 9)),
        SeedShop("harbourhome.example", "Teapot Iva, glass, 1 l, warmer", [5400, 5400], 0, newDays: 2),
    ]
    private static let unsure = [
        SeedShop("copperlane.example", "Tea warmer, steel, for all pots", [1990], 390, ShopWatch.doubt),
        SeedShop("littlefern.example", "Glass teapot Runa, 0.8 l", [2450], 0, ShopWatch.doubt, note: "Size not checked"),
    ]

    static func seedWatches(_ app: AppModel, _ router: Router, _ mode: String, now: Date) {
        let id = app.shop.openOrCreateShopping().id, today = Day(now, .current)
        let drive = "Orrin T3 headphones, black", pot = "Glass teapot with a warmer"
        func show(_ w: PriceWatch) { router.path = [.folder(id), .watch(w.id)] }
        func bare(_ name: String, _ fault: String, _ shops: [SeedShop] = [], read: Int = 0, link: String = "") {
            show(seedWatch(app, id, name, "", shops, now: now) { $0.fault = fault; $0.read = read; $0.link = link; $0.more = link.isEmpty; $0.empty = 1; $0.nextDay = today.plus(days: 1).iso })
        }
        switch mode {
        case "shops": show(seedWatch(app, id, drive, WatchRules.one, headphones, now: now))
        // A price in dollars where all shops have euros, a shop that does not state the colour, and one that sells more than was asked.
        case "watch_apart":
            var shops = headphones
            shops[0].title = "Orrin T3 headphones, black, with case, cable and stand"
            shops[1].title = "Orrin T3 over-ear"; shops[1].delivery = -1; shops[1].note = "Colour not checked"
            show(seedWatch(app, id, drive, WatchRules.one, shops, now: now) { $0.targetCents = 15_000; $0.targetCurrency = "USD" })
        case "items": show(seedWatch(app, id, pot, WatchRules.each, teapots + unsure, now: now))
        case "watch_cheaper":
            show(seedWatch(app, id, pot, WatchRules.each, [
                SeedShop("teehaus.example", "Teapot Alma, glass, 1 l, with warmer", steady(3690, 9), 0),
                SeedShop("kanneundkrug.example", "Glass teapot Fjord, 1.2 l, with warmer", steady(3950, 8) + [3150], 490),
                SeedShop("millstreet.example", "Teapot set Lumi, glass, candle warmer", steady(4800, 8) + [4200]),
                SeedShop("birchlane.example", "Teapot Vera, 1.5 l, steel warmer", steady(6200, 8) + [5700], 0),
            ] + (1...6).map { SeedShop("shop\($0).example", "Teapot No. \($0), glass", steady(6000 + $0 * 100, 9), 0) }, now: now))
        case "watch_none": bare("Hand-blown glass teapot, 3 l", WatchRules.nothing, read: 8)
        case "watch_silent": bare(drive, WatchRules.silent)
        case "watch_off":
            app.settings.searchOff = Set(SearchTable.freeOrder.map(\.id) + [SearchKind.wikipedia.id])
            bare(drive, WatchRules.off)
        case "watch_doubt": bare("Teapot with a warmer", WatchRules.nothing, unsure, read: 6)
        case "watch_broad": bare("Something for the kitchen", WatchRules.broad)
        case "watch_link": bare("Pixelmarkt", "noanswer", link: "https://pixelmarkt.example/orrin-t3")
        case "watches":
            seedWatch(app, id, "Rain cape, blue, size M", WatchRules.each, [4800, 5200, 5900, 6100, 7400].enumerated().map { SeedShop("tidewear\($0).example", "Rain cape No. \($0)", [$1, $1], 0) }, now: now)
            seedWatch(app, id, drive, WatchRules.one, headphones, now: now)
            let looking = seedWatch(app, id, "Merino socks for Müller, size 42", "", [], now: now)
            app.shop.watchLive[looking.id] = .init(read: 4, pages: 9)
            let ofGift = seedWatch(app, id, pot, WatchRules.each, teapots, now: now)
            let gift = ShopGift(folderId: id, occasion: ShopGift.birthday, title: "Mia's birthday", day: today.plus(days: 21).iso, eventKey: "seed-mia", person: "Mia", idea: pot)
            gift.look = GiftLook(tried: now.milliseconds, own: true).encode(); gift.watchId = ofGift.id
            app.store.context.insert(gift)
            router.path = [.folder(id)]
        case "watch_card", "watch_card_looking":
            let w = seedWatch(app, id, drive, WatchRules.one, mode == "watch_card" ? headphones.map { var x = $0; x.cents = [x.cents.last!]; return x } : [], now: now)
            if mode == "watch_card_looking" { app.shop.watchLive[w.id] = .init(read: 4, pages: 9) }
            var card = FactCard(FactCard.watch, at: w.createdAt)
            card.title = drive; card.ref = w.id.uuidString; card.state = FactCard.set
            var step = Step(id: "w", tool: ShopTool.name, arguments: "{}", state: .done)
            step.card = card
            let chat = seedChat(app, "Headphones", "Tell me when the Orrin T3 headphones in black get cheaper", now)
            let reply = Entry(order: 1, role: .assistant, text: "Done. I look at the 3 shops once a day and tell you when the price drops.")
            reply.steps = [step]; reply.chat = chat
            app.store.context.insert(reply)
            router.open(router.model(chat))
        default:
            let chat = seedChat(app, "Headphones", "Watch the Orrin T3 headphones", now)
            let first = headphones[0], picks = headphones.map { ShopDraftNote.Pick(host: $0.host, url: $0.url, title: $0.title, cents: $0.cents.last!, deliveryCents: $0.delivery) }
            let note = ShopDraftNote(title: "Orrin T3 headphones", product: "Orrin T3 headphones", url: first.url, host: first.host, picks: picks, at: Int64(now.milliseconds))
            let entry = Entry(order: 1, role: .assistant, kind: .shopDraft, text: note.encode())
            entry.chat = chat
            app.store.context.insert(entry)
            router.open(router.model(chat))
        }
        try? app.store.context.save()
    }

    private static func seedChat(_ app: AppModel, _ title: String, _ asked: String, _ now: Date) -> Chat {
        let chat = Chat(title: title, system: "")
        app.store.context.insert(chat)
        let user = Entry(order: 0, role: .user, text: asked)
        user.chat = chat; user.created = now.addingTimeInterval(-60)
        app.store.context.insert(user)
        return chat
    }
}
#endif
