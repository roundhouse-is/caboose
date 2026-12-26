import Foundation
import Testing
@testable import Caboose

/// The cases of mail-talk.json against a stand-in server, which Android runs too.
@MainActor struct MailTalkTests {
    private struct Letter: Decodable { let from: String, to: String, subject: String, date: String, id: String, refs: String, text: String, flags: String?, head: String? }
    private struct Asked: Decodable { let from: String?, text: String?, subject: String?, all: Bool?, account: String?, after: String?, before: String?, unread: Bool? }
    private struct Case: Decodable {
        let about: String, list: [String], folders: [String: [String]], want: [String]
        let search: Asked?, read: String?, has: [String]?, lacks: [String]?, inorder: [String]?, plain: Bool?, no: String?, also: String?
    }
    private struct Doc: Decodable { let own: String, mails: [String: Letter], cases: [Case] }
    private let doc: Doc
    private final class Here {}
    init() throws { doc = try JSONDecoder().decode(Doc.self, from: Data(contentsOf: try #require(Bundle(for: Here.self).url(forResource: "mail-talk", withExtension: "json")))) }

    private func raw(_ name: String) -> String {
        let m = doc.mails[name]!
        return (["From: \(m.from)", "To: \(m.to)", "Subject: \(m.subject)", "Date: \(m.date)", "Message-ID: \(m.id)"]
            + (m.refs.isEmpty ? [] : ["In-Reply-To: \(m.refs.split(separator: " ").last!)", "References: \(m.refs)"]) + (m.flags.map { ["X-Flags: \($0)"] } ?? []) + (m.head.map { [$0] } ?? [])
            + ["Content-Type: text/plain; charset=utf-8", "", m.text]).joined(separator: "\n")
    }
    private func open(_ c: Case) throws -> (server: MailStandIn, desk: MailDesk) {
        let server = try MailStandIn(password: "pw", mails: [], sifts: true)
        server.shelve(c.list, c.folders.mapValues { $0.map(raw) })
        if c.plain == true { server.refuse("UID SEARCH CHARSET", "NO [BADCHARSET (US-ASCII)] no") }
        // The hits need no header of a mail, only the look for a conversation does.
        if c.no != nil { server.refuse("UID SEARCH UNDRAFT", "BAD no") }
        let boxes = Mailboxes(folder: .temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory), secrets: Secrets(saved: false)), port = server.imapPort
        boxes.connect = { _ in try await MailSocket.plain(port) }
        _ = try boxes.keep(Mailbox(doc.own, Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        if let also = c.also { _ = try boxes.keep(Mailbox(also, Provider(name: "Other", imap: "i", smtp: "s")), "pw") }
        return (server, boxes.desk)
    }
    private func run(_ c: Case, _ desk: MailDesk, room: Int = 8_000) async throws -> String {
        if let id = c.read { return try await desk.read(Arguments(#"{"id":"\#(id)"}"#)!, room: room) }
        let s = c.search!
        var f = [("from", s.from), ("text", s.text), ("subject", s.subject), ("account", s.account), ("after", s.after), ("before", s.before)].compactMap { k, v in v.map { JSON.Field(k, .string($0)) } }
        for (k, v) in [("all", s.all), ("unread", s.unread)] where v == true { f.append(.init(k, .bool(true))) }
        return try await desk.searchResult(Arguments(JSON.object(f).encoded)!, room: room).text
    }
    private func marks(_ out: String) -> [String] {
        out.matches(of: /<email_data id="([^"]+)"[^>]*>/).map { m in String(m.1) + (m.0.firstMatch(of: /\ wrote="(\w+)"/).map { " \($0.1)" } ?? "") }
    }

    @Test func aMailBringsItsConversation() async throws {
        for c in doc.cases {
            let (server, desk) = try open(c), out = try await run(c, desk)
            #expect(marks(out) == c.want, "\(c.about)")
            for h in c.has ?? [] { #expect(out.contains(h), "\(c.about)") }
            for l in c.lacks ?? [] { #expect(!out.contains(l), "\(c.about)") }
            var rest = out[...]
            for o in c.inorder ?? [] { let r = rest.range(of: o); #expect(r != nil, "\(c.about)"); if let r { rest = rest[r.upperBound...] } }
            #expect(server.commands.count { $0 == "LOGIN" } == 1, "\(c.about)")
        }
    }
    /// One connection, and few questions on it: the folders, and in each a search and at most a fetch for the hits and for their conversations.
    @Test func whatItAsksTheServer() async throws {
        for (c, most) in [(doc.cases.first { $0.read == "1-i1" && $0.want.count == 3 }!, 10), (doc.cases[0], 11)] {
            let (server, desk) = try open(c)
            _ = try await run(c, desk)
            #expect(server.commands.count { $0 != "LOGIN" && $0 != "LOGOUT" } <= most, "\(server.commands)")
        }
    }
    /// The page of a sent mail can ask about it and keep it, by the number that the mail tools and its files are read by.
    @Test func aSentMailOpensWithANumberThatIsRight() async throws {
        let (one, desk) = try open(doc.cases[0]), (two, other) = try open(doc.cases[1])
        defer { withExtendedLifetime((one, two)) {} }
        let sent = try #require(try await desk.open("1-s1")), gmail = try #require(try await other.open("1-s1")), box = try #require(desk.boxes().first)
        #expect(sent.mail.ref(sent.box) == "1-s1" && sent.mail.id == "<a1@other-app.example>")
        #expect(gmail.mail.ref(gmail.box) == "1-a3" && !gmail.mail.sent)
        #expect(FolderWork.row(box, sent.mail).uid == 0 && FolderWork.row(box, gmail.mail).uid == 3)
    }
    /// A folder gets what the person answered from another address of theirs, where Gmail says that it was sent.
    @Test func aFolderGetsAnAnswerFromAnotherAddress() async throws {
        let c = try #require(doc.cases.first { $0.about == "An answer from another address of the person at Gmail" }), (server, desk) = try open(c)
        defer { withExtendedLifetime(server) {} }
        #expect(await desk.answers(try #require(desk.boxes().first), ["<o1@practice-lindner.example>"], known: []).map(\.mail.id) == ["<a5@other-app.example>"])
    }
    /// In a small room the answer of the person comes before other mails, and what is left out is said.
    @Test func aSmallRoomKeepsTheOwnAnswer() async throws {
        let long = doc.cases.first { $0.read == "1-i1" && $0.want.count == 3 }!
        let (one, desk) = try open(long), (two, other) = try open(doc.cases[0])
        defer { withExtendedLifetime((one, two)) {} }
        let out = try await run(long, desk, room: 2_000), found = try await run(doc.cases[0], other, room: 1_500)
        #expect(out.count <= 2_000 && out.contains("I take Monday, Wednesday and Friday."))
        #expect(found.count <= 1_500 && (found.contains("1 of them by the user") || found.contains("I take Monday")))
    }
}
