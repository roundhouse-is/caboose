import Foundation

/// Links shared to Caboose, and product name searches for watches.
nonisolated enum ShopLinks {
    private static let link = Finder(#"https?://[^\s<>"']+"#)

    static func one(_ text: String) -> String {
        var seen: [String] = []
        for m in link.groups(text) {
            var s = m[0] ?? ""
            while let l = s.last, ".,;)]!?".contains(l) { s.removeLast() }
            if !s.isEmpty && !seen.contains(s) { seen.append(s) }
        }
        return seen.count == 1 ? seen[0] : ""
    }
    static func isLink(_ text: String) -> Bool {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return !one(t).isEmpty || (URLComponents(string: t).flatMap { ["http", "https"].contains($0.scheme?.lowercased() ?? "") && $0.host != nil } ?? false)
    }
}

nonisolated enum ShopNameSearch {
    static let maxResults = 8, maxPages = 5, match = 0.6, doubt = 0.25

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

    static func run(name: String, hits: [WebHit], read: @escaping (String) async -> Result<ShopCheck.PageResult, ShopCheck.PageFault>, score: @escaping (String) async -> Double?) async -> Draft {
        var seenLinks = Set<String>()
        var links: [String] = []
        for h in hits {
            let u = h.url.trimmingCharacters(in: .whitespacesAndNewlines)
            guard u.hasPrefix("http://") || u.hasPrefix("https://"), !Closed.urlClosed(u) else { continue }
            let key = u.split(separator: "#").first.map(String.init) ?? u
            if seenLinks.contains(key) { continue }
            seenLinks.insert(key); links.append(u)
            if links.count >= maxResults { break }
        }
        var picks: [Pick] = []
        var seenHosts = Set<String>()
        var attempted = 0
        for url in links {
            if attempted >= maxPages { break }
            attempted += 1
            guard case .success(let page) = await read(url) else { continue }
            if seenHosts.contains(page.host) || Closed.isClosed(page.host) { continue }
            seenHosts.insert(page.host)
            let title = page.title.isEmpty ? name : page.title
            let pct = await score(title)
            let ticked = pct == nil ? sameName(name, title) : pct! >= match
            let doubtful = pct == nil ? false : (pct! >= doubt && pct! < match)
            if !ticked && !doubtful { continue }
            picks.append(Pick(host: page.host, url: page.url, title: title, offer: page.offer, etag: page.etag, modified: page.modified, ticked: ticked, doubt: doubtful, source: page.source, stated30Cents: page.stated30Cents))
        }
        let sorted = picks.sorted { a, b in
            if a.doubt != b.doubt { return !a.doubt }
            let ta = a.offer.cents + (a.offer.deliveryCents >= 0 ? a.offer.deliveryCents : 0)
            let tb = b.offer.cents + (b.offer.deliveryCents >= 0 ? b.offer.deliveryCents : 0)
            return ta < tb
        }
        return Draft(name: name, picks: sorted.filter { !$0.doubt }, doubts: sorted.filter { $0.doubt })
    }
}
