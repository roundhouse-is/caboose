import Foundation
import Testing
import UserNotifications
@testable import Caboose

/// The trips in folders.json, which the Android app reads too, and what a trip is made of besides its bookings.
@MainActor struct TripTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!, doc: JSON, mails: [JSON]
    init() throws {
        doc = try #require(try vectors("folders")["trips"])
        mails = try #require(doc["mails"]?.items)
    }
    func s(_ m: JSON, _ k: String) -> String { m[k]?.text ?? "" }
    func list(_ m: JSON, _ k: String) -> [JSON] { m[k]?.items ?? [] }
    func all(_ m: JSON, _ k: String) -> [String] { list(m, k).compactMap(\.text) }
    func mail(_ id: String) throws -> JSON { try #require(mails.first { s($0, "id") == id }) }
    func date(_ t: String) -> Date { When.date(t) ?? .distantPast }

    func row(_ m: JSON) -> FolderMail {
        var r = FolderMail()
        r.id = (mails.firstIndex(of: m) ?? 0) + 1; r.box = 1; r.uid = 1; r.sender = s(m, "from"); r.name = s(m, "name"); r.at = date(s(m, "date")); r.text = s(m, "text")
        r.place = .inside; r.read = true; r.readAt = Date(milliseconds: 1)
        let data = MailData.of(s(m, "html"))
        r.data = data.isEmpty ? nil : data
        return r
    }
    func entries(_ m: JSON) throws -> [FolderEntry] {
        let r = row(m), raw = JSON.obj(("entries", .array(list(m, "entries").map { e in .object((e.fields ?? []) + [.init("mail", .string("1"))]) }))).encoded
        return Bookings.join(r, try #require(FolderRead.parsed(raw, [.init(mail: r, text: r.text)], zone: zone)))
    }
    func state(_ ids: [String], _ home: TimeZone? = nil) throws -> FolderState {
        let home = home ?? zone, l = try ids.map(mail)
        var n = 0
        let kept = try l.flatMap(entries).map { e in n += 1; var e = e; e.id = n; return e }, rows = l.map(row)
        return FolderState(rows, FolderState.settle(kept, rows, zone: home), zone: home)
    }
    func name(_ s: Stop) -> String { s.leg.number.isEmpty ? s.leg.name : s.leg.number }

    @Test func eachMailGivesTheBookingsThatItBearsOut() throws {
        for m in mails {
            let got = try entries(m).filter { Leg.of($0) != nil }, want = list(m, "expect")
            #expect(got.count == want.count, "\(s(m, "id")): \(got.map { "\($0.kind) \($0.value)" })")
            for (w, e) in zip(want, got) {
                let l = try #require(Leg.of(e)), at = "\(s(m, "id")) \(s(w, "start")): \(l.text)"
                #expect(e.value == s(w, "start"), "\(at)")
                #expect((e.doubt?.rawValue ?? "") == s(w, "check"), "\(at)")
                let fields = ["end": l.end, "number": l.number, "booking": l.booking, "name": l.name, "closes": l.closes, "terminal": l.from.terminal, "gate": l.from.gate, "address": l.from.address, "phone": l.from.phone]
                for (k, v) in fields where w[k] != nil { #expect(v == s(w, k), "\(k) in \(at)") }
                if w["zones"] != nil { #expect([l.from.zone, l.to.zone] == all(w, "zones"), "\(at)") }
                if w["people"] != nil { #expect(l.people.map { "\($0.name) \($0.seat)".trimmingCharacters(in: .whitespaces) } == all(w, "people"), "\(at)") }
                #expect(l.cancelled == (w["cancelled"]?.flag ?? false), "\(at)")
            }
        }
    }

    @Test func theJourneyIsTheSameInAnyOrder() throws {
        for j in try #require(doc["journeys"]?.items) {
            for ids in [all(j, "mails"), all(j, "mails").reversed()] {
                let home = try #require(TimeZone(identifier: s(j, "home"))), state = try state(ids, home), id = "\(s(j, "id")) \(ids)"
                if j["none"] != nil { #expect(state.trip == nil, "\(id)"); continue }
                let t = try #require(state.trip, "\(id)")
                let days = list(j, "days").map { d in "\(d.items?[0].text ?? "") \((d.items?[1].items ?? []).compactMap(\.text))" }
                #expect(t.days.map { d in "\(d.day.iso) \(d.rows.map { name($0.stop) })" } == days, "\(id)")
                let struck = Dictionary(uniqueKeysWithValues: (j["struck"]?.fields ?? []).map { ($0.key, $0.value.text ?? "") })
                #expect(Dictionary(t.stops.filter { !$0.before.isEmpty && !$0.leg.cancelled }.map { (name($0), $0.before) }) { a, _ in a } == struck, "\(id)")
                #expect(t.stops.filter(\.leg.cancelled).map(name) == all(j, "cancelled"), "\(id)")
                for f in j["booking"]?.fields ?? [] {
                    #expect(Set(t.stops.first { name($0) == f.key }?.leg.booking.components(separatedBy: ", ") ?? []) == Set((f.value.text ?? "").components(separatedBy: ", ")), "\(id)")
                }
                for f in j["from"]?.fields ?? [] { #expect(t.stops.first { name($0) == f.key }.map(t.from) == f.value.text, "\(id) \(f.key)") }
                let times = list(j, "at"), first = date(s(times[0], "now"))
                #expect(t.tight(first).map(\.words) == all(j, "tight"), "\(id)")
                for a in times {
                    let now = date(s(a, "now"))
                    #expect(t.next(now).map(\.words) == all(a, "next"), "\(id) \(s(a, "now"))")
                    #expect(t.over(now) == a["over"]?.flag, "\(id) \(s(a, "now"))")
                }
            }
        }
    }

    /// The folder with `kept` from the start and `came` found and read later.
    func later(_ kept: [String], _ came: [String], _ home: TimeZone) throws -> FolderState {
        let l = try (kept + came).map(mail)
        var n = 0
        let rows = l.map { m in var r = row(m); if came.contains(s(m, "id")) { r.found = r.at + 600; r.readAt = r.at + 600 }; return r }
        let all = try l.flatMap(entries).map { e in n += 1; var e = e; e.id = n; return e }
        return FolderState(rows, FolderState.settle(all, rows, zone: home), zone: home)
    }
    func remind(_ c: JSON) throws -> FolderRemind {
        let home = try #require(TimeZone(identifier: s(c, "home"))), st = try later(all(c, "mails"), all(c, "came"), home), now = Moment(date(s(c, "now")), home)
        return FolderRemind(st, .init(), seen: Date(milliseconds: 1), now: now, journey: journey(c, st, now.day))
    }
    /// The trip of a case that has one: its frame on `day`, and the receipts that wait.
    func journey(_ c: JSON, _ st: FolderState, _ day: Day) -> Journey? {
        guard let t = c["trip"] else { return nil }
        return st.frame(TripData(), line: s(t, "line"), today: day).map { Journey(frame: $0, receipts: t["receipts"]?.count ?? 0) }
    }

    /// What the iPhone has to plan, since it cannot be woken at a time: each notice of a trip that follows the one before.
    @Test func theNoticesOfATripComeOneAfterTheOther() throws {
        for c in list(doc, "ahead") {
            let home = try #require(TimeZone(identifier: s(c, "home"))), st = try later(all(c, "mails"), all(c, "came"), home), at = try #require(Moment(s(c, "at")))
            let r = FolderRemind(st, .init(), seen: Date(milliseconds: 1), now: at, journey: journey(c, st, at.day))
            let got = r.ahead(9).map { [$0.at.iso] + $0.lines }, want = list(c, "notices").map { [s($0, "at")] + all($0, "lines") }
            #expect(want == got, "\(s(c, "about"))")
            let ones = Ahead.of(st, home), evenings = Ahead.times(ones, at.date(home), home).evenings.map { d in [Moment(d.plus(days: -1), Ahead.evening).iso] + evening(ones, d, home) }
            #expect(evenings == list(c, "evenings").map { ($0.items ?? []).compactMap(\.text) }, "\(s(c, "about"))")
        }
    }
    /// The one notice for all of `day`, its title first.
    func evening(_ all: [Ahead.One], _ day: Day, _ home: TimeZone) -> [String] { Ahead.eveningOf(all, day, home).map { [$0.title] + $0.text.components(separatedBy: "\n") } ?? [] }

    @Test func aTripFolderClosesByItselfAfterTheTripAndStaysOpenWhenOpenedAgain() throws {
        let store = try Store.temporary(), f = Folder(name: "Norland in winter", at: date("2026-12-01T09:00:00+01:00"))
        f.state = .kept; f.kindName = Folder.tripKind
        store.context.insert(f); store.number(f)
        let l = try ["brygga", "nortrain", "lind", "tindvik"].map(mail)
        var n = 0
        f.mails = l.map(row); f.entries = try l.flatMap(entries).map { e in n += 1; var e = e; e.id = n; return e }
        var now = date("2027-01-12T09:00:00+01:00")
        let desk = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") })
        let work = FolderWork(store: store, mail: desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, now: { now }, zone: zone, language: "English")
        #expect(work.closeAfterTrips([f]).isEmpty, "the fourteenth day is not here yet")
        now = date("2027-01-13T09:00:00+01:00")
        #expect(work.closeAfterTrips([f]) == [f.id] && f.state == .closed && f.trip.closed)
        f.state = .kept
        #expect(work.closeAfterTrips([f]).isEmpty, "opened again, it stays")
    }

    @Test func eachBookingIsSaidTheEveningBeforeAndWhenItChanged() throws {
        for c in list(doc, "reminders") {
            let r = try remind(c), about = Comment(rawValue: s(c, "about"))
            #expect(r.lines(r.notice, looked: true) == all(c, "lines"), about)
            #expect(r.next?.iso ?? "" == s(c, "next"), about)
            if c["evening"] != nil {
                let home = try #require(TimeZone(identifier: s(c, "home")))
                #expect(evening(r.moments, Moment(date(s(c, "now")), home).day.plus(days: 1), home) == all(c, "evening"), about)
            }
        }
    }
    @Test func aChangeInTheLastDayMaySpeakOnceMore() throws {
        func urgent(_ about: String) throws -> [String] {
            let c = try #require(list(doc, "reminders").first { s($0, "about") == about }), r = try remind(c), now = Moment(date(s(c, "now")), zone)
            return r.due.filter { $0.urgent(now) }.map { r.words($0) }
        }
        #expect(try urgent("A flight that moved is not said twice") == ["Flight NV 412 tomorrow moved from 08:05 to 08:40"])
        #expect(try urgent("A mail that moves a flight").isEmpty, "three days ahead it waits")
    }
    @Test func theEveningBeforeIsPlannedAndALockedPhoneHidesTheName() throws {
        let now = try #require(Moment("2027-03-10T12:00")), r = FolderRemind(try state(["tickets", "moved", "hotel"]), .init(), seen: Date(milliseconds: 1), now: now)
        #expect(r.booked && Ahead.next(r.moments, now.date(zone), zone) == Moment("2027-03-18T18:00")?.date(zone))
        let day = try #require(Day("2027-03-19")), say = try #require(Ahead.eveningOf(r.moments, day, zone))
        #expect(say.title.contains("Flight NV 412") && say.text.contains("Gate closes 07:35.") && say.text.contains("Then from 15:00: Check in at Casa Azulina, Lisbon time."), "\(say)")
        #expect(!say.locked.contains("NV 412") && !say.locked.contains("Lisbon") && say.lockedText == Ahead.unlock)
    }

    @Test func aNewDepartureTakesTheOldLandingAndGateWithIt() throws {
        let t = try #require(try state(["tickets", "moved", "later"]).trip), s = try #require(t.stops.first { $0.leg.number == "NV 412" })
        #expect([s.start, s.before, s.leg.end, s.leg.closes, s.endBefore] == ["2027-03-19T08:40", "2027-03-19T08:05", "", "", "2027-03-19T10:50"])
        #expect([s.leg.booking, s.leg.from.zone] == ["NV8K2P", "Europe/Berlin"], "the rest stays")
    }

    @Test func aHotelHasTheClocksOfTheTownThatTheTripLandsIn() throws {
        func hotel(_ ids: [String]) throws -> String? { try state(ids).trip?.stops.first { $0.leg.type == Leg.stay }?.leg.from.zone }
        #expect(try hotel(["utc", "hotel"]) == "Europe/Lisbon", "the name of the town is in the address")
        #expect(try hotel(["tickets", "hotel"]) == "", "Lissabon is another word")
        #expect([Zones.shown("Europe/Lisbon"), Zones.shown(""), Zones.shown("+02:00"), Zones.shown("America/Argentina/Buenos_Aires")] == ["Lisbon time", "local time", "UTC+02:00", "Buenos Aires time"])
    }

    @Test func aStrangerCannotMoveTheHotelUnseen() throws {
        let hotel = try mail("hotel"), tickets = try mail("tickets")
        var n = 1
        let old = try entries(hotel).map { e in var e = e; e.id = 1; return e } + entries(tickets).map { e in n += 1; var e = e; e.id = n; return e }
        var later = row(hotel)
        later.id = 99; later.at = later.at.addingTimeInterval(1)
        let rows = [row(hotel), row(tickets), later]
        var new = old[0], l = try #require(Leg.of(new))
        l.from.phone = "+351 999 999 999"
        new.id = 9; new.mail = 99; new.at = new.at.addingTimeInterval(1); new.plan = l.text
        let s = FolderState(rows, FolderState.settle(old + [new], rows, zone: zone), zone: zone)
        #expect(s.timeline.first { $0.id == 9 }?.doubt == .new)
        #expect(s.trip?.stops.first { $0.leg.type == Leg.stay }?.leg.from.phone == "+351 210 000 914")
    }

    @Test func whatThePersonWroteAboutOneFlightStandsAndTouchesNoOther() throws {
        let l = try ["tickets", "moved"].map(mail)
        var n = 0
        let kept = try l.flatMap(entries).map { e in n += 1; var e = e; e.id = n; return e }, at = row(l[1]).at.addingTimeInterval(-1)
        let mine = kept.map { e in
            guard e.value == "2027-03-19T07:20" else { return e }
            var e = e
            e.was = e.value; e.value = "2027-03-19T07:25"; e.fix = .mine; e.fixed = at
            return e
        }
        let rows = l.map { m in var r = row(m); r.readAt = r.at; return r }
        let s = FolderState(rows, FolderState.settle(mine, rows, zone: zone), zone: zone)
        #expect(s.plans.map(\.value).sorted() == ["2027-03-19T07:25", "2027-03-23T21:45"])
        #expect(s.asks.map(\.value) == ["2027-03-19T08:05"])
        #expect(s.asks.first.flatMap { s.against($0) }?.value == "2027-03-19T07:25")
        let out = kept.map { e in
            guard e.value == "2027-03-19T08:05" else { return e }
            var e = e
            e.fix = .gone; e.fixed = at.addingTimeInterval(5)
            return e
        }
        #expect(FolderState(rows, FolderState.settle(out, rows, zone: zone), zone: zone).plans.map(\.value) == ["2027-03-23T21:45"], "the older mail does not bring it back")
    }

    @Test func bookingDataIsFoundInBothFormsAndNothingElseIs() {
        let json = #"<script type="application/ld+json">[{"@context":"http://schema.org","@type":"Organization","name":"X"},{"@type":"FlightReservation","reservationNumber":"NV8K2P"}]</script>"#
        #expect(MailData.of(json).contains("NV8K2P") && !MailData.of(json).contains("Organization"))
        let micro = #"<div itemscope itemtype="http://schema.org/LodgingReservation"><meta itemprop="checkinTime" content="2027-03-19T15:00"/><meta itemprop="reservationNumber" content="CA-5521"/><div itemprop="reservationFor" itemscope itemtype="http://schema.org/LodgingBusiness"><span itemprop="name">Casa Azulina</span></div></div>"#
        let l = Bookings.of(MailData.of(micro), "")
        #expect(l.map { [$0.leg.booking, $0.leg.name, $0.start] } == [["CA-5521", "Casa Azulina", "2027-03-19T15:00"]])
        for broken in ["", "<p>Hello</p>", #"<script type="application/ld+json">{"@type":"FlightReservation",</script>"#, "<div itemscope", #"<script type="application/ld+json">"# + String(repeating: "[", count: 5000)] {
            #expect(Bookings.of(MailData.of(broken), "").isEmpty, "\(broken.prefix(40))")
        }
    }

    private func plan(_ id: Int, _ start: String, _ l: Leg) -> FolderEntry {
        var e = FolderEntry(kind: .plan, words: l.title(), value: start, quote: "", mail: 1, at: Date(milliseconds: 1))
        e.id = id; e.plan = l.text
        return e
    }

    @Test func anEventHasTheClocksOfItsPlaceAndGuessesNone() throws {
        let flight = Leg(type: Leg.flight, number: "NV 412", booking: "NV8K2P", from: TripSpot(name: "Berlin", code: "BER", zone: "Europe/Berlin"), to: TripSpot(name: "Lisbon", code: "LIS", zone: "Europe/Lisbon"), end: "2027-03-19T10:05")
        let stay = Leg(type: Leg.stay, name: "Casa Azulina", from: TripSpot(name: "Casa Azulina", address: "Rua das Flores 14"), end: "2027-03-23T11:00")
        let table = Leg(type: Leg.table, name: "Tasca Violeta", from: TripSpot(name: "Tasca Violeta"))
        var m = FolderMail()
        m.id = 1; m.sender = "a@nordvia.example"; m.name = "NordVia"; m.place = .inside; m.read = true
        let trip = try #require(FolderState([m], [plan(1, "2027-03-19T07:20", flight), plan(2, "2027-03-19T15:00", stay), plan(3, "2027-03-20T20:00", table)], zone: zone).trip)
        let e = try #require(TripEvents.call(trip.stops)["events"]?.items)
        func s(_ i: Int, _ k: String) -> String? { e[i][k]?.text }
        #expect([s(0, "start"), s(0, "end")] == ["2027-03-19T07:20+01:00", "2027-03-19T11:05+01:00"], "in the time of Berlin, where it starts")
        #expect([s(1, "start"), s(1, "end")] == ["2027-03-19", "2027-03-23"])
        #expect(s(2, "start") == "2027-03-20" && s(2, "title")?.hasSuffix("20:00 local time") == true)
        let p = try EventPlan(try #require(TripEvents.arguments(trip.stops)), calendar: Calendar(identifier: .gregorian))
        let flown = p.events.first { $0.title.hasPrefix("Flight") }, stays = p.events.first { $0.title.hasPrefix("Stay") }
        #expect(p.events.count == 3 && flown?.span.start == date("2027-03-19T06:20:00Z") && flown?.span.allDay == false && stays?.span.allDay == true, "the calendar tool takes them as they are")
    }
}
