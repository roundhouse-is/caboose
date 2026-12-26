import Foundation
import SwiftData

/// Looks in shops for gift ideas, one look for each idea at a time. It goes on when the page is left, and ends in the idea's own row.
extension ShopDesk {
    /// A look under way: the words that went to the web search and how many shop pages are done.
    struct GiftLive: Equatable { var words = "", read = 0, pages = 0 }
    typealias GiftRead = @MainActor (String, Bool) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault>

    /// The person opened the idea's page: the first time looks by itself, never again after that.
    @discardableResult func openGift(_ id: UUID, read: GiftRead? = nil) -> Task<Void, Never>? { startGiftLook(id, nil, first: true, read: read) }

    /// The person asked for a look, with their own `words` or with those of the idea.
    @discardableResult func lookAgain(_ id: UUID, words: String? = nil) -> Task<Void, Never>? { startGiftLook(id, words, first: false) }

    private func mayLook(_ id: UUID, first: Bool) -> ShopGift? {
        guard let g = app.store.shopGift(id), !first || (GiftLook.of(g.look).tried == 0 && g.state == ShopGift.idea), canSearch || !GiftPage.link(g).isEmpty else { return nil }
        return g
    }

    private func startGiftLook(_ id: UUID, _ words: String?, first: Bool, read: GiftRead? = nil) -> Task<Void, Never>? {
        guard giftLive[id] == nil, mayLook(id, first: first) != nil else { return nil }
        giftLive[id] = GiftLive()
        let work = Task { @MainActor in
            await lookForGift(id, words: words, first: first, read: read)
            giftLive[id] = nil
            // Of a look that was cut short nothing is known, and the watch looks by itself later.
            if !Task.isCancelled { fillGiftWatch(id) }
        }
        // A look goes on for the half minute that every app gets. What is not done by then was cut short, and the page says so.
        let stay = Stay(app.away, nil, now: { Stay.Now(line: "", share: 0) }, over: { work.cancel() })
        Task { @MainActor in await work.value; stay.end(done: true) }
        return work
    }

    /// One look. `read` fetches a shop's page; a test gives its own.
    func lookForGift(_ id: UUID, words: String? = nil, first: Bool, read own: GiftRead? = nil) async {
        guard let g = mayLook(id, first: first) else { return }
        let read: GiftRead = own ?? { [self] url, search in await readPage(url, search: search) }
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
        changeLook(id) { $0 = Self.ended($0, broad: broad, shops: shops, read: done, kept: kept, now: Date.now.milliseconds, home: home) }
    }

    /// The idea's look after a look ended. What a failed look did not bring stays from before, with its day.
    static func ended(_ l: GiftLook, broad: Bool, shops: ShopNameSearch.Outcome?, read: Int, kept: Result<ShopCheck.PageResult, ShopCheck.PageFault>?, now: Int, home: ShopNameSearch.Home = .init()) -> GiftLook {
        func product(_ title: String, _ host: String, _ url: String, _ o: PriceRead.Offer, _ source: String, _ doubt: Bool = false) -> GiftProduct {
            GiftProduct(name: GiftPage.clean(title), host: GiftPage.clean(host), url: url, cents: o.cents, delivery: o.deliveryCents, currency: home.unit(o.currency), source: source, at: now, doubt: doubt)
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
        (await chance(GiftPage.broadQuestion, .obj(("words", .string(words)))) ?? 0) >= GiftPage.broad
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

    /// The watch of the idea, when it runs.
    func watched(_ g: ShopGift) -> WatchState? { watchState(g.watchId).flatMap { $0.watch.isOn ? $0 : nil } }

    /// The watched pages as products, for Which one did you buy.
    static func products(_ s: WatchState) -> [GiftProduct] {
        s.on.map { w in
            let p = s.latest(w)
            return GiftProduct(name: GiftPage.clean(w.title), host: GiftPage.clean(w.host), url: w.url, cents: p?.cents ?? -1, delivery: p?.deliveryCents ?? -1, currency: p?.currency ?? w.currency, source: p?.source ?? "page", at: p?.at.milliseconds ?? 0)
        }
    }

    /// What became of an idea's watch: it ended, or it goes on without the idea.
    private enum End { case none, stopped, left
        var said: String { switch self { case .none: ""; case .stopped: ". Its prices are no longer watched."; case .left: ". Its prices are still watched." } }
    }
    /// What an Undo puts back: the watch the idea had, and how it ended.
    private struct Before { let watchId: UUID?, own: Bool, end: End, undo: () -> Void }

    /// The idea gets the watch, or none. `own`: a gift idea started it.
    private func link(_ id: UUID, _ watch: UUID?, own: Bool) {
        app.store.shopGift(id)?.watchId = watch
        changeLook(id) { $0.own = own }
    }
    private func putBack(_ id: UUID, _ b: Before) { b.undo(); link(id, b.watchId, own: b.own) }

    /// Takes the watch off the idea. It ends only when a gift idea started it and no other idea has the same: else it is not the idea's to
    /// end.
    private func endWatch(_ g: ShopGift) -> Before {
        let own = GiftLook.of(g.look).own, id = g.watchId
        guard let id, watched(g) != nil else { return Before(watchId: id, own: own, end: .none, undo: {}) }
        let alone = !app.store.allShopGifts.contains { $0.id != g.id && $0.state == ShopGift.idea && $0.watchId == id }
        let b = own && alone ? Before(watchId: id, own: own, end: .stopped, undo: stopWatch(id)) : Before(watchId: id, own: own, end: .left, undo: {})
        link(g.id, nil, own: false)
        return b
    }

    /// What the looks of an idea found, as pages of a watch: the sure ones, and the doubtful ones for later.
    private func pages(_ g: ShopGift) -> [Pick] {
        let l = GiftPage.view(g, searchOn: true)
        func pick(_ p: GiftProduct, _ doubt: Bool) -> Pick {
            Pick(host: p.host, url: p.url, title: p.name, offer: PriceRead.Offer(cents: p.cents, currency: p.currency, deliveryCents: p.delivery, listCents: -1, title: p.name), ticked: !doubt, doubt: doubt, source: p.source)
        }
        return ([l.first].compactMap(\.self) + l.others).filter { $0.cents >= 0 }.map { pick($0, false) } + l.doubts.map { pick($0, true) }
    }

    /// Watches what shops have for the idea, all of it with one tap. Nothing is read again. While a look is under way the watch starts with
    /// what that look finds. Gives the Undo, or nil when it is watched already.
    func watchGift(_ id: UUID) -> GiftMarked? {
        guard let g = app.store.shopGift(id), g.state == ShopGift.idea, watched(g) == nil else { return nil }
        let l = GiftLook.of(g.look), looking = giftLive[id] != nil && l.fault == GiftLook.stopped, was = g.watchId
        let words = l.words.isEmpty ? GiftPage.words(g.idea, GiftPage.names(g)) : l.words
        let made = startWatch(PriceWatch(folderId: g.folderId, name: g.idea, words: words), pages: looking ? [] : pages(g), readAt: l.at > 0 ? Date(milliseconds: l.at) : .now)
        link(id, made, own: true)
        let n = app.store.pages(of: made).count(where: \.isOn)
        // Without anything found the watch looks by itself.
        if !looking, n == 0 { lookInShops(made) }
        return GiftMarked(said: n > 0 ? "Watching \(n) \(n == 1 ? "item" : "items")" : "Watching \(WatchRules.short(g.idea))") { [weak self] in self?.undoWatch(made); self?.link(id, was, own: l.own) }
    }

    /// A look of an idea has ended: a watch that was started meanwhile gets what it found.
    private func fillGiftWatch(_ id: UUID) {
        guard let g = app.store.shopGift(id), let s = watched(g), s.pages.isEmpty, s.watch.fault == WatchRules.stopped else { return }
        fillWatch(s.watch.id, pages(g), readAt: .now)
    }

    /// What was done, for the line with Undo.
    struct GiftMarked { let said: String, undo: () -> Void, at = Date.now
        init(said: String, undo: @escaping () -> Void) { self.said = said; self.undo = undo }
        /// The page that shows it may open much later.
        var fresh: Bool { Date.now.timeIntervalSince(at) < 10 }
    }

    func stopWatchingGift(_ id: UUID) -> GiftMarked? {
        guard let g = app.store.shopGift(id) else { return nil }
        let b = endWatch(g)
        guard b.end != .none else { return nil }
        return GiftMarked(said: b.end == .stopped ? "Its prices are no longer watched" : "Taken off this idea. Its prices are still watched.") { [weak self] in self?.putBack(id, b) }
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
