import Foundation

/// A program for models on one's own computer that is known by its answers.
nonisolated enum HomeProgram: String, Codable, CaseIterable, Sendable {
    case lemonade = "Lemonade", ollama = "Ollama", lmStudio = "LM Studio"
    var label: String { rawValue }
}

/// What these three programs say outside the plain model list: what their models can do, which one is loaded, and with how much room. Nothing
/// here loads a model, except `load`, which is only sent with a message. The same rules as `HomeReader` on Android, held to the same
/// recorded answers.
nonisolated enum HomeReader {
    /// The body of a page, or nil when it is not there. With a second value it is a question to that page.
    typealias Page = @Sendable (String, JSON?) async -> String?
    /// An older Ollama is asked about each model by itself, and about no more than this many.
    private static let each = 30
    private static let awake = "Ollama is running"

    static func read(_ list: ModelList, _ page: @escaping Page) async -> ModelList {
        if list.program == .lemonade { return list.running(await page(status(.lemonade), nil).flatMap(loaded)) }
        // Any other list that says what its models do needs no second page.
        if list.kinds || list.models.isEmpty { return list }
        if await page("/", nil)?.trimmingCharacters(in: .whitespacesAndNewlines) == awake {
            var tags = await page("/api/tags", nil).flatMap(Self.list)
            if tags?.kinds != true { tags = await asked(list, page) }
            guard let tags else { var l = list; l.program = .ollama; return l }
            return list.filled(tags, .ollama).running(await page(status(.ollama), nil).flatMap(loaded))
        }
        // The older page has another shape and the same names.
        var detail = await page("/api/v1/models", nil).flatMap { $0.contains(#""loaded_instances""#) ? $0 : nil }
        if detail == nil { detail = await page("/api/v0/models", nil).flatMap { $0.contains(#""max_context_length""#) ? $0 : nil } }
        guard let detail, let more = Self.list(detail) else { return list }
        return list.filled(more, .lmStudio, copies(detail)).running(loaded(detail))
    }
    private static func list(_ body: String) -> ModelList? { ModelList.parse(Data(body.utf8)) }
    private static func asked(_ list: ModelList, _ page: @escaping Page) async -> ModelList? {
        let rows = await withTaskGroup(of: JSON?.self) { g in
            for m in list.models.prefix(each) {
                g.addTask {
                    let body = await page("/api/show", .obj(("model", .string(m.id))))
                    return body.flatMap(JSON.parse)?["capabilities"].map { .obj(("id", .string(m.id)), ("capabilities", $0)) }
                }
            }
            return await g.reduce(into: [JSON]()) { if let r = $1 { $0.append(r) } }
        }
        return rows.isEmpty ? nil : Self.list(JSON.obj(("data", .array(rows))).encoded)
    }

    /// The program behind a server that has no models yet, so that it can be named.
    static func empty(_ page: Page) async -> HomeProgram? {
        if await page(status(.lemonade), nil).flatMap(loaded) != nil { return .lemonade }
        let front = await page("/", nil) ?? ""
        if front.trimmingCharacters(in: .whitespacesAndNewlines) == awake { return .ollama }
        // It says this, with status 200, for any path it does not have.
        return front.contains("Unexpected endpoint or method") ? .lmStudio : nil
    }

    /// A model that is loaded twice in LM Studio has two rows in the plain list, each with its own name. This is the model behind each.
    private static func copies(_ body: String) -> [String: String] {
        let all = rows(body, "models").flatMap { m in (m["loaded_instances"]?.items ?? []).compactMap { i in i["id"]?.text.map { ($0, m["key"]?.text ?? "") } } }
        return Dictionary(all, uniquingKeysWith: { a, _ in a })
    }

    /// The page that says what is loaded now. LM Studio has it in its list.
    static func status(_ p: HomeProgram) -> String { switch p { case .lemonade: "/v1/health"; case .ollama: "/api/ps"; case .lmStudio: "/api/v1/models" } }

    /// The request that loads a model and does as good as nothing else.
    static func load(_ p: HomeProgram, _ model: String) -> (path: String, body: JSON) {
        switch p {
        case .lemonade: ("/v1/load", .obj(("model_name", .string(model))))
        case .ollama: ("/api/generate", .obj(("model", .string(model)), ("stream", .bool(false))))
        // What its own load request starts stays in memory for good, beside the next one. What a question starts leaves after an hour.
        case .lmStudio: ("/v1/completions", .obj(("model", .string(model)), ("prompt", .string("Hi")), ("max_tokens", .int(1))))
        }
    }

    /// The question whether Ollama has room for a chat. It answers with one token, and refuses at once when there is no room.
    static func fits(_ ask: ChatRequest) -> (path: String, body: JSON) {
        // It wants text where the other path takes parts, and the arguments of a call in another shape.
        let messages = ask.messages.map { m -> JSON in
            let words = m["content"]?.text ?? m["content"]?.items?.compactMap { $0["text"]?.text }.joined(separator: "\n")
            return .obj(("role", m["role"] ?? .string("user")), ("content", .string([words, m["tool_calls"]?.encoded].compactMap(\.self).joined(separator: "\n"))))
        }
        let body: [JSON.Field] = [
            .init("model", .string(ask.model)), .init("stream", .bool(false)), .init("truncate", .bool(false)), .init("options", .obj(("num_predict", .int(1)))), .init("messages", .array(messages)),
        ]
        return ("/api/chat", .object(body + (ask.tools.isEmpty ? [] : [.init("tools", .array(ask.tools))])))
    }

    /// Loaded models and the window each was given, 0 when that is not said. Nil when `body` is not such a page.
    static func loaded(_ body: String) -> [String: Int]? {
        let o = JSON.parse(body)
        func named(_ all: [(String?, Int?)]) -> [String: Int] { Dictionary(all.compactMap { n, w in n.map { ($0, w ?? 0) } }, uniquingKeysWith: { a, _ in a }) }
        if o?["all_models_loaded"]?.items != nil { return named(rows(body, "all_models_loaded").map { ($0["model_name"]?.text, $0["recipe_options"]?["ctx_size"]?.count) }) }
        guard o?["models"]?.items != nil else { return nil }
        let models = rows(body, "models")
        if models.contains(where: { $0["loaded_instances"] != nil }) { return named(models.flatMap { $0["loaded_instances"]?.items ?? [] }.map { ($0["id"]?.text, $0["config"]?["context_length"]?.count) }) }
        return named(models.map { ($0["model"]?.text ?? $0["name"]?.text, $0["context_length"]?.count) })
    }
    private static func rows(_ body: String, _ key: String) -> [JSON] { JSON.parse(body)?[key]?.items?.filter { $0.fields != nil } ?? [] }
}

nonisolated extension ModelList {
    /// This list of names with what `detail` says about the same models, or about the one each is a copy of.
    fileprivate func filled(_ detail: ModelList, _ by: HomeProgram, _ copies: [String: String] = [:]) -> ModelList {
        let known = Dictionary(detail.models.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        var l = self
        l.models = models.map { m in
            guard var k = known[m.id] ?? copies[m.id].flatMap({ known[$0] }) else { return m }
            k.id = m.id
            return k
        }
        l.kinds = kinds || models.contains { known[$0.id] != nil || copies[$0.id] != nil }
        l.program = by
        return l
    }
    /// This list with the models in `now` marked as loaded, and the window each was given.
    func running(_ now: [String: Int]?) -> ModelList {
        guard let now else { return self }
        var l = self
        for i in l.models.indices {
            let room = now[l.models[i].id]
            l.models[i].loaded = room != nil
            if let room, room > 0 { l.models[i].window = room }
        }
        return l
    }
}

/// Finds the model server on a computer whose address was typed. It asks that one address only, and first without the key: only the server
/// that is chosen gets to see it.
nonisolated enum HomeServer {
    /// The ports these programs use unless told otherwise, in the order they are preferred when several answer: Lemonade, Ollama, LM Studio,
    /// llama.cpp and LocalAI, Jan, vLLM, KoboldCpp.
    static let ports = [13305, 11434, 1234, 8080, 1337, 8000, 5001]
    private static let wait = Duration.seconds(8)
    /// How long the other ports may still take once one has answered with models. A firewall lets them run into `wait`.
    private static let more = Duration.seconds(3)

    /// `others` are further servers that answered on the same computer.
    struct Found: Equatable { var url: String, found: Checked, others: [String] = [], program: HomeProgram? }

    /// "localhost" and its kin name the phone, not the computer.
    static func isPhone(_ raw: String) -> Bool {
        let h = Address.clean(raw).map { Address.host($0.url) }?.trimmingCharacters(in: CharacterSet(charactersIn: "[]")) ?? ""
        return ["localhost", "::1", "0.0.0.0"].contains(h) || h.hasPrefix("127.")
    }
    /// True when a port was typed, so that nothing has to be tried.
    static func hasPort(_ raw: String) -> Bool { Address.bare(raw).prefix { $0 != "/" }.contains(/^(\[.*\]|[^:]*):\d+$/) }

    /// The addresses to ask, the most likely first. A home server speaks http, so that goes before https when no scheme was typed.
    static func candidates(_ raw: String) -> [String] {
        guard let c = Address.clean(raw) else { return [] }
        let http = c.url.replacing(/^https:/, with: "http:")
        if hasPort(raw) { return c.guessed ? [http, c.url] : [c.url] }
        guard var u = URLComponents(string: http) else { return [c.url] }
        let usual = ports.compactMap { u.port = $0; return u.string }
        return c.guessed ? usual + [http, c.url] : [c.url] + usual
    }

    static func find(_ raw: String, key: String, look: @escaping @Sendable (Server) async -> Checked = { await $0.look() }, program: @Sendable (Server) async -> HomeProgram? = { await $0.program() }) async -> Found? {
        let urls = candidates(raw)
        if urls.isEmpty { return nil }
        @Sendable func ask(_ u: String, _ key: String) async -> Checked { await first(within: wait) { await look(Server(url: u, key: key, roundhouse: false)) } ?? .noAnswer }
        let got = await withTaskGroup(of: (String, Checked)?.self) { g in
            for u in urls { g.addTask { (u, await ask(u, "")) } }
            var got: [String: Checked] = [:], last = false
            while got.count < urls.count, let next = await g.next(), let next {
                got[next.0] = next.1
                if !last, case .listed = next.1 { last = true; g.addTask { try? await Task.sleep(for: more); return nil } }
            }
            g.cancelAll()
            return got
        }
        let port = hasPort(raw), all = urls.map { ($0, got[$0] ?? .noAnswer) }
        var best = all.min { rank($0.1, port) < rank($1.1, port) }!
        if best.1 == .needsKey, !key.isEmpty { best.1 = await ask(best.0, key) }
        // On a port nobody typed, an answer without a model list is some other program, such as the page of a router.
        if !port, best.1 == .noList { best.1 = .notAServer }
        let lists = all.filter { if case .listed = $0.1 { true } else { $0.1 == .empty } }.map(\.0)
        var name: HomeProgram?
        if case .listed(let l) = best.1 { name = l.program } else if best.1 == .empty { name = await program(Server(url: best.0, key: key, roundhouse: false)) }
        return Found(url: best.0, found: best.1, others: lists.filter { $0 != best.0 }, program: name)
    }

    private static func rank(_ c: Checked, _ port: Bool) -> Int {
        switch c {
        case .listed: 0
        case .empty: 1
        case .needsKey, .refused, .noPlan: 2
        case .noList: port ? 3 : 5
        case .trouble: 4
        // A typed port says which program is meant. Without one, a web page beside closed ports says only that the computer is on.
        case .notAServer: port ? 5 : 7
        case .shut: 6
        case .noName: 7
        case .noAnswer: 8
        }
    }
}

/// The answer, or nil when it takes longer. What is still under way is cancelled.
nonisolated func first<T: Sendable>(within time: Duration, _ work: @escaping @Sendable () async -> T) async -> T? {
    await withTaskGroup(of: T?.self) { g in
        g.addTask { await work() }
        g.addTask { try? await Task.sleep(for: time); return nil }
        defer { g.cancelAll() }
        return await g.next() ?? nil
    }
}

/// Ollama cuts the start off a chat that a text-only model has no room for, and answers as if it had read all of it. Asked in its own way it
/// refuses, with the words of any other server. How long a text is in tokens is a guess here, so the guess only decides whether to ask. The
/// same messages follow at once, and by then Ollama has read them.
nonisolated struct OllamaChat: ChatBackend {
    let server: Server, window: Int
    /// Even digits and signs take about this many bytes for a token.
    private static let leastBytes = 2
    static func tight(_ ask: ChatRequest, _ window: Int) -> Bool { (ask.messages + ask.tools).reduce(0) { $0 + $1.encoded.utf8.count } / leastBytes > window }

    func chat(_ request: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        guard Self.tight(request, window) else { return server.chat(request) }
        return AsyncThrowingStream { out in
            let task = Task {
                do {
                    try await server.fits(request)
                    for try await e in server.chat(request) { out.yield(e) }
                    out.finish()
                } catch { out.finish(throwing: error) }
            }
            out.onTermination = { _ in task.cancel() }
        }
    }
}
