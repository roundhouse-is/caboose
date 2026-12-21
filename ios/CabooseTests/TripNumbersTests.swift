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
            var f = FolderMail(id: m["id"]?.count ?? 0, box: 1, uid: m["id"]?.count ?? 0, sender: s(m, "sender"), name: s(m, "name"), subject: "Booking", at: at(s(m, "at")), text: "")
            f.place = .inside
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

    @Test func eachDayShowsWhatTheCaseSays() throws {
        let t = doc["trip"], mails = mails(t)
        let plans = (t?["plans"]?.items ?? []).map { p in
            var e = FolderEntry(kind: .plan, value: s(p, "start"), quote: s(p, "start"), mail: p["mail"]?.count ?? 0, at: when(mails, p))
            e.id = p["id"]?.count ?? 0
            e.plan = Leg(text: p["leg"]?.encoded ?? "")?.text
            return e
        }
        let state = FolderState(mails, plans + numbers(t, mails), zone: zone)
        let trip = try #require(FolderTrip.of(state, zone))
        for d in doc["days"]?.items ?? [] {
            let today = s(d, "today"), n = TripNumbers.of(state, trip, today: try #require(Day(today)))
            let groups = d["groups"]?.items ?? []
            #expect(groups.map { s($0, "title") } == n.groups.map(\.title), "\(today) titles")
            for (w, g) in zip(groups, n.groups) {
                #expect(s(w, "line") == g.line, "\(today) \(g.title) line")
                #expect(want(w["shown"]) == rows(g.shown), "\(today) \(g.title) shown")
                #expect(want(w["rest"]) == rows(g.rest), "\(today) \(g.title) rest")
                #expect(s(w, "more") == g.more, "\(today) \(g.title) more")
            }
            #expect((d["over"]?.items ?? []).map { $0.word ?? "" } == n.over.map(\.title), "\(today) over")
            let loose = d["loose"]
            #expect(want(loose?["rows"]) == rows(n.loose?.shown ?? []), "\(today) loose")
            #expect(n.loose?.title == TripNumbers.looseTitle, "\(today) loose title")
            #expect(n.loose?.line == s(loose, "line"), "\(today) loose line")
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
