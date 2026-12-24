import Foundation

/// An error whose words were written for the person who reads them. The words of any other are for a developer and never reach a screen.
nonisolated protocol Told: LocalizedError {
    /// What the model reads instead, when a server said more than a person should see.
    var said: String { get }
}
extension Told { nonisolated var said: String { "" } }

extension Error {
    /// Its own words when they are meant for a person, else `other`.
    nonisolated func told(_ other: String) -> String { (self as? Told)?.errorDescription.flatMap { $0.isEmpty ? nil : $0 } ?? other }
}

/// Whether a server that said 403 means the key: some answer so, and not with 401, when they do not know it. What the answer has for a
/// program decides, and its words only when that names nothing. Android has the same in `KeyReason`, the cases are in server-faults.json.
nonisolated enum KeyReason {
    private static let key: Set = ["key", "apikey", "token", "credential", "credentials", "authentication", "unauthenticated"]
    /// Then the key is known, and something else is not allowed.
    private static let other: Set = ["quota", "limit", "credit", "credits", "rate", "plan", "billing", "budget", "model", "models", "scope", "scopes", "permission", "permissions", "role", "service"]
    /// The same, about where the request came from. It counts in the words too when a code names the key.
    private static let place: Set = ["ip", "address", "referrer", "referer", "network", "location", "region", "country", "blocked", "restricted", "restriction", "restrictions"]
    /// A code made of these alone says no more than 403 does.
    private static let empty: Set = ["error", "response", "forbidden", "unauthorized", "permission", "access", "denied", "not", "allowed", "request", "invalid", "api", "http", "failed", "fail"]

    private static func parts(_ s: String) -> [String] {
        s.replacingOccurrences(of: "([a-z])([A-Z])", with: "$1 $2", options: .regularExpression).lowercased()
            .split { !("a"..."z").contains($0) }.map(String.init)
    }
    private static func about(_ p: [String]) -> Bool { p.contains(where: key.contains) && !p.contains(where: { other.contains($0) || place.contains($0) }) }

    static func named(_ body: String) -> Bool {
        let (codes, words) = read(body)
        return codes.isEmpty ? about(words) : codes.contains(where: about) && !words.contains(where: place.contains)
    }
    /// It says no to the place, the network or the app that asks.
    static func placed(_ body: String) -> Bool { let (codes, words) = read(body); return (codes.joined() + words).contains(where: place.contains) }

    /// The codes of an answer that say something, and its words.
    private static func read(_ body: String) -> ([[String]], [String]) {
        let root = JSON.parse(body)
        guard let whole = root?.items?.first ?? root, whole.fields != nil else {
            return ([], body.count <= 300 && body.first(where: { !$0.isWhitespace }) != "<" ? parts(body) : [])
        }
        let why = whole["error"] ?? whole["detail"]
        let all = [whole, why].compactMap { $0 }.filter { $0.fields != nil }.flatMap { [$0] + ($0["details"]?.items ?? []) }
        func texts(_ names: String...) -> [String] { all.flatMap { o in names.compactMap { n in if case .string(let s)? = o[n] { s } else { nil } } } }
        let told = texts("error", "code", "type", "status", "reason"), codes = told.filter { !$0.contains(where: \.isWhitespace) }
        let telling = codes.map(parts).filter { $0.contains { !empty.contains($0) } }
        let words = told.filter { $0.contains(where: \.isWhitespace) } + texts("message", "msg", "detail", "description", "error_description")
        return (telling, parts(String(words.joined(separator: " ").prefix(600))))
    }
}

/// The reason a server gave, for a line on the screen.
nonisolated enum Reason {
    /// " It said: No capacity." or nothing. A page, JSON, the text of an exception and the names of fields are for a developer.
    static func quote(_ said: String) -> String {
        let s = said.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty, s.count <= 300, s.range(of: #"[{}<>\[\]\\\n]|\w_\w|\w::\w|\w\(|https?://|\b\w*(Error|Exception|Traceback)\b|0x[0-9a-fA-F]+"#, options: .regularExpression) == nil else { return "" }
        return " It said: \(s)" + (".!?".contains(s.last!) ? "" : ".")
    }
}
