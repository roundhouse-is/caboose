import Foundation

nonisolated struct ToolCall: Equatable, Sendable { var id: String, name: String, arguments: String }

nonisolated struct Usage: Equatable, Codable, Sendable { var prompt = 0, cached = 0, completion = 0 }

nonisolated enum ChatEvent: Equatable, Sendable {
    case text(String)
    case reasoning
    case calls([ToolCall])
    case usage(Usage)
    case done(finish: String?, model: String?)
}

/// Why a request gave no answer, or only part of one. The message is for the user.
nonisolated struct ServerError: LocalizedError, Equatable {
    enum Kind { case unreachable, refused, cutOff }
    var kind: Kind, code = 0, message: String
    var errorDescription: String? { message }

    static let unreachable = ServerError(kind: .unreachable, message: "Cannot reach the server.")
    static let lost = ServerError(kind: .cutOff, message: "The connection to the server was lost.")
    static func refused(_ code: Int, _ message: String) -> ServerError {
        let words = switch code {
        case 401, 403: "The server refused this key. Check it in Settings."
        case 404: "That model or path is not on this server."
        case 429: "Rate limit or budget reached for this key."
        default: message.isEmpty ? (code > 0 ? "Server error \(code)" : "The server reported an error.") : message
        }
        return ServerError(kind: .refused, code: code, message: words)
    }
    /// The words in an error body, else the start of the body.
    static func words(_ body: Data) -> String {
        if let o = try? JSONSerialization.jsonObject(with: body) as? [String: Any], let e = o["error"] { return text(e) }
        return String(String(decoding: body, as: UTF8.self).prefix(200))
    }
    static func text(_ error: Any) -> String {
        ((error as? [String: Any])?["message"] as? String) ?? (error as? String) ?? ""
    }
}

/// Reads a chat completion stream line by line. An answer that stops early is a fault and never a short answer, and a tool call
/// that was cut is never passed on.
nonisolated struct ChatStream {
    private(set) var ended = false
    private var finish: String?
    private var served: String?
    private var calls: [Int: ToolCall] = [:]

    init(served: String? = nil) { self.served = served }

    mutating func read(_ line: String) throws -> [ChatEvent] {
        guard !ended, line.hasPrefix("data:") else { return [] }
        let data = line.dropFirst(5).trimmingCharacters(in: .whitespaces)
        if data == "[DONE]" { ended = true; return [] }
        guard let o = try? JSONSerialization.jsonObject(with: Data(data.utf8)) as? [String: Any] else { return [] }
        // Once the answer has begun, a fault can only come as a part of it.
        if let e = o["error"], !(e is NSNull) { throw ServerError.refused((e as? [String: Any])?["code"] as? Int ?? 0, ServerError.text(e)) }
        if let m = o["model"] as? String { served = m }
        var out: [ChatEvent] = []
        if let u = o["usage"] as? [String: Any] {
            let cached = (u["prompt_tokens_details"] as? [String: Any])?["cached_tokens"] as? Int ?? 0
            out.append(.usage(Usage(prompt: u["prompt_tokens"] as? Int ?? 0, cached: cached, completion: u["completion_tokens"] as? Int ?? 0)))
        } else if let t = o["timings"] as? [String: Any], let cached = t["cache_n"] as? Int {
            out.append(.usage(Usage(prompt: (t["prompt_n"] as? Int ?? 0) + cached, cached: cached, completion: t["predicted_n"] as? Int ?? 0)))
        }
        guard let choice = (o["choices"] as? [[String: Any]])?.first else { return out }
        if let f = choice["finish_reason"] as? String { finish = f }
        guard let delta = choice["delta"] as? [String: Any] else { return out }
        if let r = delta["reasoning_content"] as? String, !r.isEmpty { out.append(.reasoning) }
        if let t = delta["content"] as? String, !t.isEmpty { out.append(.text(t)) }
        for c in delta["tool_calls"] as? [[String: Any]] ?? [] {
            let i = c["index"] as? Int ?? 0
            var call = calls[i] ?? ToolCall(id: "", name: "", arguments: "")
            if let id = c["id"] as? String { call.id = id }
            let f = c["function"] as? [String: Any]
            call.name += f?["name"] as? String ?? ""
            call.arguments += f?["arguments"] as? String ?? ""
            calls[i] = call
        }
        return out
    }

    /// Call it once, when the lines are over.
    func close() throws -> [ChatEvent] {
        guard ended || finish != nil else { throw ServerError.lost }
        let whole = calls.sorted { $0.key < $1.key }.map { i, c in
            ToolCall(id: c.id.isEmpty ? "call_\(i)" : c.id, name: c.name, arguments: c.arguments.isEmpty ? "{}" : c.arguments)
        }
        return (whole.isEmpty ? [] : [.calls(whole)]) + [.done(finish: finish, model: served)]
    }
}
