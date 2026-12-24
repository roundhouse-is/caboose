import Foundation
import Testing
@testable import Caboose

func vectorEntry(_ o: JSON) -> FolderEntry {
    var e = FolderEntry(id: o["id"]?.count ?? 0, kind: FolderEntry.Kind(rawValue: o["kind"]?.text ?? "event")!, label: o["label"]?.text ?? "",
                        words: o["words"]?.text ?? "", value: o["value"]?.text ?? "", quote: o["quote"]?.text ?? "",
                        mail: o["mail"]?.count ?? 0, at: Date(timeIntervalSince1970: Double(o["at"]?.count ?? 0)), plan: o["plan"]?.encoded)
    e.replaced = o["replacedBy"]?.count
    if let p = o["place"], p.fields != nil {
        var tp = TripPlace()
        tp.at = p["at"]?.text ?? ""; tp.address = p["address"]?.text ?? ""; tp.town = p["town"]?.text ?? ""
        tp.lat = p["lat"]?.double ?? 0; tp.lon = p["lon"]?.double ?? 0
        tp.hours = p["hours"]?.text ?? ""; tp.site = p["site"]?.text ?? ""; tp.on = p["on"]?.text ?? ""
        e.place = tp
    }
    return e
}

/// What `first` and the other mails about it give as the place stands on `card`, also when `first` itself gives none: the house or company
/// of each, and the address or else the name. An address that a mail names for the return of a car goes first.
func expectThePlace(_ id: String, _ trip: FolderTrip, _ first: TripMoment, _ card: MomentCard.Card) {
    let mails = trip.allMoments().filter { card.sources.contains($0.stop.entry.id) && $0.role == first.role }
    let lines = [card.title, card.way, card.companyShown, card.placeShown, card.address].map(Leg.plain)
    func names(_ name: String) { #expect(name.isEmpty || lines.contains { $0.contains(Leg.plain(name)) }, "\(id): the card does not name \(name)") }
    for m in mails where !m.stop.leg.moves { names(m.stop.leg.name) }
    let back = mails.filter { $0.ends && $0.stop.leg.type == Leg.car }.map(\.stop.leg.to).filter { !$0.address.isEmpty && $0.site.isEmpty }
    if back.isEmpty {
        // An address that was only looked up gives way to the one that a mail has.
        for at in mails.map(placeOf) { names(at.address.isEmpty || !at.site.isEmpty && card.found.isEmpty ? at.name : at.street) }
    } else { #expect(back.contains { $0.address == card.address }, "\(id): \(card.address) is not where the car goes back") }
    if !card.address.isEmpty { expectItAnswersThere(id, mails, card) }
}

private func placeOf(_ m: TripMoment) -> TripSpot {
    let l = m.stop.leg
    return l.type == Leg.car ? l.branch(m.ends) : m.ends || m.role == "arrival" ? l.last : l.from
}

/// The telephone and the hours on `card` are of the place whose address it shows, and one that a mail gives for that place is not left out.
private func expectItAnswersThere(_ id: String, _ mails: [TripMoment], _ card: MomentCard.Card) {
    let street = Leg.plain(String(card.address.prefix { $0 != "," }))
    func there(_ s: TripSpot) -> Bool { Leg.plain(s.street) == street }
    // A mail without an address speaks of the place on the card, but for a car that may go back elsewhere only when it was picked up there.
    let same = !mails.contains { $0.ends && $0.stop.leg.type == Leg.car } || mails.contains { there($0.stop.leg.from) }
    let spots = mails.map(placeOf).filter { $0.address.isEmpty || !$0.site.isEmpty && card.found.isEmpty ? same : there($0) }
    func check(_ what: String, _ shown: String, _ given: [String], _ sure: [String]) {
        #expect(shown.isEmpty || given.contains(shown), "\(id): the \(what) \(shown) is of another place")
        #expect(!shown.isEmpty || sure.allSatisfy(\.isEmpty), "\(id): the card leaves out the \(what)")
    }
    check("telephone", card.phone, spots.map(\.phone), spots.map(\.phone))
    check("hours", card.hours, spots.map(\.hours), spots.filter(\.site.isEmpty).map(\.hours))
}

/// The next booking and term cases in next-cards.json, which the Android app reads too.
struct NextCardsTests {
    private func card(_ c: JSON) -> (MomentCard.Card?, AgreementTerms.Result) {
        let zone = TimeZone(identifier: c["zone"]?.text ?? "")!
        let today = Day(c["today"]?.text ?? "")!
        let now = When.date(c["now"]?.text ?? "", zone: zone)!
        let entries = (c["entries"]?.items ?? []).map(vectorEntry)
        let state = FolderState([], entries, zone: zone)
        let trip = FolderTrip.of(state, zone, least: 1, doubts: true)
        let terms = AgreementTerms.of(state.given, mails: [], zone: zone)
        var same: [String: Bool] = [:]
        for f in c["same"]?.fields ?? [] {
            let p = f.key.split(separator: "|", maxSplits: 1).map(String.init)
            if p.count == 2 { same[BringLines.key(p[0], p[1])] = f.value.flag ?? false }
        }
        let got = trip.flatMap { MomentCard.of($0, terms, now: now, today: today) { a, b in same[BringLines.key(a, b)] } }
        return (got, terms)
    }

    @Test func theNextCardCases() throws {
        let doc = try vectors("next-cards"), cases = try #require(doc["cases"]?.items)
        #expect(cases.count == 79)
        for c in cases {
            let id = c["id"]?.text ?? ""
            let (card, _) = card(c)
            guard let e = c["expect"]?["card"], e.fields != nil else { #expect(card == nil, "\(id)"); continue }
            let got = try #require(card, "\(id)")
            if let v = e["day"]?.text { #expect(got.day.iso == v, "\(id) day") }
            if e.fields?.contains(where: { $0.key == "time" }) == true { #expect(got.time == e["time"]?.text, "\(id) time") }
            if let v = e["times"]?.items { #expect(got.times == v.compactMap(\.text), "\(id) times") }
            if let v = e["conflict"]?.flag { #expect(got.conflict == v, "\(id) conflict") }
            if let v = e["title"]?.text { #expect(got.title == v, "\(id) title") }
            if let v = e["company"]?.text { #expect(got.company == v, "\(id) company") }
            if let v = e["way"]?.text { #expect(got.way == v, "\(id) way") }
            if let v = e["found"]?.text { #expect(got.found == v, "\(id) found") }
            if let v = e["place"]?.text { #expect(got.place == v, "\(id) place") }
            if let v = e["shown"]?.text { #expect(got.placeShown == v, "\(id) shown") }
            if let v = e["map"]?.text { #expect(got.map == v, "\(id) map") }
            if let v = e["placeLine"]?.text { #expect(got.placeLine == v, "\(id) placeLine") }
            if let v = e["directions"]?.text { #expect(got.directions == v, "\(id) directions") }
            if let v = e["booking"]?.text { #expect(got.booking == v, "\(id) booking") }
            if let v = e["phone"]?.text { #expect(got.phone == v, "\(id) phone") }
            if let v = e["address"]?.text { #expect(got.address == v, "\(id) address") }
            if let v = e["hours"]?.text { #expect(got.hours == v, "\(id) hours") }
            if let v = e["deposit"]?.text { #expect(got.deposit == v, "\(id) deposit") }
            if let v = e["bring"]?.items { #expect(got.bring == v.compactMap(\.text), "\(id) bring") }
            if let v = e["after"]?.text { #expect(got.after == v, "\(id) after") }
            if let v = e["coverLine"]?.text { #expect(got.coverLine == v, "\(id) coverLine") }
            if let v = e["doubtful"]?.flag { #expect(got.doubtful == v, "\(id) doubtful") }
            if let v = e["sources"]?.items { #expect(got.sources == v.compactMap { $0.text.flatMap(Int.init) }, "\(id) sources") }
        }
    }

    /// What the folded trip names as next is what the card shows, and the place that it names too. Two cases differ on purpose: a mail
    /// without the time stands at noon in the trip and lasts all day, and the card has the time from the other mail of that booking.
    @Test func theCardIsAboutWhatTheTripNamesNext() throws {
        let doc = try vectors("next-cards"), own = ["a-mail-without-the-time-does-not-move-the-order", "the-end-comes-from-the-mail-with-the-time"]
        // Their mails write the street in two ways, or name two streets, and the card shows one of them. The cases say which one.
        let twoStreets: Set = ["one-street-with-the-company-in-front", "one-street-with-its-last-word-cut-short", "one-german-street-cut-short", "another-number-of-one-street-is-another-desk",
                               "another-kind-of-street-is-another-desk", "a-street-without-its-number-is-another-desk", "a-park-is-not-a-parkway",
                               "a-street-is-not-a-station", "a-cut-word-that-is-no-short-form-is-another-desk"]
        for c in try #require(doc["cases"]?.items) where !own.contains(c["id"]?.text ?? "") {
            let id = c["id"]?.text ?? "", zone = TimeZone(identifier: c["zone"]?.text ?? "")!, now = When.date(c["now"]?.text ?? "", zone: zone)!
            let trip = try #require(FolderTrip.of(FolderState([], (c["entries"]?.items ?? []).map(vectorEntry), zone: zone), zone, least: 1))
            let first = try #require(trip.next(now).first), got = try #require(card(c).0, "\(id)")
            #expect(got.sources.contains(first.stop.entry.id) && got.day == first.day, "\(id): \(got.title) is not \(first.words)")
            if !got.conflict { #expect(got.time == first.time, "\(id): \(first.words)") }
            // The mail that the trip reads there does not say that the car goes back at another place.
            if id != "a-one-way-return-does-not-take-the-address-of-the-pick-up", !twoStreets.contains(id) { expectThePlace(id, trip, first, got) }
        }
    }

    /// The page looks again at the next midnight, also on the days of 25 and of 23 hours, and never at a time that is over.
    @Test(arguments: ["2026-10-25", "2026-03-29", "2026-03-17"]) func thePageLooksAgainAtTheNextMidnight(day: String) throws {
        let zone = try #require(TimeZone(identifier: "Europe/Berlin")), next = try #require(Day(day)).plus(days: 1).iso
        var calendar = Calendar(identifier: .gregorian); calendar.timeZone = zone
        let midnight = try #require(When.date(next + "T00:00", zone: zone))
        for clock in ["00:00", "00:30", "03:30", "12:00", "23:59"] {
            let now = try #require(When.date(day + "T" + clock, zone: zone))
            #expect(MomentCard.wakes(now, nil, calendar) == midnight, "\(day) \(clock)")
            #expect(MomentCard.wakes(now, now + 30, calendar) == now + 30, "\(day) \(clock): a booking that is over sooner")
            #expect(MomentCard.wakes(now, midnight + 60, calendar) == midnight, "\(day) \(clock): a booking that is over later")
        }
    }

    @Test func theEndedTermCases() throws {
        let doc = try vectors("next-cards"), cases = try #require(doc["terms"]?.items)
        #expect(cases.count == 5)
        for c in cases {
            let id = c["id"]?.text ?? ""
            let zone = TimeZone(identifier: "Europe/Berlin")!
            let today = try #require(Day(c["today"]?.text ?? ""))
            let entries = (c["entries"]?.items ?? []).map(vectorEntry)
            let state = FolderState([], entries, zone: zone)
            let res = AgreementTerms.of(state.given, mails: [], zone: zone)
            let a = try #require(res.agreements.first { $0.kind == c["kind"]?.text })
            let trip = FolderTrip.of(state, zone, least: 1, doubts: true)
            let got = TermsView.card(a, kind: a.kind, today: today, trip: trip).ended
            #expect(got == c["expect"]?["ended"]?.flag, "\(id)")
        }
    }

    @Test func bringLinesJoinOrKeepNewestWithoutAnAnswer() {
        let lines = ["Driving licence and credit card", "Photo ID and a card", "Passport"]
        #expect(BringLines.shown(lines) { a, b in a.hasPrefix("Driving") && b.hasPrefix("Photo") ? true : false } == ["Driving licence and credit card", "Passport"])
        #expect(BringLines.shown(lines) { _, _ in nil } == ["Driving licence and credit card"])
        #expect(BringLines.shown(lines) { _, _ in false } == lines)
        #expect(BringLines.shown(["Photo ID", "Passport"]) { _, _ in nil }.count == 1)
    }

    @Test func bringFactsInOneTermsCardFollowTheDecision() {
        func bring(_ id: Int, _ at: Double, _ summary: String, _ item: String) -> FolderEntry {
            FolderEntry(id: id, kind: .term, words: "What to bring", value: summary, quote: "Bring \(summary).", mail: 1, at: Date(timeIntervalSince1970: at),
                        plan: TermFact(agreementKind: "car", agreementId: "KC-1", parties: "Cars", topic: "bring", scope: TermFact.item, item: item, label: "What to bring", summary: summary, quote: "Bring \(summary).").text)
        }
        let entries = [bring(1, 1, "Driving licence and credit card", "licence"), bring(2, 2, "Photo ID and a card", "photo")]
        let a = AgreementTerms.of(entries).agreements[0], today = Day("2026-03-17")!
        func brings(_ c: TermsView.Card) -> [String] { c.rows.filter { $0.line.fact.topic == "bring" }.map(\.value) }
        #expect(brings(TermsView.card(a, kind: "car", today: today) { _, _ in true }) == ["Photo ID and a card"])
        #expect(brings(TermsView.card(a, kind: "car", today: today)) == ["Photo ID and a card"])
        #expect(brings(TermsView.card(a, kind: "car", today: today) { _, _ in false }) == ["Photo ID and a card", "Driving licence and credit card"])
        #expect(a.effective.filter { $0.fact.topic == "bring" }.count == 2)
    }
}
