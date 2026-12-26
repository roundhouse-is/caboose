import Foundation

extension ShopDesk {
    /// Whether a product name may search the web: the configured service or at least one free service is on.
    var canSearch: Bool {
        let s = app.settings
        if s.search != .builtIn {
            let login = app.searchLogin(s.search)
            return s.search.ready(url: login.url, hasKey: !login.key.isEmpty) && !app.keyShut(s.search)
        }
        return SearchTable.freeOrder.contains { !s.searchOff.contains($0.id) } || !s.searchOff.contains(SearchKind.wikipedia.id)
    }

    /// Reads a page the person asked for. `search`: one of many results.
    func readPage(_ url: String, search: Bool = false) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault> {
        await checker.fetchPage(urlString: url, search: search, read: { [app] in await ShopReads.pageRead(app, text: $0) }, draw: { [app] in await app.shop.draw($0) })
    }

    /// The chance that the answer to `question` about `state` is yes: by the decision model, else by the word of the chat model. Nil when
    /// neither answers.
    func chance(_ question: String, _ state: JSON) async -> Double? {
        if let c = await app.decide([Question(name: "same", words: question)], state, seconds: 3).chance("same") { return c }
        guard app.link != .down, let said = await ShopReads.ask(app, system: question, input: state.encoded, session: "shop") else { return nil }
        let word = said.lowercased().split { !$0.isLetter }.first
        return word == "yes" ? 1 : word == "no" ? 0 : nil
    }

    /// Also in ShopTool.kt. The person may write a full product name or only what they want, like a type, a size and an amount.
    static let matchQuestion = "Is the page title a product that the person's words describe? The words may be a full product name, or only a kind of product with its size, amount or other details; " +
        "then a product of any brand that fits all of them counts. When the words name a brand or a model, only that one counts. Sizes and amounts written another way, like 96 GB for 2x48GB, still count. Answer yes or no."
    /// One slow shop must not hold up the others: what is not read by then is left out.
    private static let readTime: Duration = .seconds(45)

    var home: ShopNameSearch.Home { .of(SearchWhere.phone(app.settings.language).country) }
    /// The one search in shops by a product's words, for a watch and for a gift idea. `read` fetches a shop's page and `onPage` hears how many are done.
    func findByName(_ name: String, onPage: @escaping @MainActor (Int, Int) -> Void = { _, _ in },
        read: @escaping @MainActor (String) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault>) async -> ShopNameSearch.Outcome {
        let app = self.app, place = SearchWhere.phone(app.settings.language)
        return await ShopNameSearch.find(name: name, language: place.language, home: home, search: { try await app.find($0) }, read: { url in
            await first(within: Self.readTime) { @MainActor in await read(url) } ?? .failure(.failed)
        }, score: { await app.shop.score(name, $0) }, wants: { await app.shop.wants(name, place.country) }, look: { await Wants.look(app, $0) }, onPage: onPage)
    }
    func wants(_ words: String, _ country: String) async -> Wants? {
        let app = self.app
        return await first(within: Self.readTime) { @MainActor in await Wants.read(app, words, country: country) } ?? nil
    }
    func score(_ name: String, _ title: String) async -> Double? {
        await chance(Self.matchQuestion, .obj(("product", .string(String(name.prefix(200)))), ("title", .string(String(title.prefix(200))))))
    }

    struct OrderPiece { var totalCents: Int, qty: Int, day: Day }

    func orderPiece(_ orderId: UUID?) -> OrderPiece? {
        guard let orderId, let f = app.store.folder(orderId) else { return nil }
        let entries = FolderPapers.counted(f.mails, f.entries).filter { !$0.gone }
        guard let item = entries.filter({ $0.kind == .item }).min(by: { $0.id < $1.id }), let total = ShopMoney.parseCents(item.value) else { return nil }
        let qty = max(1, Int(item.label) ?? 1)
        let ordered = entries.filter { $0.kind == .stage && $0.value == "ordered" }.min { $0.at < $1.at }
        return OrderPiece(totalCents: total, qty: qty, day: Day(ordered?.at ?? f.created, .current))
    }

    /// Watches the pages of a `draft` in an old chat. `readAt` is when their prices were read, so that one of an earlier day is checked soon.
    @discardableResult func addWatch(from draft: WatchDraft, readAt: Date? = nil, now: Date = .now) -> UUID {
        let name = [draft.name, draft.title, draft.host].first { !$0.isBlank } ?? "", one = draft.allPicks.count == 1
        let pages = draft.allPicks.map { p in
            var p = p
            p.doubt = p.doubt || !p.ticked
            if draft.piecesKnown || draft.orderId != nil { p.pieces = draft.pieces }
            p.unit = draft.unit
            return p
        }
        return startWatch(PriceWatch(folderId: openOrCreateShopping().id, name: name, words: name, link: one ? draft.url : "", targetCents: draft.markCents, targetCurrency: draft.allPicks.first.map(\.offer.currency).flatMap { $0.isBlank ? nil : $0 } ?? "EUR", kind: one ? WatchRules.one : "", createdAt: now,
            more: !one, orderId: draft.orderId, unit: draft.unit), pages: pages, readAt: min(readAt ?? now, now))
    }

    /// The lowest latest price of an on watch, when a listing check has no mark from the user's words.
    func lowestWatchedPrice(matching title: String) -> Int? {
        let hit = app.store.watched.filter { ShopNameSearch.sameName($0.title, title) }
        return hit.compactMap { $0.latestPrice?.totalCents }.min()
    }
}
