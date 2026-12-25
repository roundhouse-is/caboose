import Foundation

/// Links shared to Caboose, and product name searches for watches.
nonisolated enum ShopLinks {
    private static let link = Finder(#"https?://[^\s<>"']+"#)

    static func one(_ text: String) -> String {
        let seen = all(text)
        return seen.count == 1 ? seen[0] : ""
    }
    /// The addresses in `text`. A bracket belongs to one only when it was opened in it, so a Markdown link ends where it should.
    static func all(_ text: String) -> [String] {
        var out: [String] = [], seen = Set<String>()
        for m in link.groups(text) {
            let whole = m[0] ?? "", end = end(whole)
            var s = String(whole[..<end])
            while let l = s.last, ".,;:!?*`".contains(l) { s.removeLast() }
            // What stands behind the bracket can have another one.
            for x in [s] + (end < whole.endIndex ? all(String(whole[end...])) : []) where seen.insert(x).inserted { out.append(x) }
        }
        return out
    }
    private static func end(_ s: String) -> String.Index {
        var open: [Character] = []
        for i in s.indices {
            switch s[i] {
            case "(", "[": open.append(s[i])
            case ")", "]": if open.last == (s[i] == ")" ? "(" : "[") { open.removeLast() } else { return i }
            default: break
            }
        }
        return s.endIndex
    }

    /// The address that `link` of the assistant stands for, or nil when no real source gave it or it is a page of search results. The person's own is theirs,
    /// and what only a connected server or another tool said is no source for what is kept.
    static func given(_ link: String, _ known: FoundLinks.Known) -> FoundLinks.Found? {
        known.pick(link).flatMap { $0.from == .person || $0.from != .tool && !isSearch($0.url, priced: $0.priced) ? $0 : nil }
    }

    private static let searchPaths: Set<String> = ["search", "catalogsearch", "searchresult", "searchresults", "search-results", "search_results", "sch", "suche", "suchen", "suchergebnis", "suchergebnisse", "recherche", "buscar", "busqueda", "cerca", "ricerca", "zoeken", "szukaj"]
    private static let searchNames: Set<String> = ["q", "query", "search", "searchterm", "search_query", "searchquery", "search_value", "searchvalue", "search_term", "searchtext", "_nkw", "suchbegriff", "suche"], shortNames: Set<String> = ["s", "k", "keyword", "keywords", "text", "term"]

    /// A page of search results is no product, whatever it lists first. Told by the parts of its address that sites share. `priced`: its
    /// source gave it with a price, so the words of a search in the address of a product do not count.
    static func isSearch(_ url: String, priced: Bool = false) -> Bool {
        guard let u = URLComponents(string: url), u.host != nil else { return false }
        let path = u.path.lowercased().split(separator: "/").map { $0.split(separator: ".").first.map(String.init) ?? "" }
        let asked = Set((u.queryItems ?? []).filter { !($0.value ?? "").isEmpty }.map { $0.name.lowercased() })
        if path.contains(where: searchPaths.contains) { return true }
        let words = !asked.isDisjoint(with: searchNames)
        // Short names mean other things on the page of a product.
        if path.isEmpty || path.last == "s" { return words || !asked.isDisjoint(with: shortNames) }
        return words && !priced
    }

    static func isLink(_ text: String) -> Bool {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return !one(t).isEmpty || (URLComponents(string: t).flatMap { ["http", "https"].contains($0.scheme?.lowercased() ?? "") && $0.host != nil } ?? false)
    }
}

nonisolated enum ShopNameSearch {
    static let maxResults = 16, maxPages = 10, match = 0.6, doubt = 0.25

    struct Pick: Equatable, Sendable {
        var host: String, url: String, title: String
        var offer: PriceRead.Offer
        var etag = "", modified = ""
        var ticked = true, doubt = false
        var source = "page", stated30Cents = -1
    }
    struct Draft: Equatable, Sendable {
        var name: String
        var picks: [Pick]
        var doubts: [Pick]
        var all: [Pick] { picks + doubts }
    }

    static func norm(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().split(whereSeparator: \.isWhitespace).joined(separator: " ") }
    static func sameName(_ a: String, _ b: String) -> Bool { !norm(a).isEmpty && norm(a) == norm(b) }

    /// The person's country and its currency. A shop must price in that currency and, where it says where it delivers, deliver there.
    struct Home: Equatable, Sendable {
        var country = "", currency = ""
        static func of(_ country: String) -> Home {
            let c = country.uppercased()
            return Home(country: c, currency: c.isEmpty ? "" : Locale(identifier: "en_\(c)").currency?.identifier ?? "")
        }
        func fits(_ o: PriceRead.Offer) -> Bool {
            (currency.isEmpty || o.currency.isEmpty || o.currency.uppercased() == currency) && (country.isEmpty || o.shipsTo.isEmpty || o.shipsTo.contains(country))
        }
    }

    /// How a search by name ended: shops, nothing with a price that matched, or no web search answered.
    enum Outcome: Equatable, Sendable { case found(Draft), nothing, refused }

    /// The verb a person adds to search for a shop, in their language. It makes the engine show shops before reviews and forums.
    static func shopQuery(_ name: String, _ language: String) -> String {
        let code = language.lowercased().split(whereSeparator: { $0 == "-" || $0 == "_" }).first.map(String.init) ?? ""
        let verb = ["de": "kaufen", "fr": "acheter", "es": "comprar", "it": "comprare", "nl": "kopen", "pl": "kup", "pt": "comprar", "sv": "köpa", "da": "køb", "nb": "kjøp", "no": "kjøp", "fi": "osta", "cs": "koupit"][code] ?? "buy"
        return name.trimmingCharacters(in: .whitespacesAndNewlines) + " " + verb
    }

    /// The known order of a search by name, so the model makes one call: the name as the person wrote it and the name with a shopping word,
    /// side by side, then one page per shop from both lists. Wikipedia alone is not a web search: its pages have no shop, so that ends as
    /// `refused`. The Android app does the same, see shop-finds.json. `onPage` hears how many of the shop pages are done.
    @MainActor static func find(name: String, language: String, home: Home, search: @escaping @MainActor (String) async throws -> WebFound,
        read: @escaping @MainActor (String) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault>, score: @escaping @MainActor (String) async -> Double?,
        onPage: @escaping @MainActor (Int, Int) -> Void = { _, _ in }) async -> Outcome {
        let lists = await together([name.trimmingCharacters(in: .whitespacesAndNewlines), shopQuery(name, language)]) { try? await search($0) }
        let web = lists.compactMap { $0 }.filter { !$0.wikipedia }
        guard !web.isEmpty else { return .refused }
        let draft = await run(name: name, hits: web.flatMap(\.hits), home: home, read: read, score: score, onPage: onPage)
        return draft.all.isEmpty ? .nothing : .found(draft)
    }

    /// Runs `work` on each at once and gives the answers in the order of `items`.
    @MainActor private static func together<A: Sendable, B: Sendable>(_ items: [A], _ work: @escaping @MainActor (A) async -> B) async -> [B] {
        let tasks = items.map { x in Task { @MainActor in await work(x) } }
        return await withTaskCancellationHandler {
            var out: [B] = []
            for t in tasks { out.append(await t.value) }
            return out
        } onCancel: { tasks.forEach { $0.cancel() } }
    }

    /// Reads one page for each of at most `maxPages` shops among the first `maxResults` links, then judges each against the name with the
    /// decision model's score. A shop that does not price in the person's currency, or says it does not deliver to their country, is left
    /// out. Without a score, a page with a price is a doubt for the person to tick, unless its name is the same.
    @MainActor static func run(name: String, hits: [WebHit], home: Home = Home(), read: @escaping @MainActor (String) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault>, score: @escaping @MainActor (String) async -> Double?,
        onPage: @escaping @MainActor (Int, Int) -> Void = { _, _ in }) async -> Draft {
        var seen = Set<String>(), hosts = Set<String>(), links: [String] = []
        for h in hits where seen.count < maxResults {
            let u = h.url.trimmingCharacters(in: .whitespacesAndNewlines)
            guard u.hasPrefix("http://") || u.hasPrefix("https://"), seen.insert(u.split(separator: "#").first.map(String.init) ?? u).inserted else { continue }
            if let host = URL(string: u)?.host?.lowercased(), hosts.insert(host).inserted, links.count < maxPages { links.append(u) }
        }
        var shown = Set<String>(), done = 0
        let count = links.count
        onPage(0, count)
        let pages = await together(links) { link -> ShopCheck.PageResult? in
            let page = try? await read(link).get()
            done += 1; onPage(done, count)
            return page
        }.compactMap { $0 }.filter { !$0.offer.gone && home.fits($0.offer) && shown.insert($0.host).inserted }
        let scores = await together(pages) { await score($0.title.isEmpty ? name : $0.title) }
        let picks = zip(pages, scores).compactMap { page, pct -> Pick? in
            let ticked = pct.map { $0 >= match } ?? sameName(name, page.title)
            let doubtful = pct.map { $0 >= doubt && $0 < match } ?? !ticked
            guard ticked || doubtful else { return nil }
            return Pick(host: page.host, url: page.url, title: page.title.isEmpty ? name : page.title, offer: page.offer, etag: page.etag, modified: page.modified, ticked: ticked, doubt: doubtful, source: page.source, stated30Cents: page.stated30Cents)
        }.sorted { $0.offer.cents + max(0, $0.offer.deliveryCents) < $1.offer.cents + max(0, $1.offer.deliveryCents) }
        return Draft(name: name, picks: picks.filter { !$0.doubt }, doubts: picks.filter(\.doubt))
    }
}
