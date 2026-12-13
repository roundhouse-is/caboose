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
    private static func clean(_ header: String) -> String {
        let h = header.trimmingCharacters(in: .whitespaces)
        return h.hasSuffix(":") ? String(h.dropLast()) : h
    }

    static func of(_ stored: String) -> ServerKey? {
        guard !stored.trimmingCharacters(in: .whitespaces).isEmpty else { return nil }
        if let r = stored.range(of: ": "), isName(stored[..<r.lowerBound]) { return ServerKey(header: String(stored[..<r.lowerBound]), value: String(stored[r.upperBound...])) }
        return ServerKey(header: "Authorization", value: "Bearer \(stored)")
    }
    /// What to keep for the two fields of the add screen.
    static func store(_ header: String, _ key: String) -> String {
        let k = key.trimmingCharacters(in: .whitespacesAndNewlines), h = clean(header)
        return h.isEmpty ? k : "\(h): \(k)"
    }
    /// Why the two fields cannot be used, or nil. The line never repeats the key.
    static func problem(_ header: String, _ key: String) -> String? {
        let h = clean(header), k = key.trimmingCharacters(in: .whitespacesAndNewlines)
        if !h.isEmpty, !isName(h) { return "The name of the header has letters, digits and hyphens, and no spaces." }
        if reserved.contains(h.lowercased()) { return "Caboose sets that header itself. Use another name." }
        if !h.isEmpty, k.isEmpty { return "Enter the key for this header." }
        return k.unicodeScalars.allSatisfy { (32...126).contains($0.value) } ? nil : "The key has a character that cannot be sent in a header."
    }
}
