import Foundation

/// Tools in strict mode: the server holds each call to the schema of its tool, so a call is well formed by construction. Strict mode takes
/// only a part of JSON Schema: every object closed, every property required, an optional one as nullable. A function whose schema cannot be
/// put that way, such as an object with free keys, goes without it. The rules and the bytes are those of `StrictTools` on Android.
nonisolated enum StrictTools {
    /// The keywords that strict mode takes. Others, such as `default` or `minLength`, are left out, and the tool checks what it is given.
    private static let kept: Set<String> = [
        "type", "description", "properties", "required", "additionalProperties", "items", "enum", "const", "anyOf", "$ref", "$defs", "definitions",
        "pattern", "format", "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf", "minItems", "maxItems",
    ]
    private struct Open: Error {}

    private static let made = Made()
    private final class Made: @unchecked Sendable {
        let lock = NSLock()
        var last: [(spec: [JSON], strict: [JSON])] = []
    }

    /// The tool block in strict mode. Made once for each block, so the same tools give the same bytes in every turn.
    static func of(_ spec: [JSON]) -> [JSON] {
        made.lock.withLock {
            if let hit = made.last.first(where: { $0.spec == spec }) { return hit.strict }
            let strict = spec.map(tool)
            made.last = [(spec, strict)] + made.last.prefix(7)
            return strict
        }
    }

    private static func tool(_ t: JSON) -> JSON {
        guard let f = t["function"], f.fields != nil else { return t }
        let p = f["parameters"] ?? .obj(("type", .string("object")), ("properties", .object([])))
        guard let strict = try? schema(p, root: true), strict["type"] == .string("object") else { return t }
        return set(t, "function", set(set(f, "parameters", strict), "strict", .bool(true)))
    }

    /// `o` with `key` set: in its place when it is there, else at the end.
    private static func set(_ o: JSON, _ key: String, _ value: JSON) -> JSON {
        var fields = o.fields ?? []
        if let i = fields.firstIndex(where: { $0.key == key }) { fields[i] = JSON.Field(key, value) } else { fields.append(JSON.Field(key, value)) }
        return .object(fields)
    }

    /// `s` as strict mode takes it. Throws where it cannot be. At the `root`, an object without properties is a tool that takes none.
    static func schema(_ s: JSON, root: Bool = false) throws -> JSON {
        guard let fields = s.fields else { throw Open() }
        if ["oneOf", "allOf", "not", "patternProperties"].contains(where: { s[$0] != nil }) { throw Open() }
        var out = JSON.object(fields.filter { kept.contains($0.key) })
        if let items = s["items"], items.fields != nil { out = set(out, "items", try schema(items)) }
        if let any = s["anyOf"]?.items { out = set(out, "anyOf", .array(try any.map { try schema($0) })) }
        for d in ["$defs", "definitions"] { if let defs = s[d]?.fields { out = set(out, d, .object(try defs.map { JSON.Field($0.key, try schema($0.value)) })) } }
        if types(s).contains("object") || s["properties"] != nil {
            // An object with keys of its own choosing has no schema that closes it.
            if s["properties"] == nil, !root { throw Open() }
            if let a = s["additionalProperties"], a != .bool(false) { throw Open() }
            let props = s["properties"]?.fields ?? []
            let required = Set((s["required"]?.items ?? []).compactMap(\.text))
            out = set(out, "properties", .object(try props.map { p in
                let one = try schema(p.value)
                return JSON.Field(p.key, required.contains(p.key) ? one : nullable(one))
            }))
            out = set(out, "required", .array(props.map { .string($0.key) }))
            out = set(out, "additionalProperties", .bool(false))
        }
        return out
    }

    private static func types(_ s: JSON) -> [String] {
        if let t = s["type"]?.text { return [t] }
        return (s["type"]?.items ?? []).compactMap(\.text)
    }

    /// The same schema that also takes null, which is how strict mode says that a property may be left out.
    private static func nullable(_ s: JSON) -> JSON {
        let t = types(s)
        if t.contains("null") { return s }
        if t.isEmpty || s["$ref"] != nil || s["const"] != nil {
            var any = JSON.obj(("anyOf", .array([s, .obj(("type", .string("null")))])))
            if let d = s["description"] { any = set(any, "description", d) }
            return any
        }
        var out = set(s, "type", .array((t + ["null"]).map { .string($0) }))
        if let e = s["enum"]?.items, !e.contains(.null) { out = set(out, "enum", .array(e + [.null])) }
        return out
    }

    /// The arguments of a strict call without the nulls that stand for what the model left out.
    static func unnull(_ c: ToolCall) -> ToolCall {
        guard let o = JSON.parse(c.arguments.isEmpty ? "{}" : c.arguments), o.fields != nil else { return c }
        return ToolCall(id: c.id, name: c.name, arguments: drop(o).encoded)
    }
    private static let places: Set = ["to", "from", "place"]
    /// Some models write the word null for a place they leave out, and the address lookup finds Van-der-Nüll-Gasse in Vienna for it.
    static func placed(_ c: ToolCall) -> ToolCall {
        guard let f = JSON.parse(c.arguments)?.fields, case let kept = f.filter({ !places.contains($0.key) || ($0.value != .null && $0.value.text != "null") }), kept.count < f.count else { return c }
        return ToolCall(id: c.id, name: c.name, arguments: JSON.object(kept).encoded)
    }
    private static func drop(_ e: JSON) -> JSON {
        switch e {
        case .object(let f): .object(f.filter { $0.value != .null }.map { JSON.Field($0.key, drop($0.value)) })
        case .array(let a): .array(a.map(drop))
        default: e
        }
    }

    /// A refusal that names strict mode.
    static func refused(_ e: ServerError) -> Bool { [400, 422].contains(e.code) && (e.said + " " + e.message).localizedCaseInsensitiveContains("strict") }
}
