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
    var longer: (_ line: String, _ over: @escaping () -> Void) -> (any LongerWork)? = { LongerTask($0, over: $1) }
    /// Says how it stands with the answer in this chat. False when nothing could be shown.
    var tell: (Notice, UUID) async -> Bool = { await Bell.ring($0, $1) }
}

/// What a notice says, in the words of Android. It holds nothing of the chat, because it can be read on a locked phone.
enum Notice: String { case ready = "Answer ready", asks = "Caboose needs your OK", cut = "Answer cut off" }

protocol LongerWork: AnyObject {
    /// iOS has started it, so it carries the answer.
    var runs: Bool { get }
    func show(_ line: String, size: Int)
    func end(done: Bool)
}

/// Keeps one answer going when Caboose is left: with the half minute that every app gets, and for one that takes longer with a task that iOS
/// shows in a Live Activity. iOS takes the request for it only while the app is open.
final class Stay {
    struct Now { let line: String, size: Int }
    private let away: Away, now: () -> Now, over: () -> Void
    private var grace = UIBackgroundTaskIdentifier.invalid, longer: (any LongerWork)?, asked = false, beats: Task<Void, Never>?

    /// `now` is called at every beat. `over` is called when the time is up and the app is not open.
    init(_ away: Away, now: @escaping () -> Now, over: @escaping () -> Void) {
        self.away = away; self.now = now; self.over = over
        grace = UIApplication.shared.beginBackgroundTask { [weak self] in self?.graceEnds() }
        beats = Task { [weak self] in
            let start = ContinuousClock.now
            while (try? await Task.sleep(for: away.beat)) != nil { self?.look(late: ContinuousClock.now - start >= away.after) }
        }
    }
    private func look(late: Bool) {
        let n = now()
        if late, !asked, away.open() {
            asked = true
            longer = away.longer(n.line) { [weak self] in self?.longerEnds() }
        }
        longer?.show(n.line, size: n.size)
    }
    private func graceEnds() { if longer?.runs == true { endGrace() } else { over() } }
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

/// The task of iOS for longer work that a person started. Its Live Activity says what the answer does and never what it is about.
final class LongerTask: LongerWork {
    private static let title = "Answering"
    /// Each answer has its own name, because one can be registered only once. Info.plist allows all that begin like this.
    private let name = "\(Bundle.main.bundleIdentifier ?? "").answer.\(UUID().uuidString)"
    private var task: BGContinuedProcessingTask?, ended: Bool?, line: String, size = 0
    private let over: () -> Void
    var runs: Bool { task != nil }

    init?(_ line: String, over: @escaping () -> Void) {
        self.line = line; self.over = over
        let mine = BGTaskScheduler.shared.register(forTaskWithIdentifier: name, using: .main) { @Sendable [weak self] t in
            nonisolated(unsafe) let given = t
            MainActor.assumeIsolated { self?.start(given) ?? given.setTaskCompleted(success: false) }
        }
        let r = BGContinuedProcessingTaskRequest(identifier: name, title: Self.title, subtitle: line)
        // One that had to wait for its turn would begin when the answer is done or cut off.
        r.strategy = .fail
        guard mine, (try? BGTaskScheduler.shared.submit(r)) != nil else { return nil }
    }
    private func start(_ given: BGTask) {
        guard let t = given as? BGContinuedProcessingTask, ended == nil else { return given.setTaskCompleted(success: ended ?? false) }
        task = t
        t.progress.totalUnitCount = 1_000
        t.expirationHandler = { @Sendable [weak self] in Task { @MainActor in self?.over() } }
        show(line, size: size)
    }
    /// Nobody knows how long an answer gets, so the bar moves with every word and never reaches its end. iOS ends first what does not move.
    func show(_ line: String, size: Int) {
        self.size = max(self.size, size)
        task?.progress.completedUnitCount = Int64(1_000 * self.size / (self.size + 2_000))
        if let task, task.subtitle != line { task.updateTitle(Self.title, subtitle: line) }
        self.line = line
    }
    func end(done: Bool) {
        guard ended == nil else { return }
        ended = done
        if let task { task.setTaskCompleted(success: done) } else { BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: name) }
        task = nil
    }
}

/// The notices about answers that nobody is looking at.
final class Bell: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Bell()
    private static var center: UNUserNotificationCenter { .current() }

    /// iOS shows its question once. It comes when somebody leaves an answer for the first time, which is when it makes sense.
    static func ask() async {
        guard await center.notificationSettings().authorizationStatus == .notDetermined else { return }
        _ = try? await center.requestAuthorization(options: [.alert, .sound])
    }
    /// A chat has one notice, so a new one takes the place of the last.
    static func ring(_ n: Notice, _ chat: UUID) async -> Bool {
        guard await center.notificationSettings().authorizationStatus == .authorized else { return false }
        let c = UNMutableNotificationContent()
        c.title = n.rawValue; c.sound = .default
        if n == .asks { c.body = "Open the chat to answer." }
        return (try? await center.add(UNNotificationRequest(identifier: chat.uuidString, content: c, trigger: nil))) != nil
    }
    static func refused() async -> Bool { await center.notificationSettings().authorizationStatus == .denied }
    static func clear() { center.removeAllDeliveredNotifications() }

    /// In the open app the timetable starts a run itself at its time. How one ended is shown, when its chat is not on the screen, and so is an arrival.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent n: UNNotification, withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) {
        let near = n.request.content.userInfo[NearPhone.chat] != nil
        if near { MainActor.assumeIsolated { Router.arrived() } }
        done(near || n.request.identifier.hasPrefix(RunBell.front) && n.request.trigger == nil ? [.banner, .list, .sound] : [])
    }
    /// iOS calls this on the main thread and wants its answer there, which the form with `async` does not do.
    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse, withCompletionHandler done: @escaping () -> Void) {
        let r = response.notification.request, chat = r.content.userInfo[NearPhone.chat] as? String ?? r.identifier
        MainActor.assumeIsolated { Router.show(chat) }
        done()
    }
}
