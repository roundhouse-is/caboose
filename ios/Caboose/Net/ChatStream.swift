import Foundation

nonisolated struct ToolCall: Equatable, Sendable { var id: String, name: String, arguments: String
    /// The tool whose call the app swapped for this one, so its stricter setting still counts.
    var guardTool: String? = nil
}

nonisolated struct Usage: Equatable, Codable, Sendable {
    var prompt = 0, cached = 0, completion = 0
    /// The server said how much it had in its cache.
    var told = true
    /// In dollars, when the service says it.
    var cost: Double?
}

nonisolated enum ChatEvent: Equatable, Sendable {
    case text(String)
    /// `echo` when it came as reasoning_content, which DeepSeek wants back with every later request that has tools.
    case reasoning(String, echo: Bool = false)
    /// All text of this answer so far was thinking. See `Thinking`.
    case unsaid
    /// A piece of a call that writes a document, which is shown as it comes. Any other call stays out of sight until it is whole, so a broken
    /// stream can be asked for once more.
    case writing(index: Int, String)
    case calls([ToolCall])
    case usage(Usage)
    case done(finish: String?, model: String?)
}

/// Why a request gave no answer, or only part of one. The message is for the user.
nonisolated struct ServerError: Told, Equatable {
    enum Kind { case unreachable, refused, cutOff }
    var kind: Kind, code = 0, message: String
    /// What the server wrote, also when `message` puts it in plainer words.
    var said = ""
    /// The field of the request that the server says is wrong or missing.
    var field = ""
    /// Which limit OpenRouter says was reached, and where it is set.
    var limit: Limit?
    /// The kind of error the server names, such as OpenCode's `EntitlementError`.
    var type = ""
    /// Set when a known service said no for a reason of its own.
    var service: ServiceFault?
    /// Whoever has the question may have heard it, and nothing here asks a second time by itself.
    var again = false
    struct Limit: Equatable { var source: String, dollars: Double? }
    var errorDescription: String? { message }

    /// The chat did not fit the model's window. LM Studio says it in a stream, where it gives no code.
    var tooLong: Bool {
        let m = said.lowercased()
        return kind == .refused && [0, 400, 413, 422].contains(code) && ["context length", "context_length", "context window", "context size", "maximum context", "prompt is too long", "too many tokens", "reduce the length", "exceeds the model"].contains { m.contains($0) }
    }

    /// The window that such an error names.
    var window: Int? { Self.named.first(said).flatMap { Int($0.groups[1]) }.flatMap { $0 >= 2_048 ? $0 : nil } }
    private static let named = Pattern(#"(?:maximum|max|limit|window|context size)[^0-9]{0,40}(\d{3,7})"#, .caseInsensitive)

    static let unreachable = ServerError(kind: .unreachable, message: "Cannot reach the server.")
    /// The model reached its limit before it said a word, mostly because it thought first. That is no answer, and never the answer "nothing".
    static let unspoken = ServerError(kind: .refused, message: "The model used all of its room before it said anything. Try again, or pick another model.")
    static let lost = ServerError(kind: .cutOff, message: "The connection to the server was lost.")
    /// The same error of a server that has a name among others.
    func by(_ name: String) -> ServerError {
        guard !name.isEmpty else { return self }
        var e = self
        if kind == .unreachable { e.message = "\(name) is not answering." } else if message.hasPrefix("The server ") { e.message = name + message.dropFirst(10) } else { e.message = message.replacing(/^The connection to the server/, with: "The connection to \(name)") }
        return e
    }
    static let busy = "Too many requests at once, or a budget is used up. Try again later."
    static let fault = "The server reported a fault."
    static func refused(_ code: Int, _ message: String) -> ServerError {
        let words = switch code {
        case 401: "The server refused this key. Check it in Settings."
        // The key is known: a plan, a place or a network can be why.
        case 403: "The server does not allow this." + Reason.quote(message)
        // The reason often asks to buy more, which an app may not pass on. See docs/reference/app-store-policy.md.
        case 402: "You are out of credit on this server."
        case 404: "The server does not have this model, or cannot do this. Pick another model in Settings."
        case 429: busy
        case 500...: "The server has a fault of its own (\(code)). Try again later." + Reason.quote(message)
        default: (code > 0 ? "The server did not take this request (\(code))." : "The server stopped with an error. Try again.") + Reason.quote(message)
        }
        return ServerError(kind: .refused, code: code, message: words, said: message)
    }
    /// The error in an answer, or in a part of one.
    static func refused(_ code: Int, error: JSON) -> ServerError {
        var e = refused(code, words(error))
        e.field = error["param"]?.text ?? error.items?.first?["loc"]?.items?.last?.text ?? ""
        e.type = error["type"]?.text ?? ""
        if let m = error["metadata"], let source = m["limit_source"]?.text { e.limit = Limit(source: source, dollars: m["limit_usd"]?.amount) }
        return e
    }
    static func refused(_ code: Int, body: Data) -> ServerError {
        let text = String(decoding: body, as: UTF8.self)
        guard let root = JSON.parse(text), let e = root["error"] ?? root.items?.first?["error"] ?? root["detail"], e != .null else { return refused(code, String(text.prefix(200))) }
        return refused(code, error: e)
    }
    /// A text, an object with a message, or the list of them that FastAPI servers send.
    private static func words(_ e: JSON) -> String {
        if let all = e.items { return all.map(words).joined(separator: " ") }
        return (e["message"] ?? e["msg"] ?? e).text.map(inner) ?? (e == .null ? "" : e.encoded)
    }
    /// LM Studio wraps the whole answer of its engine in a sentence. What the engine said is the reason.
    private static func inner(_ said: String) -> String {
        guard let at = said.range(of: #"{"error""#), at.lowerBound > said.startIndex, let e = JSON.parse(String(said[at.lowerBound...]))?["error"] else { return said }
        return words(e)
    }
}

/// An error that says the model takes no photos. One about the size or format of a picture says nothing about the model.
nonisolated enum PhotoRefusal {
    static func told(_ e: ServerError) -> Bool {
        func has(_ words: String) -> Bool { e.said.range(of: words, options: [.regularExpression, .caseInsensitive]) != nil }
        return e.kind == .refused && ![401, 402, 403, 408, 429].contains(e.code) && has("image|vision|multi-?modal")
            && has(#"(not|n.t) support(ed)?\b|no endpoints found that support|not enabled|not a multi-?modal|at most 0 image|unknown variant"#)
            && !has("format|too large|size|resolution|mime|media type|webp|corrupt")
    }
}

/// Reads a chat completion stream line by line. An answer that stops early is a fault and never a short answer, and a tool call
/// that was cut is never passed on.
nonisolated struct ChatStream {
    private(set) var ended = false
    private var finish: String?
    private var served: String?
    private var calls: [Int: ToolCall] = [:]
    private var thinking = Thinking()

    init(served: String? = nil) { self.served = served }

    mutating func read(_ line: String) throws -> [ChatEvent] {
        guard !ended, line.hasPrefix("data:") else { return [] }
        let data = line.dropFirst(5).trimmingCharacters(in: .whitespaces)
        if data == "[DONE]" { ended = true; return [] }
        guard let o = try? JSONSerialization.jsonObject(with: Data(data.utf8)) as? [String: Any] else { return [] }
        // Once the answer has begun, a fault can only come as a part of it.
        if let e = o["error"], !(e is NSNull) { let e = JSON.parse(data)?["error"] ?? .null; throw ServerError.refused(e["code"]?.count ?? 0, error: e) }
        if let m = o["model"] as? String { served = m }
        var out: [ChatEvent] = []
        if let u = o["usage"] as? [String: Any] {
            let cached = (u["prompt_tokens_details"] as? [String: Any])?["cached_tokens"] as? Int
            out.append(.usage(Usage(prompt: u["prompt_tokens"] as? Int ?? 0, cached: cached ?? 0, completion: u["completion_tokens"] as? Int ?? 0, told: cached != nil, cost: (u["cost"] as? NSNumber)?.doubleValue)))
        } else if let t = o["timings"] as? [String: Any], let cached = t["cache_n"] as? Int {
            out.append(.usage(Usage(prompt: (t["prompt_n"] as? Int ?? 0) + cached, cached: cached, completion: t["predicted_n"] as? Int ?? 0)))
        }
        guard let choice = (o["choices"] as? [[String: Any]])?.first else { return out }
        if let f = choice["finish_reason"] as? String { finish = f }
        guard let delta = choice["delta"] as? [String: Any] else { return out }
        if let r = delta["reasoning_content"] as? String, !r.isEmpty { out.append(.reasoning(r, echo: true)) }
        else if let r = delta["reasoning"] as? String, !r.isEmpty { out.append(.reasoning(r)) }
        if let t = delta["content"] as? String, !t.isEmpty { out += thinking.take(t) }
        // Null in the list means the same as nothing there, and the calls beside it still count.
        for c in (delta["tool_calls"] as? [Any] ?? []).compactMap({ $0 as? [String: Any] }) {
            let i = c["index"] as? Int ?? 0
            var call = calls[i] ?? ToolCall(id: "", name: "", arguments: "")
            if let id = c["id"] as? String { call.id = id }
            let f = c["function"] as? [String: Any]
            call.name += f?["name"] as? String ?? ""
            call.arguments += f?["arguments"] as? String ?? ""
            calls[i] = call
            if call.name == DocWrite.name, let more = f?["arguments"] as? String, !more.isEmpty { out.append(.writing(index: i, more)) }
        }
        return out
    }

    /// The words that were still held back. Call it when no more lines come, also after a fault.
    mutating func rest(lost: Bool = false) -> [ChatEvent] { thinking.end(whole: !lost && calls.isEmpty && finish != "length" && (ended || finish != nil)) }

    /// Call it once, after `rest`.
    func close() throws -> [ChatEvent] {
        guard ended || finish != nil else { throw ServerError.lost }
        let whole = calls.sorted { $0.key < $1.key }.map { i, c in
            ToolCall(id: c.id.isEmpty ? "call_\(i)" : c.id, name: c.name, arguments: c.arguments.isEmpty ? "{}" : c.arguments)
        }
        return (whole.isEmpty ? [] : [.calls(whole)]) + [.done(finish: finish, model: served)]
    }
}
