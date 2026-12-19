import Foundation
import SwiftData
import Testing
@testable import Caboose

/// The one lock of round 1 (`android/app/src/test/resources/lock.json`).
@MainActor @Suite struct LockTests {
    let doc: JSON

    init() throws { doc = try vectors("lock") }

    private func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }

    private func phone(lock: AppLock? = nil) throws -> AppModel {
        let name = "lock-test-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        return AppModel(store: try .temporary(), defaults: defaults, secrets: Secrets(saved: false), lock: lock)
    }

    private final class Flag { var value = true }

    private func simulated(_ c: JSON) -> Bool {
        var state = AppLockState(), now: TimeInterval = 0
        for e in c["events"]?.items ?? [] {
            switch s(e, "kind") {
            case "unlock": state.unlock(at: now)
            case "show": state.show(at: now)
            case "leave": state.leave(at: now)
            case "background": state.background(at: now)
            case "tick": now += Double(e["seconds"]?.count ?? 0)
            default: break
            }
        }
        return state.shut(on: c["on"]?.flag == true, canLock: c["can_lock"]?.flag == true, now: now)
    }

    // MARK: Slice 1.1: one lock, one switch

    @Test func shutCasesMatchSharedVectors() throws {
        let cases = try #require(doc["shut"]?["cases"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            #expect(simulated(c) == (c["expect"]?.flag == true), "\(s(c, "name"))")
        }
    }

    @Test func coversCasesMatchSharedVectors() throws {
        let cases = try #require(doc["covers"]?["cases"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            #expect(AppLockCover.covers(kind: s(c, "kind"), target: s(c, "target")) == (c["expect"]?.flag == true), "\(s(c, "name"))")
        }
    }

    @Test func startCardLineMatchesPhoneState() {
        #expect(AppLock.startLine(canLock: true, on: true) == "Your health asks for your screen lock. Change it in Settings, Lock.")
        #expect(AppLock.startLine(canLock: true, on: false) == nil)
        #expect(AppLock.startLine(canLock: false, on: true) == "Set a screen lock on this phone to lock Your health.")
        #expect(AppLock.startLine(canLock: false, on: false) == "Set a screen lock on this phone to lock Your health.")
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
}
