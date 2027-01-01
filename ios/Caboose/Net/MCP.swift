import CryptoKit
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

/// What a tool answer said: its text and the files of the pictures in it, as they came.
nonisolated struct MCPReply: Equatable, Sendable { var text: String, pictures: [Data] }

/// One file of a served skill, as its listing promises it.
nonisolated struct MCPFile: Equatable, Sendable { var uri: String, digest: String, size: Int }

/// A skill a server serves. `files` is nil when the server makes them as asked and so promises no digest.
nonisolated struct MCPSkill: Equatable, Sendable {
    var uri: String, name: String, description: String, frontmatter: JSON
    var files: [MCPFile]?
}

/// What one look at a server finds: the version it speaks (nil when it wants a sign-in first), whether it wants one, and whether it serves skills.
/// `challenge` is the `WWW-Authenticate` of a 401, which says where its sign-in is.
nonisolated struct MCPProbe: Equatable, Sendable {
    var version: String?
    var signIn: Bool, skills: Bool
    var challenge: String? = nil
}

/// An argument of a tool that a newer server wants in a header too.
nonisolated struct MCPMirror: Equatable, Sendable { var header: String, path: [String] }

/// A small MCP client over streamable HTTP. Answers come as JSON or as a stream of events. It speaks `modern`, which has no session and
/// carries the version in every request, and falls back to `legacy` with its session for a server that does not know the newer one.
final class MCPClient {
    private struct Gone: Error { let code: Int }
    /// A JSON-RPC error of a `modern` server, with its code.
    private struct Refused: Error { let rpc: Int, fault: MCPFault }
    nonisolated private struct Answer: Sendable { var code: Int, session: String?, challenge: String? = nil, body: JSON? = nil, words = "" }
    /// The version a server speaks and what it offers, as `server/discover` said. `caps` is nil when the version came from the saved entry.
    private struct Seen { let version: String, caps: JSON? }
    nonisolated static let modern = "2026-07-28", legacy = "2025-03-26"
    private static let pages = 50, skillsKey = "io.modelcontextprotocol/skills", mismatch = -32020
    nonisolated private static let unsupported = -32022
    /// What a server that speaks only a newer version than this app is told with.
    nonisolated static let newer = "This service speaks a newer kind of MCP than Caboose knows."
    /// The older versions a server may name: each still opens with `initialize`, which `legacy` does.
    nonisolated private static let older: Set<String> = ["2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25"]
    private static let info = JSON.obj(("name", .string("caboose")), ("version", .string("0.1")))
    private static let meta = JSON.obj(("io.modelcontextprotocol/protocolVersion", .string(modern)), ("io.modelcontextprotocol/clientInfo", info), ("io.modelcontextprotocol/clientCapabilities", .object([])))
    /// What each server address speaks, so a client made again does not ask again while the app runs. A saved server also keeps it in its entry.
    private static var spoken: [String: Seen] = [:]
    nonisolated private static let http: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpCookieAcceptPolicy = .never; c.timeoutIntervalForRequest = 60
        return URLSession(configuration: c)
    }()

    private let url: String, key: ServerKey?, bearer: Bearer?, ephemeral: Bool
    private var seen: Seen?
    /// The version last handed to `heard`, to keep with the saved entry.
    private var told: String?
    private let heard: ((String) -> Void)?
    /// The `WWW-Authenticate` of the last 401 that no sign-in of ours could answer.
    private(set) var challenge: String?
    private var session: String?
    /// Calls from several chats share one session, so one of them opens it and the others wait.
    private var opening: Task<Void, Error>?
    private var count = 0
    /// What the server said of itself when it was first asked: its `serverInfo` and `instructions`. Nil before that.
    private(set) var said: JSON?
    /// Per tool, the arguments a `modern` server wants mirrored into headers.
    private var mirrors: [String: [MCPMirror]] = [:]

    /// `speaks` is the version the server's saved entry says it spoke last time; `heard` is told a new one.
    init(url: String, key: String = "", bearer: Bearer? = nil, speaks: String? = nil, ephemeral: Bool = false, heard: ((String) -> Void)? = nil) {
        self.url = url; self.key = ServerKey.of(key); self.bearer = bearer; self.ephemeral = ephemeral; self.heard = heard; told = speaks
        seen = Self.spoken[url] ?? speaks.flatMap { [Self.modern, Self.legacy].contains($0) ? Seen(version: $0, caps: nil) : nil }
    }

    /// One look at a server without a key, for the sign-in check.
    static func look(_ url: String) async throws -> MCPProbe { try await MCPClient(url: url).probe() }

    func tools() async throws -> [MCPTool] {
        var all: [JSON] = [], next: String?, cursors = Set<String>()
        repeat {
            let params: JSON = next.map { .obj(("cursor", .string($0))) } ?? .object([])
            let r = try await steady { try await self.rpc("tools/list", params) }
            all += r["tools"]?.items ?? []
            next = r["nextCursor"]?.text.flatMap { $0.isEmpty ? nil : $0 }
        } while next.map { cursors.insert($0).inserted } == true && cursors.count < Self.pages
        let modern = seen?.version == Self.modern
        return all.compactMap { o in
            guard let t = Self.tool(o) else { return nil }
            if modern {
                guard let m = Self.mirrored(t.schema) else { return nil }
                mirrors[t.name] = m
            }
            return t
        }
    }
    private static func tool(_ o: JSON) -> MCPTool? {
        guard let name = o["name"]?.text, !name.isEmpty else { return nil }
        let notes = o["annotations"], title = [o["title"]?.text, notes?["title"]?.text].compactMap(\.self).first { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
        var t = MCPTool(name: name, title: title ?? "", description: o["description"]?.text ?? "", readOnly: notes?["readOnlyHint"]?.flag == true, destructive: notes?["destructiveHint"]?.flag == true)
        if let s = o["inputSchema"], s.fields != nil { t.schema = s }
        return t
    }

    func call(_ name: String, _ arguments: JSON) async throws -> String { try await callWithPictures(name, arguments).text }

    /// Runs `name`. A picture that cannot be kept is left out and the text says why.
    func callWithPictures(_ name: String, _ arguments: JSON) async throws -> MCPReply {
        let ask: () async throws -> JSON = { try await self.rpc("tools/call", .obj(("name", .string(name)), ("arguments", arguments)), name: name, extra: self.params(name, arguments)) }
        let r = try await steady {
            // A server that wants a header the tool list did not name has a newer list.
            do { return try await ask() } catch let e as Refused where e.rpc == Self.mismatch { _ = try await self.tools(); return try await ask() }
        }
        var lines: [String] = [], pictures: [Data] = []
        for o in r["content"]?.items ?? [] {
            switch o["type"]?.text {
            case "text": lines.append(o["text"]?.text ?? "")
            case "image":
                let mime = (o["mimeType"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                let data = o["data"]?.text
                if !mime.hasPrefix("image/") { lines.append(Self.notPicture); continue }
                guard let data, !data.isEmpty else { lines.append(Self.badPicture); continue }
                // Check the encoded length first so a large answer is not decoded only to be dropped.
                if data.utf8.count * 3 / 4 > WebPicture.most + 3 { lines.append(Self.tooLarge); continue }
                guard let bytes = Data(base64Encoded: data), !bytes.isEmpty else { lines.append(Self.badPicture); continue }
                if bytes.count > WebPicture.most { lines.append(Self.tooLarge); continue }
                if pictures.count >= Pictures.most { lines.append(Self.tooMany); continue }
                pictures.append(bytes)
            default: lines.append("[\(o["type"]?.text ?? "item")]")
            }
        }
        let text = lines.joined(separator: "\n")
        if r["isError"]?.flag == true { throw MCPFault("It did not work.", said: text.trimmingCharacters(in: .whitespacesAndNewlines)) }
        return MCPReply(text: text, pictures: pictures)
    }
    private static let notPicture = "[A picture came from the service but it is not a picture.]"
    nonisolated static let badPicture = "[A picture came from the service but it cannot be kept.]"
    private static let tooLarge = "[A picture came from the service but it is too large to keep.]"
    private static let tooMany = "[A picture came from the service but it was left out.]"
    private func params(_ tool: String, _ args: JSON) -> [(String, String)] {
        (mirrors[tool] ?? []).compactMap { m in
            let v = m.path.reduce(Optional(args)) { $0?[$1] }
            let s: String? = switch v {
            case .string(let s)?: s
            case .int(let n)?: String(n)
            case .number(let n)?: n
            case .bool(let b)?: b ? "true" : "false"
            default: nil
            }
            return s.map { ("Mcp-Param-\(m.header)", Self.header($0)) }
        }
    }

    // MARK: Skills

    private var offered: Bool { seen?.version == Self.modern && seen?.caps?["extensions"]?[Self.skillsKey] != nil }

    /// Opens, and asks what a `modern` server offers when only its saved entry said what it speaks.
    private func offers() async throws {
        try await open()
        if seen?.version == Self.modern, seen?.caps == nil { learn(try await discover()) }
    }

    private func again(_ was: Seen?) {
        guard seen?.version == was?.version, seen?.caps == was?.caps else { return }
        seen = nil; session = nil; opening = nil; Self.spoken[url] = nil
    }

    private func learn(_ s: Seen) {
        seen = s; Self.spoken[url] = s
        if s.version != told { told = s.version; heard?(s.version) }
    }

    /// The skills the server lists, every page. Empty for a server that serves none.
    func skills() async throws -> [MCPSkill] {
        try await offers()
        guard offered else { return [] }
        var all: [MCPSkill] = [], next: String?, cursors = Set<String>()
        repeat {
            let params: JSON = next.map { .obj(("cursor", .string($0))) } ?? .object([])
            let r = try await steady { try await self.rpc("skills/list", params) }
            all += (r["skills"]?.items ?? []).compactMap(Self.skill)
            next = r["nextCursor"]?.text.flatMap { $0.isEmpty ? nil : $0 }
        } while next.map { cursors.insert($0).inserted } == true && cursors.count < Self.pages
        return all
    }

    /// One skill by its URI, also one the list leaves out.
    func skill(_ uri: String) async throws -> MCPSkill {
        try await offers()
        guard offered else { throw MCPFault("This service serves no skills.") }
        let r = try await steady { try await self.rpc("skills/get", .obj(("uri", .string(uri)))) }
        guard let s = r["skill"].flatMap(Self.skill) else { throw MCPFault("This service sent a skill Caboose cannot read.") }
        return s
    }

    /// The bytes of one file of a skill, only when they are what the listing promised.
    func file(_ f: MCPFile) async throws -> Data {
        let r = try await steady { try await self.rpc("resources/read", .obj(("uri", .string(f.uri))), name: f.uri) }
        guard let c = r["contents"]?.items?.first(where: { $0["uri"]?.text == f.uri }) else { throw MCPFault("This service did not send the file.") }
        guard let bytes = c["text"]?.text.map({ Data($0.utf8) }) ?? c["blob"]?.text.flatMap({ Data(base64Encoded: $0) }) else { throw MCPFault("This service sent a file Caboose cannot read.") }
        guard Self.matches(f, bytes) else { throw MCPFault("This file is not what the service listed. Ask for the skill again.") }
        return bytes
    }

    /// One look at the server, for setting it up. It lists the tools and calls none.
    func probe() async throws -> MCPProbe {
        do {
            try await offers()
            _ = try await tools()
            return MCPProbe(version: seen?.version, signIn: false, skills: offered)
        } catch let e as MCPFault where e.code == 401 {
            return MCPProbe(version: seen?.version, signIn: true, skills: offered, challenge: challenge)
        }
    }

    // MARK: Session

    /// Runs `work` once the server is known. A server that restarted has lost a `legacy` session, so it gets a new one and the request once
    /// more; a server that no longer takes the version it spoke is asked again what it speaks.
    /// A version that came from the saved entry and failed is also asked again.
    private func steady<T>(_ work: () async throws -> T) async throws -> T {
        var mine: String?, was: Seen?
        do { try await open(); mine = session; was = seen; return try await work() } catch is Gone {
            if session == mine { session = nil; opening = nil }
        } catch let e as Refused {
            guard e.rpc == Self.unsupported || was?.caps == nil else { throw e.fault }
            again(was)
        } catch let e as MCPFault {
            guard e.code != 401, let w = was ?? seen, w.caps == nil else { throw e }
            again(w)
        }
        try await open()
        do { return try await work() } catch let e as Gone { throw MCPFault("This service answered with an error (\(e.code)).", e.code) } catch let e as Refused { throw e.fault }
    }

    private func open() async throws {
        let t = opening ?? Task {
            if seen == nil { learn(try await discover()) }
            guard seen?.version == Self.legacy else { return }
            said = try await rpc("initialize", .obj(("protocolVersion", .string(Self.legacy)), ("capabilities", .object([])), ("clientInfo", Self.info)))
            let a = try await post(.obj(("jsonrpc", .string("2.0")), ("method", .string("notifications/initialized"))), version: Self.legacy, heads: [], want: nil)
            guard (200..<300).contains(a.code) else { throw MCPFault("This service answered with an error (\(a.code)).", a.code) }
        }
        opening = t
        do { try await patiently(90, t) } catch {
            if !(error is CancellationError), opening == t { opening = nil }
            throw error
        }
    }

    /// Asks in `modern` what the server speaks. A server that does not understand the question speaks `legacy`.
    private func discover() async throws -> Seen {
        count += 1
        let a = try await post(.obj(("jsonrpc", .string("2.0")), ("id", .int(count)), ("method", .string("server/discover")), ("params", .obj(("_meta", Self.meta)))), version: Self.modern, heads: [("Mcp-Method", "server/discover")], want: count)
        if a.code == 401 { throw MCPFault("The service wants a sign-in or another key.", 401) }
        // Only an answer or a refusal tells the version; a redirect not followed, a ban or a fault says nothing about it.
        if a.code == 403 || !(200..<300).contains(a.code) && !(400..<500).contains(a.code) { throw MCPFault("This service answered with an error (\(a.code)).", a.code) }
        let msg = (200..<300).contains(a.code) ? a.body : JSON.parse(a.words)
        guard let v = Self.era(a.code, msg) else { throw MCPFault(Self.newer) }
        if v == Self.modern { said = msg?["result"] }
        return Seen(version: v, caps: v == Self.modern ? msg?["result"]?["capabilities"] ?? .object([]) : .object([]))
    }

    private func rpc(_ method: String, _ params: JSON, name: String? = nil, extra: [(String, String)] = []) async throws -> JSON {
        let v = seen?.version ?? Self.legacy
        count += 1
        let id = count
        var p = params
        if v == Self.modern, let f = params.fields { p = .object(f + [JSON.Field("_meta", Self.meta)]) }
        let heads = v == Self.modern ? [("Mcp-Method", method)] + (name.map { [("Mcp-Name", Self.header($0))] } ?? []) + extra : []
        let had = session != nil
        let a = try await post(.obj(("jsonrpc", .string("2.0")), ("id", .int(id)), ("method", .string(method)), ("params", p)), version: v, heads: heads, want: id)
        if !(200..<300).contains(a.code) {
            // 404 is the rule for a session the server no longer knows. Some servers say it with a 400.
            if v == Self.legacy, had, a.code == 404 || (a.code == 400 && a.words.localizedCaseInsensitiveContains("session")) { throw Gone(code: a.code) }
            if v == Self.modern, let e = JSON.parse(a.words)?["error"], let rpc = e["code"]?.count { throw Refused(rpc: rpc, fault: MCPFault("This service could not do it.", a.code, said: e["message"]?.text ?? "")) }
            throw a.code == 401 ? MCPFault("The service wants a sign-in or another key.", 401) : MCPFault("This service answered with an error (\(a.code)).", a.code)
        }
        guard let reply = a.body else { throw MCPFault("This service sent no reply.") }
        if let e = reply["error"] {
            let fault = MCPFault("This service could not do it.", said: e["message"]?.text ?? "")
            if v == Self.modern, let rpc = e["code"]?.count { throw Refused(rpc: rpc, fault: fault) }
            throw fault
        }
        let result = reply["result"] ?? .object([])
        // The app offers the server nothing to ask back with, so a server that still asks cannot be answered.
        if result["resultType"]?.text == "input_required" { throw MCPFault("This service asks for more than Caboose can give it.") }
        return result
    }

    private func post(_ body: JSON, version: String, heads: [(String, String)], want: Int?) async throws -> Answer {
        guard Address.whole(url), let at = URL(string: url) else { throw MCPFault("The address of this service is not valid.") }
        var rejected: String?
        // A 401 earns one refresh and one more try. After the second the server does not take this sign-in.
        for attempt in 0...1 {
            let signedIn = try await bearer?.token(rejected)
            let key = signedIn.map { ServerKey(header: "Authorization", value: "Bearer \($0)") } ?? self.key
            if let key, !ServerKey.fits(key.value) { throw MCPFault(ServerKey.bad) }
            var r = URLRequest(url: at)
            r.httpMethod = "POST"; r.httpBody = Data(body.encoded.utf8)
            r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            r.setValue("application/json, text/event-stream", forHTTPHeaderField: "Accept")
            r.setValue(version, forHTTPHeaderField: "MCP-Protocol-Version")
            r.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
            if ephemeral { EphemeralHeaders.apply(to: &r, roundhouse: false) }
            for (k, v) in heads { r.setValue(v, forHTTPHeaderField: k) }
            if let key { r.setValue(key.value, forHTTPHeaderField: key.header) }
            if version == Self.legacy, let session { r.setValue(session, forHTTPHeaderField: "Mcp-Session-Id") }
            let a = try await Self.send(r, want: want, redirects: key?.custom != true)
            if a.code == 401 { challenge = a.challenge }
            if a.code == 401, let bearer, let signedIn {
                if attempt == 1 { bearer.refused(); throw MCPFault.signIn }
                rejected = signedIn
                continue
            }
            if version == Self.legacy, (200..<300).contains(a.code), let s = a.session { session = s }
            return a
        }
        throw MCPFault.signIn
    }

    /// An answer is held whole. This is room for the largest picture in Base64, and for others beside it.
    nonisolated static let most = 24_000_000
    nonisolated private static let tooMuch = MCPFault("This service sent more than Caboose can read at once.")

    /// Stops reading at the reply, because a server may keep the stream open after it.
    @concurrent nonisolated private static func send(_ r: URLRequest, want: Int?, redirects: Bool) async throws -> Answer {
        do {
            let (bytes, resp) = redirects ? try await http.bytes(for: r, hops: SameHost.rule) : try await http.bytes(for: r, delegate: NoRedirect())
            defer { bytes.task.cancel() }
            let h = resp as? HTTPURLResponse
            var a = Answer(code: h?.statusCode ?? 0, session: h?.value(forHTTPHeaderField: "Mcp-Session-Id"), challenge: h?.value(forHTTPHeaderField: "WWW-Authenticate"))
            func all(_ most: Int) async throws -> String {
                var d = Data()
                for try await b in bytes { d.append(b); if d.count >= most { break } }
                return String(decoding: d, as: UTF8.self)
            }
            if let to = r.url.flatMap({ SameHost.sentOn(resp, base: $0.absoluteString, enter: "connect that one") }) { throw MCPFault("This service sends Caboose on to \(to).", a.code) }
            guard (200..<300).contains(a.code) else { a.words = try await all(2_000); return a }
            guard let want else { return a }
            if h?.value(forHTTPHeaderField: "Content-Type")?.contains("event-stream") == true {
                var line = Data(), had = 0
                func reply() -> JSON? {
                    defer { line.removeAll(keepingCapacity: true) }
                    guard line.starts(with: Data("data:".utf8)), let o = JSON.parse(String(decoding: line.dropFirst(5), as: UTF8.self)), o["id"] == .int(want) else { return nil }
                    return o
                }
                for try await b in bytes {
                    had += 1; if had > Self.most { throw Self.tooMuch }
                    if b != 10 { line.append(b) } else if let o = reply() { a.body = o; break }
                }
                if a.body == nil { a.body = reply() }
            } else {
                let words = try await all(Self.most + 1)
                guard words.utf8.count <= Self.most else { throw Self.tooMuch }
                a.body = JSON.parse(words)
            }
            try Task.checkCancellation()
            return a
        } catch { throw MCPFault.of(error) }
    }

    // MARK: Rules of the specification

    /// The version a server speaks, from its answer to a `modern` `server/discover`. Any answer that is not a `modern` one means `legacy`;
    /// nil means a newer server that names no version this app speaks.
    nonisolated static func era(_ code: Int, _ msg: JSON?) -> String? {
        func pick(_ versions: [String]) -> String? { versions.contains(modern) ? modern : versions.contains(where: older.contains) ? legacy : nil }
        if (200..<300).contains(code), let result = msg?["result"] {
            guard let versions = result["supportedVersions"]?.items else { return legacy }
            return pick(versions.compactMap(\.text))
        }
        guard let e = msg?["error"], let rpc = e["code"]?.count else { return legacy }
        // The specification keeps -32020 to -32099 for its own errors, so only a newer server answers with one.
        guard (-32099...(-32020)).contains(rpc) else { return legacy }
        guard rpc == unsupported else { return modern }
        return pick((e["data"]?["supported"]?.items ?? []).compactMap(\.text))
    }

    /// A value as an HTTP header carries it: as it is when it is plain visible ASCII, else as UTF-8 in Base64.
    nonisolated static func header(_ v: String) -> String {
        guard let first = v.unicodeScalars.first, let last = v.unicodeScalars.last else { return v }
        let plain = v.unicodeScalars.allSatisfy { $0 == " " || $0 == "\t" || (0x21...0x7E).contains($0.value) } && ![" ", "\t"].contains(first) && ![" ", "\t"].contains(last)
            && !(v.hasPrefix("=?base64?") && v.hasSuffix("?="))
        return plain ? v : "=?base64?" + Data(v.utf8).base64EncodedString() + "?="
    }

    nonisolated private static let token = Set("!#$%&'*+-.^_`|~0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ".unicodeScalars)

    /// The arguments of a tool to mirror into headers. Nil when an `x-mcp-header` breaks a rule of the specification, which then wants the
    /// tool left out.
    nonisolated static func mirrored(_ schema: JSON) -> [MCPMirror]? {
        var out: [MCPMirror] = []
        func walk(_ node: JSON, _ path: [String]?) -> Bool {
            switch node {
            case .array(let items): return items.allSatisfy { walk($0, nil) }
            case .object(let fields):
                if let mark = node["x-mcp-header"] {
                    guard let h = mark.text, let path, !path.isEmpty, !h.isEmpty, h.unicodeScalars.allSatisfy(token.contains),
                          ["string", "integer", "boolean"].contains(node["type"]?.text ?? ""), !out.contains(where: { $0.header.lowercased() == h.lowercased() }) else { return false }
                    out.append(MCPMirror(header: h, path: path))
                }
                // Only a chain of `properties` reaches an argument; a mark under anything else breaks the tool.
                return fields.allSatisfy { f in
                    if f.key == "properties", let props = f.value.fields { return props.allSatisfy { p in walk(p.value, path.map { $0 + [p.key] }) } }
                    return walk(f.value, nil)
                }
            default: return true
            }
        }
        return walk(schema, []) ? out : nil
    }

    /// Whether `bytes` are the file the listing promised: its size and its SHA-256.
    nonisolated static func matches(_ f: MCPFile, _ bytes: Data) -> Bool {
        guard bytes.count == f.size else { return false }
        return "sha256:" + SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined() == f.digest
    }

    /// One entry of `skills/list` or `skills/get`. Nil for an entry the extension says no host may load.
    nonisolated static func skill(_ o: JSON) -> MCPSkill? {
        guard let uri = o["uri"]?.text, let front = o["frontmatter"], front.fields != nil else { return nil }
        var files: [MCPFile]?
        switch o["resources"] {
        case .array(let items)?:
            var list: [MCPFile] = []
            for e in items {
                guard let u = e["uri"]?.text, let d = e["digest"]?.text, let n = e["size"]?.count else { return nil }
                list.append(MCPFile(uri: u, digest: d, size: n))
            }
            files = list
        case .string("dynamic")?: files = nil
        default: return nil
        }
        return MCPSkill(uri: uri, name: front["name"]?.text ?? "", description: front["description"]?.text ?? "", frontmatter: front, files: files)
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
