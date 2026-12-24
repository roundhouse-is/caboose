import Foundation
import Testing
@testable import Caboose

/// Words for everything that is sent to a server: letters outside ASCII of two, three and four bytes.
let serverWords = ["Müller", "Café", "Straße", "東京", "📦"]

/// Letters outside ASCII on their way to a mail server that keeps to the rules.
@MainActor struct MailLettersTests {
    private let server: MailStandIn, boxes: Mailboxes, id: Int
    init() throws {
        server = try MailStandIn(password: "geheim ü\"\\", mails: (["Hello"] + serverWords.map { "Bei \($0)" } + [#"He said "SINCE 2020 it is c:\temp""#]).map {
            "From: Dana <dana@friends.example>\nTo: alex@example.test\nSubject: x\nDate: Fri, 11 Dec 2026 10:00:00 +0000\nContent-Type: text/plain; charset=utf-8\n\n\($0)\n"
        }, sifts: true)
        boxes = Mailboxes(folder: .temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory), secrets: Secrets(saved: false))
        let port = server.imapPort
        boxes.connect = { _ in try await MailSocket.plain(port) }
        id = try boxes.keep(Mailbox("jörg@example.test", Providers.gmail), "geheim ü\"\\")
    }
    private func find(_ words: String, after: String = "") async throws -> [Int] {
        try await boxes.desk.look([ImapSearch.build(text: words, after: after)], 20).found.map(\.1.uid).sorted()
    }
    private func fault(_ words: String) async -> MailFault? { do { _ = try await find(words); return nil } catch { return error as? MailFault } }

    @Test func eachWordFindsItsMail() async throws {
        for (i, w) in serverWords.enumerated() {
            #expect(try await find(w, after: "2026-12-01") == [i + 2], "\(w)")
            #expect(server.commands.contains("UID SEARCH CHARSET UTF-8 TEXT \"\(w)\" SINCE 01-Dec-2026"))
        }
        #expect(try await find("Mu\u{308}ller") == [2], "one letter in two parts")
        #expect(boxes[id]!.state == .ready)
    }
    @Test func aQuoteABackslashAndALineBreakStayWords() async throws {
        for w in ["\"SINCE 2020", "c:\\temp\"", "said \"SINCE 2020 it is"] { #expect(try await find(w) == [7], "\(w)") }
        for w in ["x\" ALL\r\nA9 LOGOUT", "ü\" ALL\r\nA9 LOGOUT"] { #expect(try await find(w).isEmpty, "nothing is added") }
        let odd = try ["said \"SINCE 2020 it is", "Müller"].map { try ImapSearch.build(text: $0, after: "2026-12-01") }
        #expect(ImapSearch.orCriteria(odd) == #"CHARSET UTF-8 OR (TEXT "said \"SINCE 2020 it is") (TEXT "Müller") SINCE 01-Dec-2026"#, "the days are taken out of the terms, not out of the words")
    }
    @Test func whatIsSentAtOnce() {
        func parts(_ s: String) -> [String] { ImapLine.parts(s).map { String(decoding: $0, as: UTF8.self) } }
        #expect(parts(#"A1 LOGIN "a \"b" "c""#) == [#"A1 LOGIN "a \"b" "c""#])
        #expect(parts(#"A1 OR (TEXT "ü\"") (TEXT "東")"#) == ["A1 OR (TEXT {3}", "ü\") (TEXT {3}", "東)"])
        #expect(parts("A1 TEXT \"\u{308}\" ALL") == ["A1 TEXT {2}", "\u{308} ALL"], "an accent that joins the quote before it")
    }
    @Test func aFolderIsOpenedByTheNameTheServerKnows() async throws {
        #expect(ImapLine.folder("Entw&APw-rfe") == "Entw&APw-rfe")
        #expect(ImapLine.folder(String(latin: Data("Entwürfe".utf8))) == "Entw&APw-rfe", "a server that sends the letters as they are")
        #expect(ImapLine.folder("R&D 日本語") == "R&-D &ZeVnLIqe-" && ImapLine.folder("📦") == "&2D3c5g-")
    }
    @Test func aServerThatDoesNotKnowTheLettersSaysSo() async throws {
        server.refuse("UID SEARCH CHARSET", "NO [BADCHARSET (US-ASCII)] no")
        let e = try #require(await fault("Müller"))
        #expect(e.kind == .noSearch && e.told("") == "This mailbox cannot search for words with letters such as ü or é.")
        #expect(boxes[id]!.state == .ready && boxes.works(boxes[id]!) && boxes[id]!.refusals == 0)
        for no in ["BAD Could not parse command", "NO nein", "NO [CANNOT] x"] {
            server.refuse("UID SEARCH", no)
            #expect(await fault("Müller")?.told("") == "The mail search did not work.", "\(no)")
        }
        #expect(boxes[id]!.state == .ready)
        server.heal(); server.refuse("UID SEARCH", "NO [LIMIT] slow")
        #expect(await fault("Hello")?.kind == .slow)
    }
    /// The report of the owner: a folder whose name has an accent. From the folder to its mails.
    @Test func aFolderIsLookedForByItsNameWithAnAccent() async throws {
        let other = try MailStandIn(password: "pw", mails: []), first = server.imapPort, second = other.imapPort
        boxes.connect = { try await MailSocket.plain($0.address == "two@example.test" ? second : first) }
        _ = try boxes.keep(Mailbox("two@example.test", Providers.gmail), "pw")
        let store = try Store.temporary(), work = FolderWork(store: store, mail: boxes.desk, model: { throw ToolFault("not asked") }, language: "English")
        let folder = Folder(name: "Café", at: .now)
        folder.state = .kept; store.context.insert(folder)
        #expect(try await work.look(folder.id).isEmpty && folder.checked != nil)
        #expect(server.commands.contains { $0.hasPrefix("UID SEARCH CHARSET UTF-8 TEXT \"Café\"") })
        other.refuse("UID SEARCH CHARSET", "NO [BADCHARSET] no")
        #expect(try await work.look(folder.id) == ["two@example.test: This mailbox cannot search for words with letters such as ü or é."])
    }
}
