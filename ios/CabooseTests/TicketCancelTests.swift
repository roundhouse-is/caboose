import Foundation
import Testing
@testable import Caboose

/// Which ticket a mail cancels: the shared cases of ticket-cancels.json, as TicketCancelTest on Android, and the way through the store.
@MainActor struct TicketCancelTests {
    let zone = TimeZone(identifier: "UTC")!
    let cases: [JSON]
    init() throws { cases = try #require(try vectors("ticket-cancels")["cases"]?.items) }

    private func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }
    private func n(_ j: JSON, _ k: String) -> Int { j[k]?.count ?? 0 }
    private func list(_ j: JSON, _ k: String) -> [JSON] { j[k]?.items ?? [] }
    private func one(_ id: String) throws -> JSON { try #require(cases.first { s($0, "id") == id }) }
    private func keys(_ j: JSON) -> [String] { list(j, "cancelledKeys").compactMap(\.text) }

    private func entry(_ j: JSON) -> FolderEntry {
        var e = FolderEntry(id: n(j, "id"), kind: s(j, "kind") == "plan" ? .plan : .term, words: "Train", value: s(j, "start").isEmpty ? s(j, "summary") : s(j, "start"),
                            quote: "q\(n(j, "id"))", mail: n(j, "source"), at: Date(milliseconds: n(j, "at")))
        if s(j, "kind") == "plan" {
            e.plan = Leg(type: Leg.train, number: s(j, "number"), booking: s(j, "booking"), from: TripSpot(name: s(j, "from")), to: TripSpot(name: s(j, "to")), cancelled: j["cancelled"]?.flag ?? false).text
        } else {
            var detail: [String: String] = [:]
            for f in j["detail"]?.fields ?? [] { if let v = f.value.word { detail[f.key] = v } }
            e.plan = TermFact(agreementKind: s(j, "kind"), agreementId: s(j, "agreement"), parties: "", topic: s(j, "topic"), effect: s(j, "effect").isEmpty ? TermFact.base : s(j, "effect"),
                              scope: s(j, "scope").isEmpty ? TermFact.agreement : s(j, "scope"), leg: s(j, "leg"), item: "", label: s(j, "topic"), summary: s(j, "summary"), detail: detail, quote: s(j, "summary"), termsLink: "").text
        }
        e.fix = s(j, "fix") == "gone" ? .gone : s(j, "fix") == "mine" ? .mine : nil
        e.replaced = j["replaced"]?.count
        return e
    }
    private func told(_ c: JSON) -> [CancelTold] {
        list(c, "told").map { CancelTold(mail: n($0, "mail"), ticket: n($0, "ticket"), order: s($0, "order"), not: $0["not"]?.flag ?? false, by: s($0, "by").isEmpty ? CancelTold.you : s($0, "by")) }
    }
    private func result(_ c: JSON) -> AgreementTerms.Result { AgreementTerms.of(list(c, "entries").map(entry), zone: zone, told: told(c)) }
    private func marked(_ r: AgreementTerms.Result) -> [String] { r.agreements.filter(\.cancelled).map(\.key) }
    private func asks(_ r: AgreementTerms.Result) -> [[Int]] { r.cancels.map { [$0.mail.id] + $0.tickets.map(\.paper) } }

    @Test func theSharedCasesMarkTheRightTicketsAndAskAboutTheRest() {
        for c in cases {
            let r = result(c)
            #expect(marked(r) == keys(c), "\(s(c, "id")): \(s(c, "why"))")
            #expect(asks(r) == list(c, "asks").map { a in [n(a, "mail")] + list(a, "tickets").compactMap(\.count) }, "\(s(c, "id")): \(s(c, "why"))")
        }
    }

    @Test func everyMarkedTicketSaysWhichMailCancelsIt() throws {
        for c in cases { for a in result(c).agreements { #expect(a.cancelled == (a.mark != nil), "\(s(c, "id")) \(a.key)") } }
        let mark = try #require(result(try one("theReturnTripWithItsDayMarksThatTicket")).agreements.first(where: \.cancelled)?.mark)
        #expect(TicketCancel.why(mark) == "Cancelled in: Paper, 1 Jan. Same booking code and day.")
    }

    /// What is cancelled is no next step, also when only the ticket says so: ticket-next.json, as TicketNextTest on Android. The cards, the notices,
    /// the Timetable, the widget and Leave by all come from the moments of the trip.
    @Test func theTrainOfACancelledTicketIsNoNextStep() throws {
        let next = try #require(try vectors("ticket-next")["cases"]?.items), now = try #require(ISO8601DateFormatter().date(from: "2027-02-08T08:00:00Z")), today = Day("2027-02-08")!
        for c in next {
            let id: Comment = "\(s(c, "id")): \(s(c, "why"))", all = list(c, "entries").map(entry), state = FolderState([], all, zone: zone, cancels: told(c)), left = list(c, "left").compactMap { $0.text.flatMap(Day.init) }
            #expect(TicketCancel.lost(state, told(c)) == Set(list(c, "lost").compactMap(\.count)), id)
            let trip = try #require(FolderTrip.of(state, zone, least: 1)), terms = AgreementTerms.of(state.given, mails: [], zone: zone, told: told(c))
            #expect(Set(MomentCard.all(trip, terms).map(\.day)) == Set(left), id)
            #expect(Set(Ahead.of(state, zone, folder: UUID(), terms: terms).map(\.card.day)) == Set(left), id)
            let card = try #require(MomentCard.of(trip, terms, now: now, today: today))
            #expect(card.day == left[0] && card.after.isEmpty == (left.count == 1), id)
            // The person may have said that the ticket stands, so a place that did not look takes nothing away.
            let open = try #require(FolderTrip.of(FolderState([], all, zone: zone), zone, least: 1))
            #expect(MomentCard.all(open, terms).contains { $0.day == Day("2027-02-14") }, id)
        }
    }

    /// What the decision model is asked, and what it answers.
    private final class Model { var asked: [TicketCancel.Ask] = [], odds: [String: Double]? }
    private final class NothingBox: MailBackend, @unchecked Sendable {
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws {}
    }
    private func work(_ store: Store, _ model: Model) -> FolderWork {
        let desk = MailDesk(boxes: { [] }, works: { _ in true }, found: FoundAddresses(), open: { _ in NothingBox() })
        var w = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { Date(milliseconds: 9_000) }, zone: zone, language: "English")
        w.cancelled = { a, _ in model.asked.append(a); return model.odds }
        return w
    }
    private func mail(_ id: Int, _ at: Date) -> FolderMail {
        var m = FolderMail(id: id, box: 1, uid: id, messageId: "<\(id)@rail.example>", sender: "rail@rail.example", name: "Nordbahn", subject: "Mail \(id)", at: at, text: "Mail \(id)")
        m.place = .inside; m.fits = .yes; m.read = true; m.readAt = at; m.termsAt = Date(milliseconds: 1); m.hintAt = Date(milliseconds: 1)
        return m
    }
    /// The folder of `c` with its mails read, so only the question about the ticket is left to do.
    private func folder(_ store: Store, _ c: JSON, _ name: String = "Trip") -> Folder {
        let f = Folder(name: name, at: Date(milliseconds: 1)); f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
        store.context.insert(f); store.number(f)
        let e = list(c, "entries").map(entry)
        f.mails = Set(e.map(\.mail)).sorted().map { id in mail(id, e.first { $0.mail == id }!.at) }
        f.entries = e
        // New rows get numbers after those of the case.
        while f.numbered() < 100 {}
        try? store.context.save()
        return f
    }
    private func now(_ f: Folder) -> AgreementTerms.Result { AgreementTerms.of(FolderPapers.counted(f.mails, f.entries), mails: f.mails, zone: zone, told: f.told.cancels) }
    private func unclear() throws -> JSON { try one("anotherCodeAndOtherSpelledStationsAsk") }

    @Test func aSureModelMarksTheTicketAndUndoAsksThePerson() async throws {
        let store = try Store.temporary(), model = Model(), f = folder(store, try unclear()), w = work(store, model)
        model.odds = ["ticket_1": 0.05, "ticket_2": 0.93, "none": 0.02]
        try await w.read(f.id)
        #expect(marked(now(f)) == ["train:K-1#2", "train:X-77"]); #expect(now(f).cancels.isEmpty)
        let mark = try #require(now(f).agreements.first { $0.key == "train:K-1#2" }?.mark)
        #expect(TicketCancel.why(mark) == "Cancelled in: Mail from Nordbahn, 1 Jan. It fits this ticket best.")
        let facts = try #require(model.asked.first?.tickets.last?.facts)
        #expect(facts.first == "booking code K-1" && facts.contains { $0.contains("ICE 9002") && $0.contains("Nordhafen Hbf to Ammerfeld Hbf") }, "the model gets what the folder knows: \(facts)")
        let old = w.stands(f, "train:K-1#2")
        #expect(marked(now(f)) == ["train:X-77"]); #expect(now(f).cancels.first?.tickets.map(\.paper) == [1, 2])
        try await w.read(f.id)
        #expect(model.asked.count == 1, "the model is not asked again"); #expect(now(f).cancels.count == 1)
        w.undoCancels(f, old); #expect(marked(now(f)) == ["train:K-1#2", "train:X-77"])
    }

    @Test func anUnsureModelAsksOnceAndTheAnswerStays() async throws {
        let store = try Store.temporary(), model = Model(), c = try unclear(), f = folder(store, c), w = work(store, model)
        model.odds = ["ticket_1": 0.5, "ticket_2": 0.45, "none": 0.05]
        try await w.read(f.id); try await w.read(f.id)
        #expect(model.asked.count == 1)
        let a = try #require(now(f).cancels.first)
        #expect(a.tickets[0].label == "Ammerfeld Hbf to Nordhafen Hbf, Tue\u{A0}9\u{A0}Feb")
        let before = w.cancels(f, mail: a.mail.id, a.tickets[0])
        #expect(marked(now(f)) == ["train:K-1", "train:X-77"]); #expect(now(f).cancels.isEmpty)
        // A later mail that says it again without saying which asks for itself, and takes nothing back.
        var again = entry(try #require(list(c, "entries").first { s($0, "effect") == "cancels" })); again.id = 50; again.mail = 7; again.at = Date(milliseconds: 8_000)
        f.mails.append(mail(7, again.at)); f.entries.append(again)
        try await w.read(f.id)
        #expect(marked(now(f)).contains("train:K-1"))
        w.undoCancels(f, before); #expect(marked(now(f)) == ["train:X-77"])
    }

    @Test func withoutAModelThePersonIsAskedAndNoneOfTheseEndsIt() async throws {
        let store = try Store.temporary(), model = Model(), f = folder(store, try unclear()), w = work(store, model)
        try await w.read(f.id)
        let a = try #require(now(f).questions.first)
        w.cancels(f, mail: a.mail.id, nil); try await w.read(f.id)
        #expect(marked(now(f)) == ["train:X-77"]); #expect(now(f).cancels.isEmpty); #expect(model.asked.count == 1)
    }

    @Test func undoOnAClearMarkHoldsAgainstALaterMail() async throws {
        let store = try Store.temporary(), model = Model(), c = try one("theReturnTripWithItsDayMarksThatTicket"), f = folder(store, c), w = work(store, model)
        try await w.read(f.id)
        #expect(marked(now(f)) == ["train:K-4#2"]); #expect(model.asked.isEmpty, "a clear mail is no question")
        w.stands(f, "train:K-4#2"); #expect(marked(now(f)).isEmpty)
        var again = entry(try #require(list(c, "entries").last)); again.id = 50; again.mail = 7; again.at = Date(milliseconds: 8_000)
        f.mails.append(mail(7, again.at)); f.entries.append(again)
        try await w.read(f.id)
        #expect(marked(now(f)).isEmpty); #expect(asks(now(f)) == [[7, 2]])
    }

    @Test func whatWasSaidGoesAlongToAnotherFolder() async throws {
        let store = try Store.temporary(), model = Model(), f = folder(store, try unclear()), w = work(store, model)
        try await w.read(f.id)
        let a = try #require(now(f).cancels.first); w.cancels(f, mail: a.mail.id, a.tickets[1])
        let r = try #require(w.moveNew(from: f, mails: [1, 2, 3], name: "Another trip")), to = try #require(store.folder(r.to))
        #expect(marked(now(to)) == ["train:K-1#2", "train:X-77"]); #expect(now(to).cancels.isEmpty)
        let third = Folder(name: "Third trip", at: Date(milliseconds: 1)); third.state = .kept; third.kindName = Folder.tripKind
        store.context.insert(third); store.number(third)
        _ = try #require(await w.join(keep: third, other: to))
        #expect(marked(now(third)) == ["train:K-1#2", "train:X-77"]); #expect(now(third).cancels.isEmpty)
        // A copy of the folder with other numbers keeps it too, and an old folder reads without it.
        #expect(FolderTold(third.told.text).cancels == third.told.cancels); #expect(FolderTold("{}").cancels.isEmpty)
    }

    @Test func whatWasSaidComesBackWithABackupAboutTheSameMails() async throws {
        let store = try Store.temporary(), f = folder(store, try unclear()), other = folder(store, try unclear(), "Other trip"), w = work(store, Model())
        try await w.read(f.id)
        let a = try #require(now(f).cancels.first); w.cancels(f, mail: a.mail.id, a.tickets[1])
        // The rows of all folders are counted together in the file, so those of the second folder get other numbers.
        let data = try JSONEncoder().encode(FolderCopy.of([other, f], [:]).copy), all = try JSONDecoder().decode(FolderCopy.self, from: data).all([:])
        let back = try #require(all.first { $0.name == "Trip" }), told = try #require(back.told.cancels.first)
        #expect(back.told.cancels.count == 1 && told.mail != a.mail.id, "the numbers are new")
        #expect(back.mails.first { $0.id == told.mail }?.messageId == "<3@rail.example>"); #expect(back.mails.first { $0.id == told.ticket }?.messageId == "<2@rail.example>")
        #expect(marked(now(back)) == ["train:K-1#2", "train:X-77"]); #expect(now(back).cancels.isEmpty)
    }

    /// The same ticket of the same mail in two folders, read with another day in the second one.
    @Test func aTicketThatStandsTwiceAfterTwoFoldersAreJoinedIsOneCardWithItsMark() async throws {
        let store = try Store.temporary(), w = work(store, Model())
        func ticket(_ name: String, _ day: String) throws -> Folder {
            let f = Folder(name: name, at: Date(milliseconds: 1)); f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
            store.context.insert(f); store.number(f)
            var booking = mail(1, Date(milliseconds: 500)), paper = mail(2, Date(milliseconds: 500))
            booking.messageId = "<booking@rail.example>"
            paper.messageId = ""; paper.paper = .mail; paper.part = 1; paper.subject = "ticket.pdf"; paper.text = "Ticket K-1"
            f.mails = [booking, paper]
            f.entries = try [#"{"id": 11, "source": 2, "at": 1000, "kind": "train", "agreement": "K-1", "topic": "dates_term", "summary": "Valid DAY", "detail": {"start": "DAY", "end": "DAY"}}"#,
                             #"{"id": 12, "source": 2, "at": 1100, "kind": "plan", "start": "DAYT13:14", "from": "Ammerfeld Hbf", "to": "Nordhafen Hbf", "number": "ICE 9001", "booking": "K-1"}"#]
                .map { entry(try #require(JSON.parse($0.replacingOccurrences(of: "DAY", with: day)))) }
            while f.numbered() < 100 {}
            return f
        }
        let keep = try ticket("Trip", "2027-02-09"), other = try ticket("Second trip", "2027-02-19")
        var line = entry(try #require(list(try unclear(), "entries").first { s($0, "effect") == "cancels" })); line.id = 31; line.mail = 30
        other.mails.append(mail(30, Date(milliseconds: 3_000))); other.entries.append(line)
        let a = try #require(now(other).cancels.first); w.cancels(other, mail: a.mail.id, try #require(a.tickets.first))
        #expect(marked(now(other)) == ["train:K-1", "train:X-77"])
        _ = try #require(await w.join(keep: keep, other: other))
        #expect(now(keep).agreements.map(\.key) == ["train:K-1", "train:X-77"], "one card"); #expect(marked(now(keep)) == ["train:K-1", "train:X-77"], "and it has the mark")
    }

    @Test func eachOfTwoTicketsSaysItsWayAndDayAndTheWordOfThePersonIsToldAsTheirs() async throws {
        let store = try Store.temporary(), f = folder(store, try unclear()), w = work(store, Model()), today = try #require(Day("2027-01-10"))
        try await w.read(f.id)
        func trips(_ r: AgreementTerms.Result) -> [String: String] { Dictionary(uniqueKeysWithValues: r.agreements.map { ($0.key, TermsView.card($0, kind: $0.kind, today: today).trip) }) }
        let a = try #require(now(f).questions.first), all = trips(now(f))
        #expect(TicketCancel.from(a.mail) == "Mail from Nordbahn, 1 Jan")
        #expect(all["train:K-1"] == "Ammerfeld Hbf to Nordhafen Hbf, Tue\u{A0}9\u{A0}Feb"); #expect(all["train:K-1#2"] == "Nordhafen Hbf to Ammerfeld Hbf, Sun\u{A0}14\u{A0}Feb")
        w.cancels(f, mail: a.mail.id, a.tickets[0])
        let mark = try #require(now(f).agreements.first { $0.key == "train:K-1" }?.mark)
        #expect(TicketCancel.why(mark) == "You said so for: Mail from Nordbahn, 1 Jan.")
        // One ticket needs no such line, and a day that the title has is not said twice.
        let first = list(try unclear(), "entries").filter { n($0, "source") == 1 }.map(entry), one = AgreementTerms.of(first, zone: zone)
        #expect(Array(trips(one).values) == [""])
        var named = try #require(one.agreements.first); named.name = "Way back, Sun 14 Feb"; named.trip = ["Nordhafen Hbf to Ammerfeld Hbf", "Sun\u{A0}14\u{A0}Feb"]
        #expect(TermsView.card(named, kind: "train", today: today).trip == "Nordhafen Hbf to Ammerfeld Hbf")
    }

    /// Every row of the table with a sure model, a wrong one and none, through the store as the app does it.
    @Test func theWordOfThePersonHoldsAgainstWhatComesNextWithAnyModel() async throws {
        let doc = try vectors("ticket-cancel-table"), base = list(doc, "entries").map(entry), table = list(doc, "cases")
        #expect(table.count == 61)
        for c in table {
            for (name, paper) in [("sure", 2), ("wrong", 1), ("none", 0)] {
                let store = try Store.temporary(), f = Folder(name: "Trip", at: Date(milliseconds: 1))
                f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
                store.context.insert(f); store.number(f)
                while f.numbered() < 100 {}
                var chosen = n(c, "model"), calls = 0
                var w = work(store, Model())
                w.cancelled = { a, _ in
                    calls += 1
                    return chosen == 0 ? nil : Dictionary(uniqueKeysWithValues: a.tickets.enumerated().map { ("ticket_\($0.offset + 1)", $0.element.paper == chosen ? 0.93 : 0.02) })
                }
                func come(_ s: Int, _ rows: [FolderEntry]) { f.mails.append(mail(s, rows[0].at)); f.entries += rows }
                func cancel(_ kind: String, _ s: Int) throws {
                    let mail = try #require(doc["mails"]?[kind])
                    come(s, (mail.items ?? [mail]).enumerated().map { i, x in
                        var e = entry(x); e.id = s * 10 + i; e.quote = "q\(s)\(i)"; e.mail = s; e.at = Date(milliseconds: s * 1_000)
                        return e
                    })
                }
                for s in [1, 2] { come(s, base.filter { $0.mail == s }) }
                for (i, k) in list(c, "first").compactMap(\.text).enumerated() { try cancel(k, 3 + i) }
                try await w.read(f.id)
                switch s(c, "said") {
                case "tookOut": await w.takeOut(f, 30)
                case "corrected":
                    var e = try #require(f.entries.first { $0.id == 30 }); e.value = "Not cancelled"
                    await w.correct(f, e)
                case "undo": w.stands(f, "train:K-1#2")
                case "answered": w.cancels(f, mail: 3, try #require(now(f).questions.first?.tickets.first { $0.paper == 1 }))
                case "none": w.cancels(f, mail: 3, nil)
                default: break
                }
                calls = 0; chosen = paper
                if !s(c, "next").isEmpty { try cancel(s(c, "next"), 9) }
                try await w.read(f.id); try await w.read(f.id)
                let all = try #require(c["expect"]), want = all[name] ?? all, r = now(f), about = "\(s(c, "id")), \(name): \(s(c, "why"))"
                #expect(marked(r).filter { $0.hasPrefix("train:K-1") } == list(want, "marked").compactMap(\.text), "\(about)")
                #expect(r.questions.map { [$0.mail.id] + $0.tickets.map(\.paper) } == list(want, "asks").map { ($0.items ?? []).compactMap(\.count) }, "\(about)")
                #expect(calls == n(want, "calls"), "\(about)")
            }
        }
    }

    @Test func whatThePersonSaysWhileTheModelIsAskedHolds() async throws {
        let store = try Store.temporary(), f = folder(store, try one("theReturnTripWithoutPrintedWaysAsks")), plain = work(store, Model())
        var w = plain, seen = -1
        w.cancelled = { _, _ in seen = now(f).questions.count; await plain.takeOut(f, 5); return ["ticket_2": 0.95] }
        try await w.read(f.id)
        #expect(seen == 0, "the page asks nothing while the model is asked")
        #expect(marked(now(f)).isEmpty); #expect(now(f).cancels.isEmpty)

        let other = folder(store, try one("anotherCodeAndOtherSpelledStationsAsk"), "Other trip")
        w.cancelled = { a, _ in _ = await plain.cancels(other, mail: a.mail.id, nil); return ["ticket_2": 0.95] }
        try await w.read(other.id)
        #expect(marked(now(other)) == ["train:X-77"], "none of these was said first")
    }

    @Test func aChanceUnderTheLimitIsNoChoice() {
        let mail = AgreementTerms.SourceRef(id: 3, name: "Nordbahn", date: "1 Jan", fullDate: "1 Jan 2027", at: .distantPast)
        let a = TicketCancel.Ask(mail: mail, facts: [], tickets: [.init(paper: 1, order: "train:K-1", key: "train:K-1", label: "A", facts: [])], fresh: true)
        #expect(TicketCancel.pick(a, ["ticket_1": 0.84]) == nil); #expect(TicketCancel.pick(a, ["ticket_1": 0.85])?.paper == 1); #expect(TicketCancel.pick(a, ["none": 0.99]) == nil)
    }
}
