import Foundation

/// JSON that keeps the order of its fields. `JSONSerialization` does not, and a request whose fields move
/// is a new prompt prefix to the server, so everything that is sent is built from this.
nonisolated indirect enum JSON: Sendable, Equatable {
    case null, bool(Bool), int(Int), string(String), array([JSON]), object([Field])

    struct Field: Sendable, Equatable {
        let key: String, value: JSON
        init(_ key: String, _ value: JSON) { self.key = key; self.value = value }
    }

    static func obj(_ fields: (String, JSON)...) -> JSON { .object(fields.map { Field($0.0, $0.1) }) }

    subscript(key: String) -> JSON? {
        guard case .object(let fields) = self else { return nil }
        return fields.first { $0.key == key }?.value
    }
    var text: String? { if case .string(let s) = self { s } else { nil } }

    /// The same bytes the Android app writes for the same value.
    var encoded: String {
        var out = ""
        write(to: &out)
        return out
    }

    private func write(to out: inout String) {
        switch self {
        case .null: out += "null"
        case .bool(let b): out += b ? "true" : "false"
        case .int(let n): out += String(n)
        case .string(let s): Self.quote(s, to: &out)
        case .array(let items):
            out += "["
            for (i, v) in items.enumerated() { if i > 0 { out += "," }; v.write(to: &out) }
            out += "]"
        case .object(let fields):
            out += "{"
            for (i, f) in fields.enumerated() {
                if i > 0 { out += "," }
                Self.quote(f.key, to: &out); out += ":"; f.value.write(to: &out)
            }
            out += "}"
        }
    }

    private static func quote(_ s: String, to out: inout String) {
        out += "\""
        for u in s.unicodeScalars {
            switch u {
            case "\"": out += "\\\""
            case "\\": out += "\\\\"
            case "\n": out += "\\n"
            case "\r": out += "\\r"
            case "\t": out += "\\t"
            case "\u{08}": out += "\\b"
            case "\u{0C}": out += "\\f"
            case _ where u.value < 0x20: out += String(format: "\\u%04x", u.value)
            default: out.unicodeScalars.append(u)
            }
        }
        out += "\""
    }
}

/// The arguments a model sent with a call. A wrong type reads as missing.
nonisolated struct Arguments {
    private let fields: [String: Any]

    /// Nil when the text is not a JSON object.
    init?(_ raw: String) {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let o = try? JSONSerialization.jsonObject(with: Data((t.isEmpty ? "{}" : t).utf8)) as? [String: Any] else { return nil }
        fields = o
    }
    func text(_ key: String) -> String {
        (fields[key] as? String ?? (fields[key] as? NSNumber)?.stringValue ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }
    func int(_ key: String) -> Int? {
        if let n = fields[key] as? NSNumber { return n.intValue }
        return (fields[key] as? String).flatMap { Int($0) }
    }
}
