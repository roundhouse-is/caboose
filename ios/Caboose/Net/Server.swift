import Foundation

nonisolated struct ChatRequest: Sendable {
    var model: String, messages: [JSON], tools: [JSON] = [], toolChoice = "auto", session: String, maxOut: Int?

    var body: String {
        var f: [JSON.Field] = [
            .init("model", .string(model)), .init("messages", .array(messages)), .init("stream", .bool(true)),
            .init("stream_options", .obj(("include_usage", .bool(true)))),
        ]
        if let maxOut { f.append(.init("max_tokens", .int(maxOut))) }
        if !tools.isEmpty { f += [.init("tools", .array(tools)), .init("tool_choice", .string(toolChoice))] }
        return JSON.object(f).encoded
    }
}

/// The part of a server the turn loop needs, so a test can stand in for it.
nonisolated protocol ChatBackend {
    func chat(_ request: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error>
}

/// Typed addresses. The app adds `/v1` to every path itself.
nonisolated enum Address {
    /// `guessed` is true when no scheme was typed, so `https` may be wrong.
    static func clean(_ raw: String) -> (url: String, guessed: Bool)? {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let guessed = !t.contains("://")
        guard !t.isEmpty, var c = URLComponents(string: guessed ? "https://\(t)" : t),
              c.scheme == "http" || c.scheme == "https", let host = c.host, !host.isEmpty else { return nil }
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
}

/// Client for one server with OpenAI-compatible paths.
nonisolated struct Server: ChatBackend, Sendable {
    let url: String, key: String
    /// Whether the headers only a Roundhouse reads are sent.
    var roundhouse = true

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

    private func send(_ r: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let data: Data, resp: URLResponse
        do { (data, resp) = try await Self.session.data(for: r) } catch {
            try Task.checkCancellation()
            throw ServerError.unreachable
        }
        guard let http = resp as? HTTPURLResponse else { throw ServerError.unreachable }
        guard (200..<300).contains(http.statusCode) else { throw ServerError.refused(http.statusCode, ServerError.words(data)) }
        return (data, http)
    }

    // MARK: Models

    func look() async -> Checked {
        do {
            let (data, resp) = try await Self.session.data(for: request("/v1/models", timeout: 15))
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            switch code {
            case 401, 403: return key.isEmpty ? .needsKey : .refused
            case 404, 405: return .noList
            case 200..<300:
                guard let list = ModelList.parse(data, url: url) else { return .notAServer }
                return list.models.isEmpty ? .empty : .listed(list)
            default: return .trouble(code)
            }
        } catch { return (error as? URLError)?.code == .cannotFindHost ? .noName : .noAnswer }
    }

    /// Sends one fixed line to a model whose name was typed. Nil when it answered, else why not.
    func test(_ model: String) async -> String? {
        let ask = ChatRequest(model: model, messages: [.obj(("role", .string("user")), ("content", .string("Reply with OK")))], session: "test", maxOut: 16)
        var said = false
        do {
            for try await e in chat(ask) { if case .text = e { said = true } else if e == .reasoning { said = true } }
            return said ? nil : "Its answer was not a chat reply."
        } catch { return said ? nil : error.localizedDescription }
    }

    /// A short answer to a side question, or nil when none came within `seconds`.
    func ask(_ model: String, _ system: String, _ text: String, session: String, seconds: Double) async -> String? {
        let ask = ChatRequest(model: model, messages: [Prompt.message(.system, system), Prompt.message(.user, text)], session: session, maxOut: 1_024)
        return await withTaskGroup(of: String?.self) { g in
            g.addTask {
                var said = ""
                do { for try await e in chat(ask) { if case .text(let t) = e { said += t } } } catch { return nil }
                return said
            }
            g.addTask { try? await Task.sleep(for: .seconds(seconds)); return nil }
            let first = await g.next() ?? nil
            g.cancelAll()
            return first
        }
    }

    func voices() async -> [String] {
        guard let r = try? request("/v1/audio/voices", timeout: 15), let (data, _) = try? await send(r),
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
        var r = try request("/v1/chat/completions")
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.setValue("text/event-stream", forHTTPHeaderField: "Accept")
        if roundhouse { r.setValue(ask.session, forHTTPHeaderField: "x-roundhouse-session") }
        r.httpBody = Data(ask.body.utf8)
        let bytes: URLSession.AsyncBytes, resp: URLResponse
        do { (bytes, resp) = try await Self.session.bytes(for: r) } catch {
            try Task.checkCancellation()
            throw ServerError.unreachable
        }
        let http = resp as? HTTPURLResponse
        let code = http?.statusCode ?? 0
        if !(200..<300).contains(code) {
            var body = Data()
            for try await b in bytes { body.append(b); if body.count > 20_000 { break } }
            throw ServerError.refused(code, ServerError.words(body))
        }
        var stream = ChatStream(served: http?.value(forHTTPHeaderField: "x-roundhouse-served-model"))
        do {
            for try await line in bytes.lines {
                try stream.read(line).forEach(emit)
                if stream.ended { break }
            }
        } catch let e as ServerError { throw e } catch {
            try Task.checkCancellation()
            throw ServerError.lost
        }
        try stream.close().forEach(emit)
    }

    // MARK: Pictures and speech

    private func post(_ path: String, _ body: JSON, timeout: TimeInterval) async throws -> (Data, HTTPURLResponse) {
        var r = try request(path, timeout: timeout)
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = Data(body.encoded.utf8)
        return try await send(r)
    }

    func image(_ prompt: String, model: String) async throws -> Data {
        let (data, _) = try await post("/v1/images/generations", .obj(
            ("model", .string(model)), ("prompt", .string(prompt)), ("size", .string("1024x1024")), ("n", .int(1)), ("response_format", .string("b64_json"))), timeout: 600)
        guard let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any], let b64 = (o["data"] as? [[String: Any]])?.first?["b64_json"] as? String,
              let picture = Data(base64Encoded: b64, options: .ignoreUnknownCharacters), !picture.isEmpty else {
            throw ServerError(kind: .refused, message: "The server sent no picture.")
        }
        return picture
    }

    /// 16-bit mono PCM and its sample rate.
    func speech(_ text: String, model: String, voice: String) async throws -> (pcm: Data, rate: Double) {
        let (data, http) = try await post("/v1/audio/speech", .obj(
            ("model", .string(model)), ("input", .string(text)), ("voice", .string(voice)), ("response_format", .string("pcm"))), timeout: 120)
        return (data, http.value(forHTTPHeaderField: "x-roundhouse-sample-rate").flatMap(Double.init) ?? 24_000)
    }

    func transcribe(wav: Data, model: String) async throws -> String {
        let mark = "caboose-\(UUID().uuidString)"
        var body = Data()
        for (name, value) in [("model", model), ("response_format", "json")] {
            body.append(Data("--\(mark)\r\nContent-Disposition: form-data; name=\"\(name)\"\r\n\r\n\(value)\r\n".utf8))
        }
        body.append(Data("--\(mark)\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n".utf8))
        body.append(wav)
        body.append(Data("\r\n--\(mark)--\r\n".utf8))
        var r = try request("/v1/audio/transcriptions", timeout: 120)
        r.httpMethod = "POST"
        r.setValue("multipart/form-data; boundary=\(mark)", forHTTPHeaderField: "Content-Type")
        r.httpBody = body
        let (data, _) = try await send(r)
        let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        return (o?["text"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
