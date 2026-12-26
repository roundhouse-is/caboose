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
        let text = c["text"]?.text ?? "", say = c["other"]?.double.map { PeopleNote.Say(other: $0, worth: c["worth"]?.double ?? 0, secret: c["private"]?.double ?? 0, doubt: c["doubt"]?.double ?? 0.1) }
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
        let (change, add) = PeopleNote.entries([PersonNote(kind: .date, value: "1990-06-12", label: People.birthday), PersonNote(kind: .person, words: "son", value: "Tobi", due: "age:4")], lea)
        #expect(change.map(\.id) == [21] && change.map(\.value) == ["1990-06-12"])
        #expect(add.map { $0.map(\.kind) } == [[.person, .date]] && add.map { $0.map(\.about) } == [[5, FolderWork.first]])
    }
}
