import Foundation
import UIKit

/// The messages that still have to be read for Your people, so that one is not lost when the app is killed or no server answers. Only their
/// numbers are kept, never their words. The same as `PeopleWaits` of the Android app.
struct PeopleWaits {
    /// `again` when it is read for the second time, which is the last.
    struct One: Codable, Equatable { let chat: UUID, message: UUID; var asked = false, again = false }
    let defaults: UserDefaults
    private static let key = "peopleWaits"
    var all: [One] { defaults.data(forKey: Self.key).flatMap { try? JSONDecoder().decode([One].self, from: $0) } ?? [] }
    private func save(_ l: [One]) { defaults.set(try? JSONEncoder().encode(l), forKey: Self.key) }
    func put(_ one: One) { save(all.filter { $0.message != one.message } + [one]) }
    func drop(_ message: UUID) { let l = all, left = l.filter { $0.message != message }; if left.count < l.count { save(left) } }
}

/// What came of reading a message: nil `cards` when it is not worth reading, and `failed` when nobody answered.
struct PeopleRead { var cards: [PeopleCard]?, failed = false }

/// Writes what a chat tells about somebody of Your people onto their page, see `PeopleNote`. The same as `PeopleDesk` of the Android app.
extension ChatModel {
    /// No answer waits for these, so they leave room for a server that answers one after the other.
    private static let judge = 10.0, reading = 60.0
    /// So long the folder tool waits for a message that is still being read.
    private static let patience = 15.0
    private var openPeople: Folder? { app.store.everyFolder.first { $0.isPeople && $0.state == .kept } }
    private var today: Day { Day(.now, app.folders.work.zone) }
    private func book(_ f: Folder) -> People.Book { People.Book(f.entries, today: today, zone: app.folders.work.zone) }
    private func cards(_ l: some Sequence<Entry>) -> [PeopleCard] { l.compactMap { $0.kind == .folder ? FolderSlip($0.text)?.people : nil } }

    /// The cards that the message `id` led to, so that a second try neither notes nor asks twice.
    private func cards(of id: UUID) -> [PeopleCard] { cards(entries).filter { $0.message == id } }

    /// Has the question `asked` read beside the answer, and gives the lines for its tail: what came of the messages before, and which people of
    /// the list this one names. No server is asked for them. Blank when it is about none of them.
    func peopleTail(_ asked: Entry?) -> String {
        guard !temporary, run == nil, let asked, asked.kind == .text, app.settings.level(FolderTool.tool) == .auto, let f = openPeople,
              let line = FolderTool.lines([asked]).first, !line.pasted, let at = entries.firstIndex(of: asked) else { return "" }
        let before = cards(entries[..<at].reversed().prefix { $0.role != .user }.reversed()).map { $0.news(today) }
        let found = cards(of: asked.id); if found.isEmpty, peopleReads[asked.id] == nil { _ = readPeople(asked.id, line.text, f, asked: false) }
        let beside = found.isEmpty ? PeopleNote.beside(book(f).there(line.text).prefix(3).map(\.name), tool: FolderTool.tool.name) : ""
        return (before + found.map { $0.tail(today) } + [beside]).filter { !$0.isEmpty }.map { "\n\n[\($0)]" }.joined()
    }

    /// Reads the message `id` and puts what comes of it into the chat. It goes on when the answer has ended, and with the time of iOS when the app
    /// is left. A message that is not read to its end waits in `PeopleWaits`, unless this is the second time.
    private func readPeople(_ id: UUID, _ text: String, _ f: Folder, asked: Bool, again: Bool = false) -> Task<PeopleRead, Never> {
        let waits = PeopleWaits(defaults: app.defaults)
        if let chat { waits.put(.init(chat: chat.id, message: id, asked: asked, again: again)) }
        readsPeople += 1
        let work = Task { [self] in
            var grace = UIBackgroundTaskIdentifier.invalid
            func over() { UIApplication.shared.endBackgroundTask(grace); grace = .invalid }
            grace = UIApplication.shared.beginBackgroundTask { over() }
            defer { over(); readsPeople -= 1 }
            let got = await read(text, f, asked: asked, id), found = got.cards
            // The card stands under what told it, and nobody is taken there from what they read.
            found?.forEach { add(Entry(order: 0, role: .system, kind: .folder, text: FolderSlip($0).text)); entries.last?.another = nil; entries.last?.place = nil }
            if !got.failed || again { waits.drop(id) }
            if got.failed { peopleReads[id] = nil }
            return got
        }
        peopleReads[id] = work
        return work
    }

    /// Reads once more what `one` names, see `Router.readPeople`.
    func readAgain(_ one: PeopleWaits.One) async {
        guard let e = entries.first(where: { $0.id == one.message }), let line = FolderTool.lines([e]).first, let f = openPeople, !one.again, cards(of: e.id).isEmpty else { return PeopleWaits(defaults: app.defaults).drop(one.message) }
        _ = await readPeople(e.id, line.text, f, asked: one.asked, again: true).value
    }

    /// The folder tool was asked to note the message `line`. What the message led to already stands. Blank when it says nothing about anybody.
    func notePeople(_ line: ChatLine) async -> String {
        guard !temporary, let f = openPeople, entries.contains(where: { $0.id == line.id }) else { return "" }
        let work = Task { [self] () -> [PeopleCard]? in
            let first = await peopleReads[line.id]?.value, there = cards(of: line.id)
            if !there.isEmpty { return there }
            if let first = first?.cards { return first }
            let got = await readPeople(line.id, line.text, f, asked: true).value
            return got.failed ? nil : got.cards ?? []
        }
        let late = AsyncStream<[PeopleCard]?> { c in
            let a = Task { c.yield(await work.value); c.finish() }, b = Task { if (try? await Task.sleep(for: .seconds(Self.patience))) != nil { c.yield(nil); c.finish() } }
            c.onTermination = { _ in a.cancel(); b.cancel() }
        }
        var read: [PeopleCard]?
        for await l in late { read = l; break }
        guard let found = read else { return StepText.forModel("The message is still being read. A card on the screen shows what is noted from it. Nothing is noted yet. Say so in one short sentence.") }
        return found.isEmpty ? "" : StepText.forModel(found.map { $0.tail(today) }.joined(separator: "\n"))
    }

    private func read(_ text: String, _ f: Folder, asked: Bool, _ id: UUID) async -> PeopleRead {
        guard text.count <= PeopleNote.longest else { return PeopleRead() }
        // "Tomorrow" is told from the day of the message.
        let today = entries.first { $0.id == id }.map { Day($0.created, app.folders.work.zone) } ?? self.today
        let state = JSON.obj(("message", .string(text)))
        let said = await app.decide([Question(name: "other", words: PeopleNote.other), Question(name: "worth", words: PeopleNote.worth), Question(name: "private", words: PeopleNote.secret), Question(name: "doubt", words: PeopleNote.doubt), Question(name: "plain", words: PeopleNote.plain)], state, seconds: Self.judge)
        var say: PeopleNote.Say?
        if let o = said.chance("other"), let w = said.chance("worth"), let p = said.chance("private"), let d = said.chance("doubt"), let e = said.chance("plain") { say = .init(other: o, worth: w, secret: p, doubt: d, plain: e) }
        // Without a word of the decision model nobody knows whether somebody new is meant.
        guard asked || PeopleNote.reads(text, book(f), say) else { return PeopleRead(failed: said == .silent) }
        guard let raw = await answer(PeopleNote.input(text, today)), let found = PeopleNote.of(raw, text, book(f), today, say) else { return PeopleRead(failed: true) }
        var out: [PeopleCard] = []
        for var x in found {
            if !x.options.isEmpty, x.state != .which {
                x = PeopleNote.settled(x, await app.decide([PeopleNote.whose(x, today, PeopleNote.names(x, book(f)))], state, seconds: Self.judge).odds("whose"))
            }
            // From a chat on private notes nothing goes to an open page without a tap.
            if x.state == .keep, secret != 0 { x.state = .ask }
            // The chat or the message can be gone by now, and then nothing is written of it.
            guard chat?.modelContext != nil, entries.contains(where: { $0.id == id }) else { return PeopleRead(cards: []) }
            let card = PeopleCard(folder: f.id, state: x.state, person: x.person, name: x.name, notes: x.notes, options: x.options, secret: x.secret, message: id)
            if x.state != .keep { out.append(card) } else if let kept = keep(card, x.person) { out.append(kept) }
        }
        return PeopleRead(cards: out)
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
        if card.secret {
            for n in card.notes { card.added += (work.keepPrivate(f, id, n.words)?.newNotes ?? []).map { -$0 } }
            guard card.added.contains(where: { $0 < 0 }) else { return nil }
            // Its words are behind the lock now, so the card has them no more.
            card.state = .kept; card.person = id; card.name = p.name; card.notes = []; card.options = []
            card.wrote = (f.entries + f.privates.map(PeopleCard.stands)).filter { card.added.contains($0.id) }
            return card
        }
        let (change, add) = PeopleNote.entries(card.notes, p, today)
        if !change.isEmpty { save(change) }
        for l in add { save([], l) }
        if card.added.isEmpty, card.was.isEmpty { return nil }
        card.state = .kept; card.person = id; card.name = p.name; card.options = []
        card.wrote = f.entries.filter { e in card.added.contains(e.id) || card.was.contains { $0.id == e.id } }
        return card
    }
    /// A tap on the card `e`: what it has goes to `person`, 0 for somebody new.
    func choosePerson(_ e: Entry, _ person: Int) {
        guard let card = FolderSlip(e.text)?.people, card.state != .kept, card.state != .undone, var kept = keep(card, person) else { return }
        kept.tapped = true; e.text = FolderSlip(kept).text; try? store.context.save()
    }
    /// Takes back what the card `e` wrote and nobody changed since. False when it wrote nothing.
    @discardableResult func undoPerson(_ e: Entry, tapped: Bool = true) -> Bool {
        guard var card = FolderSlip(e.text)?.people, card.state == .kept, let f = app.folders.folder(card.folder) else { return false }
        let back = app.folders.work.backPeople(f, card)
        card.state = .undone; card.added = []; card.was = []; card.wrote = []; card.tapped = tapped; card.stay = back.stay; card.all = back.all
        e.text = FolderSlip(card).text; try? store.context.save()
        return true
    }
}
