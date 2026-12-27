import BackgroundTasks
import Foundation

/// Checks watched product pages with robots.txt caching, conditional requests, and `Web.appAgent`.
final class ShopCheck {
    nonisolated static let wakeId = "is.roundhouse.caboose.shop"
    nonisolated static let staleSeconds: TimeInterval = 12 * 3600

    enum PageFault: Error, Equatable, Sendable { case robots, noPrice, failed, server, gone
        /// No web search answered.
        case search
        /// A list of offers, so no price on it is that of one product.
        case many
    }

    struct PageResult: Equatable, Sendable {
        var title: String, host: String, url: String
        var offer: PriceRead.Offer
        var etag: String = ""
        var modified: String = ""
        var source: String = "page"
        var stated30Cents: Int = -1
        var pieces: Int = 0
        var unit: String = ""
        var piecesKnown: Bool = false
        /// How its visible text begins, to tell what kind of page it is.
        var start: String = ""
    }

    private struct RobotsCache: Codable {
        var day: String
        var status: Int
        var body: String
    }

    let session: URLSession
    let defaults: UserDefaults

    init(session: URLSession = ShopCheck.defaultSession(), defaults: UserDefaults = .standard) {
        self.session = session
        self.defaults = defaults
    }

    static func defaultSession() -> URLSession {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 20
        return URLSession(configuration: cfg)
    }

    static func visible(html: String, url: URL) async -> String {
        let page = await Web.read(html: html, at: url, cut: false, facts: true)
        return ([page.title, page.text].filter { !$0.isEmpty }).joined(separator: "\n")
    }

    static func accepted(_ text: String, _ raw: String) -> PageRead.Result? {
        guard let start = raw.firstIndex(of: "{"), let end = raw.lastIndex(of: "}"), let j = JSON.parse(String(raw[start...end])) else { return nil }
        return PageRead.accept(text: text, answer: j)
    }

    /// Next to no words: scripts draw the page, or it is a check before the page.
    static let thin = 200
    static let daySeconds: TimeInterval = 24 * 3600
    /// Faults of the plain check that the browser may get past, when the person has Your shopping open.
    static let browserFaults: Set<String> = ["robots", "answered", "noprice"]

    /// A watch whose page is read only in the browser, while the person has Your shopping open: it was read there before, or its site's
    /// terms forbid background reads.
    static func byVisit(_ w: ShopWatch) -> Bool { w.latestPrice?.source == "browser" || Closed.isClosed(w.host) }

    /// Reads a page the person asked for, by its link or by a product's name. It is their visit (owner, 21 Dec 2026), so robots rules, which
    /// are for crawlers, do not stop it; the daily check in the background keeps them. The plain read comes first. When that is turned away
    /// or finds no price, `draw` renders the page in the browser. `search`: one of many results, where a page that was read and has no
    /// price is no shop, so it is not drawn as well.
    func fetchPage(urlString: String, search: Bool = false, read: ((String) async -> String?)? = nil, draw: ((URL) async -> String?)? = nil) async -> Result<PageResult, PageFault> {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed), let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme), let host = url.host?.lowercased(), !host.isEmpty else { return .failure(.failed) }
        if ShopLinks.isSearch(trimmed, priced: true) { return .failure(.many) }
        let plain = await plainPage(url, host: host, read: read)
        guard case .failure(let fault) = plain, fault != .gone, fault != .many, !(search && fault == .noPrice), let html = await draw?(url) else { return plain }
        return await Self.priced(html, url: url, host: host, drawn: true, read: read) ?? plain
    }

    /// The price a page shows: structured data first, then the model on its visible text. Nil when neither has one. `drawn`: the browser drew it.
    static func priced(_ html: String, url: URL, host: String, drawn: Bool, read: ((String) async -> String?)?) async -> Result<PageResult, PageFault>? {
        let byCode = PriceRead.of(html: html, pageUrl: url.absoluteString), text = await visible(html: html, url: url)
        var model: PageRead.Result?
        if (byCode?.listCents ?? 0) >= 0, let raw = await read?(text) { model = accepted(text, raw) }
        if byCode?.gone == true || (byCode == nil && model?.gone == true) { return .failure(.gone) }
        if byCode == nil, model?.many == true { return .failure(.many) }
        guard var offer = byCode ?? model.flatMap({ $0.cents >= 0 ? $0.offer : nil }) else { return nil }
        if offer.title.isEmpty { offer.title = host }
        let pieces = model?.pieces ?? 0
        return .success(PageResult(title: offer.title, host: host, url: url.absoluteString, offer: offer, source: drawn ? "browser" : byCode == nil ? "model" : "page",
            stated30Cents: model?.stated30Cents ?? -1, pieces: pieces, unit: model?.unit ?? "", piecesKnown: pieces > 0, start: String(text.prefix(Wants.start))))
    }

    /// One check of a watch in the browser, as the person's visit when they open Your shopping. True when a price row was added.
    func visit(_ watch: ShopWatch, now: Date = .now, read: ((String) async -> String?)?, draw: (URL) async -> String?) async -> Bool {
        guard let url = URL(string: watch.url), let html = await draw(url) else { setFault(watch, "answered", at: now); return false }
        switch await Self.priced(html, url: url, host: watch.host, drawn: true, read: read) {
        case .success(let p):
            guard let takes = Self.takes(watch.takesUsed, used: p.offer.used) else { setFault(watch, "used", at: now); return false }
            watch.takesUsed = takes
            var list = watch.prices
            let cur = p.offer.currency.isEmpty ? watch.currency : p.offer.currency
            list.append(ShopPrice(id: (list.map(\.id).max() ?? 0) + 1, at: now, cents: p.offer.cents, deliveryCents: p.offer.deliveryCents, listCents: p.offer.listCents, currency: cur, source: p.source, stated30Cents: p.stated30Cents, sold: p.offer.out))
            watch.prices = list
            watch.currency = cur
            watch.fault = ""; watch.faultSince = nil; watch.checkedAt = now
            return true
        case .failure(let f): setFault(watch, f.word, at: now)
        case nil: setFault(watch, "noprice", at: now)
        }
        return false
    }

    private func plainPage(_ url: URL, host: String, read: ((String) async -> String?)?) async -> Result<PageResult, PageFault> {
        var req = URLRequest(url: url)
        req.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("text/html,application/xhtml+xml;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")
        guard let (data, resp) = await fetch(req) else { return .failure(.failed) }
        if [404, 410].contains(resp.statusCode) { return .failure(.gone) }
        guard (200..<300).contains(resp.statusCode) else { return .failure(.failed) }
        let html = Self.decodeHtml(data, response: resp), finalUrl = resp.url ?? url
        if PriceRead.of(html: html, pageUrl: finalUrl.absoluteString) == nil, await Self.visible(html: html, url: finalUrl).count < Self.thin { return .failure(.failed) }
        guard let got = await Self.priced(html, url: finalUrl, host: host, drawn: false, read: read) else { return .failure(.noPrice) }
        return got.map { p in
            var p = p
            p.etag = resp.value(forHTTPHeaderField: "ETag") ?? ""; p.modified = resp.value(forHTTPHeaderField: "Last-Modified") ?? ""
            return p
        }
    }

    /// Checks one watch, updating its prices, ETag/Last-Modified, fault, and `checkedAt`.
    /// Returns true when a new price row was appended.
    @discardableResult
    func check(_ watch: ShopWatch, now: Date = .now, zone: TimeZone = .current, read: ((String) async -> String?)? = nil) async -> Bool {
        guard let url = URL(string: watch.url),
              let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = url.host?.lowercased(), !host.isEmpty else {
            setFault(watch, "answered", at: now)
            return false
        }
        if Closed.isClosed(host) { setFault(watch, "robots", at: now); return false }
        let path = Self.requestPath(url)
        let robotsAnswer = await robotsStatus(scheme: scheme, host: host, path: path, now: now, zone: zone)
        if robotsAnswer == .refused {
            setFault(watch, "robots", at: now)
            return false
        }
        if robotsAnswer == .notnow {
            return false
        }

        var req = URLRequest(url: url)
        req.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("text/html,application/xhtml+xml;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")
        if !watch.etag.isEmpty { req.setValue(watch.etag, forHTTPHeaderField: "If-None-Match") }
        if !watch.modified.isEmpty { req.setValue(watch.modified, forHTTPHeaderField: "If-Modified-Since") }

        guard let (data, resp) = await fetch(req) else {
            setFault(watch, "answered", at: now)
            return false
        }

        if resp.statusCode == 304 {
            if let prev = watch.latestPrice {
                var list = watch.prices
                let nextId = (list.map(\.id).max() ?? 0) + 1
                list.append(ShopPrice(id: nextId, at: now, cents: prev.cents, deliveryCents: prev.deliveryCents, listCents: prev.listCents, currency: prev.currency, source: "same", stated30Cents: prev.stated30Cents, sold: prev.sold))
                watch.prices = list
            }
            watch.fault = ""
            watch.faultSince = nil
            watch.checkedAt = now
            return true
        }

        if [404, 410].contains(resp.statusCode) { setFault(watch, "gone", at: now); return false }
        guard (200..<300).contains(resp.statusCode) else {
            setFault(watch, "answered", at: now)
            return false
        }

        let html = Self.decodeHtml(data, response: resp)
        let finalUrl = resp.url ?? url
        let byCode = PriceRead.of(html: html, pageUrl: finalUrl.absoluteString)
        var stated30 = -1
        var pieces = 0
        var unit = ""
        if let offer = byCode {
            if offer.gone { setFault(watch, "gone", at: now); return false }
            guard let takes = Self.takes(watch.takesUsed, used: offer.used) else { setFault(watch, "used", at: now); return false }
            if offer.listCents >= 0 {
                let text = await Self.visible(html: html, url: finalUrl)
                let result: PageRead.Result? = if let read, let raw = await read(text) { Self.accepted(text, raw) } else { nil }
                guard let result else { setFault(watch, "server", at: now); return false }
                stated30 = result.stated30Cents
                pieces = result.pieces; unit = result.unit
            }
            var list = watch.prices
            let nextId = (list.map(\.id).max() ?? 0) + 1
            let cur = offer.currency.isEmpty ? watch.currency : offer.currency
            watch.takesUsed = takes
            list.append(ShopPrice(id: nextId, at: now, cents: offer.cents, deliveryCents: offer.deliveryCents, listCents: offer.listCents, currency: cur, source: "page", stated30Cents: stated30, sold: offer.out))
            watch.prices = list
            if watch.title.isEmpty && !offer.title.isEmpty { watch.title = offer.title }
            if !offer.currency.isEmpty { watch.currency = offer.currency }
            if pieces > 0 { watch.pieces = pieces; watch.unit = unit; watch.piecesKnown = true }
        } else {
            let text = await Self.visible(html: html, url: finalUrl)
            let result: PageRead.Result? = if let read, let raw = await read(text) { Self.accepted(text, raw) } else { nil }
            guard let result else { setFault(watch, "server", at: now); return false }
            if result.gone { setFault(watch, "gone", at: now); return false }
            guard result.cents >= 0 else { setFault(watch, result.many ? "many" : "noprice", at: now); return false }
            guard let takes = Self.takes(watch.takesUsed, used: result.used) else { setFault(watch, "used", at: now); return false }
            watch.takesUsed = takes
            var list = watch.prices
            let nextId = (list.map(\.id).max() ?? 0) + 1
            let cur = result.currency.isEmpty ? watch.currency : result.currency
            list.append(ShopPrice(id: nextId, at: now, cents: result.cents, deliveryCents: result.deliveryCents, listCents: result.listCents, currency: cur, source: "model", stated30Cents: result.stated30Cents, sold: result.offer.out))
            watch.prices = list
            if watch.title.isEmpty && !result.title.isEmpty { watch.title = result.title }
            if !result.currency.isEmpty { watch.currency = result.currency }
            if result.pieces > 0 { watch.pieces = result.pieces; watch.unit = result.unit; watch.piecesKnown = true }
        }
        if let etag = resp.value(forHTTPHeaderField: "ETag"), !etag.isEmpty { watch.etag = etag }
        if let mod = resp.value(forHTTPHeaderField: "Last-Modified"), !mod.isEmpty { watch.modified = mod }
        watch.fault = ""
        watch.faultSince = nil
        watch.checkedAt = now
        return true
    }

    /// What a page that `takes` used ones or not takes after a day on which it sold a `used` one or a new one, see `ShopWatch.takesUsed`.
    /// Nil: the price of the day does not count.
    nonisolated static func takes(_ takes: Int, used: Bool) -> Int? { takes < 0 ? (used ? 1 : 0) : takes == 1 || !used ? takes : nil }

    static func scheduleNext(now: Date = .now, zone: TimeZone = .current) {
        let tomorrow = Day(now, zone).plus(days: 1)
        let minute = 7 * 60 + Int.random(in: 0..<180)
        let req = BGAppRefreshTaskRequest(identifier: wakeId)
        req.earliestBeginDate = Moment(tomorrow, minute).date(zone)
        try? BGTaskScheduler.shared.submit(req)
        if let at = req.earliestBeginDate { RunLog.shared.ask(.watch, at: at, now: now) }
    }

    private func setFault(_ watch: ShopWatch, _ fault: String, at now: Date) {
        if watch.fault != fault || watch.faultSince == nil { watch.faultSince = now }
        watch.fault = fault
        watch.checkedAt = now
    }

    /// Whether the rules of the site keep the daily check away from `url`.
    func closed(_ url: String, now: Date = .now, zone: TimeZone = .current) async -> Bool {
        guard let u = URL(string: url), let scheme = u.scheme?.lowercased(), let host = u.host?.lowercased(), !Closed.isClosed(host) else { return true }
        return await robotsStatus(scheme: scheme, host: host, path: Self.requestPath(u), now: now, zone: zone) != .allowed
    }

    private func robotsStatus(scheme: String, host: String, path: String, now: Date, zone: TimeZone) async -> Robots.Answer {
        let today = Day(now, zone).iso
        let key = "shop.robots.\(host)"
        if let data = defaults.data(forKey: key),
           let cached = try? JSONDecoder().decode(RobotsCache.self, from: data),
           cached.day == today {
            return Robots.allows(body: cached.body, status: cached.status, path: path)
        }
        guard let robotsUrl = URL(string: "\(scheme)://\(host)/robots.txt") else { return .notnow }
        var req = URLRequest(url: robotsUrl)
        req.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        let status: Int
        let body: String
        if let (data, resp) = await fetch(req) {
            status = resp.statusCode
            body = String(decoding: data.prefix(200_000), as: UTF8.self)
        } else { status = 0; body = "" }
        if status != 0 && !(500..<600).contains(status) {
            if let encoded = try? JSONEncoder().encode(RobotsCache(day: today, status: status, body: body)) {
                defaults.set(encoded, forKey: key)
            }
        }
        return Robots.allows(body: body, status: status, path: path)
    }

    private func fetch(_ request: URLRequest) async -> (Data, HTTPURLResponse)? {
        do {
            let (data, resp) = try await session.data(for: request)
            guard let http = resp as? HTTPURLResponse else { return nil }
            return (data, http)
        } catch { return nil }
    }

    private static func requestPath(_ url: URL) -> String {
        let p = url.path.isEmpty ? "/" : url.path
        if let q = url.query, !q.isEmpty { return "\(p)?\(q)" }
        return p
    }

    private static func decodeHtml(_ data: Data, response: HTTPURLResponse) -> String {
        let capped = data.prefix(3_000_000)
        if response.textEncodingName?.lowercased().hasPrefix("iso-8859") == true {
            return String(data: capped, encoding: .isoLatin1) ?? ""
        }
        return String(decoding: capped, as: UTF8.self)
    }
}
