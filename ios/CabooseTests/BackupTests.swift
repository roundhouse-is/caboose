import CryptoKit
import Foundation
import SwiftData
import Testing
import UIKit
@testable import Caboose

/// The file format, with the cases of BackupCodecTest and GcmStreamTest on Android.
@MainActor @Suite struct BackupFileTests {
    private let pass = "a good passphrase"
    private let folder = URL.temporaryDirectory.appending(path: "backup-tests-\(UUID().uuidString)")
    private var file: URL { folder.appending(path: "test.cbk") }
    private let picture = Data((0..<300_000).map { UInt8(truncatingIfNeeded: $0 &* 2_654_435_761 >> 13) })

    private func doc() -> BackupDoc {
        BackupDoc(createdAt: 1_700_000_000_000, conversations: [.init(id: "c1", title: "Visa renewal plan", createdAt: 1, updatedAt: 2, pinned: false, summary: "", summaryUpTo: 0), .init(id: "c2", title: "Second", createdAt: 1, updatedAt: 2, pinned: false, summary: "", summaryUpTo: 0)],
                  messages: [.init(id: 1, conversationId: "c1", role: "user", content: "my passport number is X123", createdAt: 1)], memories: [.init(id: 1, text: "Allergic to shellfish", source: "you", createdAt: 1)],
                  automations: [], servers: [], chatModel: "auto", imageModel: "image", sttModel: "t", ttsModel: "s", ttsVoice: "v", ttsSpeed: nil, theme: "system", instructions: "", toolOn: [:], toolPerm: [:])
    }
    private func write(_ pass: String, _ media: [BackupFile.Media]? = nil) async throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var h = doc().header
        h.encrypted = !pass.isEmpty; h.device = "Test phone"
        try await BackupFile.write(JSONEncoder().encode(doc()), h, media ?? [.init(name: "img_1.png", source: .data(picture))], pass: pass, to: file)
    }
    private func open(_ pass: String) async throws -> BackupFile.Opened { try await BackupFile.open(file, pass: pass, to: folder.appending(path: "media")) }
    private func change(_ f: (inout Data) -> Void) throws { var d = try Data(contentsOf: file); f(&d); try d.write(to: file) }

    @Test func sealsLikeTheOnePieceFormWhateverTheSizes() throws {
        var r = SystemRandomNumberGenerator()
        func bytes(_ n: Int) -> Data { Data((0..<n).map { _ in UInt8.random(in: 0...255, using: &r) }) }
        for n in [0, 1, 15, 16, 17, 31, 32, 1_000, 70_001] {
            for a in [0, 1, 16, 300] {
                let key = bytes(32), iv = bytes(12), bound = bytes(a), text = bytes(n)
                let want = try AES.GCM.seal(text, using: SymmetricKey(data: key), nonce: AES.GCM.Nonce(data: iv), authenticating: bound)
                let s = try Sealer(key: key, iv: iv, bound: bound)
                var got = Data(), rest = text[...]
                while !rest.isEmpty { let k = Int.random(in: 1...5_000); got += try s.seal(Data(rest.prefix(k))); rest = rest.dropFirst(k) }
                #expect(got == want.ciphertext && s.tag() == want.tag, "\(n) bytes, \(a) bound")
            }
        }
    }
    @Test func aLockedFileComesBackAndShowsNothing() async throws {
        try await write(pass)
        let raw = String(decoding: try Data(contentsOf: file), as: UTF8.self)
        #expect(["Visa renewal plan", "passport", "shellfish", "backup.json", "img_1", pass].allSatisfy { !raw.contains($0) })
        let o = try await open(pass), seen = try await BackupFile.look(file)
        #expect(o.media == ["img_1.png"] && (try? Data(contentsOf: folder.appending(path: "media/img_1.png"))) == picture)
        #expect(try JSONDecoder().decode(BackupDoc.self, from: o.doc).conversations.map(\.title) == ["Visa renewal plan", "Second"])
        #expect(seen.locked && seen.header?.counts == "2 chats, 1 thing about you" && seen.header?.device == "Test phone")
    }
    @Test func anotherPassphraseAChangedHeaderAndAChangedByteDoNotOpenIt() async throws {
        try await write(pass)
        await #expect(throws: ToolFault.self) { try await open("another passphrase") }
        await #expect(throws: ToolFault.self) { try await open("") }
        let whole = try Data(contentsOf: file)
        try change { d in let r = d.range(of: Data("\"chats\":2".utf8))!; d.replaceSubrange(r, with: Data("\"chats\":9".utf8)) }
        #expect(try await BackupFile.look(file).header?.chats == 9)
        await #expect(throws: ToolFault.self) { try await open(pass) }
        for cut in [whole.dropLast(), whole.prefix(60)] { try Data(cut).write(to: file); await #expect(throws: ToolFault.self) { try await open(pass) } }
        try whole.write(to: file); try change { $0[$0.count - 40] ^= 1 }
        await #expect(throws: ToolFault.self) { try await open(pass) }
    }
    @Test func anOpenFileIsAZipThatAnybodyCanRead() async throws {
        try await write("", [.init(name: "../evil.png", source: .data(Data([1]))), .init(name: "ok.png", source: .data(Data([2])))])
        let zip = try Zip(file), picture = try zip.part("media/ok.png"), seen = try await BackupFile.look(file)
        #expect(!seen.locked && seen.header?.chats == 2 && picture == Data([2]) && zip.names.contains("backup.json"))
        #expect(try await open("").media == ["ok.png"], "a name cannot lead out of the folder")
        try Data("hello".utf8).write(to: file)
        await #expect(throws: ToolFault.self) { try await BackupFile.look(file) }
    }
    @Test func aKeyOfTheAndroidAppOpensHoweverItIsTyped() {
        let key = String(repeating: "0a1b2c3d", count: 8)
        #expect(BackupKey.normal(" " + stride(from: 0, to: 64, by: 8).map { _ in "0A1B 2C3D" }.joined(separator: "-") + "\n") == key && BackupKey.normal("my pass phrase") == "my pass phrase")
        #expect([("", ""), ("short", "short"), ("long enough", ""), ("long enough", "long enouhg")].map { BackupKey.problem($0.0, $0.1) } == ["Type a passphrase first.", "Use at least 8 characters.", "Type it again in the second field.", "The two do not match."])
        #expect(BackupKey.problem("long enough", "long enough") == nil)
    }
    @Test func whatBothAppsWriteInTheirOwnWay() {
        #expect(BackupWords.file("/data/user/0/app/files/media/a.png") == "a.png" && BackupWords.file("deleted") == nil && BackupWords.file("mode:search") == nil)
        #expect(BackupWords.asked("by:auto")! == ("auto", false) && BackupWords.asked("also:first|big")! == ("big", true) && BackupWords.asked("cut") == nil)
        for (cut, reason, another) in [(true, nil, nil), (false, "signedOut", nil), (true, nil, "big"), (false, "limit", "big")] as [(Bool, String?, String?)] {
            let f = BackupWords.fault(BackupWords.ref(cut: cut, reason: reason, another: another))
            #expect(f.cut == cut && f.reason == reason && BackupWords.asked(f.tag)?.asked == another)
        }
        #expect(BackupWords.ref(cut: false, reason: "signedOut", another: nil) == "service:SignedOut:first")
        let steps = [Step(id: "1", tool: "web_search", arguments: "{}", state: .done, result: "Found", seconds: 1.5, sources: [.init(title: "Alma", url: "https://teehaus-nord.example/alma")], finds: [.init(url: "https://teehaus-nord.example/fjord", from: .tool)]), Step(id: "2", tool: "my_notes__find_page", arguments: "{}", state: .skipped, decision: .skipped, title: "Find page on My Notes")]
        #expect(BackupWords.steps(BackupWords.json(steps)) == steps && BackupWords.json(steps)!.contains("\"web.search\"") && BackupWords.json(steps)!.contains("My Notes"))
        #expect(Quote.split(Quote.join("one\n\ntwo", "What is\n\nthis?")) == ("one\n\ntwo", "What is\n\nthis?") && Quote.split("> no") == ("", "> no"))
    }
}

/// What goes into a backup and comes out of it, on one phone and from the other app.
@MainActor @Suite struct BackupTests {
    private let file = URL.temporaryDirectory.appending(path: "backup-\(UUID().uuidString)/test.cbk")
    private func phone(_ url: String = "") throws -> AppModel {
        let name = "backup-\(UUID().uuidString)", d = UserDefaults(suiteName: name)!, a = AppModel(store: try .temporary(), defaults: d, secrets: Secrets(saved: false))
        if !url.isEmpty { a.settings.servers = [ModelServer(url: url, name: Address.host(url))] }
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        return a
    }
    private func chats(_ a: AppModel) throws -> [Chat] { try a.store.context.fetch(FetchDescriptor<Chat>(sortBy: [SortDescriptor(\.created)])) }

    /// A phone with one of each. `iphone.cbk` beside the file of Android was written from it, with the passphrase of these tests.
    func full() throws -> AppModel {
        let a = try phone("https://one.example"), store = a.store
        let c = Chat(title: "The flat", system: "You are Caboose on an iPhone.")
        store.context.insert(c)
        func add(_ e: Entry) { e.order = c.entries.count; store.context.insert(e); e.chat = c }
        let front = Entry(order: 0, role: .user, kind: .photo, text: "", file: try store.keep(Data("one".utf8), as: "jpg")); add(front)
        add(Entry(order: 0, role: .user, text: "What is on these?", file: try store.keep(Data("two".utf8), as: "jpg")))
        let seen = Entry(order: 0, role: .assistant, text: "Two rooms."); seen.model = "big"; seen.asked = "auto"; seen.cost = 0.01
        seen.steps = [Step(id: "1", tool: "web_search", arguments: #"{"query":"rooms"}"#, state: .done, result: "Found", seconds: 1)]; add(seen)
        let more = Entry(order: 0, role: .assistant, text: "Three rooms."); more.model = "small"; more.asked = "small"; more.another = "small"; add(more)
        let q = Entry(order: 0, role: .user, text: "Is that in the lease?"), words = try #require(FileText(Data("page 2 shown:2\nTwo rooms and a bath.\u{c}".utf8))), lease = Attached(order: 0, name: "lease.pdf", text: words)
        q.part = "Two rooms."; q.search = true
        lease.shots = [try store.keep(Data("page".utf8), as: "jpg")]
        lease.sent = FileMessage.compose([(lease.name, words)], a.budget)[0].sent; lease.whole = true
        store.context.insert(lease); lease.entry = q; add(q)
        let drawn = Entry(order: 0, role: .assistant, kind: .picture, text: "A plan", file: try store.keep(Data("plan".utf8), as: "png")); drawn.model = "image"; add(drawn)
        let d = Document(name: "Plan", about: "What to ask", kind: .markdown); store.context.insert(d); d.chat = c
        d.add("# Plan", whole: true); d.add("# Plan\n![](picture:\(drawn.file!))", whole: true)
        add(Entry(order: 0, role: .system, kind: .document, text: DocCard(doc: d.id, name: "Plan", about: "What to ask", version: 2).kept))
        let card = Entry(order: 0, role: .system, kind: .card, text: #"{"v":1,"type":"departures","title":"Viewings","rows":[{"label":"Monday"},{"label":"Tuesday"}]}"#); card.picks = [1]; add(card)
        add(Entry(order: 0, role: .user, text: "Picked: Tuesday"))
        let f = Entry(order: 0, role: .system, kind: .fault, text: "No credit."); f.reason = "credit"; add(f)
        let repair = Folder(name: "Laptop repair", at: Date(milliseconds: 1_700_000_000_000)); repair.state = .closed; repair.code = 4_711
        repair.mails = [with(FolderMail()) { $0.id = 1; $0.box = 1; $0.uid = 7; $0.messageId = "<a@shop.example>"; $0.refs = ["<b@shop.example>", "<c@shop.example>"]; $0.sender = "help@shop.example"; $0.name = "The shop"; $0.subject = "Your laptop"; $0.at = Date(milliseconds: 1_700_000_000_000); $0.text = "It is ready on 11 January."; $0.hosts = ["shop.example"]; $0.place = .inside; $0.byPerson = true; $0.read = true; $0.readAt = Date(milliseconds: 1_700_000_100_000) },
                        with(FolderMail()) { $0.id = 2; $0.messageId = "<d@shop.example>"; $0.at = Date(milliseconds: 1_700_000_050_000); $0.why = .unsure; $0.fits = .unsure; $0.found = Date(milliseconds: 1_700_000_200_000) }]
        repair.entries = [with(FolderEntry(kind: .deadline, quote: "It is ready on 11 January.", mail: 1, at: Date(milliseconds: 1_700_000_000_000))) { $0.id = 3; $0.label = "ready"; $0.words = "Ready"; $0.value = "2027-01-12"; $0.fix = .mine; $0.fixed = Date(milliseconds: 1_700_000_300_000); $0.was = "2027-01-11"; $0.replaced = 4 },
                          with(FolderEntry(kind: .step, quote: "What is on these?", mail: 0, at: Date(milliseconds: 1_700_000_400_000))) { $0.id = 4; $0.message = c.ordered[1].id; $0.words = "Ask again"; $0.yours = true; $0.due = "2027-01-20"; $0.doubt = .asks }]
        repair.said = "It is ready."; repair.next = 5; repair.saw(Date(milliseconds: 1_700_000_100_000)); store.context.insert(repair)
        add(Entry(order: 0, role: .system, kind: .folder, text: FolderSlip(repair.id, [4]).text))
        c.summary = "They look at a flat."; c.summed = 2; c.pinned = true
        a.memories.save("Likes trains", learned: true); a.memories.save("Lives in Bern", learned: false)
        _ = try a.connections.add(name: "Notes", url: "https://notes.example/mcp", key: "note-key")
        a.settings.instructions = "Be brief."; a.settings.speed = 1.25; a.settings.look = .dark; a.settings.levels = ["calendar_add": .auto, "web_search": .off]; a.settings.jobs = ["images": JobPick(model: "draw"), "speak": JobPick(model: "say")]
        try store.context.save()
        return a
    }
    private func with<T>(_ t: T, _ to: (inout T) -> Void) -> T { var t = t; to(&t); return t }
    private func shape(_ c: Chat) -> [String] {
        c.ordered.map { e in
            let text = e.kind == .document ? DocCard.of(e).map { "\($0.name) \($0.version) \(c.paper($0.doc) != nil)" } ?? "lost" : e.kind == .folder ? "card" : e.text
            return "\(e.roleName) \(e.kindName) \(text)|\(e.part)|\(e.model ?? "-")|\(e.asked ?? "-")|\(e.another ?? "-")|\(e.file ?? "-")|\(e.gone)|\(e.search)|\(e.reason ?? "-")|\(e.picked ?? "-")|\(e.cost ?? 0)|\(e.steps.map(\.tool))|\(e.files.map { "\($0.name) \($0.status) \($0.sent) \($0.whole) \($0.shots) \(String(decoding: $0.words, as: UTF8.self))" })"
        }
    }

    @Test func allOfAPhoneComesBackOnTheNext() async throws {
        let a = try full(), old = try chats(a)[0], b = try phone()
        // What was there goes, with its pictures.
        let before = Chat(title: "Before", system: ""), e = Entry(order: 0, role: .user, text: "", file: try b.store.keep(Data("old".utf8), as: "jpg"))
        b.store.context.insert(before); b.store.context.insert(e); e.chat = before
        let h = try await BackupMake.write(a, pass: "a good passphrase", pictures: true, to: file), report = try await BackupRestore.run(b, file, pass: "a good passphrase")
        #expect(h.counts == "1 chat, 1 document, 2 things about you" && report.counts == h.counts && report.missing == ["The key of your model server is never in a backup. Enter it when you connect."])
        let all = try chats(b), new = try #require(all.first)
        #expect(all.count == 1 && new.id == old.id && new.title == "The flat" && new.pinned && new.summary == old.summary && new.summed == 2 && new.system.isEmpty)
        #expect(shape(new) == shape(old))
        #expect(new.papers[0].ordered.map(\.text) == old.papers[0].ordered.map(\.text))
        let files = Set(try FileManager.default.contentsOfDirectory(atPath: b.store.media.path)).subtracting(["connections.json"])
        let want = Set(old.entries.compactMap(\.file) + old.entries.flatMap(\.files).flatMap(\.shots))
        #expect(files == want)
        #expect(b.store.data(old.ordered[1].file!) == Data("two".utf8))
        #expect(b.memories.all.map(\.text) == ["Lives in Bern", "Likes trains"] && b.memories.all.map(\.learned) == [false, true])
        #expect(b.settings.instructions == "Be brief." && b.settings.speed == 1.25 && b.settings.look == .dark && b.settings.levels == a.settings.levels && b.settings.jobs == a.settings.jobs && !b.ready && b.settings.main == ModelServer(url: "https://one.example", name: "one.example", needsKey: true))
        #expect(b.connections.all.map(\.name) == ["Notes"] && b.connections.key(b.connections.all[0]) == "note-key")
        #expect(!FileManager.default.fileExists(atPath: file.deletingLastPathComponent().appending(path: "media").path))
    }
    /// A booking comes along, and a paper too, without its file when the backup has none.
    @Test func whatOnlyAndroidHasInAFolderIsLeftOut() throws {
        func entry(_ id: Int, _ kind: String, _ source: String, _ of: Int, by: String = "null") -> String {
            #"{"id":\#(id),"folderId":7,"kind":"\#(kind)","words":"Entry \#(id)","quote":"x","source":"\#(source)","sourceId":\#(of),"at":5,"replacedBy":\#(by),"plan":"{}"}"#
        }
        func mail(_ id: Int, _ paper: String) -> String { #"{"id":\#(id),"folderId":7,"account":"1","box":"all","uid":0,"sender":"a@shop.example","subject":"S\#(id)","at":5,"text":"x","place":"in","paper":"\#(paper)"}"# }
        let entries = [entry(1, "event", "mail", 1, by: "2"), entry(2, "event", "mail", 2), entry(3, "event", "letter", -1), entry(4, "plan", "mail", 1), entry(5, "event", "said", 9)]
        let card = UUID(), json = #"{"folders":[{"id":7,"name":"Trip","state":"kept","createdAt":5,"told":"x","filed":"no"}],"mails":[\#(mail(1, "")),\#(mail(2, "camera"))],"entries":[\#(entries.joined(separator: ","))],"files":[{"id":1,"folderId":7,"mailId":2,"name":"scan.pdf","mime":"application/pdf","size":3}]}"#
        let f = try #require(try JSONDecoder().decode(FolderCopy.self, from: Data(json.utf8)).all([1: card]).first)
        let scan = f.mails.first { $0.paper != nil }
        #expect(f.mails.map(\.subject).sorted() == ["S1", "S2"] && scan?.paper == .camera && scan?.file == nil)
        #expect(f.entries.map(\.id) == [1, 2, 3, 4, 5] && f.entries.first?.replaced == 2)
        #expect(f.entries.allSatisfy { $0.about == nil }, "a backup from before Your people says nothing of a person")
        #expect(f.entries.map(\.letter) == [nil, nil, card, nil, nil] && f.entries.map(\.posted) == [false, false, true, false, false] && f.entries[4].said && f.entries[3].plan == "{}", "a booking comes along")
    }
    @Test func aLetterGoesAlongWithItsFolder() async throws {
        let a = try phone(), b = try phone(), c = Chat(title: "Letter", system: ""), f = Folder(name: "Income", at: .now)
        f.state = .kept; a.store.context.insert(f); a.store.context.insert(c); a.store.number(f)
        let note = with(LetterNote(letter: Letter(items: [LetterItem(kind: .todo, words: "Send it")]))) { $0.home = f.id; $0.kept = true }
        let card = Entry(order: 0, role: .system, kind: .letter, text: note.text)
        a.store.context.insert(card); card.chat = c
        func event(_ words: String, _ place: Int, _ letter: UUID?) -> FolderEntry { FolderEntry(kind: .event, words: words, quote: words, mail: place, letter: letter, at: Date(timeIntervalSince1970: 5)) }
        let one = -f.numbered(), two = -f.numbered()
        await a.folders.work.add(f, [event("Came", one, card.id), event("Asked", one, card.id), event("Gone", two, UUID())])
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: true, to: file)
        let saved = try JSONDecoder().decode(BackupDoc.self, from: try await BackupFile.open(file, pass: "a good passphrase", to: file.deletingLastPathComponent().appending(path: "look")).doc)
        let message = try #require(saved.messages.first { $0.kind == "letter" }), rows = try #require(saved.folders?.entries)
        #expect(rows.map(\.source) == ["letter", "letter", "letter"] && rows.prefix(2).allSatisfy { $0.sourceId == -message.id } && rows[2].sourceId < -message.id)
        #expect(LetterNote(message.content)?.folder == f.code)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        let new = try #require(b.store.folders.first), there = try #require(try chats(b)[0].ordered.first { $0.kind == .letter }), l = new.entries
        #expect(there.letter?.home == new.id && there.letter?.kept == true && there.letter?.folder == 0)
        #expect(l.map(\.words) == ["Came", "Asked", "Gone"] && l.map(\.letter) == [there.id, there.id, nil] && l.allSatisfy(\.posted) && l[0].mail == l[1].mail && l[1].mail != l[2].mail)
        #expect(new.next > l.map { max($0.id, -$0.mail) }.max()!)
    }
    @Test func foldersGoAlongOnlyInALockedBackup() async throws {
        let a = try full(), old = try #require(a.store.shelf.first), b = try phone()
        let before = with(Folder(name: "Before", at: .now)) { $0.state = .kept }, gone = before.id
        b.store.context.insert(before)
        b.store.context.insert(MailHead(gone, 1, 7, sender: "service@werk.example", name: "Werk", subject: "Rechnung", at: .now))
        b.store.context.insert(MailBoxSpan(gone, 1)); b.store.context.insert(MailSenderSaid(gone, "service@werk.example", chance: 0.9))
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: true, to: file)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        #expect(b.store.billHeads(gone).isEmpty && b.store.billSpans(gone).isEmpty && b.store.billSenders(gone).isEmpty, "what a look kept goes with its folder")
        let all = b.store.everyFolder, new = try #require(all.first), chat = try chats(b)[0], card = try #require(chat.ordered.first { $0.kind == .folder })
        #expect(all.count == 1 && new.name == old.name && new.state == .closed && new.code == 4_711 && new.created == old.created && new.checked.milliseconds == old.checked.milliseconds && new.seen == old.seen && new.said == old.said && new.inside == 1 && new.fresh == 1)
        func plain(_ f: Folder) -> [FolderMail] { f.mails.map { m in with(m) { $0.id = 0 } } }
        #expect(plain(new) == plain(old))
        let e = new.entries, was = old.entries, map = Dictionary(uniqueKeysWithValues: zip(was.map(\.id), e.map(\.id)))
        #expect(e[1].message == chat.ordered[1].id && e[0].mail == new.mails.first { $0.messageId == "<a@shop.example>" }?.id && new.next > (e.map(\.id) + new.mails.map(\.id)).max()!)
        #expect(zip(was, e).allSatisfy { o, n in with(o) { $0.id = n.id; $0.mail = n.mail; $0.message = n.message; $0.replaced = o.replaced.flatMap { map[$0] } } == n })
        #expect(FolderSlip(card.text) == FolderSlip(new.id, [e[1].id]), "the card leads to the folder, and Undo on it to the entry")

        // An open file says nothing of them, and the folders of the phone stay.
        _ = try await BackupMake.write(a, pass: "", pictures: true, to: file)
        let o = try await BackupFile.open(file, pass: "", to: file.deletingLastPathComponent().appending(path: "look"))
        let open = try JSONDecoder().decode(BackupDoc.self, from: o.doc)
        #expect(open.folders == nil && !String(decoding: o.doc, as: UTF8.self).contains("shop.example"))
        _ = try await BackupRestore.run(b, file, pass: "")
        let again = try #require(try chats(b)[0].ordered.first { $0.kind == .folder })
        #expect(b.store.everyFolder.map(\.id) == [new.id] && FolderSlip(again.text)?.folder == new.id)
    }
    /// What a picture was made from has another name on the next phone.
    @Test func aChangedPictureKnowsItsOriginOnTheNextPhone() async throws {
        let a = try phone(), b = try phone(), c = Chat(title: "Cat", system: "")
        a.store.context.insert(c)
        func add(_ e: Entry) -> Entry { e.order = c.entries.count; a.store.context.insert(e); e.chat = c; return e }
        func file(_ s: String) throws -> String { try a.store.keep(Data(s.utf8), as: "png") }
        let asked = add(Entry(order: 0, role: .user, text: "As a drawing", file: try file("photo"))); asked.draws = true
        let first = add(Entry(order: 0, role: .assistant, kind: .picture, text: "A cat", file: try file("cat"))); first.made = Made(seed: 42, how: .edited, from: asked.id, words: "As a drawing", photo: true)
        let wish = add(Entry(order: 0, role: .user, text: "Make it red")); wish.draws = true; wish.changes = first.id; wish.sure = true
        let red = add(Entry(order: 0, role: .assistant, kind: .picture, text: "A red cat", file: try file("red"))); red.made = Made(seed: 42, how: .redrawn, from: first.id, words: "Make it red", unsure: true)
        try a.store.context.save()
        _ = try await BackupMake.write(a, pass: "", pictures: true, to: self.file)
        _ = try await BackupRestore.run(b, self.file, pass: "")
        let e = try chats(b)[0].ordered
        // The photo stands in front of its words, as on Android.
        #expect(e.map(\.kind) == [.photo, .text, .picture, .text, .picture] && e[1].draws && e[1].changes == nil && e[0].file == asked.file)
        #expect(e[2].made == Made(seed: 42, how: .edited, from: e[0].id, words: "As a drawing", photo: true))
        #expect(e[3].draws && e[3].changes == e[2].id && e[3].sure && e[4].made == Made(seed: 42, how: .redrawn, from: e[2].id, words: "Make it red", unsure: true))
        #expect(ImageMaker.photo(of: e[1], in: e)?.entry == e[0].id)
    }
    /// A photo that was only used, the one that was tapped, and why nothing was drawn.
    @Test func severalPicturesOfOneChangeComeAlong() async throws {
        let a = try phone(), b = try phone(), c = Chat(title: "Bench", system: "")
        a.store.context.insert(c)
        func add(_ e: Entry) -> Entry { e.order = c.entries.count; a.store.context.insert(e); e.chat = c; return e }
        func file(_ s: String) throws -> String { try a.store.keep(Data(s.utf8), as: "png") }
        let bench = add(Entry(order: 0, role: .assistant, kind: .picture, text: "A bench", file: try file("bench")))
        let face = add(Entry(order: 0, role: .user, kind: .photo, text: "", file: try file("face")))
        let q = add(Entry(order: 0, role: .user, text: "Swap the hats", file: try file("hat")))
        q.draws = true; q.changes = bench.id; q.sure = true; q.turned = 1
        let made = add(Entry(order: 0, role: .assistant, kind: .picture, text: "Hats", file: try file("made")))
        made.made = Made(how: .edited, from: q.id, words: "Swap the hats", photo: true, with: [.init(from: bench.id), .init(from: face.id, photo: true)])
        add(Entry(order: 0, role: .assistant, kind: .fault, text: "The server did not take these pictures together.")).without = "the photo"
        try a.store.context.save()
        _ = try await BackupMake.write(a, pass: "", pictures: true, to: self.file)
        _ = try await BackupRestore.run(b, self.file, pass: "")
        let e = try chats(b)[0].ordered, again = try #require(e.first { $0.draws })
        #expect(ImageMaker.asked(again, in: e).source?.file == q.file && ImageMaker.asked(again, in: e).with.map(\.file) == [bench.file, face.file])
        #expect(ImageChange.label(e.last { $0.kind == .picture }?.made) == "Edited from your photo, with the earlier image and another photo")
        #expect(e.last?.without == "the photo")
    }
    /// Android can hold several pictures for one prompt, and names the one that was changed by its place among them.
    @Test func thePictureOfSeveralThatWasChangedIsFound() {
        #expect(BackupWords.draws("mode:image:3:4:2:1").map { [$0.from, $0.take, $0.sure ? 1 : 0] } == [4, 2, 1] && BackupWords.draws("mode:image:1:4:-:0").map { [$0.from, $0.take] } == [4, nil])
        #expect(BackupWords.draws("mode:image:2").map { $0.from == nil && !$0.sure } == true && BackupWords.draws("mode:search") == nil && BackupWords.draws(4, sure: false) == "mode:image:1:4:-:0")
        let m = BackupWords.made(#"{"how":"edited","from":4,"take":1}"#)
        #expect(m?.made == Made(how: .edited) && m?.from == 4 && m?.take == 1)
    }
    @Test func anOpenFileHasNoKeysAndAFileWithoutPicturesSaysSo() async throws {
        let a = try full(), b = try phone("https://one.example")
        b.settings.jobs = ["chat": JobPick(model: "mine")]
        _ = try await BackupMake.write(a, pass: "", pictures: false, to: file)
        let inside = try Zip(file).part("backup.json")
        #expect(!String(decoding: try #require(inside), as: UTF8.self).contains("note-key"))
        let report = try await BackupRestore.run(b, file, pass: "")
        #expect(report.missing.contains("Pictures and files. This backup was made without them.") && report.missing.contains { $0.hasPrefix("The sign-in to 1 service.") })
        #expect(report.missing.contains { $0.hasPrefix("Folders with their mails, bills, shopping") && $0.contains("What this iPhone has of them stays") })
        let c = try chats(b)[0]
        #expect(c.ordered[0].gone && c.ordered[4].files[0].gone && c.ordered[4].turn!.tail.contains("Two rooms and a bath."), "the model still gets what it was sent")
        #expect(b.settings.jobs == ["chat": JobPick(model: "mine"), "images": JobPick(model: "draw"), "speak": JobPick(model: "say")] && b.settings.url == "https://one.example")
    }
    @Test func aFaultChangesNothing() async throws {
        let a = try full(), was = shape(try chats(a)[0])
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: true, to: file)
        await #expect(throws: ToolFault.self) { try await BackupRestore.run(a, file, pass: "wrong passphrase") }
        #expect(shape(try chats(a)[0]) == was)
    }
    /// The next message writes the prompt, since the one of the file may name another phone.
    @Test func aChatFromABackupGoesOn() async throws {
        let s = try StandIn(.words("Yes.")), (a, _) = try saved(s)
        _ = try await BackupMake.write(full(), pass: "", pictures: true, to: file)
        _ = try await BackupRestore.run(a, file, pass: "")
        let c = ChatModel(a, chat: try chats(a)[0])
        c.submit("And now?"); await c.wait()
        let body = try #require(s.chats.last?.body)
        #expect(body.contains("on the user's iPhone") && body.contains("Earlier in this chat:") && body.contains("They look at a flat.") && !body.contains("What is on these?"))
    }

    @Test func scheduledRunsComeBackWithWhatTheyDid() async throws {
        let a = try phone("https://one.example"), store = a.store, c = Chat(title: "Morning", system: "")
        let plan = Automation(number: 4), at = Date(milliseconds: 1_765_524_600_000)
        (plan.name, plan.prompt, plan.kind, plan.hour, plan.minute, plan.on, plan.tools) = ("Morning", "Brief me", "weekly:3", 7, 45, false, ["calendar_read"])
        store.context.insert(c); store.context.insert(plan)
        for (i, end) in [RunEnd.missed, .ok, .open].enumerated() {
            let r = AutomationRun(at: at + Double(i) * 60, end, end == .missed ? "" : "r\(i)")
            store.context.insert(r); r.automation = plan; r.chat = end == .ok ? c.id : nil
        }
        try store.context.save()
        _ = try await BackupMake.write(a, pass: "", pictures: true, to: file)
        let json = try #require(JSON.parse(String(decoding: try await BackupFile.open(file, pass: "", to: file.deletingLastPathComponent().appending(path: "m")).doc, as: UTF8.self)))
        #expect(json["runToolsForHelpers"]?.flag == true && json["runTools"]?["4"]?.items == [.string("calendar_read")] && json["automations"]?.items?.first?["lastStatus"]?.text == "fault" && json["runs"]?.items?.compactMap { $0["status"]?.text } == ["fault", "ok", "fault"])
        let b = try phone("https://one.example"), report = try await BackupRestore.run(b, file, pass: "")
        let back = try #require(b.store.context.fetch(FetchDescriptor<Automation>()).first)
        #expect(report.counts == "1 chat, 1 scheduled run" && back.number == 4 && back.rhythm == "Weekly, Wednesday at 07:45" && !back.on && back.tools == ["calendar_read"])
        #expect(back.history.map(\.text) == ["r2", "r1", "It did not run."] && back.history.map(\.end) == [.fault, .ok, .fault] && back.history[1].chat == c.id && back.history[0].at == at + 120)
    }
    /// A backup from before Android kept a list of runs has the last one of each, and its helpers could search the web whatever the list said.
    @Test func theLastRunOfAnOldBackupComesBack() async throws {
        let b = try phone("https://one.example"), json = #"{"version":1,"createdAt":1,"conversations":[{"id":"auto-1-100","title":"t","createdAt":1,"updatedAt":1}],"messages":[],"memories":[],"automations":[{"id":1,"name":"A","prompt":"p","kind":"hourly","hour":7,"minute":30,"lastRun":100,"lastStatus":"ok","lastResult":"fine"},{"id":2,"name":"B","prompt":"p","kind":"daily","hour":7,"minute":30}],"servers":[],"chatModel":"auto","imageModel":"image","sttModel":"t","ttsModel":"s","ttsVoice":"v","theme":"system","instructions":"","toolOn":{},"toolPerm":{},"runTools":{"1":["delegate"]}}"#
        try await BackupFile.write(Data(json.utf8), try JSONDecoder().decode(BackupDoc.self, from: Data(json.utf8)).header, [], pass: "", to: file)
        _ = try await BackupRestore.run(b, file, pass: "")
        let all = try b.store.context.fetch(FetchDescriptor<Automation>(sortBy: [SortDescriptor(\.number)])), chat = try chats(b)[0].id
        #expect(all.map(\.runs.count) == [1, 0] && all[0].runs[0].text == "fine" && all[0].runs[0].chat == chat && all[0].times == .daily && all[0].tools == ["delegate", "web_fetch", "web_search"])
    }

    /// A question asked from a folder page comes back on that page, closed as it was. Without the folders in the file it comes back as a chat.
    @Test func aQuestionKeepsItsFolder() async throws {
        let a = try phone()
        let trip = Folder(name: "Winter trip to Kornmark", at: Date(milliseconds: 1_700_000_000_000)); trip.code = 12; trip.state = .kept; a.store.context.insert(trip)
        let q = Chat(title: "Trains back on Monday", system: ""); q.folder = trip.id; q.closed = Date(milliseconds: 1_700_000_500_000); a.store.context.insert(q)
        let e = Entry(order: 0, role: .user, text: "Which train back on Monday is quickest?"); a.store.context.insert(e); e.chat = q
        try a.store.context.save()
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: file)
        let b = try phone(); _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        let back = try #require(try chats(b).first { $0.title == "Trains back on Monday" }), f = try #require(b.store.everyFolder.first { $0.code == 12 })
        #expect(back.folder == f.id && back.closed == Date(milliseconds: 1_700_000_500_000))
        try FileManager.default.removeItem(at: file)
        _ = try await BackupMake.write(a, pass: "", pictures: false, to: file)
        let c = try phone(); _ = try await BackupRestore.run(c, file, pass: "")
        #expect(try chats(c).first { $0.title == "Trains back on Monday" }?.folder == nil, "without its folder it is a chat of Chats")
    }

    /// A file that the Android app made, with one of each. BackupTest there opens the one of the iPhone.
    @Test func aBackupOfAndroidOpens() async throws {
        let from = try #require(Bundle(for: Here.self).url(forResource: "android", withExtension: "cbk")), b = try phone()
        try FileManager.default.copyItem(at: from, to: file)
        let seen = try await BackupFile.look(file)
        #expect(seen.locked && seen.header?.device == "Pixel 9" && seen.header?.counts == "2 chats, 2 documents, 2 things about you, 1 scheduled run")
        let report = try await BackupRestore.run(b, file, pass: "a good passphrase"), all = try chats(b), c = all[0]
        #expect(all.map(\.title) == ["The flat", "Research"] && c.pinned && c.summary == "They look at a flat." && c.summed == 3)
        #expect(c.folder == nil && c.closed == nil, "a chat of Chats")
        let e = c.ordered
        #expect(e.map(\.kind) == [.photo, .text, .text, .text, .text, .picture, .picture, .document, .card, .text, .fault, .memory, .folder])
        #expect(e[0].file == "img_1.png" && b.store.data("img_1.png") == Data([1, 2, 3, 4]) && e[1].file == "img_2.png" && e[1].text == "What is on these?")
        #expect(e[2].model == "big" && e[2].asked == "auto" && e[2].cost == 0.01 && e[2].steps.map(\.label) == ["Search the web", "Find page on My Notes", "Device info"])
        #expect(e[3].another == "small" && e[4].part == "Two rooms." && e[4].text == "Is that in the lease?" && e[4].search)
        #expect(e[4].files.map(\.name) == ["lease.pdf"] && e[4].files[0].text?.parts == ["Two rooms and a bath."] && e[4].turn?.tail.hasPrefix("\n\n[attached: lease.pdf | The page is read]\nAll of") == true)
        #expect(e[5].file == "img_3.png" && e[6].gone && DocCard.of(e[7]).flatMap { c.paper($0.doc)?.newest?.text } == "# Plan\n![](picture:img_3.png)")
        #expect(e[8].picks == [1] && e[9].text == "Picked: Tuesday" && e[10].service == .credit && e[11].text == "Likes trains")
        let f = try #require(b.store.everyFolder.first), inside = try #require(f.mails.first { $0.place == .inside }), l = f.entries
        #expect(f.name == "Laptop repair" && f.state == .closed && f.seen == Date(milliseconds: 2_000) && f.checked == Date(milliseconds: 2_500) && f.inside == 1 && f.fresh == 1)
        #expect(inside.refs == ["<b@shop.example>", "<c@shop.example>"] && inside.hosts == ["shop.example"] && inside.fits == .yes && inside.number == "R-12" && inside.readAt == Date(milliseconds: 2_000) && f.mails.first?.why == .unsure)
        #expect(l[0].mail == inside.id && l[0].value == "2027-01-12" && l[0].was == "2027-01-11" && l[0].mine && l[0].replaced == l[1].id && l[1].message == e[1].id && l[1].yours && l[1].due == "2027-01-20" && l[1].doubt == .asks)
        #expect(FolderSlip(e[12].text) == FolderSlip(f.id, [l[1].id]))
        #expect(all[1].ordered.map(\.kind) == [.text, .research, .text, .document] && all[1].papers.map(\.name) == ["Report"])
        #expect(all[1].folder == f.id && all[1].closed == Date(milliseconds: 8_500), "a question of the folder, closed")
        #expect(b.settings.jobs.mapValues(\.model) == ["chat": "big", "speak": "say", "images": "draw"] && b.settings.url == "https://one.example" && b.settings.levels == ["web_search": .off, "calendar_add": .ask], "on Android an event only opens as a draft, so here it asks")
        #expect(report.missing.count == 5 && report.missing.contains { $0.hasPrefix("The Always for some tools of the Android phone.") } && report.missing.contains { $0.hasPrefix("Keys for model servers: ") } && report.missing.contains { $0.contains("The key for Kagi") })
        let plan = try #require(b.store.context.fetch(FetchDescriptor<Automation>()).first)
        #expect(plan.name == "Morning" && plan.prompt == "Say good morning" && plan.times == .daily && plan.hour == 7 && plan.on && plan.tools == nil && plan.runs.isEmpty)
        #expect(b.connections.all.map(\.name) == ["My Notes", "Papers"] && b.connections.key(b.connections.all[0]) == "note-key" && b.settings.search == .builtIn)
    }
}
private final class Here {}
