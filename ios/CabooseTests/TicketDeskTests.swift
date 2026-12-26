import Foundation
import Testing
@testable import Caboose

/// Which ticket belongs to the next booking, from the cases of day in boarding-passes.json, read by Android too, and I have one from the store
/// to the page and Your turn. No failure text has a code.
struct TicketDeskTests {
    let doc: JSON
    let zone = TimeZone(identifier: "Europe/Berlin")!
    init() throws { doc = try vectors("boarding-passes") }

    private func list(_ j: JSON?, _ k: String) -> [JSON] { j?[k]?.items ?? [] }
    private func words(_ j: JSON?, _ k: String) -> [String]? { j?[k]?.items?.compactMap(\.word) }

    private struct Shown { let card: MomentCard.Card?, desk: TicketDesk }

    private func shown(_ c: JSON, only: Set<Int>? = nil) throws -> Shown {
        let folder = c["folder"]?.word.flatMap { doc["folders"]?[$0] }
        func part(_ k: String) -> JSON? { c[k] ?? folder?[k] }
        let mails = try (part("mails")?.items ?? []).map { m in
            let at = try #require(When.date(m["at"]?.word ?? ""))
            var o = FolderMail(id: m["id"]?.count ?? 0, box: 0, uid: 0, sender: "", subject: m["subject"]?.word ?? "", at: at, text: m["subject"]?.word ?? "", place: .inside, read: true, readAt: at,
                               paper: FolderPaper(rawValue: m["paper"]?.word ?? ""), filed: at)
            o.part = m["part"]?.count
            return o
        }
        let entries = try (part("entries")?.items ?? []).map { e in
            var o = FolderEntry(id: e["id"]?.count ?? 0, kind: try #require(FolderEntry.Kind(rawValue: e["kind"]?.word ?? "")), words: e["words"]?.word ?? "", value: e["value"]?.word ?? "", quote: e["words"]?.word ?? "",
                                mail: e["mail"]?.count ?? 0, at: try #require(When.date(e["at"]?.word ?? "")), plan: e["leg"]?.encoded ?? "")
            o.replaced = e["by"]?.count
            if e["doubtful"] != nil { o.doubt = .compare }
            if e["gone"] != nil { o.fix = .gone }
            if e["confirmed"] != nil { o.confirmed = true }
            return o
        }
        var codes: [Int: [DetectedCode]] = [:]
        for f in part("codes")?.fields ?? [] {
            guard let id = Int(f.key), only?.contains(id) ?? true else { continue }
            codes[id] = (f.value.items ?? []).map { DetectedCode(page: $0["page"]?.count ?? 0, format: $0["format"]?.word ?? "", value: $0["value"]?.word ?? "", cropPath: "", blurry: false) }
        }
        let now = try #require(When.date(c["now"]?.word ?? "")), today = Day(now, zone)
        let state = FolderState(mails, entries, zone: zone), trip = try #require(state.dayTrip), terms = AgreementTerms.of(state.given, mails: mails, zone: zone)
        let same = Dictionary(list(c, "same").map { (BringLines.key($0["a"]?.word ?? "", $0["b"]?.word ?? ""), $0["same"]?.flag) }) { a, _ in a }
        return Shown(card: MomentCard.of(trip, terms, now: now, today: today),
                     desk: TicketDesk(state, codes: codes, trip: trip, frame: state.frame(TripData(), line: "", today: today), terms: terms, now: now, today: today, lost: Set(list(c, "lost").compactMap(\.count))) { a, b in same[BringLines.key(a, b)] ?? nil })
    }

    @Test func eachCaseOfTheDay() throws {
        let cases = list(doc, "day")
        #expect(cases.count >= 20)
        for c in cases {
            let id = try #require(c["id"]?.word), s = try shown(c), deck = s.desk.deck, all = deck.passes.map(\.value)
            /// The places of codes in the deck, so that a failure names no code.
            func places(_ codes: [String]) -> [Int] { codes.map { all.firstIndex(of: $0) ?? -1 } }
            if let want = c["tickets"]?.items {
                // Values of their own, since a failure prints all that an expectation reads.
                let count = all.count
                #expect(count == want.count, "\(id) tickets")
                for (i, (got, w)) in zip(deck.passes, want).enumerated() {
                    let at = "\(id)[\(i)]"
                    let paper = got.paperId, name = got.name, rides = got.rides.map(\.said), seats = got.rides.map(\.seats), uncovered = got.uncovered, party = got.party, bring = got.bring, order = got.order, over = got.over, doubtful = got.doubtful, link = got.link, times = got.rides.map(got.time)
                    #expect(paper == w["paper"]?.count, "\(at) paper")
                    if let n = w["name"]?.word { #expect(name == n, "\(at) name") }
                    if let r = words(w, "rides") { #expect(rides == r, "\(at) rides") }
                    if let r = words(w, "seats") { #expect(seats == r, "\(at) seats") }
                    if let r = words(w, "uncovered") { #expect(uncovered == r, "\(at) uncovered") }
                    if let r = w["party"]?.word { #expect(party == r, "\(at) party") }
                    if let r = words(w, "bring") { #expect(bring == r, "\(at) bring") }
                    if let r = w["order"]?.word { #expect(order == r, "\(at) order") }
                    if let r = w["over"]?.word { #expect(over == When.date(r), "\(at) over") }
                    if let r = words(w, "times") { #expect(times == r, "\(at) times") }
                    if let r = w["doubtful"]?.flag { #expect(doubtful == r, "\(at) doubtful") }
                    if let r = w["says"]?.word { let says = TicketDesk.says(got); #expect(says == r, "\(at) says") }
                    if let r = w["link"]?.flag { #expect(link == r, "\(at) link") }
                }
            }
            if let first = c["first"]?.count { let got = deck.initialIndex; #expect(got == first, "\(id) first") }
            let on = s.desk.on(s.card), rest = s.desk.without(on)
            if let want = words(c, "card") { let a = places(on.map(\.value)), b = places(want); #expect(a == b, "\(id) card") }
            if let want = words(c, "below") { let a = places(rest.visible ? rest.passes.map(\.value) : []), b = places(want); #expect(a == b, "\(id) below") }
            if let want = c["compare"]?.items?.map(\.flag) {
                let card = try #require(s.card), got = on.map { TicketDesk.compare(card, $0) }
                #expect(got == want, "\(id) compare")
            }
            if let want = words(c, "say") { let card = try #require(s.card), got = on.map { TicketDesk.says($0, on: card.sources) }; #expect(got == want, "\(id) say") }
            if let want = words(c, "lines") {
                let card = try #require(s.card), first = try #require(on.first), n = try #require(TicketDesk.notes(first, on: card.sources).first?.note)
                #expect(n.lines == want, "\(id) lines")
                #expect(n.choices.map(\.label) == words(c, "choices"), "\(id) choices")
            }
            if let b = c["button"]?.word { let card = try #require(s.card); #expect(TicketDesk.button(card) == b, "\(id) button") }
            if let w = c["spoken"]?.word {
                let card = try #require(s.card), said = on.first.map { TicketDesk.spoken(card, $0) }
                #expect(said == w, "\(id) spoken")
            }
        }
    }

    /// Numbers that are the same in every run.
    private struct Dice {
        var x: UInt64 = 95
        mutating func roll(_ n: Int) -> Int { x = x &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407; return Int((x >> 33) % UInt64(n)) }
    }

    /// Small papers of 1 to 3 rides, 1 or 2 people and 1 to 4 codes, with one ride that was moved, cancelled, read with doubt, left out as a
    /// repeat of the mail, or taken out, or with an entry for each person of a ride. Some papers are no ticket: the booking that they are for
    /// is no ride, and stands in the paper or in its mail. Others have such a booking beside their rides, with the last of several codes for
    /// it: "beside", or "own" when only their mail gave the rides. What each code is for is fixed when the paper is made, and a ticket that
    /// names a train or a person has to name those.
    @Test func aCodeThatNamesSomethingNamesTheRightOne() throws {
        typealias Way = (Int) -> (rides: Set<Int>, people: [Int])
        var dice = Dice(), wrong: [String] = [], named = Set<String>()
        let names = ["Mara Beispiel", "Jonas Beispiel"]
        for round in 0..<1000 {
            let rides = 1 + dice.roll(3), people = 1 + dice.roll(2), codes = 1 + dice.roll(4), at = dice.roll(rides), words = dice.roll(2) == 0
            let change = ["none", "moved", "cancelled", "doubtful", "repeat", "gone", "each", "voucher", "voucher of the mail", "beside", "own"][dice.roll(11)], later = ["07:10", "11:20", "15:30"][dice.roll(3)]
            if change == "gone", rides == 1 { continue }
            let kind = ["stay", "car", "table", "other"][dice.roll(4)], none = change.hasPrefix("voucher"), day = 9 + dice.roll(2)
            let more = change == "beside" || change == "own", rail = more && codes > 1 ? codes - 1 : codes
            let every = Set(0..<rides), all = Array(0..<people)
            var ways: [Way] = []
            if rail == 1 { ways.append { _ in (every, all) } }
            if rail > 1, rail == rides { ways.append { ([$0], all) } }
            if rail > 1, rail == people { ways.append { (every, [$0]) } }
            if rides > 1, people > 1, rail == rides * people { ways.append { ([$0 / people], [$0 % people]) }; ways.append { ([$0 % rides], [$0 / rides]) } }
            let way = none || ways.isEmpty ? nil : ways[dice.roll(ways.count)]
            func ride(_ id: Int, _ i: Int, _ mail: Int, _ day: String, _ clock: String, seats: Bool, more: String = "", leg: String = "", who: [Int]? = nil) -> String {
                let l = (who ?? all).map { #"{"name":"\#(names[$0])","seat":"\#(i + 1)/\#($0 + 1)"}"# }.joined(separator: ",")
                return #"{"id":\#(id),"kind":"plan","mail":\#(mail),"at":"\#(day)","value":"2027-02-09T\#(clock)","words":"Train"\#(more),"leg":{"type":"train","number":"R \#(i + 1)","from":{"name":"Town \#(i)","zone":"Europe/Berlin"},"to":{"name":"Town \#(i + 1)","zone":"Europe/Berlin"}\#(leg)"#
                    + (seats ? #","people":[\#(l)]"# : "") + "}}"
            }
            let clocks = (0..<rides).map { String(format: "%02d:00", 8 + 2 * $0) }, first = "2026-12-22T09:00:01Z", then = "2027-01-10T09:00:01Z"
            let mark = ["moved": #","by":50"#, "cancelled": #","by":50"#, "doubtful": #","doubtful":true"#, "gone": #","gone":true"#][change] ?? ""
            var entries = change == "each" ? (0..<rides).flatMap { i in all.map { ride(10 + i + 20 * $0, i, 1, first, clocks[i], seats: true, who: [$0]) } }
                : (0..<rides).map { ride(10 + $0, $0, none || change == "own" || $0 == at && change == "repeat" ? 5 : 1, first, clocks[$0], seats: true, more: $0 == at ? mark : "") }
            if none || more {
                entries.append(#"{"id":60,"kind":"plan","mail":\#(change == "voucher of the mail" ? 5 : 1),"at":"\#(first)","value":"2027-02-\#(String(format: "%02d", day))T15:00","words":"Booked","leg":{"type":"\#(kind)","name":"Beispiel","from":{"name":"Town \#(rides)","zone":"Europe/Berlin"}}}"#)
            }
            if change == "moved" { entries.append(ride(50, at, 3, then, later, seats: false)) }
            if change == "cancelled" { entries.append(ride(50, at, 3, then, clocks[at], seats: false, leg: #","cancelled":true"#)) }
            let subject = words && none ? "Voucher for \(day) February 2027, 15:00" : words ? "Ticket for 9 February 2027, \(clocks.joined(separator: ", "))" : "Ticket"
            let l = (0..<codes).map { #"{"page":0,"format":"QR","value":"TEST-\#($0)"}"# }.joined(separator: ",")
            let c = try #require(JSON.parse(#"{"folder":"none","now":"2027-02-09T04:00:00Z","mails":[{"id":5,"paper":"","place":"in","at":"2026-12-22T09:00:00Z","subject":"Booking"},{"id":1,"paper":"mail","part":5,"place":"in","at":"2026-12-22T09:00:00Z","subject":"\#(subject)"},{"id":3,"paper":"","place":"in","at":"2027-01-10T09:00:00Z","subject":"News"}],"#
                + #""entries":[\#(entries.joined(separator: ","))],"codes":{"1":[\#(l)]}}"#))
            let told = "\(round): \(rides) rides, \(people) people, \(codes) codes, ride \(at) \(change)\(words ? ", with words" : "")"
            let got = try Dictionary(uniqueKeysWithValues: shown(c).desk.deck.passes.map { (Int($0.id.split(separator: ":").last ?? "") ?? -1, $0) })
            let over: Set<Int> = change == "cancelled" || change == "gone" ? [at] : []
            for i in 0..<codes {
                let want = i < rail ? way?(i) : (rides: [], people: [])
                // The voucher that says itself what it is for is no ticket. The other one may be there and names nothing.
                if none, got[i].map({ change != "voucher" && $0.unsure && $0.rides.isEmpty && $0.who.isEmpty }) ?? true { continue }
                // Without the words nothing says that the paper is for the rides of its mail as well.
                if change == "own", !words {
                    if got[i] != nil { wrong.append("\(told): code \(i) is there") }
                    continue
                }
                guard let t = got[i] else {
                    if !(want?.rides ?? every).subtracting(over).isEmpty { wrong.append("\(told): code \(i) is not there") }
                    continue
                }
                let said = Set(t.rides.map { $0.entry == 50 ? at : ($0.entry - 10) % 20 })
                if said.isEmpty, t.who.isEmpty {
                    if !t.unsure { wrong.append("\(told): code \(i) names nothing and does not say so") }
                    continue
                }
                named.insert(change)
                if want == nil || said != want?.rides.subtracting(over) || t.who != want?.people.map({ names[$0] }).joined(separator: ", ") { wrong.append("\(told): code \(i) names rides \(said.sorted()) and \(t.who)") }
            }
        }
        let some = wrong.prefix(20).joined(separator: "\n")
        #expect(some.isEmpty)
        #expect(named.count == 9, "each kind of paper names something")
    }

    @Test func aWebLinkIsKnownByItsStart() {
        let cases = list(doc, "links")
        #expect(!cases.isEmpty)
        for c in cases { let link = TravelCodeFilter.isLink(c["value"]?.word ?? ""); #expect(link == c["link"]?.flag, "\(c["id"]?.word ?? "")") }
    }

    @Test func aTicketKeepsItsIdWhenAnotherComesBeforeIt() throws {
        let c = try #require(list(doc, "day").first { $0["id"]?.word == "a-new-ticket-goes-before-the-old-one" })
        let both = try shown(c).desk.deck.passes, alone = try #require(shown(c, only: [1]).desk.deck.passes.first).id
        let ids = both.map(\.id), clean = both.allSatisfy { !$0.id.contains($0.value) }
        #expect(ids.firstIndex(of: alone) == 1, "the place changed")
        #expect(Set(ids).count == 2, "two codes have two ids")
        #expect(clean, "an id has nothing of the code")
    }

    @MainActor @Test func iHaveOneEndsTheStepAndTheSentenceAndUndoBringsBothBack() throws {
        let store = try Store.temporary(), app = AppModel(store: store, defaults: UserDefaults(suiteName: "have-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        let desk = ActionsDesk(laterStore: LaterStore(defaults: UserDefaults(suiteName: "have-later-\(UUID().uuidString)")!))
        let at = Date(timeIntervalSince1970: 1_700_000_000), today = Day("2027-02-09")!, cover = "The ticket is not valid on this section.", start = "2027-02-09T18:09"
        let f = Folder(name: "Trip", at: at)
        f.given = "Trip"; f.state = .kept; f.kindName = Folder.tripKind; f.said = Folder.none
        store.context.insert(f)
        var p = FolderPapers.added(.shared, "way-out.pdf", nil, now: at, text: "Ticket")
        p.id = f.numbered(); p.place = .inside; p.read = true; p.readAt = at
        var leg = Leg(type: Leg.train, number: "RE96", booking: "700100200300", from: TripSpot(name: "Nordhafen Hbf"), to: TripSpot(name: "Tindvik"), end: "2027-02-09T20:47")
        leg.notCovered = true; leg.coverQuote = cover
        func step(_ label: String, _ words: String, _ plan: String) -> FolderEntry {
            var e = FolderEntry(id: f.numbered(), kind: .step, label: label, words: words, quote: cover, mail: p.id, at: at); e.yours = true; e.plan = plan; return e
        }
        let step1 = "Get a ticket for the 18:09 train to Tindvik"
        f.mails = [p]
        f.entries = [
            FolderEntry(id: f.numbered(), kind: .plan, words: "Train to Tindvik", value: start, quote: cover, mail: p.id, at: at, plan: leg.text),
            step(CoverPart.label, leg.coverStep(start), CoverPart(start: start, from: "Nordhafen Hbf", to: "Tindvik").text), step("", "Print the ticket", ""),
        ]
        try store.context.save()
        func state() throws -> FolderState { let g = try #require(store.folder(f.id)); return FolderState(g.mails, g.entries, zone: zone) }
        func line() throws -> String { try #require(state().dayTrip?.stops.first).coverLine }
        func rows() -> [ActionRow] { desk.board(store: store, folders: app.folders, timetable: nil, chats: [], today: today, zone: zone).sections.flatMap(\.rows) }
        let want = [step1: "I have one", "Print the ticket": "Done"], sentence = "This ticket does not cover the 18:09 train to Tindvik. You need another one."

        #expect(try Dictionary(uniqueKeysWithValues: state().openSteps.map { ($0.words, CoverPart.button($0)) }) == want)
        #expect(Dictionary(uniqueKeysWithValues: rows().map { ($0.title, $0.button) }) == want)
        #expect(try line() == sentence)

        let row = try #require(rows().first { $0.title == step1 })
        let undo = try #require(desk.done(row, store: store, folders: app.folders, today: today))
        #expect(try state().openSteps.map(\.words) == ["Print the ticket"])
        #expect(try line().isEmpty)

        undo()
        #expect(try Set(state().openSteps.map(\.words)) == [step1, "Print the ticket"])
        #expect(try line() == sentence)
    }
}
