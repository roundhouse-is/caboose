import Foundation
import Testing
@testable import Caboose

/// The shared cases of parcels.json, read exactly as the Android app reads them. All data is invented.
struct ParcelRulesTests {
    private let zone = TimeZone(identifier: "Europe/Berlin")!
    private func each(_ k: String, _ body: (JSON, String) throws -> Void) throws {
        let l = try #require(try vectors("parcels")[k]?.items)
        #expect(!l.isEmpty)
        for c in l { try body(c, "\(k): \(c["name"]?.text ?? "")") }
    }
    static func services() throws -> [ParcelService] {
        (try vectors("parcels")["services"]?.items ?? []).map { s in
            ParcelService(name: s["name"]?.text ?? "", aliases: (s["aliases"]?.items ?? []).compactMap(\.text), hosts: (s["hosts"]?.items ?? []).compactMap(\.text), days: s["days"]?.count ?? 0, unit: s["unit"]?.text ?? "days", market: s["market"]?.flag ?? false)
        }
    }
    nonisolated private func s(_ o: JSON?, _ k: String, _ none: String = "") -> String { let t = o?[k]?.word ?? ""; return t.isEmpty ? none : t }
    nonisolated private func b(_ o: JSON, _ k: String) -> Bool { o[k]?.flag ?? false }
    private func moment(_ t: String) throws -> Moment { Moment(try #require(Day(String(t.prefix(10)))), try #require(ActionRules.parseMinute(String(t.suffix(5))))) }
    private func ms(_ t: String) throws -> Int { Int(try moment(t).date(zone).timeIntervalSince1970 * 1000) }
    private func week(_ k: String) throws -> [String] { k == "all" ? Array(repeating: "00:00-23:59", count: 7) : k != "week" ? [] : (try vectors("parcels")["week"]?.items ?? []).compactMap(\.text) }

    @Test func bothPhonesAskTheSame() throws { #expect(try vectors("parcels")["ask"]?.text == ParcelRead.ask && vectors("parcels")["check"]?.text == ParcelRead.check) }

    @Test func theLastDayFollowsTheTable() throws {
        let services = try Self.services()
        try each("days") { c, n in
            let u = ParcelDays.of(try #require(Day(s(c, "mail"))), words: s(c, "words"), date: s(c, "date"), n: Int(s(c, "count")) ?? 0, service: services.first { $0.name == s(c, "service") }, clock: try #require(ActionRules.parseMinute(s(c, "time", "09:00"))))
            #expect([u.day, u.basis] == [s(c, "day"), s(c, "basis")], "\(n)")
            if c["said"] != nil { #expect(u.words == s(c, "said"), "\(n)") }
        }
    }
    @Test func twoMailsAgreeOnOneDay() throws {
        try each("join") { c, n in
            func k(_ o: JSON?) -> ParcelUntil { ParcelUntil(day: s(o, "day"), basis: s(o, "basis"), at: Int(s(o, "at")) ?? 0) }
            for r in [ParcelDays.join(k(c["a"]), k(c["b"])), ParcelDays.join(k(c["b"]), k(c["a"]))] { #expect([r.day, r.basis] == [s(c, "day"), s(c, "basis")], "\(n)") }
        }
    }
    @Test func whatIsKeptOfAnAnswerStandsInTheMail() throws {
        let services = try Self.services()
        try each("read") { c, n in
            let p = ParcelRead.accept(s(c, "text"), sender: s(c, "from"), at: try ms(s(c, "mail") + "T09:00"), try #require(c["answer"]), zone: zone, services: services, twice: b(c, "twice"))
            guard let want = c["want"]?.fields else { #expect(p == nil, "\(n)"); return }
            let got = ["state": p?.state, "kind": p?.kind, "carrier": p?.carrier, "number": p?.number, "shop": p?.shop, "place": p?.place, "street": p?.street, "town": p?.town, "day": p?.until.day, "basis": p?.until.basis, "code": p?.code, "bring": p?.bring, "for": p?.forName, "asks": p?.asks, "news": p?.news, "written": p?.written, "said": p?.until.words]
            for f in want { if f.key == "hours" { #expect(p?.hours == f.value.items?.compactMap(\.text), "\(n)") } else { #expect(got[f.key] == f.value.word, "\(n) \(f.key)") } }
        }
    }
    @Test func whoSentItDecidesHowMuchIsBelieved() throws {
        try each("trust") { c, n in
            #expect(ParcelTrust.of(failed: b(c, "failed"), proven: b(c, "proven"), known: b(c, "known"), ours: b(c, "ours"), relay: b(c, "relay"), relayProven: b(c, "relayProven"), fits: b(c, "fits"), poses: b(c, "poses"), silent: b(c, "silent"), asks: s(c, "asks")) == s(c, "want"), "\(n)")
        }
    }
    @Test func eachMomentHasItsWordsAndItsNotices() throws {
        try each("plan") { c, n in
            var p = Parcel()
            let mail = try ms(s(c, "mail", "2027-01-07T09:00"))
            p.id = "p"; p.carrier = "Parcelway"; p.number = s(c, "number", "551200987705"); p.kind = s(c, "kind", "shop"); p.place = s(c, "place", "Kiosk Lindenblatt"); p.until = ParcelUntil(day: s(c, "day"), basis: s(c, "basis"), at: mail, words: s(c, "said"))
            p.hours = try week(s(c, "hours")); p.real = b(c, "real"); p.news = s(c, "news"); p.trust = s(c, "trust", "checked"); p.state = s(c, "state", "waiting"); p.mails = [ParcelMail(at: mail)]
            let now = try moment(s(c, "now")), region = s(c, "region"), phase = ParcelPlan.phase(p, now, region, zone)
            #expect(phase == s(c, "phase"), "\(n)")
            #expect((phase == ParcelPlan.last) == b(c, "count"), "\(n)")
            #expect(ParcelPlan.title(p, phase) == s(c, "title"), "\(n)")
            #expect(ParcelPlan.detail(p, now, region, zone) == s(c, "detail"), "\(n)")
            let l = [ParcelPlan.gone, ParcelPlan.ask].contains(phase) ? [] : ParcelPlan.notices(p, region, zone).filter { $0.at.date(zone) >= now.date(zone) - 60 }.map { "\($0.kind) \($0.at.iso)" }
            #expect(l == (c["notices"]?.items ?? []).compactMap(\.text), "\(n)")
        }
    }
    @Test func aNoticeSaysWhereOnlyWhenThePhoneIsOpen() throws {
        try each("words") { c, n in
            let at = try ms("2027-01-07T09:00")
            var p = Parcel()
            p.carrier = "Parcelway"; p.number = "551200987705"; p.place = "Kiosk Lindenblatt"; p.until = s(c, "basis") == "none" ? ParcelUntil(at: at, words: s(c, "said")) : ParcelUntil(day: "2027-01-13", basis: "counted", at: at)
            p.hours = try week(s(c, "hours", "week")); p.bring = "Bitte bringen Sie Ihren Personalausweis mit."; p.mails = [ParcelMail(at: at)]
            let w = ParcelPlan.said(p, try moment(s(c, "now")), "", zone)
            #expect([w.title, w.text, w.lockedTitle, w.lockedText] == ["title", "text", "lockedTitle", "lockedText"].map { s(c, $0) }, "\(n) \(s(c, "notice"))")
        }
    }
    @Test func oneAnswerMayCarrySeveralParcelsInAFixedOrder() throws {
        let services = try Self.services()
        try each("readAll") { c, n in
            let a = try #require(c["answer"])
            let l = ParcelRead.acceptAll(s(c, "text"), sender: s(c, "from"), at: try ms(s(c, "mail") + "T09:00"), a, zone: zone, services: services, twice: b(c, "twice"))
            let want = try #require(c["want"]?.items)
            #expect(l.count == want.count, "\(n)")
            if c["closes"] != nil { #expect(ParcelRead.closes(a) == b(c, "closes"), "\(n) closes") }
            if c["waits"] != nil { #expect(ParcelRead.waits(a) == b(c, "waits"), "\(n) waits") }
            if c["said"] != nil { #expect(ParcelRead.said(a) == s(c, "said"), "\(n) said") }
            for (w, p) in zip(want, l) {
                let got = ["state": p.state, "kind": p.kind, "carrier": p.carrier, "number": p.number, "shop": p.shop, "place": p.place,
                           "day": p.until.day, "basis": p.until.basis, "code": p.code, "news": p.news]
                for f in w.fields ?? [] { #expect(got[f.key] == f.value.word, "\(n) \(f.key)") }
            }
        }
    }
    @Test func equalEntriesTieBreakOnExtractedOrder() throws {
        let services = try Self.services()
        let text = "Your parcel is ready at Kiosk Lindenblatt. Orders ORD-2 and ORD-1."
        let a = try #require(JSON.parse(#"{"parcels":[{"waits":"yes","words":"is ready at Kiosk Lindenblatt","kind":"shop","carrier":"Parcelway","order":"ORD-2","shop":"Voltwerk","place":{"name":"Kiosk Lindenblatt"}},{"waits":"yes","words":"is ready at Kiosk Lindenblatt","kind":"shop","carrier":"Parcelway","order":"ORD-1","shop":"Voltwerk","place":{"name":"Kiosk Lindenblatt"}}]}"#))
        let l = ParcelRead.acceptEntries(text, sender: "info@parcelway.example", at: try ms("2027-01-07T09:00"), a, zone: zone, services: services)
        #expect(l.count == 1 && l[0].order == "ORD-1")
    }
    @Test func oneParcelIsOneRecord() throws {
        try each("merge") { c, n in
            var at = 0
            func one(_ o: JSON?, id: String = "") -> Parcel {
                at += 1
                var p = Parcel()
                p.id = id; p.carrier = "Parcelway"; p.number = s(o, "number"); p.shop = s(o, "shop"); p.place = s(o, "place"); p.code = s(o, "code"); p.until = ParcelUntil(day: s(o, "day"), basis: s(o, "basis", "none"), at: at * 1000); p.trust = s(o, "trust", "checked"); p.state = s(o, "state", "waiting")
                p.stateAt = at * 1000; p.mine = o.map { b($0, "mine") } ?? false; p.real = o.map { b($0, "real") } ?? false; p.news = s(o, "news"); p.asks = s(o, "asks"); p.mails = [ParcelMail(messageId: "<\(at)@x>", at: at * 1000, sender: s(o, "sender", "info@parcelway.example"))]
                return p
            }
            let first = c["first"]?.fields == nil ? [] : [one(c["first"], id: "1")], all = ParcelJoin.add(first, one(c["then"])) { "2" }
            #expect("\(all.count)" == s(c, "records"), "\(n)")
            if all.count == 1 { if c["day"] != nil { #expect(all[0].until.day == s(c, "day"), "\(n)") }; #expect(all[0].state == s(c, "state"), "\(n)")
                if c["news"] != nil { #expect(all[0].news == s(c, "news"), "\(n)") }; if c["real"] != nil { #expect(all[0].real == b(c, "real"), "\(n)") } }
        }
    }
    @Test func aSenderCountsByTheDomainThatIsHis() throws {
        let l = try #require(try vectors("parcels")["senders"]?.items)
        #expect(!l.isEmpty)
        for c in l { #expect(ParcelServices.of(host: s(c, "host"))?.name ?? "" == s(c, "name"), "\(s(c, "host"))") }
    }
    @Test func aPictureDoesNotLeadToAnotherHostByItself() throws {
        try each("follow") { c, n in #expect(ParcelLink.follows(s(c, "from"), s(c, "to"), tapped: b(c, "tapped")) == b(c, "want"), "\(n)") }
    }
}
