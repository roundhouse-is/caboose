import Foundation
import Testing
@testable import Caboose

/// The four invented tickets in papers/ and the shared cases of tickets.json, which the Android app reads too.
@MainActor struct TripTicketsTests {
    let doc: JSON
    let zone = TimeZone(identifier: "Europe/Berlin")!
    init() throws { doc = try #require(try vectors("tickets")) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.text ?? "" }
    func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }
    var pairs: [JSON] { list(doc, "pairs") }
    let base = When.date("2026-12-22T09:00:00Z")!

    func paper(_ id: Int, _ text: String, _ at: Date) -> FolderMail {
        var m = FolderMail()
        m.id = id; m.box = 0; m.uid = 0; m.sender = ""; m.name = ""; m.subject = "\(id).pdf"; m.at = at; m.text = text; m.place = .inside
        m.paper = .shared; m.byPerson = true; m.read = true; m.readAt = at; m.filed = at
        return m
    }

    func plans(_ m: FolderMail, _ answer: JSON) throws -> [FolderEntry] {
        let raw = try #require(answer.encoded)
        return try #require(FolderRead.parsed(raw, [.init(mail: m, text: m.text)], zone: zone))
    }

    func terms(_ m: FolderMail, _ answer: JSON) throws -> [FolderEntry] {
        let raw = try #require(answer.encoded)
        return try #require(TermsRead.parsed(raw, text: m.text, folderId: 1, sourceId: m.id, at: m.at, zone: zone))
    }

    struct PairState {
        let out: FolderMail, back: FolderMail, mails: [FolderMail], settled: [FolderEntry], state: FolderState, terms: AgreementTerms.Result
    }
    func pairState(_ pair: JSON, _ outAt: Date, _ backAt: Date) throws -> PairState {
        let out = paper(1, s(pair, "outText"), outAt), back = paper(2, s(pair, "backText"), backAt)
        let mails = [out, back]
        let outRead = try #require(pair["outRead"]), backRead = try #require(pair["backRead"])
        let outTerms = try #require(pair["outTerms"]), backTerms = try #require(pair["backTerms"])
        var all = try plans(out, outRead) + plans(back, backRead)
        all += try terms(out, outTerms) + terms(back, backTerms)
        var n = 0
        let numbered = all.map { e -> FolderEntry in
            var e = e
            n += 1
            e.id = n
            return e
        }
        let settled = FolderState.settle(numbered, mails, zone: zone)
        return PairState(out: out, back: back, mails: mails, settled: settled, state: FolderState(mails, settled, zone: zone),
                         terms: AgreementTerms.of(settled, mails: mails, zone: zone))
    }

    @Test func eachPairInBothOrdersGivesEveryTrainAsItsOwnBookingAndTwoTicketCards() throws {
        for pair in pairs {
            let label = s(pair, "id")
            for (way, oa, ba) in [("together", base, base), ("out first", base, base.addingTimeInterval(1)), ("back first", base.addingTimeInterval(1), base)] {
                let ps = try pairState(pair, oa, ba)
                let trains = (list(pair["outRead"], "entries").map { s($0, "number") } + list(pair["backRead"], "entries").map { s($0, "number") }).sorted()
                #expect(ps.state.plans.compactMap { Leg.of($0)?.number }.sorted() == trains, "\(label) \(way): every train is a booking")
                #expect(ps.state.plans.count == 4, "\(label) \(way)")
                let cards = list(pair, "cards")
                let tickets = ps.terms.agreements.filter { $0.kind == "train" }
                #expect(tickets.count == 2, "\(label) \(way): two ticket agreements")
                let today = Day("2026-12-22")!
                let got = tickets.map { TermsView.card($0, kind: $0.kind, today: today) }.sorted { $0.title < $1.title }
                let want = cards.map { (s($0, "title"), s($0, "id")) }.sorted { $0.0 < $1.0 }
                #expect(got.map { ($0.title, $0.id) }.map { $0.0 } == want.map { $0.0 }, "\(label) \(way): card names")
                for (i, card) in got.enumerated() where i < want.count {
                    let c = cards.first { s($0, "title") == want[i].0 }!
                    let binding = card.rows.first { $0.line.fact.topic == "rights.changes" }
                    #expect(binding?.value == s(c, "binding"), "\(label) \(card.title): time is departure")
                    let valid = card.rows.first { $0.line.fact.topic == "dates_term" }
                    #expect(valid?.line.fact.detail["start"] == s(c, "valid"), "\(label) \(card.title): own validity")
                    #expect(card.agreement.conflicts.isEmpty, "\(label) \(card.title): no conflicts")
                }
                let open = ps.state.openSteps.map(\.words)
                #expect(open.contains { $0.contains("18:09") && $0.contains("Tindvik") }, "\(label) \(way): uncovered out is a step: \(open)")
                #expect(open.contains { $0.contains("09:33") && $0.contains("Kornmark") }, "\(label) \(way): uncovered back is a step: \(open)")
            }
        }
    }

    @Test func wayOutTodayNextIsTheTrainNotTomorrowsCar() throws {
        let pair = try #require(pairs.first { s($0, "id") == "early" })
        let out = paper(1, s(pair, "outText"), base)
        var car = FolderMail()
        car.id = 2; car.box = 1; car.uid = 1; car.sender = "desk@cars.example"; car.subject = "Your rental"; car.at = base.addingTimeInterval(5)
        car.text = "Pick up the rental car at Kestrel Cars, 4 Harbour Road on 10 February 2027 at 10:00."; car.place = .inside; car.read = true; car.readAt = base
        let outRead = try #require(pair["outRead"])
        var all = try plans(out, outRead).enumerated().map { i, e -> FolderEntry in
            var e = e
            e.id = i + 1
            return e
        }
        var rental = FolderEntry(kind: .plan, words: "Rental car", value: "2027-02-10T10:00", quote: "Pick up the rental car at Kestrel Cars, 4 Harbour Road on 10 February 2027 at 10:00.", mail: 2, at: base.addingTimeInterval(5))
        rental.id = 99
        rental.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-1", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road"), end: "2027-02-10T18:00").text
        all.append(rental)
        let mails = [out, car]
        let state = FolderState(mails, FolderState.settle(all, mails, zone: zone), zone: zone)
        let trip = try #require(FolderTrip.of(state, zone, least: 1))
        let now = When.date("2027-02-09T08:00:00+01:00")!
        let next = trip.next(now)
        #expect(next.first?.words.contains("Train ICE 9903") == true, "today's train is first: \(next.map(\.words))")
        #expect(next.first?.day == Day("2027-02-09"))
        let day = try #require(trip.days.first { $0.day == Day("2027-02-09") })
        #expect(day.rows.contains { $0.stop.leg.number == "ICE 9903" })
    }

    @Test func aFullDateElsewhereOnThePaperDecidesTheOrderOfDayAndMonth() throws {
        let found = FolderDates.find("09.02.2027 00:00 bis 10.02.2027 10:00, gilt am 09.02. ab 13:14")
        #expect(found.filter { $0.month == 2 && $0.day == 9 }.count == 2)
        #expect(found.filter { $0.year == nil }.allSatisfy { !$0.unsure }, "the full date settles 09.02.")
        let pair = try #require(pairs.first { s($0, "id") == "early" })
        let out = paper(1, s(pair, "outText"), base)
        let outRead = try #require(pair["outRead"])
        let first = try #require(try plans(out, outRead).first)
        #expect((first.doubt?.rawValue ?? "") == "" && first.value == "2027-02-09T13:14")
    }

    @Test func aColumnReadDirectTrainKeepsItsTime() throws {
        let c = try #require(doc["column"])
        var m = FolderMail()
        m.id = 1; m.box = 0; m.uid = 0; m.sender = ""; m.subject = "Rail reservation.pdf"; m.at = base; m.text = s(c, "text"); m.place = .inside; m.read = true; m.readAt = base; m.paper = .shared; m.byPerson = true; m.filed = base
        let raw = try #require(c["answer"]?.encoded)
        let parsed = try #require(FolderRead.parsed(raw, [.init(mail: m, text: m.text)], zone: zone))
        let e = try #require(parsed.first)
        let want = try #require(c["expect"])
        #expect((e.doubt?.rawValue ?? "") == s(want, "doubt"))
        #expect(e.value == s(want, "start") && Leg.of(e)?.end == s(want, "end"))
    }

    @Test func aDoubtfulTrainShowsAsDoubtfulInTheFolderAndInNext() throws {
        let table = "Harrowmere Hbf 17.12. ab 23:17 14 ICE 592\nBerlin Hbf 18.12. an 00:31 5"
        var m = FolderMail()
        m.id = 1; m.box = 0; m.uid = 0; m.sender = ""; m.subject = "Rail reservation.pdf"; m.at = base; m.text = table; m.place = .inside; m.read = true; m.readAt = base; m.paper = .shared; m.byPerson = true; m.filed = base
        let raw = #"{"entries":[{"mail":"1","kind":"plan","type":"train","start":"2026-12-18T00:31","until":"2026-12-18T00:31","from":"Harrowmere Hbf","to":"Berlin Hbf","number":"ICE 592","quote":"Harrowmere Hbf 17.12. ab 23:17 14 ICE 592","words":"Train"}]}"#
        let parsed = try #require(FolderRead.parsed(raw, [.init(mail: m, text: m.text)], zone: zone))
        var doubt = try #require(parsed.first)
        #expect(doubt.doubt == .compare)
        doubt.id = 1
        var stay = FolderEntry(kind: .plan, words: "Hotel", value: "2026-12-17T15:00", quote: "Hotel", mail: 2, at: base)
        stay.id = 10; stay.plan = Leg(type: Leg.stay, name: "Hotel", from: TripSpot(name: "Hotel", address: "1 Road, Berlin"), end: "2026-12-19T11:00").text
        var hm = FolderMail(); hm.id = 2; hm.box = 1; hm.uid = 1; hm.sender = "h@hotel.example"; hm.subject = "Stay"; hm.at = base; hm.text = "Hotel"; hm.place = .inside; hm.read = true
        let mails = [m, hm], settled = FolderState.settle([doubt, stay], mails, zone: zone)
        let state = FolderState(mails, settled, zone: zone)
        let trip = try #require(FolderTrip.of(state, zone, least: 1))
        #expect(trip.stops.contains { $0.leg.number == "ICE 592" && !$0.entry.sure })
        let day = try #require(trip.days.first { $0.day == Day("2026-12-18") })
        #expect(day.rows.contains { $0.stop.leg.number == "ICE 592" })
        let next = trip.next(When.date("2026-12-17T20:00:00+01:00")!)
        #expect(next.contains { $0.words.contains("Train ICE 592") }, "doubtful train in Next: \(next.map(\.words))")
        let folder = Folder(name: "Trip", at: Date(timeIntervalSince1970: 1)); folder.state = .kept; folder.kindName = Folder.tripKind
        folder.mails = mails; folder.entries = settled
        let lookup = DayLookup.entries([FolderWhole(folder, zone: zone)], locked: { _ in false })
        #expect(lookup.contains { $0.words.contains("ICE 592") && $0.unconfirmed }, "doubtful train in lookup: \(lookup.map(\.words))")
    }

    @Test func unresolvedTrainWithDayAndTimeGetsOneHintedReadThenNotBookedYet() async throws {
        let pair = try #require(pairs.first { s($0, "id") == "early" })
        let now = base
        let store = try Store.temporary()
        let folder = Folder(name: "Trip", at: now)
        folder.state = .kept; folder.kindName = Folder.tripKind; folder.said = Folder.none; folder.checked = now; folder.code = 1
        store.context.insert(folder)
        var p = FolderPapers.added(.shared, "way-out.pdf", nil, now: now, text: s(pair, "outText"))
        p.id = folder.numbered()
        folder.mails = [p]
        try store.context.save()
        var reads: [String] = [], termsAsked = 0
        let outTerms = try #require(pair["outTerms"]?.encoded)
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { system, user in
                                  if system.hasPrefix("You read an agreement") { termsAsked += 1; return outTerms }
                                  if system == FolderRead.entries("English") { reads.append(user); return #"{"entries":[]}"# }
                                  return #"{"entries":[]}"#
                              } }, now: { now }, zone: zone, language: "English")
        try await work.read(folder.id)
        #expect(termsAsked == 1)
        #expect(reads.count == 2, "one more reading with the hint")
        #expect(reads.last?.contains("13:14") == true && reads.last?.contains("2027-02-09") == true, "hint names day and time")
        let page = FolderAsk.page(FolderWhole(folder, zone: zone), room: 8_000)
        let missing = try #require(doc["missing"])
        #expect(page.contains(s(missing, "line")), "Not booked yet line: \(page)")
        try await work.read(folder.id)
        #expect(reads.count == 2, "no second hinted reading")
        #expect(folder.entries.filter { $0.kind == .plan }.isEmpty)
    }

    @Test func uncoveredTrainKeepsItsLegAndIsAnOpenStepUntilCoveredOrDone() throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let out = paper(1, s(pair, "outText"), base)
        let outRead = try #require(pair["outRead"])
        var raw = try plans(out, outRead).enumerated().map { i, e -> FolderEntry in
            var e = e
            e.id = i + 1
            return e
        }
        let mails = [out], settled = FolderState.settle(raw, mails, zone: zone), state = FolderState(mails, settled, zone: zone)
        let trip = try #require(FolderTrip.of(state, zone, least: 1))
        let now = When.date("2027-02-22T17:55:00+01:00")!
        let sentence = "This ticket does not cover the 18:09 train to Tindvik. You need another one."
        #expect(trip.next(now).first?.words.contains(sentence) == true, "Next says it: \(trip.next(now).map(\.words))")
        #expect(trip.next(now).first?.words.contains("18:09. This ticket does not cover") == true, "a full stop stands between the platform and the uncovered line: \(trip.next(now).map(\.words))")
        let step = try #require(state.openSteps.first { $0.words.contains("18:09") && $0.words.contains("Tindvik") })
        #expect(step.yours, "the step is the person's: \(state.openSteps.map(\.words))")

        var cover = FolderEntry(kind: .plan, words: "Train to Tindvik", value: "2027-02-22T18:09", quote: "Other ticket", mail: 9, at: base.addingTimeInterval(10))
        cover.id = 100; cover.plan = Leg(type: Leg.train, number: "RE96", from: TripSpot(name: "Nordhafen Hbf"), to: TripSpot(name: "Tindvik"), end: "2027-02-22T20:47").text
        var other = FolderMail(); other.id = 9; other.box = 1; other.uid = 1; other.sender = "rail@example"; other.subject = "Another ticket"; other.at = base.addingTimeInterval(10); other.text = "Other ticket"; other.place = .inside; other.read = true
        let covered = FolderState(mails + [other], FolderState.settle(settled + [cover], mails + [other], zone: zone), zone: zone)
        #expect(!covered.openSteps.contains { $0.words.contains("18:09") }, "a ticket for that part closes it")

        var done = FolderEntry(kind: .event, label: FolderEntry.done, words: FolderState.did(step.words), quote: "Done", mail: 0, message: UUID(), at: base.addingTimeInterval(20))
        done.id = 101; done.fix = .mine; done.fixed = base.addingTimeInterval(20)
        let said = FolderState(mails, FolderState.settle(settled + [done], mails, zone: zone), zone: zone)
        #expect(!said.openSteps.contains { $0.words.contains("18:09") }, "the person's word closes it too")
        let saidTrip = try #require(FolderTrip.of(said, zone, least: 1))
        #expect(!saidTrip.stops.contains { $0.coverLine.contains("18:09") }, "marking the cover step done clears the uncovered line on the day: \(saidTrip.stops.map(\.coverLine))")
        #expect(!saidTrip.next(now).contains { $0.words.contains("does not cover the 18:09") }, "marking the cover step done clears the uncovered line in Next: \(saidTrip.next(now).map(\.words))")
    }

    @Test func onePickupCountsOnceInNext() throws {
        func mail(_ id: Int, _ uid: Int, _ at: Date) -> FolderMail {
            var m = FolderMail(); m.id = id; m.box = 1; m.uid = uid; m.sender = "cars@example"; m.subject = "Rental"; m.at = at
            m.text = "Pick up at Kestrel Cars, 4 Harbour Road at 10:00."; m.place = .inside; m.read = true; return m
        }
        let mails = [mail(1, 1, base), mail(2, 2, base.addingTimeInterval(1))]
        let leg = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-1", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road"), end: "2027-01-02T18:00").text
        let leg2 = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-2", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road"), end: "2027-01-02T18:00").text
        var a = FolderEntry(kind: .plan, words: "Rental car", value: "2027-01-02T10:00", quote: "Pick up", mail: 1, at: base)
        a.id = 1; a.plan = leg
        var b = FolderEntry(kind: .plan, words: "Rental car", value: "2027-01-02T10:00", quote: "Pick up", mail: 2, at: base.addingTimeInterval(1))
        b.id = 2; b.plan = leg2
        let state = FolderState(mails, FolderState.settle([a, b], mails, zone: zone), zone: zone)
        let trip = try #require(FolderTrip.of(state, zone, least: 1))
        let next = trip.next(When.date("2027-01-02T08:00:00+01:00")!)
        #expect(next.count == 1, "the same pickup is one line in Next: \(next.map(\.words))")
        #expect(next.first?.words.contains("Pick up") == true)
    }
}
