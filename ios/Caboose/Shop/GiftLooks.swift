import Foundation
import SwiftData

/// Looks in shops for gift ideas, one look for each idea at a time. It goes on when the page is left, and ends in the idea's own row.
extension ShopDesk {
    /// A look under way: the words that went to the web search and how many shop pages are done.
    struct GiftLive: Equatable { var words = "", read = 0, pages = 0 }
    typealias GiftRead = @MainActor (String, Bool) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault>

    /// The person opened the idea's page: the first time looks by itself, never again after that.
    @discardableResult func openGift(_ id: UUID) -> Task<Void, Never>? { startGiftLook(id, nil, first: true) }

    /// The person asked for a look, with their own `words` or with those of the idea.
    @discardableResult func lookAgain(_ id: UUID, words: String? = nil) -> Task<Void, Never>? { startGiftLook(id, words, first: false) }

    private func mayLook(_ id: UUID, first: Bool) -> ShopGift? {
        guard let g = app.store.shopGift(id), !first || (GiftLook.of(g.look).tried == 0 && g.state == ShopGift.idea), canSearch || !GiftPage.link(g).isEmpty else { return nil }
        return g
    }

    private func startGiftLook(_ id: UUID, _ words: String?, first: Bool) -> Task<Void, Never>? {
        guard giftLive[id] == nil, mayLook(id, first: first) != nil else { return nil }
        giftLive[id] = GiftLive()
        let work = Task { @MainActor in
            await lookForGift(id, words: words, first: first)
            giftLive[id] = nil
        }
        // A look goes on for the half minute that every app gets. What is not done by then was cut short, and the page says so.
        let stay = Stay(app.away, nil, now: { Stay.Now(line: "", share: 0) }, over: { work.cancel() })
        Task { @MainActor in await work.value; stay.end(done: true) }
        return work
    }

    /// One look. `read` fetches a shop's page; a test gives its own.
    func lookForGift(_ id: UUID, words: String? = nil, first: Bool, read own: GiftRead? = nil) async {
        guard let g = mayLook(id, first: first) else { return }
        let checker = self.checker, app = self.app
        let read: GiftRead = own ?? { url, search in
            await checker.fetchPage(urlString: url, search: search, read: { await ShopReads.pageRead(app, text: $0) }, draw: { await app.shop.draw($0) })
        }
        let address = GiftPage.link(g), link = address.isEmpty ? nil : address, search = canSearch
        // The person's own words go as typed; those of the idea without the name of who it is for.
        let ask = words.map { GiftPage.clean($0, max: 200) } ?? GiftPage.words(g.idea, GiftPage.names(g))
        if giftLive[id] != nil { giftLive[id] = GiftLive(words: ask) }
        changeLook(id) { $0.words = ask; $0.tried = Date.now.milliseconds; $0.fault = GiftLook.stopped }
        let page = link.map { l in Task { @MainActor in await read(l, false) } }
        var broad = search && ask.isEmpty
        if search, !broad, first, link == nil { broad = await isWide(ask) }
        var shops: ShopNameSearch.Outcome?, done = 0
        if search, !broad {
            shops = await findByName(ask, onPage: { [weak self] n, of in
                if self?.giftLive[id] != nil { self?.giftLive[id] = GiftLive(words: ask, read: n, pages: of) }
            }) { url in
                let r = await read(url, true)
                if case .success = r { done += 1 }
                return r
            }
        }
        let kept = await withTaskCancellationHandler { await page?.value } onCancel: { page?.cancel() }
        // The mark made at the start stays, and the page says that the look was cut short.
        guard !Task.isCancelled else { return }
        changeLook(id) { $0 = Self.ended($0, broad: broad, shops: shops, read: done, kept: kept, now: Date.now.milliseconds) }
    }

    /// The idea's look after a look ended. What a failed look did not bring stays from before, with its day.
    static func ended(_ l: GiftLook, broad: Bool, shops: ShopNameSearch.Outcome?, read: Int, kept: Result<ShopCheck.PageResult, ShopCheck.PageFault>?, now: Int) -> GiftLook {
        func product(_ title: String, _ host: String, _ url: String, _ o: PriceRead.Offer, _ source: String, _ doubt: Bool = false) -> GiftProduct {
            GiftProduct(name: GiftPage.clean(title), host: GiftPage.clean(host), url: url, cents: o.cents, delivery: o.deliveryCents, currency: o.currency.isEmpty ? "EUR" : o.currency, source: source, at: now, doubt: doubt)
        }
        var n = l
        n.tried = now; n.fault = ""
        switch shops {
        case .found(let d):
            n.at = now; n.read = read
            n.found = d.all.filter { GiftPage.web($0.url) }.map { product($0.title, $0.host, $0.url, $0.offer, $0.source, $0.doubt) }
        case .nothing: n.read = read; n.fault = GiftLook.nothing
        case .refused: n.fault = GiftLook.silent
        case nil: if broad { n.fault = GiftLook.broad }
        }
        switch kept {
        case .success(let p):
            n.keptFault = ""; n.kept = product(p.title, p.host, p.url, p.offer, p.source)
            if n.found.isEmpty { n.at = now }
        case .failure(let f): n.keptFault = f.word
        case nil: break
        }
        return n
    }

    /// Whether the words name only a wide kind of gift. No model or no answer: just look.
    private func isWide(_ words: String) async -> Bool {
        (await app.decide([Question(name: "wide", words: GiftPage.broadQuestion)], .obj(("words", .string(words))), seconds: 3).chance("wide") ?? 0) >= GiftPage.broad
    }

    /// Says for ideas from before who gave their link. Each is worked out once and holds it from then on, and the cards are read only when
    /// there is one. `more`: cards of a backup, whose chats leave them out.
    func settleGifts(_ more: [ShopIdeasNote.Idea] = []) {
        let old = app.store.allShopGifts.filter { !$0.link.isEmpty && !$0.look.contains("\"byHand\"") }
        guard !old.isEmpty else { return }
        let kind = Entry.Kind.shopIdeas.rawValue
        guard let there = try? app.store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind })) else { return }
        let cards = there.flatMap { ShopIdeasNote.named($0.text) } + more
        for g in old {
            var l = GiftLook.of(g.look)
            l.byHand = GiftPage.typedBefore(id: g.id.uuidString, idea: g.idea, link: g.link, cards: cards)
            g.look = l.encode()
        }
        try? app.store.context.save()
    }

    /// Changes the look on the idea's own row. An idea taken out meanwhile has no row, and none comes back.
    private func changeLook(_ id: UUID, _ to: (inout GiftLook) -> Void) {
        guard let g = app.store.shopGift(id) else { return }
        var l = GiftLook.of(g.look)
        to(&l)
        g.look = l.encode()
        try? app.store.context.save()
        bump()
    }

    /// The product of the idea's running watch with its latest price, or nil when nothing is watched.
    func watched(_ g: ShopGift) -> GiftProduct? {
        watchGroup(g.watchId).filter(\.isOn).map { w in
            let p = w.latestPrice
            return GiftProduct(name: GiftPage.clean(w.title), host: GiftPage.clean(w.host), url: w.url, cents: p?.cents ?? -1, delivery: p?.deliveryCents ?? -1, currency: p?.currency ?? w.currency, source: p?.source ?? "page", at: p?.at.milliseconds ?? 0)
        }.min { ($0.cents >= 0 ? $0.total : Int.max) < ($1.cents >= 0 ? $1.total : Int.max) }
    }

    private func watchGroup(_ id: UUID?) -> [ShopWatch] {
        guard let id, let w = app.store.shopWatch(id) else { return [] }
        guard let group = w.groupId else { return [w] }
        return app.store.allShopWatches.filter { $0.id == group || $0.groupId == group }
    }

    /// What became of an idea's watch: it ended, or it goes on without the idea.
    private enum End { case none, stopped, left
        var said: String { switch self { case .none: ""; case .stopped: ". Its price is no longer watched."; case .left: ". Its price is still watched." } }
    }
    /// What an Undo puts back: the watch the idea had, and where it ended, its shops' states and the deals that were open.
    private struct Before { let watchId: UUID?, own: Bool, states: [(UUID, String)], deals: [UUID], end: End }

    /// The idea gets the watch, or none. `own`: a gift idea started it.
    private func link(_ id: UUID, _ watch: UUID?, own: Bool) {
        app.store.shopGift(id)?.watchId = watch
        changeLook(id) { $0.own = own }
    }
    private func putBack(_ id: UUID, _ b: Before) {
        if b.end == .stopped {
            for (w, state) in b.states { app.store.shopWatch(w)?.state = state }
            for d in b.deals { app.store.shopDeal(d)?.gone = false }
        }
        link(id, b.watchId, own: b.own)
    }
    /// The other ideas that watch one of `watches`.
    private func others(_ id: UUID, _ watches: [UUID]) -> [ShopGift] {
        app.store.allShopGifts.filter { o in o.id != id && o.state == ShopGift.idea && watchGroup(o.watchId).contains { watches.contains($0.id) } }
    }

    /// Takes the watch off the idea. It ends only when a gift idea started it and no other idea watches the same: else it is not the idea's
    /// to end.
    private func endWatch(_ g: ShopGift) -> Before {
        let all = watchGroup(g.watchId), own = GiftLook.of(g.look).own, on = all.first(where: \.isOn)
        let end: End = on == nil ? .none : own && others(g.id, all.map(\.id)).isEmpty ? .stopped : .left
        let b = Before(watchId: g.watchId, own: own, states: all.map { ($0.id, $0.state) }, deals: all.flatMap { app.store.shopDeals(for: $0.id) }.filter { !$0.gone }.map(\.id), end: end)
        if end == .stopped, let on { stopWatch(on) }
        if end != .none { link(g.id, nil, own: false) }
        return b
    }

    /// Watches `p` for the idea; the watch it had before ends. Gives the Undo, or nil when there is nothing to watch.
    func watchGift(_ id: UUID, _ p: GiftProduct) -> (() -> Void)? {
        guard p.cents >= 0, GiftPage.web(p.url), let g = app.store.shopGift(id) else { return nil }
        // The person or another idea may watch this very page already: one page is checked once a day, not twice.
        let same = app.store.shopWatches(for: g.folderId).first { $0.isOn && $0.url == p.url }
        if let same, watchGroup(g.watchId).contains(where: { $0.id == same.id }) { return nil }
        let b = endWatch(g)
        let offer = PriceRead.Offer(cents: p.cents, currency: p.currency, deliveryCents: p.delivery, listCents: -1, title: p.name)
        let made = same == nil ? addWatch(from: AddWatchSheet.Draft(title: p.name, host: p.host, url: p.url, offer: offer, markCents: -1,
            picks: [.init(host: p.host, url: p.url, title: p.name, offer: offer, etag: "", modified: "", ticked: true, doubt: false, source: p.source, stated30Cents: -1)]), readAt: p.at > 0 ? Date(milliseconds: p.at) : nil).id : nil
        link(id, same?.id ?? made, own: same.map { w in others(id, [w.id]).contains { GiftLook.of($0.look).own } } ?? true)
        return { [weak self] in
            guard let self else { return }
            // Another idea may watch it by now.
            if let made, others(id, [made]).isEmpty, let w = app.store.shopWatch(made) {
                app.store.shopDeals(for: made).forEach(app.store.context.delete)
                app.store.shopAlerts(for: made).forEach(app.store.context.delete)
                app.store.context.delete(w)
            }
            putBack(id, b)
        }
    }

    /// What was done, for the line with Undo.
    struct GiftMarked { let said: String, undo: () -> Void }

    func stopWatchingGift(_ id: UUID) -> GiftMarked? {
        guard let g = app.store.shopGift(id) else { return nil }
        let b = endWatch(g)
        guard b.end != .none else { return nil }
        return GiftMarked(said: b.end == .stopped ? "Its price is no longer watched" : "Taken off this idea. Its price is still watched.") { [weak self] in self?.putBack(id, b) }
    }

    /// Takes the idea out, and its watch with it.
    func takeOutGift(_ id: UUID) -> GiftMarked? {
        guard let g = app.store.shopGift(id) else { return nil }
        let b = endWatch(g)
        guard let undo = deleteGift(g) else { return nil }
        return GiftMarked(said: "Idea taken out" + b.end.said) { [weak self] in undo(); self?.putBack(id, b) }
    }

    /// Marks the idea bought, with `p` or without a known product. Its watch ends.
    func boughtGift(_ id: UUID, _ p: GiftProduct?) -> GiftMarked? {
        mark(id, ShopGift.bought, "Marked bought") { $0.bought = p; $0.boughtAt = Date.now.milliseconds }
    }
    /// Marks the idea given, and keeps which product was bought. Its watch ends.
    func givenGift(_ id: UUID) -> GiftMarked? { mark(id, ShopGift.given, "Marked given") { _ in } }

    private func mark(_ id: UUID, _ state: String, _ said: String, _ to: (inout GiftLook) -> Void) -> GiftMarked? {
        guard let g = app.store.shopGift(id) else { return nil }
        let was = GiftLook.of(g.look), old = g.state, b = endWatch(g)
        g.state = state
        changeLook(id, to)
        return GiftMarked(said: said + b.end.said) { [weak self] in
            guard let self, let g = app.store.shopGift(id) else { return }
            g.state = old
            // A look may have ended since: only what was marked goes back.
            changeLook(id) { $0.bought = was.bought; $0.boughtAt = was.boughtAt }
            putBack(id, b)
        }
    }

    /// Not bought, or Not given, on the idea's page: the shops come back. A given idea that was bought is bought again.
    func unmarkGift(_ id: UUID) {
        guard let g = app.store.shopGift(id) else { return }
        let again = g.state == ShopGift.given && GiftLook.of(g.look).boughtAt > 0
        g.state = again ? ShopGift.bought : ShopGift.idea
        changeLook(id) { if !again { $0.bought = nil; $0.boughtAt = 0 } }
    }

    /// The address in what was typed as the link of a shop page, or nil when it is none.
    nonisolated static func shopLink(_ typed: String) -> String? {
        let one = ShopLinks.one(typed), clean = one.isEmpty ? typed.trimmingCharacters(in: .whitespacesAndNewlines) : one
        return GiftPage.web(clean) && URL(string: clean)?.host != nil ? clean : nil
    }

    /// The idea gets the link of a shop page, and Caboose looks there.
    @discardableResult func addGiftLink(_ id: UUID, _ typed: String) -> Task<Void, Never>? {
        guard let link = Self.shopLink(typed), let g = app.store.shopGift(id) else { return nil }
        g.link = link
        changeLook(id) { $0.kept = nil; $0.keptFault = ""; $0.byHand = true }
        return lookAgain(id)
    }
}
