import Foundation

/// Who answers a web search. `base` is the usual address, empty when only the user knows it. `billed`: each search costs the user money.
nonisolated enum SearchKind: String, CaseIterable, Identifiable {
    case builtIn = "", kagi, tavily, staan, searxng
    var id: String { rawValue }
    var label: String { switch self { case .builtIn: "Built in"; case .kagi: "Kagi"; case .tavily: "Tavily"; case .staan: "Staan"; case .searxng: "SearXNG" } }
    var base: String { switch self { case .kagi: "https://kagi.com/api/v1"; case .tavily: "https://api.tavily.com"; case .staan: "https://api.staan.ai/v2"; case .builtIn, .searxng: "" } }
    var billed: Bool { self != .builtIn && self != .searxng }
    var needsKey: Bool { billed }

    /// What is said under the choice, before anything is typed.
    var about: String {
        switch self {
        case .builtIn: "Needs no account. It is sometimes turned away, and then only Wikipedia is searched."
        case .searxng: "A SearXNG you run or may use. Its settings must allow the json format."
        default: "Caboose uses \(label) for every web search. \(label) bills each one to your account."
        }
    }
    /// Only a whole address is taken. An empty one means the usual address, for a service that has one.
    func ready(url: String, hasKey: Bool) -> Bool {
        let u = url.trimmingCharacters(in: .whitespacesAndNewlines)
        return (u.isEmpty ? !base.isEmpty : Address.whole(u)) && (hasKey || !needsKey)
    }
}

/// Why a service gave no results, in words that finish the sentence "Kagi could not be used: ...". Never holds the key or the query.
nonisolated struct SearchFault: Told, Equatable {
    let why: String
    let refused: Bool
    init(why: String, refused: Bool = false) { self.why = why; self.refused = refused }
    var errorDescription: String? { why }
}

/// One way to ask each service. Formats, read in December 2026: help.kagi.com/kagi/api, docs.tavily.com, docs.staan.ai, docs.searxng.org.
nonisolated struct SearchProvider: Sendable {
    let kind: SearchKind, url: String, key: String
    private static let most = 6
    private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 20; c.timeoutIntervalForResource = 20
        return URLSession(configuration: c, delegate: SameHost(), delegateQueue: nil)
    }()

    init(_ kind: SearchKind, url: String = "", key: String = "") {
        self.kind = kind
        self.url = url.trimmingCharacters(in: .whitespacesAndNewlines)
        self.key = key.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    @concurrent func hits(_ query: String) async throws -> [WebHit] {
        let r = try request(query)
        let data: Data, resp: URLResponse
        do { (data, resp) = try await Self.session.data(for: r) } catch {
            try Task.checkCancellation()
            throw SearchFault(why: (error as? URLError)?.code == .timedOut ? "it did not answer in time" : "it could not be reached")
        }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else { throw SearchFault(why: Self.reason(kind, code), refused: code == 401 || (code == 403 && kind != .searxng)) }
        return try Self.parse(kind, data)
    }

    func request(_ query: String) throws -> URLRequest {
        // 400 is the shortest limit of the four.
        let q = String(query.trimmingCharacters(in: .whitespacesAndNewlines).prefix(400))
        var base = url.isEmpty ? kind.base : url
        while base.hasSuffix("/") { base.removeLast() }
        guard Address.whole(base), let at = URL(string: base) else { throw SearchFault(why: "its address is not valid") }
        if kind.needsKey, key.isEmpty { throw SearchFault(why: "it needs a key", refused: true) }
        if key.unicodeScalars.contains(where: { !(33...126).contains($0.value) }) { throw SearchFault(why: "the key has a character that does not belong there") }
        func get(_ path: String, _ items: KeyValuePairs<String, String>) -> URLRequest {
            URLRequest(url: at.appending(path: path).appending(queryItems: items.map { URLQueryItem(name: $0.key, value: $0.value) }))
        }
        func post(_ body: JSON) -> URLRequest {
            var r = URLRequest(url: at.appending(path: "search"))
            r.httpMethod = "POST"
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.httpBody = Data(body.encoded.utf8)
            return r
        }
        var r = switch kind {
        case .kagi: post(.obj(("query", .string(q)), ("limit", .int(Self.most))))
        case .tavily: post(.obj(("query", .string(q)), ("max_results", .int(Self.most)), ("search_depth", .string("basic")), ("topic", .string("general"))))
        case .staan: get("search/web", ["q": q, "market": Self.market(Locale.current.language.languageCode?.identifier ?? ""), "offset": "0"])
        case .searxng: get("search", ["q": q, "format": "json", "categories": "general"])
        case .builtIn: throw SearchFault(why: "it has no service")
        }
        r.setValue("application/json", forHTTPHeaderField: "Accept")
        if !key.isEmpty { r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        return r
    }

    /// Staan searches one market at a time, and its own choice is the French one.
    static func market(_ language: String) -> String { switch language { case "de": "de-de"; case "fr": "fr-fr"; default: "en-gb" } }

    static func reason(_ kind: SearchKind, _ code: Int) -> String {
        switch code {
        case 403 where kind == .searxng: "it does not give JSON answers. Add json to search.formats in its settings.yml"
        case 401, 403: kind.needsKey ? "it did not accept the key" : "it wants a key, or another one"
        case 402, 432, 433: "there is no credit left"
        case 404: "nothing is at this address"
        case 429: "there were too many searches at once"
        case 500...: "it has a fault of its own (\(code))"
        default: "it refused the search (\(code))"
        }
    }

    /// An answer without its list is a changed format or another kind of server, which must not read as "nothing found".
    static func parse(_ kind: SearchKind, _ body: Data) throws -> [WebHit] {
        guard let root = try? JSONSerialization.jsonObject(with: body) as? [String: Any] else { throw SearchFault(why: "its answer could not be read") }
        let (path, words) = switch kind { case .kagi: (["data", "search"], "snippet"); case .staan: (["web", "results"], "snippet"); default: (["results"], "content") }
        guard let list = path.reduce(root as Any?, { ($0 as? [String: Any])?[$1] }) as? [Any] else { throw SearchFault(why: "its answer could not be read") }
        var seen = Set<String>()
        return Array(list.compactMap { $0 as? [String: Any] }.map { o in
            func text(_ k: String) -> String { o[k] as? String ?? "" }
            return WebHit(title: Web.plain(text("title")), url: text("url").trimmingCharacters(in: .whitespacesAndNewlines), snippet: String(Web.plain(text(words)).prefix(600)))
        }.filter { ($0.url.hasPrefix("http://") || $0.url.hasPrefix("https://")) && seen.insert($0.url).inserted }.prefix(most))
    }
}

/// The searches of one answer: through the service the user chose, and through the built-in search once that one fails.
final class WebSearches {
    private let label: String
    private let chosen: ((String) async throws -> [WebHit])?
    private let usual: (String) async throws -> String
    private let find: (String) async throws -> WebFound
    private let onStatus: ((SearchStatusKind) -> Void)?
    private(set) var failure: String?
    /// What there is to say about the service that was chosen.
    var note: String? { failure.map { "\(label) could not be used: \($0). The built-in search answered instead." } }

    init(_ label: String, chosen: ((String) async throws -> [WebHit])?, usual: @escaping (String) async throws -> String, find: @escaping (String) async throws -> WebFound = { try await Web.find($0) }, onStatus: ((SearchStatusKind) -> Void)? = nil) {
        self.label = label; self.chosen = chosen; self.usual = usual; self.find = find; self.onStatus = onStatus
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
            failure = fault?.why ?? "it gave an error"
            SelfHelpFaults.record("search", label.lowercased(), failure ?? "it gave an error")
            onStatus?(fault?.refused == true ? .keyRefused : .failed)
            return nil
        }
    }
    /// The results as the model reads them.
    func text(_ query: String) async throws -> String {
        if let hits = try await own(query) { return Web.list(hits) }
        return (note.map { "\($0)\n" } ?? "") + (try await usual(query))
    }
    /// The same for research, which opens the pages itself.
    func found(_ query: String) async throws -> WebFound {
        if let hits = try await own(query) { return WebFound(hits: hits) }
        return try await find(query)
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
