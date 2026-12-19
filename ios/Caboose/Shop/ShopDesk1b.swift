import Foundation

extension ShopDesk {
    /// Whether a product name may search the web: the configured service or at least one free service is on.
    var canSearch: Bool {
        let s = app.settings
        if s.search != .builtIn {
            let login = app.searchLogin(s.search)
            return s.search.ready(url: login.url, hasKey: !login.key.isEmpty)
        }
        return SearchTable.freeOrder.contains { !s.searchOff.contains($0.id) } || !s.searchOff.contains(SearchKind.wikipedia.id)
    }

    func pageRead(_ text: String) async -> String? {
        await ShopReads.pageRead(app, text: text)
    }

    func fetchDraft(urlString: String, markCents: Int, orderId: UUID? = nil, pieces: Int = 1, piecesKnown: Bool = false, unit: String = "", progress: (String) -> Void = { _ in }) async -> Result<AddWatchSheet.Draft, ShopCheck.PageFault> {
        switch await checker.fetchPage(urlString: urlString, read: { [app] text in await ShopReads.pageRead(app, text: text) }) {
        case .failure(let f): return .failure(f)
        case .success(let p):
            let pick = AddWatchSheet.Draft.Pick(host: p.host, url: p.url, title: p.title, offer: p.offer, etag: p.etag, modified: p.modified, ticked: true, doubt: false, source: p.source, stated30Cents: p.stated30Cents)
            let pk = p.piecesKnown ? p.pieces : pieces
            let u = p.unit.isEmpty ? unit : p.unit
            let d = AddWatchSheet.Draft(title: p.title, host: p.host, url: p.url, offer: p.offer, markCents: markCents, picks: [pick], orderId: orderId, pieces: pk, piecesKnown: p.piecesKnown || piecesKnown, unit: u)
            return .success(d)
        }
    }

    @MainActor private func scoreName(_ product: String, _ title: String) async -> Double? {
        let q = Question(name: "same", words: "Is the page title the same product as the product the person named? Two names that differ only in brand punctuation, storage size written another way, or a short model suffix still count as the same product. Answer yes or no.")
        let state = JSON.obj(("product", .string(String(product.prefix(200)))), ("title", .string(String(title.prefix(200)))))
        let said = await app.decide([q], state, seconds: 3)
        return said.chance("same")
    }

    func searchName(_ name: String, markCents: Int, progress: @escaping (String) -> Void = { _ in }) async -> Result<AddWatchSheet.Draft, ShopCheck.PageFault> {
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return .failure(.failed) }
        guard canSearch else { return .failure(.server) }
        progress("Searching the web")
        let found: WebFound
        do { found = try await app.find(name) } catch { return .failure(.failed) }
        progress("Reading the shops")
        let checker = self.checker, app = self.app
        let draft = await ShopNameSearch.run(name: name, hits: found.hits, read: { url in
            await checker.fetchPage(urlString: url, read: { text in await ShopReads.pageRead(app, text: text) })
        }, score: { title in
            let q = Question(name: "same", words: "Is the page title the same product as the product the person named? Two names that differ only in brand punctuation, storage size written another way, or a short model suffix still count as the same product. Answer yes or no.")
            let state = JSON.obj(("product", .string(String(name.prefix(200)))), ("title", .string(String(title.prefix(200)))))
            return await app.decide([q], state, seconds: 3).chance("same")
        })
        if draft.all.isEmpty { return .failure(.noPrice) }
        let picks = draft.all.map { p in AddWatchSheet.Draft.Pick(host: p.host, url: p.url, title: p.title, offer: p.offer, etag: p.etag, modified: p.modified, ticked: p.ticked, doubt: p.doubt, source: p.source, stated30Cents: p.stated30Cents) }
        let first = draft.all[0]
        let d = AddWatchSheet.Draft(title: name, host: first.host, url: first.url, offer: first.offer, markCents: markCents, picks: picks, name: name)
        return .success(d)
    }

    /// Says whether any page of the watch read came by model only.
    func readByModel(_ watch: ShopWatch) -> Bool {
        let prices = watch.prices
        return !prices.isEmpty && prices.allSatisfy { $0.source == "model" }
    }

    struct OrderPiece { var totalCents: Int, qty: Int, day: Day }

    func orderPiece(_ orderId: UUID?) -> OrderPiece? {
        guard let orderId, let f = app.store.folder(orderId) else { return nil }
        let entries = f.entries.filter { !$0.gone }
        guard let item = entries.filter({ $0.kind == .item }).min(by: { $0.id < $1.id }), let total = ShopMoney.parseCents(item.value) else { return nil }
        let qty = max(1, Int(item.label) ?? 1)
        let ordered = entries.filter { $0.kind == .stage && $0.value == "ordered" }.min { $0.at < $1.at }
        return OrderPiece(totalCents: total, qty: qty, day: Day(ordered?.at ?? f.created, .current))
    }

    /// Adds a watch group from a draft: one watch per ticked shop, all sharing the first watch's id.
    @discardableResult
    func addWatch(from draft: AddWatchSheet.Draft, now: Date = .now) -> ShopWatch {
        let shopping = openOrCreateShopping()
        let chosen = draft.allPicks.filter { $0.ticked && !$0.doubt }
        let picks = chosen.isEmpty ? Array(draft.allPicks.prefix(1)) : chosen
        var made: [ShopWatch] = []
        for p in picks {
            let cur = p.offer.currency.isEmpty ? "EUR" : p.offer.currency
            let title = draft.title.isEmpty ? (p.title.isEmpty ? p.host : p.title) : draft.title
            let watch = ShopWatch(folderId: shopping.id, url: p.url, host: p.host, title: title, currency: cur, markCents: draft.markCents, state: "on", createdAt: now, checkedAt: now, etag: p.etag, modified: p.modified,
                orderId: draft.orderId, pieces: draft.pieces, piecesKnown: draft.piecesKnown, unit: draft.unit)
            watch.prices = [ShopPrice(id: 1, at: now, cents: p.offer.cents, deliveryCents: p.offer.deliveryCents, listCents: p.offer.listCents, currency: cur, source: p.source, stated30Cents: p.stated30Cents)]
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
        if existing.contains(where: { $0.url == p.url || $0.host == p.host }) { return .failure(.failed) }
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
