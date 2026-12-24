import Foundation
import SwiftData

/// The words of all messages without case and accents. They are read once and kept while the search is open, so that a letter more costs little.
nonisolated struct SearchTexts: Sendable {
    private struct Text { let chat: UUID, words: String, folded: [UInt8] }
    private let texts: [Text]

    /// Beside the screen, with a context of its own, because a history can be long.
    @concurrent static func read(_ container: ModelContainer) async -> SearchTexts { SearchTexts(ModelContext(container)) }

    init(_ context: ModelContext) {
        var all = FetchDescriptor<Entry>(sortBy: [SortDescriptor(\.order)])
        all.relationshipKeyPathsForPrefetching = [\.chat]
        texts = ((try? context.fetch(all)) ?? []).compactMap { e in
            guard e.kind != .fault, let chat = e.chat?.id else { return nil }
            let words = [.card, .document, .research, .bill, .folder, .letter, .audio].contains(e.kind) ? e.words : e.text
            return Text(chat: chat, words: words, folded: Self.fold(words))
        }
    }

    /// As `localizedStandardContains` reads it.
    private static func fold(_ s: String) -> [UInt8] {
        var bytes = Array(s.utf8)
        if bytes.contains(where: { $0 > 127 }) { return Array(s.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: .current).utf8) }
        for i in bytes.indices where bytes[i] >= 65 && bytes[i] <= 90 { bytes[i] += 32 }
        return bytes
    }

    @concurrent func find(_ typed: String) async -> [UUID: String] { lines(typed) }

    /// The line with the words of each chat that has them, from its first message that does.
    func lines(_ typed: String) -> [UUID: String] {
        let q = Self.fold(typed.trimmingCharacters(in: .whitespacesAndNewlines))
        guard !q.isEmpty else { return [:] }
        var found: [UUID: String] = [:]
        for t in texts where found[t.chat] == nil {
            if Task.isCancelled { return [:] }
            guard let at = Self.place(of: q, in: t.folded) else { continue }
            // Folding leaves the ends of lines where they are.
            let row = t.folded[..<at].count { $0 == 10 }
            let line = t.words.utf8.split(separator: 10, maxSplits: row + 1, omittingEmptySubsequences: false).dropFirst(row).first.map { String(Substring($0)) } ?? ""
            found[t.chat] = line.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return found
    }
    private static func place(of q: [UInt8], in text: [UInt8]) -> Int? {
        text.withUnsafeBytes { t in q.withUnsafeBytes { q in
            guard let from = t.baseAddress, let hit = memmem(from, t.count, q.baseAddress!, q.count) else { return nil }
            return from.distance(to: UnsafeRawPointer(hit))
        } }
    }
}
