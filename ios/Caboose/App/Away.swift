import BackgroundTasks
import UIKit
import UserNotifications

/// What iOS gives an answer that is still being written when Caboose is left. A test puts its own here.
struct Away {
    /// An answer that is done sooner never shows a Live Activity.
    var after = Duration.seconds(6)
    /// How often what is there of the answer is kept, and the Live Activity told.
    var beat = Duration.seconds(2)
    var open: () -> Bool = { UIApplication.shared.applicationState != .background }
    /// Asks for more than the half minute that every app gets, and calls back when iOS or the person ends it. Nil when there is none.
    var longer: (_ kind: LongerKind, _ line: String, _ over: @escaping () -> Void) -> (any LongerWork)? = { LongerTask($0, $1, over: $2) }
    /// Says how it stands in this chat. False when nothing could be shown.
    var tell: (Notice, UUID) async -> Bool = { await Bell.ring($0, $1) }
}

/// What a notice says, in the words of Android. It holds nothing of the chat, because it can be read on a locked phone. Only `decide` does,
/// see `Bell.content`.
enum Notice: Equatable {
    /// A question that can be answered from the notice: the approval and what it is about.
    case decide(UUID, String)
    /// A button was tapped for a question that nobody waits for any more.
    case late
    case ready, readyHealth, asks, cut, report(_ sources: Int, _ minutes: Int), noReport, paused, keyRefused(_ words: String)
    static func ready(underLock: Bool) -> Notice { underLock ? .readyHealth : .ready }
    var title: String {
        switch self {
        case .ready: "Answer ready"
        case .readyHealth: HealthWords.noticeReady
        case .asks, .decide: "Caboose needs your OK"
        case .late: "The question has ended"
        case .cut: "Answer cut off"
        case .report: "Report ready"
        case .noReport: "No report"
        case .paused, .keyRefused: "Research paused"
        }
    }
    var body: String {
        switch self {
        case .ready, .readyHealth, .cut: ""
        case .asks: "Open the chat to answer."
        case .decide(_, let what): what
        case .late: "Nothing was done. Tap to go on in the chat."
        case .report(let n, let min): "\(ResearchRun.sources(n)), \(min) min."
        case .noReport: "Open the chat to see why."
        case .paused: "Open Caboose to go on."
        case .keyRefused(let words): words
        }
    }
}

/// What the Live Activity is about. An answer asks for it when it takes long, research and a backup at the tap that starts them.
enum LongerKind: String {
    case answer, research, backup
    var title: String { switch self { case .answer: "Answering"; case .research: "Researching"; case .backup: "Backing up" } }
}

protocol LongerWork: AnyObject {
    /// iOS has started it, so it carries the answer.
    var runs: Bool { get }
    /// `share` of the work is done, from 0 to 1.
    func show(_ line: String, share: Double)
    func end(done: Bool)
}

/// Keeps one answer, one piece of research or one backup going when Caboose is left: with the half minute that every app gets, and for one that takes longer with a task that iOS
/// shows in a Live Activity. iOS takes the request for it only while the app is open.
final class Stay {
    struct Now { let line: String, share: Double }
    private let away: Away, kind: LongerKind?, now: () -> Now, over: () -> Void, carried: () -> Bool
    private var grace = UIBackgroundTaskIdentifier.invalid, longer: (any LongerWork)?, asked = false, beats: Task<Void, Never>?

    /// Without a `kind` iOS is asked for no more than the half minute. `now` is called at every beat. `over` is called when the time is up and the app is not open. `carried`
    /// says that the sound of Live keeps the app running, which has a Live Activity of its own.
    init(_ away: Away, _ kind: LongerKind? = .answer, now: @escaping () -> Now, over: @escaping () -> Void, carried: @escaping () -> Bool = { false }) {
        self.away = away; self.kind = kind; self.now = now; self.over = over; self.carried = carried
        grace = UIApplication.shared.beginBackgroundTask { [weak self] in self?.graceEnds() }
        // Nobody has to wait to know that these take long.
        if kind == .research || kind == .backup { look(late: true) }
        beats = Task { [weak self] in
            let start = ContinuousClock.now
            while (try? await Task.sleep(for: away.beat)) != nil { self?.look(late: ContinuousClock.now - start >= away.after) }
        }
    }
    private func look(late: Bool) {
        let n = now()
        if late, !asked, let kind, away.open(), !carried() {
            asked = true
            longer = away.longer(kind, n.line) { [weak self] in self?.longerEnds() }
        }
        longer?.show(n.line, share: n.share)
    }
    private func graceEnds() { if longer?.runs == true || carried() { endGrace() } else { over() } }
    private func longerEnds() {
        longer?.end(done: false); longer = nil
        // An answer on the screen needs no leave from iOS, and Stop is there for it.
        if !away.open() { over() }
    }
    private func endGrace() { UIApplication.shared.endBackgroundTask(grace); grace = .invalid }
    func end(done: Bool) {
        beats?.cancel()
        longer?.end(done: done); longer = nil
        endGrace()
    }
}

/// The task of iOS for longer work that a person started. Its Live Activity says what is being done and never what it is about.
final class LongerTask: LongerWork {
    /// Each has its own name, because one can be registered only once. Info.plist allows all that begin like this.
    private let name: String, title: String
    private var task: BGContinuedProcessingTask?, ended: Bool?, line: String, share = 0.0
    private let over: () -> Void
    var runs: Bool { task != nil }

    init?(_ kind: LongerKind, _ line: String, over: @escaping () -> Void) {
        self.line = line; self.over = over; title = kind.title
        name = "\(Bundle.main.bundleIdentifier ?? "").\(kind.rawValue).\(UUID().uuidString)"
        let mine = BGTaskScheduler.shared.register(forTaskWithIdentifier: name, using: .main) { @Sendable [weak self] t in
            nonisolated(unsafe) let given = t
            MainActor.assumeIsolated { self?.start(given) ?? given.setTaskCompleted(success: false) }
        }
        let r = BGContinuedProcessingTaskRequest(identifier: name, title: title, subtitle: line)
        // One that had to wait for its turn would begin when the answer is done or cut off.
        r.strategy = .fail
        guard mine, (try? BGTaskScheduler.shared.submit(r)) != nil else { return nil }
    }
    private func start(_ given: BGTask) {
        guard let t = given as? BGContinuedProcessingTask, ended == nil else { return given.setTaskCompleted(success: ended ?? false) }
        task = t
        t.progress.totalUnitCount = 1_000
        t.expirationHandler = { @Sendable [weak self] in Task { @MainActor in self?.over() } }
        show(line, share: share)
    }
    /// iOS ends first what does not move.
    func show(_ line: String, share: Double) {
        self.share = max(self.share, share)
        task?.progress.completedUnitCount = Int64(1_000 * self.share)
        if let task, task.subtitle != line { task.updateTitle(title, subtitle: line) }
        self.line = line
    }
    func end(done: Bool) {
        guard ended == nil else { return }
        ended = done
        if let task { task.setTaskCompleted(success: done) } else { BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: name) }
        task = nil
    }
}

/// The notices about answers and reports that nobody is looking at.
final class Bell: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Bell()
    private static var center: any NoticeCenter { Notices.center }

    /// iOS shows its question once. It comes when somebody leaves an answer for the first time, which is when it makes sense.
    static func ask() async {
        #if DEBUG
        if Debug.notice != nil {} else if Debug.seedScreen != nil || Debug.mailAddSeed != nil || Debug.calendarSeed != nil || Debug.healthSeed != nil || Debug.navSeed != nil || Debug.selfHelpSeed != nil || Debug.contactsSeed != nil
            || Debug.researchSeed != nil || Debug.connSeed != nil || Debug.probeSeed != nil || Debug.messagesSeed != nil || Debug.searchSeed != nil || Debug.pagesSeed != nil
            || Debug.partsSeed != nil || Debug.orderSeed != nil || Debug.browserSeed != nil || ShopDebug.seed != nil || Debug.pictureSeed != nil || ProcessInfo.processInfo.environment["CABOOSE_SEED_ACTIONS"] != nil { return }
        #endif
        guard await center.settings()?.status == .notDetermined else { return }
        await center.ask()
    }
    /// iOS still has its one question to ask.
    static func needsAsk() async -> Bool { await center.settings()?.status == .notDetermined }
    nonisolated private static let asks = "approval", yes = "allow", no = "not now"
    /// The buttons under a question. Both need the iPhone unlocked. Until then the notice says only that there is one.
    static func prepare() {
        let buttons = [UNNotificationAction(identifier: yes, title: "Allow once", options: .authenticationRequired), UNNotificationAction(identifier: no, title: "Not now", options: .authenticationRequired)]
        center.set(Set([UNNotificationCategory(identifier: asks, actions: buttons, intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: Notice.asks.title), LetterBell.category, RunBell.category, RunBell.waitingCategory, ShopBell.category, WatchBell.category] + MorningBell.categories + FolderBell.categories + AheadBell.kinds + ParcelBell.kinds))
    }
    /// What fits into an open notice. Nobody should allow what is cut off.
    static let most = 400
    /// What a question is about stands in the notice only where iOS hides it on a locked phone and shows it on an open one. Elsewhere the
    /// notice says that there is a question, without buttons, because they would answer what nobody can read.
    static func content(_ n: Notice, _ previews: UNShowPreviewsSetting) -> UNMutableNotificationContent {
        let c = UNMutableNotificationContent()
        var n = n
        if case .decide(let id, let what) = n {
            if previews == .whenAuthenticated, what.count <= most { c.categoryIdentifier = asks; c.userInfo = [asks: id.uuidString] } else { n = .asks }
        }
        c.title = n.title; c.body = n.body; c.sound = .default
        return c
    }
    /// A chat has one notice, so a new one takes the place of the last.
    static func ring(_ n: Notice, _ chat: UUID) async -> Bool {
        guard let now = await center.settings(), now.may else { return false }
        return await center.add(UNNotificationRequest(identifier: chat.uuidString, content: content(n, now.previews), trigger: nil))
    }
    /// Also when iOS did not say in time, which is no refusal: what is noted then is planned once iOS answers.
    static func may() async -> Bool { await center.settings()?.may ?? true }
    static func refused() async -> Bool { await center.settings()?.status == .denied }
    static func clear() { AheadBell.clearOthers() }

    /// In the open app the timetable starts a run itself at its time. How one ended is shown, when its chat is not on the screen, and so is an arrival.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent n: UNNotification, withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) {
        let near = n.request.content.userInfo[NearPhone.chat] != nil
        if near { MainActor.assumeIsolated { Router.arrived() } }
        // What only changed in a folder is in the list and calls nobody.
        if AheadBell.over(n.request, .now) { return done([]) }
        if n.request.identifier.hasPrefix(FolderBell.front) || AheadBell.mine(n.request.identifier) { return done(n.request.content.sound == nil ? [.list] : [.banner, .list, .sound]) }
        done(near || WatchBell.isWatchNotice(n.request.identifier) || n.request.identifier.hasPrefix(BillBell.front) || n.request.identifier.hasPrefix(LetterBell.front) || n.request.identifier.hasPrefix(MorningBell.front) || n.request.identifier.hasPrefix("shopreturn:") || n.request.identifier.hasPrefix("shoprow:") || n.request.identifier.hasPrefix(ParcelBell.front) || n.request.identifier.hasPrefix(ShopBell.front) || n.request.identifier.hasPrefix(RunBell.front) && n.request.trigger == nil ? [.banner, .list, .sound] : [])
    }
    /// iOS calls this on the main thread and wants its answer there, which the form with `async` does not do.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler done: @escaping () -> Void) {
        let r = response.notification.request, name = r.identifier, chat = r.content.userInfo[NearPhone.chat] as? String ?? r.identifier, act = response.actionIdentifier
        let folder = FolderBell.read(r.content.userInfo), about = (r.content.userInfo[Self.asks] as? String).flatMap(UUID.init)
        let words = ((response as? UNTextInputNotificationResponse)?.userText ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let morning = MorningBell.read(r.content.userInfo)
        let booking = AheadBell.mine(name) ? AheadBell.Info(r.content.userInfo) : nil
        nonisolated(unsafe) let done = done
        MainActor.assumeIsolated {
            if ParcelBell.mine(name) { Task { await Router.did(act, parcel: name); done() }; return }
            if let booking { Task { await Router.did(act, booking: booking, words: words); done() }; return }
            if [FolderBell.done, FolderBell.later, FolderBell.close, FolderBell.ordered].contains(act) { Task { await Router.did(act, folder: name, folder.about, folder.step); done() }; return }
            if [MorningBell.done, MorningBell.later].contains(act) { Task { await Router.did(act, morning: morning); done() }; return }
            if act == LetterBell.done { Router.did(letter: name); return done() }
            if act == RunBell.reply { Router.reply(name, words); return done() }
            guard let about, [Self.yes, Self.no].contains(act) else { Router.show(chat, about: folder.about); return done() }
            if Router.answer(about, act == Self.yes) { return done() }
            // A button opens no app on iOS, so a notice leads to the chat.
            Task { if let id = Router.holds(chat) { _ = await Self.ring(.late, id) }; done() }
        }
    }
}


/// When the notice offer stands: after coming back from leaving an answer, never on leaving.
nonisolated enum NoticeTiming {
    static let reason = "You can leave while an answer is written. Shall Caboose tell you when it is ready?"
    static func offer(leftDuringAnswer: Bool, alreadyAnswered: Bool) -> Bool { leftDuringAnswer && !alreadyAnswered }
}

/// When iOS is asked for notices: once, at the first item that can come due.
nonisolated enum NoticeAsk {
    static func due(actions: Int, folder: Bool, timetable: Bool) -> Bool { actions > 0 || folder || timetable }
}
