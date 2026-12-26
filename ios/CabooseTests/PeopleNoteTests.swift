@testable import Caboose
import Foundation
import Testing

/// Whom a message is about, and what of it is kept, as people-notes.json says. The Android app reads the same cases.
@MainActor struct PeopleNoteTests {
    private final class Here {}
    private let all: JSON, today: Day, book: People.Book
    init() throws {
        let url = try #require(Bundle(for: Here.self).url(forResource: "people-notes", withExtension: "json"))
        all = try #require(JSON.parse(String(contentsOf: url, encoding: .utf8))); today = try #require(Day(all["today"]?.text ?? ""))
        let at = Moment(today, 720).date(.gmt)
        book = People.Book(Self.entries(all["entries"], at), today: today, zone: .gmt)
    }
    private static func entries(_ l: JSON?, _ at: Date) -> [FolderEntry] {
        (l?.items ?? []).map { o in
            var e = FolderEntry(kind: FolderEntry.Kind(rawValue: o["kind"]?.text ?? "")!, label: o["label"]?.text ?? "", words: o["words"]?.text ?? "", value: o["value"]?.text ?? "", quote: "", mail: 0, at: at)
            e.id = Int(o["id"]?.double ?? 0); e.about = o["about"]?.double.map { Int($0) }; return e
        }
    }

    private func shown(_ c: JSON) -> [String] {
        let text = c["text"]?.text ?? "", say = c["other"]?.double.map { PeopleNote.Say(other: $0, worth: c["worth"]?.double ?? 0, secret: c["private"]?.double ?? 0, doubt: c["doubt"]?.double ?? 0.1, plain: c["plain"]?.double ?? 0.1) }
        guard PeopleNote.reads(text, book, say) else { return ["not read"] }
        let odds = c["odds"]?.fields.map { Dictionary(uniqueKeysWithValues: $0.map { ($0.key, $0.value.double ?? 0) }) }
        return (PeopleNote.of(c["raw"]?.encoded ?? "", text, book, today, say) ?? []).map { PeopleNote.settled($0, odds) }.map { f in
            let card = PeopleCard(folder: UUID(), state: f.state == .keep ? .kept : f.state, person: f.person, name: f.name, notes: f.notes, options: f.options, secret: f.secret)
            #expect(FolderSlip(FolderSlip(card).text)?.people == card)
            return card.title + (f.secret ? ", private" : "") + (f.options.isEmpty ? "" : " [" + f.options.compactMap { book.person($0)?.name }.joined(separator: ", ") + "]") + " | " + f.notes.map { "\($0.head): \($0.line(today))" }.joined(separator: " | ")
        }
    }

    @Test func whomAMessageIsAbout() {
        let cases = all["cases"]?.items ?? []
        #expect(cases.count > 100)
        for c in cases { #expect(shown(c) == (c["expect"]?.items ?? []).compactMap(\.text), "\(c["text"]?.text ?? "") \(c["why"]?.text ?? "")") }
    }

    @Test func undoTakesBackOnlyWhatTheCardWrote() {
        let at = Date(timeIntervalSince1970: 0), cases = all["undo"]?.items ?? []
        #expect(cases.count > 5)
        func ids(_ c: JSON, _ k: String) -> [Int] { (c[k]?.items ?? []).compactMap(\.double).map { Int($0) } }
        for c in cases {
            var card = PeopleCard(folder: UUID(), state: .kept, person: Int(c["person"]?.double ?? 0), name: "Nora", notes: [], added: ids(c, "added"), was: Self.entries(c["was"], at), wrote: Self.entries(c["wrote"], at))
            let b = card.back(Self.entries(c["held"], at)), name = Comment(rawValue: c["name"]?.text ?? "")
            #expect(b.put.map(\.value) == (c["put"]?.items ?? []).compactMap(\.text) && b.drop == Set(ids(c, "drop")), name)
            card.state = .undone; card.all = b.all
            #expect(card.title == c["title"]?.text && b.stay == c["stay"]?.text, name)
        }
    }

    @Test func anotherBirthdayTakesThePlaceOfTheOneOnThePage() throws {
        let lea = try #require(book.person(5))
        let (change, add) = PeopleNote.entries([PersonNote(kind: .date, value: "1990-06-12", label: People.birthday), PersonNote(kind: .person, words: "son", value: "Tobi", due: "age:4")], lea, today)
        #expect(change.map(\.id) == [21] && change.map(\.value) == ["1990-06-12"])
        #expect(add.map { $0.map(\.kind) } == [[.person, .date]] && add.map { $0.map(\.about) } == [[5, FolderWork.first]])
    }

    private func chat(_ said: String) throws -> (ChatModel, Entry, Folder, PeopleWaits) {
        let app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "people-\(UUID().uuidString)")!, secrets: Secrets(saved: false)), f = app.folders.work.startPeople()
        app.folders.work.savePeople(f, add: [FolderEntry(kind: .person, value: "Ada Berg", quote: "", mail: 0, at: .distantPast)])
        let chat = Chat(title: "Garden", system: ""); app.store.context.insert(chat)
        let e = Entry(order: 0, role: .user, kind: .text, text: said); app.store.context.insert(e); e.chat = chat; try app.store.context.save()
        return (ChatModel(app, chat: chat), e, f, PeopleWaits(defaults: app.defaults))
    }

    @Test func aMessageThatWasNotReadIsReadOnceMore() async throws {
        let (c, e, _, waits) = try chat("Ada likes tulips"), one = PeopleWaits.One(chat: try #require(c.chat?.id), message: e.id)
        waits.put(one); #expect(waits.all == [one])
        var asked = 0
        c.app.folders.shortAsk = { _, _ in asked += 1; return #"{"notes":[{"person":"Ada","whose":"","who":"known","kind":"like","words":"likes tulips","name":"","day":""}],"private":false,"joke":false,"doubt":false,"asked":false}"# }
        await c.readAgain(one)
        let cards = c.entries.compactMap { FolderSlip($0.text)?.people }
        #expect(cards.map(\.message) == [e.id] && cards.map(\.name) == ["Ada Berg"] && waits.all.isEmpty && c.readsPeople == 0)
        await c.readAgain(one); #expect(asked == 1, "its card stands already")
    }

    @Test func aChatThatIsLeftWhileItReadsIsTheSameWhenItIsOpenedAgain() throws {
        let (c, _, _, _) = try chat("Ada likes tulips"), router = Router(c.app), open = try #require(c.chat)
        // A chat of a store in memory is held as a temporary one when it is left, so the router is told as `left` tells it.
        c.readsPeople = 1; router.hold(c)
        #expect(router.model(open) === c)
        c.readsPeople = 0
        #expect(router.model(open) !== c)
    }

    @Test func theSecondTimeIsTheLast() async throws {
        let (c, e, _, waits) = try chat("Ada likes tulips"), one = PeopleWaits.One(chat: try #require(c.chat?.id), message: e.id)
        c.app.folders.shortAsk = { _, _ in throw CancellationError() }
        waits.put(one); await c.readAgain(one)
        #expect(waits.all.isEmpty && c.entries.count == 1)
    }

    @Test func anUndoneNoteStaysUndoneWhenTheMessageIsAskedAgain() throws {
        let (c, e, f, _) = try chat("Ada likes tulips")
        func add(_ state: PeopleNote.State, _ of: UUID) { c.add(Entry(order: 0, role: .system, kind: .folder, text: FolderSlip(PeopleCard(folder: f.id, state: state, person: 1, name: "Ada Berg", notes: [], message: of)).text)) }
        add(.undone, e.id); add(.kept, UUID()); add(.ask, UUID()); c.add(Entry(order: 0, role: .assistant, kind: .text, text: "All right."))
        c.regenerate(); c.stop()
        #expect(c.entries.compactMap { FolderSlip($0.text)?.people?.state } == [.undone, .kept])
    }
}
