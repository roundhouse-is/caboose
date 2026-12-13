import Foundation

/// What an embedding model said.
nonisolated enum Embedded: Sendable {
    /// One for each text, in their order and each of length 1, so that a product of two says how alike they are.
    case of([[Float]])
    /// This model cannot do it, or not for these texts.
    case refused
    /// Late, busy or away: worth another try later.
    case busy
}

nonisolated extension ModelList {
    /// The models listed for it that can read a whole text. A list of names alone does not say what they do, and a paid service bills each
    /// request although nobody chose one of its models for this.
    var embedders: [String] {
        guard kinds, service == nil else { return [] }
        return models.filter { $0.kind == "embedding" && ($0.window == 0 || $0.window >= Meanings.text) }.sorted { ($0.alias ? 0 : 1, $0.id) < ($1.alias ? 0 : 1, $1.id) }.map(\.id)
    }
}

nonisolated extension Server {
    @concurrent func embed(_ texts: [String], model: String, seconds: TimeInterval, intent: String) async -> Embedded {
        let body = JSON.obj(("model", .string(model)), ("input", .array(texts.map(JSON.string))))
        do { return Vector.read(try await post("/v1/embeddings", body, timeout: seconds, intent: intent).0, texts.count).map(Embedded.of) ?? .refused } catch {
            guard let e = error as? ServerError, e.kind == .refused, ![401, 402, 403, 408, 429, 502, 503, 504].contains(e.code) else { return .busy }
            return .refused
        }
    }
}

/// The numbers that say what a text is about.
nonisolated enum Vector {
    static func read(_ body: Data, _ count: Int) -> [[Float]]? {
        struct Row: Decodable { let index: Int?, embedding: [Float] }
        struct Rows: Decodable { let data: [Row] }
        guard let rows = try? JSONDecoder().decode(Rows.self, from: body).data, rows.count == count else { return nil }
        let all = rows.enumerated().map { ($0.element.index ?? $0.offset, $0.element.embedding) }.sorted { $0.0 < $1.0 }.compactMap { unit($0.1) }
        // A model that only rates texts sends one number for each.
        return all.count == count && all.allSatisfy { $0.count > 1 && $0.count == all[0].count } ? all : nil
    }
    private static func unit(_ v: [Float]) -> [Float]? {
        let n = v.reduce(0.0) { $0 + Double($1) * Double($1) }.squareRoot()
        return n > 0 && n.isFinite ? v.map { Float(Double($0) / n) } : nil
    }
    static func data(_ v: [Float]) -> Data { v.withUnsafeBytes { Data($0) } }
    static func of(_ d: Data) -> [Float] { [Float](unsafeUninitializedCapacity: d.count / 4) { b, n in n = d.copyBytes(to: b) / 4 } }
    /// How alike two texts are, 1 at most. Nil when the numbers are not of one kind.
    static func alike(_ a: [Float], _ b: [Float]) -> Double? { a.count == b.count ? zip(a, b).reduce(0.0) { $0 + Double($1.0) * Double($1.1) } : nil }
}
