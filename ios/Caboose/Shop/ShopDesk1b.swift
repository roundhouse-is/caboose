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

    func pageRead(_ text: String) async -> String? {
        await ShopReads.pageRead(app, text: text)
    }

    func fetchDraft(urlString: String, markCents: Int, orderId: UUID? = nil, pieces: Int = 1, piecesKnown: Bool = false, unit: String = "", progress: (String) -> Void = { _ in }) async -> Result<AddWatchSheet.Draft, ShopCheck.PageFault> {
        switch await checker.fetchPage(urlString: urlString, read: { [app] text in await ShopReads.pageRead(app, text: text) }, draw: draw) {
        case .failure(let f): return .failure(f)
        case .success(let p):
            let pick = AddWatchSheet.Draft.Pick(host: p.host, url: p.url, title: p.title, offer: p.offer, etag: p.etag, modified: p.modified, ticked: true, doubt: false, source: p.source, stated30Cents: p.stated30Cents)
            let pk = p.piecesKnown ? p.pieces : pieces
            let u = p.unit.isEmpty ? unit : p.unit
            let d = AddWatchSheet.Draft(title: p.title, host: p.host, url: p.url, offer: p.offer, markCents: markCents, picks: [pick], orderId: orderId, pieces: pk, piecesKnown: p.piecesKnown || piecesKnown, unit: u)
            return .success(d)
        }
    }

    /// Also in ShopTool.kt. The person may write a full product name or only what they want, like a type, a size and an amount.
    static let matchQuestion = "Is the page title a product that the person's words describe? The words may be a full product name, or only a kind of product with its size, amount or other details; " +
        "then a product of any brand that fits all of them counts. When the words name a brand or a model, only that one counts. Sizes and amounts written another way, like 96 GB for 2x48GB, still count. Answer yes or no."
    /// One slow shop must not hold up the others: what is not read by then is left out.
    private static let readTime: Duration = .seconds(45)

    func searchName(_ name: String, markCents: Int, progress: @escaping (String) -> Void = { _ in }) async -> Result<AddWatchSheet.Draft, ShopCheck.PageFault> {
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return .failure(.failed) }
        guard canSearch else { return .failure(.server) }
        progress("Searching the web")
        let checker = self.checker, app = self.app
        let got = await findByName(name) { url in
            progress("Reading the shops")
            return await checker.fetchPage(urlString: url, search: true, read: { await ShopReads.pageRead(app, text: $0) }, draw: { await app.shop.draw($0) })
        }
        guard case .found(let draft) = got else { return .failure(got == .refused ? .search : .noPrice) }
        let picks = draft.all.map { p in AddWatchSheet.Draft.Pick(host: p.host, url: p.url, title: p.title, offer: p.offer, etag: p.etag, modified: p.modified, ticked: p.ticked, doubt: p.doubt, source: p.source, stated30Cents: p.stated30Cents) }
        let first = draft.all[0]
        let d = AddWatchSheet.Draft(title: name, host: first.host, url: first.url, offer: first.offer, markCents: markCents, picks: picks, name: name)
        return .success(d)
    }

    /// The one search in shops by a product's words, for a watch and for a gift idea. `read` fetches a shop's page and `onPage` hears how many are done.
    func findByName(_ name: String, onPage: @escaping @MainActor (Int, Int) -> Void = { _, _ in },
        read: @escaping @MainActor (String) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault>) async -> ShopNameSearch.Outcome {
        let app = self.app, place = SearchWhere.phone(app.settings.language)
        return await ShopNameSearch.find(name: name, language: place.language, home: .of(place.country), search: { try await app.find($0) }, read: { url in
            await first(within: Self.readTime) { @MainActor in await read(url) } ?? .failure(.failed)
        }, score: { title in
            let state = JSON.obj(("product", .string(String(name.prefix(200)))), ("title", .string(String(title.prefix(200)))))
            return await app.decide([Question(name: "same", words: Self.matchQuestion)], state, seconds: 3).chance("same")
        }, onPage: onPage)
    }

    /// Says whether any page of the watch read came by model only.
    func readByModel(_ watch: ShopWatch) -> Bool {
        let prices = watch.prices
        return !prices.isEmpty && prices.allSatisfy { $0.source == "model" }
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

    /// Adds a watch group from a draft: one watch per ticked shop, all sharing the first watch's id. `readAt` is when the prices were read,
    /// so that one of an earlier day is checked soon.
    @discardableResult
    func addWatch(from draft: AddWatchSheet.Draft, readAt: Date? = nil, now: Date = .now) -> ShopWatch {
        let shopping = openOrCreateShopping(), read = min(readAt ?? now, now)
        let chosen = draft.allPicks.filter { $0.ticked && !$0.doubt }
        let picks = chosen.isEmpty ? Array(draft.allPicks.prefix(1)) : chosen
        var made: [ShopWatch] = []
        for p in picks {
            let cur = p.offer.currency.isEmpty ? "EUR" : p.offer.currency
            let title = draft.title.isEmpty ? (p.title.isEmpty ? p.host : p.title) : draft.title
            let watch = ShopWatch(folderId: shopping.id, url: p.url, host: p.host, title: title, currency: cur, markCents: draft.markCents, state: "on", createdAt: now, checkedAt: read, etag: p.etag, modified: p.modified,
                orderId: draft.orderId, pieces: draft.pieces, piecesKnown: draft.piecesKnown, unit: draft.unit)
            watch.prices = [ShopPrice(id: 1, at: read, cents: p.offer.cents, deliveryCents: p.offer.deliveryCents, listCents: p.offer.listCents, currency: cur, source: p.source, stated30Cents: p.stated30Cents)]
            app.store.context.insert(watch)
            made.append(watch)
        }
        if made.count > 1, let first = made.first {
            first.groupId = first.id
            made.dropFirst().forEach { $0.groupId = first.id }
        }
        try? app.store.context.save()
        ShopCheck.scheduleNext(now: now)
        bump()
        return made.first!
    }

    @discardableResult
    func addShop(groupId: UUID, url: String, markCents: Int, now: Date = .now) async -> Result<ShopWatch, ShopCheck.PageFault> {
        let shopping = openOrCreateShopping()
        let existing = app.store.allShopWatches.filter { $0.id == groupId || $0.groupId == groupId }
        let res = await fetchDraft(urlString: url, markCents: markCents)
        guard case .success(let d) = res, let p = d.allPicks.first else {
            if case .failure(let f) = res { return .failure(f) }
            return .failure(.failed)
        }
        if existing.contains(where: { $0.url == p.url || $0.host == p.host }) { return .failure(.same) }
        let first = existing.first
        let cur = p.offer.currency.isEmpty ? "EUR" : p.offer.currency
        let watch = ShopWatch(folderId: shopping.id, url: p.url, host: p.host, title: first?.title ?? p.title, currency: cur, markCents: markCents >= 0 ? markCents : (first?.markCents ?? -1), state: "on", createdAt: now, checkedAt: now, etag: p.etag, modified: p.modified, groupId: groupId,
            orderId: first?.orderId, pieces: first?.pieces ?? 1, piecesKnown: first?.piecesKnown ?? false, unit: first?.unit ?? "")
        watch.prices = [ShopPrice(id: 1, at: now, cents: p.offer.cents, deliveryCents: p.offer.deliveryCents, listCents: p.offer.listCents, currency: cur, source: p.source, stated30Cents: p.stated30Cents)]
        app.store.context.insert(watch)
        try? app.store.context.save()
        bump()
        return .success(watch)
    }

    /// The lowest latest price of an on watch, when a listing check has no mark from the user's words.
    func lowestWatchedPrice(matching title: String) -> Int? {
        let watches = app.store.allShopWatches.filter { $0.isOn }
        let hit = watches.filter { ShopNameSearch.sameName($0.title, title) }
        return hit.compactMap { $0.latestPrice?.totalCents }.min()
    }
}
