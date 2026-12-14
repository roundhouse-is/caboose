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
        #expect(seen.locked && seen.header?.counts == "2 chats, 1 memory" && seen.header?.device == "Test phone")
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
        let steps = [Step(id: "1", tool: "web_search", arguments: "{}", state: .done, result: "Found", seconds: 1.5), Step(id: "2", tool: "my_notes__find_page", arguments: "{}", state: .skipped, decision: .skipped, title: "Find page on My Notes")]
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
        add(Entry(order: 0, role: .system, kind: .folder, text: "8D3B7B5E-0000-4000-8000-000000000001"))
        c.summary = "They look at a flat."; c.summed = 2; c.pinned = true
        a.memories.save("Likes trains", learned: true); a.memories.save("Lives in Bern", learned: false)
        _ = try a.connections.add(name: "Notes", url: "https://notes.example/mcp", key: "note-key")
        a.settings.instructions = "Be brief."; a.settings.speed = 1.25; a.settings.look = .dark; a.settings.levels = ["calendar_add": .auto, "web_search": .off]; a.settings.jobs = ["images": JobPick(model: "draw"), "speak": JobPick(model: "say")]
        try store.context.save()
        return a
    }
    private func shape(_ c: Chat) -> [String] {
        c.ordered.map { e in
            let text = e.kind == .document ? DocCard.of(e).map { "\($0.name) \($0.version) \(c.paper($0.doc) != nil)" } ?? "lost" : e.text
            return "\(e.roleName) \(e.kindName) \(text)|\(e.part)|\(e.model ?? "-")|\(e.asked ?? "-")|\(e.another ?? "-")|\(e.file ?? "-")|\(e.gone)|\(e.search)|\(e.reason ?? "-")|\(e.picked ?? "-")|\(e.cost ?? 0)|\(e.steps.map(\.tool))|\(e.files.map { "\($0.name) \($0.status) \($0.sent) \($0.whole) \($0.shots) \(String(decoding: $0.words, as: UTF8.self))" })"
        }
    }

    @Test func allOfAPhoneComesBackOnTheNext() async throws {
        let a = try full(), old = try chats(a)[0], b = try phone()
        // What was there goes, with its pictures.
        let before = Chat(title: "Before", system: ""), e = Entry(order: 0, role: .user, text: "", file: try b.store.keep(Data("old".utf8), as: "jpg"))
        b.store.context.insert(before); b.store.context.insert(e); e.chat = before
        let h = try await BackupMake.write(a, pass: "a good passphrase", pictures: true, to: file), report = try await BackupRestore.run(b, file, pass: "a good passphrase")
        #expect(h.counts == "1 chat, 1 document, 2 memories" && report.counts == h.counts && report.missing == ["The key of your model server is never in a backup. Enter it when you connect."])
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

    /// A file that the Android app made, with one of each. BackupTest there opens the one of the iPhone.
    @Test func aBackupOfAndroidOpens() async throws {
        let from = try #require(Bundle(for: Here.self).url(forResource: "android", withExtension: "cbk")), b = try phone()
        try FileManager.default.copyItem(at: from, to: file)
        let seen = try await BackupFile.look(file)
        #expect(seen.locked && seen.header?.device == "Pixel 9" && seen.header?.counts == "2 chats, 2 documents, 2 memories, 1 scheduled run")
        let report = try await BackupRestore.run(b, file, pass: "a good passphrase"), all = try chats(b), c = all[0]
        #expect(all.map(\.title) == ["The flat", "Research"] && c.pinned && c.summary == "They look at a flat." && c.summed == 3)
        let e = c.ordered
        #expect(e.map(\.kind) == [.photo, .text, .text, .text, .text, .picture, .picture, .document, .card, .text, .fault, .memory])
        #expect(e[0].file == "img_1.png" && b.store.data("img_1.png") == Data([1, 2, 3, 4]) && e[1].file == "img_2.png" && e[1].text == "What is on these?")
        #expect(e[2].model == "big" && e[2].asked == "auto" && e[2].cost == 0.01 && e[2].steps.map(\.label) == ["Search the web", "Find page on My Notes", "Device info"])
        #expect(e[3].another == "small" && e[4].part == "Two rooms." && e[4].text == "Is that in the lease?" && e[4].search)
        #expect(e[4].files.map(\.name) == ["lease.pdf"] && e[4].files[0].text?.parts == ["Two rooms and a bath."] && e[4].turn?.tail.hasPrefix("\n\n[attached: lease.pdf | The page is read]\nAll of") == true)
        #expect(e[5].file == "img_3.png" && e[6].gone && DocCard.of(e[7]).flatMap { c.paper($0.doc)?.newest?.text } == "# Plan\n![](picture:img_3.png)")
        #expect(e[8].picks == [1] && e[9].text == "Picked: Tuesday" && e[10].service == .credit && e[11].text == "Likes trains")
        #expect(all[1].ordered.map(\.kind) == [.text, .research, .text, .document] && all[1].papers.map(\.name) == ["Report"])
        #expect(b.settings.jobs.mapValues(\.model) == ["chat": "big", "speak": "say", "images": "draw"] && b.settings.url == "https://one.example" && b.settings.levels == ["web_search": .off, "calendar_add": .ask], "on Android an event only opens as a draft, so here it asks")
        #expect(report.missing.count == 4 && report.missing.contains { $0.hasPrefix("Keys for model servers: ") } && report.missing.contains { $0.contains("The key for Kagi") })
        let plan = try #require(b.store.context.fetch(FetchDescriptor<Automation>()).first)
        #expect(plan.name == "Morning" && plan.prompt == "Say good morning" && plan.times == .daily && plan.hour == 7 && plan.on && plan.tools == nil && plan.runs.isEmpty)
        #expect(b.connections.all.map(\.name) == ["My Notes", "Papers"] && b.connections.key(b.connections.all[0]) == "note-key" && b.settings.search == .builtIn)
    }
}
private final class Here {}
