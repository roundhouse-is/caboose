import Foundation
import Testing
@testable import Caboose

/// The cases in trip-numbers.json, which the Android app reads too.
struct TripNumbersTests {
    let doc: JSON
    let zone = TimeZone(identifier: "Europe/Berlin")!
    init() throws { doc = try vectors("trip-numbers") }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    func at(_ day: String) -> Date { Moment(Day(day)!, 9 * 60).date(zone) }

    func mails(_ o: JSON?) -> [FolderMail] {
        (o?["mails"]?.items ?? []).map { m in
            var f = FolderMail(id: m["id"]?.count ?? 0, box: 1, uid: m["id"]?.count ?? 0, sender: s(m, "sender"), name: s(m, "name"), subject: "Booking", at: at(s(m, "at")), text: s(m, "text"))
            f.place = .inside; f.messageId = s(m, "mid"); f.refs = s(m, "refs").split(separator: " ").map(String.init)
            return f
        }
    }
    func when(_ mails: [FolderMail], _ o: JSON) -> Date { mails.first { $0.id == o["mail"]?.count }!.at }
    func numbers(_ o: JSON?, _ mails: [FolderMail]) -> [FolderEntry] {
        (o?["numbers"]?.items ?? []).map { n in
            var e = FolderEntry(kind: FolderEntry.Kind(rawValue: s(n, "kind"))!, label: s(n, "label"), words: s(n, "words"), value: s(n, "value"), quote: s(n, "value"), mail: n["mail"]?.count ?? 0, at: when(mails, n))
            e.id = n["id"]?.count ?? 0
            e.doubt = FolderEntry.Doubt(rawValue: s(n, "doubt"))
            let plan = NumberFor(booking: s(n, "for"), day: n["day"]?.flag).text
            e.plan = plan.isEmpty ? nil : plan
            return e
        }
    }
    func rows(_ l: [NumberLine]) -> [[String]] { l.map { [$0.label, $0.value, $0.look.rawValue] } }
    func want(_ a: JSON?) -> [[String]] { (a?.items ?? []).map { r in (r.items ?? []).map { $0.word ?? "" } } }

    func plans(_ t: JSON?, _ mails: [FolderMail]) -> [FolderEntry] {
        (t?["plans"]?.items ?? []).map { p in
            var e = FolderEntry(kind: .plan, value: s(p, "start"), quote: s(p, "start"), mail: p["mail"]?.count ?? 0, at: when(mails, p))
            e.id = p["id"]?.count ?? 0
            e.plan = Leg(text: p["leg"]?.encoded ?? "")?.text
            if p["mine"]?.flag == true { e.fix = .mine; e.was = s(p, "was") }
            e.place = TripPlace.parse(p["place"]?.encoded)
            return e
        }
    }

    func check(_ c: JSON, settled: Bool) throws {
        let t = c["trip"], mails = mails(t), id = s(c, "id")
        let read = plans(t, mails) + numbers(t, mails)
        let state = FolderState(mails, settled ? FolderState.settle(read, mails, zone: zone) : read, zone: zone)
        let trip = try #require(FolderTrip.of(state, zone, least: 1))
        for d in c["days"]?.items ?? [] {
            let today = s(d, "today"), at = "\(id) \(today)", n = TripNumbers.of(state, trip, today: try #require(Day(today)))
            let groups = d["groups"]?.items ?? []
            #expect(groups.map { s($0, "title") } == n.groups.map(\.title), "\(at) titles")
            for (w, g) in zip(groups, n.groups) {
                #expect(s(w, "line") == g.line, "\(at) \(g.title) line")
                #expect(want(w["shown"]) == rows(g.shown), "\(at) \(g.title) shown")
                #expect(want(w["rest"]) == rows(g.rest), "\(at) \(g.title) rest")
                #expect(s(w, "more") == g.more, "\(at) \(g.title) more")
            }
            #expect((d["over"]?.items ?? []).map { $0.word ?? "" } == n.over.map(\.title), "\(at) over")
            if let over = d["overRows"] { #expect(want(over) == rows(n.over.flatMap { $0.shown + $0.rest }), "\(at) over rows") }
            let loose = d["loose"].flatMap { $0.fields == nil ? nil : $0 }
            #expect(want(loose?["rows"]) == rows(n.loose.map { $0.shown + $0.rest } ?? []), "\(at) loose")
            #expect(n.loose?.title == (loose == nil ? nil : TripNumbers.looseTitle), "\(at) loose title")
            #expect(n.loose?.line == loose.map { s($0, "line") }, "\(at) loose line")
            #expect((loose?["sources"]?.items ?? []).map { $0.word ?? "" } == (n.loose?.shown ?? []).map(\.names).filter { !$0.isEmpty }, "\(at) loose sources")
        }
    }

    @Test func eachDayShowsWhatTheCaseSays() throws { try check(doc, settled: false) }

    /// Stored entries as they are, so a folder that was read before comes out right without a new reading.
    @Test func aNumberStandsUnderTheCompanyThatSentIt() throws {
        let cases = doc["cases"]?.items ?? []
        #expect(!cases.isEmpty)
        for c in cases { try check(c, settled: true) }
    }

    /// What each part of a rental knows is on its card, whichever part came last.
    @Test func aJoinedRentalKeepsWhatEachPartKnows() throws {
        let cases = doc["cards"]?.items ?? []
        #expect(!cases.isEmpty)
        for c in cases {
            let t = c["trip"], mails = mails(t), stored = FolderState.settle(plans(t, mails), mails, zone: zone), state = FolderState(mails, stored, zone: zone)
            let trip = try #require(FolderTrip.of(state, zone, least: 1)), terms = AgreementTerms.of(state.given, mails: mails, zone: zone)
            if let w = c["day"] {
                let got = DayLookup.entries([LookupFolder(id: UUID(), shown: "Selvhaven", isHealth: false, created: at("2027-03-01"), state: state)], zone: zone)
                #expect(got.map { [$0.words, $0.value, $0.end, $0.booking] } == [[s(w, "words"), s(w, "value"), s(w, "end"), s(w, "booking")]], "\(s(c, "id")) day")
                #expect(got.map(\.cancelled) == [w["cancelled"]?.flag == true], "\(s(c, "id")) cancelled")
                let f = Folder(name: "Selvhaven", at: at("2027-03-01"))
                f.state = .kept; f.kindName = Folder.tripKind; f.mails = mails; f.entries = stored
                let text = FolderAsk.page(FolderWhole(f, zone: zone), room: 8_000)
                #expect(got.contains { text.contains($0.shown) } && (w["changed"]?.flag == true || !text.contains("No longer so")), "\(s(c, "id")) chat: \(text)")
            }
            for w in c["at"]?.items ?? [] {
                let id = "\(s(c, "id")) \(s(w, "now"))", now = try #require(When.date(s(w, "now"), zone: zone)), today = Day(now, zone)
                let card = try #require(MomentCard.of(trip, terms, now: now, today: today), "\(id)")
                #expect([s(w, "title"), s(w, "time"), s(w, "company"), s(w, "address")] == [card.title, card.time ?? "", card.company, card.address], "\(id)")
                #expect([s(w, "phone"), s(w, "hours"), s(w, "booking"), s(w, "found")] == [card.phone, card.hours, card.booking, card.found], "\(id)")
                #expect((w["times"]?.items ?? []).map { $0.word ?? "" } == card.times, "\(id) times")
                #expect(Set((w["sources"]?.items ?? []).compactMap(\.count)) == Set(card.sources), "\(id) sources")
                #expect(w["count"]?.count == FolderShelfRules.todayCount(state, today), "\(id) count")
            }
        }
    }

    /// A moved train whose mail has only the day of its arrival does not arrive at the old time.
    @Test func aMovedStartTakesTheOldArrivalAway() {
        var old = Leg(); old.type = Leg.train; old.number = "RC 418"; old.from.name = "Selvhaven"; old.to.name = "Velmora"; old.end = "2027-03-10T11:20"
        var new = old; new.end = "2027-03-10"
        #expect(old.with(new, sameStart: false).end == "2027-03-10")
        #expect(old.with(new, sameStart: true).end == "2027-03-10T11:20")
    }

    /// Cancellation sticks through RentalSame and FolderState for unedited entries, while Bookings.join and mine entries win.
    @Test func aCancelledRentalStaysCancelledExceptBookingsJoinAndMine() throws {
        let html = #"<script type="application/ld+json">{"@context":"http://schema.org","@type":"RentalCarReservation","reservationStatus":"http://schema.org/ReservationConfirmed","reservationNumber":"KC-88214","pickupTime":"2027-03-10T09:30:00+01:00","dropoffTime":"2027-03-13T18:00:00+01:00","pickupLocation":{"@type":"Place","name":"Selvhaven"},"reservationFor":{"@type":"RentalCar","rentalCompany":{"@type":"Organization","name":"Kestrel Cars"}}}</script>"#
        var m1 = FolderMail(id: 1, box: 1, uid: 1, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "Booking", at: at("2027-03-01"), text: "Pick-up 10 Mar 09:30, return 13 Mar 18:00"); m1.place = .inside; m1.data = MailData.of(html)
        var m2 = FolderMail(id: 2, box: 1, uid: 2, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Cancelled", at: at("2027-03-05"), text: ""); m2.place = .inside
        var m3 = FolderMail(id: 3, box: 1, uid: 3, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Reminder", at: at("2027-03-09"), text: ""); m3.place = .inside
        var wrong = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "wrong", mail: 1, at: m1.at); wrong.id = 10
        wrong.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-88214", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00", cancelled: true).text
        let joined = Bookings.join(m1, [wrong])
        #expect(joined.count == 1 && Leg.of(joined[0])?.cancelled == false)
        var e10 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "book", mail: 1, at: m1.at); e10.id = 10; e10.replaced = 12
        e10.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-88214", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e11 = FolderEntry(kind: .plan, value: "2027-03-10", quote: "cancel", mail: 2, at: m2.at); e11.id = 11; e11.replaced = 12
        e11.plan = Leg(type: Leg.car, booking: "KC-88214", cancelled: true).text
        var e12 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "reminder", mail: 3, at: m3.at); e12.id = 12
        e12.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-88214", from: TripSpot(name: "Selvhaven")).text
        let ms = [m1, m2, m3]
        let autoState = FolderState(ms, [e10, e11, e12], zone: zone)
        let autoStop = try #require(FolderTrip.of(autoState, zone, least: 1)?.stops.first)
        #expect(autoStop.leg.cancelled)
        #expect(Leg.of(autoState.whole(autoStop.entry))?.cancelled == true)
        var e12Mine = e12; e12Mine.fix = .mine
        let mineState = FolderState(ms, [e10, e11, e12Mine], zone: zone)
        let mineStop = try #require(FolderTrip.of(mineState, zone, least: 1)?.stops.first)
        #expect(!mineStop.leg.cancelled)
        #expect(Leg.of(mineState.whole(mineStop.entry))?.cancelled == false)
        let trainOld = Leg(type: Leg.train, number: "RE 12", booking: "T-1", from: TripSpot(name: "Selvhaven"), to: TripSpot(name: "Velmora"), cancelled: true)
        var trainNew = trainOld; trainNew.cancelled = false
        #expect(!trainOld.with(trainNew, sameStart: false).cancelled)
    }

    /// An extension keeps the original pick-up, records only the return change, and keeps both evidence quotes and sources.
    @Test func aRentalExtensionKeepsBothQuotesAndOriginalStart() throws {
        var m1 = FolderMail(id: 1, box: 1, uid: 1, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "Booking", at: at("2027-03-01"), text: ""); m1.place = .inside
        var m2 = FolderMail(id: 2, box: 1, uid: 2, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Extension", at: at("2027-03-12"), text: ""); m2.place = .inside
        var m3 = FolderMail(id: 3, box: 1, uid: 3, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Second extension", at: at("2027-03-14"), text: ""); m3.place = .inside
        let ms = [m1, m2, m3]
        var e1 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "Pick-up 10 Mar 09:30", mail: 1, at: m1.at); e1.id = 10
        e1.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-88214", from: TripSpot(name: "Kestrel Cars", address: "4 Harbour Road, 7410 Selvhaven"), end: "2027-03-13T18:00").text
        var e2 = FolderEntry(kind: .plan, value: "2027-03-13T18:00", quote: "Extended to 16 Mar 18:00", mail: 2, at: m2.at); e2.id = 11
        e2.plan = Leg(type: Leg.car, booking: "KC-88214", from: TripSpot(name: "Selvhaven"), end: "2027-03-16T18:00").text
        var e3 = FolderEntry(kind: .plan, value: "2027-03-16T18:00", quote: "Extended to 19 Mar 10:00", mail: 3, at: m3.at); e3.id = 12
        e3.plan = Leg(type: Leg.car, booking: "KC-88214", from: TripSpot(name: "Selvhaven"), end: "2027-03-19T10:00").text
        let state = FolderState(ms, FolderState.settle([e3, e2, e1], ms, zone: zone), zone: zone)
        let stop = try #require(FolderTrip.of(state, zone, least: 1)?.stops.first)
        #expect(stop.start == "2027-03-10T09:30")
        #expect(stop.before == "")
        #expect(stop.leg.end == "2027-03-19T10:00")
        #expect(stop.endBefore == "2027-03-16T18:00")
        #expect(state.chain(stop.entry).map(\.quote) == ["Pick-up 10 Mar 09:30", "Extended to 16 Mar 18:00", "Extended to 19 Mar 10:00"])
        #expect(Set(state.chain(stop.entry).map(\.mail)) == Set([1, 2, 3]))
    }

    /// An unnumbered reminder goes to the active replacement booking instead of being cancelled by an earlier booking.
    @Test func anUnnumberedReminderStaysLiveWithAnActiveReplacementRental() throws {
        var m1 = FolderMail(id: 1, box: 1, uid: 1, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "Booking", at: at("2027-03-01"), text: ""); m1.place = .inside
        var m2 = FolderMail(id: 2, box: 1, uid: 2, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Cancelled", at: at("2027-03-05"), text: ""); m2.place = .inside
        var m3 = FolderMail(id: 3, box: 1, uid: 3, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "New booking", at: at("2027-03-06"), text: ""); m3.place = .inside
        var m4 = FolderMail(id: 4, box: 1, uid: 4, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Reminder", at: at("2027-03-09"), text: ""); m4.place = .inside
        let ms = [m1, m2, m3, m4]
        var e1 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "old", mail: 1, at: m1.at); e1.id = 10
        e1.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-88214", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e2 = FolderEntry(kind: .plan, value: "2027-03-10", quote: "cancel", mail: 2, at: m2.at); e2.id = 11
        e2.plan = Leg(type: Leg.car, booking: "KC-88214", cancelled: true).text
        var e3 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "new", mail: 3, at: m3.at); e3.id = 12
        e3.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-99001", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e4 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "reminder", mail: 4, at: m4.at); e4.id = 13
        e4.plan = Leg(type: Leg.car, name: "Kestrel Cars", from: TripSpot(name: "Selvhaven")).text
        let state = FolderState(ms, FolderState.settle([e1, e2, e3, e4], ms, zone: zone), zone: zone)
        let stops = try #require(FolderTrip.of(state, zone, least: 1)?.stops)
        #expect(stops.count == 2)
        #expect(stops.first { $0.leg.booking == "KC-88214" }?.leg.cancelled == true)
        #expect(stops.first { $0.leg.booking == "KC-99001" }?.leg.cancelled == false)
    }

    /// An extended active replacement keeps its unnumbered pick-up reminder live instead of cancelling it into an earlier booking.
    @Test func anExtendedReplacementRentalKeepsItsPickupReminderLive() throws {
        var m1 = FolderMail(id: 1, box: 1, uid: 1, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "Booking", at: at("2027-03-01"), text: ""); m1.place = .inside
        var m2 = FolderMail(id: 2, box: 1, uid: 2, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Cancelled", at: at("2027-03-05"), text: ""); m2.place = .inside
        var m3 = FolderMail(id: 3, box: 1, uid: 3, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "New booking", at: at("2027-03-06"), text: ""); m3.place = .inside
        var m4 = FolderMail(id: 4, box: 1, uid: 4, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Extension", at: at("2027-03-08"), text: ""); m4.place = .inside
        var m5 = FolderMail(id: 5, box: 1, uid: 5, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Reminder", at: at("2027-03-09"), text: ""); m5.place = .inside
        let ms = [m1, m2, m3, m4, m5]
        var e1 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "old", mail: 1, at: m1.at); e1.id = 10
        e1.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-88214", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e2 = FolderEntry(kind: .plan, value: "2027-03-10", quote: "cancel", mail: 2, at: m2.at); e2.id = 11
        e2.plan = Leg(type: Leg.car, booking: "KC-88214", cancelled: true).text
        var e3 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "new", mail: 3, at: m3.at); e3.id = 12
        e3.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-99001", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e4 = FolderEntry(kind: .plan, value: "2027-03-13T18:00", quote: "ext", mail: 4, at: m4.at); e4.id = 13
        e4.plan = Leg(type: Leg.car, booking: "KC-99001", from: TripSpot(name: "Selvhaven"), end: "2027-03-16T18:00").text
        var e5 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "reminder", mail: 5, at: m5.at); e5.id = 14
        e5.plan = Leg(type: Leg.car, name: "Kestrel Cars", from: TripSpot(name: "Selvhaven")).text
        let state = FolderState(ms, FolderState.settle([e1, e2, e3, e4, e5], ms, zone: zone), zone: zone)
        let stops = try #require(FolderTrip.of(state, zone, least: 1)?.stops)
        #expect(stops.count == 2)
        #expect(stops.first { $0.leg.booking == "KC-88214" }?.leg.cancelled == true)
        let live = try #require(stops.first { $0.leg.booking == "KC-99001" })
        #expect(!live.leg.cancelled)
        #expect(live.start == "2027-03-10T09:30")
        #expect(live.leg.end == "2027-03-16T18:00")
    }

    /// An unnumbered return reminder stays live for a folded active replacement, while another company does not block it.
    @Test func aReturnReminderStaysLiveWithAnActiveReplacementRental() throws {
        var m1 = FolderMail(id: 1, box: 1, uid: 1, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "Booking", at: at("2027-03-01"), text: ""); m1.place = .inside
        var m2 = FolderMail(id: 2, box: 1, uid: 2, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Cancelled", at: at("2027-03-05"), text: ""); m2.place = .inside
        var m3 = FolderMail(id: 3, box: 1, uid: 3, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "New booking", at: at("2027-03-06"), text: ""); m3.place = .inside
        var m4 = FolderMail(id: 4, box: 1, uid: 4, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Contract", at: at("2027-03-07"), text: ""); m4.place = .inside
        var m5 = FolderMail(id: 5, box: 1, uid: 5, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Return reminder", at: at("2027-03-09"), text: ""); m5.place = .inside
        let ms = [m1, m2, m3, m4, m5]
        var e1 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "old", mail: 1, at: m1.at); e1.id = 10
        e1.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-88214", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e2 = FolderEntry(kind: .plan, value: "2027-03-10", quote: "cancel", mail: 2, at: m2.at); e2.id = 11
        e2.plan = Leg(type: Leg.car, booking: "KC-88214", cancelled: true).text
        var e3 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "new", mail: 3, at: m3.at); e3.id = 12
        e3.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-99001", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e4 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "head", mail: 4, at: m4.at); e4.id = 13
        e4.plan = Leg(type: Leg.car, booking: "KC-99001", from: TripSpot(name: "Selvhaven")).text
        var e5 = FolderEntry(kind: .plan, value: "2027-03-13", quote: "return", mail: 5, at: m5.at); e5.id = 14
        e5.plan = Leg(type: Leg.car, name: "Kestrel Cars", from: TripSpot(name: "Selvhaven")).text
        let state = FolderState(ms, FolderState.settle([e1, e2, e3, e4, e5], ms, zone: zone), zone: zone)
        let stops = try #require(FolderTrip.of(state, zone, least: 1)?.stops)
        #expect(stops.count == 2)
        #expect(stops.first { $0.leg.booking == "KC-88214" }?.leg.cancelled == true)
        #expect(stops.first { $0.leg.booking == "KC-99001" }?.leg.cancelled == false)
        var otherM3 = FolderMail(id: 3, box: 1, uid: 3, sender: "bookings@lindauto.example", name: "Lindauto", subject: "New booking", at: at("2027-03-06"), text: ""); otherM3.place = .inside
        let otherMs = [m1, m2, otherM3, m5]
        var otherE3 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "other", mail: 3, at: otherM3.at); otherE3.id = 12
        otherE3.plan = Leg(type: Leg.car, name: "Lindauto", booking: "LA-55102", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        let otherState = FolderState(otherMs, FolderState.settle([e1, e2, otherE3, e5], otherMs, zone: zone), zone: zone)
        let otherStops = try #require(FolderTrip.of(otherState, zone, least: 1)?.stops)
        #expect(otherStops.count == 2)
        let cancelled = try #require(otherStops.first { $0.leg.booking == "KC-88214" })
        #expect(cancelled.leg.cancelled)
        #expect(cancelled.start == "2027-03-10T09:30")
        #expect(cancelled.leg.end == "2027-03-13T18:00")
        #expect(otherStops.first { $0.leg.booking == "LA-55102" }?.leg.cancelled == false)
    }

    /// An earlier bare reminder still attaches after a later numbered reminder closes a company-cancelled two-part rental.
    @Test func anEarlierBareReminderAttachesAfterNumberedReminder() throws {
        var m1 = FolderMail(id: 1, box: 1, uid: 1, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "Booking", at: at("2027-03-01"), text: ""); m1.place = .inside
        var m2 = FolderMail(id: 2, box: 1, uid: 2, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Contract", at: at("2027-03-02"), text: ""); m2.place = .inside
        var m3 = FolderMail(id: 3, box: 1, uid: 3, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Cancelled", at: at("2027-03-08"), text: ""); m3.place = .inside
        var m4 = FolderMail(id: 4, box: 1, uid: 4, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Reminder", at: at("2027-03-08").addingTimeInterval(6 * 3_600), text: ""); m4.place = .inside
        var m5 = FolderMail(id: 5, box: 1, uid: 5, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Numbered reminder", at: at("2027-03-09"), text: ""); m5.place = .inside
        let ms = [m1, m2, m3, m4, m5]
        var e1 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "booking", mail: 1, at: m1.at); e1.id = 10
        e1.plan = Leg(type: Leg.car, name: "Kestrel Cars", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e2 = FolderEntry(kind: .plan, value: "2027-03-10", quote: "contract", mail: 2, at: m2.at); e2.id = 11
        e2.plan = Leg(type: Leg.car, booking: "KC-88214", from: TripSpot(name: "Selvhaven")).text
        var e3 = FolderEntry(kind: .plan, value: "2027-03-10", quote: "cancel", mail: 3, at: m3.at); e3.id = 12
        e3.plan = Leg(type: Leg.car, name: "Kestrel Cars", cancelled: true).text
        var e4 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "bare", mail: 4, at: m4.at); e4.id = 13
        e4.plan = Leg(type: Leg.car, from: TripSpot(name: "Selvhaven")).text
        var e5 = FolderEntry(kind: .plan, value: "2027-03-10", quote: "numbered", mail: 5, at: m5.at); e5.id = 14
        e5.plan = Leg(type: Leg.car, booking: "KC-88214", from: TripSpot(name: "Selvhaven")).text
        let state = FolderState(ms, FolderState.settle([e1, e2, e3, e4, e5], ms, zone: zone), zone: zone)
        let stops = try #require(FolderTrip.of(state, zone, least: 1)?.stops)
        #expect(stops.count == 1)
        #expect(stops[0].leg.cancelled)
        #expect(stops[0].leg.booking == "KC-88214")
        #expect(stops[0].start == "2027-03-10T09:30")
        #expect(stops[0].leg.end == "2027-03-13T18:00")
    }

    /// A post-return invoice dated on the day it was sent does not extend the rental return date.
    @Test func aPostReturnInvoiceDoesNotExtendTheReturn() throws {
        var m1 = FolderMail(id: 1, box: 1, uid: 1, sender: "bookings@kestrel-cars.example", name: "Kestrel Cars", subject: "Booking", at: at("2027-03-01"), text: ""); m1.place = .inside
        var m2 = FolderMail(id: 2, box: 1, uid: 2, sender: "service@kestrel-cars.example", name: "Rental team", subject: "Invoice", at: at("2027-03-15"), text: ""); m2.place = .inside
        let ms = [m1, m2]
        var e1 = FolderEntry(kind: .plan, value: "2027-03-10T09:30", quote: "booking", mail: 1, at: m1.at); e1.id = 10
        e1.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "KC-88214", from: TripSpot(name: "Selvhaven"), end: "2027-03-13T18:00").text
        var e2 = FolderEntry(kind: .plan, value: "2027-03-15", quote: "invoice", mail: 2, at: m2.at); e2.id = 11
        e2.plan = Leg(type: Leg.car, booking: "KC-88214", from: TripSpot(name: "Selvhaven")).text
        let state = FolderState(ms, FolderState.settle([e1, e2], ms, zone: zone), zone: zone)
        let stop = try #require(FolderTrip.of(state, zone, least: 1)?.stops.first)
        #expect(stop.leg.end == "")
    }

    @Test func anOrderNumberHasToLookLikeOne() {
        let l = doc["shapes"]?.items ?? []
        #expect(l.count > 30)
        for v in l { #expect(NumberShape.of(s(v, "value")).rawValue == s(v, "is"), "\(s(v, "value"))") }
        #expect(NumberShape.of("FLEX25", booking: false) == .doubt, "four letters and two digits are no order for sure")
        #expect(NumberShape.of("QKZRTM", booking: false) == .doubt, "six capitals are a booking of an airline, and no order")
    }

    /// One rental told by two mails is one row, so Take it out takes both parts and Undo brings both back.
    @MainActor @Test func aJoinedRentalIsTakenOutWhole() async throws {
        let c = try #require(doc["cases"]?.items?.first { s($0, "id") == "the-rental-is-over" }), t = c["trip"]
        for id in [10, 11] {
            let store = try Store.temporary(), f = Folder(name: "Selvhaven", at: at("2027-03-01"))
            f.state = .kept; store.context.insert(f)
            f.mails = mails(t)
            f.entries = (t?["plans"]?.items ?? []).map { p in
                var e = FolderEntry(kind: .plan, value: s(p, "start"), quote: s(p, "start"), mail: p["mail"]?.count ?? 0, at: when(f.mails, p))
                e.id = p["id"]?.count ?? 0; e.plan = Leg(text: p["leg"]?.encoded ?? "")?.text
                return e
            }
            try store.context.save()
            let day = at("2027-03-12")
            let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { day }, zone: zone, language: "English")
            func shown() -> [Int] { FolderState(f.mails, f.entries, zone: zone).planEntries.map(\.id).sorted() }
            #expect(shown() == [11, 12])
            let old = await w.takeOut(f, id)
            #expect(old.first?.id == id && Set(old.map(\.id)) == [10, 11])
            #expect(shown() == [12], "the other part does not come back")
            await w.undo(f, entries: old)
            #expect(shown() == [11, 12])
            #expect(await w.takeOut(f, 12).map(\.id) == [12])
        }
    }

    @Test func aNumberJoinsTheBookingItNames() {
        let f = doc["for"]
        let legs = (f?["bookings"]?.items ?? []).map { Leg(type: Leg.train, number: s($0, "number"), booking: s($0, "booking")) }
        for c in f?["cases"]?.items ?? [] { #expect(c["joins"]?.count == TripNumbers.joins(s(c, "for"), legs), "\(s(c, "for"))") }
    }

    @Test func theDecisionModelSaysWhatIsNeededOnTheDay() {
        let n = doc["need"]
        #expect(s(n, "question") == TripNumbers.need.words)
        #expect(n?["enough"]?.double == TripNumbers.needEnough)
        for a in n?["answers"]?.items ?? [] { #expect(a["day"]?.flag == TripNumbers.needed(a["p"]?.double), "\(a.encoded)") }
    }

    @Test func anotherFolderHasOneGroupWithMoreAfterThree() {
        let p = doc["plain"], mails = mails(p), numbers = numbers(p, mails)
        let g = TripNumbers.plain(FolderState(mails, numbers, zone: zone), numbers)
        #expect(want(p?["shown"]) == rows(g.shown))
        #expect(want(p?["rest"]) == rows(g.rest))
        #expect(s(p, "more") == g.more)
    }

    @Test func theQuestionIsAskedAtReadingForAnOtherNumberOfABooking() async {
        var plan = FolderEntry(kind: .plan, value: "2027-01-08T12:30", quote: "q", mail: 7, at: .now); plan.id = 1
        plan.plan = Leg(type: Leg.car, name: "Kestrel Cars", booking: "1210 5583").text
        var code = FolderEntry(kind: .number, label: "other", words: "Key box code", value: "4471", quote: "The key box code is 4471.", mail: 7, at: .now); code.id = 2
        var booking = FolderEntry(kind: .number, label: "booking", value: "1210 5583", quote: "q", mail: 7, at: .now); booking.id = 3
        var asked: [JSON] = []
        let out = await TripNumbers.asked([plan, code, booking]) { asked.append($0); return 0.8 }
        #expect(asked.map { $0["number"]?.text } == ["4471"])
        #expect(NumberFor.of(out[1]).day == true)
        #expect(NumberFor.of(out[2]) == NumberFor())
        #expect(NumberFor.of(await TripNumbers.asked([plan, code]) { _ in nil }[1]).day == nil, "no answer")
        var loose = code; loose.mail = 8
        let kept = await TripNumbers.asked([plan, loose]) { _ in Issue.record("not asked"); return nil }
        #expect(kept == [plan, loose], "no booking in its mail")
    }

    @Test func whatTheReadingSaidOfANumberIsKeptAsText() {
        let n = NumberFor(booking: "IC 2417", day: true)
        #expect(n.text == #"{"for":"IC 2417","day":true}"#)
        var e = FolderEntry(kind: .number, quote: "q", mail: 1, at: .now)
        e.plan = n.text
        #expect(NumberFor.of(e) == n)
        #expect(NumberFor().text == "")
        e.plan = "not json"
        #expect(NumberFor.of(e) == NumberFor())
    }
}
