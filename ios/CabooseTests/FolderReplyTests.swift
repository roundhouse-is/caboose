import Foundation
import Testing
@testable import Caboose

/// The reply to a step from a mail: its draft, caching, recipient rules and what sending it does.
@MainActor struct FolderReplyTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let sender = "hr@northwind-jobs.example", own = "me@post.example"
    func date(_ t: String) -> Date { When.date(t) ?? .distantPast }

    nonisolated final class Box: MailBackend, @unchecked Sendable {
        let own: String
        init(_ own: String) { self.own = own }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { nil }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws { Issue.record("nothing is sent") }
    }

    final class Model {
        var asked = 0, reply = "I will join in Hamburg. Kind regards"
        func ask(_ system: String, _ user: String) -> String { asked += 1; return reply }
    }

    func seed(_ store: Store, failed: Bool = false, byPerson: Bool = true, reply: Bool = true) throws -> (UUID, Int) {
        let f = Folder(name: "New job", at: date("2026-12-16T08:00:00+01:00"))
        f.state = .kept; store.context.insert(f); store.number(f)
        let text = "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich? Please tell us so we can send it in time.\nReply-To: other@elsewhere.example\nCc: colleague@elsewhere.example"
        var m = FolderMail(id: 1, box: 1, uid: 7, messageId: "<onboarding@mail.example>", sender: sender, name: "Northwind", subject: "Onboarding in Hamburg or hardware in Munich", at: date("2026-12-18T09:00:00+01:00"), text: text)
        m.place = .inside; m.byPerson = byPerson; m.read = true; m.readAt = date("2026-12-18T09:00:00+01:00"); m.failed = failed
        let opts = [ReplyOption(words: "Join in Hamburg", quote: "joining us in Hamburg for the onboarding session"), ReplyOption(words: "Send the hardware to Munich", quote: "send your hardware package to your address in Munich")]
        var e = FolderEntry(id: 1, kind: .step, label: "answer", words: "Let them know about onboarding or hardware", yours: true, due: "2026-12-19", quote: "Can you let us know by Saturday 19 December whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?", mail: 1, at: date("2026-12-18T09:00:00+01:00"))
        e.reply = reply; e.options = opts
        f.mails = [m]; f.entries = [e]; f.next = 100
        try store.context.save()
        return (f.id, 1)
    }

    func work(_ store: Store, _ model: Model, works: Bool = true) -> FolderWork {
        var b = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s")); b.id = 1
        let box = Box(own)
        return FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in works }, found: FoundAddresses(), open: { _ in box }), model: { FolderModel(room: 8_000) { s, u in model.ask(s, u) } }, now: { When.date("2026-12-18T12:00:00+01:00")! }, zone: zone, language: "English")
    }

    @Test func aDraftIsKeptUntilTheChoiceChangesAndCheckedTwice() async throws {
        let store = try Store.temporary(), m = Model(), (id, step) = try seed(store), w = work(store, m)
        let d = try await w.replyDraft(id, step: step, option: nil, words: "I will join in Hamburg.")
        #expect(d.to == sender && d.subject == "Re: Onboarding in Hamburg or hardware in Munich" && m.asked == 1)
        let again = try await w.replyDraft(id, step: step, option: nil, words: "I will join in Hamburg.")
        #expect(again == d && m.asked == 1, "kept until the choice changes")
        _ = try await w.replyDraft(id, step: step, option: nil, words: "I will come on Sunday.")
        #expect(m.asked == 2)
        let bad = Model(); bad.reply = "See you on 5 January at https://elsewhere.example."
        let (bid, bstep) = try seed(store), bw = work(store, bad)
        await #expect(throws: ToolFault.self) { try await bw.replyDraft(bid, step: bstep, option: nil, words: "") }
        #expect(bad.asked == 2, "asked once more after a wrong draft")
    }

    @Test func onlyASafeMailFromThePersonWithReplyAsksCanBeAnswered() async throws {
        let store = try Store.temporary()
        for (failed, byPerson, reply) in [(true, true, true), (false, false, true), (false, true, false)] {
            let (id, _) = try seed(store, failed: failed, byPerson: byPerson, reply: reply), f = try #require(store.folder(id))
            let s = FolderState(f.mails, f.entries, zone: zone), e = try #require(f.entries.first)
            #expect(FolderReply.source(s, e) == nil && FolderReply.recipient(s, e) == nil)
        }
        let (id, _) = try seed(store), f = try #require(store.folder(id))
        let s = FolderState(f.mails, f.entries, zone: zone), e = try #require(f.entries.first)
        #expect(FolderReply.recipient(s, e) == sender, "the sender, never Reply-To or Cc")
    }

    @Test func aSignedOutMailboxAndAnotherAccountAreRefused() async throws {
        let store = try Store.temporary(), m = Model(), (id, step) = try seed(store)
        let w = work(store, m), d = try await w.replyDraft(id, step: step, option: nil, words: "I will join in Hamburg.")
        let signedOut = work(store, m, works: false)
        var refused = false
        do { _ = try await signedOut.replyCall(id, d) } catch is ToolFault { refused = true }
        #expect(refused, "a signed out mailbox cannot send")
        let call = try await w.replyCall(id, d)
        #expect(call.text("to") == sender && call.text("account") == own && call.text("reply_to_id") == "1-a7")
        var other = Mailbox("other@post.example", Provider(name: "Other", imap: "i", smtp: "s")); other.id = 2
        var mine = Mailbox(own, Provider(name: "Other", imap: "i", smtp: "s")); mine.id = 1
        let desk = MailDesk(boxes: { [mine, other] }, works: { _ in true }, found: FoundAddresses(), open: { _ in Box(own) })
        var otherRefused = false
        do { _ = try desk.settled(call.with("account", "other@post.example"), sends: true) } catch is ToolFault { otherRefused = true }
        #expect(otherRefused, "another account cannot answer this mail")
    }

    @Test func sendingTheReplyAnswersOnlyThatStep() async throws {
        let store = try Store.temporary(), m = Model(), (id, step) = try seed(store), w = work(store, m)
        let f = try #require(store.folder(id))
        var older = try #require(f.entries.first); older.id = 2; older.words = "E-sign the employment contract"; older.due = "2026-12-31"; older.quote = "Sign it."; older.mail = 2; older.reply = false; older.options = nil
        f.entries = [older] + f.entries
        var contract = FolderMail(); contract.id = 2; contract.box = 1; contract.uid = 50; contract.messageId = "<contract@mail.example>"; contract.sender = sender; contract.name = "Northwind"; contract.subject = "Contract"; contract.at = date("2026-12-16T09:00:00+01:00"); contract.text = "Sign it."; contract.place = .inside; contract.byPerson = true; contract.read = true; contract.readAt = contract.at
        f.mails = f.mails + [contract]
        try store.context.save()
        let d = try await w.replyDraft(id, step: step, option: nil, words: "I will join in Hamburg.")
        w.replySent(f, d, "<reply@mail.example>")
        let s = FolderState(f.mails, f.entries, zone: zone)
        #expect(s.openSteps.map(\.words) == ["E-sign the employment contract"], "only the answered step leaves")
        #expect(s.next?.yours == true && s.next?.words == "E-sign the employment contract")
        #expect(f.mails.contains { $0.messageId == "<reply@mail.example>" && $0.own && $0.place == .inside })
        #expect(f.told.replies.isEmpty)
        #expect(s.mails.count == 3)
        #expect(w.done(f, step: 2) != nil)
        #expect(FolderState(f.mails, f.entries, zone: zone).openSteps.isEmpty)
    }

    @Test func replySentWithBlankMessageIdDoesNotMatchHeaderlessPaper() async throws {
        let store = try Store.temporary(), m = Model(), (id, step) = try seed(store), w = work(store, m)
        let f = try #require(store.folder(id))
        var paper = FolderMail(); paper.id = 99; paper.box = 1; paper.messageId = ""; paper.subject = "Terms.pdf"; paper.at = date("2026-12-16T09:00:00+01:00"); paper.text = "Terms"; paper.own = false; paper.place = .inside; paper.byPerson = true; paper.read = true; paper.paper = .mail
        f.mails = [paper] + f.mails
        try store.context.save()
        let d = try await w.replyDraft(id, step: step, option: nil, words: "I will join in Hamburg.")
        w.replySent(f, d, "")
        let sent = try #require(f.mails.first { $0.own && $0.id != 99 && $0.place == .inside })
        let done = try #require(f.entries.first { $0.label == FolderEntry.done && $0.quote == FolderEntry.answered })
        #expect(done.mail == sent.id)
        let s = FolderState(f.mails, f.entries, zone: zone)
        #expect(s.openSteps.isEmpty && s.next?.yours == false)
    }
}
