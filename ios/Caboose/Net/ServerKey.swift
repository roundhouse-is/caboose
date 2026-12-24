import Foundation

/// A fixed key for an MCP server and the header it goes in. It is kept as one string: the bare key for `Authorization: Bearer`, or
/// `Name: key` for any other header. A bearer token has no space, so the two cannot be confused.
nonisolated struct ServerKey: Equatable, CustomStringConvertible {
    let header: String, value: String
    var description: String { "ServerKey(\(header))" }
    /// iOS drops only `Authorization` by itself when a redirect leaves the host, so a key in another header follows none.
    var custom: Bool { header.caseInsensitiveCompare("Authorization") != .orderedSame }

    /// Headers the app sets itself, or that would change where or how the request is read.
    private static let reserved: Set = ["accept", "content-type", "content-length", "transfer-encoding", "connection", "host", "mcp-session-id", "mcp-protocol-version"]
    private static func isName(_ s: some StringProtocol) -> Bool { !s.isEmpty && s.utf8.allSatisfy { Set("!#$%&'*+.^_`|~-".utf8).contains($0) || (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) } }
    private static func named(_ header: String) -> String {
        let h = header.trimmingCharacters(in: .whitespaces)
        return h.hasSuffix(":") ? String(h.dropLast()) : h
    }

    /// Said of a key that no header can carry. It is the same line at every field and after every request.
    static let bad = "The key has a character that does not belong there. Copy it again."
    /// The same as a reason inside a longer sentence.
    static let badWhy = "the key has a character that does not belong there"
    /// `key` without what copying puts around it: spaces, line ends and characters that nobody can see. One in the middle stays, because there
    /// a letter may be missing.
    static func clean(_ key: String) -> String {
        func around(_ c: Unicode.Scalar) -> Bool { c.properties.isWhitespace || c.properties.generalCategory == .control || c.properties.generalCategory == .format }
        var k = key.unicodeScalars[...]
        while let c = k.first, around(c) { k.removeFirst() }
        while let c = k.last, around(c) { k.removeLast() }
        return String(String.UnicodeScalarView(k))
    }
    /// Whether a header can carry `key`.
    static func fits(_ key: String) -> Bool { key.unicodeScalars.allSatisfy { (32...126).contains($0.value) } }

    static func of(_ stored: String) -> ServerKey? {
        guard !stored.trimmingCharacters(in: .whitespaces).isEmpty else { return nil }
        if let r = stored.range(of: ": "), isName(stored[..<r.lowerBound]) { return ServerKey(header: String(stored[..<r.lowerBound]), value: String(stored[r.upperBound...])) }
        return ServerKey(header: "Authorization", value: "Bearer \(stored)")
    }
    /// What to keep for the two fields of the add screen.
    static func store(_ header: String, _ key: String) -> String {
        let k = clean(key), h = named(header)
        return h.isEmpty ? k : "\(h): \(k)"
    }
    /// Why the two fields cannot be used, or nil. The line never repeats the key.
    static func problem(_ header: String, _ key: String) -> String? {
        let h = named(header), k = clean(key)
        if !h.isEmpty, !isName(h) { return "The name of the header has letters, digits and hyphens, and no spaces." }
        if reserved.contains(h.lowercased()) { return "Caboose sets that header itself. Use another name." }
        if !h.isEmpty, k.isEmpty { return "Enter the key for this header." }
        return fits(k) ? nil : bad
    }
}
