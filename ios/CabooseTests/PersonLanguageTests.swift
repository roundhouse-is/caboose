import Foundation
import Testing
@testable import Caboose

/// The cases of person-language.json, which the Android app runs too: one language for the person, whatever language a mail is in.
@MainActor struct PersonLanguageTests {
    let doc: JSON
    init() throws { doc = try vectors("person-language") }
    func s(_ j: JSON?, _ k: String) -> String { j?[k]?.text ?? "" }

    @Test func theNameComesFromTheSettingElseThePhone() throws {
        let cases = try #require(doc["names"]?.items)
        #expect(cases.count == 7)
        for c in cases { #expect(PersonLanguage.name(s(c, "setting"), phone: s(c, "phone")) == s(c, "name"), "\(c.encoded)") }
    }

    @Test func theLinesAreThoseOfTheContract() {
        #expect(PersonLanguage.line("German") == s(doc, "line").replacingOccurrences(of: "{name}", with: "German"))
        #expect(PersonLanguage.chat("Malayalam") == s(doc, "chat").replacingOccurrences(of: "{name}", with: "Malayalam"))
    }

    @Test func theListHasThePhonesLanguagesFirstAndEachNameOnce() {
        let l = PersonLanguage.choices(phone: ["de-AT", "ml-IN", "de-DE"]), names = l.compactMap(PersonLanguage.of)
        #expect(Array(l.prefix(2)) == ["de", "ml"] && names.count == l.count && Set(names).count == names.count && l.count > 100)
    }

    /// The iPhone has no dry run of a scheduled run, so it has no prompt to describe one.
    static let notOnIPhone: Set<String> = ["timetable.describe"]
    private static let friday = Date(timeIntervalSince1970: 1_796_983_200), gmt = TimeZone(identifier: "GMT")!
    static func prompt(_ id: String, _ n: String) -> String? {
        switch id {
        case "folder.entries": FolderRead.entries(n)
        case "folder.heard": FolderRead.heard(n)
        case "folder.name": FolderRead.nameAsk(n)
        case "folder.matter": FolderRead.matterAsk(n)
        case "folder.say": FolderRead.say(n)
        case "letter.check": LetterCheck.ask(n)
        case "timetable.plan": RunDraft.system(["web_search", "calendar_read"], language: n, now: friday, zone: gmt)
        case "research.write": Research.write(n)
        case "chat.full": Prompt.system(tier: .full, temporary: false, roundhouse: true, language: n, instructions: "Be kind.", memories: ["Likes trains"], now: friday, zone: gmt)
        case "chat.minimal": Prompt.system(tier: .minimal, temporary: false, roundhouse: true, language: n, instructions: "", memories: [], now: friday, zone: gmt)
        case "chat.temporary": Prompt.system(tier: .full, temporary: true, roundhouse: false, language: n, instructions: "", memories: [], now: friday, zone: gmt)
        default: nil
        }
    }

    @Test(arguments: [("line", "line"), ("chat", "chat"), ("answer", "chat")])
    func everyPromptHoldsItsLineOnceAndStaysTheSame(_ list: String, _ text: String) throws {
        let ids = try #require(doc["prompts"]?[list]?.items).compactMap(\.text), never = try #require(doc["never"]?.items).compactMap(\.text)
        #expect(!ids.isEmpty)
        for id in ids {
            for n in ["English", "German", "Malayalam"] {
                guard let p = Self.prompt(id, n) else { #expect(Self.notOnIPhone.contains(id), "no prompt for \(id)"); continue }
                let want = s(doc, text).replacingOccurrences(of: "{name}", with: n)
                #expect(p.components(separatedBy: want).count == 2, "\(id) holds the line once in \(n)")
                #expect(Self.prompt(id, n) == p, "\(id) is the same bytes when built twice")
                for w in never { #expect(!p.contains(w), "\(id) asks for \(w)") }
                if list == "chat" { #expect(p.contains("\n" + want + "\nChat started"), "\(id): the line stands alone before Chat started") }
            }
        }
    }

    @Test func aLanguageChangeClearsTheSentencesOnceButKeepsWordsAndNames() throws {
        let store = try Store.temporary(), w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in true }, found: FoundAddresses(), open: { _ in Box(Mail(uid: 1, from: "", name: "", to: "", subject: "", date: nil, id: "", unread: false, parsed: Parsed(text: "", links: []))) }), model: { FolderModel(room: 5_000) { _, _ in "" } }, language: "English")
        let f = w.empty("Reparatur")
        f.said = "Das Gerät ist fertig."
        f.entries = [FolderEntry(kind: .step, words: "Gerät abholen", quote: "", mail: 1, at: .now)]
        w.unsay()
        #expect(f.said.isEmpty && f.name == "Reparatur" && f.entries.map(\.words) == ["Gerät abholen"])
    }

    /// A mailbox with one mail.
    nonisolated final class Box: MailBackend, @unchecked Sendable {
        let mail: Mail
        init(_ m: Mail) { mail = m }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { [mail] }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { mail }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws { Issue.record("nothing is sent") }
    }

    @Test func aMailInAnotherLanguageIsReadForThePersonInTheirs() async throws {
        let runs = try #require(doc["runs"]?.items)
        #expect(runs.count == 5)
        for r in runs {
            let person = s(r, "person"), m = try #require(r["mail"]), reply = try #require(r["reply"])
            var asked: [(system: String, user: String)] = []
            let store = try Store.temporary(), mail = Mail(uid: 1, from: s(m, "from"), name: s(m, "name"), to: "me@home.example", subject: s(m, "subject"), date: When.date("2027-01-04"), id: "<1@example>", unread: false, parsed: Parsed(text: s(m, "text"), links: []))
            var b = Mailbox("me@home.example", Provider(name: "Other", imap: "i", smtp: "s"))
            b.id = 1
            let box = Box(mail)
            let w = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }), model: {
                FolderModel(room: 5_000) { system, user in
                    asked.append((system, user))
                    return system.hasPrefix("You read mails") ? reply.encoded : ""
                }
            }, now: { Date(timeIntervalSince1970: 1_000) }, language: person)
            let f = w.empty("Matter")
            #expect(w.put(f, b, mail))
            try await w.read(f.id)
            let read = try #require(asked.first { $0.system.hasPrefix("You read mails") }, "\(s(r, "name"))")
            #expect(read.system.hasSuffix(PersonLanguage.line(person)), "\(s(r, "name"))")
            #expect(read.user.contains(s(m, "text")), "\(s(r, "name"))")
            for a in asked { for never in doc["never"]?.items?.compactMap(\.text) ?? [] { #expect(!a.system.contains(never)) } }
            #expect(f.entries.filter { $0.kind == .step }.map(\.words) == [s(r, "words")], "\(s(r, "name"))")
        }
    }
}
