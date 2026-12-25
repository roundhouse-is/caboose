import Foundation
import SwiftData
import Testing
@testable import Caboose

/// A chat begun on a health folder stands behind the lock again after a restore. The rules are those of the Android app, in `chat-folders.json`.
@MainActor @Suite struct ChatFoldersTests {
    private let file = URL.temporaryDirectory.appending(path: "chat-folders-\(UUID().uuidString)/test.cbk"), pass = "a good passphrase"

    private func phone() throws -> AppModel {
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        return AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "chat-folders-\(UUID().uuidString)")!, secrets: Secrets(saved: false), lock: AppLock(evaluate: { _ in true }, canEvaluate: { true }))
    }
    /// A chat begun on Your health, an Explain chat on its second paper, and a chat on another folder.
    private func full() throws -> (AppModel, ask: Chat, explain: Chat, boiler: Chat) {
        let a = try phone()
        func folder(_ name: String, _ kind: String, _ code: Int) -> Folder {
            let f = Folder(name: name, at: Date(milliseconds: 1_700_000_000_000 + code)); f.kindName = kind; f.code = code; f.state = .kept
            a.store.context.insert(f)
            return f
        }
        func chat(_ title: String, _ words: String) -> Chat {
            let c = Chat(title: title, system: ""), e = Entry(order: 0, role: .user, text: words)
            a.store.context.insert(c); a.store.context.insert(e); e.chat = c
            return c
        }
        let boiler = folder("Boiler", "", 11), health = folder("Your health", Folder.healthKind, 12)
        boiler.mails = [paper(1, "Quote")]; health.mails = [paper(5, "Letter"), paper(8, "Lab report")]
        let ask = chat("Ferritin value", "What does it mean?"), explain = chat("Explain: Lab report", HealthWords.explainAsk), other = chat("Boiler quote", "Is this fair?")
        FolderChats.mark(ask.id, health.id, a.links); FolderChats.mark(other.id, boiler.id, a.links); ExplainChats.mark(explain.id, folder: health.id, mail: 8, a.links)
        try a.store.context.save()
        return (a, ask, explain, other)
    }
    private func paper(_ id: Int, _ name: String) -> FolderMail { var m = FolderMail(); m.id = id; m.subject = name; m.paper = .shared; m.place = .inside; m.text = "Words of \(name)"; return m }
    private func locked(_ a: AppModel) throws -> Set<String> {
        Set(try a.store.context.fetch(FetchDescriptor<Chat>()).filter { a.lock.isLocked(chatId: $0.id, store: a.store, links: a.links) }.map(\.title))
    }
    private let lost = "3 chats belonged to a folder that is not on this iPhone. They open like any other chat."

    @Test func theLockIsThereAgainAfterARestore() async throws {
        let (a, _, explain, _) = try full(), b = try phone()
        _ = try await BackupMake.write(a, pass: pass, pictures: false, to: file)
        // On the next phone, there again, and on the one that made it.
        for p in [b, b, a] {
            let report = try await BackupRestore.run(p, file, pass: pass)
            #expect(try locked(p) == ["Ferritin value", "Explain: Lab report"] && !report.missing.contains { $0.hasPrefix("The lock on") })
            let ref = try #require(ExplainChats.of(explain.id, p.links)), f = try #require(p.store.folder(ref.folder))
            #expect(f.mails.first { $0.id == ref.mail }?.subject == "Lab report")
            let chats = try p.store.context.fetch(FetchDescriptor<Chat>())
            #expect(ChatListRules.folderName(for: try #require(chats.first { $0.title == "Boiler quote" }).id, folders: p.store.everyFolder, links: p.links) == "Boiler")
        }
    }
    @Test func aFileThatIsNotLockedKeepsTheLockWhereTheFolderIs() async throws {
        let (a, _, explain, _) = try full(), b = try phone()
        _ = try await BackupMake.write(a, pass: "", pictures: false, to: file)
        let here = try await BackupRestore.run(a, file, pass: "")
        #expect(try locked(a) == ["Ferritin value", "Explain: Lab report"] && !here.missing.contains(lost) && ExplainChats.of(explain.id, a.links)?.mail == 8)
        let there = try await BackupRestore.run(b, file, pass: "")
        #expect(try locked(b).isEmpty && there.missing.contains(lost) && !there.missing.contains { $0.contains("Your health") })
    }
    /// Anybody can open it. Red while a row had its mark, its paper or its place at the end.
    @Test func aFileThatIsNotLockedDoesNotSayWhichChatsAreAboutHealth() throws {
        let (a, ask, explain, _) = try full()
        var make = BackupMake(a), shut = BackupMake(a)
        let rows = try #require(make.doc(keys: false).chatFolders)
        #expect(rows.count == 3 && rows.map(\.chat) == rows.map(\.chat).sorted())
        #expect(rows.allSatisfy { $0.health == nil && $0.explains == nil && $0.paper == nil })
        #expect(Set(shut.doc(keys: true).chatFolders?.filter { $0.health == true }.map(\.chat) ?? []) == Set([ask, explain].map { $0.id.uuidString.lowercased() }))
    }
    /// Made before there were links in it: the phone that made it still knows them, and another one only what the app itself wrote.
    @Test func anOlderFileLocksWhatIsSure() async throws {
        let (a, _, _, _) = try full(), b = try phone()
        var make = BackupMake(a), doc = make.doc(keys: true)
        doc.chatFolders = nil
        try await BackupFile.write(JSONEncoder().encode(doc), doc.header, [], pass: pass, to: file)
        _ = try await BackupRestore.run(b, file, pass: pass)
        #expect(try locked(b) == ["Explain: Lab report"])
        _ = try await BackupRestore.run(a, file, pass: pass)
        #expect(try locked(a) == ["Ferritin value", "Explain: Lab report"])
    }
    /// Red while such a chat led to the only folder about health, which need not be the one of its paper.
    @Test(arguments: [("Allergy card", false), ("Lab report", true)]) func anOlderFileLocksAChatAndLeadsNowhereThatIsNotSure(paper: String, sure: Bool) async throws {
        let (a, _, explain, _) = try full(), b = try phone(), c = try phone()
        let health = try #require(a.store.everyFolder.first { $0.isHealth })
        health.mails = [self.paper(8, paper)]
        var make = BackupMake(a), doc = make.doc(keys: true)
        doc.chatFolders = nil
        try await BackupFile.write(JSONEncoder().encode(doc), doc.header, [], pass: pass, to: file)
        _ = try await BackupRestore.run(b, file, pass: pass)
        #expect(try locked(b) == ["Explain: Lab report"] && ExplainChats.of(explain.id, b.links)?.leads == sure)
        // The backup of that phone takes it on.
        _ = try await BackupMake.write(b, pass: pass, pictures: false, to: file)
        _ = try await BackupRestore.run(c, file, pass: pass)
        #expect(try locked(c) == ["Explain: Lab report"] && ExplainChats.of(explain.id, c.links)?.leads == sure)
    }
    /// Two folders about health and no paper that tells. Red while the chat opened without the lock, and again when the folder it was put under is deleted.
    @Test func anOlderFileWithTwoHealthFoldersStillLocksAChat() async throws {
        let (a, _, explain, _) = try full(), b = try phone()
        let health = try #require(a.store.everyFolder.first { $0.isHealth })
        health.mails = [paper(8, "Allergy card")]
        let mum = Folder(name: "Mum", at: Date(milliseconds: 1_700_000_000_099)); mum.kindName = Folder.healthKind; mum.code = 13; mum.state = .kept
        a.store.context.insert(mum); mum.mails = [paper(2, "Letter")]
        var make = BackupMake(a), doc = make.doc(keys: true)
        doc.chatFolders = nil
        try await BackupFile.write(JSONEncoder().encode(doc), doc.header, [], pass: pass, to: file)
        let report = try await BackupRestore.run(b, file, pass: pass)
        #expect(try locked(b) == ["Explain: Lab report"] && ExplainChats.of(explain.id, b.links)?.leads == false && !report.missing.contains { $0.contains("belonged to a folder") })
        // The folder that it was put under goes: the lock is for every folder about health, so it holds under the other.
        let ref = try #require(ExplainChats.of(explain.id, b.links))
        b.store.context.delete(try #require(b.store.folder(ref.folder)))
        #expect(try locked(b) == ["Explain: Lab report"])
        for f in b.store.everyFolder where f.isHealth { b.store.context.delete(f) }
        #expect(try locked(b).isEmpty)
    }

    @Test func theSharedCases() throws {
        let doc = try vectors("chat-folders"), texts = try #require(doc["chats"]?.fields)
        func rows(_ j: JSON?) throws -> [ChatFolders.Row]? { try j?.items.map { try JSONDecoder().decode([ChatFolders.Row].self, from: Data(JSON.array($0).encoded.utf8)) } }
        func plain(_ l: [ChatFolders.Row]?) -> [String] { (l ?? []).map { "\($0.chat) \($0.folder) \($0.createdAt) \($0.explains == true) \($0.paper ?? 0) \($0.health == true) \($0.guess == true)" } }
        #expect(plain(ChatFolders.bare(try #require(try rows(doc["bare"]?["rows"])))) == plain(try #require(try rows(doc["bare"]?["want"]))))
        for c in try #require(doc["cases"]?.items) {
            let there = (c["there"]?.items ?? []).compactMap { $0.text.flatMap { doc[$0] } }.map { j in
                let f = Folder(name: "", at: Date(milliseconds: j["createdAt"]?.count ?? 0)); f.code = j["id"]?.count ?? 0; f.kindName = j["health"]?.flag == true ? Folder.healthKind : ""
                f.mails = (c["mails"]?.items ?? []).enumerated().filter { $0.element["folder"]?.count == f.code }.map { paper($0.offset + 1, $0.element["subject"]?.text ?? "") }
                return f
            }
            var d = BackupDoc(createdAt: 1, conversations: texts.map { .init(id: $0.key, title: $0.value["title"]?.text ?? "", createdAt: 1, updatedAt: 1, pinned: nil, summary: nil, summaryUpTo: nil) },
                              messages: texts.enumerated().map { .init(id: $0.offset + 1, conversationId: $0.element.key, role: "user", content: $0.element.value["first"]?.text ?? "", createdAt: 1) }, memories: [], automations: [], servers: [],
                              chatModel: "auto", imageModel: "image", sttModel: "t", ttsModel: "s", ttsVoice: "v", ttsSpeed: nil, theme: "system", instructions: "", toolOn: [:], toolPerm: [:])
            d.chatFolders = try rows(c["sent"]); if c["in_file"]?.flag == true { d.folders = FolderCopy() }
            let got = ChatFolders.of(d, held: try rows(c["held"]) ?? [], there: there), name = Comment(rawValue: c["name"]?.text ?? "")
            let want = Dictionary(uniqueKeysWithValues: (c["kept"]?.fields ?? []).map { ($0.key, $0.value.count ?? 0) }), papers = Dictionary(uniqueKeysWithValues: (c["papers"]?.fields ?? []).map { ($0.key, $0.value.count ?? 0) })
            #expect(Dictionary(got.kept.map { ($0.chat, $0.folder) }) { a, _ in a } == want, name)
            #expect(Dictionary(got.kept.filter { $0.paper ?? 0 > 0 }.map { ($0.chat, $0.paper ?? 0) }) { a, _ in a } == papers, name)
            if let l = c["explains"]?.items { #expect(got.kept.filter { $0.explains == true }.map(\.chat) == l.compactMap(\.text), name) }
            #expect(Set(got.kept.filter { $0.guess == true }.map(\.chat)) == Set((c["guess"]?.items ?? []).compactMap(\.text)), name)
            #expect(got.lost == c["lost"]?.count, name)
        }
    }
}
