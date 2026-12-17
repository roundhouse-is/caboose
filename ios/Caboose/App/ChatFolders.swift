import Foundation

/// What a chat does with folders by itself: their cards at the tail of a question, and the line that offers one under an answer.
extension ChatModel {
    /// The cards of the folders that the newest question `text` is about, for its tail, and the cards of folders that it names and that the chat
    /// does not show yet, which come under the answer so that a tap leads to where it is from. `before` are the tails of the questions before it.
    /// With a name or a number the app looks for new mails first, and `waiting` says so.
    func folderTail(_ text: String, model: String, on: ModelServer?, tool: Bool, before: [String], waiting: (String?) -> Void) async -> (tail: String, named: [FolderSlip]) {
        let desk = app.folders
        // Who turned the tool off wants no folder in a chat.
        guard !temporary, run == nil, desk.any, app.settings.level(FolderTool.tool) != .off else { return ("", []) }
        let window = app.window(of: model, on: on), calls = tool && !app.plain(model, on: on)
        let all = desk.work.all
        let meant = FolderTail.meant(text, all, own: about)
        let cardIds = entries.filter { $0.kind == .folder }.compactMap { e in FolderSlip(e.text).flatMap { s in all.first { $0.folder.id == s.folder }?.id } }.grouped { $0 }.map(\.key)
        let active = meant.first { $0.why == .chat }?.w.id ?? (cardIds.count == 1 ? cardIds[0] : nil)
        var cards: [FolderTail.Card] = [], named: [FolderSlip] = []
        for (w, why) in meant {
            let id = w.folder.id, looks = why == .chat || why == .named
            var news = ""
            if looks {
                if desk.work.due(w.folder) { waiting("Looking for new mails") }
                news = await desk.fresh(id)
                waiting(nil)
            }
            if why == .named, !entries.contains(where: { $0.kind == .folder && FolderSlip($0.text)?.folder == id }) { named.append(FolderSlip(id)) }
            let c = FolderTail.card(looks ? desk.folder(id).map { FolderWhole($0) } ?? w : w, why, news: news, window: window, tool: calls)
            if why != .shown { desk.saw(c.body) }
            cards.append(c)
        }
        return (FolderTail(cards: cards, active: active).of(before), named)
    }

    /// Looks at what the last answer was about, beside the screen. Whatever goes wrong only means that there is no line.
    func offerFolder() {
        guard !temporary, let chat, app.folders.starts else { return }
        Task { await lookForMatter(chat.id) }
    }

    private func lookForMatter(_ chat: UUID) async {
        guard about == nil, let at = entries.lastIndex(where: { $0.role == .user }) else { return }
        let turn = entries[at].id, after = entries[(at + 1)...]
        guard let answer = after.last(where: { $0.role == .assistant && $0.kind == .text }), !after.contains(where: { $0.kind == .folder || $0.kind == .fault }) else { return }
        let seen = FolderOffer.seen(entries.filter { $0.role == .user }.compactMap { e in e.kept.map { (id: e.id, kept: $0) } })
        guard FolderOffer.near(seen, turn), let rows = try? await app.folders.work.rows(seen.prefix(FolderOffers.most).map(\.id)) else { return }
        var by: [Int: FolderOffer.Seen] = [:]
        for r in rows { if let s = seen.first(where: { $0.id == r.id }) { by[r.mail.id] = s } }
        guard let m = FolderOffer.matter(rows.map(\.mail), opened: Set(by.filter { $0.value.opened }.keys), now: Set(by.filter { $0.value.turns.contains(turn) }.keys)) else { return }
        let marks = FolderOffer.marks(m), offers = app.folders.offers
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        guard SuggestionRules.mayConsider(ledger: app.settings.suggestionLedger, kind: .folder, suggestionsEnabled: app.settings.suggestionsOn, nowMs: nowMs),
              !app.store.everyFolder.contains(where: { FolderOffer.has(m, $0.mails) }) else { return }
        let said = await app.decide([FolderOffer.question], FolderOffer.about(m), seconds: FolderOffers.wait)
        switch said {
        case .of:
            guard let p = said.chance(FolderOffer.question.name) else { return }
            if p < FolderOffer.enough { offers.refuse(marks); return }
        case .missing: guard FolderOffer.plain(m, by) else { return }
        case .silent: return
        }
        // The person may have written on meanwhile.
        guard entries.last(where: { $0.role == .user })?.id == turn, let seed = rows.first(where: { $0.mail.id == m.seed.id }) else { return }
        offers.put(chat, .init(answer: answer.id, mail: seed.id), marks)
        app.settings.suggestionLedger = app.settings.suggestionLedger.recordShown(kind: SuggestionKind.folder.rawValue, offeredAt: nowMs, chatId: chat.uuidString, messageId: answer.id.uuidString)
    }
}
