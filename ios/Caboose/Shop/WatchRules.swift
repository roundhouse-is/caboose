import Foundation

/// The rules of a price watch, the same as on Android: the shared cases are in price-watch.json. A total is the price with delivery where
/// the shop states it. See docs/design/watch-by-one-tap.md.
nonisolated enum WatchRules {
    /// Pages that Caboose picks by itself, and with those the person adds.
    static let picks = 6, most = 10
    /// How far under the lowest price a price has to fall, in percent, when the person named none.
    static let percent = 5
    /// Days of record before a price can be the lowest.
    static let recordDays = 7

    // MARK: One product, or a kind of thing

    static let one = "one", each = "each"
    /// Also in WatchRules.kt.
    static let kindQuestion = "Do the person's words name one exact product, so that every shop would sell the very same thing for them? " +
        "A model name or a product name with its maker is exact. A kind of thing with its colour, size or material is not exact, because shops sell many different ones. Answer yes or no."
    static let wideQuestion = "Do the words name only a very wide kind of thing, so that shops would show many quite different things for them? " +
        "Something for the kitchen is wide. A blue rain cape in size M is not. Answer yes or no."
    static let sure = 0.6

    /// `chance` that the words name one exact product. Nil: nobody answered, and each find stands for itself.
    static func kind(_ chance: Double?) -> String { chance.map { $0 >= sure ? one : each } ?? "" }

    // MARK: What counts as a drop

    /// One check of a page. `item`, the price without delivery, is what stands on the page. `sent`: the shop stated the delivery, so that
    /// `total` has it. `sold`: the shop said that it is sold out.
    struct Check: Equatable, Sendable {
        var day: String, total: Int, sold = false, item: Int, sent = true, currency = "EUR"
        init(day: String, total: Int, sold: Bool = false, item: Int? = nil, sent: Bool = true, currency: String = "EUR") {
            self.day = day; self.total = total; self.sold = sold; self.item = item ?? total; self.sent = sent; self.currency = currency
        }
        /// What is compared with `other`: the sum with delivery only when both have it.
        func beside(_ other: Check) -> Int { sent && other.sent ? total : item }
    }
    /// A watched page with its checks, the newest last. `told`: the totals of its earlier drops. `void`: the shop's own record denies the discount.
    struct Page: Equatable, Sendable { var id: String, checks: [Check], told: [Int] = [], void = false }
    /// `low`: the price without delivery of the lowest check before this one. `price`: it reached the price of the person.
    /// `sent`: its total has the delivery.
    struct Drop: Equatable, Sendable { var id: String, total: Int, low: Int, price: Bool, sent = true }

    /// The pages that got cheaper with the check of `today`. One product is compared with the lowest price at any of its shops, and is told
    /// at the cheapest one. Of a kind of thing each item is compared with itself. With a `target` of the person only that counts, and only
    /// for pages in its `currency`. Prices in two currencies are never compared.
    static func drops(_ kind: String, _ pages: [Page], target: Int, today: String, currency: String = "EUR") -> [Drop] {
        var units: [[Page]] = []
        for p in pages {
            if kind == one, let i = units.firstIndex(where: { $0[0].checks.last?.currency == p.checks.last?.currency }) { units[i].append(p) } else { units.append([p]) }
        }
        return units.compactMap { unit($0, target, today, currency) }
    }

    private static func unit(_ pages: [Page], _ target: Int, _ today: String, _ currency: String) -> Drop? {
        func fresh(_ p: Page) -> Bool { p.checks.last?.day == today }
        guard let best = pages.filter({ fresh($0) && $0.checks.last?.sold == false && !$0.void }).min(by: { $0.checks.last!.total < $1.checks.last!.total }), let now = best.checks.last else { return nil }
        func before(_ p: Page) -> [Check] { (fresh(p) ? Array(p.checks.dropLast()) : p.checks).filter { !$0.sold && $0.currency == now.currency } }
        let earlier = pages.flatMap(before)
        guard let low = earlier.min(by: { $0.beside(now) < $1.beside(now) }), !pages.contains(where: { $0.told.contains(now.total) }) else { return nil }
        if target >= 0 {
            let was = pages.compactMap { before($0).last?.beside(now) }.min() ?? Int.max
            return now.currency == currency && now.total <= target && was > target ? Drop(id: best.id, total: now.total, low: low.item, price: true, sent: now.sent) : nil
        }
        guard let since = earlier.map(\.day).min().flatMap(Day.init), let here = Day(today), since.days(to: here) >= recordDays else { return nil }
        return earlier.allSatisfy { now.beside($0) * 100 <= $0.beside(now) * (100 - percent) } ? Drop(id: best.id, total: now.total, low: low.item, price: false, sent: now.sent) : nil
    }

    /// The currency in which the pages of a watch are compared: that of the person's price, else that of most `pages`.
    static func unit(target: String, _ pages: [String]) -> String {
        if !target.isEmpty { return target }
        var best = "", most = 0
        for c in pages { let n = pages.count { $0 == c }; if n > most { best = c; most = n } }
        return best
    }

    // MARK: The words of the notice

    /// What a notice says of a drop, in prices without delivery, as the page of the shop has them. `low` is -1 when there is none to name,
    /// `target` the price of the person or -1, `piece` the unit of a pack that got cheaper. `sent`: the shop stated the delivery. `page`: the page's own title, see `title`.
    struct Told: Equatable, Sendable { var name: String, shop: String, price: Int, low: Int, currency = "EUR", target = -1, piece = "", sent = true, page = "" }

    /// The drop that a notice and a row name: the one that fell most, as a share of its own lowest price.
    static func biggest<X>(_ all: [X], _ of: (X) -> Told) -> X? {
        var best: X?, most = -1.0
        for x in all {
            let t = of(x), fell = t.low > t.price ? Double(t.low - t.price) / Double(t.low) : 0
            if fell > most { best = x; most = fell }
        }
        return best
    }

    private static let counts = ["One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten"]
    private static let nameRoom = 45, pageRoom = 100

    /// A name short enough that the price behind it is seen.
    static func short(_ name: String, _ most: Int = nameRoom) -> String {
        guard name.count > most else { return name }
        let cut = name.prefix(most), whole = cut.lastIndex(of: " ").map { cut[..<$0] } ?? cut
        return String(whole.reversed().drop { " ,;-".contains($0) }.reversed()) + "..."
    }

    /// The `title` of a shop's page when it is not the name that was `asked` for, since the shop may sell more or less than that.
    static func title(asked: String, title: String, host: String) -> String {
        func signs(_ s: String) -> String { s.lowercased().filter { $0.isLetter || $0.isNumber } }
        return signs(title).isEmpty || signs(title) == signs(asked) || title.lowercased() == host.lowercased() ? "" : title
    }

    static func notice(_ all: [Told]) -> (title: String, body: String) {
        guard let d = biggest(all, { $0 }) else { return ("", "") }
        let why = !d.piece.isEmpty ? " Cheaper per \(d.piece) than last time."
            : d.low > d.price ? " Its lowest price until now was \(money(d.low, d.currency))."
            : d.target >= 0 ? " You asked for \(money(d.target, d.currency)) or less." : ""
        let n = all.count - 1
        let more = n == 0 ? "" : n == 1 ? " One more item got cheaper." : " \(n <= counts.count ? counts[n - 1] : "\(n)") more items got cheaper."
        return ("\(short(d.name)): \(money(d.price, d.currency))", "At \(d.shop)\(d.page.isEmpty ? "" : " as \"\(short(d.page, pageRoom))\"")\(d.target >= 0 && !d.sent ? ", delivery not stated" : "").\(why)\(more)")
    }
    static func money(_ cents: Int, _ currency: String = "EUR") -> String { FoodRides.money(cents, currency) }

    /// The row of a watch in Your turn, for its biggest drop.
    static func turnTitle(_ d: Told) -> String { "Cheaper: \(short(d.name)), \(money(d.price, d.currency))" }

    // MARK: Which finds are watched

    struct Find: Equatable, Sendable { var url: String, total: Int, closed = false }

    /// The finds that are watched when `have` pages are already: those whose site allows a daily check first, then the cheapest.
    static func choose(_ finds: [Find], have: Int) -> [String] {
        finds.enumerated().sorted { ($0.element.closed ? 1 : 0, $0.element.total, $0.offset) < ($1.element.closed ? 1 : 0, $1.element.total, $1.offset) }.prefix(max(0, picks - have)).map(\.element.url)
    }

    // MARK: Looking for more

    static let found = "found", nothing = "nothing", refused = "refused"

    /// The day of the next look and how many looks in a row found nothing.
    static func next(_ outcome: String, empty: Int, today: Day) -> (day: String, empty: Int) {
        switch outcome {
        case found: (today.plus(days: 7).iso, 0)
        case nothing: (today.plus(days: empty == 0 ? 1 : 7).iso, empty + 1)
        default: (today.plus(days: 1).iso, empty)
        }
    }

    /// A watch that may look for more. `bare`: it has no page. `gap`: a page of it is gone since its last look.
    struct Waits: Equatable, Sendable { var id: String, next: String, bare = false, gap = false }

    /// The one watch whose turn it is, or empty. A page that is gone does not wait for the week to end.
    static func turn(_ all: [Waits], today: String) -> String {
        all.enumerated().filter { $0.element.gap || $0.element.next <= today }
            .min { a, b in (a.element.bare || a.element.gap ? 0 : 1, a.element.next, a.offset) < (b.element.bare || b.element.gap ? 0 : 1, b.element.next, b.offset) }?.element.id ?? ""
    }

    /// A page that is gone leaves its watch when it is still gone on the next day.
    static func leaves(goneSince: String, today: String) -> Bool { goneSince < today }

    // MARK: What the page and the row say

    enum Shows: String, Sendable { case items, looking, broad, off, silent, none, doubt, link }
    static let broad = "broad", silent = "silent"
    /// Written when a look starts and replaced when it ends: what a look leaves that was cut short. It goes on by itself.
    static let stopped = "stopped"
    /// Web search was off. The look starts as soon as it is on.
    static let off = "off"

    /// `on` watched pages and `doubts` that wait for the person. `link`: only the page of a link is watched, and `fault` is why it cannot be read.
    static func shows(on: Int, doubts: Int, live: Bool, fault: String, searchOn: Bool, link: Bool) -> Shows {
        let waits = fault == stopped || fault == off
        if on > 0 { return .items }
        if live || (searchOn || link) && waits { return .looking }
        if link, !waits, !fault.isEmpty { return .link }
        if fault == broad { return .broad }
        if doubts > 0 { return .doubt }
        if !searchOn { return .off }
        return fault == silent ? .silent : .none
    }

    static func many(_ kind: String, _ n: Int) -> String { kind == one ? (n == 1 ? "1 shop" : "\(n) shops") : n == 1 ? "1 item" : "\(n) items" }
    static func head(_ kind: String, _ n: Int) -> String { n == 1 ? "Watching \(many(kind, n))" : "Cheapest of \(many(kind, n))" }
    static func rest(_ kind: String) -> String { kind == one ? "Other shops" : "Other items" }
    static func looking(_ read: Int, _ pages: Int) -> String { pages > 0 ? "Looking in shops, \(read) of \(pages) \(pages == 1 ? "page" : "pages") read" : "Searching the web" }

    /// The line of a watch in Your shopping. `price` is that of the cheapest, or empty.
    static func row(_ kind: String, _ n: Int, _ price: String, _ shop: String) -> String {
        if price.isEmpty { return "No price yet, \(many(kind, n))" }
        if n == 1 { return "\(price) at \(shop)" }
        return kind == one ? "\(price) at \(shop), \(many(kind, n))" : "From \(price), \(many(kind, n))"
    }

    /// The same on a card in a chat, with the shop to go to.
    static func chat(_ kind: String, _ n: Int, _ price: String, _ shop: String) -> String {
        price.isEmpty || n == 1 ? row(kind, n, price, shop) : "\(price) at \(shop), the cheapest of \(many(kind, n))"
    }
}
