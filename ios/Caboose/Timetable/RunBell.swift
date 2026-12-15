import BackgroundTasks
import UserNotifications

/// What the timetable needs of iOS. A test puts its own here.
struct RunPhone {
    /// A notice that comes at its time, whether Caboose runs or not.
    struct Timed: Equatable { let id: String, thread: String, title: String, at: Date }
    var now: () -> Date = { .now }
    /// Puts these notices in the place of those that are still to come, and takes away what is shown and not in `keep`.
    var plan: @MainActor ([Timed], _ keep: Set<String>) async -> Void = RunBell.plan
    /// Shows how a run ended, in the place of the notice with the same name. With `reply` it can be answered from the notice.
    var post: @MainActor (_ id: String, _ thread: String, _ title: String, _ text: String, _ reply: Bool) async -> Void = RunBell.post
    /// Takes a notice back that is still to come, and one that is `shown` too.
    var drop: @MainActor (_ id: String, _ shown: Bool) -> Void = RunBell.drop
    /// Asks iOS to start Caboose at this time or later. Nil takes the wish back.
    var wake: @MainActor (Date?) -> Void = RunWake.ask
}

/// The notices of scheduled runs, as iOS keeps them.
enum RunBell {
    nonisolated static let front = "run:", due = "It is time. Tap to run it now.", answered = "run result", reply = "reply", waiting = "run due"
    /// The one stack of all notices of the timetable. iOS names it in the summary line, which says how many there are and from which schedules.
    nonisolated static let stack = front + "all"
    private static let more = "%u more from %@"
    /// **Reply** opens the app, since what is sent there may need an approval, and that is given in the chat.
    static var category: UNNotificationCategory {
        UNNotificationCategory(identifier: answered, actions: [UNTextInputNotificationAction(identifier: reply, title: "Reply", options: .foreground, textInputButtonTitle: "Send", textInputPlaceholder: "")],
                               intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "A result", categorySummaryFormat: more, options: [])
    }
    /// A notice that comes at its time has no action, and stands in the same stack.
    static var waitingCategory: UNNotificationCategory {
        UNNotificationCategory(identifier: waiting, actions: [], intentIdentifiers: [], hiddenPreviewsBodyPlaceholder: "A schedule is due", categorySummaryFormat: more, options: [])
    }
    /// Puts a notice of a schedule in the stack, with the name of the schedule for the summary.
    static func stacked(_ c: UNMutableNotificationContent, _ title: String) {
        c.threadIdentifier = stack; c.summaryArgument = title; c.summaryArgumentCount = 1
    }
    private static var center: UNUserNotificationCenter { .current() }

    static func plan(_ all: [RunPhone.Timed], keep: Set<String>) async {
        let shown = await center.deliveredNotifications().map(\.request.identifier)
        center.removeDeliveredNotifications(withIdentifiers: shown.filter { $0.hasPrefix(front) && !keep.contains($0) })
        planned = all.map { t in
            let c = UNMutableNotificationContent()
            c.title = t.title; c.body = due; c.sound = .default; c.categoryIdentifier = waiting; stacked(c, t.title)
            return Planned(id: t.id, at: t.at, content: c)
        }
        await PlannedNotices.fit()
    }
    /// What the timetable wants to have shown. Nil until it has said so, which is at the first plan of the running app.
    private(set) static var planned: [Planned]?
    /// iOS lights the screen and plays a sound again for a notice that takes the place of another. One that is still unread has done both, so
    /// the result then only stands in its place.
    static func post(_ id: String, _ thread: String, _ title: String, _ text: String, _ reply: Bool) async {
        let c = UNMutableNotificationContent(), unread = await center.deliveredNotifications().contains { $0.request.identifier == id }
        c.title = title; c.body = text; stacked(c, title)
        c.categoryIdentifier = reply ? answered : waiting
        if unread { c.interruptionLevel = .passive } else { c.sound = .default }
        try? await center.add(UNNotificationRequest(identifier: id, content: c, trigger: nil))
    }
    static func drop(_ id: String, shown: Bool) {
        center.removePendingNotificationRequests(withIdentifiers: [id])
        if shown { center.removeDeliveredNotifications(withIdentifiers: [id]) }
    }
}

/// What iOS starts in the background.
protocol Woken: AnyObject, Sendable {
    /// Returns when all of it has ended.
    func serve() async
    func timeUp()
}

/// The two ways in which iOS starts Caboose for a run: soon after the time for half a minute, and for longer while nobody uses the phone. iOS
/// chooses the moment and may leave it out.
enum RunWake {
    private static let short = "\(Bundle.main.bundleIdentifier ?? "").timetable", long = short + ".long"

    static func ask(_ at: Date?) {
        guard let at else { return [short, long].forEach(BGTaskScheduler.shared.cancel(taskRequestWithIdentifier:)) }
        let quick = BGAppRefreshTaskRequest(identifier: short), slow = BGProcessingTaskRequest(identifier: long)
        slow.requiresNetworkConnectivity = true
        for r in [quick, slow] { r.earliestBeginDate = at; try? BGTaskScheduler.shared.submit(r) }
    }
    /// Has to be called before the app has started.
    static func register(_ find: @escaping @MainActor @Sendable () -> Timetable?) { take([short, long], find) }
    /// Each name can be taken only once.
    static func take<W: Woken>(_ names: [String], _ find: @escaping @MainActor @Sendable () -> W?) {
        for name in names {
            BGTaskScheduler.shared.register(forTaskWithIdentifier: name, using: .main) { @Sendable t in
                nonisolated(unsafe) let given = t
                MainActor.assumeIsolated {
                    guard let it = find() else { return given.setTaskCompleted(success: false) }
                    given.expirationHandler = { @Sendable in Task { @MainActor in it.timeUp() } }
                    Task { await it.serve(); given.setTaskCompleted(success: true) }
                }
            }
        }
    }
}
