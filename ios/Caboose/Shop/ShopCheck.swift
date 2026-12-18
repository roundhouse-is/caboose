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

    /// Probes a user-supplied product URL for the Add a watch draft sheet.
    func probe(urlString: String, now: Date = .now, zone: TimeZone = .current) async -> ProbeResult {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed),
              let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = url.host?.lowercased(), !host.isEmpty else {
            return .failed
        }

        let path = Self.requestPath(url)
        let robotsAnswer = await robotsStatus(scheme: scheme, host: host, path: path, now: now, zone: zone)
        if robotsAnswer == .refused { return .robots }
        if robotsAnswer == .notnow { return .failed }

        var req = URLRequest(url: url)
        req.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("text/html,application/xhtml+xml;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")

        guard let (data, resp) = await fetch(req), (200..<300).contains(resp.statusCode) else {
            return .failed
        }
        let html = Self.decodeHtml(data, response: resp)
        let finalUrl = resp.url?.absoluteString ?? trimmed
        guard let offer = PriceRead.of(html: html, pageUrl: finalUrl) else {
            return .noPrice
        }
        let title = offer.title.isEmpty ? host : offer.title
        return .draft(title: title, host: host, url: finalUrl, offer: offer)
    }

    /// Checks one watch, updating its prices, ETag/Last-Modified, fault, and `checkedAt`.
    /// Returns true when a new price row was appended.
    @discardableResult
    func check(_ watch: ShopWatch, now: Date = .now, zone: TimeZone = .current) async -> Bool {
        guard let url = URL(string: watch.url),
              let scheme = url.scheme?.lowercased(), ["http", "https"].contains(scheme),
              let host = url.host?.lowercased(), !host.isEmpty else {
            setFault(watch, "answered", at: now)
            return false
        }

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
        if !watch.etag.isEmpty {
            req.setValue(watch.etag, forHTTPHeaderField: "If-None-Match")
        }
        if !watch.modified.isEmpty {
            req.setValue(watch.modified, forHTTPHeaderField: "If-Modified-Since")
        }

        guard let (data, resp) = await fetch(req) else {
            setFault(watch, "answered", at: now)
            return false
        }

        if resp.statusCode == 304 {
            if let prev = watch.latestPrice {
                var list = watch.prices
                let nextId = (list.map(\.id).max() ?? 0) + 1
                list.append(ShopPrice(
                    id: nextId,
                    at: now,
                    cents: prev.cents,
                    deliveryCents: prev.deliveryCents,
                    listCents: prev.listCents,
                    currency: prev.currency,
                    source: "same"
                ))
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

        if let etag = resp.value(forHTTPHeaderField: "ETag"), !etag.isEmpty {
            watch.etag = etag
        }
        if let mod = resp.value(forHTTPHeaderField: "Last-Modified"), !mod.isEmpty {
            watch.modified = mod
        }

        let html = Self.decodeHtml(data, response: resp)
        let finalUrl = resp.url?.absoluteString ?? watch.url
        guard let offer = PriceRead.of(html: html, pageUrl: finalUrl) else {
            setFault(watch, "noprice", at: now)
            return false
        }

        var list = watch.prices
        let nextId = (list.map(\.id).max() ?? 0) + 1
        let cur = offer.currency.isEmpty ? watch.currency : offer.currency
        list.append(ShopPrice(
            id: nextId,
            at: now,
            cents: offer.cents,
            deliveryCents: offer.deliveryCents,
            listCents: offer.listCents,
            currency: cur,
            source: "page"
        ))
        watch.prices = list
        if watch.title.isEmpty && !offer.title.isEmpty { watch.title = offer.title }
        if !offer.currency.isEmpty { watch.currency = offer.currency }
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
    }

    private func setFault(_ watch: ShopWatch, _ fault: String, at now: Date) {
        if watch.fault != fault || watch.faultSince == nil {
            watch.faultSince = now
        }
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

        guard let robotsUrl = URL(string: "\(scheme)://\(host)/robots.txt") else {
            return .notnow
        }
        var req = URLRequest(url: robotsUrl)
        req.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")

        let status: Int
        let body: String
        if let (data, resp) = await fetch(req) {
            status = resp.statusCode
            body = String(decoding: data.prefix(200_000), as: UTF8.self)
        } else {
            status = 0
            body = ""
        }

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
        } catch {
            return nil
        }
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
