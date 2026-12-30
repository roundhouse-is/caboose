import Foundation
import SwiftData

/// The words of all messages without case and accents. They are read once and kept while the search is open, so that a letter more costs little.
nonisolated struct SearchTexts: Sendable {
    private struct Text { let chat: UUID, words: String, folded: [UInt8] }
    private let texts: [Text]
    private static let card = Data("\"card\":{".utf8)

    /// Beside the screen, with a context of its own, because a history can be long.
    @concurrent static func read(_ container: ModelContainer) async -> SearchTexts { SearchTexts(ModelContext(container)) }

    init(_ context: ModelContext) {
        var all = FetchDescriptor<Entry>(sortBy: [SortDescriptor(\.order)])
        all.relationshipKeyPathsForPrefetching = [\.chat]
        // What a reading that was ended has is not all, see `SearchReads`.
        texts = (Task.isCancelled ? [] : (try? context.fetch(all)) ?? []).compactMap { e in
            guard !Task.isCancelled, e.kind != .fault, let chat = e.chat?.id else { return nil }
            let words = [.card, .document, .research, .bill, .folder, .letter, .audio, .form].contains(e.kind) ? e.words : e.text
            // The rows of the cards under an answer, without those of a health folder: the search reads beside the screen and does not ask the lock.
            let rows = e.role == .assistant && e.stepData?.range(of: Self.card) != nil ? CardsAside.words(e.steps, locked: true) : ""
            let all = rows.isEmpty ? words : words + "\n" + rows
            return Text(chat: chat, words: all, folded: Self.fold(all))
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

/// The one reading of the texts. It is kept while the search is open, and a new one ends the one before it.
final class SearchReads {
    private var texts: Task<SearchTexts, Never>?
    /// A text was written since it began, so it is good only for the search that waits for it.
    private var old = false
    private var waits = 0
    private let read: @Sendable (ModelContainer) async -> SearchTexts
    init(read: @escaping @Sendable (ModelContainer) async -> SearchTexts = { await SearchTexts.read($0) }) { self.read = read }

    @discardableResult func open(_ container: ModelContainer) -> Task<SearchTexts, Never> {
        if old { drop() }
        if let texts { return texts }
        let task = Task { [read] in await read(container) }
        texts = task
        return task
    }
    /// The search closed. One that still waits goes on with a new reading.
    func drop() { texts?.cancel(); texts = nil; old = false }
    /// A text was written. An answer saves every few seconds, so a search that waits gets the reading it began with, and the next one a new one.
    func wrote() { if waits > 0 { old = true } else { drop() } }
    /// Nil when the search was ended meanwhile.
    func find(_ typed: String, in container: ModelContainer) async -> [UUID: String]? {
        while !Task.isCancelled {
            let task = open(container)
            waits += 1
            let all = await task.value
            waits -= 1
            if !task.isCancelled { return await all.find(typed) }
        }
        return nil
    }
}
