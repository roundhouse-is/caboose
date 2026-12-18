import Foundation

/// Why a server of tools gave no answer. Code 401 means that it wants a sign-in.
nonisolated struct MCPFault: Told, Equatable {
    let message: String
    var code = 0
    /// What the server wrote. Only the model reads it.
    var said = ""
    init(_ message: String, _ code: Int = 0, said: String = "") { self.message = message; self.code = code; self.said = said }
    var errorDescription: String? { message }

    static let signIn = MCPFault("Sign in again to use this service.", 401)
    static let slow = MCPFault("The service did not answer in time.")

    static func of(_ e: Error) -> Error {
        guard let u = e as? URLError else { return e }
        return switch u.code {
        case .cancelled: CancellationError()
        case .timedOut: slow
        case .notConnectedToInternet, .dataNotAllowed: MCPFault("This iPhone is offline.")
        case .cannotFindHost, .dnsLookupFailed: MCPFault("This address was not found. Check it, and check your connection.")
        case .cannotConnectToHost: MCPFault("Nothing answers at this address. Check that it is on.")
        case .secureConnectionFailed, .serverCertificateUntrusted, .serverCertificateHasBadDate, .serverCertificateNotYetValid, .serverCertificateHasUnknownRoot: MCPFault("The address is not safe: its certificate is not valid.")
        default: MCPFault("The connection to the service was lost.")
        }
    }
}

nonisolated struct MCPTool: Equatable, Sendable {
    var name: String, title = "", description = "", schema = JSON.obj(("type", .string("object")))
    /// The server marks the tool as reading only, and does not say that it changes or deletes something.
    var readOnly = false
    var destructive = false
}

/// The sign-in of one server, as the client asks for it before each request.
struct Bearer {
    /// Nil when the server has no sign-in. With the token that just got a 401 it gives a new one.
    let token: (_ rejected: String?) async throws -> String?
    /// The server did not take the new one either.
    let refused: () -> Void
}

nonisolated final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

/// A small MCP client over streamable HTTP. Answers come as JSON or as a stream of events.
final class MCPClient {
    private struct Gone: Error { let code: Int }
    nonisolated private struct Answer: Sendable { var code: Int, session: String?, body: JSON? = nil, words = "" }
    private static let version = "2025-03-26", pages = 50
    nonisolated private static let http: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieAcceptPolicy = .never; c.timeoutIntervalForRequest = 60
        return URLSession(configuration: c)
    }()

    private let url: String, key: ServerKey?, bearer: Bearer?
    private var session: String?
    /// Calls from several chats share one session, so one of them opens it and the others wait.
    private var opening: Task<Void, Error>?
    private var count = 0

    init(url: String, key: String = "", bearer: Bearer? = nil) { self.url = url; self.key = ServerKey.of(key); self.bearer = bearer }

    func tools() async throws -> [MCPTool] {
        var all: [MCPTool] = [], next: String?, seen = Set<String>()
        repeat {
            let params: JSON = next.map { .obj(("cursor", .string($0))) } ?? .object([])
            let r = try await inSession { try await self.rpc("tools/list", params) }
            all += (r["tools"]?.items ?? []).compactMap(Self.tool)
            next = r["nextCursor"]?.text.flatMap { $0.isEmpty ? nil : $0 }
        } while next.map { seen.insert($0).inserted } == true && seen.count < Self.pages
        return all
    }
    private static func tool(_ o: JSON) -> MCPTool? {
        guard let name = o["name"]?.text, !name.isEmpty else { return nil }
        let notes = o["annotations"], title = [o["title"]?.text, notes?["title"]?.text].compactMap(\.self).first { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
        var t = MCPTool(name: name, title: title ?? "", description: o["description"]?.text ?? "", readOnly: notes?["readOnlyHint"]?.flag == true, destructive: notes?["destructiveHint"]?.flag == true)
        if let s = o["inputSchema"], s.fields != nil { t.schema = s }
        return t
    }

    func call(_ name: String, _ arguments: JSON) async throws -> String {
        let r = try await inSession { try await self.rpc("tools/call", .obj(("name", .string(name)), ("arguments", arguments))) }
        let text = (r["content"]?.items ?? []).map { $0["type"]?.text == "text" ? $0["text"]?.text ?? "" : "[\($0["type"]?.text ?? "item")]" }.joined(separator: "\n")
        if r["isError"]?.flag == true { throw MCPFault("It did not work.", said: text.trimmingCharacters(in: .whitespacesAndNewlines)) }
        return text
    }

    // MARK: Session

    /// Runs `work` in an open session. A server that restarted has lost ours, so it gets a new one and the request once more.
    private func inSession<T>(_ work: () async throws -> T) async throws -> T {
        try await open()
        let mine = session
        do { return try await work() } catch is Gone { if session == mine { session = nil; opening = nil } }
        try await open()
        do { return try await work() } catch let e as Gone { throw MCPFault("This service answered with an error (\(e.code)).", e.code) }
    }

    private func open() async throws {
        let t = opening ?? Task {
            _ = try await rpc("initialize", .obj(("protocolVersion", .string(Self.version)), ("capabilities", .object([])), ("clientInfo", .obj(("name", .string("caboose")), ("version", .string("0.1"))))))
            _ = try await post(.obj(("jsonrpc", .string("2.0")), ("method", .string("notifications/initialized"))), want: nil)
        }
        opening = t
        do { try await patiently(90, t) } catch {
            if !(error is CancellationError), opening == t { opening = nil }
            throw error
        }
    }

    private func rpc(_ method: String, _ params: JSON) async throws -> JSON {
        count += 1
        let id = count
        guard let reply = try await post(.obj(("jsonrpc", .string("2.0")), ("id", .int(id)), ("method", .string(method)), ("params", params)), want: id) else { throw MCPFault("This service sent no reply.") }
        if let e = reply["error"] { throw MCPFault("This service could not do it.", said: e["message"]?.text ?? "") }
        return reply["result"] ?? .object([])
    }

    private func post(_ body: JSON, want: Int?) async throws -> JSON? {
        guard Address.whole(url), let at = URL(string: url) else { throw MCPFault("The address of this service is not valid.") }
        var rejected: String?
        // A 401 earns one refresh and one more try. After the second the server does not take this sign-in.
        for attempt in 0...1 {
            let signedIn = try await bearer?.token(rejected)
            let key = signedIn.map { ServerKey(header: "Authorization", value: "Bearer \($0)") } ?? self.key
            var r = URLRequest(url: at)
            r.httpMethod = "POST"; r.httpBody = Data(body.encoded.utf8)
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
            r.setValue(Self.version, forHTTPHeaderField: "MCP-Protocol-Version")
            r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
            if let key { r.setValue(key.value, forHTTPHeaderField: key.header) }
            if let session { r.setValue(session, forHTTPHeaderField: "Mcp-Session-Id") }
            let had = session != nil
            let a = try await Self.send(r, want: want, redirects: key?.custom != true)
            if a.code == 401, let bearer, let signedIn {
                if attempt == 1 { bearer.refused(); throw MCPFault.signIn }
                rejected = signedIn
                continue
            }
            if !(200..<300).contains(a.code) {
                // 404 is the rule for a session the server no longer knows. Some servers say it with a 400.
                if had, a.code == 404 || (a.code == 400 && a.words.localizedCaseInsensitiveContains("session")) { throw Gone(code: a.code) }
                throw a.code == 401 ? MCPFault("The service wants a sign-in or another key.", 401) : MCPFault("This service answered with an error (\(a.code)).", a.code)
            }
            if let s = a.session { session = s }
            return a.body
        }
        throw MCPFault.signIn
    }

    /// Stops reading at the reply, because a server may keep the stream open after it.
    @concurrent nonisolated private static func send(_ r: URLRequest, want: Int?, redirects: Bool) async throws -> Answer {
        do {
            let (bytes, resp) = try await http.bytes(for: r, delegate: redirects ? SameHost() : NoRedirect())
            defer { bytes.task.cancel() }
            let h = resp as? HTTPURLResponse
            var a = Answer(code: h?.statusCode ?? 0, session: h?.value(forHTTPHeaderField: "Mcp-Session-Id"))
            func all(_ most: Int) async throws -> String {
                var d = Data()
                for try await b in bytes { d.append(b); if d.count >= most { break } }
                return String(decoding: d, as: UTF8.self)
            }
            guard (200..<300).contains(a.code) else { a.words = try await all(2_000); return a }
            guard let want else { return a }
            if h?.value(forHTTPHeaderField: "Content-Type")?.contains("event-stream") == true {
                for try await line in bytes.lines where line.hasPrefix("data:") {
                    if let o = JSON.parse(String(line.dropFirst(5))), o["id"] == .int(want) { a.body = o; break }
                }
            } else { a.body = JSON.parse(try await all(8 << 20)) }
            try Task.checkCancellation()
            return a
        } catch { throw MCPFault.of(error) }
    }
}

/// Waits for `task`, but not for longer than `seconds` and not after a stop. The task goes on for whoever else waits for it.
func patiently<T: Sendable, F>(_ seconds: Double, _ task: Task<T, F>) async throws -> T {
    let (stream, end) = AsyncThrowingStream<T, Error>.makeStream()
    let work = Task { do { end.yield(try await task.value); end.finish() } catch { end.finish(throwing: error) } }
    let clock = Task { try await Task.sleep(for: .seconds(seconds)); end.finish(throwing: MCPFault.slow) }
    defer { work.cancel(); clock.cancel() }
    for try await v in stream { return v }
    throw CancellationError()
}
