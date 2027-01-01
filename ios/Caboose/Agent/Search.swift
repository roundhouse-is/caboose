import Foundation

/// Who answers a web search. `base` is the usual address, empty when only the user knows it. `billed`: each search costs the user money.
nonisolated enum SearchKind: String, CaseIterable, Identifiable, Codable, Sendable {
    case builtIn = "", parallel, tavily, firecrawl, exa, duckduckgo, wikipedia, brave, mojeek, kagi, staan, searxng
    var id: String { rawValue }
    var label: String {
        switch self {
        case .builtIn: "Built in"; case .parallel: "Parallel"; case .tavily: "Tavily"; case .firecrawl: "Firecrawl"; case .exa: "Exa"
        case .duckduckgo: "DuckDuckGo"; case .wikipedia: "Wikipedia"; case .brave: "Brave"; case .mojeek: "Mojeek"; case .kagi: "Kagi"; case .staan: "Staan"; case .searxng: "SearXNG"
        }
    }
    var base: String {
        switch self {
        case .parallel: "https://search.parallel.ai/mcp"; case .tavily: "https://api.tavily.com"; case .firecrawl: "https://api.firecrawl.dev"
        case .exa: "https://mcp.exa.ai/mcp"; case .brave: "https://api.search.brave.com"; case .mojeek: "https://api.mojeek.com"
        case .kagi: "https://kagi.com/api/v1"; case .staan: "https://api.staan.ai/v2"; case .builtIn, .duckduckgo, .wikipedia, .searxng: ""
        }
    }
    var billed: Bool { [.tavily, .firecrawl, .exa, .parallel, .brave, .mojeek, .kagi, .staan].contains(self) }
    var needsKey: Bool { [.brave, .mojeek, .kagi, .staan].contains(self) }
    /// The free keyless chain services.
    var free: Bool { [.parallel, .tavily, .firecrawl, .exa, .duckduckgo].contains(self) }
    var canTakeKey: Bool { keyPage != "" }
    var keyed: Bool { needsKey || canTakeKey }
    var keyPage: String {
        switch self {
        case .parallel: "https://docs.parallel.ai/integrations/mcp/search-mcp"; case .tavily: "https://app.tavily.com/home"
        case .firecrawl: "https://www.firecrawl.dev/app/api-keys"; case .exa: "https://dashboard.exa.ai/api-keys"
        case .brave: "https://api-dashboard.search.brave.com/app/keys"; case .mojeek: "https://www.mojeek.com/services/search/web-search-api/"
        case .kagi: KagiAuth.keyPage
        default: ""
        }
    }
    var keeps: String {
        switch self {
        case .parallel: "Parallel may keep the words searched for and train on them."
        case .tavily: "Tavily may keep the words searched for and train on them."
        case .firecrawl: "Firecrawl keeps the words until deletion is asked."
        case .exa: "Exa may keep the words searched for and train on them."
        case .duckduckgo: "Only until the free services pass the owner's real check."
        case .wikipedia: "Wikimedia does not keep searches as a search company."
        case .brave: "Brave keeps searches for up to 90 days."
        case .mojeek: "Mojeek never uses searches for training, up to 90 days for faults."
        case .kagi: "Kagi bills each search to your account."
        case .staan: "Staan bills each search to your account."
        case .searxng: "Your own instance keeps what its settings say."
        case .builtIn: ""
        }
    }
    var about: String {
        switch self {
        case .builtIn: "The free services answer, in a fixed order. Nothing to set up."
        case .searxng: "A SearXNG you run or may use. Its settings must allow the json format."
        default: "Caboose uses \(label) for every web search. \(label) bills each one to your account."
        }
    }
    /// Only a whole address is taken. An empty one means the usual address, for a service that has one.
    func ready(url: String, hasKey: Bool) -> Bool {
        let u = url.trimmingCharacters(in: .whitespacesAndNewlines)
        return (u.isEmpty ? !base.isEmpty : Address.whole(u)) && (hasKey || !needsKey)
    }
    static let ownChoices: [SearchKind] = [.brave, .kagi, .mojeek, .searxng, .staan]
}

nonisolated enum SearchFaultKind: String, Sendable { case rateLimited, quota, fault, turnedAway, keyRefused, offline, other }

/// Why a service gave no results, in words that finish the sentence "Kagi could not be used: ...". Never holds the key or the query.
nonisolated struct SearchFault: Told, Equatable, Sendable {
    let why: String
    let refused: Bool
    let kind: SearchFaultKind
    let retryAfter: Int?
    let offline: Bool
    init(why: String, refused: Bool = false, kind: SearchFaultKind = .fault, retryAfter: Int? = nil, offline: Bool = false) {
        self.why = why; self.refused = refused; self.kind = kind; self.retryAfter = retryAfter; self.offline = offline
    }
    var errorDescription: String? { why }
    static func == (a: SearchFault, b: SearchFault) -> Bool { a.why == b.why && a.refused == b.refused }
}

nonisolated struct SearchProblem: Codable, Equatable, Sendable {
    var title: String, words: String, action: String = "Try again now", why: String = "", service: String = ""
    /// Asking again does not help: the key was refused or the allowance is used up. The person has to look at that service in Settings. Nil in a card of an older version.
    var inSettings: Bool? = nil

    /// What a service said in its own words is not on the card, and a reason is in ours.
    static func plain(_ why: String) -> String {
        let said = Web.withoutQuote(why), w = said.lowercased()
        if w.contains("in time") { return "it did not answer in time" }
        if w.contains("accept the key") { return "it did not accept the key" }
        if w.contains("credit") { return "there is no credit left" }
        return said
    }
    /// The card for a chosen service that could not be used when nothing else may be asked. Where asking again does not help, it says where to look: a refused key has its button, a used-up allowance none.
    static func blocked(_ label: String, _ f: SearchFault?, _ why: String, service: String = "") -> SearchProblem {
        let key = f.map { $0.kind == .keyRefused || $0.refused } ?? false, fix = key || f?.kind == .quota
        return SearchProblem(title: "\(label) could not be used", words: "\(label) could not be used: \(why). Nothing else was asked, as you set." + (fix ? " \(Web.inSettings)" : ""),
                             action: key ? "Paste key" : fix ? "" : "Try again", why: Web.withoutQuote(f?.why ?? why), service: service, inSettings: fix)
    }
}

nonisolated struct SearchSource: Codable, Equatable, Sendable {
    var title: String, url: String, date: String = "", service: String = ""
}

nonisolated struct SearchTrace: Equatable, Sendable {
    var sources: [SearchSource], note: String = "", services: [String] = []
    /// The names of places the person said were not for them, left out of the results.
    var leftOut: [String] = []
}

nonisolated struct SearchRest: Codable, Equatable, Sendable {
    var until: Date, reason: String = "fault"
}

nonisolated struct SearchLoginValue: Sendable { var url = "", key = "", shut = false }

nonisolated struct SearchOutcome: Sendable {
    var hits: [WebHit] = []
    var trace = SearchTrace(sources: [])
    var rests: [String: SearchRest] = [:]
    var last: [String: Date] = [:]
    var problem: SearchProblem?
    var wikipedia = false
    var refused: Bool { problem != nil || hits.isEmpty && trace.sources.isEmpty && !trace.note.isEmpty }
}

/// Kept with the order table. Empty until the owner's real check has set the order.
nonisolated enum SearchTable {
    static let checkDate = ""
    static let freeOrder: [SearchKind] = [.parallel, .tavily, .firecrawl, .exa, .duckduckgo]
    static let order: [SearchKind] = freeOrder + [.wikipedia]
    static let questions: [String] = [
        "weather in Vienna tomorrow", "Wetter in Wien morgen",
        "opening hours of the city library today", "Öffnungszeiten der Stadtbibliothek heute",
        "who won the football match last night", "wer hat gestern das Fußballspiel gewonnen",
        "price of a new bicycle helmet", "Preis für einen neuen Fahrradhelm",
        "how to remove a red wine stain", "wie entfernt man einen Rotweinfleck",
        "who is the mayor of Linz", "wer ist der Bürgermeister von Linz",
        "law on returning online orders", "Gesetz zur Rückgabe von Online-Bestellungen",
        "best rated electric kettle", "am besten bewerteter Wasserkocher",
        "train connection Berlin to Hamburg", "Zugverbindung Berlin nach Hamburg",
        "what time does the pharmacy close", "wann schließt die Apotheke",
    ]
}

nonisolated enum SearchLine {
    static func services(_ sources: [SearchSource]) -> [String] {
        var seen = Set<String>(), out: [String] = []
        for s in sources where !s.service.isEmpty && seen.insert(s.service).inserted { out.append(s.service) }
        return out
    }
    static func joined(_ names: [String]) -> String {
        switch names.count { case 0: ""; case 1: names[0]; case 2: "\(names[0]) and \(names[1])"; default: names.dropLast().joined(separator: ", ") + " and " + names.last! }
    }
    /// The one source line under an answer. `reads` are the hosts of the pages read for it, in read order; `readNote` says
    /// when another reader read them. Reads alone name the site, or two; three or more are counted.
    /// `leftOut` counts results left out because the person said they were not for them.
    /// `failed` counts the searches of the answer that did not work, beside one that found something: the line says so at its end.
    static func text(_ sources: [SearchSource], note: String = "", reads: [String] = [], readNote: String = "", leftOut: Int = 0, failed: Int = 0) -> String {
        let out = NotForMe.leftOutLine(leftOut)
        let line = plain(sources, note: note, reads: reads, readNote: readNote, failed: failed)
        return out.isEmpty ? line : line.isEmpty ? out : "\(line) \u{00B7} \(out)"
    }
    private static func plain(_ sources: [SearchSource], note: String, reads: [String], readNote: String, failed: Int) -> String {
        let searched = searchPart(sources, note: note).map { failed > 0 && !sources.isEmpty ? "\($0) · \(failed == 1 ? Web.oneDidNotWork : Web.someDidNotWork)" : $0 }
        if reads.isEmpty { return searched ?? readNote.trimmingCharacters(in: .whitespaces) }
        let by = through(readNote)
        if let searched {
            return searched.hasSuffix(".") ? "\(searched) Read \(pages(reads.count))\(by)." : "\(searched) · read \(pages(reads.count))\(by)"
        }
        var hosts: [String] = []
        for h in reads.map({ $0.hasPrefix("www.") ? String($0.dropFirst(4)) : $0 }) where !hosts.contains(h) { hosts.append(h) }
        switch reads.count {
        case 1: return "Read \(hosts[0])\(by)"
        case 2: return "Read 2 pages: \(hosts.joined(separator: ", "))\(by)"
        default: return "Read \(pages(reads.count))\(by)"
        }
    }
    static func spoken(_ sources: [SearchSource], note: String = "", reads: [String] = [], readNote: String = "", leftOut: Int = 0, failed: Int = 0) -> String {
        let out = NotForMe.leftOutLine(leftOut), more = out.isEmpty ? "" : ", \(out)"
        if !note.isEmpty && reads.isEmpty && failed == 0 { return note + more }
        if sources.isEmpty && note.isEmpty && reads.isEmpty { return readNote.trimmingCharacters(in: .whitespaces) + more }
        var t = text(sources, note: note, reads: reads, readNote: readNote, leftOut: leftOut, failed: failed).replacingOccurrences(of: " · ", with: ", ")
        if t.hasSuffix(".") { t.removeLast() }
        return t + ", opens the sources"
    }
    /// How many searches of one answer did not work: they found nothing and either have a card or say so. Beside one that found something,
    /// the line says it in a few words, and the card stays out.
    static func failed(_ searches: [Step]) -> Int {
        searches.filter { ($0.sources ?? []).isEmpty && ($0.searchProblem != nil || Web.isDidNotWork($0.searchNote ?? "")) }.count
    }
    /// The note of the line: what a search that worked said. The note of one that did not work only stands where nothing else was found.
    static func noteOf(_ searches: [Step]) -> String {
        let found = searches.contains { !($0.sources ?? []).isEmpty }
        return searches.compactMap(\.searchNote).first { !$0.isEmpty && (!found || !Web.isDidNotWork($0)) } ?? ""
    }
    private static func searchPart(_ sources: [SearchSource], note: String) -> String? {
        if !note.isEmpty { return note }
        if sources.isEmpty { return nil }
        let names = services(sources)
        if names.isEmpty { return "Searched the web" }
        let n = sources.count
        return "Searched with \(joined(names)) · \(n) \(n == 1 ? "result" : "results")"
    }
    private static func pages(_ n: Int) -> String { n == 1 ? "1 page" : "\(n) pages" }
    /// "Read through Kagi · about 0.4 cents" joins the line as " through Kagi · about 0.4 cents".
    private static func through(_ readNote: String) -> String {
        let n = readNote.trimmingCharacters(in: .whitespaces)
        if n.isEmpty { return "" }
        if n.hasPrefix("Read through ") { return " " + n.dropFirst("Read ".count) }
        return " · \(n)"
    }
}

nonisolated enum SearchNormal {
    static let months = ["jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec"]
    nonisolated(unsafe) private static let plain = DateFormatter()
    nonisolated(unsafe) private static let rfc = DateFormatter()
    nonisolated(unsafe) private static let iso = ISO8601DateFormatter()
    private static let lock = NSLock()
    /// Kept as a day (yyyy-MM-dd), left empty when there is none or it cannot be read. Never guessed.
    static func day(_ raw: String) -> String {
        let s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.isEmpty { return "" }
        if s.range(of: #"^\d{4}-\d{2}-\d{2}"#, options: .regularExpression) != nil { return String(s.prefix(10)) }
        if s.range(of: #"^\d{4}/\d{2}/\d{2}"#, options: .regularExpression) != nil { return String(s.prefix(10)).replacingOccurrences(of: "/", with: "-") }
        if let t = Int64(s), (100_000_000...4_000_000_000).contains(t) { return format(Date(timeIntervalSince1970: Double(t))) }
        return lock.withLock {
            iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
            if let d = iso.date(from: s) { return format(d) }
            iso.formatOptions = [.withInternetDateTime]
            if let d = iso.date(from: s) { return format(d) }
            let loc = Locale(identifier: "en_US_POSIX"), gmt = TimeZone(identifier: "UTC")
            plain.locale = loc; plain.timeZone = gmt; plain.dateFormat = "yyyy-MM-dd"
            if let d = plain.date(from: String(s.prefix(10))) { return format(d) }
            rfc.locale = loc; rfc.timeZone = gmt
            for f in ["EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, d MMM yyyy HH:mm:ss zzz", "dd MMM yyyy", "d MMM yyyy", "MMM d, yyyy", "MMMM d, yyyy", "d MMMM yyyy"] {
                rfc.dateFormat = f
                if let d = rfc.date(from: s) { return format(d) }
            }
            return ""
        }
    }
    private static func format(_ d: Date) -> String {
        let c = Calendar(identifier: .gregorian), p = c.dateComponents(in: TimeZone(identifier: "UTC")!, from: d)
        return String(format: "%04d-%02d-%02d", p.year ?? 0, p.month ?? 0, p.day ?? 0)
    }
    private static func text(_ o: [String: Any], _ keys: String...) -> String {
        for k in keys {
            if let s = o[k] as? String, !s.trimmingCharacters(in: .whitespaces).isEmpty { return s }
            if let a = o[k] as? [String], !a.isEmpty { return a.joined(separator: " ") }
            if let n = o[k] as? NSNumber { return n.stringValue }
        }
        return ""
    }
    static func hits(_ service: String, _ rows: [[String: Any]]) -> [WebHit] {
        var seen = Set<String>(), out: [WebHit] = []
        for r in rows {
            let u = (r["url"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard u.hasPrefix("http://") || u.hasPrefix("https://"), seen.insert(u).inserted else { continue }
            let date = day(text(r, "published_date", "publishedDate", "publish_date", "page_age", "age", "date"))
            out.append(WebHit(title: String(Web.plain(text(r, "title")).prefix(300)), url: u, snippet: String(Web.plain(text(r, "content", "snippet", "description", "desc")).prefix(600)), date: date, service: service))
            if out.count == 6 { break }
        }
        return out
    }
}

/// One way to ask each service. Formats, read in December 2026: help.kagi.com/kagi/api, docs.tavily.com, docs.staan.ai, docs.searxng.org.
nonisolated struct SearchProvider: Sendable {
    let kind: SearchKind, url: String, key: String, kagiMcpURL: String
    let kagiBearer: (@MainActor @Sendable () -> Bearer?)?
    /// There is a key, and it does not open now. The service is not asked without it.
    let shut: Bool
    /// Adds ephemeral/no-log headers when supported (temporary chat or Private mode).
    let ephemeral: Bool
    private static let most = 6
    private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 20; c.timeoutIntervalForResource = 20
        return URLSession(configuration: c, delegate: NoRedirect(), delegateQueue: nil)
    }()

    init(_ kind: SearchKind, url: String = "", key: String = "", kagiMcpURL: String = "", kagiBearer: (@MainActor @Sendable () -> Bearer?)? = nil, shut: Bool = false, ephemeral: Bool = false) {
        self.shut = shut; self.kind = kind; self.ephemeral = ephemeral
        self.url = url.trimmingCharacters(in: .whitespacesAndNewlines)
        self.key = ServerKey.clean(key)
        self.kagiMcpURL = kagiMcpURL.trimmingCharacters(in: .whitespacesAndNewlines)
        self.kagiBearer = kagiBearer
    }

    @concurrent func hits(_ query: String, language: String = "") async throws -> [WebHit] {
        // 400 is the shortest limit of the four.
        let q = String(query.trimmingCharacters(in: .whitespacesAndNewlines).prefix(400))
        if shut { throw SearchFault(why: KeyShut.why, kind: .other) }
        if kind == .kagi, key.isEmpty, let kagiBearer { return try await kagiMcp(q, kagiBearer) }
        if kind.needsKey, key.isEmpty { throw SearchFault(why: "it needs a key", kind: .other) }
        if key.unicodeScalars.contains(where: { !(33...126).contains($0.value) }) { throw SearchFault(why: ServerKey.badWhy, refused: true, kind: .keyRefused) }
        let w = SearchWhere.now(language)
        if kind == .duckduckgo { return try await duck(q, w) }
        if kind == .wikipedia { return try await wiki(q, language: w.language) }
        if kind == .parallel || kind == .exa { return try await mcp(q) }
        let r = try request(query, where: w)
        let data: Data, resp: URLResponse
        do { (data, resp) = try await Self.session.data(for: r, hops: SameHost.rule) } catch {
            try Task.checkCancellation()
            let u = error as? URLError
            if let u, [.notConnectedToInternet, .cannotFindHost, .dnsLookupFailed, .cannotConnectToHost, .networkConnectionLost].contains(u.code) {
                throw SearchFault(why: "it could not be reached", kind: .offline, offline: true)
            }
            throw SearchFault(why: u?.code == .timedOut ? "it did not answer in time" : "it could not be reached", kind: .fault)
        }
        let http = resp as? HTTPURLResponse
        let code = http?.statusCode ?? 0
        let text = String(decoding: data, as: UTF8.self)
        // The other services have one address, which nobody enters.
        if kind == .searxng, let to = SameHost.sentOn(resp, base: url) { throw SearchFault(why: "it sends Caboose on to \(to)", kind: .fault) }
        if let f = Self.statusFault(kind, code, retryHeader: http?.value(forHTTPHeaderField: "Retry-After"), body: text, hasKey: !key.isEmpty) { throw f }
        if kind == .tavily && key.isEmpty && Self.keylessLimit(text) { throw SearchFault(why: "it reached its keyless limit", kind: .rateLimited) }
        return try Self.parseText(kind, text)
    }

    private func duck(_ q: String, _ w: SearchWhere) async throws -> [WebHit] {
        do {
            let (code, html) = try await Web.duckPage(q, where: w, ephemeral: ephemeral)
            if code >= 500 { throw SearchFault(why: "it has a fault of its own (\(code))", kind: .fault) }
            if Web.refused(code, html) || code == 202 || (400..<500).contains(code) { throw SearchFault(why: "it turned the phone away", kind: .turnedAway) }
            return Web.results(html).map { WebHit(title: $0.title, url: $0.url, snippet: $0.snippet, date: "", service: SearchKind.duckduckgo.label) }
        } catch let e as SearchFault { throw e
        } catch is CancellationError { throw CancellationError()
        } catch let u as URLError where [.notConnectedToInternet, .cannotFindHost, .dnsLookupFailed, .cannotConnectToHost].contains(u.code) {
            throw SearchFault(why: "it could not be reached", kind: .offline, offline: true)
        } catch { throw SearchFault(why: "it did not answer in time", kind: .fault) }
    }

    private func wiki(_ q: String, language: String) async throws -> [WebHit] {
        do {
            return try await Web.wikipedia(String(q.prefix(300)), language: Web.wikiLanguage(language), ephemeral: ephemeral).map {
                WebHit(title: $0.title, url: $0.url, snippet: $0.snippet, date: $0.date, service: SearchKind.wikipedia.label)
            }
        } catch let e as SearchFault { throw e
        } catch is CancellationError { throw CancellationError()
        } catch let e as ToolFault {
            if e.errorDescription?.contains("429") == true { throw SearchFault(why: "there were too many searches at once", kind: .rateLimited) }
            throw SearchFault(why: "it has a fault of its own", kind: .fault)
        } catch { throw SearchFault(why: "it has a fault of its own", kind: .fault) }
    }

    /// Country and language as each service takes them, see `SearchParams`.
    func request(_ query: String, where w: SearchWhere = .phone()) throws -> URLRequest {
        let q = String(query.trimmingCharacters(in: .whitespacesAndNewlines).prefix(400))
        var base = url.isEmpty ? kind.base : url
        while base.hasSuffix("/") { base.removeLast() }
        guard Address.whole(base), let at = URL(string: base) else { throw SearchFault(why: "its address is not valid", kind: .other) }
        if kind == .searxng && url.isEmpty { throw SearchFault(why: "it needs an address", kind: .other) }
        func get(_ path: String, _ items: [(String, String)]) -> URLRequest {
            URLRequest(url: at.appending(path: path).asking(items.map { URLQueryItem(name: $0.0, value: $0.1) }))
        }
        func post(_ path: String, _ body: JSON) -> URLRequest {
            var r = URLRequest(url: at.appending(path: path))
            r.httpMethod = "POST"
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.httpBody = Data(body.encoded.utf8)
            return r
        }
        var r = switch kind {
        case .kagi: post("search", .object([JSON.Field("query", .string(q)), JSON.Field("limit", .int(Self.most))]
            + (w.country.isEmpty ? [] : [JSON.Field("filters", .obj(("region", .string(w.country))))])))
        case .tavily: post("search", .object([JSON.Field("query", .string(q)), JSON.Field("max_results", .int(Self.most)), JSON.Field("search_depth", .string("basic")), JSON.Field("topic", .string("general"))]
            + (SearchParams.tavilyCountry(w).isEmpty ? [] : [JSON.Field("country", .string(SearchParams.tavilyCountry(w)))])
            + (w.language.isEmpty ? [] : [JSON.Field("language", .string(w.language))])))
        case .firecrawl: post("v2/search", .object([JSON.Field("query", .string(q)), JSON.Field("limit", .int(Self.most))]
            + (w.country.isEmpty ? [] : [JSON.Field("country", .string(w.country))])
            + (w.countryName.isEmpty ? [] : [JSON.Field("location", .string(w.countryName))])))
        case .staan: get("search/web", [("q", q), ("market", SearchParams.staan(w)), ("offset", "0")])
        case .searxng: get("search", [("q", q), ("format", "json"), ("categories", "general")] + (SearchParams.searxng(w).isEmpty ? [] : [("language", SearchParams.searxng(w))]))
        case .brave: get("res/v1/web/search", [("q", q), ("count", "\(Self.most)")] + SearchParams.brave(w))
        case .mojeek: get("search", [("q", q), ("fmt", "json")] + SearchParams.mojeek(w))
        case .builtIn, .parallel, .exa, .duckduckgo, .wikipedia: throw SearchFault(why: "it has no service", kind: .other)
        }
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        if ephemeral { EphemeralHeaders.apply(to: &r) }
        if !key.isEmpty { r.setValue(kind == .brave ? key : "Bearer \(key)", forHTTPHeaderField: kind == .brave ? "X-Subscription-Token" : "Authorization") }
        if kind == .tavily && key.isEmpty { r.setValue("keyless", forHTTPHeaderField: "X-Tavily-Access-Mode") }
        return r
    }

    /// Staan searches one market at a time, and its own choice is the French one.
    static func market(_ language: String) -> String { SearchParams.staan(SearchWhere(country: "", language: language)) }

    static func reason(_ kind: SearchKind, _ code: Int) -> String {
        switch code {
        case 403 where kind == .searxng: "it does not give JSON answers. Add json to search.formats in its settings.yml"
        case 403: "it did not allow the search"
        case 401: kind.keyed ? "it did not accept the key" : "it wants a key, or another one"
        case 402, 432, 433: "there is no credit left"
        case 404: "nothing is at this address"
        case 429: "there were too many searches at once"
        case 500...: "it has a fault of its own (\(code))"
        default: "it refused the search (\(code))"
        }
    }

    static func retryAfter(_ raw: String?, now: Date = .now) -> Int? {
        guard let s = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !s.isEmpty else { return nil }
        if let n = Int(s) { return min(3600, max(1, n)) }
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = TimeZone(identifier: "UTC")
        for p in ["EEE, dd MMM yyyy HH:mm:ss zzz", "EEEE, dd-MMM-yy HH:mm:ss zzz", "EEE MMM d HH:mm:ss yyyy"] {
            f.dateFormat = p
            if let d = f.date(from: s) { return min(3600, max(1, Int(d.timeIntervalSince(now)))) }
        }
        return nil
    }

    private static let quotaWords = ["quota", "plan limit", "no credit", "insufficient credit", "billing", "payment required", "usage limit", "credit left", "credits left"]
    private static let limitWords = ["too many", "rate limit", "limit reached", "free limit", "keyless limit", "limit exceeded"]

    static func statusFault(_ kind: SearchKind, _ code: Int, retryHeader: String?, body: String, hasKey: Bool) -> SearchFault? {
        if (200..<300).contains(code) {
            if kind == .tavily && !hasKey && keylessLimit(body) { return SearchFault(why: "it reached its keyless limit", kind: .rateLimited) }
            return nil
        }
        let lower = body.lowercased(), retry = retryAfter(retryHeader)
        if code == 429 { return SearchFault(why: "there were too many searches at once", kind: .rateLimited, retryAfter: retry) }
        if code == 401 || code == 403 {
            if code == 403 && kind == .searxng { return SearchFault(why: reason(kind, code), kind: .fault) }
            let quote = code == 403 ? Reason.quote(ServerError.refused(403, body: Data(body.utf8)).said) : "", said = quote.isEmpty ? "" : "." + (quote.hasSuffix(".") ? quote.dropLast() : quote[...])
            if code == 403 && hasKey && !KeyReason.named(body) { return SearchFault(why: reason(kind, code) + said, kind: .fault) }
            if hasKey { return SearchFault(why: "it did not accept the key" + said, refused: true, kind: .keyRefused) }
            return SearchFault(why: "it turned the phone away" + said, kind: .turnedAway)
        }
        if [402, 432, 433].contains(code) { return SearchFault(why: "there is no credit left", kind: .quota) }
        let qw = quotaWords.contains { lower.contains($0) }, lw = limitWords.contains { lower.contains($0) }
        if kind == .tavily && !hasKey && (qw || lw) { return SearchFault(why: "it reached its keyless limit", kind: .rateLimited) }
        if qw { return SearchFault(why: "there is no credit left", kind: .quota) }
        if lw { return SearchFault(why: "there were too many searches at once", kind: .rateLimited, retryAfter: retry) }
        if code >= 500 { return SearchFault(why: "it has a fault of its own (\(code))", kind: .fault) }
        if code == 404 { return SearchFault(why: "nothing is at this address", kind: .fault) }
        return SearchFault(why: "it refused the search (\(code))", kind: .fault)
    }

    private static func keylessLimit(_ body: String) -> Bool {
        let lower = body.lowercased()
        if lower.contains("\"results\"") { return false }
        return (limitWords + ["api key", "upgrade", "sign up", "add a key", "limit"]).contains { lower.contains($0) }
    }

    static func parse(_ kind: SearchKind, _ body: Data) throws -> [WebHit] {
        try parseText(kind, String(decoding: body, as: UTF8.self))
    }

    static func parseText(_ kind: SearchKind, _ text: String) throws -> [WebHit] {
        guard let root = try? JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any] else { throw SearchFault(why: "its answer could not be read") }
        func arr(_ path: [String]) -> [[String: Any]]? {
            let v: Any? = path.reduce(root as Any?) { ($0 as? [String: Any])?[$1] }
            return v as? [[String: Any]]
        }
        let list: [[String: Any]]
        switch kind {
        case .kagi: guard let l = arr(["data", "search"]) else { throw SearchFault(why: "its answer had no results list") }; list = l
        case .staan: guard let l = arr(["web", "results"]) else { throw SearchFault(why: "its answer had no results list") }; list = l
        case .firecrawl:
            if let l = arr(["data", "web"]) ?? arr(["results"]) { list = l }
            else if let d = root["data"] as? [[String: Any]] { list = d }
            else { throw SearchFault(why: "its answer could not be read") }
        case .brave: guard let l = arr(["web", "results"]) else { throw SearchFault(why: "its answer could not be read") }; list = l
        default:
            guard let l = arr(["results"]) ?? arr(["data"]) else { throw SearchFault(why: "its answer had no results list") }; list = l
        }
        var seen = Set<String>(), out: [WebHit] = []
        for o in list {
            func t(_ k: String) -> String {
                if let s = o[k] as? String { return s }
                if let n = o[k] as? NSNumber { return n.stringValue }
                return ""
            }
            let snipKey: String = switch kind { case .kagi, .staan: "snippet"; case .firecrawl, .brave: "description"; case .mojeek: "desc"; case .tavily: "content"; default: "content" }
            let snippet = (kind == .tavily || kind != .tavily ? t(snipKey) : "")
            let url = t("url").trimmingCharacters(in: .whitespacesAndNewlines)
            guard url.hasPrefix("http://") || url.hasPrefix("https://"), seen.insert(url).inserted else { continue }
            let date = SearchNormal.day([t("published_date"), t("publishedDate"), t("publish_date"), t("page_age"), t("age"), t("date")].first { !$0.isEmpty } ?? "")
            let snip = t(snipKey).isEmpty && kind == .tavily ? t("content") : snippet
            out.append(WebHit(title: String(Web.plain(t("title")).prefix(300)), url: url, snippet: String(Web.plain(snip.isEmpty ? t("content") : snip).prefix(600)), date: date, service: kind.label))
            if out.count == 6 { break }
        }
        return out
    }

    internal static func parseMcp(_ kind: SearchKind, _ text: String) throws -> [WebHit] {
        var raw = text.trimmingCharacters(in: .whitespacesAndNewlines)
        for _ in 0..<3 {
            guard let data = raw.data(using: .utf8), let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { break }
            if let c = o["content"] as? [[String: Any]] {
                let pieces = c.compactMap { $0["text"] as? String }
                if !pieces.isEmpty { raw = pieces.joined(separator: "\n"); continue }
            }
            if let r = o["result"] as? [String: Any], let d = try? JSONSerialization.data(withJSONObject: r), let s = String(data: d, encoding: .utf8) { raw = s; continue }
            break
        }
        guard let data = raw.data(using: .utf8), let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw SearchFault(why: "its answer could not be read") }
        var list: [[String: Any]]?
        for k in ["results", "web_results", "search_results", "items"] { if let a = root[k] as? [[String: Any]] { list = a; break } }
        if list == nil, let d = root["data"] as? [[String: Any]] { list = d }
        if list == nil, let d = root["data"] as? [String: Any] { list = (d["results"] ?? d["web"]) as? [[String: Any]] }
        guard let rows = list else { throw SearchFault(why: "its answer could not be read") }
        var seen = Set<String>(), out: [WebHit] = []
        for o in rows {
            func t(_ keys: String...) -> String {
                for k in keys {
                    if let s = o[k] as? String, !s.isEmpty { return s }
                    if let a = o[k] as? [String], !a.isEmpty { return a.joined(separator: " ") }
                    if let n = o[k] as? NSNumber { return n.stringValue }
                }
                return ""
            }
            let url = t("url", "link").trimmingCharacters(in: .whitespacesAndNewlines)
            guard url.hasPrefix("http://") || url.hasPrefix("https://"), seen.insert(url).inserted else { continue }
            let date = SearchNormal.day(t("published_date", "publishedDate", "publish_date", "date", "age"))
            out.append(WebHit(title: String(Web.plain(t("title", "name")).prefix(300)), url: url, snippet: String(Web.plain(t(kind == .parallel ? "excerpts" : "text", "highlights", "snippet", "excerpt", "description")).prefix(600)), date: date, service: kind.label))
            if out.count == 6 { break }
        }
        return out
    }

    private struct McpPick { var day: String, tool: String, field: String, array: Bool, props: Set<String> }
    @MainActor private static var mcpCache: [String: McpPick] = [:]
    @MainActor static func resetCache() { mcpCache = [:] }

    private func kagiMcp(_ q: String, _ makeBearer: @MainActor @Sendable () -> Bearer?) async throws -> [WebHit] {
        let endpoint = kagiMcpURL.isEmpty ? KagiAuth.mcpURL : kagiMcpURL
        guard Address.whole(endpoint) else { throw SearchFault(why: "its address is not valid", kind: .other) }
        do {
            let text = try await Self.kagiMcpCall(url: endpoint, makeBearer: makeBearer, q: q, ephemeral: ephemeral)
            let (hits, metaNote) = try Self.parseKagiMcp(text)
            #if DEBUG
            let note = metaNote.isEmpty ? "hits=\(hits.count)" : "hits=\(hits.count);\(metaNote)"
            KagiAuth.spike.record(KagiSpikeID.mcpSearch, state: .passed, httpStatus: 200, note: note)
            #endif
            return hits
        } catch let e as SearchFault {
            throw e
        } catch is CancellationError {
            throw CancellationError()
        } catch is KeyShut {
            throw SearchFault(why: KeyShut.why, kind: .other)
        } catch let e as MCPFault {
            if e.code == 401 {
                #if DEBUG
                KagiAuth.spike.record(KagiSpikeID.mcpSearch, state: .failed, httpStatus: 401, note: "sign_in_ended")
                #endif
                throw SearchFault(why: "Kagi signed out", refused: true, kind: .keyRefused)
            }
            if e.code == 429 || e.code == 402 {
                #if DEBUG
                KagiAuth.spike.record(KagiSpikeID.errorShape, state: .passed, httpStatus: e.code, note: "kagi_limit")
                #endif
                throw SearchFault(why: "Kagi took no more searches. Your limit at Kagi may be reached, or Kagi needs a card on file: Settings, API, Billing.", kind: .quota)
            }
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.mcpSearch, state: .failed, httpStatus: e.code > 0 ? e.code : nil, note: "mcp_error")
            #endif
            if e.code != 0, let f = Self.statusFault(kind, e.code, retryHeader: nil, body: e.said, hasKey: true) { throw f }
            let m = e.message.lowercased()
            if m.contains("offline") || m.contains("not found") || m.contains("nothing answers") { throw SearchFault(why: "it could not be reached", kind: .offline, offline: true) }
            if m.contains("time") { throw SearchFault(why: "it did not answer in time", kind: .fault) }
            throw SearchFault(why: "its answer could not be read", kind: .fault)
        } catch {
            #if DEBUG
            KagiAuth.spike.record(KagiSpikeID.mcpSearch, state: .failed, note: "io_error")
            #endif
            throw SearchFault(why: "it could not be reached", kind: .fault)
        }
    }

    @MainActor private static func kagiMcpCall(url: String, makeBearer: @MainActor @Sendable () -> Bearer?, q: String, ephemeral: Bool) async throws -> String {
        guard let b = makeBearer() else { throw SearchFault(why: "it needs a key", kind: .other) }
        let client = MCPClient(url: url, key: "", bearer: b, ephemeral: ephemeral)
        let today = SearchNormal.day(String(Int(Date.now.timeIntervalSince1970)))
        let choice: McpPick
        if let c = mcpCache[SearchKind.kagi.id], c.day == today { choice = c }
        else {
            let tools = try await client.tools()
            guard let tool = tools.first(where: { $0.name == KagiAuth.searchTool }) ?? tools.first(where: { $0.name.contains("search") }) else {
                throw SearchFault(why: "its answer could not be read", kind: .fault)
            }
            let schema = tool.schema, props = schema["properties"]?.fields?.map(\.key) ?? []
            let required = schema["required"]?.items?.compactMap(\.text) ?? []
            let field = ["queries", "query", "objective", "q", "search_queries"].first { props.contains($0) }
                ?? required.first { props.contains($0) }
                ?? props.first { schema["properties"]?[$0]?["type"]?.text == "string" } ?? "queries"
            let array = schema["properties"]?[field]?["type"]?.text == "array"
            choice = McpPick(day: today, tool: tool.name, field: field, array: array, props: Set(props))
            mcpCache[SearchKind.kagi.id] = choice
        }
        var args: [String: JSON] = [choice.field: choice.array ? .array([.string(q)]) : .string(q)]
        if choice.props.isEmpty || choice.props.contains("limit") { args["limit"] = .int(most) }
        return try await client.call(choice.tool, .object(args.map { JSON.Field($0.key, $0.value) }))
    }

    internal static func parseKagiMcp(_ text: String) throws -> ([WebHit], String) {
        var raw = text.trimmingCharacters(in: .whitespacesAndNewlines)
        for _ in 0..<3 {
            guard let data = raw.data(using: .utf8), let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { break }
            if let c = o["content"] as? [[String: Any]] {
                let pieces = c.compactMap { $0["text"] as? String }
                if !pieces.isEmpty { raw = pieces.joined(separator: "\n"); continue }
            }
            if let r = o["result"] as? [String: Any], let d = try? JSONSerialization.data(withJSONObject: r), let s = String(data: d, encoding: .utf8) { raw = s; continue }
            break
        }
        if let data = raw.data(using: .utf8), let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            var metaKeys: [String] = []
            if let meta = obj["meta"] as? [String: Any] {
                metaKeys.append("meta")
                for k in ["api_balance", "balance", "cost", "node", "ms"] where meta[k] != nil { metaKeys.append("meta.\(k)") }
            }
            for k in ["balance", "cost"] where obj[k] != nil { metaKeys.append(k) }
            let list: [[String: Any]]? = (obj["data"] as? [String: Any])?["search"] as? [[String: Any]]
                ?? obj["results"] as? [[String: Any]]
                ?? obj["web_results"] as? [[String: Any]]
                ?? obj["search_results"] as? [[String: Any]]
                ?? obj["items"] as? [[String: Any]]
                ?? obj["data"] as? [[String: Any]]
            if let rows = list {
                let mapped: [[String: Any]] = rows.map { r in
                    var m = r
                    if m["snippet"] == nil { m["snippet"] = r["text"] ?? r["content"] ?? r["description"] ?? r["excerpt"] }
                    if m["date"] == nil { m["date"] = r["published"] ?? r["published_date"] ?? r["publishedDate"] ?? r["publish_date"] ?? r["age"] }
                    return m
                }
                return (SearchNormal.hits(SearchKind.kagi.label, mapped), metaKeys.joined(separator: ","))
            }
        }
        if let data = raw.data(using: .utf8), let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] {
            return (SearchNormal.hits(SearchKind.kagi.label, arr), "array")
        }
        let hits = parseKagiTextBlocks(raw)
        if !hits.isEmpty { return (hits, "text") }
        if raw.lowercased().contains("no results") || raw.isEmpty { return ([], "empty") }
        throw SearchFault(why: "its answer could not be read")
    }

    private static func parseKagiTextBlocks(_ raw: String) -> [WebHit] {
        let blocks = raw.components(separatedBy: "\n\n").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        var rows: [[String: Any]] = []
        for block in blocks {
            if let m = block.firstMatch(of: /\[([^\]]+)\]\((https?:\/\/[^)\s]+)\)/) {
                let title = String(m.1), url = String(m.2)
                let lines = block.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty && !$0.contains(url) && !$0.contains(title) }
                rows.append(["title": title, "url": url, "snippet": lines.joined(separator: " ")])
                continue
            }
            if let m = block.firstMatch(of: /(https?:\/\/[^\s)>\]]+)/) {
                let url = String(m.1)
                let lines = block.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                let title = lines.first { !$0.hasPrefix("http") && !$0.lowercased().hasPrefix("url:") }?
                    .replacingOccurrences(of: #"^\d+[.)]\s*"#, with: "", options: .regularExpression)
                    .replacingOccurrences(of: "Title:", with: "")
                    .trimmingCharacters(in: .whitespaces) ?? url
                let snip = lines.filter { !$0.contains(url) && !$0.contains(title) }.joined(separator: " ").replacingOccurrences(of: "Snippet:", with: "").trimmingCharacters(in: .whitespaces)
                rows.append(["title": title, "url": url, "snippet": snip])
            }
        }
        return SearchNormal.hits(SearchKind.kagi.label, rows)
    }

    private func mcp(_ q: String) async throws -> [WebHit] {
        let endpoint = url.isEmpty ? kind.base : url.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard Address.whole(endpoint) else { throw SearchFault(why: "its address is not valid", kind: .other) }
        do {
            let text = try await Self.mcpCall(kind: kind, url: endpoint, key: key, q: q, ephemeral: ephemeral)
            return try Self.parseMcp(kind, text)
        } catch let e as SearchFault { throw e
        } catch is CancellationError { throw CancellationError()
        } catch let e as MCPFault {
            if e.code != 0, let f = Self.statusFault(kind, e.code, retryHeader: nil, body: e.said, hasKey: !key.isEmpty) { throw f }
            let m = e.message.lowercased()
            if m.contains("offline") || m.contains("not found") || m.contains("nothing answers") { throw SearchFault(why: "it could not be reached", kind: .offline, offline: true) }
            if m.contains("time") { throw SearchFault(why: "it did not answer in time", kind: .fault) }
            throw SearchFault(why: "its answer could not be read", kind: .fault)
        } catch { throw SearchFault(why: "it could not be reached", kind: .fault) }
    }

    @MainActor private static func mcpCall(kind: SearchKind, url: String, key: String, q: String, ephemeral: Bool) async throws -> String {
        let client = MCPClient(url: url, key: key, ephemeral: ephemeral)
        let today = SearchNormal.day(String(Int(Date.now.timeIntervalSince1970)))
        let choice: McpPick
        if let c = mcpCache[kind.id], c.day == today { choice = c }
        else {
            let tools = try await client.tools()
            let tool: MCPTool? = if kind == .exa {
                tools.first { $0.name == "web_search_exa" } ?? tools.first { $0.name.contains("search") }
            } else {
                tools.first { $0.name == "web_search" } ?? tools.first { $0.name.contains("search") }
            }
            guard let tool else { throw SearchFault(why: "its answer could not be read", kind: .fault) }
            let schema = tool.schema, props = schema["properties"]?.fields?.map(\.key) ?? []
            let required = schema["required"]?.items?.compactMap(\.text) ?? []
            let field = ["query", "objective", "q", "search_queries"].first { props.contains($0) }
                ?? required.first { props.contains($0) }
                ?? props.first { schema["properties"]?[$0]?["type"]?.text == "string" } ?? "query"
            let array = schema["properties"]?[field]?["type"]?.text == "array"
            choice = McpPick(day: today, tool: tool.name, field: field, array: array, props: Set(props))
            mcpCache[kind.id] = choice
        }
        var args: [String: JSON] = [choice.field: choice.array ? .array([.string(q)]) : .string(q)]
        if kind == .exa {
            if choice.props.contains("numResults") { args["numResults"] = .int(most) }
            if choice.props.contains("num_results") { args["num_results"] = .int(most) }
        }
        return try await client.call(choice.tool, .object(args.map { JSON.Field($0.key, $0.value) }))
    }
}

/// The searches of one answer: own service first, then the free chain, rests, and never another paid one.
nonisolated struct SearchEngine {
    let settings: Settings
    let login: (SearchKind) -> SearchLoginValue
    let now: () -> Date
    let ephemeral: Bool
    /// kind, login, query, language
    let call: (SearchKind, SearchLoginValue, String, String) async throws -> [WebHit]

    init(settings: Settings, login: @escaping (SearchKind) -> SearchLoginValue, now: @escaping () -> Date = { .now },
         kagiBearer: (@MainActor @Sendable () -> Bearer?)? = nil,
         kagiMcpURL: String = "",
         ephemeral: Bool = false,
         call: ((SearchKind, SearchLoginValue, String, String) async throws -> [WebHit])? = nil) {
        self.settings = settings; self.login = login; self.now = now; self.ephemeral = ephemeral
        self.call = call ?? { k, l, q, lang in
            try await SearchProvider(k, url: l.url, key: l.key, kagiMcpURL: kagiMcpURL, kagiBearer: k == .kagi ? kagiBearer : nil, shut: l.shut, ephemeral: ephemeral).hits(q, language: lang)
        }
    }

    func run(_ query: String) async -> SearchOutcome {
        let nowDate = now()
        var rests = settings.searchRests.filter { $0.value.until > nowDate }
        var last = settings.searchLast
        var out = SearchOutcome(rests: rests, last: last)
        let lang = settings.language, q = String(query.trimmingCharacters(in: .whitespacesAndNewlines).prefix(400))
        let own = settings.search
        var ownFail: SearchFault?
        if own != .builtIn {
            do {
                let h = try await ask(own, q, lang).map { $0.service.isEmpty ? WebHit(title: $0.title, url: $0.url, snippet: $0.snippet, date: $0.date, service: own.label) : $0 }
                last[own.id] = now(); rests[own.id] = nil
                out.hits = h; out.rests = rests; out.last = last
                out.trace = SearchTrace(sources: h.map { SearchSource(title: $0.title, url: $0.url, date: $0.date, service: $0.service.isEmpty ? own.label : $0.service) }, services: [own.label])
                return out
            } catch is CancellationError { return out
            } catch {
                if Task.isCancelled { return out }
                let f = faultOf(error)
                ownFail = f
                if f.offline {
                    out.problem = SearchProblem(title: "No connection", words: "This phone cannot reach the web. Nothing was searched.", action: "", why: "offline")
                    return out
                }
                if !settings.searchFreeFallback {
                    out.problem = SearchProblem.blocked(own.label, f, plain(f.why), service: own.id)
                    return out
                }
            }
        }
        var wikiEmpty = false
        var lastRest: SearchRest?
        for k in SearchTable.order {
            if k.free && settings.searchOff.contains(k.id) { continue }
            if let r = rests[k.id], r.until > now() { lastRest = r; continue }
            do {
                var h = try await ask(k, q, lang)
                h = h.map { $0.service.isEmpty ? WebHit(title: $0.title, url: $0.url, snippet: $0.snippet, date: $0.date, service: k.label) : $0 }
                if k == .wikipedia {
                    if h.isEmpty { wikiEmpty = true; continue }
                    h = h.map { WebHit(title: $0.title, url: $0.url, snippet: $0.snippet, date: $0.date, service: SearchKind.wikipedia.label) }
                    last[k.id] = now(); rests[k.id] = nil
                    let note = ownFail != nil ? "Only Wikipedia answered. The web searches are resting." : "Only Wikipedia answered. The web searches are resting."
                    out.hits = h; out.wikipedia = true; out.rests = rests; out.last = last
                    out.trace = SearchTrace(sources: h.map { SearchSource(title: $0.title, url: $0.url, date: $0.date, service: SearchKind.wikipedia.label) }, note: note, services: [k.label])
                    return out
                }
                last[k.id] = now(); rests[k.id] = nil
                let note = ownFail.map { ownNote(own, $0, k) } ?? ""
                out.hits = h; out.rests = rests; out.last = last
                out.trace = SearchTrace(sources: h.map { SearchSource(title: $0.title, url: $0.url, date: $0.date, service: $0.service.isEmpty ? k.label : $0.service) }, note: note, services: [k.label])
                return out
            } catch is CancellationError { return out
            } catch {
                if Task.isCancelled { return out }
                let f = faultOf(error)
                if f.offline {
                    out.problem = SearchProblem(title: "No connection", words: "This phone cannot reach the web. Nothing was searched.", action: "", why: "offline")
                    return out
                }
                let r = restOf(f)
                rests[k.id] = r; lastRest = r
            }
        }
        out.rests = rests; out.last = last
        let felt = SearchTable.freeOrder.filter { rests[$0.id] != nil || settings.searchOff.contains($0.id) }.filter { !settings.searchOff.contains($0.id) }
        let names = felt.map(\.label)
        let reasons = Set(felt.compactMap { rests[$0.id]?.reason })
        let why: String
        if reasons == ["too_many"] && !felt.isEmpty { why = "\(join(names)) took too many searches" }
        else if reasons == ["no_more"] && !felt.isEmpty { why = "\(join(names)) took no more searches" }
        else if reasons == ["turned_away"] && !felt.isEmpty { why = "\(join(names)) turned the phone away" }
        else if reasons.count == 1 && reasons.first == "fault" { why = "\(join(names)) had a fault" }
        else { why = "\(join(names.isEmpty ? ["The web services"] : names)) did not answer" }
        let until = felt.compactMap { rests[$0.id]?.until }.min() ?? lastRest?.until
        let restText = until.map { " and rest until \(clock($0))" } ?? ""
        let wikiRest = rests[SearchKind.wikipedia.id]?.until
        let tail = wikiEmpty ? " Wikipedia had nothing on it. Pages can still be opened by their address."
            : wikiRest != nil ? " Wikipedia rests until \(clock(wikiRest!))."
            : " Wikipedia had nothing on it. Pages can still be opened by their address."
        out.problem = SearchProblem(title: "No web search answers right now", words: "\(why)\(restText).\(tail)", action: "Try again now", why: "all_resting")
        return out
    }

    /// An advertisement is no result, whichever service gave it.
    private func ask(_ k: SearchKind, _ q: String, _ lang: String) async throws -> [WebHit] {
        try await call(k, login(k), q, lang).filter { !PageKinds.isAd($0.url) }
    }
    private func join(_ names: [String]) -> String {
        switch names.count { case 0: "The web services"; case 1: names[0]; case 2: "\(names[0]) and \(names[1])"; default: names.dropLast().joined(separator: ", ") + " and " + names.last! }
    }
    private func clock(_ d: Date) -> String { let f = DateFormatter(); f.dateFormat = "HH:mm"; return f.string(from: d) }
    private func faultOf(_ e: Error) -> SearchFault {
        if let f = e as? SearchFault { return f }
        if let e = e as? ToolFault {
            let m = e.errorDescription ?? ""
            if m.contains("could not be reached") || m.contains("offline") || m.contains("does not answer") { return SearchFault(why: "it could not be reached", kind: .offline, offline: true) }
            if m.contains("in time") { return SearchFault(why: "it did not answer in time", kind: .fault) }
        }
        return SearchFault(why: "it could not be reached", kind: .fault)
    }
    private func ownNote(_ own: SearchKind, _ f: SearchFault, _ by: SearchKind) -> String {
        let reason: String
        if f.kind == .quota || f.why.lowercased().contains("credit") { reason = "had no credit left" }
        else if f.kind == .rateLimited || f.why.lowercased().contains("too many") { reason = "had too many searches" }
        else if f.kind == .keyRefused || f.refused { reason = "did not accept the key" }
        else if f.kind == .turnedAway || f.why.lowercased().contains("turned") { reason = "turned the phone away" }
        else if f.why.lowercased().contains("in time") { reason = "did not answer in time" }
        else { reason = "could not be used" }
        return "\(own.label) \(reason), so \(by.label) answered."
    }
    private func plain(_ why: String) -> String { SearchProblem.plain(why) }
    private func restOf(_ f: SearchFault) -> SearchRest {
        let t = now()
        switch f.kind {
        case .rateLimited: return SearchRest(until: t.addingTimeInterval(Double(max(1, f.retryAfter ?? 60))), reason: "too_many")
        case .quota: return SearchRest(until: t.addingTimeInterval(900), reason: "no_more")
        case .turnedAway: return SearchRest(until: t.addingTimeInterval(900), reason: "turned_away")
        case .offline: return SearchRest(until: t, reason: "fault")
        default: return SearchRest(until: t.addingTimeInterval(900), reason: "fault")
        }
    }
}

/// The searches of one answer: through the service the user chose, and through the free chain when it fails.
final class WebSearches {
    private let label: String
    private let chosen: ((String) async throws -> [WebHit])?
    private let usual: (String) async throws -> String
    private let find: (String) async throws -> WebFound
    private let onStatus: ((SearchStatusKind) -> Void)?
    private let readTrace: () -> SearchTrace?
    private let allowFree: () -> Bool
    private(set) var failure: String?
    private var lastFault: SearchFault?
    private(set) var lastTrace: SearchTrace?
    private(set) var lastProblem: SearchProblem?
    /// What there is to say about the service that was chosen.
    var note: String? { failure.map { "\(label) could not be used: \($0). The free ones answered instead." } }

    init(_ label: String, chosen: ((String) async throws -> [WebHit])?, usual: @escaping (String) async throws -> String, find: @escaping (String) async throws -> WebFound = { try await Web.find($0) }, readTrace: @escaping () -> SearchTrace? = { nil }, allowFree: @escaping () -> Bool = { true }, onStatus: ((SearchStatusKind) -> Void)? = nil) {
        self.label = label; self.chosen = chosen; self.usual = usual; self.find = find; self.readTrace = readTrace; self.allowFree = allowFree; self.onStatus = onStatus
    }

    private func own(_ query: String) async throws -> [WebHit]? {
        guard let chosen, failure == nil else { return nil }
        do {
            let hits = try await chosen(query)
            SelfHelpFaults.clear("search", label.lowercased())
            onStatus?(.ok)
            return hits
        } catch {
            try Task.checkCancellation()
            let fault = error as? SearchFault
            lastFault = fault
            failure = fault?.why ?? "it gave an error"
            SelfHelpFaults.record("search", label.lowercased(), failure ?? "it gave an error")
            onStatus?(fault?.refused == true ? .keyRefused : .failed)
            return nil
        }
    }
    private func source(_ hits: [WebHit]) -> SearchTrace {
        SearchTrace(sources: hits.map { SearchSource(title: $0.title, url: $0.url, date: $0.date, service: $0.service.isEmpty ? label : $0.service) }, services: [label])
    }
    private func fallbackNote(_ trace: SearchTrace) -> String {
        guard let f = lastFault else { return trace.note }
        let w = (failure ?? "").lowercased(), kind = f.kind
        let reason: String
        if kind == .quota || w.contains("credit") { reason = "had no credit left" }
        else if kind == .rateLimited || w.contains("too many") { reason = "had too many searches" }
        else if kind == .keyRefused || f.refused { reason = "did not accept the key" }
        else if kind == .turnedAway || w.contains("turned") { reason = "turned the phone away" }
        else if w.contains("in time") { reason = "did not answer in time" }
        else { reason = "could not be used" }
        let by = trace.services.first ?? trace.sources.first?.service ?? "the free search"
        return "\(label) \(reason), so \(by) answered."
    }
    private func plain(_ why: String) -> String { SearchProblem.plain(why) }
    /// The results as the model reads them.
    func text(_ query: String) async throws -> String {
        if let hits = try await own(query) { lastTrace = source(hits); return Web.list(hits) }
        if failure != nil && !allowFree() {
            let p = SearchProblem.blocked(label, lastFault, plain(lastFault?.why ?? failure ?? "it gave an error"))
            lastProblem = p; lastTrace = SearchTrace(sources: [], note: p.words)
            return "The web search does not answer right now. \(Web.stillReads)"
        }
        do {
            let out = try await usual(query)
            var t = readTrace() ?? lastTrace
            if let t {
                let note = fallbackNote(t)
                lastTrace = SearchTrace(sources: t.sources, note: note.isEmpty ? t.note : note, services: t.services)
            }
            return out
        } catch let r as SearchRefused {
            if let p = r.problem { lastTrace = SearchTrace(sources: [], note: p.words) }
            throw r
        }
    }
    /// The same for research, which opens the pages itself.
    func found(_ query: String) async throws -> WebFound {
        if let hits = try await own(query) { lastTrace = source(hits); return WebFound(hits: hits) }
        if failure != nil && !allowFree() {
            let p = SearchProblem.blocked(label, lastFault, plain(lastFault?.why ?? failure ?? "it gave an error"))
            lastProblem = p; lastTrace = SearchTrace(sources: [], note: p.words)
            throw SearchRefused(problem: p)
        }
        do {
            let f = try await find(query)
            if lastTrace == nil { lastTrace = readTrace() }
            return f
        } catch let r as SearchRefused {
            if let p = r.problem { lastTrace = SearchTrace(sources: [], note: p.words) }
            throw r
        }
    }
}

/// Search mode asks the model to search. When it does not, the app searches, see `Agent`.
nonisolated enum SearchCheck {
    static let note = "No web search was run for this answer."
    static let write = "These are a user's messages, oldest first. Write one web search query that finds what the last one asks. Reply with the query only."
    /// The same for research.
    static let ask = "These are a user's messages, oldest first. Write the one question that the last one wants researched. Reply with the question only, in the language of the last message."
    static let most = 300

    static func tidy(_ s: String) -> String {
        let marks = CharacterSet(charactersIn: "\"`").union(.whitespaces)
        for l in s.components(separatedBy: .newlines) {
            var t = l.trimmingCharacters(in: .whitespaces)
            if t.hasPrefix("-") { t.removeFirst() }
            t = t.trimmingCharacters(in: marks)
            if t.count >= 3 { return String(t.prefix(most)) }
        }
        return ""
    }
    /// A server's own search tool counts too.
    static func searched(_ steps: [Step]) -> Bool {
        steps.contains { s in s.state == .done && (["web_search", "web_fetch"].contains(s.tool) || s.tool.range(of: "__").map { s.tool[$0.upperBound...].lowercased().contains("search") } == true) }
    }
}
