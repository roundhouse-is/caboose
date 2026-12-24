import Foundation
import Testing
@testable import Caboose

/// The cases of BackupPlanTest on Android, and what iOS needs besides.
@MainActor struct BackupPlanTests {
    private let start = When.date("2026-12-12T02:14")!
    private func placed(_ change: (inout BackupState) -> Void = { _ in }) -> BackupState { var s = BackupState(); s.place = .folder; s.since = start; change(&s); return s }
    private func good(_ at: Date) -> BackupState.Last { .init(at: at, size: 48_000_000, counts: "2 chats", to: "Google Drive") }
    private func plan(_ s: BackupState, _ days: Double = 0, keyed: Bool = true) -> BackupPlan { BackupPlan(state: s, keyed: keyed, now: start + days * BackupPlan.day) }

    @Test func somebodyWhoNeverChoseGetsWeeklyOnceThereIsAPlace() {
        #expect(!plan(BackupState()).runs && plan(BackupState()).due == nil)
        #expect(plan(placed()).runs && plan(placed()).isTime(open: true), "the first one is made as soon as there is a place")
        #expect(!plan(placed { $0.weekly = false }).runs)
    }
    @Test func theNextOneIsDueAWeekAfterTheLastGoodOne() {
        let s = placed { $0.last = good(start) }
        #expect(plan(s, 1).due == start + BackupPlan.week)
        #expect(!plan(s, 6.9).isTime(open: false) && plan(s, 7).isTime(open: false))
        #expect(!plan(s, 8.9).isTime(open: true) && plan(s, 9).isTime(open: true), "in the open app only when iOS left it out for two days")
    }
    @Test func aBackupFromBeforeDoesNotCountForANewPlace() {
        #expect(plan(placed { $0.last = good(start - 60) }).isTime(open: true))
    }
    @Test func aClockThatWentBackStopsNothing() {
        #expect(plan(placed { $0.last = good(start + 400 * BackupPlan.day) }).isTime(open: true))
        var s = placed { $0.since = start + BackupPlan.day }
        s.saved(good(start))
        #expect(plan(s).due == start + BackupPlan.week)
    }
    @Test func aLockedBackupWithoutItsPassphraseIsNeverWrittenInTheClear() {
        #expect(!plan(placed(), keyed: false).runs && plan(placed(), keyed: false).card().title == "Needs a passphrase")
        // It worked before and the passphrase is lost: it is tried, fails and says so.
        #expect(plan(placed { $0.last = good(start) }, keyed: false).runs)
        #expect(plan(placed { $0.locked = false }, keyed: false).runs, "no lock was asked for")
    }
    @Test func aFaultIsToldUntilABackupWorksOrNoneIsWanted() {
        var bad = placed { $0.failed = start; $0.fault = "That folder can no longer be reached. Choose it again."; $0.told = true; $0.again = start + BackupPlan.day }
        #expect(plan(bad).card() == .init(light: .red, title: "Not working", line: "Backups have failed since 12 Dec 2026. That folder can no longer be reached. Choose it again."))
        #expect(plan(bad).short(ended: false) == "Not working" && !plan(bad).isTime(open: false) && plan(bad, 1).isTime(open: false))
        var off = bad
        off.weekly = false
        #expect(!plan(off).fails)
        bad.saved(good(start))
        #expect(!plan(bad).fails && !bad.told && bad.again == nil && plan(bad).card().title == "Backed up")
    }
    @Test func oneThatIsAWeekLateSaysWhy() {
        let s = placed { $0.last = good(start) }
        #expect(!plan(s, 13.9).late && plan(s, 14).late)
        #expect(plan(s, 14).card().line == "iOS has not given Caboose the time for it. Tap Back up now.")
        let off = plan(s, 14).card(refresh: false)
        #expect(off.opensSettings && off.line == "Background App Refresh is off for Caboose, so backups are made only while it is open.")
    }
    @Test func theCardSaysHowItStands() {
        #expect(plan(BackupState()).card() == .init(light: .grey, title: "Not backed up", line: "Your chats are on this iPhone only."))
        #expect(plan(placed { $0.last = good(start) }, 1).card() == .init(light: .green, title: "Backed up", line: "Last backup 12 Dec 2026, 02:14. 48 MB. Google Drive."))
        #expect([BackupPlan.Stage.asking, .packing(0.4), .sending(0.4)].map { plan(placed()).card($0).title } == ["Backing up", "Backing up 40%", "Uploading 40%"])
    }
    @Test func onlyTheOldBackupsOfThisPhoneGo() {
        let mine = (1...4).map { "caboose-\($0).cbk" }
        #expect(BackupPlan.old(mine + ["caboose-0.cbk", "holiday.jpg"], Set(mine), new: "caboose-4.cbk") == ["caboose-1.cbk"])
        #expect(BackupPlan.old(mine, Set(mine), new: "caboose-1.cbk") == ["caboose-2.cbk"], "the new one stays when the clock went back")
    }
    @Test func whatAnOlderVersionDidNotWriteHasItsUsualValue() throws {
        let s = try JSONDecoder().decode(BackupState.self, from: Data(#"{"place":"drive"}"#.utf8))
        #expect(s.place == .drive && s.weekly && s.locked && s.pictures && !s.phone.isEmpty)
    }
}

/// Whole runs, with a folder of the simulator, a stand-in for Drive and one for what iOS decides.
@MainActor struct BackupRunTests {
    private final class Seen { var now = When.date("2026-12-12T02:14")!, wifi = true, unlocked = true, open = true, told = 0, wake: Date?, pauses = 0 }
    private let web: StandIn, google: DriveStandIn, app: AppModel, seen = Seen(), b: Backups, folder = URL.temporaryDirectory.appending(path: "place-\(UUID().uuidString)")

    init() throws {
        web = try StandIn(); google = DriveStandIn(web)
        let secrets = Secrets(saved: false), s = seen
        app = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: secrets)
        app.away = Away(open: { s.open }, longer: { _, _, _ in nil })
        let drive = Drive(secrets, hosts: DriveHosts(standIn: web.url), client: "1-a.apps.googleusercontent.com", carrier: DriveSend(.ephemeral)) { s.now }
        drive.pause = { _ in s.pauses += 1 }
        b = Backups(app, secrets: secrets, drive: drive)
        b.phone = BackupPhone(now: { s.now }, wifi: { s.wifi }, unlocked: { s.unlocked }, refresh: { true }, tell: { s.told += 1 }, wake: { s.wake = $0 })
        app.store.context.insert(Chat(title: "The flat", system: ""))
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }
    private var there: [String] { ((try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []).sorted() }
    private func settled() async throws { try await done("the backup") { [b] in await b.wait() } }
    private func serve() async throws { try await done("the backup that iOS started") { [b] in await b.serve() } }
    private func signIn() async throws {
        let signed = try await done("the sign-in to Drive") { [b] in await b.drive.signIn(DriveTests.browser) }
        #expect(signed)
    }
    private func look(_ file: URL) async throws -> (locked: Bool, header: BackupHeader?) { try await done("the look into \(file.lastPathComponent)") { try await BackupFile.look(file) } }
    private func open(_ file: URL, pass: String) async throws -> BackupFile.Opened {
        try await done("the opening of \(file.lastPathComponent)") { [folder] in try await BackupFile.open(file, pass: pass, to: folder.appending(path: "out")) }
    }

    @Test func theFirstOneIsMadeWhenThereIsAPlaceAndAPassphrase() async throws {
        try b.choose(folder); try await settled()
        #expect(there.isEmpty && b.card.title == "Needs a passphrase" && seen.wake == nil)
        try b.set(pass: "a good passphrase"); try await settled()
        #expect(there == ["caboose-20261212-0214.cbk"] && b.card.line.hasSuffix("\(folder.lastPathComponent).") && seen.wake == seen.now + BackupPlan.week)
        let seen = try await look(folder.appending(path: there[0]))
        #expect(seen.locked && seen.header?.chats == 1)
        #expect(try await open(folder.appending(path: there[0]), pass: "a good passphrase").media.isEmpty)
    }
    @Test func theNewestThreeStayAndThoseOfOthersToo() async throws {
        try Data("x".utf8).write(to: folder.appending(path: "caboose-20200101-0000.cbk"))
        try b.set(pass: "a good passphrase"); try b.choose(folder); try await settled()
        for _ in 0..<4 { seen.now += BackupPlan.week; try await serve() }
        #expect(there == ["caboose-20200101-0000.cbk", "caboose-20261226-0214.cbk", "caboose-20270102-0214.cbk", "caboose-20270109-0214.cbk"])
    }
    @Test func aFolderThatIsGoneIsToldOnceAndNoOtherPlaceIsTaken() async throws {
        try b.set(pass: "a good passphrase"); try b.choose(folder); try await settled()
        try FileManager.default.removeItem(at: folder)
        for _ in 0..<3 { seen.now += BackupPlan.week; try await serve() }
        #expect(b.state.fault == BackupPlace.gone.message && seen.told == 1 && b.state.failed == When.date("2026-12-19T02:14") && b.short == "Not working")
    }
    @Test func withoutWifiItWaitsAndNobodyIsTold() async throws {
        seen.wifi = false
        try b.set(pass: "a good passphrase"); try b.choose(folder); try await serve()
        #expect(there.isEmpty && seen.told == 0 && b.state.failed == nil && seen.wake == seen.now + BackupPlan.hour)
        b.byHand(); try await settled()
        #expect(there.count == 1, "by hand it may use mobile data")
    }
    @Test func anOpenFileIsMadeOnlyWhileTheIPhoneIsUnlocked() async throws {
        seen.unlocked = false
        b.locked = false; try b.choose(folder); try await serve()
        #expect(there.isEmpty && b.state.failed == nil)
        seen.unlocked = true; seen.now += BackupPlan.day; try await serve()
        #expect(there.count == 1)
    }
    @Test func aBackupGoesToDriveAndOneThatCouldNotIsSentLater() async throws {
        try await signIn()
        #expect(b.state.place == nil, "a sign-in to look for a backup chooses no place")
        try b.set(pass: "a good passphrase")
        google.first = { $0.hasPrefix("PUT") ? .json(503, "") : nil }
        b.chooseDrive(); try await settled()
        #expect(b.state.failed != nil && b.state.fault == DriveFault.line(.busy) && seen.told == 0 && seen.pauses == 4 && b.state.upload != nil)
        google.first = nil; google.forget(); seen.now += BackupPlan.hour
        try await serve()
        #expect(google.names == ["caboose-20261212-0214.cbk"] && google.puts.first?.hasPrefix("*/") == true && google.sessions.count == 1, "the same file goes on")
        #expect(b.state.upload == nil && b.card.title == "Backed up" && b.state.last?.to == "Google Drive")
        b.disconnect()
        #expect(b.state.place == nil && b.drive.account == nil && seen.wake == nil && google.names.count == 1)
    }
    @Test func aNewPassphraseDoesNotSendTheOldFile() async throws {
        try await signIn(); try b.set(pass: "a good passphrase")
        google.first = { $0.hasPrefix("PUT") ? .json(503, "") : nil }
        b.chooseDrive(); try await settled()
        google.first = nil
        try b.set(pass: "another passphrase"); try await settled()
        seen.now += BackupPlan.hour; try await serve()
        let id = try #require(google.files.last { !$0.folder }?.id), file = folder.appending(path: "got.cbk")
        try #require(google.stored(id)).write(to: file)
        #expect(try await !open(file, pass: "another passphrase").doc.isEmpty)
        #expect(!String(decoding: try Data(contentsOf: app.store.home.appending(path: "backups.json")), as: UTF8.self).contains("passphrase"))
    }
    @Test func aRestoreTouchesNeitherThePlaceNorTheSignIn() async throws {
        try await signIn(); try b.set(pass: "a good passphrase"); try b.choose(folder); try await settled()
        let before = b.state, r = Router(app)
        _ = try await done("the restore") { [folder, there] in try await r.restore(folder.appending(path: there[0]), pass: "a good passphrase") }
        #expect(b.state == before && b.keyed && b.drive.ready)
    }
    @Test func aRestoreLeavesWhatWasSeenOfTheNewsAndWhatRan() async throws {
        app.settings.newsSeen = "1.0.0"; app.keep(.init(last: "1.2.0", before: "1.1.0"))
        try b.set(pass: "a good passphrase"); try b.choose(folder); try await settled()
        app.settings.newsSeen = "2.0.0"; app.keep(.init(last: "2.2.0", before: "2.1.0"))
        let r = Router(app)
        _ = try await done("the restore") { [folder, there] in try await r.restore(folder.appending(path: there[0]), pass: "a good passphrase") }
        #expect(app.settings.newsSeen == "2.0.0" && app.ran == .init(last: "2.2.0", before: "2.1.0"))
    }
    @Test func cancelLeavesNothingBehind() async throws {
        try await signIn(); try b.set(pass: "a good passphrase"); web.hold("/upload/s3"); web.hold("/upload/s4"); web.hold("/upload/s5")
        b.chooseDrive()
        try await until { b.state.upload != nil }
        try #require(b.state.upload != nil)
        b.cancel(); try await settled()
        #expect(b.state.upload == nil && !b.busy && b.state.failed == nil && !FileManager.default.fileExists(atPath: app.store.home.appending(path: "backup").path))
    }
}
