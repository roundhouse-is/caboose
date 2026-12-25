import Foundation

/// JSON that keeps the order of its fields. `JSONSerialization` does not, and a request whose fields move
/// is a new prompt prefix to the server, so everything that is sent is built from this.
nonisolated indirect enum JSON: Sendable, Equatable {
    case null, bool(Bool), int(Int), number(String), string(String), array([JSON]), object([Field])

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
    var flag: Bool? { if case .bool(let b) = self { b } else { nil } }
    var items: [JSON]? { if case .array(let a) = self { a } else { nil } }
    var fields: [Field]? { if case .object(let f) = self { f } else { nil } }
    /// Seconds and counts, which some servers write as text or with a fraction.
    var count: Int? {
        switch self {
        case .int(let n): n
        case .number(let s), .string(let s): Double(s).flatMap { Int(exactly: $0.rounded()) }
        default: nil
        }
    }
    var double: Double? { switch self { case .int(let n): Double(n); case .number(let s): Double(s); default: nil } }
    var nested: Bool { switch self { case .array, .object: true; default: false } }
    /// A single value as it was written, without its quotes. Nil for nothing and for a list or an object.
    var word: String? { switch self { case .null, .array, .object: nil; case .string(let s): s; default: encoded } }
    static func of(_ d: Double) -> JSON { .number("\(d)") }
    static func parse(_ text: String) -> JSON? { Reader.read(text) }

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
        case .number(let s): out += s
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

/// Reads JSON from a server and keeps the order of its fields, because a tool's parameters go into the prompt. Numbers stay as they were
/// written, and of two fields with one name the last counts.
nonisolated private struct Reader {
    private let b: [UInt8]
    private var i = 0
    private init(_ text: String) { b = Array(text.utf8) }

    static func read(_ text: String) -> JSON? {
        var r = Reader(text)
        guard let v = r.value(64) else { return nil }
        r.space()
        return r.i == r.b.count ? v : nil
    }

    private mutating func space() { while i < b.count, [0x20, 0x0A, 0x0D, 0x09].contains(b[i]) { i += 1 } }
    private mutating func take(_ c: Character) -> Bool {
        space()
        guard i < b.count, b[i] == c.asciiValue else { return false }
        i += 1
        return true
    }
    private mutating func word(_ w: String, _ v: JSON) -> JSON? {
        guard b[i...].starts(with: w.utf8) else { return nil }
        i += w.utf8.count
        return v
    }

    /// `depth` keeps an answer that is nested without end from using up the stack.
    private mutating func value(_ depth: Int) -> JSON? {
        space()
        guard depth > 0, i < b.count else { return nil }
        switch b[i] {
        case UInt8(ascii: "{"):
            i += 1
            var fields: [JSON.Field] = []
            if take("}") { return .object([]) }
            repeat {
                space()
                guard let k = string(), take(":"), let v = value(depth - 1) else { return nil }
                fields.removeAll { $0.key == k }
                fields.append(.init(k, v))
            } while take(",")
            return take("}") ? .object(fields) : nil
        case UInt8(ascii: "["):
            i += 1
            var items: [JSON] = []
            if take("]") { return .array([]) }
            repeat { guard let v = value(depth - 1) else { return nil }; items.append(v) } while take(",")
            return take("]") ? .array(items) : nil
        case UInt8(ascii: "\""): return string().map(JSON.string)
        case UInt8(ascii: "t"): return word("true", .bool(true))
        case UInt8(ascii: "f"): return word("false", .bool(false))
        case UInt8(ascii: "n"): return word("null", .null)
        default:
            let from = i
            while i < b.count, "+-.eE0123456789".utf8.contains(b[i]) { i += 1 }
            let s = String(decoding: b[from..<i], as: UTF8.self)
            guard Double(s) != nil else { return nil }
            return Int(s).flatMap { String($0) == s ? .int($0) : nil } ?? .number(s)
        }
    }

    private mutating func string() -> String? {
        guard i < b.count, b[i] == UInt8(ascii: "\"") else { return nil }
        i += 1
        var out: [UInt8] = []
        while i < b.count {
            let c = b[i]
            i += 1
            if c == UInt8(ascii: "\"") { return String(decoding: out, as: UTF8.self) }
            guard c == UInt8(ascii: "\\") else { out.append(c); continue }
            guard i < b.count else { return nil }
            let e = b[i]
            i += 1
            switch e {
            case UInt8(ascii: "n"): out.append(0x0A)
            case UInt8(ascii: "r"): out.append(0x0D)
            case UInt8(ascii: "t"): out.append(0x09)
            case UInt8(ascii: "b"): out.append(0x08)
            case UInt8(ascii: "f"): out.append(0x0C)
            case UInt8(ascii: "\""), UInt8(ascii: "\\"), UInt8(ascii: "/"): out.append(e)
            case UInt8(ascii: "u"):
                guard var u = hex() else { return nil }
                // Two halves make one character beyond the first 65,536.
                if (0xD800..<0xDC00).contains(u), i + 1 < b.count, b[i] == UInt8(ascii: "\\"), b[i + 1] == UInt8(ascii: "u") {
                    let back = i
                    i += 2
                    if let low = hex(), (0xDC00..<0xE000).contains(low) { u = 0x10000 + (u - 0xD800) << 10 + (low - 0xDC00) } else { i = back }
                }
                out += String(Character(Unicode.Scalar(u) ?? "\u{FFFD}")).utf8
            default: return nil
            }
        }
        return nil
    }
    private mutating func hex() -> UInt32? {
        guard i + 4 <= b.count, let u = UInt32(String(decoding: b[i..<i + 4], as: UTF8.self), radix: 16) else { return nil }
        i += 4
        return u
    }
}

/// The arguments a model sent with a call. A wrong type reads as missing.
nonisolated struct Arguments {
    private let fields: [String: Any]
    /// As the model wrote them, in their order, for a tool on another server.
    let json: JSON

    /// Nil when the text is not a JSON object.
    init?(_ raw: String) {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let o = try? JSONSerialization.jsonObject(with: Data((t.isEmpty ? "{}" : t).utf8)) as? [String: Any] else { return nil }
        fields = o; json = JSON.parse(t) ?? .object([])
    }
    /// Nil when it is not an object.
    init?(json: JSON) { self.init(json.encoded) }
    func text(_ key: String) -> String {
        (fields[key] as? String ?? (fields[key] as? NSNumber)?.stringValue ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }
    func yes(_ key: String) -> Bool { (fields[key] as? NSNumber)?.boolValue ?? (text(key).lowercased() == "true") }
    /// The same call with one value more, or another one.
    func with(_ key: String, _ value: String) -> Arguments { Arguments(JSON.object((json.fields ?? []).filter { $0.key != key } + [.init(key, .string(value))]).encoded) ?? self }
    func int(_ key: String) -> Int? {
        if let n = fields[key] as? NSNumber { return n.intValue }
        return (fields[key] as? String).flatMap { Int($0) }
    }
}
