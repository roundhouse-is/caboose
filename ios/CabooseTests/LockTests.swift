import Foundation
import SwiftData
import Testing
@testable import Caboose

/// The one lock of round 1 (`android/app/src/test/resources/lock.json`).
@MainActor @Suite struct LockTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let doc: JSON

    init() throws { doc = try vectors("lock") }

    private func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }

    private func phone(lock: AppLock? = nil) throws -> AppModel {
        let name = "lock-test-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        return AppModel(store: try .temporary(), defaults: defaults, secrets: Secrets(saved: false), lock: lock)
    }

    private final class Flag { var value = true }

    private func ms(_ j: JSON, _ k: String) -> TimeInterval { TimeInterval(j[k]?.count ?? 0) / 1000 }

    private func simulated(_ c: JSON) -> Bool {
        var state = AppLockState()
        if ms(c, "opened_at") != 0 { state.unlock(at: ms(c, "opened_at")) }
        if ms(c, "left_at") != 0 { state.leave(at: ms(c, "left_at")) }
        return state.shut(on: c["on"]?.flag == true, canLock: c["can_lock"]?.flag == true, now: ms(c, "now"))
    }

    // MARK: Slice 1.1: one lock, one switch

    @Test func shutCasesMatchSharedVectors() throws {
        let cases = try #require(doc["shut"]?["cases"]?.items)
        #expect(!cases.isEmpty)
        #expect(AppLockState.away * 1000 == TimeInterval(doc["away_ms"]?.count ?? 0))
        for c in cases {
            #expect(simulated(c) == (c["shut"]?.flag == true), "\(s(c, "name"))")
        }
    }

    @Test func coversCasesMatchSharedVectors() throws {
        let cases = try #require(doc["covers"]?["cases"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            #expect(AppLockCover.covers(s(c, "kind")) == (c["under"]?.flag == true), "\(s(c, "what"))")
        }
    }

    @Test func aPageUnderAnotherOneIsNotOnTheScreen() async {
        var now = Date(timeIntervalSince1970: 1_000)
        let lock = AppLock(now: { now }, evaluate: { _ in true }, canEvaluate: { true }), page = UUID()
        await lock.unlock(); lock.screenShowed(page)
        #expect(lock.showing)
        // Another page opens over it, and the person comes back to that one after two minutes and stays for ten.
        lock.screenLeft(page); lock.noteBackground(); now += 120
        lock.screenShowed(nil); now += 600
        #expect(!lock.showing && !lock.isShut)
    }

    @Test func startCardLineMatchesPhoneState() {
        #expect(AppLock.startLine(canLock: true, on: true) == "Your health asks for your screen lock. Change it in Settings, Lock.")
        #expect(AppLock.startLine(canLock: true, on: false) == nil)
        #expect(AppLock.startLine(canLock: false, on: true) == "Set a screen lock on this phone to lock your health.")
        #expect(AppLock.startLine(canLock: false, on: false) == "Set a screen lock on this phone to lock your health.")
        #expect(AppLock.settingsState(canLock: true, on: true) == "On")
        #expect(AppLock.settingsState(canLock: true, on: false) == "Off")
        #expect(AppLock.settingsState(canLock: false, on: true) == "No screen lock")
    }

    @Test func lockSettingIsOnByDefaultAndKeptOutOfBackups() throws {
        #expect(Settings().lockOn)
        let old = try JSONDecoder().decode(Settings.self, from: Data(#"{"instructions":"Be brief."}"#.utf8))
        #expect(old.lockOn)
        var off = Settings()
        off.lockOn = false
        let back = try JSONDecoder().decode(Settings.self, from: try JSONEncoder().encode(off))
        #expect(!back.lockOn)

        let app = try phone()
        app.settings.lockOn = false
        var make = BackupMake(app)
        let doc = make.doc(keys: false)
        let json = String(decoding: try JSONEncoder().encode(doc), as: UTF8.self)
        #expect(!json.contains("lockOn"))
    }

    @Test func turningOffAsksFirstAndARefusalLeavesItOn() async throws {
        var now = Date(timeIntervalSince1970: 1_000)
        var reasons: [String] = []
        var ok = false
        let lock = AppLock(now: { now }, evaluate: { reason in reasons.append(reason); return ok }, canEvaluate: { true })
        let app = try phone(lock: lock)
        #expect(app.settings.lockOn)

        await app.setLockOn(false)
        #expect(reasons == ["Turn off the lock"])
        #expect(app.settings.lockOn)

        ok = true
        await app.setLockOn(false)
        #expect(app.settings.lockOn == false)
        #expect(!lock.isShut)
        now = now.addingTimeInterval(600)
        #expect(!lock.isShut)

        await app.setLockOn(true)
        #expect(app.settings.lockOn)
        #expect(lock.isShut)
    }

    @Test func noScreenLockNeverShutsAndAsksNothing() async throws {
        var asked = 0
        let lock = AppLock(now: { Date(timeIntervalSince1970: 1_000) }, evaluate: { _ in asked += 1; return false }, canEvaluate: { false })
        let app = try phone(lock: lock)
        await app.setLockOn(false)
        #expect(app.settings.lockOn)
        #expect(asked == 0)
        let f = Folder(name: HealthWords.yourHealth, at: .now)
        f.kindName = Folder.healthKind
        #expect(!lock.isLocked(f) && !lock.isShut)
    }

    @Test func oneUnlockOpensAllHealthFoldersAndLeavingLastRelocks() async throws {
        var now = Date(timeIntervalSince1970: 1_000)
        var asked: [String] = []
        let lock = AppLock(now: { now }, evaluate: { reason in asked.append(reason); return true }, canEvaluate: { true })
        let app = try phone(lock: lock)
        let work = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English")
        let a = work.startHealth()
        let b = Folder(name: "Mum's health", at: .now)
        b.kindName = Folder.healthKind; b.state = .kept
        app.store.context.insert(b)
        try app.store.context.save()

        #expect(lock.isLocked(a) && lock.isLocked(b))
        #expect(await lock.unlock())
        #expect(asked == [HealthWords.lockReason])
        #expect(!lock.isLocked(a) && !lock.isLocked(b))

        let screen = UUID()
        lock.screenShowed(screen)
        lock.screenLeft(screen)
        now = now.addingTimeInterval(299)
        #expect(!lock.isLocked(a) && !lock.isLocked(b))
        now = now.addingTimeInterval(1)
        #expect(lock.isLocked(a) && lock.isLocked(b))

        // A chat begun on it does not ask again while the one lock is open.
        let chat = UUID()
        FolderChats.mark(chat, a.id, app.links)
        #expect(lock.lockedFolder(for: chat, store: app.store, links: app.links)?.id == a.id)
        _ = await lock.unlock()
        #expect(asked.count == 2)
        #expect(lock.lockedFolder(for: chat, store: app.store, links: app.links) == nil)

        lock.screenShowed(screen)
        lock.noteBackground()
        now = now.addingTimeInterval(299)
        #expect(lock.lockedFolder(for: chat, store: app.store, links: app.links) == nil)
        now = now.addingTimeInterval(1)
        #expect(lock.lockedFolder(for: chat, store: app.store, links: app.links)?.id == a.id)
    }

    @Test func oldPerFolderLockFlagsAreGone() throws {
        let app = try phone()
        let work = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English")
        let f = work.startHealth()
        f.locked = true
        try app.store.context.save()

        let (copy, _, _) = FolderCopy.of([f], [:])
        let json = String(decoding: try JSONEncoder().encode(copy), as: UTF8.self)
        #expect(!json.contains("locked"), "a backup writes no per-folder lock")

        let legacy = #"{"folders":[{"id":1,"name":"Your health","state":"kept","createdAt":1000,"kind":"health","locked":true}],"mails":[],"entries":[]}"#
        let back = try JSONDecoder().decode(FolderCopy.self, from: Data(legacy.utf8)).all([:])
        #expect(back.first?.locked == false, "an old per-folder flag is ignored")
    }

    @Test func lockingOneHealthFolderCoversItsPageSheetsAndChats() throws {
        let app = try phone()
        let work = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English")
        let f = work.startHealth()
        try app.store.context.save()
        let ask = UUID(), explain = UUID(), other = UUID()
        FolderChats.mark(ask, f.id, app.links)
        ExplainChats.mark(explain, folder: f.id, mail: 3, app.links)
        #expect(app.lock.healthFolder(for: ask, store: app.store, links: app.links)?.id == f.id)
        #expect(app.lock.healthFolder(for: explain, store: app.store, links: app.links)?.id == f.id)
        #expect(app.lock.healthFolder(for: other, store: app.store, links: app.links) == nil)
        let g = Folder(name: "Repair", at: .now)
        g.state = .kept
        app.store.context.insert(g)
        #expect(app.lock.healthFolder(for: g.id, about: g.id, store: app.store, links: app.links) == nil)
    }

    // MARK: Slice 1.2: what stays shut

    @Test func reachesCasesMatchSharedVectors() async throws {
        let cases = try #require(doc["reaches"]?["cases"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let on = c["on"]?.flag == true, canLock = c["can_lock"]?.flag == true
            let shut = c["shut"]?.flag == true, about = c["begun"]?.flag == true
            let flag = Flag(); flag.value = on
            var now = Date(timeIntervalSince1970: 1_000)
            let lock = AppLock(now: { now }, evaluate: { _ in true }, canEvaluate: { canLock })
            lock.isOn = { flag.value }
            if !shut, canLock, on {
                now = now.addingTimeInterval(1)
                #expect(await lock.unlock())
            }
            let f = Folder(name: HealthWords.yourHealth, at: .now)
            f.kindName = Folder.healthKind
            #expect(lock.toolChanges(f, about: about) == (c["changes"]?.flag == true), "\(s(c, "name"))")
        }
    }

    /// A chat about no folder, on a phone without Your shopping, is not a chat about Your shopping: the mail goes to the folder it was named for
    /// and not to the reader of orders, which would open it.
    @Test func aMailForAFolderIsNoOrderWhenThereIsNoShopping() async throws {
        let app = try phone(lock: AppLock(now: { Date(timeIntervalSince1970: 1_000) }, evaluate: { _ in true }, canEvaluate: { true }))
        _ = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English").startHealth()
        try app.store.context.save()
        #expect(app.store.shoppingFolder() == nil)
        let line = ChatLine(id: UUID(), at: .now, text: "Put this mail in Your health", mine: true)
        let chat = FolderTool.Chat(lines: [line], keeps: true, room: 4_000, call: "c1", shown: { [] }, show: { _ in }, about: nil, toolChanges: { [app] f, own in app.lock.toolChanges(f, about: own) })
        let args = try #require(Arguments(#"{"action":"add","name":"Your health","mail":"m1"}"#))
        #expect(try await FolderTool.run(args, chat, app.folders) == HealthWords.folderIsLockedTool)
    }

    @Test func aLockedHealthFolderIsReadByAChatAndNotChanged() async throws {
        let lock = AppLock(now: { Date(timeIntervalSince1970: 1_000) }, evaluate: { _ in true }, canEvaluate: { true })
        let app = try phone(lock: lock)
        let work = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English")
        let f = work.startHealth()
        _ = work.addTyped(f, FolderEntry(kind: .medicine, words: "5 mg", value: "Ramipril", quote: "Added by you", mail: 0, at: .now))
        _ = work.addTyped(f, FolderEntry(kind: .event, words: "Check Ramipril", quote: "Added by you", mail: 0, at: .now))
        try app.store.context.save()
        let fixed = "Nothing was changed. With the lock on, this folder is changed on its page or in a chat begun there. Tell the user to open it in Library and ask in the box on its page."
        #expect(HealthWords.folderIsLockedTool == fixed)

        var shown: [FolderSlip] = []
        let line = ChatLine(id: UUID(), at: .now, text: "Ramipril 5 mg in Your health", mine: true)
        func chat(about: UUID?) -> FolderTool.Chat {
            FolderTool.Chat(lines: [line], keeps: true, room: 4_000, call: "c1", shown: { shown }, show: { shown.append($0) }, about: about, toolChanges: { [app] f, own in app.lock.toolChanges(f, about: own) })
        }
        let read = try #require(Arguments(#"{"action":"read","name":"Your health"}"#))
        #expect(try await FolderTool.run(read, chat(about: nil), app.folders).contains("Ramipril"), "the lock is for the eye")
        shown = []
        for action in ["note", "add", "change", "remove"] {
            let args = try #require(Arguments(#"{"action":"\#(action)","name":"Your health","words":"Ramipril 5 mg"}"#))
            #expect(try await FolderTool.run(args, chat(about: nil), app.folders) == fixed, "\(action)")
        }
        #expect(shown.isEmpty)

        #expect(await lock.unlock())
        let other = try #require(Arguments(#"{"action":"note","name":"Your health","words":"Ramipril 5 mg"}"#))
        #expect(try await FolderTool.run(other, chat(about: UUID()), app.folders) == fixed)

        let own = try #require(Arguments(#"{"action":"read"}"#))
        let reply = try await FolderTool.run(own, chat(about: f.id), app.folders)
        #expect(reply.contains("Ramipril") && reply != fixed, "in a chat begun on it, open, the folder answers")
    }

    /// The card for the model joins the message that names the folder, whatever the lock says. A sender or a number in it never brings it.
    @Test func aMessageThatNamesALockedHealthFolderBringsItsCard() async throws {
        let app = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false),
                           lock: AppLock(now: { Date(timeIntervalSince1970: 1_000) }, evaluate: { _ in true }, canEvaluate: { true }))
        let work = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English")
        _ = work.addTyped(work.startHealth(), FolderEntry(kind: .medicine, words: "5 mg", value: "Ramipril", quote: "Added by you", mail: 0, at: .now))
        try app.store.context.save()
        #expect(app.lock.isShut)
        let chat = ChatModel(app)
        func tail(_ q: String) async -> String { await chat.folderTail(q, model: "any", on: nil, tool: true, before: [], waiting: { _ in }).tail }
        let got = await tail("When do I order from Your health?")
        #expect(got.contains("subject: Your health") && got.contains("call folder with the name Your health"), "\(got)")
        #expect(await tail("When do I order Ramipril?") == HealthFacts.hint("Your health"), "a bare medicine name does not attach it")
        #expect(await chat.folderTail("When do I order Ramipril?", model: "any", on: nil, tool: true, before: [], health: true, waiting: { _ in }).tail.contains("Ramipril, 5 mg"), "own health attaches it")
        #expect(await tail("What is the capital of Portugal?") == HealthFacts.hint("Your health"), "only where it stands")
    }

    @Test func noticeForAHealthChatHasNoWords() {
        let health = Notice.ready(underLock: true)
        #expect(health == .readyHealth)
        #expect(health.title == "Your answer is ready")
        #expect(health.body.isEmpty)
        let c = Bell.content(health, .always)
        #expect(c.title == "Your answer is ready" && c.body.isEmpty && c.userInfo.isEmpty)
        #expect(Notice.ready(underLock: false).title == "Answer ready")
    }

    @Test func showingAgainWithinFiveMinutesClearsTheWait() {
        var st = AppLockState()
        st.unlock(at: 0); st.leave(at: 0); st.show(at: 200)
        #expect(!st.shut(on: true, canLock: true, now: 600))
        var late = AppLockState()
        late.unlock(at: 0); late.leave(at: 0); late.show(at: 300)
        #expect(late.shut(on: true, canLock: true, now: 301))
        var bg = AppLockState()
        bg.unlock(at: 0); bg.leave(at: 0); bg.background(at: 100)
        #expect(bg.shut(on: true, canLock: true, now: 300))
    }

    @Test func theSwitchIsHiddenWithoutAScreenLock() {
        #expect(AppLock.showsSwitch(canLock: true))
        #expect(!AppLock.showsSwitch(canLock: false))
        #expect(HealthWords.lockedExplainTitle == "Explain: locked report")
    }

    @Test func explainChatTitleIsRedactedWhileShut() {
        #expect(ChatListRules.displayTitle("Explain: Befund.pdf", explain: true, locked: true) == "Explain: locked report")
        #expect(ChatListRules.displayTitle("Explain: Befund.pdf", explain: true, locked: false) == "Explain: Befund.pdf")
        #expect(ChatListRules.displayTitle("Order Ramipril", explain: false, locked: true) == "Order Ramipril")
    }

    @Test func librarySearchFindsNothingInsideALockedHealthFolder() throws {
        let app = try phone()
        let work = FolderWork(store: app.store, mail: app.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English")
        let f = work.startHealth()
        _ = work.addTyped(f, FolderEntry(kind: .medicine, words: "5 mg", value: "Ramipril", quote: "Added by you", mail: 0, at: .now))
        let chat = Chat(title: "Explain: Befund.pdf", system: "")
        app.store.context.insert(chat)
        ExplainChats.mark(chat.id, folder: f.id, mail: 1, app.links)
        let entry = Entry(order: 0, role: .user, text: "Ramipril five mg")
        app.store.context.insert(entry); entry.chat = chat
        try app.store.context.save()

        let hidden: Set<UUID> = [chat.id]
        #expect(ChatListRules.matchingChats([chat], textHits: [], query: "", folders: [f], links: app.links, hidden: hidden).count == 1, "the Chats list still shows a locked chat with its redacted title")
        #expect(ChatListRules.matchingChats([chat], textHits: [chat.id], query: "Ramipril", folders: [f], links: app.links, hidden: hidden).isEmpty)
        #expect(ChatListRules.matchingChats([chat], textHits: [chat.id], query: "Ramipril", folders: [f], links: app.links).count == 1)
        let stores = app.store.search("Ramipril").filter { !hidden.contains($0.id) }
        #expect(stores.isEmpty)
    }


    // MARK: Slice 1.3: files and the app switcher

    @Test func weakerListsHealthFilesWithLessThanComplete() {
        let files: [(name: String, protection: FileProtectionType?)] = [
            ("complete.pdf", .complete),
            ("open.pdf", .completeUnlessOpen),
            ("first.pdf", .completeUntilFirstUserAuthentication),
            ("none.pdf", nil),
            ("other.pdf", .completeUnlessOpen),
        ]
        let health: Set<String> = ["complete.pdf", "open.pdf", "first.pdf", "none.pdf"]
        #expect(FolderFiles.weaker(files, health: health) == ["open.pdf", "first.pdf", "none.pdf"])
        #expect(FolderFiles.weaker([("a.pdf", .complete)], health: ["a.pdf"]).isEmpty)
        #expect(FolderFiles.weaker([("a.pdf", nil)], health: []).isEmpty)
    }

    @Test func healthProtectionIsStrongestWhenUnlockedAndRaisedLater() {
        #expect(FolderFiles.protection(complete: true, unlocked: true) == .complete)
        #expect(FolderFiles.protection(complete: true, unlocked: false) == .completeUnlessOpen)
        #expect(FolderFiles.protection(complete: false, unlocked: true) == .completeUnlessOpen)
    }

    @Test func pagePictureFoldersAreEmptyAfterReadAndAtStart() async throws {
        let tmp = URL.temporaryDirectory
        let one = tmp.appending(path: "folder-pages-\(UUID().uuidString)"), two = tmp.appending(path: "folder-pages-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: one, withIntermediateDirectories: true)
        try Data("page".utf8).write(to: one.appending(path: "1.jpg"))
        try FileManager.default.createDirectory(at: two, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: one); try? FileManager.default.removeItem(at: two) }

        let store = try Store.temporary()
        let pdf = FolderPaperTests.pdf("A page of words")
        let file = try FolderFiles.put(store, pdf, PaperFile.pdf)
        _ = await FolderFiles.words(FolderFiles.url(store, file), file)
        #expect(!FileManager.default.fileExists(atPath: one.path), "deleted when the read ends")

        FolderFiles.clearPagePictures()
        #expect(!FileManager.default.fileExists(atPath: two.path), "deleted at each start")
    }

    @Test func shareFilesAreGoneWhenTheSheetReturnsAndAtStart() throws {
        let pdf = FolderFiles.shareFolder.appending(path: "folder-pdf").appending(path: "Your health.pdf")
        let copy = FolderFiles.shareFolder.appending(path: "papers").appending(path: "letter.pdf")
        try FileManager.default.createDirectory(at: pdf.deletingLastPathComponent(), withIntermediateDirectories: true)
        try FileManager.default.createDirectory(at: copy.deletingLastPathComponent(), withIntermediateDirectories: true)
        try Data("pdf".utf8).write(to: pdf, options: .completeFileProtection)
        try Data("copy".utf8).write(to: copy)
        FolderFiles.clearShare("folder-pdf")
        #expect(!FileManager.default.fileExists(atPath: pdf.path))
        #expect(FileManager.default.fileExists(atPath: copy.path))
        FolderFiles.clearShare()
        #expect(!FileManager.default.fileExists(atPath: FolderFiles.shareFolder.path))
    }
}
