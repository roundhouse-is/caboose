import Foundation
import Testing
@testable import Caboose

/// A paper or mail with a booking outside the trip's frame waits under Not sure about, and a paper is named by its title.
@MainActor struct TripOutsideTests {
    private let zone = TimeZone(identifier: "Europe/Berlin")!
    private func date(_ s: String) -> Date { When.date(s) ?? .distantPast }
    private let text = "Train ticket, Hamburg to Munich. Train ICE 512 on 2 December 2026 at 09:00 from Hamburg to Munich."
    private let quote = "Train ICE 512 on 2 December 2026 at 09:00 from Hamburg to Munich."

    private func model(_ title: String? = "Train ticket, Hamburg to Munich") -> FolderModel {
        let titleJSON = title.map { ", \"titles\":[{\"mail\":\"1\",\"title\":\"\($0)\"}]" } ?? ""
        let raw = "{\"entries\":[{\"mail\":\"1\",\"kind\":\"plan\",\"type\":\"train\",\"number\":\"ICE 512\",\"start\":\"2026-12-02T09:00\",\"until\":\"2026-12-02T13:00\",\"from\":\"Hamburg\",\"to\":\"Munich\",\"quote\":\"\(quote)\",\"words\":\"Train to Munich\"}]\(titleJSON)}"
        return FolderModel(room: 8_000) { system, _ in system.hasPrefix("You read mails") ? raw : "{}" }
    }

    private func work(_ store: Store, _ m: FolderModel) -> FolderWork {
        let desk = MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") })
        return FolderWork(store: store, mail: desk, model: { m }, now: { self.date("2026-12-20T12:00:00+01:00") }, zone: zone, language: "English")
    }

    private func folder(_ store: Store) -> Folder {
        let f = Folder(name: "Dresden trip", at: date("2026-12-20T12:00:00+01:00"))
        f.state = .kept; f.said = Folder.none; f.kindName = Folder.tripKind
        f.trip = TripData(stops: [TripStated(place: "Dresden", source: TripStated.mine)], from: "2027-01-09", to: "2027-01-11")
        store.context.insert(f); store.number(f)
        return f
    }

    @Test func aPaperBookingOutsideTheFrameWaitsUnderNotSureAbout() async throws {
        let store = try Store.temporary(), f = folder(store)
        var p = FolderPapers.added(.shared, "Pass_5190_2026.pdf", nil, now: date("2026-12-12T10:00:00+01:00"), text: text)
        p.id = f.numbered(); f.mails = [p]
        try await work(store, model()).read(f.id)
        let m = try #require(f.mails.first)
        #expect(m.place == .waits && m.why == .other("Another trip to Munich, 2 Dec?") && m.title == "Train ticket, Hamburg to Munich")
        let s = FolderState(f.mails, f.entries, zone: zone)
        #expect(s.plans.isEmpty && s.papers.isEmpty && FolderTrip.of(s, zone, least: 1) == nil)
    }

    @Test func aMailBookingOutsideTheFrameWaitsUnderNotSureAbout() async throws {
        let store = try Store.temporary(), f = folder(store)
        var m = FolderMail(id: 1, box: 1, uid: 1, messageId: "<ticket@rail.example>", sender: "tickets@rail.example", name: "Rail", subject: "Your train ticket", at: date("2026-11-18T09:00:00+01:00"), text: text)
        m.id = f.numbered(); m.place = .inside; f.mails = [m]
        try await work(store, model()).read(f.id)
        let got = try #require(f.mails.first)
        #expect(got.place == .waits && got.why == .other("Another trip to Munich, 2 Dec?"))
        #expect(FolderState(f.mails, f.entries, zone: zone).plans.isEmpty)
    }

    @Test func aBookingJustInsideTheMarginStays() async throws {
        let store = try Store.temporary(), f = folder(store)
        let text = "Train ticket. Train ICE 513 on 6 January 2027 at 09:00 from Hamburg to Munich."
        let quote = "Train ICE 513 on 6 January 2027 at 09:00 from Hamburg to Munich."
        let raw = "{\"entries\":[{\"mail\":\"1\",\"kind\":\"plan\",\"type\":\"train\",\"number\":\"ICE 513\",\"start\":\"2027-01-06T09:00\",\"until\":\"2027-01-06T13:00\",\"from\":\"Hamburg\",\"to\":\"Munich\",\"quote\":\"\(quote)\",\"words\":\"Train to Munich\"}]}"
        var p = FolderPapers.added(.shared, "Pass_5191_2026.pdf", nil, now: date("2026-12-12T10:00:00+01:00"), text: text)
        p.id = f.numbered(); f.mails = [p]
        let m = FolderModel(room: 8_000) { system, _ in system.hasPrefix("You read mails") ? raw : "{}" }
        try await work(store, m).read(f.id)
        let got = try #require(f.mails.first)
        #expect(got.place == .inside && got.why == nil)
        #expect(!FolderState(f.mails, f.entries, zone: zone).plans.isEmpty)
    }

    @Test func aPaperIsNamedByItsTitleOrTheDayItWasAdded() {
        let at = date("2026-12-12T10:00:00+01:00")
        let leg = Leg(type: Leg.stay, name: "Hotel Kieselhof", from: TripSpot(name: "Hotel Kieselhof", address: "Kieselgasse 12, 01067 Dresden"), end: "2027-01-11T11:00")
        func from(_ p: FolderMail) -> String {
            var e = FolderEntry(kind: .plan, words: "Hotel Kieselhof", value: "2027-01-09T15:00", quote: "", mail: p.id, at: at)
            e.plan = leg.text
            let t = FolderTrip.of(FolderState([p], [e], zone: zone), zone, least: 1)!
            return t.from(t.stops.first!)
        }
        var raw = FolderPapers.added(.shared, "Pass_5190_2026.pdf", nil, now: at)
        raw.id = 5; raw.place = .inside
        var titled = raw; titled.title = "Train ticket, Hamburg to Munich"
        #expect(from(titled) == "From the paper \"Train ticket, Hamburg to Munich\".")
        #expect(from(raw) == "From a paper you added on 12 Dec.")
        var echo = raw; echo.title = "Pass_5190_2026.pdf"
        #expect(from(echo) == "From a paper you added on 12 Dec.")
    }

    @Test func anOlderMailAndCopyWithoutTitleStillDecode() throws {
        let oldMail = #"{"id":1,"box":1,"uid":7,"messageId":"<a>","refs":[],"sender":"a@b.example","name":"","subject":"Pass_5190_2026.pdf","at":10,"text":"Ticket","hosts":[],"own":false,"newsletter":false,"failed":false,"number":"","place":"in","byPerson":true,"read":true,"paper":"shared"}"#
        let decoded = try JSONDecoder().decode(FolderMail.self, from: Data(oldMail.utf8))
        #expect(decoded.title == nil && FolderPapers.title(decoded) == nil)
        let oldReceipt = #"{"folder":"00000000-0000-0000-0000-000000000001","action":"remove","entries":[],"mails":[1],"oldMails":[\#(oldMail)],"oldEntries":[],"mailTitle":"","mailMeta":"","reading":false,"undone":false,"call":""}"#
        let receipt = try JSONDecoder().decode(FolderReceipt.self, from: Data(oldReceipt.utf8))
        #expect(receipt.oldMails.first?.title == nil)

        var empty = decoded; empty.title = ""
        let emptyBack = try JSONDecoder().decode(FolderMail.self, from: JSONEncoder().encode(empty))
        #expect(emptyBack.title == "" && FolderPapers.title(emptyBack) == nil)
        var titled = decoded; titled.title = "Train ticket, Hamburg to Munich"
        let titledBack = try JSONDecoder().decode(FolderMail.self, from: JSONEncoder().encode(titled))
        #expect(titledBack.title == "Train ticket, Hamburg to Munich" && FolderPapers.title(titledBack) == "Train ticket, Hamburg to Munich")

        let oldCopy = #"{"folders":[{"id":1,"name":"Dresden trip","state":"kept","createdAt":10}],"mails":[{"id":1,"folderId":1,"account":"1","box":"all","uid":7,"sender":"a@b.example","subject":"Pass_5190_2026.pdf","at":10,"text":"Ticket","place":"in","paper":"shared"}],"entries":[]}"#
        let olderFolder = try #require(try JSONDecoder().decode(FolderCopy.self, from: Data(oldCopy.utf8)).all([:]).first)
        let olderMail = try #require(olderFolder.mails.first)
        #expect(olderMail.title == nil && FolderPapers.title(olderMail) == nil)

        let store = try Store.temporary(), f = folder(store)
        titled.id = f.numbered(); f.mails = [titled]
        let (copy, _, _) = FolderCopy.of([f], [:])
        let copyBack = try JSONDecoder().decode(FolderCopy.self, from: JSONEncoder().encode(copy))
        let got = try #require(copyBack.all([:]).first?.mails.first)
        #expect(got.title == "Train ticket, Hamburg to Munich")
    }
}
