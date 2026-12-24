import Foundation
import Testing
@testable import Caboose

/// From stored folder rows to the card and shelf the person sees. Invented data.
struct OnBallStoreTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let today = Day("2026-03-17")!
    var now: Date { When.date("2026-03-17T11:26", zone: zone)! }

    func mail(_ id: Int, _ at: Date) -> FolderMail {
        var m = FolderMail()
        m.id = id; m.sender = "bookings@kestrel.example"; m.name = "Kestrel Cars"; m.subject = "Booking"; m.at = at; m.text = "Your booking KC-7719."
        m.place = .inside; m.read = true; m.readAt = at
        return m
    }
    var car: Leg {
        Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Brightwater", address: "4 Harbour Road", phone: "+49 30 5550 7788"), end: "2026-03-21T17:00")
    }
    func term(_ id: Int, _ topic: String, _ label: String, _ summary: String, _ at: Date, _ item: String = "") -> FolderEntry {
        FolderEntry(id: id, kind: .term, label: label, words: label, value: summary, quote: "Bring \(summary).", mail: 1, at: at,
                    plan: TermFact(agreementKind: "car", agreementId: "KC-7719", parties: "Kestrel Cars", topic: topic, scope: item.isEmpty ? TermFact.agreement : TermFact.item, item: item, label: label, summary: summary, quote: "Bring \(summary).").text)
    }

    @Test func storedPickUpTwiceIsOneCardWithTimePlaceDepositBringAndCall() {
        let t = now.addingTimeInterval(-10_000), mails = [mail(1, t)]
        var noTime = car; noTime.from = TripSpot(name: "Brightwater")
        let entries = [
            FolderEntry(id: 1, kind: .plan, words: "Rental car", value: "2026-03-17", quote: "Pick up 17 Mar", mail: 1, at: t, plan: noTime.text),
            FolderEntry(id: 2, kind: .plan, words: "Rental car", value: "2026-03-17T10:00", quote: "Pick up 17 Mar at 10:00", mail: 1, at: t + 100, plan: car.text),
            term(3, "price.deposit", "Deposit", "300.00 EUR, held on your card", t + 200),
            term(4, "bring", "What to bring", "Driving licence and credit card", t + 300),
            term(5, "bring", "What to bring", "Photo ID and a card", t + 400),
        ]
        let state = FolderState(mails, entries, zone: zone)
        let trip = FolderTrip.of(state, zone, least: 1, doubts: true)!
        let terms = AgreementTerms.of(state.given, mails: mails, zone: zone)
        let same: (String, String) -> Bool? = { a, b in Set([a, b]) == Set(["Driving licence and credit card", "Photo ID and a card"]) ? true : nil }
        let card = MomentCard.of(trip, terms, now: now, today: today, same: same)
        #expect(card != nil)
        #expect(card?.time == "10:00" && card?.booking == "KC-7719")
        #expect(card?.address == "4 Harbour Road" && card?.phone == "+49 30 5550 7788")
        #expect(card?.deposit == "300.00 EUR, held on your card")
        #expect(card?.bring == ["Photo ID and a card"])
        #expect(card?.directions == "4 Harbour Road")
        #expect(card?.title.contains("Pick up the car") == true)
    }

    @Test func withoutAModelAnswerTheNewestBringLineShowsAndTheRestWaitUnderAllTerms() {
        let entries = [term(4, "bring", "What to bring", "Driving licence and credit card", Date(timeIntervalSince1970: 1300)),
                       term(5, "bring", "What to bring", "Photo ID and a card", Date(timeIntervalSince1970: 1400))]
        let a = AgreementTerms.of(entries, mails: [mail(1, Date(timeIntervalSince1970: 1000))], zone: zone).agreements[0]
        #expect(a.conflicts.contains { $0.topic == "bring" })
        #expect(TermsView.card(a, kind: "car", today: today).rows.filter { $0.line.fact.topic == "bring" }.map(\.value) == ["Photo ID and a card"])
        #expect(TermsView.card(a, kind: "car", today: today) { _, _ in true }.rows.filter { $0.line.fact.topic == "bring" }.map(\.value) == ["Photo ID and a card"])
    }

    @Test func aLineToBringShowsItsConflictUntilTheModelComparedTheTwo() {
        let entries = [term(4, "bring", "What to bring", "Driving licence and credit card", Date(timeIntervalSince1970: 1300)),
                       term(5, "bring", "What to bring", "Photo ID and a card", Date(timeIntervalSince1970: 1400))]
        let a = AgreementTerms.of(entries, mails: [mail(1, Date(timeIntervalSince1970: 1000))], zone: zone).agreements[0]
        func marked(_ same: Bool?) -> [Bool] {
            TermsView.card(a, kind: "car", today: today) { _, _ in same }.rows.filter { $0.line.fact.topic == "bring" }.map { $0.conflict != nil }
        }
        #expect(marked(nil) == [true], "open between the two")
        #expect(marked(true) == [false], "joined"); #expect(marked(false) == [false, false], "both stand")
    }

    @Test func closingOneOfTwoVisitsOfAMailLeavesTheOther() throws {
        let at = Date(timeIntervalSince1970: 1000)
        func visit(_ id: Int, _ words: String, _ booking: String) -> FolderEntry {
            FolderEntry(id: id, kind: .plan, words: words, value: "2026-03-17T14:00", quote: words, mail: 1, at: at,
                        plan: Leg(type: Leg.other, name: "Selvhaven Visits", booking: booking, from: TripSpot(name: "Castle Square")).text)
        }
        let museum = visit(1, "Harbour museum", "T-55"), tour = visit(2, "Fortress tour", "T-56"), leg = try #require(Leg.of(museum))
        let done = FolderEntry(id: 3, kind: .closed, words: museum.words, value: museum.value, quote: "", mail: 0, at: at + 1000, plan: Closing(role: "start", leg: leg, entries: [1]).text)
        let trip = try #require(FolderTrip.of(FolderState([mail(1, at)], [museum, tour, done], zone: zone), zone, least: 1, doubts: true))
        #expect(trip.lines(now).map(\.stop.entry.id) == [2])

        // Without a time, and with one order number or none, only their words tell them apart.
        for booking in ["", "T-55"] {
            var first = visit(1, "Harbour museum", booking), second = visit(2, "Fortress tour", ""), said = done
            first.value = "2026-03-17"; second.value = "2026-03-17"; said.value = "2026-03-17"
            said.plan = Closing(role: "start", leg: try #require(Leg.of(first)), entries: [1]).text
            let day = try #require(FolderTrip.of(FolderState([mail(1, at)], [first, second, said], zone: zone), zone, least: 1, doubts: true))
            #expect(day.timeless().filter(day.closed).map(\.stop.entry.id) == [1], "order \(booking)")
        }
    }

    @Test func yesterdayTrainIsNotOnTheTopCardNorTermsOnThePage() {
        let t = now.addingTimeInterval(-100_000), mails = [mail(1, t)]
        let train = Leg(type: Leg.train, number: "R 41", booking: "RT-0912", from: TripSpot(name: "Selvhaven"), to: TripSpot(name: "Kornmark"), end: "2026-03-16T09:20")
        let entries = [
            FolderEntry(id: 1, kind: .plan, words: "Train to Kornmark", value: "2026-03-16T08:00", quote: "Train R 41 16 Mar 08:00.", mail: 1, at: t, plan: train.text),
            FolderEntry(id: 2, kind: .term, label: "Valid", words: "Valid", value: "until 16 Mar 2026", quote: "Valid until 16 Mar 2026.", mail: 1, at: t + 100,
                        plan: TermFact(agreementKind: "train", agreementId: "RT-0912", parties: "Norland Rail", topic: "dates_term", label: "Valid", summary: "until 16 Mar 2026", detail: ["end": "2026-03-16"], quote: "Valid until 16 Mar 2026.").text),
        ]
        let state = FolderState(mails, entries, zone: zone)
        let trip = FolderTrip.of(state, zone, least: 1, doubts: true)
        let terms = AgreementTerms.of(state.given, mails: mails, zone: zone)
        #expect(trip.flatMap { MomentCard.of($0, terms, now: now, today: today) } == nil)
        let a = AgreementTerms.of(state.given, mails: mails, zone: zone).agreements[0]
        #expect(TermsView.card(a, kind: "train", today: today, trip: trip).ended)
    }

    @MainActor @Test func fromStoredFolderToTheCard() throws {
        let store = try Store.temporary()
        let t = Date(timeIntervalSince1970: 1_700_000_000)
        let f = Folder(name: "Selvhaven in March", at: t)
        f.given = "Selvhaven in March"; f.kindName = Folder.tripKind; f.state = .kept; f.said = Folder.none; f.checked = t
        store.context.insert(f)
        var m = FolderMail(); m.id = f.numbered(); m.sender = "bookings@kestrel.example"; m.name = "Kestrel Cars"; m.subject = "Your booking"
        m.at = t; m.text = "Booking KC-7719."; m.place = .inside; m.read = true; m.readAt = t; m.termsAt = t
        let car = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719",
                      from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven", phone: "+49 30 5550 7788"), end: "2026-03-21T17:00")
        func term(_ topic: String, _ label: String, _ summary: String, _ n: Double) -> FolderEntry {
            FolderEntry(id: f.numbered(), kind: .term, label: label, words: label, value: summary, quote: "Bring \(summary).", mail: m.id, at: t.addingTimeInterval(n),
                        plan: TermFact(agreementKind: "car", agreementId: "KC-7719", parties: "Kestrel Cars", topic: topic, label: label, summary: summary, quote: "Bring \(summary).").text)
        }
        var plan = FolderEntry(id: f.numbered(), kind: .plan, words: "Rental car", value: "2026-03-17T11:30", quote: "Pick up 17 Mar at 11:30", mail: m.id, at: t)
        plan.plan = car.text
        f.mails = [m]; f.entries = [plan, term("price.deposit", "Deposit", "250 EUR, held on the card", 2), term("bring", "What to bring", "Driving licence, credit card in your name", 3)]
        try store.context.save()
        let loaded = try #require(store.folder(f.id))
        let state = FolderState(loaded.mails, loaded.entries, zone: zone)
        let trip = try #require(FolderTrip.of(state, zone, least: 1, doubts: true))
        let terms = AgreementTerms.of(state.given, mails: loaded.mails, zone: zone)
        let card = MomentCard.of(trip, terms, now: now, today: today)
        #expect(card?.time == "11:30" && card?.booking == "KC-7719")
        #expect(card?.phone == "+49 30 5550 7788" && card?.deposit == "250 EUR, held on the card")
        #expect(card?.bring == ["Driving licence, credit card in your name"])
        #expect(card?.title.contains("Pick up the car") == true)
    }

    @Test func aNoticeOpensAtTheBookingItNames() {
        let id = UUID()
        #expect(FolderSpot(folder: id, about: "booking:7:2026-03-17T11:30").part == .entry(7))
        #expect(FolderSpot(folder: id, about: "moved:9").part == .entry(9))
        #expect(FolderSpot(folder: id, about: "appointment:12:2026-03-17").part == .entry(12))
        #expect(FolderSpot(folder: id, about: "silence:4").part == .quiet)
    }

    @Test func aNoticeOfAReplacedBookingOpensTheCardThatShowsIt() {
        var old = FolderEntry(id: 7, kind: .plan, value: "2026-03-17T11:30", quote: "x", mail: 1, at: .distantPast)
        old.replaced = 8
        let now = FolderEntry(id: 8, kind: .plan, value: "2026-03-17T11:30", quote: "x", mail: 2, at: .distantPast), other = FolderEntry(id: 9, kind: .plan, value: "2026-03-18", quote: "x", mail: 2, at: .distantPast)
        let card = MomentCard.Card(day: today, title: "Pick up the car", entryId: 8, sources: [8])
        #expect(FolderSpot.shown(.entry(7), entries: [old, now, other], card: card) == .card(8))
        #expect(FolderSpot.shown(.entry(7), entries: [old, now, other], card: nil) == .entry(8))
        #expect(FolderSpot.shown(.entry(9), entries: [old, now, other], card: card) == .entry(9))
        #expect(FolderSpot.shown(.quiet, entries: [old], card: card) == .quiet)
    }

    @Test func aLockedFolderDoesNotSayThatItsMailsAreRead() {
        func item(_ locked: Bool, _ n: Int) -> ShelfFolder {
            ShelfFolder(id: "health", name: "Your health", state: "kept", locked: locked, order: false, next: nil, activity: 1, newMails: 0, newMailAt: 0, stepAt: 0, lastMail: nil, busy: true, stopped: false, todayCount: n)
        }
        let reading = FolderDesk.Busy(done: 2, of: 5), stopped = FolderDesk.Busy(fault: "x")
        #expect(FolderWords.shelf(item(true, 3), busy: reading, today: today, short: false) == "1 thing today")
        #expect(FolderWords.shelf(item(true, 0), busy: reading, today: today, short: false) == "")
        #expect(FolderWords.shelf(item(true, 0), busy: stopped, today: today, short: false) == "")
        #expect(FolderWords.shelf(item(false, 3), busy: reading, today: today, short: false) == "Read 2 of 5 mails")
        #expect(FolderWords.shelf(item(false, 3), busy: nil, today: today, short: false) == "3 things today")
    }

    @Test func voiceOverSaysAllThatAFolderRowShows() {
        #expect(FolderWords.spokenRow("Car service", "Your turn, by 5 Jan", fresh: 2, locked: false) == "Car service. Your turn, by 5 Jan. 2 new mails")
        #expect(FolderWords.spokenRow("Car service", "", fresh: 1, locked: false) == "Car service. 1 new mail" && FolderWords.spokenRow("Rent", "", fresh: 0, locked: false) == "Rent")
        #expect(FolderWords.spokenRow("Your health", "1 thing today", fresh: 3, locked: true) == "Your health, locked. 1 thing today", "a locked row shows no new mails, so none are said")
        #expect(FolderWords.spokenRow("Your health", "", fresh: 3, locked: true) == "Your health, locked")
    }

    /// The ticket of the first mail and its terms stay on the card when a reminder tells of the booking again.
    @Test func aReminderKeepsTheTicketsAndTheTermsOfTheFirstMail() {
        let t = now.addingTimeInterval(-10_000)
        var ticket = FolderPapers.added(.shared, "voucher.pdf", PaperFile(name: "voucher.pdf", kind: PaperFile.pdf, size: 9), now: t, text: "Voucher"); ticket.id = 3; ticket.part = 1; ticket.place = .inside
        let mails = [mail(1, t), mail(2, t + 100), ticket]
        var first = car; first.booking = ""
        var again = first; again.end = ""
        var old = FolderEntry(id: 1, kind: .plan, words: "Rental car", value: "2026-03-17T11:30", quote: "Pick up 17 Mar", mail: 1, at: t, plan: first.text)
        old.replaced = 2
        // Terms of another agreement, so that the terms of the car are those of its own mails only.
        let stay = FolderEntry(id: 4, kind: .term, label: "Check in", words: "Check in", value: "From 15:00", quote: "From 15:00.", mail: 1, at: t + 11,
                               plan: TermFact(agreementKind: "stay", agreementId: "ST-4", parties: "Hotel Brygga", topic: "check_in", label: "Check in", summary: "From 15:00", quote: "From 15:00.").text)
        let entries = [old, FolderEntry(id: 2, kind: .plan, words: "Rental car", value: "2026-03-17T11:30", quote: "Pick up 17 Mar", mail: 2, at: t + 100, plan: again.text),
                       term(3, "price.deposit", "Deposit", "250 EUR, held on the card", t + 10), stay]
        let state = FolderState(mails, entries, zone: zone), trip = FolderTrip.of(state, zone, least: 1)!
        let card = MomentCard.of(trip, AgreementTerms.of(state.given, mails: mails, zone: zone), now: now, today: today)
        #expect(card?.papers == [3])
        #expect(card?.deposit == "250 EUR, held on the card")
    }

    @Test func aFolderWithSomethingTodayComesFirstBeforeAMissedStepFolder() {
        let folders = [
            ShelfFolder(id: "steps", name: "Bike service", state: "kept", locked: false, order: false, next: FolderNext(yours: true, due: "2026-03-15"),
                        activity: 100, newMails: 0, newMailAt: 0, stepAt: 0, lastMail: nil, busy: false, stopped: false),
            ShelfFolder(id: "today", name: "Selvhaven in March", state: "kept", locked: false, order: false, next: nil, activity: 1, newMails: 0,
                        newMailAt: 0, stepAt: 0, lastMail: nil, busy: false, stopped: false, todayCount: 2),
        ]
        let home = FolderShelfRules.home(folders, today: "2026-03-17", big: false)
        #expect(home.rows.map(\.id) == ["today", "steps"])
        #expect(FolderShelfRules.stands(folders[1], today: "2026-03-17", short: false) == "2 things today")
        #expect(FolderShelfRules.stands(folders[0], today: "2026-03-17", short: false) == "Your turn, was due Sunday 15 March")
        let locked = ShelfFolder(id: "health", name: "Your health", state: "kept", locked: true, order: false, next: nil, activity: 1, newMails: 0,
                                 newMailAt: 0, stepAt: 0, lastMail: nil, busy: false, stopped: false, todayCount: 3)
        #expect(FolderShelfRules.stands(locked, today: "2026-03-17", short: false) == "1 thing today")
        #expect(FolderShelfRules.home([locked], today: "2026-03-17", big: false).rows.map(\.id) == ["health"])
    }

    /// What the person gets of a stored folder at a time of the phone.
    @MainActor struct Shown {
        let state: FolderState, trip: FolderTrip, terms: AgreementTerms.Result, now: Date, today: Day, card: MomentCard.Card?
        /// What Chats says of the folder.
        var shelf: String {
            FolderShelfRules.stands(ShelfFolder(id: "1", name: "Trip", state: "kept", locked: false, order: false, next: nil, activity: 1, newMails: 0, newMailAt: 0, stepAt: 0,
                                                lastMail: nil, busy: false, stopped: false, todayCount: FolderShelfRules.todayCount(state, today)), today: today.iso, short: false)
        }
        func ended(_ kind: String) -> [Bool] { terms.agreements.filter { $0.kind == kind }.map { TermsView.card($0, kind: kind, today: today, trip: trip).ended } }
    }
    func plan(_ words: String, _ start: String, _ leg: Leg) -> FolderEntry { FolderEntry(id: 0, kind: .plan, words: words, value: start, quote: words, mail: 0, at: .now, plan: leg.text) }
    func says(_ kind: String, _ number: String, _ topic: String, _ words: String) -> FolderEntry {
        FolderEntry(id: 0, kind: .term, label: topic, words: topic, value: words, quote: words, mail: 0, at: .now,
                    plan: TermFact(agreementKind: kind, agreementId: number, parties: "Nordvind", topic: topic, label: topic, summary: words, quote: words).text)
    }
    /// A folder in the store with one mail and `entries` read from it.
    @MainActor func stored(_ entries: [FolderEntry]) throws -> (Store, UUID) {
        let store = try Store.temporary(), t = Date(timeIntervalSince1970: 1_700_000_000), f = Folder(name: "Trip", at: t)
        f.given = "Trip"; f.kindName = Folder.tripKind; f.state = .kept; f.said = Folder.none; f.checked = t
        store.context.insert(f)
        var m = FolderMail(); m.id = f.numbered(); m.sender = "tickets@nordvind.example"; m.name = "Nordvind"; m.subject = "Your booking"
        m.at = t; m.text = "Booking."; m.place = .inside; m.read = true; m.readAt = t; m.termsAt = t
        f.mails = [m]
        f.entries = entries.map { var e = $0; e.id = f.numbered(); e.mail = m.id; e.at = t; return e }
        try store.context.save()
        return (store, f.id)
    }
    @MainActor func shown(_ s: (Store, UUID), _ at: String) throws -> Shown {
        let f = try #require(s.0.folder(s.1)), now = When.date(at, zone: zone)!, today = Day(String(at.prefix(10)))!
        let state = FolderState(f.mails, f.entries, zone: zone), trip = try #require(FolderTrip.of(state, zone, least: 1, doubts: true)), terms = AgreementTerms.of(state.given, mails: f.mails, zone: zone)
        let card = MomentCard.of(trip, terms, now: now, today: today)
        // What the folded trip names as next is what the card shows, and the booking after it too.
        let next = trip.next(now)
        if let first = next.first {
            #expect(card?.sources.contains(first.stop.entry.id) == true && card?.day == first.day, "\(at): \(card?.title ?? "no card") is not \(first.words)")
            if let time = card?.time { #expect(first.words.contains(time), "\(at): \(time) is not \(first.words)") }
            if let card { expectThePlace(at, trip, first, card) }
            if let after = next.dropFirst().first { #expect(card?.after.contains(after.time ?? "") == true, "\(at): \(card?.after ?? "") is not \(after.words)") } else { #expect(card?.after == "") }
        } else { #expect(card == nil) }
        return Shown(state: state, trip: trip, terms: terms, now: now, today: today, card: card)
    }

    @MainActor @Test func theHotelOfTheEveningDoesNotHideTheFlight() throws {
        let s = try stored([
            plan("Hotel", "2026-03-17T15:00", Leg(type: Leg.stay, name: "Hotel Brygga", booking: "ST-1", from: TripSpot(name: "Hotel Brygga", address: "1 Quay Lane, Oslo", zone: "Europe/Oslo"), end: "2026-03-19T11:00")),
            plan("Flight", "2026-03-17T16:00", Leg(type: Leg.flight, number: "NV 210", booking: "FL-7", from: TripSpot(name: "Selvhaven Airport", code: "SLV", address: "Airport Road 1", zone: "Europe/Berlin"),
                to: TripSpot(name: "Oslo Airport", code: "OSL", zone: "Europe/Oslo"), end: "2026-03-17T18:05", boards: "15:20", closes: "15:45")),
        ])
        let titles = try ["10:00", "15:30", "15:50", "17:00", "18:30"].map { try shown(s, "2026-03-17T\($0)").card?.title }
        #expect(titles == ["Boarding", "Gate closes", "Flight NV 210 to Oslo Airport", "Lands", "Check in"])
        let lands = try shown(s, "2026-03-17T17:00").card
        #expect(lands?.place == "Oslo Airport (OSL)" && lands?.directions == "")
    }
    @MainActor @Test func aLandingStaysOnTheCardAfterMidnightOfThePhone() throws {
        let s = try stored([plan("Flight", "2026-03-17T17:00", Leg(type: Leg.flight, number: "NV 60", booking: "FL-9", from: TripSpot(name: "Berlin Airport", code: "BER", zone: "Europe/Berlin"),
            to: TripSpot(name: "New York JFK", code: "JFK", zone: "America/New_York"), end: "2026-03-17T20:10"))])
        let c = try shown(s, "2026-03-18T00:30").card
        #expect(c?.title == "Lands" && c?.time == "20:10")
        #expect(try shown(s, "2026-03-18T01:15").card == nil)
    }
    @MainActor @Test func twoVisitsUnderOneOrderNumberAreTwo() throws {
        let at = TripSpot(name: "Castle Square", address: "1 Castle Square, Selvhaven", zone: "Europe/Berlin")
        let s = try stored([("Harbour museum", "10:00"), ("Fortress tour", "14:00")].map { n, t in plan(n, "2026-03-17T\(t)", Leg(type: Leg.other, name: n, booking: "T-55", from: at)) })
        let got = try shown(s, "2026-03-17T09:00")
        #expect(got.card?.title == "Harbour museum" && got.card?.time == "10:00" && got.card?.conflict == false)
        #expect(got.card?.after == ": Fortress tour at 14:00")
        #expect(got.shelf == "2 things today")
    }
    func rental(_ from: TripSpot, _ to: TripSpot = TripSpot()) -> FolderEntry {
        plan("Rental car", "2026-03-17T11:30", Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: from, to: to, end: "2026-03-21T17:00"))
    }
    @MainActor @Test func aBookingWithoutAnAddressNamesItsBranchOrTown() throws {
        func said(_ c: MomentCard.Card?) -> [String] { c.map { [$0.title, $0.company, $0.placeShown, $0.directions, $0.map] } ?? [] }
        let oneWay = try stored([rental(TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven"), TripSpot(name: "Oslo Airport"))])
        #expect(said(try shown(oneWay, "2026-03-21T09:00").card) == ["Return the car", "Kestrel Cars", "Oslo Airport", "", "Kestrel Cars, Oslo Airport"])
        let pickUp = try stored([rental(TripSpot(name: "Selvhaven Station"))])
        #expect(said(try shown(pickUp, "2026-03-17T09:00").card) == ["Pick up the car", "Kestrel Cars", "Selvhaven Station", "", "Kestrel Cars, Selvhaven Station"])
        let hotel = try stored([plan("Hotel", "2026-03-17T15:00", Leg(type: Leg.stay, name: "Casa Azulina", booking: "ST-1", from: TripSpot(name: "Selvhaven"), end: "2026-03-19T11:00"))])
        #expect(said(try shown(hotel, "2026-03-17T09:00").card) == ["Check in", "Casa Azulina", "Selvhaven", "", "Casa Azulina, Selvhaven"])
    }
    /// A mail that names no branch and its PDF, which has the address and the same time of arrival, in both orders of storage.
    @MainActor @Test(arguments: [true, false]) func aReturnTakesTheAddressOfThePaper(paperFirst: Bool) throws {
        let branch = TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven", phone: "+49 30 5550 7788", hours: "Mon-Sat 08:00-18:00")
        let s = try stored((paperFirst ? [branch, TripSpot()] : [TripSpot(), branch]).map { rental($0) })
        let card = try #require(try shown(s, "2026-03-21T09:00").card)
        #expect(card.title == "Return the car")
        #expect([card.address, card.directions, card.phone, card.hours] == [branch.address, branch.address, branch.phone, branch.hours])
    }
    /// The mail says that the car goes back at another branch of one name, and its PDF has only the pick-up.
    @MainActor @Test(arguments: [true, false]) func aReturnAtAnotherBranchOfOneNameKeepsItsAddress(paperFirst: Bool) throws {
        let back = TripSpot(name: "Selvhaven", address: "9 Station Square, Selvhaven")
        let mail = rental(TripSpot(name: "Selvhaven"), back), paper = rental(TripSpot(name: "Selvhaven", address: "4 Harbour Road, 7410 Selvhaven", phone: "+49 30 5550 7788", hours: "Mon-Sat 08:00-18:00"))
        let card = try #require(try shown(try stored(paperFirst ? [paper, mail] : [mail, paper]), "2026-03-21T09:00").card)
        #expect([card.title, card.address, card.directions, card.phone, card.hours] == ["Return the car", back.address, back.address, "", ""])
    }
    /// A mail without an address, which was looked up, and its PDF with one, whichever came first.
    @MainActor @Test(arguments: [true, false]) func theAddressOfAPaperStandsBeforeOneLookedUp(paperFirst: Bool) throws {
        var mail = rental(TripSpot(name: "Kestrel Cars"))
        mail.place = TripPlace(at: "Kestrel Cars", address: "9 Station Square, Selvhaven", lat: 47.3769, lon: 8.5417, hours: "Mon-Sat 08:00-18:00", site: "kestrelcars.example", on: "2026-03-16")
        let paper = rental(TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven"))
        let s = try stored([paperFirst ? paper : mail]), f = try #require(s.0.folder(s.1))
        var m = try #require(f.mails.first), second = paperFirst ? mail : paper
        m.id = f.numbered(); m.subject = "voucher.pdf"
        second.id = f.numbered(); second.mail = m.id; second.at = m.at
        f.mails.append(m); f.entries.append(second)
        try s.0.context.save()
        let card = try #require(try shown(s, "2026-03-17T09:00").card)
        #expect(card.sources.count == 2)
        #expect([card.address, card.directions, card.found, card.hours] == ["4 Harbour Road, 7410 Selvhaven", "4 Harbour Road, 7410 Selvhaven", "", ""])
    }
    @MainActor @Test func aReturnTodayLiftsTheFolder() throws {
        let s = try stored([plan("Rental car", "2026-03-17T11:30", Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-7719", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road"), end: "2026-03-21T17:00"))])
        let got = try shown(s, "2026-03-21T09:00")
        #expect(got.card?.title == "Return the car" && got.shelf == "1 thing today")
        #expect(FolderShelfRules.todayCount(got.state, Day("2026-03-19")!) == 0)
    }
    @MainActor @Test func termsOfAnEndedJourneyGoAlsoWithoutADate() throws {
        let s = try stored([plan("Train", "2026-03-16T08:00", Leg(type: Leg.train, number: "R 41", booking: "RT-1", from: TripSpot(name: "Selvhaven Hbf"), to: TripSpot(name: "Kornmark"), end: "2026-03-16T09:20")),
                            says("train", "RT-1", "allowance", "2 bags"), says("train", "RT-1", "rights.refunds", "No refund")])
        #expect(try shown(s, "2026-03-16T10:00").ended("train") == [false])
        #expect(try shown(s, "2026-03-17T09:00").ended("train") == [true])
    }
}
