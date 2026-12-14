import Foundation

nonisolated struct ChatRequest: Sendable {
    var model: String, messages: [JSON], tools: [JSON] = [], toolChoice = "auto", session: String, maxOut: Int?
    /// What a Roundhouse lets go first.
    var intent = "interactive"

    var body: String { body(marks: false) }
    /// `marks` asks the prompt cache of a Claude model to keep what the next turn sends again.
    func body(marks: Bool) -> String {
        var f: [JSON.Field] = [
            .init("model", .string(model)), .init("messages", .array(marks ? CacheMarks.mark(messages) : messages)), .init("stream", .bool(true)),
            .init("stream_options", .obj(("include_usage", .bool(true)))),
        ]
        if let maxOut { f.append(.init("max_tokens", .int(maxOut))) }
        if !tools.isEmpty { f += [.init("tools", .array(tools)), .init("tool_choice", .string(toolChoice))] }
        if marks, CacheMarks.rounds(messages) { f.append(CacheMarks.field) }
        return JSON.object(f).encoded
    }
}

/// The part of a server the turn loop needs, so a test can stand in for it.
nonisolated protocol ChatBackend: Sendable {
    func chat(_ request: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error>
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
    /// The computer is there and no program listens, or one answers only its own computer.
    case shut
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

    init(url: String, key: String, roundhouse: Bool = true, name: String = "") {
        self.url = url; self.key = key; self.name = name
        service = Service.at(url)
        self.roundhouse = roundhouse && service == nil
    }
    private func path(_ job: Job) -> String { service?.paths[job] ?? job.paths[0] }

    /// Nothing of a request or an answer is written to the disk.
    private static let session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.urlCache = nil
        c.httpCookieStorage = nil
        // A model may think for minutes before it says anything.
        c.timeoutIntervalForRequest = 600
        return URLSession(configuration: c)
    }()

    private func request(_ path: String, intent: String = "interactive", timeout: TimeInterval? = nil) throws -> URLRequest {
        guard let u = URL(string: url + path) else { throw ServerError(kind: .unreachable, message: "The server address is not valid. Check it in Settings.") }
        var r = URLRequest(url: u)
        if let timeout { r.timeoutInterval = timeout }
        if !key.isEmpty { r.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization") }
        if roundhouse { r.setValue(intent, forHTTPHeaderField: "x-roundhouse-intent") }
        return r
    }

    /// A known service has reasons of its own.
    private func explained(_ e: ServerError) async -> ServerError {
        guard let service else { return e.by(name) }
        return await ServiceFault.explain(e, service) { await OpenRouter.account(url, key: key) }
    }

    private func send(_ r: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let data: Data, resp: URLResponse
        do { (data, resp) = try await Self.session.data(for: r) } catch {
            try Task.checkCancellation()
            throw ServerError.unreachable.by(name)
        }
        guard let http = resp as? HTTPURLResponse else { throw ServerError.unreachable.by(name) }
        guard (200..<300).contains(http.statusCode) else { throw await explained(.refused(http.statusCode, body: data)) }
        return (data, http)
    }

    // MARK: Models

    func look() async -> Checked {
        do {
            let (data, resp) = try await Self.session.data(for: request(service?.list ?? "/v1/models", timeout: 15))
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            switch code {
            // Google says this about a key it does not know.
            case 400 where String(decoding: data, as: UTF8.self).localizedCaseInsensitiveContains("API key not valid"): return .refused
            // Ollama says this to anyone who does not use the name of its own computer. A server that wants a key says so.
            case 403 where key.isEmpty && data.allSatisfy { [0x20, 0x0A, 0x0D].contains($0) }: return .shut
            case 401, 403: return key.isEmpty ? .needsKey : .refused
            case 404, 405: return .noList
            case 200..<300:
                guard let list = await Self.read(data, url) else { return .notAServer }
                if list.models.isEmpty { return .empty }
                if service?.openList == true, try await !keyIsGood() { return key.isEmpty ? .needsKey : .refused }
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

    /// For a service whose list says nothing about the key. It asks for what costs nothing: the account at OpenRouter, elsewhere an answer
    /// from no model at all. Only a clear no counts.
    private func keyIsGood() async throws -> Bool {
        if key.isEmpty { return false }
        if service == .openRouter { return await !OpenRouter.account(url, key: key).signedOut }
        var r = try request(path(.chat), timeout: 15)
        r.httpMethod = "POST"; r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data(#"{"model":"","messages":[]}"#.utf8)
        return (try await Self.session.data(for: r).1 as? HTTPURLResponse)?.statusCode != 401
    }

    /// Sends one fixed line to a model whose name was typed. Nil when it answered, else why not.
    func test(_ model: String) async -> String? {
        let ask = ChatRequest(model: model, messages: [.obj(("role", .string("user")), ("content", .string("Reply with OK")))], session: "test", maxOut: 16)
        var said = false
        do {
            for try await e in chat(ask) { switch e { case .text, .reasoning: said = true; default: break } }
            return said ? nil : "Its answer was not a chat reply."
        } catch { return said ? nil : error.told("It did not answer.") }
    }

    /// A short answer to a side question, or nil when none came within `seconds`.
    func ask(_ model: String, _ system: String, _ text: String, session: String, seconds: Double) async -> String? {
        let ask = ChatRequest(model: model, messages: [Prompt.message(.system, system), Prompt.message(.user, text)], session: session, maxOut: 1_024)
        return await first(within: .seconds(seconds)) { () -> String? in
            var said = ""
            do { for try await e in chat(ask) { said.collect(e) } } catch { return nil }
            return said
        } ?? nil
    }

    func voices() async -> [String] {
        guard service == nil, let r = try? request("/v1/audio/voices", timeout: 15), let (data, _) = try? await send(r),
              let root = try? JSONSerialization.jsonObject(with: data) else { return [] }
        let o = root as? [String: Any]
        let rows = (o?["voices"] ?? o?["data"] ?? root) as? [Any] ?? []
        return rows.compactMap { $0 as? String ?? ($0 as? [String: Any])?["id"] as? String ?? ($0 as? [String: Any])?["name"] as? String }
    }

    // MARK: Chat

    func chat(_ ask: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        AsyncThrowingStream { out in
            let task = Task {
                var started = false
                do {
                    do { try await once(ask) { started = true; out.yield($0) } } catch let e as ServerError where e.kind != .refused && !started {
                        // Nothing was shown yet, so one more try costs nothing the user can see.
                        try await once(ask) { out.yield($0) }
                    }
                    out.finish()
                } catch { out.finish(throwing: error) }
            }
            out.onTermination = { _ in task.cancel() }
        }
    }

    private func once(_ ask: ChatRequest, _ emit: (ChatEvent) -> Void) async throws {
        if ask.model.isEmpty { throw Job.chat.unnamed }
        var r = try request(path(.chat), intent: ask.intent)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        if roundhouse { r.setValue(ask.session, forHTTPHeaderField: "x-roundhouse-session") }
        r.httpBody = Data(ask.body(marks: CacheMarks.wanted(service, ask.model)).utf8)
        let bytes: URLSession.AsyncBytes, resp: URLResponse
        do { (bytes, resp) = try await Self.session.bytes(for: r) } catch {
            try Task.checkCancellation()
            throw ServerError.unreachable.by(name)
        }
        let http = resp as? HTTPURLResponse
        let code = http?.statusCode ?? 0
        if !(200..<300).contains(code) {
            var body = Data()
            for try await b in bytes { body.append(b); if body.count > 20_000 { break } }
            throw await explained(.refused(code, body: body))
        }
        var stream = ChatStream(served: http?.value(forHTTPHeaderField: "x-roundhouse-served-model"))
        do {
            for try await line in bytes.lines {
                for e in try stream.read(line) { if case .usage(let u) = e { CostMeter.current?.add(u.cost) }; emit(e) }
                if stream.ended { break }
            }
        } catch {
            try Task.checkCancellation()
            stream.rest(lost: true).forEach(emit)
            throw await explained(error as? ServerError ?? .lost)
        }
        stream.rest().forEach(emit)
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
    private func form(_ path: String, _ fields: [(String, String)], _ file: (name: String, as: String, type: String, data: Data)? = nil, timeout: TimeInterval) async throws -> Data {
        let mark = "caboose-\(UUID().uuidString)"
        var body = Data()
        func say(_ s: String) { body.append(Data(s.utf8)) }
        for (name, value) in fields { say("--\(mark)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n") }
        if let file {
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
    /// Changes `picture` as `words` say. The size is left out, so the server keeps the shape of the picture.
    func edit(_ picture: Data, _ words: String, model: String, seed: Int? = nil) async throws -> Data {
        let jpeg = picture.starts(with: [0xFF, 0xD8]), type = jpeg ? "image/jpeg" : "image/png"
        if service == .openRouter {
            let image = JSON.obj(("type", .string("image_url")), ("image_url", .obj(("url", .string("data:\(type);base64,\(picture.base64EncodedString())")))))
            let ask: [JSON.Field] = [.init("model", .string(model)), .init("prompt", .string(words))] + (seed.map { [.init("seed", .int($0))] } ?? []) + [.init("input_references", .array([image]))]
            return try self.picture(await post(edits, .object(ask), timeout: 600).0)
        }
        let fields = [("model", model), ("prompt", words), ("n", "1"), ("response_format", "b64_json")] + (seed.map { [("seed", "\($0)")] } ?? [])
        return try self.picture(await form(edits, fields, ("image", jpeg ? "image.jpg" : "image.png", type, picture), timeout: 600))
    }
    /// What the place for changes answers to a request that holds no picture, 0 when nothing answers.
    func editProbe(_ model: String) async -> Int {
        do { _ = try await form(edits, [("model", model)], timeout: 8); return 200 } catch { return (error as? ServerError)?.code ?? 0 }
    }
    private var edits: String { service?.edits ?? "/v1/images/edits" }
    private func picture(_ data: Data) throws -> Data {
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        CostMeter.current?.add(((o?["usage"] as? [String: Any])?["cost"] as? NSNumber)?.doubleValue)
        guard let o, let b64 = (o["data"] as? [[String: Any]])?.first?["b64_json"] as? String,
              let picture = Data(base64Encoded: b64, options: .ignoreUnknownCharacters), !picture.isEmpty else {
            throw ServerError(kind: .refused, message: "The server sent no picture.")
        }
        return picture
    }

    /// 16-bit mono PCM and its sample rate. A voice without a name is left to the server.
    func speech(_ text: String, model: String, voice: String) async throws -> Sound {
        if model.isEmpty { throw Job.speak.unnamed }
        let who: [JSON.Field] = voice.isEmpty ? [] : [.init("voice", .string(voice))]
        let (data, http) = try await post(path(.speak), .object([.init("model", .string(model)), .init("input", .string(text))] + who + [.init("response_format", .string("pcm"))]), timeout: 120)
        return (data, http.value(forHTTPHeaderField: "x-roundhouse-sample-rate").flatMap(Double.init) ?? 24_000)
    }

    func transcribe(wav: Data, model: String) async throws -> String {
        if model.isEmpty { throw Job.hear.unnamed }
        let data = try await form(path(.hear), [("model", model), ("response_format", "json")], ("file", "speech.wav", "audio/wav", wav), timeout: 120)
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        return (o?["text"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
