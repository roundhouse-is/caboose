import Foundation

/// What a chat does with folders by itself: their cards at the tail of a question, and the line that offers one under an answer.
extension ChatModel {
    /// The cards of the folders that the newest question `text` is about, for its tail, and the cards of folders that it names and that the chat
    /// does not show yet, which come under the answer so that a tap leads to where it is from. `before` are the tails of the questions before it.
    /// Which are meant the decision model `said`. Where a mail of today can matter the app looks for new mails first, and `waiting` says so. A
    /// `voice` waits less for them. `file`: the message has a picture or file of its own.
    func folderTail(_ text: String, model: String, on: ModelServer?, tool: Bool, before: [String], health: Bool = false, noted: Bool? = nil, said: [UUID: FolderMeant.Said] = [:], file: Bool = false, voice: Bool = false, waiting: (String?) -> Void) async -> (tail: String, named: [FolderSlip]) {
        let desk = app.folders
        // Who turned the tool off wants no folder in a chat.
        guard !temporary, run == nil, desk.any, app.settings.level(FolderTool.tool) != .off else { return ("", []) }
        let window = app.window(of: model, on: on), calls = tool && !app.plain(model, on: on)
        let all = desk.work.all
        let meant = FolderTail.meant(text, all, own: about, health: HealthFacts.own(all).flatMap { health || HealthFacts.names($0, text) ? $0.folder.id : nil }, said: said, file: file)
        let active = meant.first { $0.why == .chat }?.w.id
        var cards: [FolderTail.Card] = [], named: [FolderSlip] = []
        for (w, why, looks) in meant {
            let id = w.folder.id
            var news = ""
            if looks {
                if desk.work.due(w.folder) { waiting("Looking for new mails in \(MailText.header(w.folder.shown))") }
                news = await desk.fresh(id, wait: voice ? FolderDesk.waitLive : FolderDesk.wait)
                waiting(nil)
            }
            if why == .named, !entries.contains(where: { $0.kind == .folder && FolderSlip($0.text)?.folder == id }) { named.append(FolderSlip(id)) }
            let whole = looks ? desk.folder(id).map { FolderWhole($0) } ?? w : w
            // A question from the folder page carries what the person said and what still runs, as earlier questions are never sent.
            let extras = exchange == id && why == .chat ? FolderTail.notes(whole) + [workLine(of: id)].filter { !$0.isEmpty } : []
            let c = FolderTail.card(whole, why, news: news, window: window, tool: calls, extras: extras, person: why == .chat ? person : 0, asked: text, only: why == .person ? FolderAsk.named(whole, text) : [], privates: why == .chat ? app.privateNotes(secret, in: id) : [], noted: noted)
            if why != .shown { desk.saw(c.body) }
            cards.append(c)
        }
        return (FolderTail(cards: cards, active: active, exchange: exchange != nil, health: calls ? HealthFacts.own(all)?.folder.shown : nil,
            people: calls ? all.first { $0.folder.isPeople && $0.folder.state == .kept && !$0.entries.isEmpty }?.folder.shown : nil,
            picture: calls && meant.contains { ($0.why == .chat || $0.why == .named) && $0.w.folder.state == .kept && !$0.w.folder.isPeople } && !ChatPictures.newest(entries).isEmpty).of(before), named)
    }

    /// How many pictures the newest message of the person came with.
    var sentPictures: Int { ChatPictures.newest(entries).count }
    /// Puts the attached file, the document or the picture that a call names `name` into `f`. False when there is none.
    func putPaper(_ name: String, in f: Folder) async throws -> Bool {
        let q = name.trimmingCharacters(in: .whitespacesAndNewlines), desk = app.folders, sent = ChatPictures.meant(q, entries), title = ChatPictures.title(q)
        func put(_ label: String) async throws -> Bool { if let why = await desk.bring(f, pictures: sent, title: label) { throw ToolFault(why) }; return true }
        // "picture" is what the app itself calls the one that was sent, and no document whose name has that word.
        let file = chat?.files.last { $0.name.localizedStandardContains(q) }, now = !ChatPictures.newest(entries).isEmpty
        if !sent.isEmpty, title.isEmpty, now || file == nil { return try await put(title) }
        if let file { return await desk.bring(f, .file(file)) == nil }
        if let doc = chat?.papers.last(where: { $0.name.localizedStandardContains(q) }) { return await desk.bring(f, .document(doc)) == nil }
        if let id = chat?.id, let doc = app.paper(q, for: id), !now || doc.name.localizedCaseInsensitiveCompare(q) == .orderedSame { return await desk.bring(f, .document(doc)) == nil }
        return sent.isEmpty ? false : try await put(now ? title : "Picture from this chat")
    }

    /// What other questions of the folder `id` are still answering.
    private func workLine(of id: UUID) -> String {
        let busy = Router.models.filter { $0 !== self && $0.busy && $0.exchange == id }.compactMap { m in
            m.chat.map { Exchanges.Row(id: $0.id.uuidString, title: $0.title, line: "", state: .working, at: m.began ?? $0.changed) }
        }
        return Exchanges.workLine(busy)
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
        guard let m = FolderOffer.matter(rows.map(\.mail), opened: Set(by.filter { $0.value.opened }.keys), now: Set(by.filter { $0.value.turns.contains(turn) }.keys)) else {
            await checkOrderOffer(chat: chat, answerId: answer.id, rows: rows.map(\.mail), by: by)
            return
        }
        if await checkOrderOffer(chat: chat, answerId: answer.id, rows: rows.map(\.mail), by: by) { return }
        let marks = FolderOffer.marks(m), offers = app.folders.offers
        let nowMs = Int64(Date.now.timeIntervalSince1970 * 1_000)
        guard SuggestionRules.mayConsider(ledger: app.settings.suggestionLedger, kind: .folder, suggestionsEnabled: app.settings.suggestionsOn, nowMs: nowMs),
              !app.store.everyFolder.contains(where: { FolderOffer.has(m, $0.mails) }) else { return }
        let said = await app.decide([FolderOffer.question], FolderOffer.about(m), seconds: FolderOffers.wait)
        switch said {
        case .of:
            guard let p = said.chance(FolderOffer.question.name) else { return }
            if p < FolderOffer.enough { offers.refuse(marks); return }
        case .missing, .unread: guard FolderOffer.plain(m, by) else { return }
        case .silent: return
        }
        // The person may have written on meanwhile.
        guard entries.last(where: { $0.role == .user })?.id == turn, let seed = rows.first(where: { $0.mail.id == m.seed.id }) else { return }
        offers.put(chat, .init(answer: answer.id, mail: seed.id), marks)
        app.settings.suggestionLedger = app.settings.suggestionLedger.recordShown(kind: SuggestionKind.folder.rawValue, offeredAt: nowMs, chatId: chat.uuidString, messageId: answer.id.uuidString)
    }

    @discardableResult
    private func checkOrderOffer(chat: UUID, answerId: UUID, rows: [FolderMail], by: [Int: FolderOffer.Seen]) async -> Bool {
        guard !app.shop.chatOffers.dismissed.contains(chat),
              let opened = rows.filter({ by[$0.id]?.opened == true && !$0.own && !$0.failed && !MailText.suspicious($0.subject, $0.text) }).max(by: { $0.at < $1.at }) else {
            return false
        }
        let newest = ShopGate.judged(opened)
        let modelName = app.list?.helper ?? app.model(.chat)
        let server = app.server
        let budget = app.budget(of: modelName)
        let maxOut = max(budget.maxOut, min(4_096, budget.window / 2))
        let input = MailText.wrap(id: "m", from: newest.name.isBlank ? newest.sender : newest.name, subject: newest.subject, date: Day(newest.at, .current).iso, body: String(newest.text.prefix(4_000)))
        guard let raw = try? await server.once(modelName, OrderRead.system, input, session: "shop-offer", maxOut: maxOut, intent: "background").text,
              let answer = OrderRead.decode(raw) else { return false }
        guard !OrderRead.refuses(answer) else { return false }
        let accepted = OrderRead.accept(text: newest.text, sender: newest.sender, sentAt: newest.at, answer: answer, mailId: newest.id)
        guard accepted.doubt.isEmpty,
              let orderNo = accepted.kept.first(where: { $0.kind == .number && $0.label == "order" })?.value,
              !orderNo.isEmpty else { return false }
        let domain = Providers.domain(newest.sender).lowercased()
        let view = ShopGate.view(subject: newest.subject, sender: newest.sender, name: newest.name, text: newest.text)
        let shopName = ShopGate.seller(answer: answer.shop, view: view, text: newest.text)
        let firstItem = accepted.kept.first { $0.kind == .item }?.words ?? ""
        let parcel = accepted.kept.first { $0.kind == .number && $0.label == "tracking" }?.value ?? ""
        let matching = rows.filter { m in
            (FolderFit.has(m, orderNo) && Providers.domain(m.sender).lowercased() == domain)
                || (!parcel.isEmpty && FolderFit.has(m, parcel))
        }
        let existingId = app.store.orderPages().first { $0.1.number == orderNo && (domain.isEmpty || TrackLink.hostMatches(domain, domain: $0.1.shop)) }?.0.id
        app.shop.chatOffers.put(
            chatId: chat,
            answerId: answerId,
            shopName: shopName,
            // The seller's own domain only: a receipt from a payment service never puts the service's domain on the order.
            shopDomain: ShopGate.shopDomain(view: view, shop: shopName),
            orderNumber: orderNo,
            firstItem: firstItem,
            mails: matching.isEmpty ? [newest] : matching,
            entries: accepted.stored,
            existingFolderId: existingId
        )
        return true
    }
}
