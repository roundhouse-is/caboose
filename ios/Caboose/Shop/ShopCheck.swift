import BackgroundTasks
import Foundation

/// Checks watched product pages with robots.txt caching, conditional requests, and `Web.appAgent`.
final class ShopCheck {
    nonisolated static let wakeId = "is.roundhouse.caboose.shop"
    nonisolated static let staleSeconds: TimeInterval = 12 * 3600

    enum ProbeResult: Equatable, Sendable {
        case draft(title: String, host: String, url: String, offer: PriceRead.Offer)
        case robots
        case noPrice
        case failed
    }

    enum PageFault: Error, Equatable, Sendable { case robots, noPrice, failed, server }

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
        let page = await Web.read(html: html, at: url, cut: false)
        return ([page.title, page.text].filter { !$0.isEmpty }).joined(separator: "\n")
    }

    static func accepted(_ text: String, _ raw: String) -> PageRead.Result? {
        guard let start = raw.firstIndex(of: "{"), let end = raw.lastIndex(of: "}"), let j = JSON.parse(String(raw[start...end])) else { return nil }
        return PageRead.accept(text: text, answer: j)
    }

    /// Reads a product page for the Add a watch sheet, or one changed watch page.
    func fetchPage(urlString: String, now: Date = .now, zone: TimeZone = .current, read: ((String) async -> String?)? = nil) async -> Result<PageResult, PageFault> {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed), let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme), let host = url.host?.lowercased(), !host.isEmpty else { return .failure(.failed) }
        if Closed.isClosed(host) { return .failure(.robots) }
        let path = Self.requestPath(url)
        let robotsAnswer = await robotsStatus(scheme: scheme, host: host, path: path, now: now, zone: zone)
        if robotsAnswer == .refused { return .failure(.robots) }
        if robotsAnswer == .notnow { return .failure(.server) }

        var req = URLRequest(url: url)
        req.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("text/html,application/xhtml+xml;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")
        guard let (data, resp) = await fetch(req), (200..<300).contains(resp.statusCode) else { return .failure(.failed) }
        let html = Self.decodeHtml(data, response: resp)
        let finalUrl = resp.url ?? url
        let byCode = PriceRead.of(html: html, pageUrl: finalUrl.absoluteString)
        var model: PageRead.Result? = nil
        if byCode == nil || (byCode?.listCents ?? -1) >= 0 {
            let text = await Self.visible(html: html, url: finalUrl)
            if let read, let raw = await read(text) { model = Self.accepted(text, raw) }
            else if byCode != nil, byCode?.listCents ?? -1 >= 0 { return .failure(.server) }
            else if byCode == nil, read == nil { return .failure(.server) }
        }
        if let offer = byCode {
            let title = offer.title.isEmpty ? host : offer.title
            let pieces = model?.pieces ?? 0
            return .success(PageResult(title: title, host: host, url: finalUrl.absoluteString, offer: offer, etag: resp.value(forHTTPHeaderField: "ETag") ?? "", modified: resp.value(forHTTPHeaderField: "Last-Modified") ?? "", source: "page", stated30Cents: model?.stated30Cents ?? -1, pieces: pieces, unit: model?.unit ?? "", piecesKnown: pieces > 0))
        }
        guard let model, model.cents >= 0 else { return .failure(.noPrice) }
        let offer = PriceRead.Offer(cents: model.cents, currency: model.currency, deliveryCents: model.deliveryCents, listCents: model.listCents, title: model.title.isEmpty ? host : model.title)
        return .success(PageResult(title: offer.title, host: host, url: finalUrl.absoluteString, offer: offer, etag: resp.value(forHTTPHeaderField: "ETag") ?? "", modified: resp.value(forHTTPHeaderField: "Last-Modified") ?? "", source: "model", stated30Cents: model.stated30Cents, pieces: model.pieces, unit: model.unit, piecesKnown: model.pieces > 0))
    }

    /// Probes a user-supplied product URL for the Add a watch draft sheet.
    func probe(urlString: String, now: Date = .now, zone: TimeZone = .current) async -> ProbeResult {
        switch await fetchPage(urlString: urlString, now: now, zone: zone) {
        case .success(let p): return .draft(title: p.title, host: p.host, url: p.url, offer: p.offer)
        case .failure(.robots): return .robots
        case .failure(.noPrice): return .noPrice
        case .failure: return .failed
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
                list.append(ShopPrice(id: nextId, at: now, cents: prev.cents, deliveryCents: prev.deliveryCents, listCents: prev.listCents, currency: prev.currency, source: "same", stated30Cents: prev.stated30Cents))
                watch.prices = list
            }
            watch.fault = ""
            watch.faultSince = nil
            watch.checkedAt = now
            return true
        }

        guard (200..<300).contains(resp.statusCode) else {
            setFault(watch, "answered", at: now)
            return false
        }

        let html = Self.decodeHtml(data, response: resp)
        let finalUrl = resp.url ?? url
        let week = (try? DateFormatter.isoWeek.string(from: now)) ?? ""
        let byCode = PriceRead.of(html: html, pageUrl: finalUrl.absoluteString)
        var stated30 = -1
        var pieces = 0
        var unit = ""
        var piecesKnown = false
        if let offer = byCode {
            if offer.listCents >= 0 {
                let text = await Self.visible(html: html, url: finalUrl)
                let result: PageRead.Result? = if let read, let raw = await read(text) { Self.accepted(text, raw) } else { nil }
                guard let result else { setFault(watch, "server", at: now); return false }
                stated30 = result.stated30Cents
                pieces = result.pieces; unit = result.unit; piecesKnown = pieces > 0
            }
            var list = watch.prices
            let nextId = (list.map(\.id).max() ?? 0) + 1
            let cur = offer.currency.isEmpty ? watch.currency : offer.currency
            list.append(ShopPrice(id: nextId, at: now, cents: offer.cents, deliveryCents: offer.deliveryCents, listCents: offer.listCents, currency: cur, source: "page", stated30Cents: stated30))
            watch.prices = list
            if watch.title.isEmpty && !offer.title.isEmpty { watch.title = offer.title }
            if !offer.currency.isEmpty { watch.currency = offer.currency }
            if pieces > 0 { watch.pieces = pieces; watch.unit = unit; watch.piecesKnown = true }
            _ = week
        } else {
            let text = await Self.visible(html: html, url: finalUrl)
            let result: PageRead.Result? = if let read, let raw = await read(text) { Self.accepted(text, raw) } else { nil }
            guard let result else { setFault(watch, "server", at: now); return false }
            guard result.cents >= 0 else { setFault(watch, "noprice", at: now); return false }
            var list = watch.prices
            let nextId = (list.map(\.id).max() ?? 0) + 1
            let cur = result.currency.isEmpty ? watch.currency : result.currency
            list.append(ShopPrice(id: nextId, at: now, cents: result.cents, deliveryCents: result.deliveryCents, listCents: result.listCents, currency: cur, source: "model", stated30Cents: result.stated30Cents))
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

    static func faultText(_ watch: ShopWatch, zone: TimeZone = .current) -> String {
        switch watch.fault {
        case "robots":
            return "Its site asks apps not to read it. Not checked."
        case "noprice":
            let day = watch.faultSince.map { ActionRules.dayText(Day($0, zone)) } ?? ""
            return day.isEmpty ? "Could not find the price on this page." : "Could not find the price on this page since \(day)"
        case "answered":
            let day = watch.faultSince.map { ActionRules.dayText(Day($0, zone)) } ?? ""
            return day.isEmpty ? "The shop's page did not answer." : "The shop's page did not answer since \(day)"
        case "server":
            return "Waiting for your server to read this page"
        default:
            return ""
        }
    }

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

extension DateFormatter {
    nonisolated static let isoWeek: DateFormatter = {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"; return f
    }()
}
