import Foundation
import Testing
@testable import Caboose

/// The rules of `answer-cards.json`, which the Android app runs too.
struct FactCardsTests {
    private let all: JSON, zone: TimeZone
    init() throws { all = try vectors("answer-cards"); zone = try #require(TimeZone(identifier: all["zone"]?.text ?? "")) }
    private func cases(_ k: String) throws -> [JSON] { try #require(all[k]?.items) }
    private func card(_ j: JSON?) throws -> FactCard { try JSONDecoder().decode(FactCard.self, from: Data(try #require(j).encoded.utf8)) }
    /// The moment at which the clock of the zone shows this.
    private func now(_ c: JSON) throws -> Date { try #require(When.date(c["now"]?.text ?? "", zone: zone)) }
    private func list(_ j: JSON?) -> [String]? { j?.items?.map { $0.text ?? "" } }

    @Test func freeTimeLiesBetweenTwoEntries() throws {
        for c in try cases("free") {
            let want = (c["free"]?.items ?? []).map { "\($0["after"]?.count ?? -1) \($0["from"]?.text ?? "") \($0["to"]?.text ?? "")" }
            let got = FactCards.free(try card(c["card"]), now: try now(c), zone: zone).map { "\($0.after) \(FactCards.iso($0.from, .gmt)) \(FactCards.iso($0.to, .gmt))" }
            #expect(got == want, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func freeTimeHasItsWords() throws {
        let c = try cases("free")[0], at = try now(c), f = try #require(FactCards.free(try card(c["card"]), now: at, zone: zone).first), w = all["freeWords"]
        #expect(FactCards.freeWords(f) == w?["words"]?.text && FactCards.freeChip(f, now: at, zone: zone) == w?["chip"]?.text)
    }
    @Test func aCardFoldsWhenTheAnswerListsItsRows() throws {
        for c in try cases("folds") { #expect(FactCards.folds(try card(c["card"]), c["said"]?.text ?? "") == c["folds"]?.flag, "\(c["name"]?.text ?? "")") }
    }
    @Test func cardsStandInOrder() throws {
        for c in try cases("arrange") {
            let drawn = try (c["drawn"]?.items ?? []).map { d in FactCards.Drawn(id: d["id"]?.text ?? "", kind: d["kind"]?.text ?? "", card: try d["card"].map { try card($0) }) }
            let want = (c["placed"]?.items ?? []).map { FactCards.Placed(id: $0["id"]?.text ?? "", open: $0["open"]?.flag ?? false) }
            #expect(FactCards.arrange(drawn, c["said"]?.text ?? "") == want, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func cardsHaveTheirWords() throws {
        for c in try cases("words") {
            let x = try card(c["card"]), at = try now(c), n = c["name"]?.text ?? ""
            #expect(FactCards.head(x, now: at, zone: zone) == c["head"]?.text, "\(n)")
            #expect(FactCards.asOf(x, now: at, zone: zone) == c["asOf"]?.text, "\(n)")
            if let w = c["sentence"]?.text { #expect(FactCards.sentence(x, now: at, zone: zone) == w, "\(n)") }
            if let w = c["due"]?.text { #expect(FactCards.dueWords(x.due, now: at, zone: zone) == w, "\(n)") }
            if let w = list(c["days"]) { #expect(x.rows.map { FactCards.dayHead($0, x, now: at, zone: zone) } == w, "\(n)") }
            if let w = list(c["times"]) { #expect(x.rows.map(FactCards.times) == w, "\(n)") }
            if let w = list(c["lines"]) { #expect(FactCards.lines(x, now: at, zone: zone) == w, "\(n)") }
            if let w = c["aloud"]?.text { #expect(FactCards.aloud([x]) == w, "\(n)") }
            if let w = c["search"]?.text { #expect(FactCards.words(x, locked: false) == w, "\(n)") }
        }
    }
    @Test func theButtonSaysWhatItDoes() throws {
        for c in try cases("back") { #expect(FactCards.back(try card(c["card"]), now: Int64(c["now"]?.double ?? 0)) == c["word"]?.text, "\(c["name"]?.text ?? "")") }
    }
    @Test func whatWasTakenOutSinceSaysSo() throws {
        for c in try cases("gone") {
            let gone = (c["gone"]?.items ?? []).map { FactCards.Gone(ref: $0["ref"]?.text ?? "", title: $0["title"]?.text ?? "", start: $0["start"]?.text ?? "") }, rows = FactCards.marked(try card(c["card"]), gone).rows
            #expect(rows.indices.filter { rows[$0].sub == FactCards.takenOut && rows[$0].free } == c["marked"]?.items?.compactMap(\.count), "\(c["name"]?.text ?? "")")
        }
        #expect(FactCards.moreWords(8) == "Show 8 more")
    }
    @Test func aMailSaysWhoAndWhen() throws {
        for c in try cases("bylines") {
            let day = try #require(When.date("\(c["today"]?.text ?? "")T10:00", zone: zone))
            #expect(try card(c["card"]).rows.map { FactCards.byline($0, now: day, zone: zone) } == list(c["bylines"]), "\(c["name"]?.text ?? "")")
        }
    }
    @Test func mailsThatTheAnswerNamesComeFirst() throws {
        for c in try cases("ordered") { #expect(FactCards.ordered(try card(c["card"]), c["said"]?.text ?? "").map(\.ref) == list(c["rows"]), "\(c["name"]?.text ?? "")") }
    }
    @Test func mailsThatWereFoundComeAsACard() throws {
        func m(_ uid: Int, _ name: String, _ from: String, _ subject: String, _ at: Date?) -> Mail { Mail(uid: uid, from: from, name: name, to: "me@example.test", subject: subject, date: at, id: "", unread: false, parsed: Parsed(text: "")) }
        let c = try #require(MailFound.card([("1-i57", m(57, "Harbour Ferries", "tickets@harbour.example", "What to bring on board", Date(ms: 1_798_009_080_000))), ("2-a9", m(9, "", "jo@post.example", " ", nil))], zone: zone))
        #expect(c.rows == [FactRow("What to bring on board", sub: "Harbour Ferries", start: "2026-12-23", kind: "mail", ref: "1-i57"), FactRow("No subject", sub: "jo@post.example", kind: "mail", ref: "2-a9")])
        #expect(MailFound.card([]) == nil)
    }
    @Test func theLockClosesARow() throws {
        for c in try cases("lock") {
            let x = try card(c["card"])
            #expect(FactCards.seen(x, locked: true).rows.map(\.text) == list(c["locked"]) && FactCards.seen(x, locked: false).rows.map(\.text) == list(c["open"]))
            #expect(FactCards.words(x, locked: true) == c["lockedSearch"]?.text && FactCards.words(x, locked: false) == c["openSearch"]?.text)
        }
    }
    @Test func theModelHearsWhatChangedOnACard() throws {
        for c in try cases("tail") {
            #expect(FactCards.tail(try (c["cards"]?.items ?? []).map { try card($0) }, since: Int64(c["since"]?.double ?? 0), zone: zone) == c["text"]?.text, "\(c["name"]?.text ?? "")")
        }
        #expect(FactCards.note == all["note"]?.text)
    }
    /// A chat of 0.20.0 has no card in its steps.
    @Test func oldAndNewStepsAreRead() throws {
        var s = try JSONDecoder().decode(Step.self, from: Data(#"{"id":"1","tool":"calendar_read","arguments":"{}","state":"done","result":"","seconds":0}"#.utf8))
        #expect(s.card == nil)
        s.card = try card(try cases("words")[0]["card"])
        #expect(try JSONDecoder().decode(Step.self, from: JSONEncoder().encode(s)).card == s.card)
    }
    /// The words of a day come from mails too.
    @Test func codesAreBlankedBeforeACardIsSaved() {
        var c = FactCard(FactCard.day), s = Step(id: "1", tool: CalendarRead.name, arguments: "{}", state: .done)
        c.rows = [FactRow("Sign in, your code is 481920", sub: "password: tarn-island-9")]
        s.card = c
        let saved = Kept.saved(s)
        #expect(saved.card?.rows[0].text.contains("481920") == false && saved.card?.rows[0].sub.contains("tarn-island-9") == false)
    }
    @Test func aPersonAndAPlaceComeAsCards() throws {
        let c = try #require(ContactsRead.card([ContactRecord(name: "Nadia Brandt", phones: [LabeledValue(label: "mobile", value: "+41 79 555 01 20"), LabeledValue(label: "", value: "+41 79 555 01 20")]), ContactRecord(name: "Only a name")]))
        #expect(c.rows.map(\.text) == ["Nadia Brandt"] && c.rows[0].values == [FactValue(kind: "phone", text: "+41 79 555 01 20", label: "mobile")])
        #expect(ContactsRead.card([ContactRecord(name: "Only a name")]) == nil)
        let there = Target(spot: Spot(lat: 47.1, lon: 8.4), name: "Tarn Lighthouse, North Path 1, Tarn Island")
        #expect(WhereTool.card("tarn lighthouse", there).map { [$0.title, $0.sub] } == ["Tarn Lighthouse", "North Path 1, Tarn Island"])
        #expect(WhereTool.card("the old light", there)?.title == "the old light")
    }
}
