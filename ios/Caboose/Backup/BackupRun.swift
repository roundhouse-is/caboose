import BackgroundTasks
import CryptoKit
import Network
import UIKit
import UserNotifications

/// What backups need of iOS. A test puts its own here.
struct BackupPhone {
    nonisolated static let notice = "backup"
    static let weekly = "\(Bundle.main.bundleIdentifier ?? "").weekly"

    var now: () -> Date = { .now }
    /// There is a network that costs nothing.
    /// iOS gives the first state at once. When it does not, the network counts as one that costs.
    var wifi: () async -> Bool = { await first(within: .seconds(10)) { for await p in NWPathMonitor() { return p.status == .satisfied && !p.isExpensive }; return false } ?? false }
    var unlocked: () -> Bool = { UIApplication.shared.isProtectedDataAvailable }
    /// iOS may start Caboose by itself.
    var refresh: () -> Bool = { UIApplication.shared.backgroundRefreshStatus == .available }
    /// Says that a backup was not made. Why stands in the app, because a notice can be read on a locked iPhone.
    var tell: @MainActor () async -> Void = {
        let c = UNMutableNotificationContent()
        c.title = "Backup not made"; c.body = "Open Caboose to see why."; c.sound = .default
        _ = await Notices.center.add(UNNotificationRequest(identifier: notice, content: c, trigger: nil))
    }
    /// Asks iOS to start Caboose at this time or later. Nil takes the wish back.
    var wake: @MainActor (Date?) -> Void = { ask($0) }

    static func ask(_ at: Date?) {
        guard let at else { return BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: weekly) }
        let r = BGProcessingTaskRequest(identifier: weekly)
        r.requiresExternalPower = true; r.requiresNetworkConnectivity = true; r.earliestBeginDate = at
        try? BGTaskScheduler.shared.submit(r)
    }
}

/// Backups to the chosen place, by hand and by themselves. A person chooses the place and switches it on. No model can start, read or delete one.
@Observable final class Backups: Woken {
    private unowned let app: AppModel
    private let secrets: Secrets, file: URL, folder: URL
    let drive: Drive
    @ObservationIgnored var phone = BackupPhone()
    private(set) var state: BackupState { didSet { if state != oldValue { save() } } }
    private(set) var stage: BackupPlan.Stage?
    /// Why the one that the person asked for was not made.
    private(set) var wrong: String?
    private(set) var keyed: Bool
    @ObservationIgnored private var work: Task<Void, Never>?
    @ObservationIgnored private var waking: Task<Void, Never>?
    /// The person ended it, so nothing of it is kept.
    @ObservationIgnored private var dropped = false
    static let files = "Files", google = "Google Drive"

    init(_ app: AppModel, secrets: Secrets, drive: Drive? = nil) {
        self.app = app; self.secrets = secrets; self.drive = drive ?? Drive(secrets)
        file = app.store.home.appending(path: "backups.json"); folder = app.store.home.appending(path: "backup")
        state = (try? JSONDecoder().decode(BackupState.self, from: Data(contentsOf: file))) ?? BackupState()
        keyed = !secrets[.backup].isEmpty || secrets.look(.backup) == .notNow
        // What was cut off while it was packed.
        if state.upload == nil { try? FileManager.default.removeItem(at: folder) }
    }
    private func save() { try? JSONEncoder().encode(state).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }

    var rules: BackupPlan { BackupPlan(state: state, keyed: keyed, now: phone.now()) }
    var card: BackupPlan.Card { rules.card(stage, wrong: wrong, refresh: phone.refresh()) }
    var short: String { rules.short(ended: drive.account.map { !$0.ended.isEmpty } ?? false) }
    var busy: Bool { stage != nil }
    /// The chats are being read for a backup.
    var packs: Bool { if case .packing = stage { true } else { false } }
    private var packed: URL { folder.appending(path: "drive.cbk") }

    // MARK: Choices

    func choose(_ url: URL) throws {
        let mark = try BackupPlace.mark(url)
        drop()
        state.bookmark = mark; state.folder = url.lastPathComponent; state.mine = []
        place(.folder)
    }
    /// After a sign-in.
    func chooseDrive() { place(.drive) }
    private func place(_ p: BackupState.Place) { wrong = nil; state.place = p; state.anew(phone.now()); go() }
    func disconnect() {
        if state.place == .drive { cancel(); state.place = nil }
        drop(); drive.disconnect(); wrong = nil
        plan()
    }
    var weekly: Bool { get { state.weekly } set { state.weekly = newValue; go() } }
    var pictures: Bool { get { state.pictures } set { state.pictures = newValue } }
    var locked: Bool { get { state.locked } set { state.locked = newValue; wrong = nil; go() } }
    func set(pass: String) throws {
        try secrets.put(BackupKey.normal(pass), in: .backup)
        keyed = true; wrong = nil
        state.upload?.print = ""
        // What was made for this place stays good, and the next one has the new passphrase.
        if state.failed != nil || rules.late { state.anew(phone.now()) }
        go()
    }
    private func go() { plan(); waking = Task { await wake() } }

    // MARK: Starts

    /// Tells iOS when the next one is due.
    func plan() {
        let now = phone.now()
        phone.wake([rules.next, waits ? max(state.again ?? now, now) : nil].compactMap(\.self).min())
    }
    /// A file was packed and has not arrived yet.
    private var waits: Bool { state.place == .drive && state.upload?.session.isEmpty == false }

    /// The app is open, or has a network again.
    func wake() async { await look(open: app.away.open()) }
    /// iOS has started it.
    func serve() async { await look(open: false); await work?.value }
    func timeUp() { if !app.away.open() { work?.cancel() } }
    /// iOS is done with a transfer.
    func sent() async {
        if work == nil, waits { begin(byHand: false, stays: false) }
        await work?.value
    }
    private func look(open: Bool) async {
        func isTime() -> Bool { work == nil && (rules.isTime(open: open) || waits && (state.again ?? .distantPast) <= phone.now()) }
        guard isTime() else { return plan() }
        // An open file can be written only while the iPhone is unlocked, and nobody has to hear that.
        guard await phone.wifi(), state.locked || phone.unlocked() else {
            if !open { state.again = phone.now() + BackupPlan.hour }
            return plan()
        }
        if isTime() { begin(byHand: false, stays: open) }
    }
    func byHand() { begin(byHand: true, stays: true) }
    private func begin(byHand: Bool, stays: Bool) {
        guard work == nil else { return }
        dropped = false; wrong = nil; stage = .asking
        work = Task {
            // In the background iOS has given its time already.
            let stay = stays ? Stay(app.away, byHand ? .backup : nil, now: { [unowned self] in now }, over: { [unowned self] in work?.cancel() }) : nil
            let done = await run(byHand)
            stage = nil; work = nil
            stay?.end(done: done)
            plan()
        }
    }
    private var now: Stay.Now {
        switch stage {
        case .packing(let p): .init(line: BackupPlan.line(.packing(p)), share: state.place == .drive ? p / 4 : p)
        case .sending(let p): .init(line: BackupPlan.line(.sending(p)), share: 0.25 + p * 0.75)
        default: .init(line: BackupPlan.line(.asking), share: 0)
        }
    }
    /// By the person. One that came by itself waits for a day.
    func cancel() {
        guard let work else { return }
        dropped = true; work.cancel(); drive.carrier.drop()
        state.again = phone.now() + BackupPlan.day
    }
    /// The end of what is being made, also of one that the last change may start, for a test.
    func wait() async { await waking?.value; await work?.value }

    // MARK: Making one

    /// The passphrase is there, and the Keychain does not give it now.
    var shut: Bool { secrets.look(.backup) == .notNow }
    private func pass() throws -> String {
        guard state.locked else { return "" }
        // The backup waits for it. One without the lock would show everything.
        if shut { throw BackupFault(KeyShut.words("passphrase"), passes: true) }
        let p = secrets[.backup]
        if p.isEmpty { throw BackupFault.noKey }
        return p
    }
    /// A single backup for the sheet of Files, when there is no place.
    func forFiles() async -> BackupFolder.Made? {
        guard work == nil else { return nil }
        var made: BackupFolder.Made?
        dropped = false; wrong = nil; stage = .asking
        work = Task {
            do { made = try await BackupFolder.make(app, pass: try pass(), pictures: state.pictures, progress: packing) } catch is CancellationError {} catch { wrong = error.told(Self.again) }
            stage = nil; work = nil
        }
        await work?.value
        return made
    }
    func savedToFiles(_ m: BackupFolder.Made) { state.last = .init(at: m.header.date, size: m.size, counts: m.header.counts, to: Self.files) }
    func notSaved(_ why: String) { wrong = why }
    private static let again = "Something went wrong. Try again.", cut = "iOS ended it before it was finished. Tap Back up now."

    private var packing: @Sendable (Double) -> Void {
        { p in Task { @MainActor [weak self] in if let self, work != nil { if case .sending = stage { return }; stage = .packing(p) } } }
    }
    private func pack(_ url: URL, _ pass: String) async throws -> (header: BackupHeader, size: Int) {
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        stage = .packing(0)
        let h = try await BackupMake.write(app, pass: pass, pictures: state.pictures, to: url, progress: packing)
        return (h, try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0)
    }

    private func run(_ byHand: Bool) async -> Bool {
        do {
            // Before anything is asked of Google: a refusal must not depend on the network.
            let pass = try pass()
            switch state.place {
            case .folder: try await toFolder(pass)
            case .drive: try await toDrive(pass, byHand)
            case nil: return false
            }
            return true
        } catch {
            if error is CancellationError || Task.isCancelled {
                if dropped { drop() } else if byHand, !waits { wrong = Self.cut }
            } else { await failed(error, byHand) }
            return false
        }
    }
    private func failed(_ e: Error, _ byHand: Bool) async {
        let passes = BackupFault.passes(e), line = e.told(Self.again), kept = passes && waits
        // Only for a fault that passes by itself it is worth keeping the file.
        if !kept { drop() }
        state.again = phone.now() + (passes ? BackupPlan.hour : BackupPlan.day)
        if byHand { wrong = line + (kept ? " What was sent so far is kept, and the next try goes on from there." : ""); return }
        state.failed = state.failed ?? phone.now(); state.fault = line
        // A Keychain that stays shut for a day does not open by itself, and the backups would stop in silence.
        let shut = (e as? BackupFault)?.passes == true || state.place == .drive && drive.shut
        let lasts = state.failed.map { phone.now().timeIntervalSince($0) >= BackupPlan.day } == true
        if !passes || shut && lasts, !state.told { state.told = true; await phone.tell() }
    }
    private func drop() {
        if state.upload != nil { drive.carrier.drop(); state.upload = nil }
        try? FileManager.default.removeItem(at: folder)
    }

    private func toFolder(_ pass: String) async throws {
        defer { try? FileManager.default.removeItem(at: folder) }
        guard let mark = state.bookmark else { throw BackupPlace.gone }
        let url = folder.appending(path: "folder.cbk"), at = phone.now(), (header, size) = try await pack(url, pass)
        let saved = try await BackupPlace.put(url, at, mark, mine: state.mine, unlocked: phone.unlocked())
        state.mine = state.mine.union([saved.name]).subtracting(saved.gone)
        if let m = saved.mark { state.bookmark = m }
        state.saved(.init(at: at, size: size, counts: header.counts, to: state.folder))
    }

    private func toDrive(_ pass: String, _ byHand: Bool) async throws {
        let api = drive.api, home = try await api.home(), email = drive.account?.email ?? "", print = Self.print(state, email)
        let length = (try? packed.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
        let up: DriveUpload
        if let u = state.upload, u.goesOn(length, print, byHand: byHand, now: phone.now()) { up = u } else {
            drop()
            let at = phone.now(), (header, size) = try await pack(packed, pass)
            up = DriveUpload(name: BackupFile.name(at), size: size, md5: try await DriveApi.md5(packed), at: at, counts: header.counts, print: print, byHand: byHand)
        }
        stage = .sending(0)
        let keeper = DriveKeeper(api: api, phone: state.phone) { [unowned self] in state.upload = $0 }
        _ = try await keeper.keep(packed, up, in: home) { [weak self] n in if case .sending = self?.stage { self?.stage = .sending(min(1, Double(n) / Double(max(up.size, 1)))) } }
        try? FileManager.default.removeItem(at: folder)
        state.saved(.init(at: up.at, size: up.size, counts: up.counts, to: Self.google))
    }
    /// The settings that a file was made with. One from before a change of lock, pictures or account is not sent, and `set` sees to the
    /// passphrase: not even a hash of it belongs into a file.
    static func print(_ s: BackupState, _ email: String) -> String { SHA256.hash(data: Data(["\(s.locked)", "\(s.pictures)", email].joined(separator: "\n").utf8)).map { String(format: "%02x", $0) }.joined() }
}
