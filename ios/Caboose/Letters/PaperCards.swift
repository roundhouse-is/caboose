import Foundation

/// The papers of this chat: user papers and letter and bill cards, newest first, twelve at most together. A locked health folder gives none, and a letter kept in a locked health folder gives none from any chat. A source from a card says its words are not in the chat, and carries the confirmed sum of that card when it has one.
extension ChatModel {
    func paperSources(typed: (String) -> Bool) -> [(at: Int, here: Bool, letter: Bool, confirmed: String?, compare: Bool, load: () async throws -> (Paper, Data?))] {
        guard !app.lock.isLocked(chatId: chat?.id, about: about, store: store, links: app.links) else { return [] }
        var all: [(at: Int, here: Bool, letter: Bool, confirmed: String?, compare: Bool, load: () async throws -> (Paper, Data?))] = []
        for at in entries.indices where entries[at].role == .user && entries[at].kind == .text {
            let photos = photos(at: at), files = entries[at].files.filter { !$0.gone }, said = typed(entries[at].text) ? [entries[at].text] : []
            guard !photos.isEmpty || !files.isEmpty || !said.isEmpty else { continue }
            all.append((at, true, false, nil, false, { [self] in
                let pdf = photos.isEmpty ? nil : await BillEye.pages(photos.compactMap(store.data))
                return (try await look(pdf) + Paper(pages: (files.flatMap { $0.text?.parts ?? [] } + said).map { $0.components(separatedBy: .newlines) }, codes: files.flatMap(\.codes)), pdf)
            }))
        }
        all += cardSources()
        return all.sorted { $0.at > $1.at }.prefix(LetterTool.back).map { $0 }
    }

    /// The pages of this chat's letter and bill cards, newest first. A kept letter in a locked health folder is skipped.
    func cardSources() -> [(at: Int, here: Bool, letter: Bool, confirmed: String?, compare: Bool, load: () async throws -> (Paper, Data?))] {
        guard !app.lock.isLocked(chatId: chat?.id, about: about, store: store, links: app.links) else { return [] }
        return entries.indices.reversed().compactMap { at -> (at: Int, here: Bool, letter: Bool, confirmed: String?, compare: Bool, load: () async throws -> (Paper, Data?))? in
            let e = entries[at]
            if e.kind == .letter, let n = e.letter, !n.files.isEmpty || !n.words.isEmpty {
                if n.kept, let f = n.home.flatMap(store.folder), app.lock.isLocked(f) { return nil }
                let asked = n.letter.asked, confirmed = asked.count == 1 && asked[0].sure && !asked[0].value.isEmpty ? asked[0].value : nil
                return (at, false, true, confirmed, false, { [self] in
                    if let pdf = n.files.first.flatMap(store.data) { return (try await look(pdf), pdf) }
                    return (Paper(pages: (words(of: n)?.parts ?? []).map { $0.components(separatedBy: .newlines) }, codes: n.codes), nil)
                })
            }
            if e.kind == .bill, let b = e.bill, let original = b.original, let pdf = store.data(original) {
                let confirmed = b.amount.value.map { a in b.currency.isEmpty ? a : "\(a) \(b.currency)" }
                return (at, false, false, confirmed, !b.matched && b.amount.mark == .compare, { [self] in (try await look(pdf), pdf) })
            }
            return nil
        }
    }
}

/// One short line in the tail that tells the model which paper card stands above the newest message. No sender, amount or account.
nonisolated enum PaperTail {
    static let letter = "A letter card is above this message."
    static let bill = "A bill card is above this message."

    @MainActor static func line(_ entries: [Entry], before asked: Entry?, locked: Bool, offered: Bool = true) -> String {
        guard offered, !locked, let asked, let at = entries.firstIndex(where: { $0 === asked }) else { return "" }
        let card = entries[..<at].last { e in
            (e.kind == .letter && e.letter != nil) || (e.kind == .bill && e.bill != nil)
        }
        guard let card else { return "" }
        return card.kind == .letter ? Self.letter : Self.bill
    }
}
