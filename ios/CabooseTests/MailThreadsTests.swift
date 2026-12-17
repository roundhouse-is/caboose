import Foundation
import Testing
@testable import Caboose

/// The cases of mail-threads.json, which `MailThreadsTest` on Android reads too.
private final class Here {}

@MainActor struct MailThreadsTests {
    let doc: [String: Any]
    init() throws {
        let url = try #require(Bundle(for: Here.self).url(forResource: "mail-threads", withExtension: "json"))
        doc = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
    }
    private func l(_ o: [String: Any], _ k: String) -> [[String: Any]] { o[k] as? [[String: Any]] ?? [] }
    private func s(_ o: [String: Any], _ k: String) -> String { o[k] as? String ?? "" }
    private func b(_ o: [String: Any], _ k: String) -> Bool { o[k] as? Bool ?? false }
    private func n(_ o: [String: Any], _ k: String) -> Int { o[k] as? Int ?? 0 }
    private func date(_ s: String) -> Date { ISO8601DateFormatter().date(from: s) ?? .distantPast }

    private func mail(_ c: [String: Any]) -> FolderMail {
        var m = FolderMail()
        m.id = n(c, "id"); m.uid = m.id; m.messageId = s(c, "messageId"); m.refs = s(c, "refs").split(separator: " ").map(String.init)
        m.sender = s(c, "from"); m.name = s(c, "name"); m.subject = s(c, "subject"); m.at = date(s(c, "date")); m.text = s(c, "text")
        m.own = b(c, "own"); m.auto = b(c, "auto"); m.place = .inside
        return m
    }

    @Test func subjectsLoseTheirMarks() {
        for c in l(doc, "subjects") { #expect(Conversations.subject(s(c, "in")) == s(c, "out"), "\(s(c, "in"))") }
    }

    @Test func mailsBecomeConversations() throws {
        let t = try #require(doc["threads"] as? [String: Any]), mails = l(t, "mails").map(mail), expect = l(t, "expect")
        var random = Lcg(7)
        // In any order the same.
        for order in [mails, mails.reversed(), mails.shuffled(using: &random)] {
            let got = Conversations.of(order)
            #expect(got.map { $0.mails.map(\.id).sorted() } == expect.map { ($0["ids"] as? [Int] ?? []).sorted() })
            for (e, g) in zip(expect, got) {
                #expect(g.subject == s(e, "subject")); #expect(g.people.count == n(e, "people")); #expect(g.auto == n(e, "auto")); #expect(g.latest.id == n(e, "latest"))
            }
        }
    }

    @Test func anAutomaticReplyIsKnownByItsHeaders() {
        #expect(Conversations.auto { $0 == "auto-submitted" ? "auto-replied" : "" })
        #expect(Conversations.auto { $0 == "x-autoreply" ? "yes" : "" })
        #expect(!Conversations.auto { $0 == "auto-submitted" ? "no" : "" })
        #expect(!Conversations.auto { _ in "" })
        let raw = "From: a@b.example\r\nAuto-Submitted: auto-replied\r\nSubject: Away\r\n\r\nI am away."
        #expect(Conversations.auto(Mime.parse(Data(raw.utf8)).header))
    }

    @Test func quotedHistoryIsSetApart() {
        for c in l(doc, "quotes") {
            let got = MailBody.split(s(c, "text"), earlier: c["earlier"] as? [String] ?? [])
            #expect(got.own == s(c, "own"), "\(s(c, "about"))"); #expect(!got.quoted.isEmpty == b(c, "quoted"), "\(s(c, "about"))")
        }
    }

    @Test func wrappedLinesAreJoined() {
        for c in l(doc, "reflow") { #expect(MailBody.reflow(s(c, "in")) == s(c, "out"), "\(s(c, "about"))") }
    }

    @Test func flowedTextIsJoined() {
        for c in l(doc, "flowed") { #expect(MailBody.flowed(s(c, "in"), delSp: b(c, "delsp")) == s(c, "out"), "\(s(c, "about"))") }
        let raw = "From: a@b.example\r\nContent-Type: text/plain; charset=utf-8; format=flowed; delsp=yes\r\n\r\nWe will collect the lap \r\ntop on Thursday."
        #expect(Mime.parse(Data(raw.utf8)).text == "We will collect the laptop on Thursday.")
    }

    @Test func aBlockquoteBecomesQuotedLines() {
        let t = MailText.seen("<div>Thursday works.</div><div>On Monday Sam wrote:</div><blockquote>Could we collect it?<br>Kind regards</blockquote>")
        #expect(t.contains("\n> Could we collect it?\n> Kind regards"), "\(t)")
        #expect(MailBody.split(t).own == "Thursday works.")
    }

    @Test func theSamePaperShowsOnce() throws {
        let p = try #require(doc["papers"] as? [String: Any])
        let files = Dictionary(uniqueKeysWithValues: l(p, "files").map { (n($0, "id"), PaperFile(name: "f\(n($0, "id"))", kind: s($0, "mime"), size: n($0, "size"))) })
        let rows = l(p, "papers").map { c in
            var m = FolderMail()
            m.id = n(c, "id"); m.subject = s(c, "name"); m.at = date(s(c, "date")); m.place = .inside; m.paper = .mail; m.part = n(c, "part"); m.file = files[n(c, "file")]
            return m
        }
        let got = FolderPapers.groups(rows)
        #expect(got.map { $0.rows.map(\.id) } == l(p, "expect").map { $0["rows"] as? [Int] ?? [] })
        #expect(got.map(\.mails) == l(p, "expect").map { n($0, "mails") })
    }

    @Test func namesThatSaySomething() {
        for c in l(doc, "names") { #expect(FolderPapers.named(s(c, "name")) == b(c, "named"), "\(s(c, "name"))") }
    }

    @Test func howFarBack() throws {
        for c in l(doc, "spans") {
            let today = try #require(Day(s(c, "today")))
            #expect(FolderSpan.of(s(c, "line"), today: today).iso == s(c, "since"), "\(s(c, "line"))")
        }
    }

    /// A logo stands in the mail with a Content-ID, a photo pasted there is large, and an attachment is a paper whatever its size.
    @Test func aLogoIsNoPaper() {
        let logo = Parsed.Attachment(name: "logo.png", size: 4_000, type: "image/png", inline: true), pasted = Parsed.Attachment(name: "image001.jpg", size: 900_000, type: "image/jpeg", inline: true)
        #expect(!FolderFiles.paper(logo)); #expect(FolderFiles.paper(pasted)); #expect(FolderFiles.paper(Parsed.Attachment(name: "logo.png", size: 4_000, type: "image/png")))
        let structure = #"* 1 FETCH (UID 1 BODYSTRUCTURE (("TEXT" "PLAIN" ("CHARSET" "utf-8") NIL NIL "7BIT" 20 1 NIL NIL NIL NIL)("IMAGE" "PNG" ("NAME" "logo.png") "<logo@x>" NIL "BASE64" 5000 NIL ("INLINE" ("FILENAME" "logo.png")) NIL NIL)("IMAGE" "JPEG" ("NAME" "40417.jpg") NIL NIL "BASE64" 5000 NIL ("ATTACHMENT" ("FILENAME" "40417.jpg")) NIL NIL) "MIXED" ("BOUNDARY" "B1") NIL NIL NIL))"#
        #expect(MailParts.attachments(structure, [])?.map(\.inline) == [true, false])
    }

    /// A paper that two mails share stays while one of them is in the folder.
    @Test func aSharedFileStays() throws {
        let store = try Store.temporary(), f = Folder(name: "Repair", at: .now)
        store.context.insert(f)
        let file = try FolderFiles.put(store, Data([0xFF, 0xD8, 0xFF, 1, 2, 3]), "image/jpeg")
        var a = FolderMail(), b = FolderMail()
        a.id = 1; a.paper = .mail; a.part = 10; a.file = file; a.place = .out
        b.id = 2; b.paper = .mail; b.part = 11; b.file = file; b.place = .inside
        f.mails = [a, b]
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in true }, found: FoundAddresses(), open: { _ in fatalError("no mailbox here") }), model: { throw CancellationError() }, language: "English")
        w.leftPapers(f)
        #expect(FileManager.default.fileExists(atPath: FolderFiles.url(store, file).path))
        #expect(f.mails.first { $0.id == 1 }?.file == nil)
    }

    /// An own reply that its conversation put inside stays, though it names no case number; one outside the conversation does not.
    @Test func ownRepliesInAConversationStay() {
        func own(_ id: Int, _ messageId: String, _ refs: [String]) -> FolderMail {
            var m = FolderMail()
            m.id = id; m.uid = id; m.sender = "mara@post.example"; m.subject = "Re: Screen"; m.text = "Thank you."; m.own = true; m.messageId = messageId; m.refs = refs
            return m
        }
        var kept = FolderMail()
        kept.id = 2; kept.uid = 2; kept.sender = "help@kestrel.example"; kept.subject = "Screen"; kept.messageId = "<k1@kestrel.example>"
        kept.fits = .yes; kept.number = "KL-1"; kept.place = .inside; kept.byPerson = true
        let key = FolderKey([kept])
        let placed = FolderFit.settle([kept, own(3, "<m1@post.example>", ["<k1@kestrel.example>"]), own(4, "<m2@post.example>", [])], key)
        #expect(placed.dropFirst().map { FolderFit.stray($0, key) } == [false, true])
    }
}

/// The same shuffle on every run.
nonisolated struct Lcg: RandomNumberGenerator {
    private var x: UInt64
    init(_ seed: UInt64) { x = seed }
    mutating func next() -> UInt64 { x = x &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407; return x }
}
