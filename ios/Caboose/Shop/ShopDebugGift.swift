#if DEBUG
import Foundation

/// Your shopping with one gift idea for each state of its own page (`gift_page`), and the same without web search (`gift_page_off`).
/// Invented people, shops and products, and a web search that finds nothing.
@MainActor enum ShopDebugGift {
    static func apply(_ mode: String, _ app: AppModel, router: Router) -> Bool {
        guard mode == "gift_page" || mode == "gift_page_off" else { return false }
        app.find = { _ in WebFound(hits: []) }
        app.shop.draw = { _ in nil }
        let shopping = app.shop.openOrCreateShopping()
        app.store.shopPage(for: shopping.id)?.findAsked = 1
        let today = Day(.now, .current), now = Moment(today, 14 * 60 + 30).date().milliseconds, old = now - 5 * 86_400_000
        let bday = Day("\(today.year)-01-16")! < today ? "\(today.year + 1)-01-16" : "\(today.year)-01-16"
        var order = 0.0
        @discardableResult func idea(_ name: String, _ look: GiftLook? = nil, price: String = "30 to 70 EUR", link: String = "", state: String = ShopGift.idea) -> UUID {
            order += 1
            let g = ShopGift(folderId: shopping.id, occasion: ShopGift.birthday, title: "Mia's birthday", day: bday, eventKey: "cal1:mia", idea: name, price: price, link: link, state: state,
                createdAt: Date.now.addingTimeInterval(order - 100), look: look?.encode() ?? "")
            app.store.context.insert(g)
            return g.id
        }
        func p(_ name: String, _ host: String, _ cents: Int, _ delivery: Int, doubt: Bool = false, at: Int? = nil) -> GiftProduct {
            GiftProduct(name: name, host: host, url: "https://\(host)/p", cents: cents, delivery: delivery, at: at ?? now, doubt: doubt)
        }
        let alma = p("Teapot Alma 1.2 l, glass, with a warmer", "teehausnord.example", 3690, 0), fjord = p("Teapot Fjord with a warmer", "kanneundkrug.example", 3950, 490)
        let lumi = p("Glass teapot Lumi 1.5 l and warmer", "millstreet.example", 4800, -1)
        let doubts = [p("Tea warmer without a pot, steel", "copperlane.example", 1990, 390, doubt: true), p("Teapot Alma 0.6 l", "teapoint.example", 2450, 0, doubt: true)]
        func look(_ words: String, at: Int? = nil, _ found: [GiftProduct] = [], read: Int = 0, fault: String = "", kept: GiftProduct? = nil, keptFault: String = "", bought: GiftProduct? = nil, byHand: Bool = false) -> GiftLook {
            GiftLook(words: words, at: found.isEmpty && kept == nil ? 0 : at ?? now, found: found, read: read, tried: now, fault: fault, kept: kept, keptFault: keptFault, bought: bought, boughtAt: bought == nil ? 0 : now, byHand: byHand)
        }
        let link = "https://millstreet.example/p"
        if mode == "gift_page_off" {
            app.settings.searchOff = Set(SearchTable.freeOrder.map(\.id) + [SearchKind.wikipedia.id])
            idea("Glass teapot with a warmer")
            idea("Glass teapot Lumi", look("glass teapot lumi", kept: lumi), link: link)
        } else {
            idea("Glass teapot with a warmer", look("glass teapot with a warmer", [alma, fjord, lumi] + doubts, read: 9))
            idea("Linen apron", price: "45 EUR")
            let knife = idea("Bread knife with an olive wood handle", look("bread knife", [fjord], read: 3))
            // The row itself: at the start the phone takes no background check yet, which a watch by the desk asks for.
            let watch = ShopWatch(folderId: shopping.id, url: "https://millstreet.example/knife", host: "millstreet.example", title: "Bread knife Olive", currency: "EUR", markCents: -1, state: "on", createdAt: .now, checkedAt: .now)
            watch.prices = [ShopPrice(id: 1, at: .now, cents: 4400, deliveryCents: -1, listCents: -1, currency: "EUR", source: "page")]
            app.store.context.insert(watch); app.store.shopGift(knife)?.watchId = watch.id
            idea("Merino hiking socks", look("merino socks", [fjord], bought: p("Merino socks, grey, 37 to 39", "fjellbrook.example", 1950, 0)), state: ShopGift.bought)
            idea("Harbour Lanterns board game", look("board game", bought: p("Harbour Lanterns", "bytehaus.example", 2900, 0)), state: ShopGift.given)
            idea("Star map of her birthday", price: "")
            idea("Rain cape for the bike", look("rain cape", at: old, [p("Rain cape", "birchlane.example", 4800, 0, at: old)], read: 4, fault: GiftLook.silent))
            let first = idea("Wooden chess set"); app.shop.giftLive[first] = .init(words: "wooden chess set", read: 5, pages: 9)
            let second = idea("Blue teapot", look("teapot", [alma, fjord], read: 6)); app.shop.giftLive[second] = .init(words: "glass teapot blue", read: 5, pages: 9)
            idea("Tea warmer of steel", look("tea warmer", doubts, read: 4))
            idea("Glass teapot Lumi", look("glass teapot lumi", [alma, fjord], read: 5, kept: lumi), link: link)
            idea("Copper milk pan", look("copper milk pan", [alma, fjord], read: 5, keptFault: "noprice", byHand: true), link: link)
            var before = lumi; before.at = old
            idea("Stoneware teapot", look("stoneware teapot", [alma, fjord], read: 5, kept: before, keptFault: "noanswer"), link: link)
            idea("Cooking class for two", state: ShopGift.bought)
            idea("Something for the garden", look("something for the garden", fault: GiftLook.broad))
            idea("Moss green wool socks", look("moss green wool socks", read: 8, fault: GiftLook.nothing))
            idea("Folding bird guide", look("folding bird guide", fault: GiftLook.silent))
            idea("Brass desk lamp", look("brass desk lamp", fault: GiftLook.stopped))
        }
        try? app.store.context.save()
        router.path = [.folder(shopping.id)]
        return true
    }
}
#endif
