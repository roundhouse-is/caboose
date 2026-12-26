import Foundation

/// Writes what a chat tells about somebody of Your people onto their page, see `PeopleNote`. The same as `PeopleDesk` of the Android app.
extension ChatModel {
    /// For the answer of the decision model, and for the reading of the sentence. The answer of the chat waits for both.
    private static let judge = 3.0, reading = 10.0
    private var openPeople: Folder? { app.store.everyFolder.first { $0.isPeople && $0.state == .kept } }
    private var today: Day { Day(.now, app.folders.work.zone) }
    private func book(_ f: Folder) -> People.Book { People.Book(f.entries, today: today, zone: app.folders.work.zone) }
    private func cards(_ l: some Sequence<Entry>) -> [PeopleCard] { l.compactMap { $0.kind == .folder ? FolderSlip($0.text)?.people : nil } }

    /// Reads the question `asked` and gives the lines for its tail: what was noted, that a card asks, what was tapped on the card before, or which
    /// people of the list the message names. Blank when it is about none of them.
    func peopleTail(_ asked: Entry?, waiting: (String?) -> Void) async -> String {
        guard !temporary, run == nil, let asked, asked.kind == .text, app.settings.level(FolderTool.tool) == .auto, let f = openPeople,
              let line = FolderTool.lines([asked]).first, !line.pasted, let at = entries.firstIndex(of: asked) else { return "" }
        let before = cards(entries[..<at].reversed().prefix { $0.role != .user }.reversed()).compactMap { $0.news(today) }
        // A second try of the same question neither notes nor asks twice.
        var found = cards(entries[(at + 1)...])
        if found.isEmpty { found = await read(line.text, f, asked: false, waiting: waiting); found.forEach { put(FolderSlip($0)) } }
        waiting(nil)
        var said = before + found.map { $0.tail(today) }
        // Only the names that were typed. What is written on the pages stays there until the folder tool is asked.
        if found.isEmpty { said += book(f).there(line.text).prefix(3).map { "\($0.name) is in the user's folder \(People.name). If the answer depends on what the user wrote there, call \(FolderTool.tool.name) with the name \(People.name) and search \($0.name)." } }
        return said.map { "\n\n[\($0)]" }.joined()
    }

    /// The folder tool was asked to note the message `line`. What the message led to already stands. Blank when it says nothing about anybody.
    func notePeople(_ line: ChatLine) async -> String {
        guard !temporary, let f = openPeople, let at = entries.firstIndex(where: { $0.id == line.id }) else { return "" }
        var found = cards(entries[(at + 1)...].prefix { $0.role != .user })
        if found.isEmpty { found = await read(line.text, f, asked: true) { _ in }; found.forEach { put(FolderSlip($0)) } }
        return found.isEmpty ? "" : StepText.forModel(found.map { $0.tail(today) }.joined(separator: "\n"))
    }

    private func read(_ text: String, _ f: Folder, asked: Bool, waiting: (String?) -> Void) async -> [PeopleCard] {
        guard text.count <= PeopleNote.longest else { return [] }
        let state = JSON.obj(("message", .string(text)))
        let said = await app.decide([Question(name: "other", words: PeopleNote.other), Question(name: "worth", words: PeopleNote.worth), Question(name: "private", words: PeopleNote.secret)], state, seconds: Self.judge)
        var say: PeopleNote.Say?
        if let o = said.chance("other"), let w = said.chance("worth"), let p = said.chance("private") { say = .init(other: o, worth: w, secret: p) }
        guard asked || PeopleNote.reads(text, book(f), say) else { return [] }
        waiting("Looking at \(People.name)")
        guard let raw = await answer(PeopleNote.input(text, today)), let found = PeopleNote.of(raw, text, book(f), today, say) else { return [] }
        var out: [PeopleCard] = []
        for var x in found {
            if !x.options.isEmpty, x.state != .which {
                x = PeopleNote.settled(x, await app.decide([PeopleNote.whose(x, today, x.options.compactMap { book(f).person($0)?.name })], state, seconds: Self.judge).odds("whose"))
            }
            let card = PeopleCard(folder: f.id, state: x.state, person: x.person, name: x.name, notes: x.notes, options: x.options, secret: x.secret)
            if x.state != .keep { out.append(card) } else if let kept = keep(card, x.person) { out.append(kept) }
        }
        return out
    }
    /// What the small model says, or nil when it does not answer in time.
    private func answer(_ input: String) async -> String? {
        guard let model = try? await app.folders.shortModel() else { return nil }
        let work = Task { try? await model.ask(PeopleNote.system, input) }
        let late = Task { try await Task.sleep(for: .seconds(Self.reading)); work.cancel() }
        defer { late.cancel() }
        return await withTaskCancellationHandler { await work.value } onCancel: { work.cancel() }
    }

    /// Writes what `card` has onto the page of `person`, 0 for somebody new of that name. Nil when it cannot be written.
    private func keep(_ card: PeopleCard, _ person: Int) -> PeopleCard? {
        guard let f = app.folders.folder(card.folder), f.state == .kept else { return nil }
        let work = app.folders.work
        var card = card, id = person
        func save(_ change: [FolderEntry] = [], _ add: [FolderEntry] = []) { if let w = work.savePeople(f, change: change, add: add) { card.added += w.added; card.was += w.entries } }
        if id == 0 { save([], [FolderEntry(kind: .person, value: card.name, quote: "", mail: 0, at: .distantPast)]); id = card.added.first ?? 0 }
        guard let p = book(f).person(id) else { return nil }
        let (change, add) = PeopleNote.entries(card.notes, p)
        if !change.isEmpty { save(change) }
        for l in add { save([], l) }
        if card.added.isEmpty, card.was.isEmpty { return nil }
        card.state = .kept; card.person = id; card.name = p.name; card.options = []
        return card
    }
    /// A tap on the card `e`: what it has goes to `person`, 0 for somebody new.
    func choosePerson(_ e: Entry, _ person: Int) {
        guard let card = FolderSlip(e.text)?.people, card.state != .kept, card.state != .undone, var kept = keep(card, person) else { return }
        kept.tapped = true; e.text = FolderSlip(kept).text; try? store.context.save()
    }
    /// Takes back what the card `e` wrote. False when it wrote nothing.
    @discardableResult func undoPerson(_ e: Entry, tapped: Bool = true) -> Bool {
        guard var card = FolderSlip(e.text)?.people, card.state == .kept, let f = app.folders.folder(card.folder) else { return false }
        app.folders.work.undoPeople(f, .init(entries: card.was, added: card.added))
        card.state = .undone; card.added = []; card.was = []; card.tapped = tapped
        e.text = FolderSlip(card).text; try? store.context.save()
        return true
    }
}
