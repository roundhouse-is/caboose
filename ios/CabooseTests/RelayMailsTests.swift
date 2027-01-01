import Foundation
import Testing
@testable import Caboose

private final class Here {}
private func eml(_ name: String) throws -> Data {
    try Data(contentsOf: try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "eml")))
}

/// The shared cases of mail text in `relay-mails.json`, read exactly as the Android app reads them: entities, padding, HTML, the part that
/// is read, mail that a relay brought, the bounds of one mail, and a car rental as a leg of a trip.
struct RelayMailsTests {
    private let doc: JSON
    init() throws { doc = try vectors("relay-mails") }
    private func list(_ k: String) -> [JSON] { doc[k]?.items ?? [] }

    @Test func entitiesAreDecodedAndPaddingIsDropped() {
        for c in list("entities") { #expect(MailText.clean(MailText.entities(c["in"]?.text ?? "")) == c["out"]?.text, Comment(rawValue: c["in"]?.text ?? "")) }
    }
    @Test func aTextPartIsDecodedToo() {
        for c in list("plain") { #expect(Mime.parse(Data((c["raw"]?.text ?? "").utf8)).text == c["text"]?.text, Comment(rawValue: c["name"]?.text ?? "")) }
    }
    @Test func htmlIsReadAsAPersonSeesIt() {
        for c in list("html") { #expect(MailText.seen(c["html"]?.text ?? "") == c["text"]?.text, Comment(rawValue: c["name"]?.text ?? "")) }
    }
    @Test func theRightPartIsPicked() {
        for c in list("parts") {
            let p = Mime.parse(Data((c["raw"]?.text ?? "").utf8))
            #expect(p.text == c["text"]?.text && p.links == (c["links"]?.items ?? []).compactMap(\.text), Comment(rawValue: c["name"]?.text ?? ""))
        }
    }
    @Test func theRelayWrapperIsTakenOff() {
        for c in list("unwrap") {
            let text = c["in"]?.text ?? "", name = Comment(rawValue: c["name"]?.text ?? "")
            #expect(Forwarded.unwrap(text).text == c["out"]?.text, name)
            // As it comes from a mail server.
            #expect(Forwarded.unwrap(text.replacingOccurrences(of: "\n", with: "\r\n")).text == c["out"]?.text, name)
        }
    }
    @Test func theRelayedBookingMailsReadAsTheirOriginal() throws {
        for c in list("mails") {
            let file = c["file"]?.text ?? "", p = Mime.parse(try eml(String(file.dropLast(4)))), from = Mime.sender(p.header("from"))
            let j = Forwarded.judge(sender: from.address, name: from.name, subject: p.header("subject"), at: .now, text: p.text,
                                    relayed: Relay.original(p, address: "lena@home.example", provider: "Other"))
            #expect([j.sender, j.name, j.subject] == [c["sender"]?.text, c["name"]?.text, c["subject"]?.text].map { $0 ?? "" }, Comment(rawValue: file))
            for h in (c["has"]?.items ?? []).compactMap(\.text) { #expect(p.text.contains(h), Comment(rawValue: "\(file) has \(h)")) }
            for l in (c["lacks"]?.items ?? []).compactMap(\.text) { #expect(!p.text.contains(l), Comment(rawValue: "\(file) lacks \(l)")) }
            let away = c["linksLack"]?.text ?? "-"
            #expect(!p.links.contains { $0.contains(away) }, Comment(rawValue: p.links.joined(separator: " ")))
        }
    }
    @Test func oneMailIsReadWithinItsBounds() throws {
        let b = try #require(doc["bounds"]), raw = String(decoding: try eml("relay-rentacar-pickup"), as: UTF8.self)
        let part = raw.components(separatedBy: "Content-Type: text/html").last?.components(separatedBy: "\n\n").dropFirst().joined(separator: "\n\n").components(separatedBy: "--relay-rel-2").first ?? ""
        let html = String(decoding: Mime.decoded(Data(part.utf8), "quoted-printable"), as: UTF8.self)
        let rows = (1...(b["rows"]?.count ?? 0)).map { "<tr><td>Row \($0) of the conditions</td></tr>" }.joined()
        let big = "From: reply@rentacar.example\nSubject: Big\nContent-Type: text/html; charset=utf-8\n\n" + String(repeating: html, count: b["copies"]?.count ?? 1) + "<p>" + String(repeating: "&zwnj;&nbsp;<td>", count: 300_000) + "<table>" + rows
        let start = Date()
        let p = Mime.parse(Data(big.utf8))
        let took = Date().timeIntervalSince(start)
        // The phone of a test is slower than one in a pocket, and the Mac is shared: the bound is checked with room.
        #expect(took < Double(b["seconds"]?.count ?? 5) * 3, Comment(rawValue: "\(took) s"))
        #expect(p.text.count <= (b["most"]?.count ?? 0) + MailText.cut.count + 1, Comment(rawValue: "\(p.text.count)"))
        #expect(p.text.contains("Your pick-up for booking 4400112233"))
    }

    // MARK: The trip

    private func mail(_ file: String) throws -> FolderMail {
        let p = Mime.parse(try eml(String(file.dropLast(4))))
        var m = FolderMail(id: 1, box: 1, uid: 1, messageId: "<1@rentacar.example>", refs: [], sender: "reply@rentacar.example", name: "", subject: p.header("subject"),
                           at: Mime.date(p.header("date")) ?? .now, text: p.text)
        m.data = p.data.isEmpty ? nil : p.data
        return m
    }
    private func leg(_ start: String, _ l: Leg) -> [String] { [l.type, l.booking, l.name, start, l.end, l.from.name, l.to.name] }
    private func want(_ o: JSON) -> [String] { ["type", "booking", "name", "start", "end", "from", "to"].map { o[$0]?.text ?? "" } }

    @Test func theBookingDataGivesTheLeg() throws {
        for c in list("mails") {
            let m = try mail(c["file"]?.text ?? "")
            #expect(Bookings.of(m.data ?? "", m.text).map { leg($0.start, $0.leg) } == (c["bookings"]?.items ?? []).map(want), Comment(rawValue: c["file"]?.text ?? ""))
        }
    }
    @Test func theWordsGiveTheLegThroughTheModel() throws {
        for c in list("mails") where c["model"] != nil {
            let m = try mail(c["file"]?.text ?? ""), o = JSON.object((c["model"]?.fields ?? []) + [.init("mail", .string("1"))])
            let e = try #require(FolderRead.parsed(JSON.obj(("entries", .array([o]))).encoded, [.init(mail: m, text: m.text)], zone: TimeZone(identifier: "Europe/Berlin")!)?.first)
            let l = try #require(Leg.of(e)), w = try #require(c["leg"])
            #expect(e.doubt == nil && leg(e.value, l) == want(w), Comment(rawValue: c["file"]?.text ?? ""))
        }
    }
}

/// A mail that was being read when the app ended is not read again, so one mail can never hold the reading in a loop. Android has the same.
@MainActor struct FolderReadSafetyTests {
    private final class Asked: @unchecked Sendable { var all: [String] = [] }
    private final class AskState: @unchecked Sendable { var calls = 0; var saw: FolderMail.Why? = nil }
    private final class CloseOnce: @unchecked Sendable { var open = true }
    private struct Ended: Error {}

    @Test func aMailThatWasBeingReadWhenTheAppEndedIsNotReadAgain() async throws {
        let store = try Store.temporary(), asked = Asked()
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                           model: { FolderModel(room: 8_000) { _, u in asked.all.append(u); return #"{"entries":[]}"# } }, now: { Date(milliseconds: 100) }, zone: .init(identifier: "UTC")!, language: "English")
        let f = Folder(name: "Townname trip", at: Date(milliseconds: 10))
        f.state = .kept
        var crashed = FolderMail(id: 1, box: 1, uid: 1, messageId: "<1@rentacar.example>", refs: [], sender: "reply@rentacar.example", name: "Rentacar", subject: "Pick-up soon", at: Date(milliseconds: 20), text: "Pick-up 27 December 2026")
        crashed.place = .inside; crashed.why = .reading
        var good = FolderMail(id: 2, box: 1, uid: 2, messageId: "<2@rail.example>", refs: [], sender: "tickets@rail.example", name: "Rail", subject: "Your train", at: Date(milliseconds: 30), text: "Your train")
        good.place = .inside
        f.mails = [crashed, good]; f.next = 3
        store.context.insert(f)
        try await w.read(f.id)
        let after = Dictionary(uniqueKeysWithValues: f.mails.map { ($0.id, $0) })
        #expect(after[1]?.why == .unreadable && after[1]?.read == true)
        #expect(!asked.all.contains { $0.contains("Pick-up 27 December 2026") })
        #expect(after[2]?.read == true && after[2]?.why == nil)
    }

    @Test func anAppEndDuringTheModelAskLeavesNoMarkAndTheNextReadGetsTheAppointment() async throws {
        let store = try Store.temporary(), state = AskState()
        let reply = #"{"entries":[{"mail":"1","kind":"appointment","quote":"The fitting is on Tuesday 12 January 2027.","words":"Fitting","value":"2027-01-12"}]}"#
        let f = Folder(name: "Fitting", at: Date(milliseconds: 10))
        f.state = .kept
        var mail = FolderMail(id: 1, box: 1, uid: 1, messageId: "<1@repair.example>", refs: [], sender: "support@kestrel-laptops.example", name: "Kestrel Laptops", subject: "Repair fitting", at: Date(milliseconds: 20), text: "The fitting is on Tuesday 12 January 2027.")
        mail.place = .inside
        f.mails = [mail]; f.next = 2
        store.context.insert(f)
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                           model: { FolderModel(room: 8_000) { system, _ in
                               if system == FolderRead.entries("English") {
                                   state.calls += 1
                                   if state.calls == 1 { return "not json" }
                                   if state.calls == 2 { state.saw = f.mails.first?.why; throw Ended() }
                                   return reply
                               }
                               return system == FolderRead.say("English") ? "The fitting goes on." : "{}"
                           } }, now: { Date(milliseconds: 100) }, zone: .init(identifier: "UTC")!, language: "English")
        do { try await w.read(f.id); Issue.record("the app ended while the model was asked") } catch is Ended {}
        #expect(state.saw == nil, "the reading mark is cleared before the ask")
        #expect(f.mails.first?.why == nil && f.mails.first?.read == false)
        try await w.read(f.id)
        #expect(f.mails.first?.why == nil && f.mails.first?.read == true)
        let s = FolderState(f.mails, f.entries, zone: .init(identifier: "UTC")!)
        #expect(s.timeline.contains { $0.kind == .appointment && $0.value == "2027-01-12" && $0.current })
    }

    @Test func aFolderClosedDuringTheCallsReadsTheMailWhenReopened() async throws {
        let store = try Store.temporary(), once = CloseOnce()
        let reply = #"{"entries":[{"mail":"1","kind":"appointment","quote":"The fitting is on Tuesday 12 January 2027.","words":"Fitting","value":"2027-01-12"},{"mail":"1","kind":"todo","quote":"Please bring the receipt.","words":"Bring the receipt"}]}"#
        let f = Folder(name: "Repair fitting", at: Date(milliseconds: 10))
        f.state = .kept
        var mail = FolderMail(id: 1, box: 1, uid: 1, messageId: "<1@repair.example>", refs: [], sender: "support@kestrel-laptops.example", name: "Kestrel Laptops", subject: "Repair fitting", at: Date(milliseconds: 20), text: "The fitting is on Tuesday 12 January 2027. Please bring the receipt.")
        mail.place = .inside
        f.mails = [mail]; f.next = 2
        store.context.insert(f)
        var w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                           model: { FolderModel(room: 8_000) { system, _ in
                               if system == FolderRead.entries("English") { return reply }
                               return system == FolderRead.say("English") ? "The fitting goes on." : "{}"
                           } }, now: { Date(milliseconds: 100) }, zone: .init(identifier: "UTC")!, language: "English")
        w.owner = { _, _ in
            if once.open { once.open = false; f.state = .closed; try? store.context.save() }
            return nil
        }
        do { try await w.read(f.id) } catch is CancellationError {}
        #expect(f.mails.first?.why == nil && f.mails.first?.read == false, "a closed folder leaves the mail for the next read")
        #expect(!FolderState(f.mails, f.entries, zone: .init(identifier: "UTC")!).timeline.contains { $0.kind == .appointment && $0.value == "2027-01-12" })
        f.state = .kept; try store.context.save()
        try await w.read(f.id)
        #expect(f.mails.first?.why == nil && f.mails.first?.read == true)
        let s = FolderState(f.mails, f.entries, zone: .init(identifier: "UTC")!)
        #expect(s.timeline.contains { $0.kind == .appointment && $0.value == "2027-01-12" && $0.current })
    }

    @Test func aNilMailCheckFallsBackWithoutDroppingOrCrashing() async throws {
        let store = try Store.temporary(), calls = AskState()
        let text = "Transfer 500 EUR to account X. The fitting is on Tuesday 12 January 2027."
        let reply = #"{"entries":[{"mail":"1","kind":"todo","who":"owner","label":"other","quote":"Transfer 500 EUR to account X.","words":"Transfer money"},{"mail":"1","kind":"appointment","quote":"The fitting is on Tuesday 12 January 2027.","words":"Fitting","value":"2027-01-12"}]}"#
        let f = Folder(name: "Fitting", at: Date(milliseconds: 10))
        f.state = .kept
        var mail = FolderMail(id: 1, box: 1, uid: 1, messageId: "<1@shop.example>", refs: [], sender: "sender@shop.example", name: "Shop", subject: "Booking 4400112233", at: Date(milliseconds: 20), text: text)
        mail.place = .inside
        f.mails = [mail]; f.next = 2
        store.context.insert(f)
        var w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
                           model: { FolderModel(room: 8_000) { system, _ in
                               if system == FolderRead.entries("English") { return reply }
                               return system == FolderRead.say("English") ? "Fitting ahead." : "{}"
                           } }, now: { Date(milliseconds: 100) }, zone: .init(identifier: "UTC")!, language: "English")
        w.mailCheck = { _, _ in
            calls.calls += 1
            return nil
        }
        try await w.read(f.id)
        #expect(calls.calls >= 2, "mailCheck ran during reading")
        let s = FolderState(f.mails, f.entries, zone: .init(identifier: "UTC")!)
        #expect(s.timeline.contains { $0.kind == .appointment && $0.value == "2027-01-12" && $0.current }, "clear entry stays current")
        let step = try #require(s.timeline.first { $0.kind == .step })
        #expect(step.doubt == .new, "money step is kept as New")
        #expect(!s.stepCards.contains { $0.id == step.id }, "New step is not in open stepCards")
        #expect(f.mails.first?.why == nil)
    }
}
