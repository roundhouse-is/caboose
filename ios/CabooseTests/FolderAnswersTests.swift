import Foundation
import Testing
@testable import Caboose

/// An answer that the person wrote in another mail program, in a folder. The cases of folder-answers.json are read by the Android app too.
@MainActor struct FolderAnswersTests {
    private struct Case: Decodable { let about: String, offer: String, later: String?, answer: String, quote: String, value: String, sure: Bool }
    private struct Doc: Decodable { let own: String, from: String, offered: String, answered: String, cases: [Case] }
    private final class Here {}
    private let doc: Doc, offered: Date, answered: Date, zone = TimeZone(identifier: "UTC")!
    init() throws {
        doc = try JSONDecoder().decode(Doc.self, from: Data(contentsOf: try #require(Bundle(for: Here.self).url(forResource: "folder-answers", withExtension: "json"))))
        offered = try #require(When.date(doc.offered)); answered = try #require(When.date(doc.answered))
    }
    private func entry(_ c: Case) -> String {
        JSON.obj(("entries", .array([.obj(("mail", .string("1")), ("kind", .string("appointment")), ("words", .string("Survey of the roof")), ("value", .string(c.value)), ("quote", .string(c.quote)))]))).encoded
    }

    @Test func theOfferSaysWhichDayAnAnswerMeans() throws {
        for c in doc.cases {
            var offer = FolderMail(), a = FolderMail()
            offer.id = 1; offer.messageId = "<o@d.example>"; offer.sender = doc.from; offer.at = offered; offer.text = c.offer; offer.place = .inside
            a.id = 2; a.messageId = "<a@p.example>"; a.refs = ["<o@d.example>", "<o2@d.example>"]; a.sender = doc.own; a.own = true; a.at = answered; a.text = c.answer; a.place = .inside
            var more = offer
            more.id = 3; more.messageId = "<o2@d.example>"; more.at = offered + 3_600; more.text = c.later ?? ""
            let pieces = try #require(FolderRead.batches([a], room: 8_000).first), got = try #require(FolderRead.parsed(entry(c), pieces, zone: zone, answered: FolderRead.answered(pieces, c.later == nil ? [offer, a] : [offer, more, a], room: 8_000))?.first)
            #expect((got.doubt == nil) == c.sure, "\(c.about)")
        }
    }

    private func raw(_ from: String, _ to: String, _ id: String, _ refs: String, _ day: String, _ text: String) -> String {
        (["From: \(from)", "To: \(to)", "Subject: Survey of the roof", "Date: \(day)", "Message-ID: \(id)"] + (refs.isEmpty ? [] : ["References: \(refs)"]) + ["Content-Type: text/plain; charset=utf-8", "", text]).joined(separator: "\n")
    }
    /// The mailbox has no folder of all mail, and the answer stands in sent mail alone.
    @Test func aFolderGetsTheAnswerAndReadsItWithTheOffer() async throws {
        let c = doc.cases[0], server = try MailStandIn(password: "pw", mails: [], sifts: true), late = "Fri, 04 Sep 2026 18:00:00 +0000"
        server.shelve([#"() "/" "INBOX""#, #"(\Sent) "/" "Gesendet""#], [
            "INBOX": [raw(doc.from, doc.own, "<o@d.example>", "", "Wed, 02 Sep 2026 09:00:00 +0000", c.offer)],
            "Gesendet": [raw(doc.own, doc.from, "<x@p.example>", "", late, "Something else."), raw(doc.own, doc.from, "<a@p.example>", "<o@d.example>", late, c.answer)],
        ])
        let boxes = Mailboxes(folder: .temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory), secrets: Secrets(saved: false)), port = server.imapPort
        boxes.connect = { _ in try await MailSocket.plain(port) }
        let n = try boxes.keep(Mailbox(doc.own, Provider(name: "Other", imap: "i", smtp: "s")), "pw"), box = try #require(boxes.desk.boxes().first { $0.id == n }), store = try Store.temporary(), answer = entry(c)
        var asked: [String] = []
        let w = FolderWork(store: store, mail: boxes.desk, model: { FolderModel(room: 8_000) { _, user in asked.append(user); return user.contains("the 27th suits me") ? answer : #"{"entries":[]}"# } },
                           now: { [answered] in answered.addingTimeInterval(86_400) }, zone: zone, language: "English")
        let f = Folder(name: "Survey of the roof", at: answered)
        f.state = .kept
        store.context.insert(f)
        var offer = FolderWork.row(box, try #require(try await boxes.desk.whole(box.id, 1)))
        offer.id = f.numbered(); offer.place = .inside; f.mails = [offer]
        _ = try await w.look(f.id)
        let a = try #require(f.mails.first { $0.own })
        #expect(a.messageId == "<a@p.example>" && a.place == .inside && a.uid == 0 && f.mails.count == 2)
        _ = try await w.read(f.id)
        let e = try #require(f.entries.first { $0.kind == .appointment })
        #expect(e.value == "2026-10-27T10:40" && e.sure && e.mail == a.id)
        let one = try #require(asked.first { $0.contains("the 27th suits me") })
        #expect(one.contains("by=\"person\"") && one.range(of: "answers the mails below").map { one[$0.upperBound...].contains("27 October 2026, 10:40") } == true)
        _ = try await w.look(f.id)
        #expect(f.mails.count == 2)
    }
}
