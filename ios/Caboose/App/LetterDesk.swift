import Foundation

extension Entry {
    var letter: LetterNote? {
        get { kind == .letter ? LetterNote(text) : nil }
        set { if let newValue { text = newValue.text } }
    }
}

/// Reads letters and does what a person taps on their cards. They come in through `BillDesk`, which tells bills and letters apart.
extension ChatModel {
    enum LetterRead { case note(LetterNote), no(String) }
    static let wait = "Wait for the answer first."
    private static let gone = "The paper is no longer on this phone."

    // MARK: Reading

    /// The phone has read the words, the chat model says what they want, and `LetterCheck` keeps what stands on the paper. `here`: the paper is in
    /// a message of this chat.
    func letter(_ paper: Paper, _ pdf: Data?, here: Bool) async throws -> LetterRead {
        let text = LetterCheck.text(paper.pages.map { $0.joined(separator: "\n") })
        guard text.count(where: \.isLetter) >= 20 else { return .no(paper.poor ? LetterSay.poor : LetterSay.nothing) }
        let room = app.budget.fileChars, cut = text.count > room, read = cut ? String(text.prefix(room)) : text
        let known = temporary ? [] : LetterBook(store: store).known + BillBook(store: store).payees.map { Known(sender: $0.name, label: LetterItem.account, value: $0.account, at: $0.last) }
        scanning = "Asking your server about the letter"
        var l: Letter?
        for bare in [false, true] where l == nil {
            guard let said = await ask(LetterCheck.input(read)) else { try Task.checkCancellation(); return .no(LetterSay.noServer) }
            l = LetterCheck.of(said, read, today: Day(.now, .current), region: Locale.current.region?.identifier ?? "", known: known, cut: cut, bare: bare)
        }
        guard let l else { return .no(LetterSay.unread) }
        try Task.checkCancellation()
        let kind = paper.bill(today: Self.today()).kind
        var n = LetterNote(letter: l, codes: paper.codes, pays: kind == .pay || kind == .several, here: here)
        n.files = try pdf.map { [try store.keep($0, as: "pdf")] } ?? []
        n.words = try store.keep(FileText(pages: paper.pages.map { $0.joined(separator: "\n") }).data, as: "txt")
        n.home = temporary ? nil : home(text)
        return .note(n)
    }
    /// The words alone, with no tools and nothing of a chat. Nil when nobody answered.
    private func ask(_ words: String) async -> String? {
        let name = app.model(.chat)
        guard app.link != .down, !name.isEmpty, (try? await app.startModel(name) { _ in }) != nil else { return nil }
        return try? await app.server.once(name, LetterCheck.ask(app.settings.spoken), words, session: "letter", maxOut: 4_000, intent: "interactive").text
    }
    /// The one open folder that has a number of this letter, such as the case number.
    private func home(_ text: String) -> UUID? {
        func numbers(_ f: Folder) -> Set<String> {
            let known = FolderPapers.counted(f.mails, f.entries).filter { $0.kind == .number && $0.current && !["phone", "account", "address"].contains($0.label) }.map(\.value)
            return Set(known + f.mails.filter { $0.place == .inside }.map(\.number)).filter { $0.count(where: \.isNumber) >= 4 }
        }
        let fits = store.folders.filter { numbers($0).contains { FolderCheck.has(text, $0) } }
        return fits.count == 1 ? fits[0].id : nil
    }
    func words(of n: LetterNote) -> FileText? { n.words.isEmpty ? nil : store.data(n.words).flatMap { FileText($0) } }

    /// What `letter_read` does. The card comes after the answer.
    func letter(named name: String) async throws -> String {
        defer { scanning = nil }
        var why = "", all = [() async throws -> (Paper, Data?)]()
        if name.isEmpty { all = sources() } else {
            guard !temporary, let f = app.mail.opened.paper(FileMessage.name(name)) else { throw ToolFault("No attachment \"\(name.prefix(80))\" is open. Open it with email_read first.") }
            all = [{ [self] in
                let pdf = f.data.starts(with: Data("%PDF-".utf8)) ? f.data : await BillEye.pages([f.data])
                return pdf == nil ? (Paper(pages: f.text.parts.map { $0.components(separatedBy: .newlines) }), nil) : (try await look(pdf), pdf)
            }]
        }
        for paper in all {
            scanning = "Reading the letter"
            let made: LetterRead
            do { let (p, pdf) = try await paper(); made = try await letter(p, pdf, here: name.isEmpty) } catch { try Task.checkCancellation(); made = .no(LetterSay.nothing) }
            switch made {
            case .note(let n): readLetters.append(n); return LetterTool.shown
            case .no(let w): if w == LetterSay.noServer { throw ToolFault(w) }; why = w
            }
        }
        throw ToolFault(why.isEmpty ? LetterTool.none : "\(why) No card is shown.")
    }
    /// The papers of this chat, the newest message first: its photos, its files, and typed words that are long enough to be a letter.
    private func sources() -> [() async throws -> (Paper, Data?)] {
        entries.indices.filter { entries[$0].role == .user && entries[$0].kind == .text }.suffix(LetterTool.back).reversed().compactMap { at in
            let photos = photos(at: at), files = entries[at].files.filter { !$0.gone }, typed = entries[at].text.count >= LetterTool.long ? [entries[at].text] : []
            guard !photos.isEmpty || !files.isEmpty || !typed.isEmpty else { return nil }
            return { [self] in
                let pdf = photos.isEmpty ? nil : await BillEye.pages(photos.compactMap(store.data))
                return (try await look(pdf) + Paper(pages: (files.flatMap { $0.text?.parts ?? [] } + typed).map { $0.components(separatedBy: .newlines) }, codes: files.flatMap(\.codes)), pdf)
            }
        }
    }

    /// The card of a bill as the letter that it is too: a notice of a fine or a fee has more days than the one to pay by.
    func letter(of e: Entry) {
        guard let pdf = e.bill?.original.flatMap(store.data) else { hint = Self.gone; return }
        reads("Reading the letter") { [self] in
            switch try await letter(try await look(pdf), pdf, here: false) { case .note(let n): put(n); case .no(let why): hint = why }
        }
    }

    // MARK: From the card

    private var book: LetterBook { LetterBook(store: store) }
    /// What the card says after a day was put right, or nil when no notice changed.
    @discardableResult func fix(_ e: Entry, _ f: (LetterNote) -> LetterNote) -> String? {
        guard let (was, now) = book.change(e, f), was.reminders != now.reminders else { return nil }
        return now.reminders.isEmpty ? "Nothing reminds you of this letter any more." : "The reminders follow the change."
    }
    func done(_ e: Entry, _ i: LetterItem? = nil) {
        book.change(e) { n in
            let today = Day(.now, .current)
            if let i { return n.did(i, today) }
            var n = n
            n.doneOn = today.iso
            return n
        }
    }
    /// The notices that are still ahead come back too.
    func undone(_ e: Entry, _ i: LetterItem? = nil) { book.change(e) { i.map($0.undid) ?? $0.undone() } }
    /// Every day of the card gets its notices. False when iOS does not let Caboose tell anybody.
    func remindLetter(_ e: Entry) async -> Bool {
        guard !temporary else { return false }
        await Bell.ask()
        guard await Bell.may() else { return false }
        book.change(e) { var n = $0; n.since = Moment(.now, .current).iso; n.reminders = []; return n }
        return true
    }
    /// One question lists all the days, and one OK saves them. False while an answer is on its way.
    func calendar(_ n: LetterNote) -> Bool {
        guard let tool = Tools.named(EventPlan.name) else { return false }
        return run(tool, LetterSteps.events(n.letter, LetterSteps.ahead(n.letter, Day(.now, .current))))
    }
    /// The answer is written in the chat, where it can be changed, copied, or made a draft in the mailbox. Nothing is sent by it. False while
    /// another one is on its way.
    func answer(_ n: LetterNote) -> Bool {
        guard !busy else { return false }
        let words = n.here ? nil : words(of: n)
        // Only the app's own words are in the message. What the letter says stays in the file, which is marked as data.
        let ask = words != nil ? "Write my answer to this letter" : "Write my answer to the letter above"
        submit("\(ask), in the language of the letter. Leave a gap in square brackets for what you do not know. Only write it, do not send it.", files: words.map { [.init(name: "letter", text: $0)] } ?? [])
        return true
    }
    /// Puts what the letter says into the folder that has its number.
    func file(_ e: Entry) async {
        guard let n = e.letter, !n.kept, let f = n.home.flatMap(store.folder), f.state == .kept else { return }
        // Its entries name no mail, and the minus keeps them apart from the mails.
        let place = -f.numbered()
        let entries = LetterSteps.entries(n.letter, mail: place, now: .now).map { var i = $0; i.letter = e.id; return i }
        book.change(e) { var n = $0; n.kept = true; return n }
        guard let cur = store.folder(f.id) else { return }
        await app.folders.work.add(cur, entries)
        if let now = e.letter, let cur = store.folder(f.id) {
            cur.letter(e.id, done: LetterSteps.did(now, now: .now))
            try? store.context.save()
        }
    }
}
