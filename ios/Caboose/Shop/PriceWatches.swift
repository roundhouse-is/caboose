import Foundation
import SwiftData

/// A watch with its pages and the drops of today, for its page, its row and its card.
@MainActor struct WatchState {
    let watch: PriceWatch, pages: [ShopWatch]
    /// The prices of each page, the oldest first.
    let record: [UUID: [ShopPrice]]
    let drops: [UUID: ShopDeal]
    /// The watched pages, cheapest first; one that is sold out or has no price comes last.
    let on: [ShopWatch]
    let doubts: [ShopWatch]
    /// What prices are compared in. A page in another currency is not among the cheapest, whatever its number is.
    let currency: String

    init(_ store: Store, _ watch: PriceWatch, today: Day = Day(.now, .current)) {
        let pages = store.pages(of: watch.id), record = Dictionary(uniqueKeysWithValues: pages.map { ($0.id, $0.prices) }), ids = Set(pages.map(\.id))
        func total(_ p: ShopWatch) -> Int { record[p.id]?.last.flatMap { $0.sold ? nil : $0.totalCents } ?? Int.max }
        let unit = WatchRules.unit(target: watch.targetCents >= 0 ? watch.targetCurrency : "", pages.filter(\.isOn).compactMap { record[$0.id]?.last?.currency })
        func apart(_ p: ShopWatch) -> Int { record[p.id]?.last?.currency == unit ? 0 : 1 }
        func sorted(_ state: String) -> [ShopWatch] {
            pages.filter { $0.state == state }.enumerated().sorted { (apart($0.element), total($0.element), $0.offset) < (apart($1.element), total($1.element), $1.offset) }.map(\.element)
        }
        currency = unit
        self.watch = watch; self.pages = pages; self.record = record
        drops = Dictionary(store.allShopDeals.filter { !$0.gone && ids.contains($0.watchId) && Day($0.at, .current) == today }.map { ($0.watchId, $0) }, uniquingKeysWith: { a, _ in a })
        on = sorted("on"); doubts = sorted(ShopWatch.doubt)
    }

    /// What the shop of `p` calls it, when that is not what was asked for.
    func own(_ p: ShopWatch) -> String { watch.kind == WatchRules.one ? WatchRules.title(asked: watch.name, title: p.title, host: p.host) : "" }
    /// The currencies of the pages when none of them has that of the person's price, so that nothing can reach it.
    var apart: [String] {
        guard watch.targetCents >= 0 else { return [] }
        var all: [String] = []
        for c in on.compactMap({ latest($0)?.currency }) where !all.contains(c) { all.append(c) }
        return all.contains(currency) ? [] : all
    }
    var best: ShopWatch? { on.first }
    func latest(_ p: ShopWatch) -> ShopPrice? { record[p.id]?.last }
    private var price: String { best.flatMap(latest).flatMap { $0.sold ? nil : Self.money($0) } ?? "" }
    private var shop: String { best.map { ShopName.of($0.host) } ?? "" }
    var row: String { WatchRules.row(watch.kind, on.count, price, shop) }
    var chat: String { WatchRules.chat(watch.kind, on.count, price, shop) }
    func shows(live: Bool, searchOn: Bool) -> WatchRules.Shows {
        WatchRules.shows(on: on.count, doubts: doubts.count, live: live, fault: watch.fault, searchOn: searchOn, link: !watch.link.isEmpty && !watch.more)
    }
    /// The price as the page of the shop has it, without delivery.
    static func money(_ p: ShopPrice) -> String { WatchRules.money(p.cents, p.currency) }
}

/// Starts, fills and ends the watches of the person. One tap or one sentence starts one; see docs/design/watch-by-one-tap.md.
extension ShopDesk {
    typealias Pick = ShopNameSearch.Pick
    /// A look under way: how many shop pages are done.
    struct WatchLive: Equatable { var read = 0, pages = 0 }
    /// What reads a page and searches. A test gives its own.
    struct WatchNet {
        var open: @MainActor (String) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault>
        var find: @MainActor (String, @escaping @MainActor (Int, Int) -> Void) async -> ShopNameSearch.Outcome
        var closed: @MainActor (String) async -> Bool
    }
    private var net: WatchNet { watchNet ?? WatchNet(open: { [self] in await readPage($0) }, find: { [self] words, onPage in
        await findByName(words, onPage: onPage) { url in await self.readPage(url, search: true) }
    }, closed: { [self] in await checker.closed($0) }) }

    func watchState(_ id: UUID?) -> WatchState? { app.store.priceWatch(id).map { WatchState(app.store, $0) } }

    // MARK: Start

    /// Starts a watch for `text` of the person, the words for a product or the link of a page, and looks in the background.
    @discardableResult func startWatch(_ text: String, target: ShopMoney.Sum? = nil, orderId: UUID? = nil, unit: String = "") -> UUID {
        let link = Self.linkIn(text), name = link.isEmpty ? GiftPage.clean(text, max: 200) : ShopName.of(Closed.host(of: link))
        let w = PriceWatch(folderId: openOrCreateShopping().id, name: name, words: link.isEmpty ? name : "", link: link, targetCents: target?.cents ?? -1, targetCurrency: target?.currency ?? "EUR", kind: link.isEmpty ? "" : WatchRules.one,
            more: link.isEmpty, fault: WatchRules.stopped, orderId: orderId, unit: unit)
        app.store.context.insert(w)
        saved()
        lookInShops(w.id)
        ShopCheck.scheduleNext()
        return w.id
    }
    private static func linkIn(_ text: String) -> String {
        let one = ShopLinks.one(text), all = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return !one.isEmpty ? one : ShopLinks.isLink(all) ? all : ""
    }

    /// Starts `w` with pages that were read already, so nothing is read again: those of a gift idea, or of a draft in an old chat. Without
    /// pages it waits for `fillWatch`. When the app ends before that, the watch looks by itself.
    @discardableResult func startWatch(_ w: PriceWatch, pages: [Pick], readAt: Date) -> UUID {
        w.fault = pages.isEmpty ? WatchRules.stopped : ""
        app.store.context.insert(w)
        if pages.isEmpty { saved() } else { fillWatch(w.id, pages, readAt: readAt) }
        ShopCheck.scheduleNext()
        return w.id
    }

    /// Gives a watch the `pages` that a look for something else has read.
    func fillWatch(_ id: UUID, _ pages: [Pick], readAt: Date) {
        guard let w = app.store.priceWatch(id) else { return }
        // The tap waits for no robots file: which sites close themselves to a daily check is told by the list alone.
        add(w, pages, closed: Set(pages.filter { Closed.isClosed($0.host) }.map(\.url)), readAt: readAt)
        w.fault = app.store.pages(of: id).isEmpty ? WatchRules.nothing : ""
        w.lookedAt = readAt
        w.nextDay = w.more ? Day(.now, .current).plus(days: 7).iso : ""
        saved()
        Task { [app] in await askKind(id); _ = app }
    }

    /// Undo of a start: nothing of the watch is left.
    func undoWatch(_ id: UUID) {
        cancelLook(id)
        let context = app.store.context
        for p in app.store.pages(of: id) {
            app.store.shopDeals(for: p.id).forEach(context.delete)
            app.store.shopAlerts(for: p.id).forEach(context.delete)
            if !pagesRead.contains(p.id) { context.delete(p) }
        }
        app.store.priceWatch(id).map(context.delete)
        saved()
    }

    /// Starts a watch from a card or a row elsewhere. Its page opens and offers the Undo.
    func beginWatch(_ text: String, orderId: UUID? = nil, unit: String = "", in router: Router) {
        let id = startWatch(text, orderId: orderId, unit: unit)
        begun = id
        router.path.append(.watch(id))
    }

    private func cancelLook(_ id: UUID) { watchJobs.removeValue(forKey: id)?.cancel(); watchLive[id] = nil }
    private func saved() { try? app.store.context.save(); bump() }

    // MARK: Look

    /// Looks in shops for the watch, one look at a time. `words` replaces its words, `anyway` skips the question if they are too wide.
    @discardableResult func lookInShops(_ id: UUID, words: String? = nil, anyway: Bool = false) -> Task<Void, Never>? {
        guard watchJobs[id] == nil else { return nil }
        watchLive[id] = WatchLive()
        let work = Task { @MainActor [app] in
            defer { _ = app }
            await runLook(id, words: words, anyway: anyway)
            // A look that was taken back has given its place to another one maybe.
            if !Task.isCancelled { watchJobs[id] = nil; watchLive[id] = nil }
        }
        watchJobs[id] = work
        // A look goes on for the half minute that every app gets. What is not done by then goes on when the app is open again.
        let stay = Stay(app.away, nil, now: { Stay.Now(line: "", share: 0) }, over: { [weak self] in self?.cancelLook(id) })
        Task { @MainActor in await work.value; stay.end(done: true) }
        return work
    }

    /// Waits for the look of `id`, if one is under way. It ends early when the waiting task is cancelled; the look goes on.
    func lookDone(_ id: UUID) async {
        guard let work = watchJobs[id] else { return }
        let (ended, end) = AsyncStream<Void>.makeStream()
        Task { await work.value; end.finish() }
        for await _ in ended {}
    }

    /// Goes on with every look that was cut short, and with those that waited for the web search to be on.
    func resumeWatches() {
        let on = canSearch, waits = Set(app.store.allShopGifts.filter { giftLive[$0.id] != nil }.compactMap(\.watchId))
        for w in runningWatches where !waits.contains(w.id) && (w.fault == WatchRules.stopped && (on || !w.link.isEmpty) || w.fault == WatchRules.off && on) { lookInShops(w.id) }
    }

    /// The watches that run now: none while they are paused or Your shopping is put away.
    var runningWatches: [PriceWatch] {
        guard let (folder, page) = app.store.shoppingFolder(), folder.state == .kept, !page.paused else { return [] }
        return app.store.priceWatches.filter(\.isOn)
    }

    /// One look. After every wait it asks whether the watch is still there: one that was taken back has no row, and none comes back.
    func runLook(_ id: UUID, words: String? = nil, anyway: Bool = false) async {
        let ask = words.map { GiftPage.clean($0, max: 200) }.flatMap { $0.isEmpty ? nil : $0 }, net = net
        func now() -> PriceWatch? { Task.isCancelled ? nil : app.store.priceWatch(id) }
        guard let w = now() else { return }
        if let ask { w.words = ask }
        w.fault = WatchRules.stopped
        saved()
        if !w.link.isEmpty, app.store.pages(of: id).isEmpty {
            let got = await net.open(w.link)
            guard let w = now() else { return }
            switch got {
            case .success(let p):
                add(w, [Self.pick(p)], closed: [], readAt: .now)
                w.fault = ""; w.lookedAt = .now
                if !p.title.isBlank { w.name = GiftPage.clean(p.title) }
                if w.words.isEmpty { w.words = GiftPage.clean(p.title) }
            case .failure(let f): w.fault = f.word
            }
            saved()
            if !w.more { return }
        }
        guard canSearch else { w.fault = WatchRules.off; saved(); return }
        if !anyway, ask == nil, app.store.pages(of: id).isEmpty, await chance(WatchRules.wideQuestion, .obj(("words", .string(w.words)))) ?? 0 >= WatchRules.sure {
            guard let w = now() else { return }
            w.fault = WatchRules.broad; saved(); return
        }
        guard now() != nil else { return }
        let got = await net.find(w.words) { [weak self] done, of in if self?.watchLive[id] != nil { self?.watchLive[id] = WatchLive(read: done, pages: of) } }
        await lookEnded(id, got, net: net)
    }

    /// Keeps what a look found, how it ended and when the next one is.
    private func lookEnded(_ id: UUID, _ got: ShopNameSearch.Outcome, net: WatchNet) async {
        guard !Task.isCancelled else { return }
        var finds: [Pick] = []
        if case .found(let d) = got { finds = d.all }
        let closed = await closedOnes(finds, net)
        guard !Task.isCancelled, let w = app.store.priceWatch(id) else { return }
        let had = app.store.pages(of: id).contains(where: \.isOn)
        add(w, finds, closed: closed, readAt: .now, foundAt: had ? .now : nil)
        let any = app.store.pages(of: id).contains(where: \.isOn), answered = got != .refused
        (w.nextDay, w.empty) = WatchRules.next(!answered ? WatchRules.refused : any ? WatchRules.found : WatchRules.nothing, empty: w.empty, today: Day(.now, .current))
        w.fault = !answered ? WatchRules.silent : any ? "" : WatchRules.nothing
        w.read = got.read
        if answered { w.lookedAt = .now }
        saved()
        await askKind(id)
    }

    /// One product or a kind of thing: asked once, when there is something to compare.
    private func askKind(_ id: UUID) async {
        guard let w = app.store.priceWatch(id), w.kind.isEmpty, !w.words.isEmpty else { return }
        let kind = WatchRules.kind(await chance(WatchRules.kindQuestion, .obj(("words", .string(w.words)))))
        guard !kind.isEmpty, let w = app.store.priceWatch(id) else { return }
        w.kind = kind
        saved()
    }

    static func pick(_ p: ShopCheck.PageResult) -> Pick {
        Pick(host: p.host, url: p.url, title: p.title, offer: p.offer, etag: p.etag, modified: p.modified, source: p.source, stated30Cents: p.stated30Cents, pieces: p.pieces, unit: p.unit, takesUsed: p.offer.used ? 1 : 0)
    }

    /// The pages of `finds` whose sites do not want the daily check. Asked only when there is a choice.
    private func closedOnes(_ finds: [Pick], _ net: WatchNet) async -> Set<String> {
        let sure = finds.filter { !$0.doubt }
        guard sure.count > 1 else { return [] }
        let asked = sure.map { p in Task { @MainActor in await net.closed(p.url) ? p.url : nil } }
        var out = Set<String>()
        for t in asked { if let url = await t.value { out.insert(url) } }
        return out
    }

    /// Watches the best of `finds`, one for each shop, and keeps the doubtful ones for the person. A page the watch knows already stays as it is.
    private func add(_ w: PriceWatch, _ finds: [Pick], closed: Set<String>, readAt: Date, foundAt: Date? = nil) {
        let known = app.store.pages(of: w.id)
        func new(_ p: Pick) -> Bool { !known.contains { $0.url == p.url || $0.host == p.host } }
        var hosts = Set<String>()
        let sure = finds.filter { !$0.doubt }.sorted { $0.offer.totalCents < $1.offer.totalCents }.filter { hosts.insert($0.host).inserted && new($0) }
        for url in WatchRules.choose(sure.map { .init(url: $0.url, total: $0.offer.totalCents, closed: closed.contains($0.url)) }, have: known.count(where: \.isOn)) {
            if let p = sure.first(where: { $0.url == url }) { insert(w, p, "on", readAt: readAt, foundAt: foundAt) }
        }
        for p in finds.filter({ $0.doubt && new($0) }).prefix(WatchRules.most) { insert(w, p, ShopWatch.doubt, readAt: readAt) }
    }

    private func insert(_ w: PriceWatch, _ p: Pick, _ state: String, readAt: Date, foundAt: Date? = nil) {
        let currency = p.offer.currency.isBlank ? "EUR" : p.offer.currency, title = GiftPage.clean(p.title)
        let page = ShopWatch(folderId: w.folderId, url: p.url, host: p.host, title: title.isEmpty ? w.name : title, currency: currency, state: state, checkedAt: readAt, etag: p.etag, modified: p.modified,
            groupId: w.id, orderId: w.orderId, pieces: max(1, p.pieces), piecesKnown: p.pieces > 0, unit: p.unit.isBlank ? w.unit : p.unit, foundAt: foundAt, note: p.note, takesUsed: p.takesUsed)
        page.prices = [ShopPrice(id: 1, at: readAt, cents: p.offer.cents, deliveryCents: p.offer.deliveryCents, listCents: p.offer.listCents, currency: currency, source: p.source, stated30Cents: p.stated30Cents, sold: p.offer.out)]
        app.store.context.insert(page)
    }

    // MARK: One more search a day

    static let searchDayKey = "shop.searchDay"
    private static let newPages = 4

    /// The one search of a day, for the watch whose turn it is. It reads at most four new pages, each only where the rules of its site allow
    /// it, and never in the browser: nobody waits for it.
    func findMore(now: Date = .now, search: (@MainActor (String) async throws -> WebFound)? = nil) async {
        let today = Day(now, .current), app = self.app, checker = self.checker, net = net
        guard app.defaults.string(forKey: Self.searchDayKey) != today.iso, canSearch else { return }
        let all = runningWatches.filter { $0.more && !$0.words.isEmpty && $0.fault != WatchRules.broad && watchLive[$0.id] == nil }
        let turn = WatchRules.turn(all.map { w in
            let pages = app.store.pages(of: w.id)
            return .init(id: w.id.uuidString, next: w.nextDay, bare: !pages.contains(where: \.isOn),
                gap: pages.contains { $0.state == "stopped" && $0.fault == "gone" && ($0.checkedAt ?? .distantPast) > (w.lookedAt ?? .distantPast) })
        }, today: today.iso)
        guard let w = all.first(where: { $0.id.uuidString == turn }) else { return }
        app.defaults.set(today.iso, forKey: Self.searchDayKey)
        let id = w.id, words = w.words, place = SearchWhere.phone(app.settings.language), query = ShopNameSearch.shopQuery(words, place.language)
        let hits = try? await (search ?? { try await app.find($0) })(query)
        guard !Task.isCancelled else { return }
        guard let hits, !hits.wikipedia else { await lookEnded(id, .refused, net: net); return }
        var known = Set(app.store.pages(of: id).map(\.host))
        let new = hits.hits.filter { h in Closed.host(of: h.url).isEmpty ? false : known.insert(Closed.host(of: h.url)).inserted }.prefix(Self.newPages)
        let got = await ShopNameSearch.run(name: words, hits: Array(new), home: .of(place.country), read: { url in
            if await net.closed(url) { return .failure(.robots) }
            return await checker.fetchPage(urlString: url, search: true, read: { await ShopReads.pageRead(app, text: $0) })
        }, score: { [self] in await score(words, $0) }, wants: { [self] in await wants(words, place.country) }, look: { await Wants.look(app, $0) })
        await lookEnded(id, got.all.isEmpty ? .nothing(read: got.read) : .found(got), net: net)
    }

    // MARK: What the person changes

    /// Ends a watch and gives its Undo.
    func stopWatch(_ id: UUID) -> () -> Void {
        let looking = watchLive[id] != nil, was = app.store.priceWatch(id)?.state ?? "stopped"
        cancelLook(id)
        app.store.priceWatch(id)?.state = "stopped"
        saved()
        return { [weak self] in
            guard let self else { return }
            app.store.priceWatch(id)?.state = was
            saved()
            if looking { lookInShops(id) }
        }
    }

    /// Gives a page another state, and gives its Undo.
    @discardableResult func setPage(_ page: ShopWatch, _ state: String) -> () -> Void {
        let was = page.state
        page.state = state
        saved()
        return { [weak self] in page.state = was; self?.saved() }
    }
    /// Watches a doubtful page and gives the Undo. Nil when `WatchRules.most` are watched already.
    func keepPage(_ page: ShopWatch) -> (() -> Void)? {
        guard let id = page.groupId, app.store.pages(of: id).count(where: \.isOn) < WatchRules.most else { return nil }
        return setPage(page, "on")
    }

    /// The person's own page for the watch, by a link or a name. Gives nil when it is watched now, else the words that say why not.
    func addOwnPage(_ id: UUID, _ text: String) async -> String? {
        let link = Self.linkIn(text), name = GiftPage.clean(text, max: 200), net = net
        let pick: Pick
        if !link.isEmpty {
            switch await net.open(link) {
            case .success(let p): pick = Self.pick(p)
            case .failure(let f): return WatchFaults.link(f)
            }
        } else {
            guard canSearch else { return WatchFaults.nameOff }
            let known = Set(app.store.pages(of: id).filter { $0.state != ShopWatch.doubt }.map(\.url))
            switch await net.find(name, { _, _ in }) {
            case .found(let d):
                guard let p = d.picks.first(where: { !known.contains($0.url) }) else {
                    // What the page does not state is for the person to look at, also when they asked for it by name.
                    guard let w = app.store.priceWatch(id) else { return nil }
                    let pages = app.store.pages(of: id), open = d.doubts.filter { d in !pages.contains { $0.url == d.url || $0.host == d.host } }
                    add(w, open, closed: [], readAt: .now)
                    saved()
                    return open.isEmpty ? WatchFaults.none(name) : WatchFaults.unsure
                }
                pick = p
            case .nothing: return WatchFaults.none(name)
            case .refused: return WatchFaults.refused
            }
        }
        guard let w = app.store.priceWatch(id) else { return nil }
        let pages = app.store.pages(of: id), same = pages.first { $0.url == pick.url }
        if same?.isOn == true { return WatchFaults.same }
        if pages.count(where: \.isOn) >= WatchRules.most { return WatchFaults.full }
        if let same { same.state = "on" } else { insert(w, pick, "on", readAt: .now) }
        saved()
        return nil
    }

    /// From now on the watch looks for more shops by itself, and does it at once.
    func findOtherShops(_ id: UUID) {
        guard let w = app.store.priceWatch(id) else { return }
        w.more = true
        if w.words.isEmpty { w.words = w.name }
        saved()
        lookInShops(id, anyway: true)
    }

    /// Sets the price of the person, or takes it out with nil, and gives the Undo.
    func setTarget(_ id: UUID, _ sum: ShopMoney.Sum?) -> () -> Void {
        guard let w = app.store.priceWatch(id) else { return {} }
        let was = (w.targetCents, w.targetCurrency)
        w.targetCents = sum?.cents ?? -1; w.targetCurrency = sum?.currency ?? w.targetCurrency
        saved()
        return { [weak self] in if let w = self?.app.store.priceWatch(id) { (w.targetCents, w.targetCurrency) = was }; self?.saved() }
    }

    func setPieces(_ page: ShopWatch, _ n: Int) { page.pieces = n; page.piecesKnown = true; saved() }

    /// The drops of a watch are seen, so Your turn no longer names them.
    func watchLooked(_ id: UUID) {
        let ids = Set(app.store.pages(of: id).map(\.id)), new = app.store.allShopDeals.filter { $0.lookedAt == nil && ids.contains($0.watchId) }
        guard !new.isEmpty else { return }
        for d in new { d.lookedAt = .now }
        saved()
    }

    /// The gift idea whose page shows this watch in its place.
    func giftOf(watch id: UUID) -> ShopGift? { app.store.allShopGifts.first { $0.watchId == id && $0.state == ShopGift.idea && GiftLook.of($0.look).own } }

    // MARK: Cheaper

    /// Keeps what got cheaper today in `w`, by the rules of `WatchRules.drops`. For something bought before also what costs less for each piece.
    func judge(_ w: PriceWatch, now: Date = .now, zone: TimeZone = .current) {
        let today = Day(now, zone), order = orderPiece(w.orderId)
        let all = app.store.pages(of: w.id).filter(\.isOn).map { p in (page: p, rows: p.prices, told: app.store.shopDeals(for: p.id).map(\.cents)) }
        let beside = Dictionary(uniqueKeysWithValues: all.map { p in (p.page.id, Self.beside(p.page, p.rows, order, zone: zone)) })
        let drops = WatchRules.drops(w.kind, all.map { p in
            WatchRules.Page(id: p.page.id.uuidString, checks: p.rows.map { .init(day: Day($0.at, zone).iso, total: $0.totalCents, sold: $0.sold, item: $0.cents, sent: $0.deliveryCents >= 0, currency: $0.currency) }, told: p.told, void: beside[p.page.id]?.void ?? false)
        }, target: w.targetCents, today: today.iso, currency: w.targetCurrency)
        for p in all {
            guard let last = p.rows.last else { continue }
            if let d = drops.first(where: { $0.id == p.page.id.uuidString }) {
                app.store.context.insert(ShopDeal(watchId: p.page.id, priceId: last.id, cents: d.total, at: now, verdict: d.price ? ShopDeal.mark : ShopDeal.lowest, lowCents: d.low))
            } else if let v = beside[p.page.id], !v.piece.isEmpty, !v.void, !last.sold, Day(last.at, zone) == today, !p.told.contains(last.totalCents) {
                app.store.context.insert(ShopDeal(watchId: p.page.id, priceId: last.id, cents: last.totalCents, at: now, verdict: ShopDeal.piece))
            }
        }
    }

    /// What stands beside the newest price of a page.
    static func beside(_ p: ShopWatch, _ rows: [ShopPrice], _ order: OrderPiece?, zone: TimeZone = .current) -> Verdict.Result {
        Verdict.of(record: rows.filter { $0.currency == rows.last?.currency }.map { .init(day: Day($0.at, zone), cents: $0.cents, deliveryCents: $0.deliveryCents) }, listCents: rows.last?.listCents ?? -1, stated30Cents: rows.last?.stated30Cents ?? -1,
            pieces: p.piecesKnown ? p.pieces : 0, unit: p.unit, orderTotalCents: order?.totalCents ?? -1, orderPieces: order?.qty ?? 1, orderDay: order?.day.iso ?? "")
    }

    typealias Told = (deal: ShopDeal, told: WatchRules.Told)
    /// What a notice and Your turn say of `deals`, by watch.
    static func told(_ store: Store, _ deals: [ShopDeal]) -> [(watch: PriceWatch, all: [Told])] {
        let pages = Dictionary(uniqueKeysWithValues: store.watched.map { ($0.id, $0) })
        var out: [(watch: PriceWatch, all: [Told])] = []
        for d in deals {
            guard let p = pages[d.watchId], let w = store.priceWatch(p.groupId) else { continue }
            let price = p.prices.first { $0.id == d.priceId }
            let t = WatchRules.Told(name: w.kind == WatchRules.one ? w.name : p.title, shop: ShopName.of(p.host), price: price?.cents ?? d.cents, low: d.lowCents,
                currency: price?.currency ?? p.currency, target: d.verdict == ShopDeal.mark ? w.targetCents : -1, piece: d.verdict == ShopDeal.piece ? (p.unit.isBlank ? "piece" : p.unit) : "", sent: price.map { $0.deliveryCents >= 0 } ?? true,
                page: w.kind == WatchRules.one ? WatchRules.title(asked: w.name, title: p.title, host: p.host) : "")
            if let i = out.firstIndex(where: { $0.watch.id == w.id }) { out[i].all.append((d, t)) } else { out.append((w, [(d, t)])) }
        }
        return out
    }

    /// Tells of all open drops in one notice.
    func tellDrops(now: Date = .now, zone: TimeZone = .current) async {
        guard !runningWatches.isEmpty else { return }
        let all = Self.told(app.store, app.store.openDeals.filter { $0.toldAt == nil }).flatMap(\.all)
        guard !all.isEmpty, await ShopBell.notifyIfNeeded(all, defaults: app.defaults, now: now, zone: zone) else { return }
        for d in all { d.deal.toldAt = now }
        try? app.store.context.save()
    }
}

extension PriceRead.Offer {
    /// With delivery, where the shop states it.
    nonisolated var totalCents: Int { cents + max(0, deliveryCents) }
}
