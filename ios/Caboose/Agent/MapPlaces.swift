import Foundation

/// What a shared map link says by itself. The page behind it is drawn by scripts and has nothing to read, but the address holds the name, the
/// street or the point. A short link is asked only where it leads. The cases are shared with the Android app, see `map-links.json`.
nonisolated enum MapPlaces {
    struct Found: Equatable { var name = "", address = "", spot: Spot? }

    private static let hops = 6

    private struct Parts {
        let web: Bool, host: String, path: String, hash: String
        private let query: [String: String]
        init(_ raw: String) {
            let s = raw.trimmed, low = s.lowercased()
            web = low.hasPrefix("https://") || low.hasPrefix("http://")
            let rest = s.range(of: "://").map { s[$0.upperBound...] } ?? ""
            let front = rest.prefix { $0 != "#" }
            host = String(rest.prefix { !"/?#:".contains($0) }).lowercased()
            path = String(front.prefix { $0 != "?" }.drop { $0 != "/" })
            hash = String(rest.dropFirst(front.count).dropFirst())
            var q: [String: String] = [:]
            for f in front.drop(while: { $0 != "?" }).dropFirst().split(separator: "&") where f.contains("=") {
                q[String(f.prefix { $0 != "=" })] = text(String(f.drop { $0 != "=" }.dropFirst())).trimmed
            }
            query = q
        }
        func q(_ keys: String...) -> String { keys.lazy.compactMap { query[$0] }.first { !$0.isEmpty } ?? "" }
    }
    private static func text(_ s: String) -> String { let t = s.replacingOccurrences(of: "+", with: " "); return t.removingPercentEncoding ?? t }
    private static func spot(_ lat: some StringProtocol, _ lon: some StringProtocol) -> Spot? { PlaceText.spot("\(lat), \(lon)") }
    private static func apple(_ p: Parts) -> Bool { p.host == "maps.apple.com" || p.host == "maps.apple" }
    private static func osm(_ p: Parts) -> Bool { p.host == "openstreetmap.org" || p.host == "www.openstreetmap.org" }
    private static func consent(_ p: Parts) -> Bool { p.host.wholeMatch(of: /consent\.google\.[a-z]{2,3}(?:\.[a-z]{2})?/) != nil }
    private static func maps(_ p: Parts) -> Bool {
        p.host.wholeMatch(of: /(?:www\.|maps\.)?google\.[a-z]{2,3}(?:\.[a-z]{2})?/) != nil && (p.host.hasPrefix("maps.") || p.path.hasPrefix("/maps"))
    }

    /// A link that holds nothing but the way to the long one.
    private static func short(_ p: Parts) -> Bool {
        p.host == "maps.app.goo.gl" || (p.host == "goo.gl" && p.path.hasPrefix("/maps/")) || (p.host == "maps.apple" && p.path.hasPrefix("/p/")) || p.host == "osm.org" || (osm(p) && p.path.hasPrefix("/go/"))
    }

    /// Whether the address is one of a map, so that nothing of it is cut off before it is read.
    static func isMap(_ raw: String) -> Bool {
        if raw.trimmed.lowercased().hasPrefix("geo:") { return true }
        let p = Parts(raw)
        return p.web && (short(p) || apple(p) || osm(p) || maps(p) || consent(p))
    }

    /// The words of a query: a point, or a name and its address, which a shared place has in one line.
    private static func words(_ q: String) -> Found {
        let said = PlaceText.flat(q)
        if let s = PlaceText.spot(said) { return Found(spot: s) }
        let name = String(said.prefix { $0 != "," }).trimmed, rest = String(said.drop { $0 != "," }.dropFirst()).trimmed
        // "Hafenstraße 3, 31785 Kornmark" is an address alone.
        return rest.isEmpty ? Found(name: name) : name.contains(where: \.isNumber) ? Found(address: said) : Found(name: name, address: rest)
    }

    /// What `raw` says, or nil when it names no place.
    static func parse(_ raw: String) -> Found? {
        let s = raw.trimmed
        if s.lowercased().hasPrefix("geo:") {
            var at = PlaceText.spot(String(s.dropFirst(4).prefix { !"?;".contains($0) }))
            if at?.lat == 0, at?.lon == 0 { at = nil }
            let q = text(s.drop { $0 != "?" }.dropFirst().split(separator: "&").first { $0.hasPrefix("q=") }.map { String($0.dropFirst(2)) } ?? "")
            let label = q.wholeMatch(of: /(.*?)\s*\((.+)\)\s*/), w = words(label.map { String($0.1) } ?? q)
            return found(Found(name: label.map { String($0.2).trimmed } ?? w.name, address: w.address, spot: w.spot ?? at))
        }
        let p = Parts(s)
        guard p.web else { return nil }
        if osm(p) {
            if !p.q("mlat").isEmpty { return found(Found(spot: spot(p.q("mlat"), p.q("mlon")))) }
            return p.path.count > 1 ? nil : p.hash.firstMatch(of: /map=\d+(?:\.\d+)?\/(-?\d+(?:\.\d+)?)\/(-?\d+(?:\.\d+)?)/).flatMap { found(Found(spot: spot($0.1, $0.2))) }
        }
        if apple(p) {
            let at = PlaceText.spot(p.q("coordinate", "ll", "sll")), w = words(p.q("q", "query", "daddr", "destination")), address = PlaceText.flat(p.q("address")), name = PlaceText.flat(p.q("name"))
            return found(Found(name: !name.isEmpty ? name : w.name == address ? "" : w.name, address: address.isEmpty ? w.address : address, spot: at ?? w.spot))
        }
        guard maps(p) else { return nil }
        let path = Array(p.path.split(separator: "/").map(String.init).drop { $0 == "maps" })
        var w = words(p.q("query", "q", "destination", "daddr"))
        if ["place", "search"].contains(path.first), path.count > 1, !path[1].hasPrefix("@"), !path[1].hasPrefix("data=") { w = words(text(path[1])) }
        var at = p.path.matches(of: /!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)/).last.flatMap { spot($0.1, $0.2) }
        if at == nil, path.first != "dir" { at = p.path.firstMatch(of: /\/@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)/).flatMap { spot($0.1, $0.2) } }
        w.spot = w.spot ?? at ?? PlaceText.spot(p.q("ll"))
        return found(w)
    }
    private static func found(_ f: Found) -> Found? { f.name.isEmpty && f.address.isEmpty && f.spot == nil ? nil : f }

    /// Where a link leads next, or nil. Only the head of the answer is read.
    private final class Stay: NSObject, URLSessionTaskDelegate, Sendable {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    }
    static func next(_ url: String) async -> String? {
        guard let u = URL(string: url) else { return nil }
        var r = URLRequest(url: u, timeoutInterval: 10)
        r.setValue("Mozilla/5.0", forHTTPHeaderField: "User-Agent")
        guard let (_, resp) = try? await URLSession(configuration: .ephemeral).bytes(for: r, delegate: Stay()), let h = resp as? HTTPURLResponse, (300..<400).contains(h.statusCode), let to = h.value(forHTTPHeaderField: "Location") else { return nil }
        return URL(string: to, relativeTo: u)?.absoluteString
    }

    /// The place that `raw` stands for, following a short link through map sites and nowhere else. Nil: it is read like any page.
    static func find(_ raw: String, next: (String) async -> String? = MapPlaces.next) async -> Found? {
        var url = raw.trimmed
        for _ in 0..<hops {
            guard isMap(url) else { return nil }
            let p = Parts(url)
            if consent(p) { url = p.q("continue"); continue }
            guard short(p) else { return parse(url) }
            guard let to = await next(url) else { return nil }
            url = to
        }
        return nil
    }

    /// The place in words, or nil when `raw` is no map or says none.
    private static func words(_ raw: String, _ next: (String) async -> String?, _ near: (Spot) async -> Place?) async -> String? {
        guard let f = await find(raw, next: next) else { return nil }
        let said = [f.name, f.address].filter { !$0.isEmpty }.joined(separator: ", ")
        if !said.isEmpty { return said }
        guard let s = f.spot, let p = await near(s) else { return nil }
        return [p.line, p.area].first { !$0.isEmpty }
    }

    /// The call `a` with the place in words where a location is a map link, since not each model opens the link first.
    static func named(_ a: JSON, next: (String) async -> String? = MapPlaces.next, near: (Spot) async -> Place?) async -> JSON {
        switch a {
        case .object(let fields):
            var out: [JSON.Field] = []
            for f in fields {
                if f.key == "location", let link = f.value.text, isMap(link) { out.append(.init(f.key, await words(link, next, near).map(JSON.string) ?? f.value)) }
                else if case .array = f.value { out.append(.init(f.key, await named(f.value, next: next, near: near))) }
                else { out.append(f) }
            }
            return .object(out)
        case .array(let l):
            var out: [JSON] = []
            for x in l { out.append(await named(x, next: next, near: near)) }
            return .array(out)
        default: return a
        }
    }
    @MainActor static func named(_ a: Arguments) async -> Arguments { Arguments(json: await named(a.json, near: { await Position().place($0) })) ?? a }

    /// The place as a page. `near` gives the address of a bare point.
    static func page(_ raw: String, next: (String) async -> String? = MapPlaces.next, near: (Spot) async -> Place?) async -> Web.Page? {
        guard let f = await find(raw, next: next) else { return nil }
        var by = ""
        if f.name.isEmpty, f.address.isEmpty, let s = f.spot, let p = await near(s) { by = p.line.isEmpty ? p.area : p.line }
        let lines = ["This link is a place on a map.", f.name.isEmpty ? "" : "Name: \(f.name)", f.address.isEmpty ? "" : "Address: \(f.address)", by.isEmpty ? "" : "Nearest address: \(by)", f.spot.map { "Point: \(PlaceText.coords($0))" } ?? ""]
        return Web.Page(url: raw.trimmed, title: [f.name, f.address, by].first { !$0.isEmpty } ?? "Place on a map", text: lines.filter { !$0.isEmpty }.joined(separator: "\n"))
    }
}
