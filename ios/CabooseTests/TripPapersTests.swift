import Foundation
import Testing
@testable import Caboose

/// Bookings read from a paper or a mail, the papers, terminals and doubts of trips.json, which the Android app reads too.
struct TripPapersTests {
    let doc: JSON, zone = TimeZone(identifier: "Europe/Berlin")!
    init() throws { doc = try #require(try vectors("trips")) }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.text ?? "" }
    func b(_ j: JSON?, _ k: String) -> Bool { j?[k]?.flag ?? false }
    func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }

    func row(_ c: JSON) -> FolderMail {
        let at = When.date(s(c, "at")) ?? .distantPast
        var m: FolderMail
        if b(c, "added") { m = FolderPapers.added(.camera, "Screenshot", nil, now: at, text: s(c, "text")) } else {
            m = FolderMail(); m.box = 1; m.uid = 1; m.sender = "trips@nordvind.example"; m.name = "Nordvind Air"; m.subject = "Your booking"; m.at = at; m.text = s(c, "text"); m.place = .inside; m.read = true
        }
        m.id = 1
        return m
    }
    func plans(_ c: JSON) throws -> [FolderEntry] {
        let r = row(c), raw = JSON.obj(("entries", .array(list(c, "entries").map { e in .object((e.fields ?? []) + [.init("mail", .string("1"))]) }))).encoded
        return try #require(FolderRead.parsed(raw, [.init(mail: r, text: r.text)], zone: zone)).filter { $0.kind == .plan }
    }

    @Test func eachBookingOfAPaperIsKeptOnce() throws {
        let cases = list(doc, "papers")
        #expect(cases.count >= 3)
        for c in cases {
            let got = try plans(c), want = list(c, "expect"), id = s(c, "id")
            #expect(want.map { "\(s($0, "start")) \(s($0, "check"))" } == got.map { "\($0.value) \($0.doubt?.rawValue ?? "")" }, "\(id)")
            for (w, e) in zip(want, got) {
                #expect(Leg.of(e)?.from.terminal == s(w, "terminal"), "\(id) \(e.value) terminal")
                #expect(PlanCheck.dayIn(e.value, s(c, "text")) == b(w, "day_named"), "\(id) \(e.value) day")
            }
        }
    }

    @Test func aPaperGoesInWithTheDayItWasAddedAndNoOtherDay() {
        for c in list(doc, "papers") {
            let r = row(c), text = FolderRead.input("Trip", [.init(mail: r, text: r.text)], zone: zone)
            let head = text.components(separatedBy: "\n").prefix { $0 != "---" }
            #expect(head.contains(s(c, "header")), "\(s(c, "id")): \(head)")
            #expect(head.contains { $0.hasPrefix("date: ") } == !b(c, "added"), "\(s(c, "id"))")
        }
        #expect(FolderRead.entries("English").contains("The day on which the person added a paper is never the day of a booking, a journey or a stay."))
    }

    @Test func aTerminalIsReadWithoutItsWord() throws {
        for pair in doc["terminals"]?.items ?? [] {
            let written = pair.items?[0].text ?? "", want = pair.items?[1].text ?? ""
            var e = FolderEntry(kind: .plan, quote: "", mail: 1, at: .now)
            e.plan = Leg(type: Leg.flight, from: TripSpot(name: "Kornmark", terminal: written)).text
            let leg = try #require(Leg.of(e))
            #expect(leg.from.terminal == want, "\(written)")
            if !want.isEmpty { #expect(leg.line("2026-12-21T11:15").contains("terminal \(want)"), "\(leg.line("2026-12-21T11:15"))") }
        }
    }

    @Test func aDoubtNamesItsSource() {
        for c in list(doc, "doubts") { #expect(FolderWords.compare(s(c, "source"), dayless: b(c, "dayless")) == s(c, "expect"), "\(c.encoded)") }
    }

    @Test func theFolderNamesTheSourceOfAnEntryAndWhetherItsDayStandsThere() throws {
        let c = try #require(list(doc, "papers").first { s($0, "id") == "a-pass-without-a-day" })
        let p = row(c)
        var e = try #require(try plans(c).first); e.id = 7
        var mail = FolderMail(); mail.id = 2; mail.box = 1; mail.uid = 1; mail.sender = "trips@nordvind.example"; mail.subject = "Your booking"; mail.at = p.at
        mail.text = "Your flight NV418 leaves on Mon 21 Dec 2026 at 11:15."; mail.place = .inside; mail.read = true
        let state = FolderState([p, mail], [e], zone: zone)
        #expect(state.from(e) == "paper"); #expect(state.dayless(e))
        var fromMail = e; fromMail.id = 8; fromMail.mail = 2; fromMail.value = "2026-12-21T11:15"
        let other = FolderState([p, mail], [fromMail], zone: zone)
        #expect(other.from(fromMail) == "mail"); #expect(!other.dayless(fromMail))
        var letter = fromMail; letter.mail = -1
        #expect(other.from(letter) == "letter")
    }
}
