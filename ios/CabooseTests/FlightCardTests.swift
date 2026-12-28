import Foundation
import Testing
@testable import Caboose

/// What a boarding pass alone gives the card of a flight, and the names and places on it, by flight-card.json, which the Android app reads too.
struct FlightCardTests {
    let doc: JSON, zone: TimeZone
    init() throws { doc = try vectors("flight-card"); zone = try #require(TimeZone(identifier: "Europe/Oslo")) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.word ?? "" }
    func all(_ j: JSON?, _ k: String) -> [String] { (j?[k]?.items ?? []).compactMap(\.word) }

    /// The folder as the reading of the pass leaves it.
    func state(_ c: JSON) throws -> FolderState {
        var m = FolderMail(id: 1); m.at = try #require(Moment(s(c, "at"))).date(zone); m.text = s(c, "text"); m.place = .inside; m.paper = .shared
        m.codes = BoardingCode.keep(nil, all(c, "codes"))
        let read = try #require(FolderRead.parsed(c["answer"]?.encoded ?? "", [FolderRead.Piece(mail: m, text: m.text)], zone: zone))
        func terms(_ o: JSON, _ id: Int) -> [FolderEntry] { all(o, "terms").map { t in
            FolderEntry(id: 0, kind: .term, words: t, value: t, quote: t, mail: id, at: m.at, plan: TermFact(agreementKind: "flight", agreementId: "K7PXQ2", topic: "bring", summary: t, quote: t).text)
        } }
        // The mail of the booking beside the pass.
        var mails = [m], told: [FolderEntry] = []
        if let o = c["mail"], o.fields != nil {
            var n = FolderMail(id: 2, box: 1, uid: 2, sender: "tickets@nordvind.example", subject: "Your booking", at: m.at.addingTimeInterval(o["later"] != nil ? 3_600 : -86_400), text: s(o, "text"))
            n.place = .inside
            told = try #require(FolderRead.parsed(o["answer"]?.encoded ?? "", [FolderRead.Piece(mail: n, text: n.text)], zone: zone)) + terms(o, 2); mails = [n, m]
        }
        let entries = (told + BoardingCode.join(m, read, beside: told, zone) + terms(c, 1)).enumerated().map { i, e in var e = e; e.id = i + 1; return e }
        let fix = s(c, "fix"), held = FolderState.settle(entries, mails, zone: zone)
        // What the person writes on the sheet of the booking.
        return FolderState(mails, fix.isEmpty ? held : held.map { e in
            guard let l = Leg.of(e) else { return e }
            var out = e
            out.plan = PlanTime.of(l, was: e.value, now: fix, paper: m, zone: zone).text; out.was = e.value; out.value = fix; out.fix = .mine
            return out
        }, zone: zone)
    }

    /// What stays when the person writes another day or time.
    @Test func aChangedTimeKeepsWhatStillHolds() throws {
        for c in doc["retimed"]?.items ?? [] {
            var m = FolderMail(id: 1); m.at = try #require(Moment("2026-12-27T12:00")).date(zone); m.text = s(c, "text"); m.place = .inside; m.paper = .shared
            var l = Leg(type: s(c, "type"), number: "NV 0731", from: TripSpot(name: "Trondheim", code: "TRD", zone: "Europe/Oslo"), to: TripSpot(name: "Porto", code: "OPO", zone: "Europe/Lisbon"), end: s(c, "end"))
            l.boards = s(c, "boards"); l.closes = s(c, "closes")
            let got = PlanTime.of(l, was: s(c, "was"), now: s(c, "now"), paper: m, zone: zone), want = c["expect"]
            #expect([got.boards, got.closes, got.end] == [s(want, "boards"), s(want, "closes"), s(want, "end")], "\(s(c, "id"))")
        }
    }

    /// What a pass says of itself, whatever a model took it for: without the code, with it, found later, and when nothing but the code was read.
    @Test func nothingWrongIsShownAsSure() throws {
        for c in doc["layouts"]?.items ?? [] {
            var m = FolderMail(id: 1); m.at = try #require(Moment(s(c, "at"))).date(zone); m.text = s(c, "text"); m.place = .inside; m.paper = .shared
            var pass = m; pass.codes = BoardingCode.keep(nil, all(c, "codes"))
            let read = try #require(FolderRead.parsed(c["answer"]?.encoded ?? "", [FolderRead.Piece(mail: m, text: m.text)], zone: zone)), truth = c["truth"]
            for (k, l) in [("plain", read), ("coded", BoardingCode.join(pass, read, beside: [], zone)), ("later", BoardingCode.known([pass], read, zone)), ("alone", BoardingCode.join(pass, [], beside: [], zone))] {
                guard let e = l.first, let leg = Leg.of(e) else { continue }
                let got = ["leaves": String(e.value.dropFirst(11)), "boards": leg.boards, "closes": leg.closes, "lands": leg.end.components(separatedBy: "T").last ?? "", "gate": leg.from.gate, "seat": leg.people.map(\.seat).joined(separator: ", ")]
                #expect((e.doubt == nil ? "sure" : "asks") + got.filter { !$0.value.isEmpty }.keys.sorted().map { " " + $0 }.joined() == s(c["expect"], k), "\(s(c, "id")) \(k)")
                for (x, v) in got where e.doubt == nil && !v.isEmpty { #expect(v == s(truth, x), "\(s(c, "id")) \(k) \(x)") }
            }
        }
    }

    /// A row of labels over a row of times: what the reading leaves without the code of the pass, with it, and when the code is found later.
    @Test func aTableIsReadByItsColumns() throws {
        for c in doc["tables"]?.items ?? [] {
            var m = FolderMail(id: 1); m.at = try #require(Moment(s(c, "at"))).date(zone); m.text = s(c, "text"); m.place = .inside; m.paper = .shared
            var pass = m; pass.codes = BoardingCode.keep(nil, all(c, "codes"))
            let read = try #require(FolderRead.parsed(c["answer"]?.encoded ?? "", [FolderRead.Piece(mail: m, text: m.text)], zone: zone))
            for (k, l) in [("plain", read), ("coded", BoardingCode.join(pass, read, beside: [], zone)), ("later", BoardingCode.known([pass], read, zone))] where !read.isEmpty || k == "coded" {
                let e = try #require(l.first), leg = try #require(Leg.of(e)), day = try #require(FolderCheck.date(e.value)), want = c[k] ?? c["coded"]
                let got = ["value": e.value, "doubt": e.doubt?.rawValue ?? "", "boards": leg.boards, "end": leg.end, "gate": leg.from.gate, "seat": leg.people.map(\.seat).joined(separator: ", "),
                           "check": k == "plain" ? "" : BoardingCode.differs(pass, leg.number, day, zone)]
                for (x, v) in got { #expect(s(want, x) == v, "\(s(c, "id")) \(k) \(x)") }
            }
        }
    }

    @Test func thePassGivesTheCard() throws {
        for c in doc["cases"]?.items ?? [] {
            let id = s(c, "id"), state = try state(c), at = try #require(Moment(s(c, "now"))), now = at.date(zone), want = try #require(c["expect"]), terms = AgreementTerms.of(state.given, mails: state.mails, zone: zone)
            if want["none"] != nil { #expect(!Ahead.of(state, zone).contains { $0.card.past > now }, "\(id): still to come"); continue }
            let card = try #require(FolderTrip.of(state, zone, least: 1).flatMap { MomentCard.of($0, terms, now: now, today: at.day) }, "\(id): no card")
            let leg = try #require(state.given.first { $0.id == card.entryId }.flatMap(Leg.of))
            let has = ["day": card.day.iso, "clock": card.clock, "title": card.title, "zoneId": card.zoneId, "gateLine": card.gateLine, "map": card.map, "booking": card.booking, "doubtful": "\(card.doubtful)", "boarding": "\(card.boarding)", "check": card.check, "both": card.both,
                       "due": Leave.due(card, zone).map { Moment($0, zone).iso } ?? ""]
            for (k, v) in has where want[k] != nil { #expect(k == "gateLine" ? s(want, k).lowercased() == v.lowercased() : s(want, k) == v, "\(id) \(k)") }
            if want["seats"] != nil { #expect(all(want, "seats") == leg.people.map { "\($0.name) \($0.seat)".trimmingCharacters(in: .whitespaces) }, "\(id) seats") }
            if want["people"] != nil { #expect(all(want, "people") == card.people, "\(id) people") }
            // The card of the day comes, and so does the notice of the evening before.
            let day = Day(s(want, "day")) ?? at.day, ahead = Ahead.of(state, zone)
            let say = try #require(Ahead.eveningOf(ahead, day, zone), "\(id): no notice for the day")
            // The notice is of the departure, and knows its name of the time when only boarding was known.
            let bell = try #require(ahead.first { $0.card.role == "departure" })
            if want["notice"] != nil { #expect(s(want, "notice") == bell.card.clock, "\(id) notice") }
            if want["noticeDue"] != nil { #expect(s(want, "noticeDue") == Leave.due(bell.card, zone).map { Moment($0, zone).iso }, "\(id) noticeDue") }
            if want["was"] != nil {
                #expect(s(want, "was") == bell.card.boards.map { Moment($0, zone).iso }, "\(id) was")
                let alone = try #require(Ahead.of(try self.state(.object((c.fields ?? []).filter { $0.key != "mail" && $0.key != "fix" })), zone).first)
                #expect(Ahead.carried(ahead, [alone.key]) == [alone.key, bell.key], "\(id): no second notice")
            }
            if want["evening"] != nil { #expect(s(want, "evening") == "\(say.title)\n\(say.text)", "\(id) evening") }
            if want["head"] != nil { #expect(s(want, "head") == say.head, "\(id) head") }
            if want["bring"] != nil { #expect(all(want, "bring") == card.bring, "\(id) bring") }
            #expect(ahead.contains { $0.card.day == day && now < $0.card.past }, "\(id): not on the list of the day")
        }
    }

    @Test func onlyWhatThePersonBringsOrDoes() {
        for c in doc["bring"]?.items ?? [] { #expect(BringSame.task(s(c, "line")) == s(c, "left")) }
    }

    @Test func theCodeOfAPass() throws {
        for c in doc["codes"]?.items ?? [] {
            let want = try (c["flights"]?.items ?? []).map { f in CodedFlight(name: s(f, "name"), cut: f["cut"]?.flag ?? false, booking: s(f, "booking"), from: s(f, "from"), to: s(f, "to"), number: s(f, "number"), day: try #require(Day(s(f, "day"))), seat: s(f, "seat")) }
            let printed = FolderDates.find(s(c, "text")).compactMap { d in d.year.flatMap { Day(String(format: "%04d-%02d-%02d", $0, d.month, d.day)) } }
            #expect(BoardingCode.of(s(c, "value"), near: try #require(Day(s(c, "near"))), printed: printed) == want, "\(s(c, "why"))")
        }
        let codes = (doc["codes"]?.items ?? []).map { s($0, "value") }, kept = BoardingCode.keep(nil, codes)
        #expect(kept?.count == 14 && BoardingCode.keep(kept, codes) == nil && BoardingCode.keep(nil, ["https://tickets.example/M1"]) == nil)
    }

    @Test func namesAndTownsAsPeopleWriteThem() {
        for p in doc["names"]?.items ?? [] { let l = (p.items ?? []).compactMap(\.word); #expect(Riders.shown(l[0]) == l[1]) }
        for p in doc["towns"]?.items ?? [] { let l = (p.items ?? []).compactMap(\.word); #expect(Riders.town(l[0]) == l[1]) }
        for c in doc["once"]?.items ?? [] { #expect(Riders.names(all(c, "names")) == all(c, "one")) }
    }

    @Test func theMapLooksForTheAirport() {
        for c in doc["stops"]?.items ?? [] { #expect(TripFrame.stop(s(c, "type"), TripSpot(name: s(c, "name"), code: s(c, "code"), terminal: s(c, "terminal"))) == s(c, "map")) }
    }

    @Test func aTripIsNamedAfterWhereThePersonStays() throws {
        for c in doc["frames"]?.items ?? [] {
            let books = (c["bookings"]?.items ?? []).map { b in
                TripBooking(id: b["id"]?.count ?? 0, leg: Leg(type: s(b, "type"), from: TripSpot(name: s(b, "from")), to: TripSpot(name: s(b, "to")), end: s(b, "end")), start: s(b, "start"), mail: Day("2026-12-01"))
            }
            #expect(TripFrame.of(TripData(), books, line: "", calendar: [], today: try #require(Day(s(c, "today")))).towns == all(c, "towns"), "\(s(c, "id"))")
        }
    }
}
