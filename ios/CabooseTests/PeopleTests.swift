@testable import Caboose
import Foundation
import SwiftData
import Testing

/// Ages, days and the pages of Your people, as people.json says, and what the person writes into it. The Android app reads the same cases.
@MainActor struct PeopleTests {
    private final class Here {}
    private struct Take: Decodable { struct Born: Decodable { let date: String, value: String }; struct Known: Decodable { let name: String, birth: String? }; let births: [Born], titles: [[String?]], names: [[String]], entries: [Line], found: [Known], expect: [String], said: String }
    private struct Birthdays: Decodable { let today: String, entries: [Line], expect: [String] }
    private struct Doc: Decodable { let birthdays: Birthdays, take: Take, today: String, births: [Birth], ages: [Age], next: [Next], books: [Book], told: Told }
    private struct Birth: Decodable { let text: String, us: Bool?, value: String?, echo: String? }
    private struct Age: Decodable { let value: String, on: String?, today: String, age: String }
    private struct Next: Decodable { let value: String, today: String, next: String? }
    private struct Line: Decodable { let id: Int, kind: FolderEntry.Kind, label: String?, words: String?, value: String?, due: String?, about: Int?, on: String? }
    private struct Book: Decodable { let name: String, entries: [Line], coming: [String], all: [String], stand: String, away: [String]?, find: [String: [String]]?, pages: [String: [String]] }
    private struct Told: Decodable { let entries: [Line], first: Int, lines: [String], asked: [String: [Int]], named: [String: [Int]], alone: [String] }
    private let all: Doc, today: Day
    init() throws {
        all = try JSONDecoder().decode(Doc.self, from: Data(contentsOf: #require(Bundle(for: Here.self).url(forResource: "people", withExtension: "json"))))
        today = try #require(Day(all.today))
    }
    private func day(_ s: String) -> Day { Day(s)! }
    private func book(_ l: [Line], _ now: String? = nil) -> People.Book {
        People.Book(l.map { r in
            var e = FolderEntry(kind: r.kind, label: r.label ?? "", words: r.words ?? "", value: r.value ?? "", due: r.due ?? "", quote: "", mail: 0, at: Moment(day(r.on ?? "2026-12-16"), 720).date(.gmt))
            e.id = r.id; e.about = r.about; return e
        }, today: now.map(day) ?? today, zone: .gmt)
    }
    private func row(_ r: People.Row) -> String { [r.title, r.line, r.extra].filter { !$0.isEmpty }.joined(separator: " | ") }
    private func page(_ p: People.Page) -> [String] {
        (p.role.isEmpty ? [] : [p.role]) + (p.moment.map { ["! " + row($0)] } ?? []) + p.parts.flatMap { s in ["# \(s.head)"] + s.rows.map { (s.ticks ? "[ ] " : "") + row($0) } }
    }

    @Test func aTypedBirthdayIsUnderstood() {
        for c in all.births { let b = People.birth(c.text, today: today, monthFirst: c.us == true); #expect([b?.value ?? "", b?.echo ?? ""] == [c.value ?? "", c.echo ?? ""], "\(c.text)") }
    }
    @Test func agesAreCounted() { for c in all.ages { #expect(People.age(c.value, said: day(c.on ?? c.today), today: day(c.today)) == c.age, "\(c.value) on \(c.today)") } }
    @Test func theNextBirthday() { for c in all.next { #expect(People.next(c.value, today: day(c.today))?.iso ?? "" == c.next ?? "", "\(c.value) on \(c.today)") } }

    @Test func theListAndItsPages() throws {
        for c in all.books {
            let b = book(c.entries)
            #expect(b.coming.map(row) == c.coming, "\(c.name)"); #expect(b.all.map(row) == c.all, "\(c.name)"); #expect(b.stand == c.stand, "\(c.name)")
            if let away = c.away { #expect(b.away.map(\.name) == away) }
            for (words, found) in c.find ?? [:] { #expect(b.find(words).map(row) == found, "\(words)") }
            for (id, lines) in c.pages { let p = try #require(b.person(Int(id)!)); #expect(page(b.page(p)) == lines, "\(c.name), \(id)") }
        }
    }
    @Test func whoComesFromTheContactsAndTheCalendar() {
        let c = all.take, now = day("2026-12-26"), b = book(c.entries, "2026-12-26")
        for x in c.births { #expect(PeopleTake.birth(x.date, today: now) == x.value, "\(x.date)") }
        for t in c.titles { #expect(PeopleTake.whose(t[0] ?? "") == t[1], "\(t)") }
        for t in c.names { #expect(PeopleTake.name(t[0]) == t[1], "\(t)") }
        let found = c.found.map { PeopleTake.Found(name: $0.name, birth: $0.birth ?? "") }
        #expect(PeopleTake.entries(found, b).map { l in l.map { e in e.kind == .person ? "person \(e.value)" : (e.about.map { $0 > 0 ? "\($0): " : "" } ?? "") + "birthday \(e.value)" }.joined(separator: ", ") } == c.expect)
        #expect(PeopleTake.said(PeopleTake.fresh(found, b)) == c.said)
    }
    @Test func whoseBirthdayIsNext() {
        #expect(book(all.birthdays.entries, all.birthdays.today).birthdays.map { "\($0.day.iso) | \($0.title) | \($0.from)" } == all.birthdays.expect)
    }
    @Test func whatAChatReads() { #expect(book(all.told.entries).told([all.told.first]) == all.told.lines) }
    @Test func whoIsAskedAbout() { let b = book(all.told.entries); for (text, l) in all.told.asked { #expect(b.asked(text) == l, "\(text)") }
        for (text, l) in all.told.named { #expect(b.there(text).filter { b.written($0, text) }.map(\.id) == l, "\(text)") }
        #expect(b.told([1], alone: true) == all.told.alone)
    }

    // MARK: What the person writes

    private struct Desk { let work: FolderWork, f: Folder, sam: Int }
    /// Sam, born on 10 January, with his son Tobi, 2, and something for next time.
    private func desk(at now: Date? = nil) throws -> Desk {
        let store = try Store.temporary(), now = now ?? Moment(day("2026-12-26"), 600).date(.gmt)
        let mail = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") })
        let work = FolderWork(store: store, mail: mail, model: { throw CancellationError() }, now: { now }, zone: .gmt, language: "English"), f = work.startPeople()
        let sam = try #require(work.savePeople(f, add: [e(.person, "Sam Okafor", "a friend"), e(.date, "--01-10", label: "birthday", about: FolderWork.first)])).added[0]
        work.savePeople(f, add: [e(.person, "Tobi", "son", about: sam), e(.date, "age:2", label: "birthday", about: FolderWork.first)])
        work.savePeople(f, add: [e(.next, "", "Ask about the move", about: sam)])
        return Desk(work: work, f: f, sam: sam)
    }
    private func e(_ kind: FolderEntry.Kind, _ value: String = "", _ words: String = "", label: String = "", about: Int? = nil) -> FolderEntry {
        var e = FolderEntry(kind: kind, label: label, words: words, value: value, quote: "", mail: 0, at: .distantPast); e.about = about; return e
    }
    private func book(_ d: Desk) -> People.Book { People.Book(d.f.entries, today: day("2026-12-26"), zone: .gmt) }

    /// The mail picker, the papers, the card of a bill, "Move some" and joining two.
    @Test func noSheetOffersYourPeople() throws {
        let d = try desk(), s = d.work.store
        func f(_ name: String, _ state: Folder.State = .kept) -> Folder { let f = Folder(name: name, at: .now); f.state = state; s.context.insert(f); return f }
        let boiler = f("Boiler repair"), order = f("Lumi order"); _ = (f("Old flat", .closed), f("Gone", .removed)); let bills = d.work.startBills()
        let all = s.everyFolder, shop = { (f: Folder) in f.id == order.id }
        #expect(all.contains { $0.isPeople })
        #expect(Set(FolderPick.add(all).map(\.shown)) == ["Boiler repair", "Lumi order", bills.shown])
        #expect(Set(FolderPick.move(all, from: boiler.id, shop: shop, locked: { _ in false }).map(\.shown)) == ["Old flat", bills.shown])
        #expect(Set(FolderPick.join(all, from: boiler.id, shop: shop, locked: { _ in false }).map(\.shown)) == ["Old flat", bills.shown])
        #expect(FolderPick.move(all, from: boiler.id, shop: shop, locked: { $0.isBills }).map(\.shown) == ["Old flat"])
    }

    @Test func oneFolderAlsoWhenItIsClosed() throws {
        let d = try desk()
        #expect(d.f.shown == "Your people" && d.f.isPeople && Recipes.of(d.f.recipe) != nil); #expect(d.work.startPeople().id == d.f.id)
        d.f.state = .closed
        #expect(d.work.startPeople().id == d.f.id); #expect(d.work.savePeople(d.f, add: [e(.person, "Ada")]) == nil)
        d.f.state = .removed; #expect(d.work.startPeople().id != d.f.id)
    }
    @Test func aPersonGoesWithAllThatIsAboutThem() throws {
        let d = try desk(), p = try #require(book(d).person(d.sam)), before = d.f.entries
        #expect(p.birthday?.value == "--01-10"); #expect(p.close.map(\.name) == ["Tobi"]); #expect(p.close.first?.birthday?.value == "age:2")
        let was = try #require(d.work.savePeople(d.f, drop: Set(p.all.map(\.id))))
        #expect(d.f.entries.isEmpty)
        d.work.undoPeople(d.f, was); #expect(d.f.entries == before)
    }
    @Test func aChangeAndATickWithTheirUndo() throws {
        let d = try desk(), p = try #require(book(d).person(d.sam)), before = d.f.entries
        var new = p.entry; new.value = "Sam O."; let born = try #require(p.birthday).id
        let was = try #require(d.work.savePeople(d.f, change: [new], add: [e(.like, "", "Tea", about: d.sam)], drop: [born]))
        let now = try #require(book(d).person(d.sam))
        #expect(now.name == "Sam O." && now.birthday == nil && now.likes.map(\.words) == ["Tea"])
        d.work.undoPeople(d.f, was); #expect(d.f.entries == before)
        let tick = try #require(d.work.tickPeople(d.f, p.next[0].id, true))
        #expect(book(d).person(d.sam)?.done.first?.value == "2026-12-26"); #expect(d.work.tickPeople(d.f, p.next[0].id, true) == nil)
        d.work.undoPeople(d.f, tick); #expect(d.f.entries == before)
    }
    @Test func whatHasADayComesToYourTurn() throws {
        let d = try desk(), app = AppModel(store: d.work.store, defaults: UserDefaults(suiteName: "people-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        let router = Router(app), turn = ActionsDesk(laterStore: LaterStore(defaults: UserDefaults(suiteName: "later-\(UUID().uuidString)")!))
        func rows() -> [ActionRow] { turn.board(store: d.work.store, folders: app.folders, timetable: router.timetable, chats: [], today: day("2026-12-26"), zone: .gmt).rows }
        #expect(rows().isEmpty)
        var owed = e(.owe, "", "He has my drill", about: d.sam); owed.due = "2026-12-27"
        let id = try #require(d.work.savePeople(d.f, add: [owed])).added[0], row = try #require(rows().first)
        #expect(row.input.title == "He has my drill" && row.input.fromName == "Sam Okafor")
        let undo = try #require(turn.done(row, store: d.work.store, folders: app.folders, today: day("2026-12-26")))
        #expect(rows().isEmpty); undo(); #expect(rows().count == 1)
        var away = try #require(d.f.entries.first { $0.id == d.sam }); away.label = "away"
        d.work.savePeople(d.f, change: [away])
        #expect(rows().isEmpty && d.f.entries.contains { $0.id == id })
    }
    @Test func noLookNoMoveAndNoJoin() async throws {
        let d = try desk(), other = d.work.empty("Boiler"), before = d.f.entries
        other.entries = [FolderEntry(id: other.numbered(), kind: .event, words: "The boiler was repaired", quote: "q", mail: 0, at: .now)]
        #expect(!d.work.due(d.f, asked: true))
        #expect(d.work.move(from: d.f, entries: before.map(\.id), to: other) == nil); #expect(d.work.move(from: other, entries: [1], to: d.f) == nil)
        #expect(await d.work.join(keep: d.f, other: other) == nil); #expect(await d.work.join(keep: other, other: d.f) == nil)
        #expect(d.f.entries == before)
        let s = FolderState([], before); #expect(s.timeline.isEmpty && s.openSteps.isEmpty)
    }
    @Test func aBackupKeepsWhomAnEntryIsAbout() throws {
        let d = try desk(); d.f.code = 7
        let back = try #require(FolderCopy.of([d.f], [:]).copy.all([:]).first), b = People.Book(back.entries, today: day("2026-12-26"), zone: .gmt)
        #expect(back.isPeople); #expect(b.told() == book(d).told()); #expect(b.people.first?.close.map(\.name) == ["Tobi"])
    }
    @Test func anAllergyHasItsOwnSectionAndSurvivesBackup() throws {
        let d = try desk(); d.f.code = 7
        let was = try #require(d.work.savePeople(d.f, add: [e(.allergy, "", "Peanuts", about: d.sam), e(.like, "", "Tea", about: d.sam)]))
        let saved = try #require(book(d).person(d.sam))
        #expect(saved.allergies.map(\.words) == ["Peanuts"] && saved.likes.map(\.words) == ["Tea"])
        #expect(book(d).page(saved).parts.map(\.head).filter { $0 == "Allergies" || $0 == "Likes" } == ["Allergies", "Likes"])
        #expect(book(d).told().contains("- Allergies: Peanuts"))
        let data = try JSONEncoder().encode(FolderCopy.of([d.f], [:]).copy)
        let back = try #require(try JSONDecoder().decode(FolderCopy.self, from: data).all([:]).first)
        let restored = People.Book(back.entries, today: day("2026-12-26"), zone: .gmt)
        #expect(restored.person(d.sam)?.allergies.map(\.words) == ["Peanuts"])
        d.work.undoPeople(d.f, was)
        #expect(book(d).person(d.sam)?.allergies.isEmpty == true && book(d).person(d.sam)?.likes.isEmpty == true)
    }
    @Test func noMailNoPaperAndNoReadingGetsIn() async throws {
        let d = try desk(), before = d.f.entries, box = Mailbox("me@home.example", Providers.gmail, user: "me@home.example")
        let mail = Mail(uid: 7, from: "shop@orders.example", name: "Shop", to: "me@home.example", subject: "Your order", date: .now, id: "<a@orders.example>", unread: false, parsed: Parsed(text: "On its way", links: []))
        #expect(!d.work.put(d.f, box, mail)); await #expect(throws: ToolFault.self) { try await d.work.addMail(d.f, box, mail) }
        #expect(throws: ToolFault.self) { try d.work.addWords(d.f.id, .document, "Notes", "Some words") }; #expect(throws: ToolFault.self) { try d.work.addBill(d.f.id, nil, text: "Some words", name: "Bill") }
        await #expect(throws: ToolFault.self) { try await d.work.addPaper(d.f.id, .shared, [Data("%PDF-1.4".utf8)]) }
        await d.work.add(d.f, [e(.person, "Shop")]); try await d.work.read(d.f.id)
        #expect(FolderTool.chatMoveNew(work: d.work, from: d.f, entryId: d.sam).receipt == nil); #expect(await FolderTool.chatMoveOut(work: d.work, from: d.f, entryId: d.sam).receipt == nil)
        #expect(d.f.entries == before && d.f.mails.isEmpty)
    }
    @Test func undoOfAPersonLeavesNothingBehind() throws {
        let d = try desk(), before = d.f.entries, was = try #require(d.work.savePeople(d.f, add: [e(.person, "Ada")]))
        let son = try #require(d.work.savePeople(d.f, add: [e(.person, "Tobi", about: was.added[0])])).added[0]
        d.work.savePeople(d.f, add: [e(.date, "age:5", label: "birthday", about: son), e(.like, "", "Tea", about: was.added[0])])
        d.work.undoPeople(d.f, was); #expect(d.f.entries == before)
    }
    @Test func whomAQuestionOrASearchNamesComesFirst() throws {
        let d = try desk(); for i in 1...60 { d.work.savePeople(d.f, add: [e(.person, "Person number \(i)")]) }
        // Without his birthday, which brings Sam to the front by itself in the days before it.
        d.work.savePeople(d.f, drop: Set(d.f.entries.filter { $0.kind == .date && $0.about == d.sam }.map(\.id)))
        let w = FolderWhole(d.f, zone: .gmt), nine = try #require(d.f.entries.first { $0.value == "Person number 9" }).id
        #expect(!FolderAsk.card(w, room: 1_200).contains("Sam Okafor"))
        for s in [FolderAsk.card(w, room: 1_200, asked: "What was it with Sam?"), FolderAsk.page(w, room: 1_200, search: "Tobi"), FolderAsk.page(w, room: 1_200, search: "about the move")] { #expect(s.contains("\nSam Okafor: a friend\n- Close to them: Tobi"), "\(s)") }
        let own = FolderAsk.card(w, room: 1_200, person: nine, asked: "And Sam?")
        #expect(try #require(own.range(of: "number 9\n")).lowerBound < #require(own.range(of: "Sam Okafor")).lowerBound)
    }
    @Test func aFriendInTheMessageBringsTheirLinesAlone() throws {
        let d = try desk()
        for (n, l) in [("Will Brandt", "Tea"), ("May Lind", "Rowing")] { let p = try #require(d.work.savePeople(d.f, add: [e(.person, n)])).added[0]; d.work.savePeople(d.f, add: [e(.like, "", l, about: p)]) }
        let w = FolderWhole(d.f, zone: .gmt)
        func tail(_ text: String, _ seen: [String] = []) -> String {
            FolderTail(cards: FolderTail.meant(text, [w], own: nil).map { FolderTail.card($0.w, $0.why, news: "", window: 32_000, tool: true, only: FolderAsk.named(w, text)) }, people: "Your people").of(seen)
        }
        let first = tail("What could I give Sam?"), hint = People.hint("Your people")
        #expect(first.contains("may be about somebody in this folder") && first.contains("Ask about the move") && !first.contains("Tea") && first.contains(FolderAsk.only), "\(first)")
        #expect(tail("Thanks", [first]) == hint, "a later message about nobody sends no folder")
        #expect(tail("And Sam again?", [first]).isEmpty, "the same friend again")
        #expect(tail("And for Will?", [first]).contains("Tea"))
        for t in ["Will it rain?", "Hello. Will it rain?", "How warm is it in May?"] { #expect(tail(t) == hint, "\(t)") }
        #expect(tail("Will it rain?", [hint]).isEmpty, "the hint goes out once")
    }
    @Test func aChatReadsThePageItWasBegunOnFirst() throws {
        // The card counts the age of Tobi to the day of the phone.
        let d = try desk(at: .now); d.work.savePeople(d.f, add: [e(.person, "Ada Lindner")])
        let said = FolderAsk.card(FolderWhole(d.f, zone: .gmt), room: 1_200, person: d.sam)
        #expect(said.contains("The user asks from the page of Sam Okafor.\nSam Okafor: a friend\n- Close to them: Tobi, son, 2"), "\(said)")
        for i in 1...60 { d.work.savePeople(d.f, add: [e(.person, "Person number \(i)")]) }
        let long = FolderAsk.card(FolderWhole(d.f, zone: .gmt), room: 1_200, person: d.sam)
        #expect(long.count <= 1_200 && long.contains("Tobi") && long.contains("more than this"))
    }
    @Test func theRecipeDrawsWhoComesUpAndEverybody() throws {
        let r = try #require(Recipes.builtin(Folder.people)), sam = { var e = e(.person, "Sam"); e.id = 1; return e }(), born = { var e = e(.date, "--12-28", label: "birthday", about: 1); e.id = 2; return e }()
        func parts(_ l: [FolderEntry]) -> [RecipeParts.Part] { RecipeParts.people(r, People.Book(l, today: day("2026-12-26"), zone: .gmt)) }
        #expect(parts([]) == [.empty])
        if case .everybody = parts([sam]).first {} else { Issue.record("everybody is missing") }
        #expect(parts([sam, born]).count == 2); if case .coming = parts([sam, born]).first {} else { Issue.record("what comes is missing") }
        var away = sam; away.label = "away"
        #expect(parts([away]) == [.everybody([], away: 1)])
    }
}
