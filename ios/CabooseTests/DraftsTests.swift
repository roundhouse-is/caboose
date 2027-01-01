import Foundation
import os
import SwiftData
import Testing
@testable import Caboose

/// Unsent drafts belong to their chat, survive a restart and disappear once sent, emptied or deleted.
@MainActor @Suite(.serialized) struct DraftsTests {
    private let face = Data("FACE".utf8), hat = Data("HATS".utf8)
    private nonisolated static let image = #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="}]}"#

    private func app(at dir: URL, suite: String) throws -> (AppModel, Router) {
        let defaults = UserDefaults(suiteName: suite)!
        let a = AppModel(store: try tempStore(at: dir), defaults: defaults, secrets: Secrets(saved: false))
        return (a, Router(a))
    }

    private func makeChat(_ a: AppModel, title: String) throws -> UUID {
        let c = Chat(title: title, system: "")
        a.store.context.insert(c)
        try a.store.context.save()
        return c.id
    }

    private func connectImages(_ a: AppModel, _ s: StandIn) throws {
        s.on("/v1/chat/completions") { _ in .words("Done.") }
        s.on("/v1/images/edits") { _ in .json(200, Self.image) }
        s.on("/v1/images/generations") { _ in .json(200, Self.image) }
        try a.connect(
            url: s.url,
            key: "",
            list: ModelList(
                models: [
                    ServerModel(id: "m", tools: true, vision: true),
                    ServerModel(id: "flux", kind: "image_generation", vision: true),
                    ServerModel(id: "image-edit", kind: "image_generation", vision: true)
                ],
                roundhouse: true,
                url: s.url
            ),
            chatModel: "m"
        )
        a.choose(.images, "flux")
    }

    private func freshDraftDir() -> URL {
        URL.temporaryDirectory.appending(path: UUID().uuidString)
    }

    private func openSaved(_ id: UUID, _ a: AppModel, _ r: Router) throws -> ChatModel {
        let c = try #require(a.store.chat(id.uuidString))
        r.open(c)
        return try #require(r.now)
    }

    @Test func eachChatHasItsOwnAfterARestart() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let words = String(repeating: "One line\n", count: 80)

        let idA: UUID, idB: UUID, idC: UUID
        do {
            let (a, r) = try app(at: dir, suite: suite)
            idA = try makeChat(a, title: "A")
            idB = try makeChat(a, title: "B")
            idC = try makeChat(a, title: "C")

            r.new()
            r.now?.draft = "half a letter"

            let ca = try openSaved(idA, a, r)
            ca.mode = .image
            ca.draft = "a red train"

            let cb = try openSaved(idB, a, r)
            #expect(cb.paste(words))

            _ = try openSaved(idC, a, r)
            await a.store.drafts.wait()
        }

        let (a, r) = try app(at: dir, suite: suite)
        r.new()
        #expect(r.now?.draft == "half a letter" && r.now?.mode == .text)
        let ca = try openSaved(idA, a, r)
        #expect(ca.draft == "a red train" && ca.mode == .image)
        let cb = try openSaved(idB, a, r)
        #expect(cb.draft.isEmpty && cb.files.all.count == 1)
        let doc = try #require(cb.files.all.first)
        #expect(doc.text.pasted && Paste.text(doc.text) == words.trimmingCharacters(in: .whitespacesAndNewlines))
        let cc = try openSaved(idC, a, r)
        #expect(cc.draft.isEmpty && cc.photos.isEmpty && cc.files.isEmpty)
    }

    @Test func photosAndChangedPickSurviveARestartAndDrop() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            r.new()
            let c = try #require(r.now)
            c.mode = .image
            c.photos = [face, hat, face]
            c.turned = 1
            c.draft = "put this hat on"
            await a.store.drafts.wait()
        }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            r.new()
            let c = try #require(r.now)
            #expect(c.mode == .image && c.draft == "put this hat on" && c.photos == [face, hat, face] && c.turned == 1)
            try #require(c.photos.count == 3)
            c.drop(photo: 0)
            await a.store.drafts.wait()
        }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            r.new()
            let c = try #require(r.now)
            #expect(c.photos == [hat, face] && c.turned == 0)
            try #require(c.photos.count == 2)
            c.drop(photo: 0)
            await a.store.drafts.wait()
        }

        let (_, r) = try app(at: dir, suite: suite)
        r.new()
        let c = try #require(r.now)
        #expect(c.photos == [face] && c.turned == nil)
    }

    @Test func attachedFileSurvivesARestart() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let fileDir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: fileDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: fileDir) }
        let lease = fileDir.appending(path: "lease.txt")
        try Data("Rent 420\nSigned".utf8).write(to: lease)

        do {
            let (a, r) = try app(at: dir, suite: suite)
            r.new()
            let c = try #require(r.now)
            c.draft = "check this"
            c.attach([lease], mine: true)
            try await until(within: .seconds(5)) { c.files.reading == nil && c.files.all.count == 1 }
            await a.store.drafts.wait()
        }

        let (_, r) = try app(at: dir, suite: suite)
        r.new()
        let c = try #require(r.now)
        #expect(c.draft == "check this")
        let doc = try #require(c.files.all.first)
        #expect(doc.name == "lease.txt" && doc.text.parts.joined(separator: "\n").contains("Rent 420"))
    }

    @Test func nothingStaysOnceSentOrEmptied() async throws {
        let s = try StandIn()
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let idA: UUID
        do {
            let (a, r) = try app(at: dir, suite: suite)
            try connectImages(a, s)
            idA = try makeChat(a, title: "A")
            let c = try openSaved(idA, a, r)
            c.draft = "with a file"
            c.photos = [face]
            #expect(c.paste("Pasted note"))
            await a.store.drafts.wait()
        }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            let c = try openSaved(idA, a, r)
            #expect(c.draft == "with a file" && c.photos == [face] && c.files.all.count == 1)
            if let doc = c.files.all.first { c.files.remove(doc) }
            try #require(c.photos.count == 1)
            c.drop(photo: 0)
            c.draft = "  "
            await a.store.drafts.wait()
        }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            let c = try openSaved(idA, a, r)
            let slot = dir.appending(path: "drafts").appending(path: idA.uuidString.lowercased())
            #expect(c.draft.isEmpty && c.photos.isEmpty && c.files.isEmpty && !FileManager.default.fileExists(atPath: slot.path))
        }

        // Sending clears the draft, the attached photos and the changed-picture pick.
        do {
            let (a, r) = try app(at: dir, suite: suite)
            try connectImages(a, s)
            r.new()
            let c = try #require(r.now)
            c.mode = .image
            c.photos = [face, hat]
            c.turned = 1
            c.draft = "sit there"
            await a.store.drafts.wait()
            do {
                let (_, r2) = try app(at: dir, suite: suite)
                r2.new()
                #expect(r2.now?.draft == "sit there" && r2.now?.turned == 1)
            }
            c.send()
            #expect(c.turned == nil)
            await c.wait()
            await a.store.drafts.wait()
        }

        let (_, r) = try app(at: dir, suite: suite)
        r.new()
        let c = try #require(r.now)
        let newDir = dir.appending(path: "drafts").appending(path: "new")
        #expect(c.draft.isEmpty && c.photos.isEmpty && c.turned == nil && c.mode == .text && !FileManager.default.fileExists(atPath: newDir.path))
    }

    @Test func temporaryChatNeverWritesAndSwitchClearsNew() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            r.new()
            r.now?.draft = "secret"
            r.now?.photos = [face]
            await a.store.drafts.wait()
            do {
                let (_, r2) = try app(at: dir, suite: suite)
                r2.new()
                #expect(r2.now?.draft == "secret")
            }
            r.setTemporary(true)
            #expect(r.now?.temporary == true && r.now?.draft == "secret" && r.now?.photos == [face])
            r.now?.draft = "even more secret"
            await a.store.drafts.wait()
        }

        let (_, r) = try app(at: dir, suite: suite)
        r.new()
        #expect(r.now?.draft.isEmpty == true && r.now?.photos.isEmpty == true)
    }

    @Test func folderQuestionDraftStaysApartFromNewChat() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let folderId: UUID

        do {
            let (a, r) = try app(at: dir, suite: suite)
            let f = Folder(name: "Boiler", at: .now)
            f.state = .kept
            a.store.context.insert(f)
            try a.store.context.save()
            folderId = f.id

            r.new()
            r.now?.draft = "general draft"

            let asking = FolderAsking(folderId)
            asking.ask(a, r)
            r.exchange?.draft = "folder draft"
            await a.store.drafts.wait()
        }

        let (a, r) = try app(at: dir, suite: suite)
        r.new()
        #expect(r.now?.draft == "general draft")
        let asking = FolderAsking(folderId)
        asking.ask(a, r)
        #expect(r.exchange?.draft == "folder draft")
    }

    @Test func deletingAChatRemovesItsDraft() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let idA: UUID

        do {
            let (a, r) = try app(at: dir, suite: suite)
            idA = try makeChat(a, title: "A")
            let c = try openSaved(idA, a, r)
            c.draft = "gone soon"
            await a.store.drafts.wait()
            do {
                let (a2, r2) = try app(at: dir, suite: suite)
                #expect(try openSaved(idA, a2, r2).draft == "gone soon")
            }
            if let chat = a.store.chat(idA.uuidString) { a.store.delete(chat) }
            await a.store.drafts.wait()
        }

        let slot = dir.appending(path: "drafts").appending(path: idA.uuidString.lowercased())
        #expect(!FileManager.default.fileExists(atPath: slot.path))
    }

    @Test func nonInteractiveChatModelNeverClobbersNewDraft() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            r.new()
            r.now?.draft = "keep me"
            await a.store.drafts.wait()
            do {
                let (_, r2) = try app(at: dir, suite: suite)
                r2.new()
                #expect(r2.now?.draft == "keep me")
            }
            let side = ChatModel(a)
            #expect(side.draft.isEmpty)
            side.holds("Other", asked: "Hi", said: "Hello")
            await a.store.drafts.wait()
        }

        let (_, r) = try app(at: dir, suite: suite)
        r.new()
        #expect(r.now?.draft == "keep me")
    }

    @Test func draftFileWithPdfPicturesAndCodesRoundTrips() async throws {
        let dir = freshDraftDir()
        let draftsDir = dir.appending(path: "drafts")
        let s1 = DraftStore(dir: draftsDir)
        let pdf = Data("%PDF-1.4\n".utf8), pageImg = Data([0xFF, 0xD8, 0xFF, 0xD9])
        var text = FileText(pages: ["", "Signed"])
        text.shown = [1]
        text.by = .phone
        let value = DraftValue(
            text: "why?",
            mode: "text",
            photos: [DraftValue.Photo(data: face, turned: false), DraftValue.Photo(data: hat, turned: true)],
            files: [DraftValue.File(name: "scan.pdf", text: text, pictures: [pageImg], codes: ["BCD"], pdf: pdf, from: "m-1")]
        )
        s1.put("chat-1", value)
        await s1.wait()

        let s2 = DraftStore(dir: draftsDir)
        #expect(s2.load("chat-1") == value)
    }

    @Test func sweepRemovesOrphansAndKeepsLiveDrafts() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let (a, _) = try app(at: dir, suite: suite)
        let liveChat = try makeChat(a, title: "Live")
        let liveFolder = Folder(name: "Open", at: .now)
        liveFolder.state = .kept
        let deadFolder = Folder(name: "Gone", at: .now)
        deadFolder.state = .removed
        a.store.context.insert(liveFolder)
        a.store.context.insert(deadFolder)
        try a.store.context.save()

        let drafts = a.store.drafts
        let liveFolderKey = DraftStore.key(chat: nil, exchange: liveFolder.id, secret: 0)
        let deadFolderKey = DraftStore.key(chat: nil, exchange: deadFolder.id, secret: 0)
        let orphanChatKey = UUID().uuidString.lowercased()
        let liveChatKey = liveChat.uuidString.lowercased()
        drafts.put("new", DraftValue(text: "new"))
        drafts.put(liveChatKey, DraftValue(text: "chat"))
        drafts.put(orphanChatKey, DraftValue(text: "orphan"))
        drafts.put(liveFolderKey, DraftValue(text: "folder"))
        drafts.put(deadFolderKey, DraftValue(text: "dead"))
        await drafts.wait()

        let partial = dir.appending(path: "drafts").appending(path: "partial")
        try FileManager.default.createDirectory(at: partial, withIntermediateDirectories: true)

        a.store.sweepDrafts()
        await drafts.wait()

        let names = Set((try? FileManager.default.contentsOfDirectory(atPath: dir.appending(path: "drafts").path)) ?? [])
        #expect(names == Set(["new", liveChatKey, liveFolderKey]))
    }

    @Test func draftProtectionUpgradesForHealthFolder() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let (a, r) = try app(at: dir, suite: suite)
        let recorded = OSAllocatedUnfairLock<[(name: String, complete: Bool)]>(initialState: [])
        a.store.drafts = DraftStore(dir: dir.appending(path: "drafts")) { data, url, complete in
            recorded.withLock { $0.append((url.lastPathComponent, complete)) }
            try data.write(to: url, options: DraftStore.writingOptions(complete: complete))
        }
        #expect(DraftStore.writingOptions(complete: true) == [.atomic, .completeFileProtection])
        #expect(DraftStore.writingOptions(complete: false) == .atomic)

        let health = Folder(name: "Your health", at: .now)
        health.kindName = Folder.healthKind
        health.state = .kept
        a.store.context.insert(health)
        try a.store.context.save()

        r.new()
        let c = try #require(r.now)
        c.draft = "private symptom"
        c.photos = [face]
        await a.store.drafts.wait()

        let slotDir = dir.appending(path: "drafts/new")
        let jsonURL = slotDir.appending(path: "draft.json")
        let before = try String(contentsOf: jsonURL, encoding: .utf8)
        #expect(before.contains(#""protected":false"#))
        #expect(recorded.withLock { $0.contains { $0.name == "draft.json" && !$0.complete } })
        recorded.withLock { $0.removeAll() }

        c.about = health.id
        await a.store.drafts.wait()
        let after = try String(contentsOf: jsonURL, encoding: .utf8)
        #expect(after.contains(#""protected":true"#))
        let upgraded = recorded.withLock { $0 }
        #expect(upgraded.contains { $0.name == "draft.json" && $0.complete })
        #expect(upgraded.contains { $0.name.hasPrefix("photo-") && $0.complete })
    }

    @Test func privateNotesDraftUsesCompleteFileProtection() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let (a, r) = try app(at: dir, suite: suite)
        let recorded = OSAllocatedUnfairLock<[(name: String, complete: Bool)]>(initialState: [])
        a.store.drafts = DraftStore(dir: dir.appending(path: "drafts")) { data, url, complete in
            recorded.withLock { $0.append((url.lastPathComponent, complete)) }
            try data.write(to: url, options: DraftStore.writingOptions(complete: complete))
        }

        let people = Folder(name: "Your people", at: .now)
        people.kindName = Folder.people
        people.state = .kept
        a.store.context.insert(people)
        try a.store.context.save()

        let asking = FolderAsking(people.id, secret: 7)
        asking.ask(a, r)
        let c = try #require(r.exchange)
        c.draft = "private note"
        c.photos = [face]
        let slot = try #require(c.draftSlot)
        await a.store.drafts.wait()

        let slotDir = dir.appending(path: "drafts").appending(path: slot)
        let jsonURL = slotDir.appending(path: "draft.json")
        let raw = try String(contentsOf: jsonURL, encoding: .utf8)
        #expect(raw.contains(#""protected":true"#))
        let writes = recorded.withLock { $0 }
        #expect(writes.contains { $0.name == "draft.json" && $0.complete })
        #expect(writes.contains { $0.name.hasPrefix("photo-") && $0.complete })
    }

    @Test func lockedDraftIsNotCachedAsEmptyOrOverwritten() async throws {
        let dir = freshDraftDir()
        let draftsDir = dir.appending(path: "drafts")
        let original = DraftValue(text: "keep health note", mode: "text", photos: [DraftValue.Photo(data: face, turned: false)])
        let s1 = DraftStore(dir: draftsDir)
        s1.put("chat-lock", original, complete: true)
        await s1.wait()

        let slotDir = draftsDir.appending(path: "chat-lock")
        let jsonURL = slotDir.appending(path: "draft.json")
        try #require(chmod(jsonURL.path, 0) == 0)
        defer { chmod(jsonURL.path, 0o600) }
        try #require((try? Data(contentsOf: jsonURL)) == nil)

        let s2 = DraftStore(dir: draftsDir)
        #expect(s2.load("chat-lock") == .empty)
        s2.put("chat-lock", DraftValue(text: "overwrite"))
        await s2.wait()

        #expect(chmod(jsonURL.path, 0o600) == 0)
        #expect(s2.load("chat-lock") == original)

        // Also when draft.json is readable but an attachment cannot be read.
        let photoURL = try #require(try FileManager.default.contentsOfDirectory(at: slotDir, includingPropertiesForKeys: nil).first { $0.lastPathComponent.hasPrefix("photo-") })
        try #require(chmod(photoURL.path, 0) == 0)
        defer { chmod(photoURL.path, 0o600) }
        try #require((try? Data(contentsOf: photoURL)) == nil)

        let s3 = DraftStore(dir: draftsDir)
        #expect(s3.load("chat-lock") == .empty)
        s3.put("chat-lock", DraftValue(text: "overwrite2"))
        await s3.wait()

        #expect(chmod(photoURL.path, 0o600) == 0)
        #expect(s3.load("chat-lock") == original)
    }

    @Test func corruptDraftReadsAsEmptyAndCanBeReplaced() async throws {
        let dir = freshDraftDir()
        let draftsDir = dir.appending(path: "drafts")
        let slotDir = draftsDir.appending(path: "chat-corrupt")
        try FileManager.default.createDirectory(at: slotDir, withIntermediateDirectories: true)
        try Data("{not json".utf8).write(to: slotDir.appending(path: "draft.json"))

        let s1 = DraftStore(dir: draftsDir)
        #expect(s1.load("chat-corrupt") == .empty)
        s1.put("chat-corrupt", DraftValue(text: "recovered"))
        await s1.wait()

        let s2 = DraftStore(dir: draftsDir)
        #expect(s2.load("chat-corrupt") == DraftValue(text: "recovered"))
    }

    @Test func backupRestoreClearsPreRestoreDrafts() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        let backupURL = dir.appending(path: "backup.cbk")
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let (a, r) = try app(at: dir, suite: suite)
        let idA = try makeChat(a, title: "Backed up")
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: backupURL)

        let chatKey = idA.uuidString.lowercased()
        a.store.drafts.put("new", DraftValue(text: "stale new"))
        a.store.drafts.put(chatKey, DraftValue(text: "stale chat"))
        await a.store.drafts.wait()
        #expect(a.store.drafts.load("new").text == "stale new")
        #expect(a.store.drafts.load(chatKey).text == "stale chat")

        await #expect(throws: ToolFault.self) {
            try await BackupRestore.run(a, backupURL, pass: "wrong passphrase")
        }
        await a.store.drafts.wait()
        #expect(a.store.drafts.load("new").text == "stale new")
        #expect(a.store.drafts.load(chatKey).text == "stale chat")

        _ = try await BackupRestore.run(a, backupURL, pass: "a good passphrase")
        // Do not wait for io: Router.restore calls new() immediately on @MainActor.
        #expect(a.store.drafts.load("new") == .empty)
        #expect(a.store.drafts.load(chatKey) == .empty)
        #expect(!FileManager.default.fileExists(atPath: dir.appending(path: "drafts/new").path))
        #expect(!FileManager.default.fileExists(atPath: dir.appending(path: "drafts").appending(path: chatKey).path))
        r.new()
        #expect(r.now?.draft.isEmpty == true)

        // clear() deletes on disk before returning so immediate load() cannot resurrect drafts.
        for i in 0..<20 {
            a.store.drafts.put("new", DraftValue(text: "in flight \(i)"))
            await a.store.drafts.wait()
            a.store.drafts.clear()
            #expect(a.store.drafts.load("new") == .empty)
            #expect(!FileManager.default.fileExists(atPath: dir.appending(path: "drafts/new").path))
        }
    }

    @Test func setTemporaryOffPreservesAndAppendsToNewDraft() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            r.new()
            r.setTemporary(true)
            a.store.drafts.put("new", DraftValue(text: "keep me", mode: "text", photos: [DraftValue.Photo(data: face, turned: false)]))
            await a.store.drafts.wait()
            r.now?.draft = "   "
            r.setTemporary(false)
            #expect(r.now?.draft == "keep me")
            #expect(r.now?.photos == [face])
            await a.store.drafts.wait()
        }

        do {
            let (a, r) = try app(at: dir, suite: suite)
            r.new()
            #expect(r.now?.draft == "keep me")
            try r.grant(.temporary)
            r.now?.draft = "added"
            r.setTemporary(false)
            #expect(r.now?.draft == "keep me\n\nadded")
            #expect(r.now?.photos == [face])
            await a.store.drafts.wait()
        }

        let (_, r2) = try app(at: dir, suite: suite)
        r2.new()
        #expect(r2.now?.draft == "keep me\n\nadded")
        #expect(r2.now?.photos == [face])
    }

    @Test func debounceCoalescesWritesAndWhitespaceIsNotCached() async throws {
        let dir = freshDraftDir()
        let draftsDir = dir.appending(path: "drafts")
        let s1 = DraftStore(dir: draftsDir)
        s1.put("chat-d", DraftValue(text: "a"))
        s1.put("chat-d", DraftValue(text: "ab"))
        s1.put("chat-d", DraftValue(text: "abc"))

        try await Task.sleep(for: .milliseconds(80))
        let jsonURL = draftsDir.appending(path: "chat-d/draft.json")
        #expect(!FileManager.default.fileExists(atPath: jsonURL.path))

        let deadline = ContinuousClock.now + .seconds(2)
        while ContinuousClock.now < deadline, DraftStore(dir: draftsDir).load("chat-d").text != "abc" {
            try await Task.sleep(for: .milliseconds(50))
        }
        #expect(DraftStore(dir: draftsDir).load("chat-d").text == "abc")

        s1.put("chat-d", DraftValue(text: "   "))
        await s1.wait()
        #expect(s1.load("chat-d") == .empty)
        #expect(s1.load("chat-d").text.isEmpty)
        #expect(!FileManager.default.fileExists(atPath: draftsDir.appending(path: "chat-d").path))
    }

    @Test func followUpDraftsAfterBeginAndCancelWaitingWork() async throws {
        let s = try StandIn()
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }

        let explainId: UUID, askId: UUID, sumId: UUID
        do {
            let (a, r) = try app(at: dir, suite: suite)
            try connectImages(a, s)

            let f = Folder(name: "Your health", at: .now)
            f.kindName = Folder.healthKind
            f.state = .kept
            a.store.context.insert(f)
            try a.store.context.save()

            let explain = ChatModel(a)
            explain.startExplain(title: "Explain", folder: f.id, paper: FolderMail(id: 1, subject: "Lab", text: "Normal"))
            explainId = try #require(explain.chat?.id)
            explain.draft = "follow up explain"
            #expect(explain.draftSlot != nil)
            try await until(within: .seconds(5)) { !explain.entries.isEmpty && !explain.busy }

            try r.grant(.ask("hello"))
            let asked = try #require(r.now)
            await asked.wait()
            askId = try #require(asked.chat?.id)
            asked.draft = "follow up ask"
            #expect(asked.draftSlot != nil)

            let inbox = Inbox(folder: dir.appending(path: "inbox"))
            try inbox.put("Long chat", mode: "summarise")
            r.receive(inbox)
            let summed = try #require(r.now)
            await summed.wait()
            sumId = try #require(summed.chat?.id)
            summed.draft = "follow up summarise"
            #expect(summed.draftSlot != nil)

            await a.store.drafts.wait()
        }

        let (a2, r2) = try app(at: dir, suite: suite)
        #expect(try openSaved(explainId, a2, r2).draft == "follow up explain")
        #expect(try openSaved(askId, a2, r2).draft == "follow up ask")
        #expect(try openSaved(sumId, a2, r2).draft == "follow up summarise")

        // Cancelling the only waiting message leaves draftSlot active on the screen.
        s.sleep(true)
        await a2.refresh()
        r2.new()
        let c = try #require(r2.now)
        c.submit("One")
        try #require(c.queue.count == 1)
        c.cancel(c.queue[0])
        #expect(c.chat == nil)
        #expect(c.draftSlot != nil)
        c.draft = "after cancel"
        await a2.store.drafts.wait()

        let (_, r3) = try app(at: dir, suite: suite)
        r3.new()
        #expect(r3.now?.draft == "after cancel")
    }

    @Test func leavingWhileReadingFileSavesDraft() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let fileDir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: fileDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: fileDir) }
        let lease = fileDir.appending(path: "lease.txt")
        try Data("Rent 420\nSigned".utf8).write(to: lease)

        let (a, r) = try app(at: dir, suite: suite)
        do {
            r.new()
            let c = try #require(r.now)
            c.attach([lease], mine: true)
            r.path = []
        }

        try await until(within: .seconds(5)) {
            r.activeChats.allSatisfy { $0.files.reading == nil }
        }
        await a.store.drafts.wait()
        #expect(a.store.drafts.load("new").files.first?.name == "lease.txt")
        let (_, r2) = try app(at: dir, suite: suite)
        r2.new()
        #expect(r2.now?.files.all.first?.name == "lease.txt")
    }

    @Test func lockedRunningChatDoesNotOverwriteDraftAfterUnlock() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let id: UUID
        do {
            let (a, r) = try app(at: dir, suite: suite)
            let health = Folder(name: "Your health", at: .now)
            health.kindName = Folder.healthKind
            health.state = .kept
            a.store.context.insert(health)
            id = try makeChat(a, title: "Lab")
            FolderChats.mark(id, health.id, a.links)
            let c = try openSaved(id, a, r)
            c.draft = "secret health draft"
            await a.store.drafts.wait()
        }

        let chatKey = id.uuidString.lowercased()
        let jsonURL = dir.appending(path: "drafts").appending(path: chatKey).appending(path: "draft.json")
        try #require(chmod(jsonURL.path, 0) == 0)
        defer { chmod(jsonURL.path, 0o600) }
        try #require((try? Data(contentsOf: jsonURL)) == nil)

        let (a2, r2) = try app(at: dir, suite: suite)
        let chat = try #require(a2.store.chat(id.uuidString))
        let live = r2.model(chat)
        live.readsPeople = 1
        r2.hold(live)
        defer { live.readsPeople = 0 }
        #expect(live.draftSlot == nil)
        #expect(live.draft.isEmpty)

        // Calling openDraft(keepCurrent: true) while locked still leaves draftSlot nil.
        live.openDraft(keepCurrent: true)
        #expect(live.draftSlot == nil)

        #expect(chmod(jsonURL.path, 0o600) == 0)
        let reopened = r2.model(chat)
        #expect(reopened === live)
        #expect(reopened.draftSlot == chatKey)
        #expect(reopened.draft == "secret health draft")

        reopened.draft = "updated after unlock"
        await a2.store.drafts.wait()
        #expect(DraftStore(dir: dir.appending(path: "drafts")).load(chatKey).text == "updated after unlock")
    }

    @Test func newAndFolderAskReuseReadingChatAndEndFlushes() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let fileDir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: fileDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: fileDir) }
        let lease = fileDir.appending(path: "lease.txt")
        try Data("Rent 420\nSigned".utf8).write(to: lease)

        let (a, r) = try app(at: dir, suite: suite)
        r.new()
        let first = try #require(r.now)
        first.attach([lease], mine: true)
        r.path = []

        r.new()
        let second = try #require(r.now)
        #expect(second === first)
        second.draft = "typed while reading"
        try await until(within: .seconds(5)) { first.files.reading == nil && second.files.reading == nil }
        await a.store.drafts.wait()
        let savedNew = a.store.drafts.load("new")
        #expect(savedNew.text == "typed while reading")
        #expect(savedNew.files.first?.name == "lease.txt")

        // FolderAsking.end holds while reading, reuses on reopen, and flushes pending writes.
        let f = Folder(name: "Boiler", at: .now)
        f.state = .kept
        a.store.context.insert(f)
        try a.store.context.save()
        let folderKey = DraftStore.key(chat: nil, exchange: f.id, secret: 0)
        let draftsDir = dir.appending(path: "drafts")
        let wrote = OSAllocatedUnfairLock<Bool>(initialState: false)
        a.store.drafts = DraftStore(dir: draftsDir, debounceMs: 10_000) { data, url, complete in
            try data.write(to: url, options: DraftStore.writingOptions(complete: complete))
            if url.lastPathComponent == "draft.json" && url.deletingLastPathComponent().lastPathComponent == folderKey {
                wrote.withLock { $0 = true }
            }
        }

        let asking = FolderAsking(f.id)
        asking.ask(a, r)
        let q1 = try #require(r.exchange)
        q1.draft = "folder note"
        asking.close(a, r)

        let deadline = ContinuousClock.now + .seconds(2)
        while ContinuousClock.now < deadline, !wrote.withLock({ $0 }) {
            try await Task.sleep(for: .milliseconds(20))
        }
        #expect(wrote.withLock { $0 })
        #expect(DraftStore(dir: draftsDir).load(folderKey).text == "folder note")

        let folderFileDir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folderFileDir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folderFileDir) }
        let folderLease = folderFileDir.appending(path: "lease.txt")
        try Data("Rent 420\nSigned".utf8).write(to: folderLease)

        asking.ask(a, r)
        let q1b = try #require(r.exchange)
        q1b.attach([folderLease], mine: true)
        asking.close(a, r)
        #expect(r.activeChats.contains(q1b))

        asking.ask(a, r)
        let q2 = try #require(r.exchange)
        #expect(q2 === q1b)
        try await until(within: .seconds(5)) { q1b.files.reading == nil && q2.files.reading == nil }
        await a.store.drafts.wait()
        #expect(a.store.drafts.load(folderKey).text == "folder note")
        #expect(a.store.drafts.load(folderKey).files.first?.name == "lease.txt")
    }

    private func gatedRead(on c: ChatModel, name: String = "note.txt", payload: Data = Data("Rent 420".utf8)) -> (started: AsyncStream<Void>, release: () -> Void) {
        let (started, startedCont) = AsyncStream.makeStream(of: Void.self)
        let (gate, gateCont) = AsyncStream.makeStream(of: Void.self)
        let mail = Mail(
            uid: 1,
            from: "a@example.test",
            name: "Sender",
            to: "b@example.test",
            subject: "Lease",
            date: nil,
            id: "<\(UUID().uuidString)@example.test>",
            unread: false,
            parsed: Parsed(text: "See file", attachments: [Parsed.Attachment(name: name, size: payload.count, part: "2")])
        )
        c.files.add(mails: [(box: 1, mail: mail)], skip: [], sees: false, pictures: 0) { _, _, _ in
            startedCont.yield()
            startedCont.finish()
            for await _ in gate { break }
            return payload
        }
        return (started, { gateCont.yield(); gateCont.finish() })
    }

    @Test func continuesDetachesReadingFilesOnTemporaryAndGrantNew() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let (a, r) = try app(at: dir, suite: suite)

        // setTemporary(true) must detach now.files so the replaced chat is not held in running.
        r.new()
        let first = try #require(r.now)
        first.draft = "draft"
        let g1 = gatedRead(on: first, name: "temp.txt")
        defer { g1.release() }
        for await _ in g1.started { break }
        #expect(first.files.reading != nil)

        r.setTemporary(true)
        let temp = try #require(r.now)
        #expect(temp.temporary)
        #expect(first.files.reading == nil)
        #expect(!r.activeChats.contains(first))
        #expect(r.readingDraft() == nil)

        r.new()
        let afterTemp = try #require(r.now)
        #expect(afterTemp !== first && afterTemp !== temp)
        g1.release()
        try await until(within: .seconds(5)) { temp.files.reading == nil }
        await a.store.drafts.wait()
        #expect(a.store.drafts.load("new") == .empty)

        // grant(.new) must detach now.files so new() -> readingDraft() returns the replacement chat.
        r.new()
        let prev = try #require(r.now)
        prev.draft = "keep"
        let g2 = gatedRead(on: prev, name: "granted.txt")
        defer { g2.release() }
        for await _ in g2.started { break }
        #expect(prev.files.reading != nil)

        try r.grant(.new)
        let next = try #require(r.now)
        #expect(next !== prev)
        #expect(prev.files.reading == nil)
        #expect(!r.activeChats.contains(prev))

        r.path = []
        r.new()
        let reopened = try #require(r.now)
        #expect(reopened === next)
        g2.release()
        try await until(within: .seconds(5)) { next.files.reading == nil }
        await a.store.drafts.wait()
        #expect(a.store.drafts.load("new").files.contains { $0.name == "granted.txt" })
        #expect(prev.files.all.isEmpty)
    }

    @Test func restoreStopsAndDropsReadingChatsWithoutRewritingDrafts() async throws {
        let dir = freshDraftDir(), suite = "drafts-\(UUID().uuidString)"
        let backupURL = dir.appending(path: "backup.cbk")
        defer { UserDefaults.standard.removePersistentDomain(forName: suite) }
        let (a, r) = try app(at: dir, suite: suite)
        let f = Folder(name: "Boiler", at: .now)
        f.state = .kept
        a.store.context.insert(f)
        try a.store.context.save()
        let folderKey = DraftStore.key(chat: nil, exchange: f.id, secret: 0)
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: backupURL)

        // One reading chat already held in running (closed folder question) and one active in path.
        let asking = FolderAsking(f.id)
        asking.ask(a, r)
        let held = try #require(r.exchange)
        held.draft = "pre-restore folder"
        let gHeld = gatedRead(on: held, name: "held.txt")
        defer { gHeld.release() }
        for await _ in gHeld.started { break }
        asking.close(a, r)
        #expect(r.activeChats.contains(held))

        r.new()
        let active = try #require(r.now)
        active.draft = "pre-restore new"
        let gActive = gatedRead(on: active, name: "active.txt")
        defer { gActive.release() }
        for await _ in gActive.started { break }
        #expect(active.files.reading != nil)

        _ = try await r.restore(backupURL, pass: "a good passphrase")
        #expect(!r.activeChats.contains(active))
        #expect(!r.activeChats.contains(held))
        #expect(r.readingDraft() == nil)
        #expect(r.readingDraft(exchange: f.id, secret: 0) == nil)

        r.new()
        let fresh = try #require(r.now)
        #expect(fresh !== active)
        #expect(fresh.draft.isEmpty && fresh.files.isEmpty)

        gHeld.release()
        gActive.release()
        try await until(within: .seconds(5)) { active.files.reading == nil && held.files.reading == nil }
        await a.store.drafts.wait()
        #expect(a.store.drafts.load("new") == .empty)
        #expect(a.store.drafts.load(folderKey) == .empty)
        #expect(active.files.all.isEmpty && held.files.all.isEmpty)

        // An open exchange reading a file during restore must also stop and not write back.
        let asking2 = FolderAsking(f.id)
        asking2.ask(a, r)
        let openEx = try #require(r.exchange)
        openEx.draft = "pre-restore open exchange"
        let gOpen = gatedRead(on: openEx, name: "open.txt")
        defer { gOpen.release() }
        for await _ in gOpen.started { break }
        _ = try await r.restore(backupURL, pass: "a good passphrase")
        #expect(r.exchange == nil)
        gOpen.release()
        try await until(within: .seconds(5)) { openEx.files.reading == nil }
        await a.store.drafts.wait()
        #expect(a.store.drafts.load(folderKey) == .empty)
        #expect(openEx.files.all.isEmpty)
    }
}
