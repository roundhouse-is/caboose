import CryptoKit
import Foundation

/// A chat as OpenAI's Responses format wants it, for servers that take nothing else:
/// https://developers.openai.com/siwc/token-sharing-open-source.
///
/// Every message becomes its items by itself and in its order, and `input` comes last in the body. So what one turn sent is, byte for byte,
/// the beginning of what the next one sends. Fields that this way refuses are not sent, among them any limit for the length of an answer.
nonisolated enum ResponsesBody {
    static let path = "/v1/responses"
    /// Tools are only taken in a named group. The name is part of every call that is sent back.
    static let group = "caboose"
    private static let about = "What Caboose can do on this phone and with the services the person connected."
    private static let longest = 64

    /// `grouped`: the tools go in one named group, as ChatGPT wants them. Other servers take them one by one.
    static func of(_ model: String, _ messages: [JSON], tools: [JSON] = [], choice: String = "auto", grouped: Bool = true) -> JSON {
        let first = messages.first.flatMap { $0["role"]?.text == "system" ? $0 : nil }
        var f: [JSON.Field] = [.init("model", .string(model))]
        if let first, case let t = text(first["content"]), !t.isBlank { f.append(.init("instructions", .string(t))) }
        if !tools.isEmpty { f += [.init("tools", grouped ? group(tools) : .array(functions(tools))), .init("tool_choice", .string(choice))] }
        return .object(f + [.init("store", .bool(false)), .init("stream", .bool(true)), .init("input", .array(input(first == nil ? messages[...] : messages.dropFirst(), grouped: grouped)))])
    }

    private static func functions(_ tools: [JSON]) -> [JSON] {
        tools.compactMap { $0["function"] }.map { f in
            // Left out, `strict` would mean that every field has to be filled in.
            JSON.object([.init("type", .string("function"))] + ["name", "description", "parameters"].compactMap { k in f[k].map { .init(k, $0) } } + [.init("strict", .bool(false))])
        }
    }
    private static func group(_ tools: [JSON]) -> JSON {
        .array([.obj(("type", .string("namespace")), ("name", .string(group)), ("description", .string(about)), ("tools", .array(functions(tools))))])
    }

    private static func input(_ messages: ArraySlice<JSON>, grouped: Bool) -> [JSON] {
        // Some servers count their calls from 0 in every round. Here an id has to be the only one, so a later one gets a number.
        var seen: [String: Int] = [:], now: [String: String] = [:]
        func fresh(_ id: String) -> String {
            let n = (seen[id] ?? 0) + 1, full = n == 1 ? id : "\(id)_\(n)"
            seen[id] = n
            now[id] = full.utf16.count <= longest ? full : "call_" + String(SHA256.hash(data: Data(full.utf8)).map { String(format: "%02x", $0) }.joined().prefix(40))
            return now[id]!
        }
        return messages.flatMap { m -> [JSON] in
            let role = m["role"]?.text ?? ""
            switch role {
            case "tool":
                let id = m["tool_call_id"]?.text ?? ""
                return [.obj(("type", .string("function_call_output")), ("call_id", .string(now[id] ?? id)), ("output", .string(text(m["content"]))))]
            case "assistant":
                let said = text(m["content"])
                return (said.isBlank ? [] : [.obj(("role", .string("assistant")), ("content", .string(said)))]) + (m["tool_calls"]?.items ?? []).map { c in
                    let f = c["function"]
                    let call: [JSON.Field] = [.init("type", .string("function_call")), .init("call_id", .string(fresh(c["id"]?.text ?? ""))), .init("name", .string(f?["name"]?.text ?? ""))]
                    return .object(call + (grouped ? [.init("namespace", .string(group))] : []) + [.init("arguments", .string(f?["arguments"]?.text ?? ""))])
                }
            default:
                let parts = m["content"]?.items?.compactMap(part)
                return [.obj(("role", .string(role == "system" ? "developer" : role)), ("content", parts.map(JSON.array) ?? .string(text(m["content"]))))]
            }
        }
    }

    private static func part(_ p: JSON) -> JSON? {
        switch p["type"]?.text {
        case "text": .obj(("type", .string("input_text")), ("text", .string(p["text"]?.text ?? "")))
        case "image_url": p["image_url"]?["url"].map { .obj(("type", .string("input_image")), ("image_url", $0)) }
        default: nil
        }
    }
    private static func text(_ e: JSON?) -> String { e?.items.map { $0.compactMap { $0["text"]?.text }.joined(separator: "\n") } ?? e?.word ?? "" }
}

/// Reads the stream that answers a `ResponsesBody`. One for each request.
nonisolated struct ResponsesReader {
    /// How an answer ended. Nothing but `whole` and `short` is an answer.
    enum End: Equatable {
        case whole
        /// It is as long as it may get, or was stopped by a filter: the reason as chat completions name it.
        case short(String)
        case failed(JSON, said: String)
        /// It broke off for a reason that nobody has described.
        case broken(String)
    }
    private(set) var end: End?
    private var calls: [Int: JSON] = [:], names: [Int: String] = [:]
    private var spoke = false, part = ""

    /// `line` is one line of the stream. Calls come only with the end of a whole answer, so no half one is ever carried out.
    mutating func take(_ line: String) -> [ChatEvent] {
        guard end == nil, line.hasPrefix("data:"), let o = JSON.parse(String(line.dropFirst(5))) else { return [] }
        let at = o["output_index"]?.count ?? 0, r = o["response"], delta = o["delta"]?.text ?? ""
        switch o["type"]?.text {
        case "response.output_text.delta", "response.refusal.delta": return say(delta, "\(at)/\(o["content_index"]?.count ?? 0)")
        case "response.reasoning_summary_text.delta", "response.reasoning_text.delta": return delta.isEmpty ? [] : [.reasoning(delta)]
        case "response.output_item.added": if let i = o["item"], Self.call(i) { names[at] = i["name"]?.text ?? "" }
        case "response.function_call_arguments.delta":
            // As in `ChatStream`, only a document is shown while it comes.
            if !delta.isEmpty, names[at] == DocWrite.name { return [.writing(index: names.keys.count { $0 < at }, delta)] }
        case "response.output_item.done": if let i = o["item"], Self.call(i) { calls[at] = i }
        case "response.completed": return finish(r, .whole)
        case "response.incomplete":
            let why = r?["incomplete_details"]?["reason"]?.text ?? ""
            return finish(r, why == "max_output_tokens" ? .short("length") : why == "content_filter" ? .short(why) : .broken(why))
        case "response.failed": fail(r?["error"] ?? .null)
        // Some put the error into a field of its own, others are one themselves.
        case "error": fail(o["error"].flatMap { $0 == .null ? nil : $0 } ?? o)
        default: break
        }
        return []
    }

    private mutating func fail(_ e: JSON) { end = .failed(e, said: e["message"]?.text ?? "") }
    private static func call(_ item: JSON) -> Bool { item["type"]?.text == "function_call" }
    private mutating func say(_ text: String, _ place: String) -> [ChatEvent] {
        if text.isEmpty { return [] }
        let gap = spoke && part != place ? "\n\n" : ""
        spoke = true; part = place
        return [.text(gap + text)]
    }

    private mutating func finish(_ r: JSON?, _ how: End) -> [ChatEvent] {
        end = how
        var out: [ChatEvent] = []
        let items = r?["output"]?.items ?? []
        if !spoke { for (i, m) in items.enumerated() where m["type"]?.text == "message" { for (k, p) in (m["content"]?.items ?? []).enumerated() { out += say((p["text"] ?? p["refusal"])?.text ?? "", "\(i)/\(k)") } } }
        if let u = r?["usage"], u.fields != nil {
            let cached = u["input_tokens_details"]?["cached_tokens"]?.count
            out.append(.usage(Usage(prompt: u["input_tokens"]?.count ?? 0, cached: cached ?? 0, completion: u["output_tokens"]?.count ?? 0, told: cached != nil)))
        }
        if case .broken = how { return out }
        let wanted = calls.isEmpty ? items.filter(Self.call) : calls.sorted { $0.key < $1.key }.map(\.value)
        func word(_ c: JSON, _ k: String) -> String? { c[k]?.text.flatMap { $0.isBlank ? nil : $0 } }
        if how == .whole, !wanted.isEmpty { out.append(.calls(wanted.enumerated().map { i, c in ToolCall(id: word(c, "call_id") ?? "call_\(i)", name: c["name"]?.text ?? "", arguments: word(c, "arguments") ?? "{}") })) }
        let why = if case .short(let s) = how { s } else { wanted.isEmpty ? "stop" : "tool_calls" }
        return out + [.done(finish: why, model: r?["model"]?.text)]
    }
}
