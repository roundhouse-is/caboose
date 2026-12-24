import Foundation

/// Why Nowledge Mem gave nothing. `lost` means that the request went out and only its answer is missing. The words never hold the key or
/// what the service said.
nonisolated struct MemFault: Told, Equatable {
    enum Kind { case unreachable, refused, failed }
    let kind: Kind, words: String
    var code = 0, lost = false
    var errorDescription: String? { words }
    static let unsaved = MemFault(kind: .failed, words: "Mem gave no sign that it saved this. Look there before you try again.")
    static let away = MemFault(kind: .unreachable, words: "Cannot reach Mem.")
    /// What a chat says about it.
    var shown: String {
        switch kind { case .refused: "Mem refused the key."; case .unreachable: "Mem did not answer."; case .failed: words }
    }
    /// True when no other request would do better now.
    var stops: Bool { kind != .failed || code == 403 }
    /// What Mem said no with. Only a 401 is about the key. `to`: the address it sends to, see `SameHost.elsewhere`.
    static func of(_ code: Int, to: String? = nil) -> MemFault {
        if let to { return MemFault(kind: .failed, words: "Mem sends Caboose on to \(to). If that is its address now, enter it in Settings.", code: code) }
        return switch code {
        case 401: MemFault(kind: .refused, words: "Mem refused the key.", code: code)
        case 403: MemFault(kind: .failed, words: "Mem does not allow this.", code: code)
        case 500...: MemFault(kind: .failed, words: "Mem has a fault (\(code)).", code: code)
        default: MemFault(kind: .failed, words: "Mem answered \(code).", code: code)
        }
    }
}

nonisolated struct MemHit: Equatable, Sendable { var id: String, title: String, content: String }
/// One space of a Mem. Requests name it by `id`, and only `name` is shown.
nonisolated struct MemSpace: Equatable, Sendable {
    var id: String, name: String, others: [String] = []
    func called(_ ref: String) -> Bool { id == ref || ([name] + others).contains { $0.caseInsensitiveCompare(ref) == .orderedSame } }
}
/// What a Mem says about its spaces. `unknown` gave no answer, `none` has no list to give.
nonisolated enum MemSpaces: Equatable, Sendable { case unknown, none, known([MemSpace]) }

/// One message as Mem stores it. `external` is what makes a repeated import add nothing.
nonisolated struct MemLine: Equatable, Sendable { var role: String, content: String, at: Int, external: String }
/// Part of a chat. With `expected` it goes on a thread that holds that many messages; without, Mem compares and adds what is missing.
nonisolated struct MemPush: Equatable, Sendable {
    var thread: String, title: String, lines: [MemLine], expected: Int?, space = ""
    /// The same for a retry of the same part, so a lost answer does not add it twice.
    var retry: String { Meanings.mark("\(thread)|\(expected ?? 0)|" + lines.map(\.external).joined(separator: "|")) }
}

/// A skill in Mem, as the list has it. `about` goes into the prompt.
nonisolated struct MemSkill: Codable, Equatable, Identifiable, Sendable {
    var id: String, name: String, about: String, version: Int
    var line: SkillLine { SkillLine(name: name, about: about) }
}

/// Nowledge Mem at the address that the user set. The key goes out in both forms that it takes and nowhere else. Without a `space` no request
/// names one, so the default one applies. The calls are in docs/architecture/memory-source.md.
nonisolated struct MemClient: Sendable {
    let url: String, key: String, space: String
    /// There is a key, and it does not open now. Mem is not asked without it.
    var shut = false

    private static func session(_ seconds: Double, _ guardian: URLSessionDelegate) -> URLSession {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = seconds; c.timeoutIntervalForResource = seconds
        return URLSession(configuration: c, delegate: guardian, delegateQueue: nil)
    }
    private static let quick = session(8, SameHost())
    /// A chat can be large, and it is sent to the address that was set and no other.
    private static let bulk = session(60, NoRedirect())
    private static let silent: Set<URLError.Code> = [.cannotFindHost, .cannotConnectToHost, .dnsLookupFailed, .notConnectedToInternet, .appTransportSecurityRequiresSecureConnection]

    @concurrent private func ask(_ method: String, _ path: String, query: [(String, String)] = [], _ body: JSON? = nil, _ extra: [String: String] = [:], on s: URLSession = quick) async throws -> String {
        guard Address.whole(url), var c = URLComponents(string: url) else { throw MemFault(kind: .unreachable, words: "Not a valid address.") }
        c.percentEncodedPath += path
        if !query.isEmpty { c.queryItems = query.map { URLQueryItem(name: $0.0, value: $0.1) }; c.percentEncodedQuery = c.percentEncodedQuery?.replacing("+", with: "%2B") }
        guard let to = c.url else { throw MemFault(kind: .unreachable, words: "Not a valid address.") }
        if shut { throw MemFault(kind: .unreachable, words: KeyShut.words("key")) }
        guard ServerKey.fits(key) else { throw MemFault(kind: .refused, words: ServerKey.bad) }
        var r = URLRequest(url: to)
        r.httpMethod = method
        if !key.isEmpty { r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization"); r.setValue(key, forHTTPHeaderField: "X-NMEM-API-Key") }
        for (k, v) in extra { r.setValue(v, forHTTPHeaderField: k) }
        if let body { r.httpBody = Data(body.encoded.utf8); r.setValue("application/json", forHTTPHeaderField: "Content-Type") }
        let data: Data, resp: URLResponse
        do { (data, resp) = try await s.data(for: r) } catch {
            try Task.checkCancellation()
            throw MemFault(kind: .unreachable, words: MemFault.away.words, lost: (error as? URLError).map { !Self.silent.contains($0.code) } ?? true)
        }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else { throw MemFault.of(code, to: SameHost.elsewhere(resp, base: url)) }
        return String(decoding: data, as: UTF8.self)
    }
    private func part(_ id: String) -> String { id.addingPercentEncoding(withAllowedCharacters: .alphanumerics.union(.init(charactersIn: "-._~"))) ?? "" }
    private func named(_ fields: [JSON.Field], in space: String? = nil) -> JSON {
        let s = space ?? self.space
        return .object(fields + (s.isEmpty ? [] : [.init("space_id", .string(s))]))
    }
    private static let mark: [JSON.Field] = [.init("source", .string("caboose")), .init("labels", .array([.string("caboose")]))]

    private func memory() async throws -> String { try await ask("GET", "/agent/working-memory", query: space.isEmpty ? [] : [("space_id", space)]) }
    /// Health answers without a key on some setups, so Working Memory, which needs one, is read too.
    func check() async throws { _ = try await ask("GET", "/health"); _ = try await memory() }
    func working() async throws -> String? { MemParse.working(try await memory()) }

    /// A Mem without the call, or with another answer, has no list.
    func spaces() async -> MemSpaces {
        do { return MemParse.spaces(try await ask("GET", "/spaces")).map(MemSpaces.known) ?? MemSpaces.none } catch { return [404, 405, 501].contains((error as? MemFault)?.code) ? MemSpaces.none : .unknown }
    }
    func search(_ words: String, _ most: Int = 5) async throws -> [MemHit] { MemParse.hits(try await ask("POST", "/memories/search", named([.init("query", .string(words)), .init("limit", .int(most))]))) }
    /// Both return the id of the new memory, which Undo needs.
    @discardableResult func save(_ words: String) async throws -> String { try await create([.init("content", .string(words))]) }
    func decide(_ title: String, _ words: String) async throws -> String {
        try await create([.init("title", .string(title)), .init("content", .string(words)), .init("unit_type", .string("decision"))])
    }
    /// Without an id nothing says that the memory is there.
    private func create(_ fields: [JSON.Field]) async throws -> String {
        let id = MemParse.created(try await ask("POST", "/memories", named(fields + Self.mark)))
        if id.isBlank { throw MemFault.unsaved }
        return id
    }
    /// An id is enough. Naming a space would only make Mem refuse a memory that is in another one.
    func delete(_ id: String) async throws { _ = try await ask("DELETE", "/memories/\(part(id))") }

    /// Active ones only: a draft in Mem has not been read there.
    func skills() async throws -> [MemSkill] { MemParse.skills(try await ask("GET", "/skills", query: [("stage", "active"), ("limit", "100")])) }
    func skill(_ s: MemSkill) async throws -> SkillText? { MemParse.skill(s, try await ask("GET", "/skills/\(part(s.id))", query: [("include_body", "true")])) }

    /// Returns how many messages of the chat Mem now holds. It skips those that it has.
    func importChat(_ p: MemPush) async throws -> Int {
        let lines = p.lines.map { l in
            JSON.obj(("role", .string(l.role)), ("content", .string(l.content)), ("timestamp", .string(Date(milliseconds: l.at).formatted(.iso8601))), ("metadata", .obj(("external_id", .string(l.external)))))
        }
        let front: [JSON.Field] = [.init("thread_id", .string(p.thread)), .init("title", .string(p.title)), .init("source", .string("caboose"))]
        let part: [JSON.Field] = p.expected.map { [.init("expected_message_count", .int($0)), .init("idempotency_key", .string(p.retry))] } ?? []
        let body = named(front + [.init("metadata", .obj(("source_app", .string("caboose"))))] + part + [.init("messages", .array(lines))], in: p.space)
        guard let n = MemParse.imported(try await ask("POST", "/threads/import", body, ["X-Nmem-Space-Protocol": "exact-v1"], on: Self.bulk)) else { throw MemFault(kind: .failed, words: "Mem did not take the chat.") }
        return n
    }
}

/// Reads what Mem answers. A shape that it does not know gives nothing and no error.
nonisolated enum MemParse {
    static func working(_ body: String) -> String? {
        func text(_ j: JSON?) -> String? { j?.text.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.flatMap { $0.isEmpty ? nil : $0 } }
        func dig(_ j: JSON) -> String? { ["content", "briefing", "markdown", "text", "summary"].lazy.compactMap { text(j[$0]) }.first }
        guard let root = JSON.parse(body) else { return nil }
        return text(root) ?? dig(root) ?? root.fields?.lazy.compactMap { dig($0.value) }.first
    }
    private static func hit(_ m: JSON) -> MemHit? {
        guard let words = m["content"]?.text, !words.isBlank else { return nil }
        return MemHit(id: m["id"]?.word ?? "", title: m["title"]?.text ?? "", content: words)
    }
    static func hits(_ body: String) -> [MemHit] { JSON.parse(body)?.items?.compactMap { $0["memory"].flatMap(hit) } ?? [] }
    static func created(_ body: String) -> String { JSON.parse(body)?["memory"]?["id"]?.word ?? "" }

    /// Nil when the answer is no list of spaces. One without an id or a name cannot be chosen.
    static func spaces(_ body: String) -> [MemSpace]? {
        JSON.parse(body)?["spaces"]?.items?.compactMap { s in
            func word(_ k: String) -> String { (s[k]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
            let others = (s["aliases"]?.items ?? []).compactMap(\.word) + [word("key")]
            return word("id").isEmpty || word("name").isEmpty ? nil : MemSpace(id: word("id"), name: word("name"), others: others.filter { !$0.isBlank })
        }
    }

    /// Names and descriptions go into the prompt, so one that breaks the rules of skills is left out.
    static func skills(_ body: String) -> [MemSkill] {
        var seen = Set<String>()
        return (JSON.parse(body)?["skills"]?.items ?? []).compactMap { o in
            let about = String((o["description"]?.text ?? "").replacing(/[<>\s]+/, with: " ").trimmingCharacters(in: .whitespaces).prefix(SkillLimits.about))
            let t = SkillRules.tidy(SkillText(name: o["name"]?.text ?? "", about: about, body: ""))
            guard let id = o["id"]?.word, !id.isEmpty, SkillRules.check(t).faults.isEmpty, seen.insert(t.name).inserted else { return nil }
            return MemSkill(id: id, name: t.name, about: t.about, version: max(1, o["version"]?.count ?? 1))
        }
    }
    /// `body` is a whole `SKILL.md`. Without a head that can be read, all of it is the steps.
    static func skill(_ s: MemSkill, _ answer: String) -> SkillText? {
        guard let raw = JSON.parse(answer)?["body"]?.text, !raw.isBlank else { return nil }
        let head = try? SkillHead.parse(raw), tools = (head?.fields["allowed-tools"] ?? "").split(whereSeparator: \.isWhitespace).map(String.init)
        return SkillRules.tidy(SkillText(name: s.name, about: s.about, body: (head?.body ?? raw).trimmingCharacters(in: .newlines), tools: tools))
    }

    /// Mem answers 200 also when it refused the chat, so its one row has to say that it worked.
    static func imported(_ body: String) -> Int? {
        guard let o = JSON.parse(body), o["success"]?.flag == true, let rows = o["results"]?.items, rows.count == 1, rows[0]["success"]?.flag == true else { return nil }
        return rows[0]["message_count"]?.count
    }

    /// The text without its first line when that is the title of the document and more follows.
    static func untitled(_ text: String) -> String {
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let end = t.firstIndex(of: "\n") else { return t }
        let first = t[..<end].trimmingCharacters(in: .whitespaces)
        return first.hasPrefix("# ") || first.lowercased().hasPrefix("working memory") ? t[end...].trimmingCharacters(in: .whitespacesAndNewlines) : t
    }
    /// The title of a decision: its first sentence.
    static func title(_ text: String) -> String {
        let flat = text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        let first = flat.firstRange(of: /^.*?[.!?](?=\s|$)/).map { String(flat[$0]) } ?? flat
        return first.prefix(80).trimmingCharacters(in: .whitespaces)
    }
}
