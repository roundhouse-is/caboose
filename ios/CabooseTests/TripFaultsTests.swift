import Foundation
import Testing
@testable import Caboose

private final class TripFaultsHere {}

/// The round two faults of trip tickets on the iPhone: coverage, ticket papers, doubts, hints and pickups.
@MainActor struct TripFaultsTests {
    let doc: JSON
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let base = When.date("2026-12-22T09:00:00Z")!
    init() throws { doc = try #require(try vectors("tickets")) }

    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.text ?? "" }
    func obj(_ j: JSON?, _ k: String) -> JSON { j?[k] ?? JSON.null }
    func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }
    var pairs: [JSON] { list(doc, "pairs") }

    func paper(_ id: Int, _ text: String, _ at: Date) -> FolderMail {
        var m = FolderMail()
        m.id = id; m.box = 0; m.uid = 0; m.sender = ""; m.name = ""; m.subject = "\(id).pdf"; m.at = at; m.text = text; m.place = .inside
        m.paper = .shared; m.byPerson = true; m.read = true; m.readAt = at; m.filed = at
        return m
    }
    func mail(_ id: Int, _ text: String, _ at: Date, subject: String = "Mail") -> FolderMail {
        var m = FolderMail()
        m.id = id; m.box = 1; m.uid = id; m.sender = "rail@example"; m.subject = subject; m.at = at; m.text = text; m.place = .inside; m.read = true; m.readAt = at
        return m
    }
    func plans(_ m: FolderMail, _ raw: String) -> [FolderEntry] {
        FolderRead.parsed(raw, [.init(mail: m, text: m.text)], zone: zone) ?? []
    }
    func terms(_ m: FolderMail, _ raw: String) -> [FolderEntry] {
        TermsRead.parsed(raw, text: m.text, folderId: 1, sourceId: m.id, at: m.at, zone: zone) ?? []
    }
    func numbered(_ entries: [FolderEntry]) -> [FolderEntry] {
        entries.enumerated().map { i, e in var e = e; e.id = i + 1; return e }
    }
    func state(_ mails: [FolderMail], _ raw: [FolderEntry]) -> FolderState {
        let settled = FolderState.settle(numbered(raw), mails, zone: zone)
        return FolderState(mails, settled, zone: zone)
    }
    func term(_ id: Int, _ source: Int, _ at: Date, _ kind: String, _ agreement: String, _ topic: String, _ summary: String,
              effect: String = TermFact.base, detail: [String: String] = [:], parties: String = "Beispiel", quote: String? = nil,
              fix: FolderEntry.Fix? = nil, scope: String = TermFact.agreement, leg: String = "") -> FolderEntry {
        var e = FolderEntry(kind: .term, label: topic, words: topic, value: summary, quote: quote ?? summary, mail: source, at: at)
        e.id = id
        e.plan = TermFact(agreementKind: kind, agreementId: agreement, parties: parties, topic: topic, effect: effect, scope: scope,
                          leg: leg, item: "", label: topic, summary: summary, detail: detail, quote: quote ?? summary, termsLink: "").text
        e.fix = fix
        return e
    }
    func legEntry(_ id: Int, _ source: Int, _ at: Date, _ start: String, _ leg: Leg, doubt: FolderEntry.Doubt? = nil) -> FolderEntry {
        var e = FolderEntry(kind: .plan, words: leg.title(), value: start, quote: leg.title(), mail: source, at: at)
        e.id = id; e.plan = leg.text; e.doubt = doubt
        return e
    }

    @Test func hotelOrTypedEventOnTheTravelDayDoesNotCloseTheUncoveredTrainStep() throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let out = paper(1, s(pair, "outText"), base)
        let mails = [out]
        let raw = plans(out, try #require(pair["outRead"]?.encoded)) + terms(out, try #require(pair["outTerms"]?.encoded))
        let initial = state(mails, raw)
        #expect(initial.openSteps.contains { $0.words.contains("18:09") && $0.words.contains("Tindvik") },
                "uncovered train is an open step: \(initial.openSteps.map(\.words))")
        let hotel = legEntry(500, 9, base.addingTimeInterval(1), "2027-02-22T15:00",
                             Leg(type: Leg.stay, name: "Hotel Fjord", end: "2027-02-23T10:00"))
        let event = legEntry(501, 9, base.addingTimeInterval(2), "2027-02-22T16:00",
                             Leg(type: Leg.other, name: "Pick up keys"))
        for (label, cover) in [("hotel", hotel), ("typed event", event)] {
            let after = state(mails, raw + [cover])
            #expect(after.openSteps.contains { $0.words.contains("18:09") && $0.words.contains("Tindvik") },
                    "\(label) is no ticket for the 18:09 train: \(after.openSteps.map(\.words))")
        }
        let elsewhere = legEntry(502, 9, base.addingTimeInterval(3), "2027-02-22T18:09",
                                 Leg(type: Leg.train, number: "RE1", from: TripSpot(name: "Elsewhere"), to: TripSpot(name: "Othertown"), end: "2027-02-22T19:00"))
        let wrong = state(mails, raw + [elsewhere])
        #expect(wrong.openSteps.contains { $0.words.contains("18:09") && $0.words.contains("Tindvik") }, "another route is no cover")
    }

    @Test func uncoveredLineGoesAwayWhenAnotherTicketCoversItMergedOrNot() throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let out = paper(1, s(pair, "outText"), base)
        let mails = [out]
        let raw = plans(out, try #require(pair["outRead"]?.encoded)) + terms(out, try #require(pair["outTerms"]?.encoded))
        let now = try #require(When.date("2027-02-22T17:55:00+01:00"))
        func check(_ label: String, _ booking: String, _ source: Int, clears: Bool) throws {
            let cover = legEntry(600 + source, source, base.addingTimeInterval(Double(10_000 + source)), "2027-02-22T18:09",
                                 Leg(type: Leg.train, number: "RE96", booking: booking, from: TripSpot(name: "Nordhafen Hbf", gate: "3"), to: TripSpot(name: "Tindvik"), end: "2027-02-22T20:47"))
            let other = mail(source, "Another ticket", base.addingTimeInterval(Double(10_000 + source)), subject: "Another ticket")
            let after = state(mails + [other], raw + [cover])
            let trip = try #require(FolderTrip.of(after, zone, least: 1))
            let next = trip.next(now).map(\.words)
            let day = trip.days.filter { $0.day == Day("2027-02-22")! }.flatMap(\.rows).map(\.stop.coverLine).filter { !$0.isEmpty }
            if clears {
                #expect(!after.openSteps.contains { $0.words.contains("18:09") }, "\(label) closes the open step: \(after.openSteps.map(\.words))")
                #expect(!next.contains { $0.contains("does not cover") }, "\(label) Next has no uncovered line: \(next)")
                #expect(day.isEmpty, "\(label) day rows keep no uncovered line: \(day)")
                #expect(trip.stops.allSatisfy { $0.coverLine.isEmpty }, "\(label) stops keep no uncovered quote: \(trip.stops.map(\.coverLine))")
            } else {
                #expect(after.openSteps.contains { $0.words.contains("18:09") }, "\(label) keeps the open step: \(after.openSteps.map(\.words))")
                #expect(next.contains { $0.contains("does not cover the 18:09") }, "\(label) keeps the uncovered line in Next: \(next)")
                #expect(day.contains { $0.contains("18:09") }, "\(label) keeps the uncovered line on the day: \(day)")
            }
        }
        try check("different booking number", "OTHER-9001", 2, clears: true)
        try check("same booking number does not clear", "700100200400", 3, clears: false)
    }

    @Test func aNonTicketRenewalKeepsOneAgreementAndABeforeLine() throws {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "gym", "GYM-1", "price", "39.90 EUR/month"),
            term(2, 1, Date(milliseconds: 1_100), "gym", "GYM-1", "dates_term", "Jan 2027 to Jan 2028", detail: ["start": "2027-01-01", "end": "2028-01-01"]),
            term(3, 2, Date(milliseconds: 2_000), "gym", "GYM-1", "price", "44.90 EUR/month", effect: TermFact.replaces),
            term(4, 2, Date(milliseconds: 2_100), "gym", "GYM-1", "dates_term", "Feb 2027 to Feb 2028", effect: TermFact.replaces, detail: ["start": "2027-02-01", "end": "2028-02-01"]),
        ]
        let result = AgreementTerms.of(entries, zone: zone)
        let gym = result.agreements.filter { $0.kind == "gym" }
        #expect(gym.count == 1, "a renewal is one agreement: \(gym.map(\.key))")
        let price = try #require(gym.first?.effective.first { $0.fact.topic == "price" })
        #expect(price.fact.summary == "44.90 EUR/month")
        #expect(price.before.map(\.fact.summary) == ["39.90 EUR/month"])
        #expect(gym.first?.effective.first { $0.fact.topic == "dates_term" }?.fact.detail["start"] == "2027-02-01")
    }

    @Test func aTicketReplacementPaperReachesTheTicketItReplaces() throws {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "T-1", "dates_term", "9 to 10 Feb", detail: ["start": "2027-02-09", "end": "2027-02-10T10:00"]),
            term(2, 1, Date(milliseconds: 1_100), "train", "T-1", "plan_tier", "Sparpreis"),
            term(3, 2, Date(milliseconds: 2_000), "train", "T-1", "dates_term", "1 to 2 Mar", effect: TermFact.replaces, detail: ["start": "2027-03-01", "end": "2027-03-02T10:00"]),
            term(4, 2, Date(milliseconds: 2_100), "train", "T-1", "plan_tier", "Flex", effect: TermFact.replaces),
        ]
        let result = AgreementTerms.of(entries, zone: zone)
        let train = result.agreements.filter { $0.kind == "train" }
        #expect(train.count == 1, "the replacement is the same ticket agreement: \(train.map(\.key))")
        #expect(train.first?.effective.first { $0.fact.topic == "dates_term" }?.fact.detail["start"] == "2027-03-01")
        let tier = try #require(train.first?.effective.first { $0.fact.topic == "plan_tier" })
        #expect(tier.fact.summary == "Flex")
        #expect(tier.before.map(\.fact.summary) == ["Sparpreis"])
    }

    @Test func aPartOfAJourneyAndADateWithOrWithoutTimeStillMerge() {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "T-2", "dates_term", "9 Feb", detail: ["start": "2027-02-09", "end": "2027-02-10T10:00"]),
            term(2, 1, Date(milliseconds: 1_100), "train", "T-2", "plan_tier", "Sparpreis"),
            legEntry(3, 1, Date(milliseconds: 1_200), "2027-02-09T13:14",
                     Leg(type: Leg.train, number: "ICE 9903", booking: "T-2", from: TripSpot(name: "Ammerfeld Hbf"), to: TripSpot(name: "Nordhafen Hbf"), end: "2027-02-09T17:52")),
            term(4, 2, Date(milliseconds: 2_000), "train", "T-2", "dates_term", "9 Feb", detail: ["start": "2027-02-09T00:00", "end": "2027-02-10T10:00"]),
            term(5, 2, Date(milliseconds: 2_100), "train", "T-2", "allowance.bag_cabin", "1 bag"),
            legEntry(6, 2, Date(milliseconds: 2_200), "2027-02-09T13:14",
                     Leg(type: Leg.train, number: "ICE 9903", booking: "T-2", from: TripSpot(name: "Ammerfeld Hbf"), to: TripSpot(name: "Nordhafen Hbf"), end: "2027-02-09T17:52")),
            legEntry(7, 2, Date(milliseconds: 2_300), "2027-02-09T18:09",
                     Leg(type: Leg.train, number: "RE96", booking: "T-2", from: TripSpot(name: "Nordhafen Hbf"), to: TripSpot(name: "Tindvik"), end: "2027-02-09T20:47")),
        ]
        let result = AgreementTerms.of(entries, zone: zone)
        let train = result.agreements.filter { $0.kind == "train" }
        #expect(train.count == 1, "a reservation for one leg is the same train agreement: \(train.map(\.key))")
        let topics = Set(train.first?.effective.map(\.fact.topic) ?? [])
        #expect(topics.isSuperset(of: ["plan_tier", "allowance.bag_cabin", "dates_term"]), "both papers' facts stay: \(topics)")
    }

    @Test func aTicketCardIsNamedFromItsValidityNotAMuchEarlierCancellationDeadline() {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "T-3", "plan_tier", "Sparpreis", detail: ["direction": "out"]),
            term(2, 1, Date(milliseconds: 1_100), "train", "T-3", "dates_term", "9 to 10 Feb", detail: ["start": "2027-02-09T00:00", "end": "2027-02-10T10:00", "direction": "out"]),
            term(3, 1, Date(milliseconds: 1_200), "train", "T-3", "rights.cancel_free", "Free cancellation until 1 Feb", detail: ["until": "2027-02-01T18:00", "direction": "out"]),
            legEntry(4, 1, Date(milliseconds: 1_300), "2027-02-09T13:14",
                     Leg(type: Leg.train, number: "ICE 9903", from: TripSpot(name: "Ammerfeld Hbf"), to: TripSpot(name: "Nordhafen Hbf"), end: "2027-02-09T17:52")),
        ]
        let result = AgreementTerms.of(entries, zone: zone)
        #expect(result.agreements.first { $0.kind == "train" }?.name == "Way out, Tue 9 Feb")
    }

    @Test func aCardIsNotCalledWayBackWithoutADirectionOnItsPaper() {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "T-4", "dates_term", "9 Feb", detail: ["start": "2027-02-09"]),
            legEntry(2, 1, Date(milliseconds: 1_100), "2027-02-09T09:00",
                     Leg(type: Leg.train, number: "RE1", booking: "T-4", from: TripSpot(name: "A"), to: TripSpot(name: "B"), end: "2027-02-09T10:00")),
            term(3, 2, Date(milliseconds: 2_000), "train", "T-4", "dates_term", "10 Feb", detail: ["start": "2027-02-10"]),
            legEntry(4, 2, Date(milliseconds: 2_100), "2027-02-10T09:00",
                     Leg(type: Leg.train, number: "RE2", booking: "T-4", from: TripSpot(name: "B"), to: TripSpot(name: "C"), end: "2027-02-10T10:00")),
        ]
        let trains = AgreementTerms.of(entries, zone: zone).agreements.filter { $0.kind == "train" }
        #expect(trains.count == 2)
        #expect(trains.allSatisfy { !$0.name.contains("Way back") }, "no direction means no Way back: \(trains.map(\.name))")
        #expect(trains.allSatisfy { !$0.name.contains("Way out") }, "no direction means no guessed way word: \(trains.map(\.name))")
    }

    @Test func replacedAndDoubtfulBookingsCountAsReadWhenDecidingAMissingDeparture() {
        let result = AgreementTerms.of([term(1, 1, Date(milliseconds: 1_000), "train", "T-5", "rights.changes", "Fixed to ICE 9903", detail: ["departs": "2027-02-09T13:14"])], zone: zone)
        let old = legEntry(10, 1, base, "2027-02-09T13:14",
                           Leg(type: Leg.train, number: "ICE 9903", booking: "T-5", from: TripSpot(name: "A"), to: TripSpot(name: "B"), end: "2027-02-09T17:52"))
        let moved = legEntry(11, 1, base.addingTimeInterval(1), "2027-02-09T13:29",
                             Leg(type: Leg.train, number: "ICE 9903", booking: "T-5", from: TripSpot(name: "A"), to: TripSpot(name: "B"), end: "2027-02-09T17:52"))
        let m = mail(1, "Change", base.addingTimeInterval(1))
        let replaced = FolderState([m], FolderState.settle([old, moved], [m], zone: zone), zone: zone)
        #expect(TripTickets.missing(result, replaced).isEmpty, "a replaced 13:14 was read")
        let doubtful = legEntry(12, 1, base, "2027-02-09T13:14",
                                Leg(type: Leg.train, number: "ICE 9903", booking: "T-5", from: TripSpot(name: "A"), to: TripSpot(name: "B"), end: "2027-02-09T17:52"), doubt: .compare)
        let doubting = FolderState([m], FolderState.settle([doubtful], [m], zone: zone), zone: zone)
        #expect(TripTickets.missing(result, doubting).isEmpty, "a doubtful 13:14 was read")
    }

    @Test func notBookedLineNamesTheKindOfTicket() {
        for kind in ["flight", "bus", "boat", "train"] {
            let entries = [term(1, 1, Date(milliseconds: 1_000), kind, "K-1", "rights.changes", "Fixed departure", detail: ["departs": "2027-02-09T13:14"])]
            let result = AgreementTerms.of(entries, zone: zone)
            let m = mail(1, "Ticket", base, subject: "Ticket")
            let missing = TripTickets.missing(result, FolderState([m], [], zone: zone))
            #expect(missing.count == 1)
            #expect(missing.map(TripTickets.line) == ["Your ticket names 13:14 on Tue 9 Feb, but the \(kind) could not be read"])
        }
    }

    @Test func doubtfulBookingsStayOutOfTheTripRuleFrameAndReminders() throws {
        let m = mail(1, "Ticket", base, subject: "Ticket")
        let a = legEntry(1, 1, base, "2027-02-09T13:14",
                         Leg(type: Leg.train, number: "ICE 9903", from: TripSpot(name: "Ammerfeld Hbf"), to: TripSpot(name: "Nordhafen Hbf"), end: "2027-02-09T17:52"), doubt: .compare)
        let b = legEntry(2, 1, base.addingTimeInterval(1), "2027-02-09T18:09",
                         Leg(type: Leg.train, number: "RE96", from: TripSpot(name: "Nordhafen Hbf"), to: TripSpot(name: "Tindvik"), end: "2027-02-09T20:47"), doubt: .compare)
        let settled = FolderState.settle([a, b], [m], zone: zone)
        let st = FolderState([m], settled, zone: zone)
        let day = try #require(Day("2027-02-09"))
        #expect(st.frame(TripData(), line: "", today: day) == nil, "doubtful bookings make no frame")
        let evening = try #require(Day("2027-02-08"))
        let remind = FolderRemind(st, FolderTold(), seen: nil, now: Moment(evening, 19 * 60))
        #expect(remind.all.isEmpty, "doubtful bookings make no reminder: \(remind.all.map { ($0.kind, $0.about) })")

        let store = try Store.temporary()
        let f = Folder(name: "Two doubts", at: base)
        f.stateName = Folder.State.kept.rawValue
        f.mails = [m]
        f.entries = [a, b]
        store.context.insert(f)
        try store.context.save()
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 4_000) { _, _ in "{}" } }, now: { base }, zone: zone, language: "English")
        work.trips([f])
        #expect(f.kindName.isEmpty, "two doubtful bookings do not make a trip folder")
    }

    @Test func hintedReadKeepsOnlyBookingsAtTheHintedDayAndTimeAndTheirCoverStep() async throws {
        let pair = try #require(pairs.first { s($0, "id") == "early" })
        let store = try Store.temporary()
        let folder = try await hintFolder(store: store, pair: pair)
        var hintAsks = 0
        let hinted = #"{"entries":[{"mail":"1","kind":"plan","type":"train","start":"2027-02-09T13:14","until":"2027-02-09T17:52","from":"Ammerfeld Hbf","to":"Nordhafen Hbf","number":"ICE 9903","booking":"700100200300","words":"Train to Nordhafen Hbf","quote":"Ammerfeld Hbf 09.02. ab 13:14 4 ICE 9903","not_covered":true,"not_covered_quote":"Die Fahrkarte ist für diesen Abschnitt nicht gültig."},{"mail":"1","kind":"plan","type":"train","start":"2027-02-09T18:09","until":"2027-02-09T20:47","from":"Nordhafen Hbf","to":"Tindvik","number":"RE96","booking":"700100200300","words":"Train to Tindvik","quote":"Nordhafen Hbf 09.02. ab 18:09 3 RE96 (9263)"},{"mail":"1","kind":"todo","who":"owner","words":"Bring photo ID","quote":"Ihre Fahrkarte ist nur gültig mit einem amtlichen Lichtbildausweis."}]}"#
        let outTerms = try #require(pair["outTerms"]?.encoded)
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { system, user in
                                  if system.hasPrefix("You read an agreement") { return outTerms }
                                  if system == FolderRead.entries("English") {
                                      if user.contains("Hint:") { hintAsks += 1; return hinted }
                                      return #"{"entries":[]}"#
                                  }
                                  return #"{"entries":[]}"#
                              } }, now: { self.base.addingTimeInterval(1_000) }, zone: zone, language: "English")
        try await work.read(folder.id)
        #expect(hintAsks == 1, "one more reading with the hint")
        let bookings = folder.entries.filter { $0.kind == .plan }
        #expect(bookings.count == 1, "only the booking at the hinted day and time: \(bookings.map { ($0.value, Leg.of($0)?.number ?? "") })")
        #expect(bookings.first?.value == "2027-02-09T13:14")
        let covers = folder.entries.filter { $0.kind == .step && $0.label == "cover" }
        #expect(covers.count == 1, "its cover step stays: \(covers.map(\.words))")
        let extra = folder.entries.filter { $0.kind == .plan || $0.kind == .step }
        #expect(extra.allSatisfy { $0.kind == .plan || ($0.kind == .step && $0.label == "cover") }, "no other steps or bookings are added")
    }

    @Test func aFailedHintedReadIsTriedAgainOnALaterRead() async throws {
        let pair = try #require(pairs.first { s($0, "id") == "early" })
        let store = try Store.temporary()
        let folder = try await hintFolder(store: store, pair: pair)
        let hinted = #"{"entries":[{"mail":"1","kind":"plan","type":"train","start":"2027-02-09T13:14","until":"2027-02-09T17:52","from":"Ammerfeld Hbf","to":"Nordhafen Hbf","number":"ICE 9903","booking":"700100200300","words":"Train to Nordhafen Hbf","quote":"Ammerfeld Hbf 09.02. ab 13:14 4 ICE 9903"}]}"#
        var tries = 0
        let outTerms = try #require(pair["outTerms"]?.encoded)
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { system, user in
                                  if system.hasPrefix("You read an agreement") { return outTerms }
                                  if system == FolderRead.entries("English") {
                                      if user.contains("Hint:") {
                                          tries += 1
                                          if tries == 1 { throw NSError(domain: "test", code: 1) }
                                          return hinted
                                      }
                                      return #"{"entries":[]}"#
                                  }
                                  return #"{"entries":[]}"#
                              } }, now: { self.base.addingTimeInterval(1_000) }, zone: zone, language: "English")
        try await work.read(folder.id)
        #expect(tries == 1)
        #expect(folder.mails.first?.hintAt.timeIntervalSince1970 ?? 0 <= 0, "a failed hinted read leaves hintAt unset")
        try await work.read(folder.id)
        #expect(tries == 2, "a later read tries the hint again")
        #expect(folder.entries.filter { $0.kind == .plan }.count == 1, "the retried read keeps the booking")
        #expect(folder.entries.first { $0.kind == .plan }?.value == "2027-02-09T13:14")
        #expect((folder.mails.first?.hintAt.timeIntervalSince1970 ?? 0) > 0, "a finished hinted read is marked")
    }

    func hintFolder(store: Store, pair: JSON) async throws -> Folder {
        let folder = Folder(name: "Trip", at: base)
        folder.stateName = Folder.State.kept.rawValue; folder.kindName = Folder.tripKind; folder.said = Folder.none; folder.checked = base; folder.code = 1
        store.context.insert(folder)
        var p = FolderPapers.added(.shared, "way-out.pdf", nil, now: base, text: s(pair, "outText") + "\nTaxi at 09:00.")
        p.id = folder.numbered(); p.read = true; p.readAt = base; p.filed = base
        folder.mails = [p]
        try store.context.save()
        return folder
    }

    @Test func aBookingAndAnOtherAppointmentForOnePickupCountOnceInNext() throws {
        let mails = [mail(1, "Pick up at Kestrel Cars, 4 Harbour Road at 10:00.", base), mail(2, "Pick up at Kestrel Cars at 10:00.", base.addingTimeInterval(1))]
        let car = legEntry(1, 1, base, "2027-01-02T10:00",
                           Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-1", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road"), end: "2027-01-02T18:00"))
        var other = FolderEntry(kind: .plan, words: "Pick up the car", value: "2027-01-02T10:00", quote: "Pick up at Kestrel Cars at 10:00.", mail: 2, at: base.addingTimeInterval(1))
        other.id = 2; other.plan = Leg(type: Leg.other, name: "Kestrel Cars").text
        let st = state(mails, [car, other])
        let trip = try #require(FolderTrip.of(st, zone, least: 1))
        let next = trip.next(try #require(When.date("2027-01-02T08:00:00+01:00")))
        #expect(next.filter { $0.words.contains("Pick up") }.count == 1, "one pickup is one line in Next: \(next.map(\.words))")
        #expect(next.contains { $0.words.contains("Pick up") })
    }

    @Test func twoOrderNumbersStayTwoTicketsAndACoveringTicketClearsTheUncoveredLine() throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let out = paper(1, s(pair, "outText"), base)
        let back = paper(2, s(pair, "backText"), base)
        let outRead = try #require(pair["outRead"]?.encoded)
        let backRead = try #require(pair["backRead"]?.encoded).replacingOccurrences(of: "700100200400", with: "700100200499")
        let outTerms = try #require(pair["outTerms"]?.encoded)
        let backTerms = try #require(pair["backTerms"]?.encoded).replacingOccurrences(of: "700100200400", with: "700100200499")
        let mails = [out, back]
        let raw = plans(out, outRead) + plans(back, backRead) + terms(out, outTerms) + terms(back, backTerms)
        let settled = FolderState.settle(numbered(raw), mails, zone: zone)
        let initial = FolderState(mails, settled, zone: zone)
        #expect(initial.plans.filter { Leg.of($0)?.moves == true }.count == 4, "four trains under two order numbers")
        let agreements = AgreementTerms.of(settled, zone: zone).agreements.filter { $0.kind == "train" }
        #expect(agreements.count == 2, "two tickets under two order numbers: \(agreements.map(\.key))")
        #expect(agreements.map(\.name).sorted() == ["Way back, Sat 27 Feb", "Way out, Mon 22 Feb"])
        let cover = legEntry(900, 9, base.addingTimeInterval(10_000), "2027-02-22T18:09",
                             Leg(type: Leg.train, number: "RE96", booking: "OTHER-9002", from: TripSpot(name: "Nordhafen Hbf", gate: "3"), to: TripSpot(name: "Tindvik"), end: "2027-02-22T20:47"))
        let coverMail = mail(9, "Another ticket", base.addingTimeInterval(10_000), subject: "Another ticket")
        let after = state(mails + [coverMail], raw + [cover])
        let trip = try #require(FolderTrip.of(after, zone, least: 1))
        let next = trip.next(try #require(When.date("2027-02-22T17:55:00+01:00"))).map(\.words)
        #expect(!next.contains { $0.contains("does not cover the 18:09") }, "the covering ticket clears the old ticket's line: \(next)")
        let oldLines = trip.stops.map(\.coverLine).filter { $0.contains("18:09") } + trip.days.flatMap(\.rows).map(\.stop.coverLine).filter { $0.contains("18:09") }
        #expect(oldLines.isEmpty, "no old 18:09 uncovered line stands on stops or days: \(oldLines)")
    }

    func pdfURL(_ name: String) throws -> URL {
        let b = Bundle(for: TripFaultsHere.self)
        for sub in [nil, "papers"] {
            if let u = b.url(forResource: name, withExtension: "pdf", subdirectory: sub) { return u }
        }
        return try #require(b.url(forResource: "\(name).pdf", withExtension: nil))
    }

    @Test func allFourInventedPdfsReadThroughFolderWorkGiveTheirTrainsAndCards() async throws {
        for (pairId, outName, backName) in [("early", "way-out", "way-back"), ("late", "way-out-late", "way-back-late")] {
            let pair = try #require(pairs.first { s($0, "id") == pairId })
            let outURL = try pdfURL(outName), backURL = try pdfURL(backName)
            let outText = await FolderFiles.words(outURL, PaperFile(name: "\(outName).pdf", kind: PaperFile.pdf, size: 0)).text
            let backText = await FolderFiles.words(backURL, PaperFile(name: "\(backName).pdf", kind: PaperFile.pdf, size: 0)).text
            #expect(outText.contains("Ammerfeld Hbf") && outText.contains("13:14") && outText.contains("ICE 9903"), "\(outName) opened with its table columns: \(outText.prefix(120))")
            #expect(backText.contains("Tindvik") && backText.contains("11:03") && backText.contains("ICE 9598"), "\(backName) opened with its table columns")
            let store = try Store.temporary()
            let folder = Folder(name: "Trip \(pairId)", at: base)
            folder.stateName = Folder.State.kept.rawValue; folder.kindName = Folder.tripKind; folder.said = Folder.none; folder.checked = base; folder.code = 1
            store.context.insert(folder)
            var out = FolderPapers.added(.shared, "\(outName).pdf", nil, now: base, text: outText)
            out.id = folder.numbered()
            var back = FolderPapers.added(.shared, "\(backName).pdf", nil, now: base.addingTimeInterval(1), text: backText)
            back.id = folder.numbered()
            folder.mails = [out, back]
            try store.context.save()
            let outRead = try #require(pair["outRead"]?.encoded), backRead = try #require(pair["backRead"]?.encoded)
            let outTerms = try #require(pair["outTerms"]?.encoded), backTerms = try #require(pair["backTerms"]?.encoded)
            let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                                  model: { FolderModel(room: 8_000) { system, user in
                                      let backPaper = user.contains("Rückfahrt")
                                      if system.hasPrefix("You read an agreement") { return backPaper ? backTerms : outTerms }
                                      if system == FolderRead.entries("English") { return backPaper ? backRead : outRead }
                                      return #"{"entries":[]}"#
                                  } }, now: { self.base.addingTimeInterval(2_000) }, zone: zone, language: "English")
            try await work.read(folder.id)
            let st = FolderState(folder.mails, folder.entries, zone: zone)
            #expect(st.plans.filter { Leg.of($0)?.moves == true }.count == 4, "\(pairId): four trains from the four PDFs: \(folder.entries.filter { $0.kind == .plan }.map { ($0.value, $0.doubt?.rawValue ?? "") })")
            let agreements = AgreementTerms.of(folder.entries, mails: folder.mails, zone: zone).agreements.filter { $0.kind == "train" }
            #expect(agreements.count == 2, "\(pairId): two ticket card agreements: \(agreements.map(\.key))")
            let today = try #require(Day("2026-12-22"))
            let titles = agreements.map { TermsView.card($0, kind: $0.kind, today: today).title }.sorted()
            #expect(titles == list(pair, "cards").map { s($0, "title") }.sorted(), "\(pairId): cards named from the papers")
            #expect(st.openSteps.filter { $0.label == "cover" }.count >= 1, "\(pairId): uncovered trains have open steps")
            let uncovered = try #require(st.plans.first { Leg.of($0)?.notCovered == true && Leg.of($0)?.number == "RE96" })
            let leg = try #require(Leg.of(uncovered))
            var cover = legEntry(950, 9, base.addingTimeInterval(20_000), uncovered.value, Leg(type: Leg.train, number: "RE96", booking: "COVER-1", from: leg.from, to: leg.to, end: leg.end))
            cover.mail = 9
            let coverMail = mail(9, "Cover", base.addingTimeInterval(20_000), subject: "Cover")
            let mailsAfter = folder.mails + [coverMail]
            let entriesAfter = folder.entries.map { e -> FolderEntry in var x = e; x.replaced = nil; return x } + [cover]
            let after = FolderState(mailsAfter, FolderState.settle(entriesAfter, mailsAfter, zone: zone), zone: zone)
            let start = try #require(Moment(uncovered.value))
            let moment = start.date(zone).addingTimeInterval(-1_800)
            let tripAfter = try #require(FolderTrip.of(after, zone, least: 1))
            let next = tripAfter.next(moment).map(\.words)
            #expect(!next.contains { $0.contains("does not cover") }, "\(pairId): the cover ticket clears the PDF ticket's uncovered line: \(next)")
            let oldLines = tripAfter.stops.map(\.coverLine).filter { $0.contains("18:09") } + tripAfter.days.flatMap(\.rows).map(\.stop.coverLine).filter { $0.contains("18:09") }
            #expect(oldLines.isEmpty, "\(pairId): no old PDF uncovered line stands on stops or days: \(oldLines)")
        }
    }

    @Test func aRestoredMailKeepsItsHintAtAndAnOldMailWithoutItStillLoads() throws {
        let f = Folder(name: "Trip", at: base)
        f.stateName = Folder.State.kept.rawValue
        var m = FolderMail()
        m.id = 1; m.box = 1; m.uid = 1; m.sender = "rail@example"; m.subject = "Ticket"; m.at = base; m.text = "A ticket"; m.place = .inside; m.read = true
        let hint = Date(milliseconds: 1_700_000_123_000)
        m.hintAt = hint
        f.mails = [m]
        let (copy, _, _) = FolderCopy.of([f], [:])
        let back = try JSONDecoder().decode(FolderCopy.self, from: JSONEncoder().encode(copy)).all([:])
        #expect(back.first?.mails.first?.hintAt == hint, "the backup carries when the hinted read was asked")

        var old = m
        old.hintAt = .distantPast
        let data = try JSONEncoder().encode(old)
        var object = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        object.removeValue(forKey: "hintTime")
        let loaded = try JSONDecoder().decode(FolderMail.self, from: try JSONSerialization.data(withJSONObject: object))
        #expect(loaded.id == 1 && loaded.text == "A ticket")
        #expect(loaded.hintAt.timeIntervalSince1970 <= 0, "an old mail stored without hintTime loads")
    }

    @Test func aReplacementWithSeveralMatchingJourneysStaysItsOwnCard() {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "T-10", "dates_term", "9 Feb", detail: ["start": "2027-02-09", "end": "2027-02-10T10:00", "journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(2, 1, Date(milliseconds: 1_100), "train", "T-10", "plan_tier", "Sparpreis", detail: ["journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(3, 2, Date(milliseconds: 2_000), "train", "T-10", "dates_term", "20 Feb", detail: ["start": "2027-02-20", "end": "2027-02-21T10:00", "journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(4, 2, Date(milliseconds: 2_100), "train", "T-10", "plan_tier", "Sparpreis", detail: ["journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(5, 3, Date(milliseconds: 3_000), "train", "T-10", "dates_term", "1 Mar", effect: TermFact.replaces, detail: ["start": "2027-03-01", "end": "2027-03-02T10:00", "journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(6, 3, Date(milliseconds: 3_100), "train", "T-10", "plan_tier", "Flex", effect: TermFact.replaces, detail: ["journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
        ]
        let trains = AgreementTerms.of(entries, zone: zone).agreements.filter { $0.kind == "train" }
        #expect(trains.count == 3, "a replacement that matches several cards joins none: \(trains.map(\.key))")
    }

    @Test func aReplacementTakesItsNewDayAndValidityAndALaterPaperJoinsIt() {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "T-11", "dates_term", "9 Feb", detail: ["start": "2027-02-09", "end": "2027-02-10T10:00", "direction": "out"]),
            term(2, 1, Date(milliseconds: 1_100), "train", "T-11", "plan_tier", "Sparpreis", detail: ["direction": "out"]),
            term(3, 2, Date(milliseconds: 2_000), "train", "T-11", "dates_term", "1 Mar", effect: TermFact.replaces, detail: ["start": "2027-03-01", "end": "2027-03-02T10:00"]),
            term(4, 2, Date(milliseconds: 2_100), "train", "T-11", "plan_tier", "Flex", effect: TermFact.replaces),
            term(5, 3, Date(milliseconds: 3_000), "train", "T-11", "dates_term", "1 Mar", detail: ["start": "2027-03-01", "end": "2027-03-02T10:00"]),
            term(6, 3, Date(milliseconds: 3_100), "train", "T-11", "allowance.bag_cabin", "1 bag"),
        ]
        let trains = AgreementTerms.of(entries, zone: zone).agreements.filter { $0.kind == "train" }
        #expect(trains.count == 1, "a later paper for the new day joins the replaced card: \(trains.map(\.key))")
        let card = trains[0]
        #expect(card.name == "Way out, Mon 1 Mar")
        let valid = card.effective.first { $0.fact.topic == "dates_term" }
        #expect(valid?.fact.detail["start"] == "2027-03-01" && valid?.fact.detail["end"] == "2027-03-02T10:00")
        #expect(card.effective.contains { $0.fact.topic == "allowance.bag_cabin" }, "the later paper's fact is on the card")
    }

    @Test func aStartAloneAgreesWithAStartAndEnd() {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "J-1", "dates_term", "9 Feb", detail: ["start": "2027-02-09", "end": "2027-02-10T10:00", "journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(2, 1, Date(milliseconds: 1_100), "train", "J-1", "plan_tier", "Sparpreis"),
            term(3, 2, Date(milliseconds: 2_000), "train", "J-1", "dates_term", "9 Feb", detail: ["start": "2027-02-09", "journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(4, 2, Date(milliseconds: 2_100), "train", "J-1", "allowance.bag_cabin", "1 bag"),
        ]
        let trains = AgreementTerms.of(entries, zone: zone).agreements.filter { $0.kind == "train" }
        #expect(trains.count == 1, "a start alone agrees with start and end: \(trains.map(\.key))")
    }

    @Test func summariesAreNotComparedWhenNoDetailDatesAreGiven() {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "J-2", "dates_term", "Valid 9 Feb", detail: ["journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(2, 1, Date(milliseconds: 1_100), "train", "J-2", "plan_tier", "Sparpreis"),
            term(3, 2, Date(milliseconds: 2_000), "train", "J-2", "dates_term", "9 Feb 2027", detail: ["journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(4, 2, Date(milliseconds: 2_100), "train", "J-2", "allowance.bag_cabin", "1 bag"),
        ]
        let trains = AgreementTerms.of(entries, zone: zone).agreements.filter { $0.kind == "train" }
        #expect(trains.count == 1, "summary wording does not split one journey: \(trains.map(\.key))")
    }

    @Test func aJourneyGivenAsTextMatchesTheSameJourneyAsLegs() {
        let entries = [
            term(1, 1, Date(milliseconds: 1_000), "train", "J-3", "dates_term", "9 Feb", detail: ["start": "2027-02-09", "end": "2027-02-10T10:00", "journey": "Ammerfeld Hbf to Nordhafen Hbf"]),
            term(2, 1, Date(milliseconds: 1_100), "train", "J-3", "plan_tier", "Sparpreis"),
            legEntry(3, 2, Date(milliseconds: 2_000), "2027-02-09T13:14",
                     Leg(type: Leg.train, number: "ICE 9903", booking: "J-3", from: TripSpot(name: "Ammerfeld Hbf"), to: TripSpot(name: "Nordhafen Hbf"), end: "2027-02-09T17:52")),
            term(4, 2, Date(milliseconds: 2_100), "train", "J-3", "dates_term", "9 Feb", detail: ["start": "2027-02-09", "end": "2027-02-10T10:00"]),
            term(5, 2, Date(milliseconds: 2_200), "train", "J-3", "allowance.bag_cabin", "1 bag"),
        ]
        let trains = AgreementTerms.of(entries, zone: zone).agreements.filter { $0.kind == "train" }
        #expect(trains.count == 1, "a journey as text matches the same journey as legs: \(trains.map(\.key))")
    }

    @Test func sharedJourneyAndValidityCasesKeepTicketCardsRight() {
        func perms(_ xs: [Int]) -> [[Int]] {
            if xs.count <= 1 { return [xs] }
            return xs.flatMap { x in perms(xs.filter { $0 != x }).map { [x] + $0 } }
        }
        for c in list(doc, "joins") {
            let raw = list(c, "entries")
            var sources: [Int] = []
            for e in raw { let src = e["source"]?.count ?? 0; if !sources.contains(src) { sources.append(src) } }
            let minAt = Dictionary(uniqueKeysWithValues: sources.map { src in
                (src, raw.filter { ($0["source"]?.count ?? 0) == src }.compactMap { $0["at"]?.count }.min() ?? 0)
            })
            let slots = minAt.values.sorted()
            let hasReplaces = raw.contains { s($0, "effect") == TermFact.replaces }
            let fixed: [(order: [Int], cards: Int, cancelledKeys: [String]?)]? = c["orders"]?.items?.map { o in
                ((o["papers"]?.items ?? []).compactMap { $0.count }, o["cards"]?.count ?? -1,
                 o["cancelledKeys"]?.items?.compactMap { $0.text })
            }
            let runs: [(order: [Int], cards: Int, cancelledKeys: [String]?)] = fixed ?? (sources.count <= 3 && !hasReplaces
                ? perms(sources).map { ($0, c["cards"]?.count ?? -1, nil) }
                : [(sources, c["cards"]?.count ?? -1, nil)])
            for run in runs {
                let order = run.order
                var slotFor: [Int: Int] = [:]
                for (slot, src) in order.enumerated() { slotFor[src] = slots[slot] }
                let entries = raw.map { e -> FolderEntry in
                    let id = e["id"]?.count ?? 0, source = e["source"]?.count ?? 0
                    let oldAt = e["at"]?.count ?? 0
                    let at = Date(milliseconds: (slotFor[source] ?? 0) + (oldAt - (minAt[source] ?? 0)))
                    if s(e, "kind") == "plan" {
                        let type = s(e, "type")
                        return legEntry(id, source, at, s(e, "start"),
                                        Leg(type: type.isEmpty ? Leg.train : type, number: s(e, "number"), booking: s(e, "booking"),
                                            from: TripSpot(name: s(e, "from")), to: TripSpot(name: s(e, "to")), end: s(e, "end"),
                                            cancelled: e["cancelled"]?.flag ?? false))
                    }
                    var detail: [String: String] = [:]
                    for f in e["detail"]?.fields ?? [] { if let v = f.value.word { detail[f.key] = v } }
                    let effect = s(e, "effect")
                    let fix = s(e, "fix") == "gone" ? FolderEntry.Fix.gone : nil
                    return term(id, source, at, s(e, "kind"), s(e, "agreement"), s(e, "topic"), s(e, "summary"),
                                effect: effect.isEmpty ? TermFact.base : effect, detail: detail, fix: fix,
                                scope: s(e, "scope").isEmpty ? TermFact.agreement : s(e, "scope"), leg: s(e, "leg"))
                }
                let kinds = Set(c["kinds"]?.items?.compactMap { $0.text } ?? ["train"])
                let cards = AgreementTerms.of(entries, zone: zone).agreements.filter { kinds.contains($0.kind) }
                let want = run.cards
                let label = runs.count > 1 ? "\(s(c, "id")) [\(order.map { String($0) }.joined())]" : s(c, "id")
                #expect(cards.count == want, "\(label): \(s(c, "why")): expected \(want) cards, got \(cards.count) \(cards.map(\.key))")
                if let wantCancelled = c["cancelled"]?.count {
                    let cancelled = cards.filter(\.cancelled).count
                    #expect(cancelled == wantCancelled, "\(label): \(s(c, "why")): expected \(wantCancelled) cancelled, got \(cancelled)")
                }
                if let wantKeys = c["cancelledKeys"]?.items?.compactMap({ $0.text }) {
                    let got = cards.filter(\.cancelled).map(\.key)
                    #expect(got == wantKeys, "\(label): \(s(c, "why")): expected cancelled \(wantKeys), got \(got)")
                }
                if let wantKeys = run.cancelledKeys {
                    let got = cards.filter(\.cancelled).map(\.key)
                    #expect(got == wantKeys, "\(label): \(s(c, "why")): expected cancelled \(wantKeys), got \(got)")
                }
            }
        }
    }

    @Test func aSameOrderMailDoesNotClearTheUncoveredStepOrLine() throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let out = paper(1, s(pair, "outText"), base)
        let raw = plans(out, try #require(pair["outRead"]?.encoded)) + terms(out, try #require(pair["outTerms"]?.encoded))
        let sameMail = mail(2, "RE96 leaves at 18:09.", base.addingTimeInterval(5), subject: "Your trip tomorrow")
        let same = legEntry(50, 2, base.addingTimeInterval(5), "2027-02-22T18:09",
                            Leg(type: Leg.train, number: "RE96", booking: "700100200400", from: TripSpot(name: "Nordhafen Hbf", gate: "3"), to: TripSpot(name: "Tindvik"), end: "2027-02-22T20:47"))
        let after = state([out, sameMail], raw + [same])
        #expect(after.openSteps.contains { $0.words.contains("18:09") }, "a same-order mail keeps the uncovered step: \(after.openSteps.map(\.words))")
        let trip = try #require(FolderTrip.of(after, zone, least: 1))
        #expect(trip.stops.contains { $0.coverLine.contains("18:09") }, "a same-order mail keeps the uncovered line")
    }

    @Test func aTicketAddedBeforeTheUncoveredLegStillCoversIt() throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let out = paper(1, s(pair, "outText"), base)
        let raw = plans(out, try #require(pair["outRead"]?.encoded)) + terms(out, try #require(pair["outTerms"]?.encoded))
        let coverMail = mail(9, "RE96 ticket", base.addingTimeInterval(-10_000), subject: "RE96 ticket")
        let cover = legEntry(900, 9, base.addingTimeInterval(-10_000), "2027-02-22T18:09",
                             Leg(type: Leg.train, number: "RE96", from: TripSpot(name: "Nordhafen Hbf", gate: "3"), to: TripSpot(name: "Tindvik"), end: "2027-02-22T20:47"))
        let after = state([coverMail, out], raw + [cover])
        #expect(!after.openSteps.contains { $0.words.contains("18:09") }, "a ticket added before covers the open step: \(after.openSteps.map(\.words))")
        let trip = try #require(FolderTrip.of(after, zone, least: 1))
        #expect(!trip.stops.contains { $0.coverLine.contains("18:09") }, "a ticket added before clears the uncovered line")
    }

    @Test func aCancelledTicketCoversNothing() throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let out = paper(1, s(pair, "outText"), base)
        let raw = plans(out, try #require(pair["outRead"]?.encoded)) + terms(out, try #require(pair["outTerms"]?.encoded))
        let coverMail = mail(9, "Cancelled ticket", base.addingTimeInterval(10_000), subject: "Cancelled ticket")
        let cover = legEntry(900, 9, base.addingTimeInterval(10_000), "2027-02-22T18:09",
                             Leg(type: Leg.train, number: "RE96", booking: "OTHER-9001", from: TripSpot(name: "Nordhafen Hbf", gate: "3"), to: TripSpot(name: "Tindvik"), end: "2027-02-22T20:47", cancelled: true))
        let after = state([out, coverMail], raw + [cover])
        #expect(after.openSteps.contains { $0.words.contains("18:09") }, "a cancelled ticket does not close the uncovered step: \(after.openSteps.map(\.words))")
        let trip = try #require(FolderTrip.of(after, zone, least: 1))
        #expect(trip.stops.contains { $0.coverLine.contains("18:09") }, "a cancelled ticket does not clear the uncovered line")
    }

    @Test func aDoubtfulTrainWithoutATimeIsReadAndKeptByTheHint() {
        let terms = [term(1, 1, Date(milliseconds: 1_000), "train", "T-20", "rights.changes", "Fixed departure", detail: ["departs": "2027-02-09T13:14"])]
        let result = AgreementTerms.of(terms, zone: zone)
        let m = mail(1, "Ticket", base, subject: "Ticket")
        let doubtful = legEntry(2, 1, base, "2027-02-09",
                                Leg(type: Leg.train, number: "ICE 9903", booking: "T-20", from: TripSpot(name: "A"), to: TripSpot(name: "B"), end: "2027-02-09T17:52"), doubt: .compare)
        let st = state([m], [doubtful])
        #expect(TripTickets.missing(result, st).isEmpty, "a doubtful day-only booking counts as read: \(TripTickets.missing(result, st).map { $0.day.iso })")
        let hint = TripTickets.Missing(day: Day("2027-02-09")!, time: (13, 14), sourceId: 1, kind: "train")
        #expect(TripTickets.onlyHint([doubtful], [hint]).count == 1, "the hinted read keeps a day-only doubtful booking")
    }

    @Test func aRemovedTrainIsNotReportedAsCouldNotBeRead() {
        let terms = [term(1, 1, Date(milliseconds: 1_000), "train", "T-21", "rights.changes", "Fixed departure", detail: ["departs": "2027-02-09T13:14"])]
        let result = AgreementTerms.of(terms, zone: zone)
        let m = mail(1, "Ticket", base, subject: "Ticket")
        var removed = legEntry(2, 1, base, "2027-02-09T13:14",
                               Leg(type: Leg.train, number: "ICE 9903", booking: "T-21", from: TripSpot(name: "A"), to: TripSpot(name: "B"), end: "2027-02-09T17:52"))
        removed.fix = .gone; removed.fixed = base.addingTimeInterval(1)
        let st = state([m], [removed])
        #expect(TripTickets.missing(result, st).isEmpty, "a train the person took out is not missing: \(TripTickets.missing(result, st).map { $0.day.iso })")
    }

    @Test func aColumnTableTimeWithoutARoleStaysDoubtful() throws {
        let text = "Harrowmere Hbf\nBerlin Hbf\n17.12.\n18.12.\n23:17\n00:31\n14\n5\nICE 592"
        var m = FolderMail()
        m.id = 1; m.box = 0; m.uid = 0; m.sender = ""; m.subject = "Rail reservation.pdf"; m.at = base; m.text = text; m.place = .inside; m.read = true; m.readAt = base; m.paper = .shared; m.byPerson = true; m.filed = base
        let raw = #"{"entries":[{"mail":"1","kind":"plan","type":"train","start":"2026-12-18T00:31","until":"2026-12-18T00:31","from":"Harrowmere Hbf","to":"Berlin Hbf","number":"ICE 592","words":"Train to Berlin Hbf","quote":"Harrowmere Hbf\nBerlin Hbf\n17.12.\n18.12.\n23:17\n00:31\n14\n5\nICE 592"}]}"#
        let parsed = try #require(FolderRead.parsed(raw, [.init(mail: m, text: m.text)], zone: zone))
        let e = try #require(parsed.first)
        #expect(e.doubt == .compare, "a column time with no role beside it stays doubtful")
    }

    @Test func aHintedReadWhoseAnswerCannotBeParsedIsNotAskedAgain() async throws {
        let pair = try #require(pairs.first { s($0, "id") == "early" })
        let store = try Store.temporary(), folder = try await hintFolder(store: store, pair: pair)
        var hinted = 0
        let outTerms = try #require(pair["outTerms"]?.encoded)
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { system, user in
                                  if system.hasPrefix("You read an agreement") { return outTerms }
                                  if system == FolderRead.entries("English") {
                                      if user.contains("Hint:") { hinted += 1; return "not json" }
                                      return #"{"entries":[]}"#
                                  }
                                  return #"{"entries":[]}"#
                              } }, now: { self.base.addingTimeInterval(1_000) }, zone: zone, language: "English")
        try await work.read(folder.id)
        #expect(hinted == 2, "the ladder asks twice at most")
        #expect(folder.mails.first?.hintAt.timeIntervalSince1970 ?? 0 > 0, "the paper is marked after an unparseable answer")
        try await work.read(folder.id)
        #expect(hinted == 2, "a later read does not ask again")
    }

    @MainActor final class RecordingWeb: RentalBranch.Web {
        var asked: [String] = []
        func search(_ q: String) async -> [RentalBranch.Hit] { asked.append(q); return [] }
        func page(_ url: String) async -> String? { nil }
        func ask(_ system: String, _ user: String) async -> String? { nil }
        func country(_ town: String) async -> String? { nil }
        func listings(_ q: String) async -> [RentalBranch.Listing] { [] }
        func coords(_ address: String) async -> (lat: Double, lon: Double)? { nil }
    }

    @Test func theDeskOfARentalToldInPartsIsLookedUpOnce() async throws {
        let store = try Store.temporary(), f = Folder(name: "Car trip", at: base)
        f.state = .kept; f.kindName = Folder.tripKind
        store.context.insert(f); store.number(f)
        let later = base.addingTimeInterval(1)
        f.mails = [mail(1, "Your rental.", base, subject: "Rental"), mail(2, "Your rental.", later, subject: "Rental")]
        // The reading of the newer part took the town for the company, so its plan is not shown as it is stored.
        f.entries = [legEntry(1, 1, base, "2027-03-18T10:00", Leg(type: Leg.car, name: "Kestrel Cars", from: TripSpot(name: "Brightwater"), end: "2027-03-20T10:00")),
                     legEntry(2, 2, later, "2027-03-18", Leg(type: Leg.car, name: "Brightwater", booking: "KC-88214", from: TripSpot(name: "Brightwater")))]
        try store.context.save()
        let web = RecordingWeb()
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { base }, zone: zone, language: "English")
        await work.branches(f.id, web); await work.branches(f.id, web)
        #expect(web.asked.count == 1)
    }

    @Test func doubtfulBookingsStayOutOfBranchLookupAndCalendarExport() async throws {
        let store = try Store.temporary()
        let f = Folder(name: "Doubtful car trip", at: base)
        f.state = .kept; f.kindName = Folder.tripKind
        store.context.insert(f); store.number(f)
        var m = mail(1, "Pick up at Kestrel Cars, Brightwater.", base, subject: "Rental")
        m.id = f.numbered(); f.mails = [m]
        var car = legEntry(1, m.id, base, "2027-03-18T10:00",
                           Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-1", from: TripSpot(name: "Brightwater"), end: "2027-03-20T10:00"), doubt: .compare)
        car.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-1", from: TripSpot(name: "Brightwater"), end: "2027-03-20T10:00").text
        f.entries = [car]
        try store.context.save()
        let web = RecordingWeb()
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { base }, zone: zone, language: "English")
        await work.branches(f.id, web)
        #expect(web.asked.isEmpty, "a doubtful rental is not looked up: \(web.asked)")

        let sure = legEntry(2, m.id, base, "2027-03-18T09:00",
                            Leg(type: Leg.train, number: "ICE 100", booking: "B-1", from: TripSpot(name: "A"), to: TripSpot(name: "B"), end: "2027-03-18T12:00"))
        let doubtful = legEntry(3, m.id, base.addingTimeInterval(1), "2027-03-18T13:00",
                                Leg(type: Leg.train, number: "RE97", booking: "B-2", from: TripSpot(name: "B"), to: TripSpot(name: "C"), end: "2027-03-18T15:00"), doubt: .compare)
        let stops = [Stop(entry: sure, leg: Leg.of(sure)!, start: sure.value), Stop(entry: doubtful, leg: Leg.of(doubtful)!, start: doubtful.value)]
        let events = (TripEvents.call(stops)["events"]?.items ?? []).compactMap { $0["title"]?.text }
        #expect(events.count == 1 && !events.contains { $0.contains("RE97") }, "a doubtful booking is not in the calendar export: \(events)")
    }

    @Test func confirmingADoubtfulUncoveredTrainAddsItsOpenStep() async throws {
        let store = try Store.temporary()
        let f = Folder(name: "Doubtful uncovered", at: base)
        f.state = .kept; f.said = Folder.none
        store.context.insert(f); store.number(f)
        let m = mail(1, "Ticket", base, subject: "Ticket")
        f.mails = [m]
        let quote = "Die Fahrkarte ist für diesen Abschnitt nicht gültig."
        let leg = Leg(type: Leg.train, number: "RE96", booking: "T-30", from: TripSpot(name: "Nordhafen Hbf", gate: "3"), to: TripSpot(name: "Tindvik"), end: "2027-02-09T20:47", notCovered: true, coverQuote: quote)
        let e = legEntry(f.numbered(), m.id, base, "2027-02-09T18:09", leg, doubt: .compare)
        f.entries = [e]
        try store.context.save()
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { base.addingTimeInterval(1_000) }, zone: zone, language: "English")
        let kept = await work.confirm(f, e.id)
        let st = FolderState(f.mails, f.entries, zone: zone)
        #expect(st.openSteps.contains { $0.words.contains("18:09") && $0.words.contains("Tindvik") }, "confirming the doubtful uncovered train adds its open step: \(st.openSteps.map(\.words))")
        work.undoWas(f, kept)
        #expect(f.entries.map(\.kind) == [.plan], "Undo takes the step back as well")
        #expect(f.entries.allSatisfy { !$0.confirmed })
    }

    private func pairModel(_ pair: JSON, order: String = "700100200400") throws -> (String, String) -> String {
        let outRead = try #require(pair["outRead"]?.encoded), outTerms = try #require(pair["outTerms"]?.encoded)
        let backRead = try #require(pair["backRead"]?.encoded).replacingOccurrences(of: "700100200400", with: order)
        let backTerms = try #require(pair["backTerms"]?.encoded).replacingOccurrences(of: "700100200400", with: order)
        return { system, user in
            let isBack = user.contains("Rückfahrt")
            if system.hasPrefix("You read an agreement") { return isBack ? backTerms : outTerms }
            if system == FolderRead.entries("English") { return isBack ? backRead : outRead }
            return #"{"entries":[]}"#
        }
    }

    private func readFolder(_ store: Store, _ name: String) throws -> Folder {
        let f = Folder(name: name, at: base)
        f.state = .kept; f.kindName = Folder.tripKind; f.said = Folder.none; f.checked = base; f.code = 1
        store.context.insert(f)
        return f
    }

    @Test func twoOrderNumbersReadThroughFolderWorkGiveTwoCards() async throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let store = try Store.temporary(), folder = try readFolder(store, "Trip two orders")
        var out = FolderPapers.added(.shared, "way-out-late.pdf", nil, now: base, text: s(pair, "outText"))
        out.id = folder.numbered()
        var back = FolderPapers.added(.shared, "way-back-late.pdf", nil, now: base.addingTimeInterval(1), text: s(pair, "backText"))
        back.id = folder.numbered()
        folder.mails = [out, back]
        try store.context.save()
        let answer = try pairModel(pair, order: "700100200499")
        let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                              model: { FolderModel(room: 8_000) { system, user in answer(system, user) } }, now: { self.base.addingTimeInterval(2_000) }, zone: zone, language: "English")
        try await work.read(folder.id)
        let st = FolderState(folder.mails, folder.entries, zone: zone)
        #expect(st.plans.filter { Leg.of($0)?.moves == true }.count == 4, "four trains under two order numbers read through FolderWork: \(st.plans.compactMap { Leg.of($0)?.number })")
        let agreements = AgreementTerms.of(folder.entries, mails: folder.mails, zone: zone).agreements.filter { $0.kind == "train" }
        #expect(agreements.count == 2, "two tickets under two order numbers: \(agreements.map(\.key))")
        #expect(agreements.map(\.name).sorted() == ["Way back, Sat 27 Feb", "Way out, Mon 22 Feb"])
        let trip = try #require(FolderTrip.of(st, zone, least: 1))
        let next = trip.next(try #require(When.date("2027-02-22T17:55:00+01:00"))).map(\.words)
        #expect(next.contains { $0.contains("18:09. This ticket does not cover") }, "the uncovered line has a full stop before the sentence: \(next)")
    }

    @Test func oneTicketReadThenTheOtherAddedAndReadInBothOrders() async throws {
        let pair = try #require(pairs.first { s($0, "id") == "late" })
        let answer = try pairModel(pair)
        for outFirst in [true, false] {
            let store = try Store.temporary(), folder = try readFolder(store, "Trip order")
            var out = FolderPapers.added(.shared, "way-out-late.pdf", nil, now: base, text: s(pair, "outText"))
            out.id = folder.numbered()
            var back = FolderPapers.added(.shared, "way-back-late.pdf", nil, now: base.addingTimeInterval(1), text: s(pair, "backText"))
            back.id = folder.numbered()
            folder.mails = [outFirst ? out : back]
            try store.context.save()
            let work = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                                  model: { FolderModel(room: 8_000) { system, user in answer(system, user) } }, now: { self.base.addingTimeInterval(2_000) }, zone: zone, language: "English")
            try await work.read(folder.id)
            folder.mails = folder.mails + [outFirst ? back : out]
            try store.context.save()
            try await work.read(folder.id)
            let st = FolderState(folder.mails, folder.entries, zone: zone)
            #expect(st.plans.filter { Leg.of($0)?.moves == true }.count == 4, "outFirst=\(outFirst): four trains: \(st.plans.compactMap { Leg.of($0)?.number })")
            let agreements = AgreementTerms.of(folder.entries, mails: folder.mails, zone: zone).agreements.filter { $0.kind == "train" }
            #expect(agreements.count == 2, "outFirst=\(outFirst): two cards: \(agreements.map(\.key))")
            #expect(agreements.map(\.name).sorted() == ["Way back, Sat 27 Feb", "Way out, Mon 22 Feb"])
            let trip = try #require(FolderTrip.of(st, zone, least: 1))
            let next = trip.next(try #require(When.date("2027-02-22T17:55:00+01:00"))).map(\.words)
            #expect(next.contains { $0.contains("18:09. This ticket does not cover") }, "outFirst=\(outFirst): uncovered line has a full stop: \(next)")
        }
    }
}
