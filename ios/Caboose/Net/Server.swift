import Foundation
import Synchronization

nonisolated struct ChatRequest: Sendable {
    var model: String, messages: [JSON], tools: [JSON] = [], toolChoice = "auto", session: String, maxOut: Int?
    /// What a Roundhouse lets go first.
    var intent = "interactive"
    /// A short question beside the chat. `maxOut` is then for the words alone, see `Budget.roomy`, and an answer that ends before its first
    /// word is an error.
    var aside = false
    /// Only so that a computer has read the beginning before the person asks.
    static let warm = "warm"
    var timeout: TimeInterval? = nil
    /// Adds ephemeral/no-log headers where supported (temporary chat or Private mode).
    var ephemeral = false

    var body: String { body(marks: false) }
    /// `marks` asks the prompt cache of a Claude model to keep what the next turn sends again.
    func body(marks: Bool) -> String { JSON.object(fields(marks: marks)).encoded }
    func fields(marks: Bool) -> [JSON.Field] {
        var f: [JSON.Field] = [
            .init("model", .string(model)), .init("messages", .array(marks ? CacheMarks.mark(messages) : messages)), .init("stream", .bool(true)),
            .init("stream_options", .obj(("include_usage", .bool(true)))),
        ]
        if let maxOut { f.append(.init("max_tokens", .int(maxOut))) }
        if !tools.isEmpty { f += [.init("tools", .array(tools)), .init("tool_choice", .string(toolChoice))] }
        if marks, CacheMarks.rounds(messages) { f.append(CacheMarks.field) }
        return f
    }
}

/// Structured result of an aside request so callers can distinguish truncation (`finish == "length"`
/// or `ServerError.unspoken`) from unreachable/offline failures and record token usage.
nonisolated struct AskReply: Sendable, Equatable {
    enum Failure: Sendable, Equatable {
        case truncated
        case offline
        case refused(String)
        case timedOut
    }

    var text: String = ""
    var finish: String? = nil
    var usage: Usage? = nil
    var servedModel: String? = nil
    var failure: Failure? = nil

    var isTruncated: Bool { failure == .truncated || finish == "length" }
}

/// The part of a server the turn loop needs, so a test can stand in for it.
nonisolated protocol ChatBackend: Sendable {
    func chat(_ request: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error>
}

nonisolated extension ChatBackend {
    /// Sends an aside request and reports raw text, finish reason, usage, and structured failure kind.
    func askReply(
        _ model: String,
        messages: [JSON],
        session: String,
        seconds: Double,
        maxOut: Int,
        intent: String = "batch"
    ) async -> AskReply {
        let ask = ChatRequest(model: model, messages: messages, session: session, maxOut: maxOut, intent: intent, aside: true, timeout: seconds)
        let backend = self
        return await first(within: .seconds(seconds)) { () -> AskReply in
            var reply = AskReply()
            do {
                for try await e in backend.chat(ask) {
                    switch e {
                    case .text(let t): reply.text += t
                    case .unsaid: reply.text = ""
                    case .usage(let u): reply.usage = u
                    case .done(let finish, let served):
                        reply.finish = finish
                        reply.servedModel = served
                    default: break
                    }
                }
                if reply.finish == "length" { reply.failure = .truncated }
            } catch let e as ServerError {
                if e == ServerError.unspoken {
                    reply.failure = .truncated
                } else if e.kind == .unreachable || e.kind == .cutOff {
                    reply.failure = .offline
                } else {
                    reply.failure = .refused(e.message)
                }
            } catch {
                reply.failure = .offline
            }
            return reply
        } ?? AskReply(failure: .timedOut)
    }
}

/// Typed addresses. The app adds `/v1` to every path itself.
nonisolated enum Address {
    /// What was typed, without its scheme.
    static func bare(_ raw: String) -> String { raw.trimmingCharacters(in: .whitespacesAndNewlines).replacing(/^[A-Za-z]+:\/\//, with: "") }
    /// `guessed` is true when no scheme was typed, so `https` may be wrong.
    static func clean(_ raw: String) -> (url: String, guessed: Bool)? {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let guessed = !t.contains("://")
        guard !t.isEmpty, var c = URLComponents(string: guessed ? "https://\(t)" : t),
              ["http", "https"].contains(c.scheme?.lowercased()), let host = c.host, !host.isEmpty else { return nil }
        c.scheme = c.scheme?.lowercased()
        // A password or a token in the address is not sent as a login, so it is not kept either.
        c.user = nil; c.password = nil; c.query = nil; c.fragment = nil
        guard var s = c.string else { return nil }
        while s.hasSuffix("/") { s.removeLast() }
        if s.hasSuffix("/v1") { s.removeLast(3) }
        while s.hasSuffix("/") { s.removeLast() }
        return (s, guessed)
    }
    /// With its scheme and a host.
    static func whole(_ url: String) -> Bool {
        guard let c = URLComponents(string: url), ["http", "https"].contains(c.scheme?.lowercased()), let h = c.host else { return false }
        return !h.isEmpty
    }
    static func host(_ url: String) -> String { URLComponents(string: url)?.host ?? url }
}

/// What one look at an address found.
nonisolated enum Checked: Equatable {
    case listed(ModelList), noList, empty, refused, needsKey, notAServer, trouble(Int), noAnswer, noName
    /// It said no with a 403: a plan, a place or a network can be why, or the key itself, and then `key` is true. With its reason in
    /// " It said: x", or blank.
    case notAllowed(String, key: Bool = false)
    /// The service knows the key, and it has no plan there.
    case noPlan
    /// The computer is there and no program listens, or one answers only its own computer.
    case shut
    /// A computer of the person that answers nobody just now, in its own words. A question to it is kept.
    case waits(String)
    /// The key has a character that no header can carry, so nothing was sent.
    case badKey

    /// The server does not take the key.
    var keyRefused: Bool { switch self { case .refused, .notAllowed(_, key: true): true; default: false } }
    static func forbidden(_ body: Data) -> Checked { .notAllowed(Reason.quote(ServerError.refused(403, body: body).said), key: KeyReason.named(String(decoding: body, as: UTF8.self))) }
}

/// Client for one server with OpenAI-compatible paths.
nonisolated struct Server: ChatBackend, Sendable {
    let url: String, key: String
    /// Whether the headers only a Roundhouse reads are sent.
    var roundhouse: Bool
    /// The known service at this address.
    let service: Service?
    /// Said in its errors. Blank with one server.
    let name: String
    /// Who has the tokens of a ChatGPT plan.
    private let accounts: ChatGptAccounts?
    /// It keeps its endpoints right under its address, with no `/v1`, as its list showed.
    private let bare: Bool
    /// The models that speak with server-named voices (realtime or TTS-only probes).
    private let talkers: Set<String>
    /// `llama.cpp` models with no known voices, where `voice` is omitted so the server uses its default.
    private let voicelessLlamaCpp: Set<String>
    private let responsesOnly: Set<String>
    private let windows: [String: Int]
    /// There is a key, and it does not open now. Nothing is sent without it.
    private let shut: Bool
    /// The computer of the person that this is, and where the app has its line.
    private var computer: ComputerId? { ComputerAsServer.id(url) }
    private let desks: ComputerAsServer.Desks

    /// `list` is the last one of this address: what it says about paths and formats counts for every request.
    init(url: String, key: String, roundhouse: Bool = true, name: String = "", accounts: ChatGptAccounts? = nil, list: ModelList? = nil, shut: Bool = false, desks: @escaping ComputerAsServer.Desks = ComputerAsServer.desks) {
        self.desks = desks
        self.url = url; self.key = ServerKey.clean(key); self.shut = shut; self.name = name; self.accounts = accounts
        service = Service.at(url)
        self.roundhouse = roundhouse && service == nil
        let mine = list?.url == url ? list : nil
        bare = service == nil && mine?.bare == true
        talkers = Set(mine?.models.filter(\.speaks).map(\.id) ?? [])
        voicelessLlamaCpp = Set(mine?.models.filter { $0.llamaCpp == true && $0.voices?.isEmpty != false }.map(\.id) ?? [])
        windows = Dictionary(mine?.models.map { ($0.id, $0.window) } ?? [], uniquingKeysWith: { a, _ in a })
        responsesOnly = Set(mine?.models.filter { Wire.onlyResponses($0.wires) }.map(\.id) ?? [])
    }
    private func path(_ job: Job) -> String { service?.paths[job] ?? Self.under(job.paths[0], bare) }
    private static func under(_ path: String, _ bare: Bool) -> String { bare && path.hasPrefix("/v1/") ? String(path.dropFirst(3)) : path }
    private var listPath: String { service?.list ?? Self.under("/v1/models", bare) }
    /// The realtime endpoint follows the chat path's prefix, as on Android.
    var realtimePath: String { RealtimeProbeRules.realtimePath(service?.paths[.chat] ?? Self.under(Job.chat.paths[0], bare)) }

    /// A name of its own. A library's name can get a request refused by a service that tells its clients apart.
    static let agent = "Caboose/\(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0") (iPhone app; https://caboose.roundhouse.is/)"
    /// The session of what belongs to no chat: a look, a key check.
    static let noChat = "caboose"

    /// Nothing of a request or an answer is written to the disk.
    private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.urlCache = nil
        c.httpCookieStorage = nil
        // A model may think for minutes before it says anything.
        c.timeoutIntervalForRequest = 600
        return URLSession(configuration: c, delegate: NoRedirect(), delegateQueue: nil)
    }()

    private func request(_ path: String, intent: String = "interactive", timeout: TimeInterval? = nil, ephemeral: Bool = false) throws -> URLRequest {
        if computer != nil { throw ServerError(kind: .refused, message: "\(name.isEmpty ? "The computer" : name) does not do this yet.", again: true) }
        guard let u = URL(string: url + path) else { throw ServerError(kind: .unreachable, message: "The server address is not valid. Check it in Settings.") }
        if shut { throw ServerError(kind: .refused, code: 401, message: KeyShut.words("key")).by(name) }
        if !ServerKey.fits(key) { throw ServerError(kind: .refused, code: 401, message: ServerKey.bad).by(name) }
        var r = URLRequest(url: u)
        if let timeout { r.timeoutInterval = timeout }
        if !key.isEmpty { r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        if roundhouse { r.setValue(intent, forHTTPHeaderField: "x-roundhouse-intent") }
        if ephemeral { EphemeralHeaders.apply(to: &r, roundhouse: roundhouse) }
        r.setValue(Self.agent, forHTTPHeaderField: "User-Agent")
        // A chat puts its own id here.
        if let h = service?.session { r.setValue(Self.noChat, forHTTPHeaderField: h) }
        return r
    }

    /// A known service has reasons of its own.
    private func explained(_ e: ServerError) async -> ServerError {
        guard let service else { return e.by(name) }
        return await ServiceFault.explain(e, service) { await OpenRouter.account(url, key: key) }
    }

    private func refused(_ resp: URLResponse, _ body: Data) async -> ServerError {
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if service == nil, let to = SameHost.sentOn(resp, base: url) { return ServerError(kind: .refused, code: code, message: "The server sends Caboose on to \(to).").by(name) }
        return await explained(.refused(code, body: body))
    }

    private func send(_ r: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let data: Data, resp: URLResponse
        do { (data, resp) = try await Self.session.data(for: r, hops: SameHost.loose) } catch {
            try Task.checkCancellation()
            throw ServerError.unreachable.by(name)
        }
        guard let http = resp as? HTTPURLResponse else { throw ServerError.unreachable.by(name) }
        guard (200..<300).contains(http.statusCode) else { throw await refused(http, data) }
        return (data, http)
    }

    // MARK: Models

    /// A typed server with no list at the usual place is asked once more without `/v1`, since some keep their endpoints right under the
    /// address. The list then says so.
    func look() async -> Checked {
        if computer != nil { return await ComputerAsServer.look(url, name, desks) }
        if service == .chatGpt { return await account() }
        let c = await listed()
        guard c == .noList || c == .notAServer, service == nil, !bare else { return c }
        if case .listed(var l) = await Server(url: url, key: key, roundhouse: roundhouse, name: name, list: ModelList(url: url, bare: true)).listed() { l.bare = true; return .listed(l) }
        return c
    }

    /// The model list as the server writes it.
    func page() async throws -> String {
        let (data, resp) = try await Self.session.data(for: request(listPath, timeout: 15), hops: SameHost.loose)
        guard (resp as? HTTPURLResponse)?.statusCode == 200 else { throw ServerError(kind: .refused, message: "") }
        return String(decoding: data, as: UTF8.self)
    }
    private func listed() async -> Checked {
        if !ServerKey.fits(key) { return .badKey }
        do {
            let (data, resp) = try await Self.session.data(for: request(listPath, timeout: 15), hops: SameHost.loose)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            switch code {
            // Google says this about a key it does not know.
            case 400 where String(decoding: data, as: UTF8.self).localizedCaseInsensitiveContains("API key not valid"): return .refused
            // Ollama says this to anyone who does not use the name of its own computer. A server that wants a key says so.
            case 403 where key.isEmpty && data.allSatisfy { [0x20, 0x0A, 0x0D].contains($0) }: return .shut
            case 401 where key.isEmpty, 403 where key.isEmpty: return .needsKey
            case 401: return .refused
            case 403: return .forbidden(data)
            case 404, 405: return .noList
            case 200..<300:
                guard let list = await Self.read(data, url) else { return .notAServer }
                if list.models.isEmpty { return .empty }
                if service?.openList == true, let wrong = try await keyCheck() { return wrong }
                guard let service else { return .listed(await HomeReader.read(list) { await page($0, $1) }) }
                if let p = service.pictures, let said = await page(p, nil) { return .listed(list.drawing(said)) }
                return .listed(list)
            default: return .trouble(code)
            }
        } catch {
            let e = error as? URLError
            if e?.code == .cannotFindHost { return .noName }
            // Nothing listens at this port, or it took the call and hung up, as a container does whose program only answers itself. A firewall
            // or a computer that is off says nothing at all.
            return e?.code == .networkConnectionLost || e?.userInfo["_kCFStreamErrorCodeKey"] as? Int == Int(ECONNREFUSED) ? .shut : .noAnswer
        }
    }

    // MARK: A program on one's own computer

    /// A page beside the API, or nil when it is not there.
    private func page(_ path: String, _ ask: JSON?) async -> String? {
        guard var r = try? request(path, timeout: 10) else { return nil }
        if let ask { r.httpMethod = "POST"; r.setValue("application/json", forHTTPHeaderField: "Content-Type"); r.httpBody = Data(ask.encoded.utf8) }
        return (try? await send(r)).map { String(decoding: $0.0, as: UTF8.self) }
    }
    /// The program behind a server that lists no models yet.
    func program() async -> HomeProgram? { await HomeReader.empty { await page($0, $1) } }
    /// The models a program has loaded and the window of each, or nil when it does not say. Throws when no answer comes within `seconds`.
    func running(_ p: HomeProgram, within seconds: TimeInterval) async throws -> [String: Int]? {
        do { return HomeReader.loaded(String(decoding: try await send(request(HomeReader.status(p), timeout: seconds)).0, as: UTF8.self)) } catch let e as ServerError where e.kind == .refused { return nil }
    }
    /// Loads a model. It is sent only as a part of a message, because it can take minutes and all the memory of the computer.
    func start(_ p: HomeProgram, _ model: String) async throws {
        let (path, body) = HomeReader.load(p, model)
        do { _ = try await post(path, body, timeout: 600) } catch let e as ServerError where e.kind == .refused && ![401, 403].contains(e.code) {
            throw ServerError(kind: .refused, code: e.code, message: "\(p.label) could not start \(model)." + Reason.quote(e.said), said: e.said)
        }
    }
    /// Throws when Ollama has no room for this chat. Any other trouble is left to the request that follows.
    func fits(_ ask: ChatRequest) async throws {
        let (path, body) = HomeReader.fits(ask)
        do { _ = try await post(path, body, timeout: 600) } catch let e as ServerError { if e.tooLong { throw e } }
    }

    /// A long list takes a moment, so it is read beside the screen.
    @concurrent private static func read(_ data: Data, _ url: String) async -> ModelList? { ModelList.parse(data, url: url) }

    /// For a service whose list says nothing about the key: nil when the key is good, else what is wrong with it. It asks for what costs
    /// nothing: the account at OpenRouter, the usage page of a plan, elsewhere an answer from no model at all. Only a clear no counts.
    private func keyCheck() async throws -> Checked? {
        if key.isEmpty { return .needsKey }
        if service == .openRouter { return await OpenRouter.account(url, key: key).signedOut ? .refused : nil }
        let code: Int?
        if let usage = service?.usage {
            let (data, resp) = try await Self.session.data(for: request(usage, timeout: 15), hops: SameHost.loose)
            code = (resp as? HTTPURLResponse)?.statusCode
            if code == 403 { return KeyReason.placed(String(decoding: data, as: UTF8.self)) ? .notAllowed(Reason.quote(ServerError.refused(403, body: data).said)) : .noPlan }
        } else {
            var r = try request(path(.chat), timeout: 15)
            r.httpMethod = "POST"; r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.httpBody = Data(#"{"model":"","messages":[]}"#.utf8)
            code = (try await Self.session.data(for: r, hops: SameHost.loose).1 as? HTTPURLResponse)?.statusCode
        }
        return code == 401 ? .refused : nil
    }

    enum ProbeOutcome { case ok, refused, failed }
    /// One short word to [model], saying only whether it answered, the key was refused, or it failed.
    func probe(_ model: String) async -> ProbeOutcome {
        let ask = ChatRequest(model: model, messages: [.obj(("role", .string("user")), ("content", .string("OK")))], session: "test", maxOut: 16, timeout: 60)
        var said = false
        do {
            for try await e in chat(ask) { switch e { case .text, .reasoning: said = true; default: break } }
            return said ? .ok : .failed
        } catch let e as ServerError where e.kind == .refused && e.code == 401 { return .refused
        } catch { return .failed }
    }

    /// Sends one fixed line to a model whose name was typed. Nil when it answered, else why not.
    func test(_ model: String) async -> String? {
        let ask = ChatRequest(model: model, messages: [.obj(("role", .string("user")), ("content", .string("OK")))], session: "test", maxOut: 16)
        var said = false
        do {
            for try await e in chat(ask) { switch e { case .text, .reasoning: said = true; default: break } }
            return said ? nil : "Its answer was not a chat reply."
        } catch { return said ? nil : error.told("It did not answer.") }
    }

    /// A short answer to a side question, or nil when none came within `seconds`.
    func ask(_ model: String, _ system: String, _ text: String, session: String, seconds: Double) async -> String? {
        let ask = ChatRequest(model: model, messages: [Prompt.message(.system, system), Prompt.message(.user, text)], session: session, maxOut: 1_024, aside: true)
        return await first(within: .seconds(seconds)) { () -> String? in
            var said = ""
            do { for try await e in chat(ask) { said.collect(e) } } catch { return nil }
            return said
        } ?? nil
    }

    /// The voices, and what each speaks where the server says it.
    func voices() async -> [(id: String, languages: [String])] { service == nil ? await named(Self.under("/v1/audio/voices", bare)) : [] }
    /// The voices that llama.cpp names for a model that speaks, which its list of models leaves out. Empty when it names none.
    func voices(of model: String) async -> [String] {
        guard service == nil, let id = model.addingPercentEncoding(withAllowedCharacters: .alphanumerics) else { return [] }
        return await named("/props?model=\(id)").map(\.id)
    }
    private func named(_ path: String) async -> [(id: String, languages: [String])] {
        guard let r = try? request(path, timeout: 15), let (data, _) = try? await send(r),
              let root = try? JSONSerialization.jsonObject(with: data) else { return [] }
        let o = root as? [String: Any]
        let rows = (o?["voices"] ?? o?["data"] ?? root) as? [Any] ?? []
        return rows.compactMap { r in
            let o = r as? [String: Any]
            return (r as? String ?? o?["id"] as? String ?? o?["name"] as? String).map { ($0, o?["languages"] as? [String] ?? (o?["language"] as? String).map { [$0] } ?? []) }
        }
    }

    // MARK: Chat

    func chat(_ asked: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        var ask = asked
        if ask.aside, let words = ask.maxOut { ask.maxOut = Budget.roomy(words, window: windows[ask.model] ?? 0) }
        return AsyncThrowingStream { [ask] out in
            let task = Task {
                var started = false, spoke = false
                var signs = SameSignGuard()
                func send(_ e: ChatEvent) throws {
                    started = true
                    if e == .unsaid { signs = SameSignGuard(); spoke = false }
                    let trips: Bool
                    switch e {
                    case .text(let t): trips = signs.add(t); spoke = spoke || !t.isBlank
                    case .calls: trips = signs.end(); spoke = true
                    case .done(let finish, _):
                        trips = signs.end()
                        if ask.aside, finish == "length", !spoke { throw ServerError.unspoken }
                    default: trips = false
                    }
                    if trips {
                        out.yield(.unsaid)
                        throw SameSignFault()
                    }
                    out.yield(e)
                }
                do {
                    if let computer { try await asks(computer, ask, send); out.finish(); return }
                    if service == .chatGpt { try await responses(ask, send); out.finish(); return }
                    if responsesOnly.contains(ask.model) { try await answers(ask, send); out.finish(); return }
                    do { try await once(ask, send) } catch let e as ServerError where e.kind != .refused && !started {
                        // Nothing was shown yet, so one more try costs nothing the user can see.
                        try await once(ask, send)
                    }
                    out.finish()
                } catch { out.finish(throwing: error) }
            }
            out.onTermination = { _ in task.cancel() }
        }
    }

    // MARK: A computer of the person

    /// A question to a computer of the person. This is the one place where one leaves, so here it gets its id, and `ComputerDesk.ask` takes up what
    /// a lost line left behind. Nothing above sends it again by itself, see `ComputerAsServer.fault`.
    private func asks(_ id: ComputerId, _ ask: ChatRequest, _ emit: (ChatEvent) throws -> Void) async throws {
        guard let desk = await desks(id) else { throw ServerError(kind: .unreachable, message: ComputerWords.notConnected(name)) }
        let use: AskFor = switch ask.intent { case "batch": .task; case "background": .small; case ChatRequest.warm: .warm; default: .question }
        let (pieces, line) = AsyncStream.makeStream(of: Data.self), question = ask.fields(marks: false), called = name
        let work = Task { @MainActor in
            defer { line.finish() }
            return await desk.ask(RequestId.new(), question, for: use) { line.yield($0) }
        }
        try await withTaskCancellationHandler {
            var stream = ChatStream(), came = Data(), words = false
            func heard(_ e: ChatEvent) throws { switch e { case .usage(let u): CostMeter.current?.add(u.cost); case .done: break; default: words = true }; try emit(e) }
            do {
                for await piece in pieces {
                    Silence.current?.heard()
                    came.append(piece)
                    while let end = came.firstIndex(of: 10) {
                        try stream.read(String(decoding: came[..<end], as: UTF8.self)).forEach(heard)
                        came = Data(came[came.index(after: end)...])
                    }
                }
            } catch {
                // What is wrong with an answer is no fault of the line, and nobody waits for the rest.
                work.cancel()
                guard var e = error as? ServerError else { throw error }
                try stream.rest(lost: true).forEach(emit)
                e = e.by(called); e.again = true
                throw e
            }
            var end = await work.value
            try Task.checkCancellation()
            if words, case .not(let said, let refusal, let had, _) = end { end = .not(said, refusal, had: had) }
            if let fault = await ComputerAsServer.fault(end, called) { try stream.rest(lost: true).forEach(emit); throw fault }
            if !came.isEmpty { try stream.read(String(decoding: came, as: UTF8.self)).forEach(heard) }
            try stream.rest().forEach(emit)
            for e in try stream.close() {
                if case .done(let finish, let by) = e {
                    let current = await MainActor.run { ComputerAsServer.currentName(desk, fallback: called) }
                    try emit(.done(finish: finish, model: ComputerAsServer.signed(by, current)))
                } else { try emit(e) }
            }
        } onCancel: { work.cancel() }
    }

    // MARK: A ChatGPT plan

    /// The models of the account that signed in.
    private func account() async -> Checked {
        do {
            let (bytes, http) = try await signed { var r = $0; r.url = r.url?.appending(path: Service.chatGpt.list); r.timeoutInterval = 15; return r }
            guard (200..<300).contains(http.statusCode) || http.statusCode == 403 else { return http.statusCode == 401 ? .refused : .trouble(http.statusCode) }
            var body = Data()
            for try await b in bytes { body.append(b) }
            if http.statusCode == 403 { return .forbidden(body) }
            guard let l = ChatGpt.list(String(decoding: body, as: UTF8.self), url: url) else { return .notAServer }
            return l.models.isEmpty ? .empty : .listed(l)
        } catch let e as ServerError where e.kind == .refused { return e.service == .later ? .trouble(e.code) : .needsKey } catch { return .noAnswer }
    }

    /// Sends a request with the token of the plan, and once more with another one when OpenAI refuses the first. It carries no header that
    /// says more than that.
    private func signed(_ make: (URLRequest) -> URLRequest) async throws -> (URLSession.AsyncBytes, HTTPURLResponse) {
        guard let accounts, let api = URL(string: Service.chatGpt.api) else { throw ChatGptFault.signedOut }
        func send(_ token: String) async throws -> (URLSession.AsyncBytes, HTTPURLResponse) {
            var r = make(URLRequest(url: api))
            r.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
            do {
                let (bytes, resp) = try await Self.session.bytes(for: r, delegate: ChatGpt.Stay())
                if let http = resp as? HTTPURLResponse { return (bytes, http) }
            } catch { try Task.checkCancellation() }
            throw ServerError.unreachable.by(name.isEmpty ? ChatGpt.name : name)
        }
        let token = try await accounts.token(url)
        try Task.checkCancellation()
        let first = try await send(token)
        guard first.1.statusCode == 401, let other = try await accounts.other(url, than: token) else { return first }
        first.0.task.cancel()
        return try await send(other)
    }

    /// Work that nobody waits for leaves a plan alone that was used up, until a person had an answer again or ten minutes are over.
    private static let spent = Mutex<[String: (at: Date, why: ServerError)]>([:])
    private static let rest: TimeInterval = 600

    private func responses(_ ask: ChatRequest, _ emit: (ChatEvent) throws -> Void) async throws {
        if ask.intent != "interactive", let s = Self.spent.withLock({ $0[url] }), s.at.distance(to: .now) < Self.rest { throw s.why }
        var begun = false, waits = Self.waits[...], again = true
        while true {
            do {
                try await answer(ask) { begun = true; try emit($0) }
                Self.spent.withLock { $0[url] = nil }
                return
            } catch let e as ServerError {
                if e.service == .usage { Self.spent.withLock { $0[url] = (.now, e) } }
                if begun { throw e }
                if e.service == .later, let wait = waits.popFirst() { try await Task.sleep(for: wait) } else if again, e.service == nil, e.kind != .refused || e.code >= 500 { again = false } else { throw e }
            }
        }
    }
    /// How long to wait before each new try when ChatGPT cannot say whether it may answer.
    @TaskLocal static var waits: [Duration] = [.seconds(1), .seconds(4)]

    private func answer(_ ask: ChatRequest, _ emit: (ChatEvent) throws -> Void) async throws {
        var model = ask.model
        if model == Job.chat.usual {
            // Nobody has chosen and no list has come yet. The first model of the list is the one to begin with. A sign-in that ended says so first.
            _ = try await accounts?.token(url)
            guard case .listed(let l) = await account(), let m = l.models.first?.id else { throw ServerError.unreachable.by(ChatGpt.name) }
            model = m
        }
        let body = Data(ResponsesBody.of(model, ask.messages, tools: ask.tools, choice: ask.toolChoice).encoded.utf8)
        let (bytes, http) = try await signed {
            var r = $0
            r.url = r.url?.appending(path: ResponsesBody.path); r.httpMethod = "POST"; r.httpBody = body
            r.setValue("application/json", forHTTPHeaderField: "Content-Type"); r.setValue("text/event-stream", forHTTPHeaderField: "Accept")
            if ask.ephemeral { EphemeralHeaders.apply(to: &r, roundhouse: false) }
            return r
        }
        let request = http.value(forHTTPHeaderField: "x-request-id")
        if !(200..<300).contains(http.statusCode) {
            var body = Data()
            do { for try await b in bytes { body.append(b); if body.count > 20_000 { break } } } catch { try Task.checkCancellation() }
            let text = String(decoding: body, as: UTF8.self), o = JSON.parse(text), e = o?["error"] ?? o?["detail"]
            throw ChatGptFault.of(http.statusCode, e, said: e?["message"]?.text ?? e?.text ?? (o == nil ? text : ""), request: request)
        }
        var reader = ResponsesReader()
        do {
            for try await line in bytes.lines { for e in reader.take(line) { try emit(e) }; if reader.end != nil { break } }
        } catch is SameSignFault { bytes.task.cancel(); throw SameSignFault() } catch { try Task.checkCancellation(); throw ServerError.lost }
        try Task.checkCancellation()
        switch reader.end {
        case .whole, .short: return
        case .failed(let e, let said): throw ChatGptFault.of(0, e, said: said, request: request)
        case .broken, nil: throw ServerError.lost
        }
    }

    /// `once` for a model that its server's list says it serves only in the Responses format, with a key.
    private func answers(_ ask: ChatRequest, _ emit: (ChatEvent) throws -> Void) async throws {
        var r = try request(service?.responses ?? path(.chat).replacing(/chat\/completions$/, with: "responses"), intent: ask.intent, ephemeral: ask.ephemeral)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        if roundhouse { r.setValue(ask.session, forHTTPHeaderField: "x-roundhouse-session") }
        if let h = service?.session { r.setValue(ask.session, forHTTPHeaderField: h) }
        r.httpBody = Data(ResponsesBody.of(ask.model, ask.messages, tools: ask.tools, choice: ask.toolChoice, grouped: false).encoded.utf8)
        let bytes: URLSession.AsyncBytes, resp: URLResponse
        do { (bytes, resp) = try await Self.session.bytes(for: r, hops: SameHost.loose) } catch {
            try Task.checkCancellation()
            throw ServerError.unreachable.by(name)
        }
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        if !(200..<300).contains(code) {
            var body = Data()
            for try await b in bytes { body.append(b); if body.count > 20_000 { break } }
            throw await refused(resp, body)
        }
        var reader = ResponsesReader()
        do {
            for try await line in bytes.lines { Silence.current?.heard(); for e in reader.take(line) { try emit(e) }; if reader.end != nil { break } }
        } catch is SameSignFault { bytes.task.cancel(); throw SameSignFault() } catch { try Task.checkCancellation(); throw ServerError.lost.by(name) }
        try Task.checkCancellation()
        switch reader.end {
        case .whole, .short: return
        case .failed(let e, let said): throw await explained(e == .null ? .refused(0, said) : .refused(0, error: e))
        case .broken, nil: throw ServerError.lost.by(name)
        }
    }

    private func once(_ ask: ChatRequest, _ emit: (ChatEvent) throws -> Void) async throws {
        if ask.model.isEmpty { throw Job.chat.unnamed }
        var r = try request(path(.chat), intent: ask.intent, timeout: ask.timeout, ephemeral: ask.ephemeral)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        if roundhouse { r.setValue(ask.session, forHTTPHeaderField: "x-roundhouse-session") }
        if let h = service?.session { r.setValue(ask.session, forHTTPHeaderField: h) }
        r.httpBody = Data(ask.body(marks: CacheMarks.wanted(service, ask.model)).utf8)
        let bytes: URLSession.AsyncBytes, resp: URLResponse
        do { (bytes, resp) = try await Self.session.bytes(for: r, hops: SameHost.loose) } catch {
            try Task.checkCancellation()
            throw ServerError.unreachable.by(name)
        }
        let http = resp as? HTTPURLResponse
        let code = http?.statusCode ?? 0
        if !(200..<300).contains(code) {
            var body = Data()
            for try await b in bytes { body.append(b); if body.count > 20_000 { break } }
            throw await refused(resp, body)
        }
        var stream = ChatStream(served: http?.value(forHTTPHeaderField: "x-roundhouse-served-model"))
        do {
            for try await line in bytes.lines {
                Silence.current?.heard()
                for e in try stream.read(line) { if case .usage(let u) = e { CostMeter.current?.add(u.cost) }; try emit(e) }
                if stream.ended { break }
            }
        } catch is SameSignFault { bytes.task.cancel(); throw SameSignFault() } catch {
            try Task.checkCancellation()
            try stream.rest(lost: true).forEach(emit)
            throw await explained(error as? ServerError ?? .lost)
        }
        try stream.rest().forEach(emit)
        try stream.close().forEach(emit)
    }

    // MARK: Pictures and speech

    func post(_ path: String, _ body: JSON, timeout: TimeInterval, intent: String = "interactive") async throws -> (Data, HTTPURLResponse) {
        var r = try request(path, intent: intent, timeout: timeout)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data(body.encoded.utf8)
        return try await send(r)
    }

    /// The same as a form, with a file behind the fields.
    private func form(_ path: String, _ fields: [(String, String)], _ files: [(name: String, as: String, type: String, data: Data)] = [], timeout: TimeInterval) async throws -> Data {
        let mark = "caboose-\(UUID().uuidString)"
        var body = Data()
        func say(_ s: String) { body.append(Data(s.utf8)) }
        for (name, value) in fields { say("--\(mark)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n") }
        for file in files {
            say("--\(mark)\r\nContent-Disposition: form-data; name=\"\(file.name)\"; filename=\"\(file.as)\"\r\nContent-Type: \(file.type)\r\n\r\n")
            body.append(file.data); say("\r\n")
        }
        say("--\(mark)--\r\n")
        var r = try request(path, timeout: timeout)
        r.httpMethod = "POST"
        r.setValue("multipart/form-data; boundary=\(mark)", forHTTPHeaderField: "Content-Type")
        r.httpBody = body
        return try await send(r).0
    }

    func image(_ prompt: String, model: String, seed: Int? = nil) async throws -> Data {
        if model.isEmpty { throw Job.images.unnamed }
        var ask: [JSON.Field] = [.init("model", .string(model)), .init("prompt", .string(prompt))]
        // The sizes differ from model to model there.
        if service != .openRouter { ask += [.init("size", .string("1024x1024")), .init("n", .int(1)), .init("response_format", .string("b64_json"))] }
        if let seed { ask.append(.init("seed", .int(seed))) }
        return try picture(await post(path(.images), .object(ask), timeout: 600).0)
    }
    /// Changes the first of `pictures` as `words` say, with the others used for it. The size is left out, so the server keeps the shape of the picture.
    func edit(_ pictures: [Data], _ words: String, model: String, seed: Int? = nil) async throws -> Data {
        func jpeg(_ d: Data) -> Bool { d.starts(with: [0xFF, 0xD8]) }
        func type(_ d: Data) -> String { jpeg(d) ? "image/jpeg" : "image/png" }
        if service == .openRouter {
            let images = pictures.map { JSON.obj(("type", .string("image_url")), ("image_url", .obj(("url", .string("data:\(type($0));base64,\($0.base64EncodedString())"))))) }
            let ask: [JSON.Field] = [.init("model", .string(model)), .init("prompt", .string(words))] + (seed.map { [.init("seed", .int($0))] } ?? []) + [.init("input_references", .array(images))]
            return try self.picture(await post(edits, .object(ask), timeout: 600).0)
        }
        let fields = [("model", model), ("prompt", words), ("n", "1"), ("response_format", "b64_json")] + (seed.map { [("seed", "\($0)")] } ?? [])
        return try self.picture(await form(edits, fields, pictures.map { (pictures.count > 1 ? "image[]" : "image", jpeg($0) ? "image.jpg" : "image.png", type($0), $0) }, timeout: 600))
    }
    /// What the place for changes answers to a request that holds no picture, 0 when nothing answers.
    func editProbe(_ model: String) async -> Int {
        do { _ = try await form(edits, [("model", model)], timeout: 8); return 200 } catch { return (error as? ServerError)?.code ?? 0 }
    }
    private var edits: String { service?.edits ?? Self.under("/v1/images/edits", bare) }
    private func picture(_ data: Data) throws -> Data {
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        CostMeter.current?.add(((o?["usage"] as? [String: Any])?["cost"] as? NSNumber)?.doubleValue)
        guard let o, let b64 = (o["data"] as? [[String: Any]])?.first?["b64_json"] as? String,
              let picture = Data(base64Encoded: b64, options: .ignoreUnknownCharacters), !picture.isEmpty else {
            throw ServerError(kind: .refused, message: "The server sent no picture.")
        }
        return picture
    }

    /// Opens a 16-bit mono PCM stream and its sample rate. Bounded buffer with task backpressure.
    func speechStream(_ text: String, model: String, voice: String) async throws -> SpeechStream {
        if model.isEmpty { throw Job.speak.unnamed }
        let who: [JSON.Field] = voice.isEmpty || voicelessLlamaCpp.contains(model) ? [] : [.init("voice", .string(voice))]
        let body = JSON.object([.init("model", .string(model)), .init("input", .string(text))] + who + [.init("response_format", .string("pcm"))]
            // llama.cpp makes the whole sound first unless it is asked for a stream.
            + (talkers.contains(model) ? [.init("stream", .bool(true)), .init("stream_format", .string("audio"))] : []))
        var r = try request(path(.speak), timeout: 120)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data(body.encoded.utf8)
        let delegate: SpeechDelegate, outcome: SpeechDelegate.HeadOutcome
        do {
            (delegate, outcome) = try await Self.session.chain(r, SameHost.loose) { r, stop in
                let d = SpeechDelegate(stop)
                return (d, try await d.start(r, on: Self.session))
            }
        } catch {
            try Task.checkCancellation()
            throw ServerError.unreachable.by(name)
        }
        switch outcome {
        case .refused(let http, let data):
            throw await refused(http, data)
        case .ok(let http):
            let rate = http.value(forHTTPHeaderField: "x-roundhouse-sample-rate").flatMap(Double.init) ?? 24_000
            let serverName = name
            return SpeechStream(rate: rate, next: {
                do { return try await delegate.next() }
                catch {
                    try Task.checkCancellation()
                    throw ServerError.unreachable.by(serverName)
                }
            }, cancel: { delegate.cancel() })
        }
    }

    /// 16-bit mono PCM and its sample rate. A voice without a name is left to the server.
    func speech(_ text: String, model: String, voice: String) async throws -> Sound {
        let stream = try await speechStream(text, model: model, voice: voice)
        defer { stream.cancel() }
        var data = Data()
        while let chunk = try await stream.next() {
            try Task.checkCancellation()
            data.append(chunk)
        }
        return (data, stream.rate)
    }

    func transcribe(wav: Data, model: String, language: String? = nil) async throws -> String {
        if model.isEmpty { throw Job.hear.unnamed }
        var fields = [("model", model), ("response_format", "json")]
        if let lang = language.flatMap(Who.primaryLanguage) { fields.append(("language", lang)) }
        let data = try await form(path(.hear), fields, [("file", "speech.wav", "audio/wav", wav)], timeout: 120)
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        return (o?["text"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

private nonisolated final class SpeechDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private static let highWater = 64 * 1024
    private static let lowWater = 32 * 1024
    private static let maxError = 20_000

    enum HeadOutcome: Sendable {
        case ok(HTTPURLResponse)
        case refused(HTTPURLResponse, Data)
    }

    private let stop: HeldRedirect
    private let lock = NSLock()
    private var task: URLSessionDataTask?
    private var head: CheckedContinuation<HeadOutcome, Error>?
    private var errorResp: HTTPURLResponse?
    private var errorBody = Data()
    private var chunks: [Data] = []
    private var buffered = 0
    private var suspended = false
    private var done = false
    private var fault: Error?
    private var waiter: CheckedContinuation<Data?, Error>?

    init(_ stop: HeldRedirect) { self.stop = stop }

    func start(_ request: URLRequest, on session: URLSession) async throws -> HeadOutcome {
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                let t = session.dataTask(with: request)
                t.delegate = self
                let go: Bool = lock.withLock {
                    if done { return false }
                    task = t
                    head = c
                    return true
                }
                if go { t.resume() } else { c.resume(throwing: CancellationError()) }
            }
        } onCancel: {
            self.cancel()
        }
    }

    func next() async throws -> Data? {
        try Task.checkCancellation()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                var resumeTask: URLSessionDataTask?
                let immediate: Result<Data?, Error>? = lock.withLock {
                    if !chunks.isEmpty {
                        let first = chunks.removeFirst()
                        buffered -= first.count
                        if suspended, buffered <= Self.lowWater {
                            suspended = false
                            resumeTask = task
                        }
                        return .success(first)
                    }
                    if done {
                        let f = fault
                        fault = nil
                        return f.map { .failure($0) } ?? .success(nil)
                    }
                    waiter = c
                    return nil
                }
                resumeTask?.resume()
                if let immediate { c.resume(with: immediate) }
            }
        } onCancel: {
            self.cancel()
        }
    }

    func cancel() {
        let (t, h, w): (URLSessionDataTask?, CheckedContinuation<HeadOutcome, Error>?, CheckedContinuation<Data?, Error>?) = lock.withLock {
            done = true
            chunks.removeAll()
            buffered = 0
            suspended = false
            defer { task = nil; head = nil; waiter = nil }
            return (task, head, waiter)
        }
        t?.cancel()
        h?.resume(throwing: CancellationError())
        w?.resume(throwing: CancellationError())
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        stop.urlSession(session, task: task, willPerformHTTPRedirection: response, newRequest: newRequest, completionHandler: completionHandler)
    }
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        guard let http = response as? HTTPURLResponse else {
            let h = lock.withLock { done = true; defer { head = nil; task = nil }; return head }
            completionHandler(.cancel)
            h?.resume(throwing: ServerError.unreachable)
            return
        }
        if (200..<300).contains(http.statusCode) {
            let h = lock.withLock {
                if done { return nil as CheckedContinuation<HeadOutcome, Error>? }
                defer { head = nil }
                return head
            }
            if let h {
                h.resume(returning: .ok(http))
                completionHandler(.allow)
            } else {
                completionHandler(.cancel)
            }
        } else {
            let cancelled = lock.withLock {
                if done { return true }
                errorResp = http
                return false
            }
            completionHandler(cancelled ? .cancel : .allow)
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        var waiterToResume: CheckedContinuation<Data?, Error>?
        var shouldCancel = false
        var shouldSuspend = false
        lock.withLock {
            if errorResp != nil {
                let room = Self.maxError - errorBody.count
                if room > 0 { errorBody.append(data.prefix(room)) }
                if errorBody.count >= Self.maxError { shouldCancel = true }
                return
            }
            if done { return }
            if let w = waiter {
                waiter = nil
                waiterToResume = w
            } else {
                chunks.append(data)
                buffered += data.count
                if buffered >= Self.highWater, !suspended {
                    suspended = true
                    shouldSuspend = true
                }
            }
        }
        if shouldCancel { dataTask.cancel() }
        if shouldSuspend { dataTask.suspend() }
        waiterToResume?.resume(returning: data)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        enum Finish {
            case headOk(CheckedContinuation<HeadOutcome, Error>, HeadOutcome)
            case headErr(CheckedContinuation<HeadOutcome, Error>, Error)
            case body(CheckedContinuation<Data?, Error>, Result<Data?, Error>)
            case none
        }
        let finish: Finish = lock.withLock {
            self.task = nil
            if let errHttp = errorResp, let h = head {
                head = nil
                done = true
                return .headOk(h, .refused(errHttp, errorBody))
            }
            if let h = head {
                head = nil
                done = true
                return .headErr(h, error ?? ServerError.unreachable)
            }
            done = true
            if let w = waiter {
                waiter = nil
                return .body(w, error.map { .failure($0) } ?? .success(nil))
            }
            if let error { fault = error }
            return .none
        }
        switch finish {
        case .headOk(let h, let out): h.resume(returning: out)
        case .headErr(let h, let err): h.resume(throwing: err)
        case .body(let w, let res): w.resume(with: res)
        case .none: break
        }
    }
}

/// A 16-bit mono PCM stream whose bytes arrive as the server makes them.
/// Calling `cancel()` stops the underlying request from any thread.
nonisolated final class SpeechStream: @unchecked Sendable {
    let rate: Double
    private let pull: @Sendable () async throws -> Data?
    private let stop: @Sendable () -> Void

    init(rate: Double, next: @escaping @Sendable () async throws -> Data?, cancel: @escaping @Sendable () -> Void) {
        self.rate = rate
        self.pull = next
        self.stop = cancel
    }

    static func fixed(_ sound: Sound) -> SpeechStream {
        let box = Mutex<Data?>(sound.pcm)
        return SpeechStream(
            rate: sound.rate,
            next: { box.withLock { defer { $0 = nil }; return $0 } },
            cancel: { box.withLock { $0 = nil } }
        )
    }

    func next() async throws -> Data? { try await pull() }
    func cancel() { stop() }
}
