import Foundation
import Observation

/// Why a screen of the app opened a page for the person: one line on what to do there, and the name of the way back.
nonisolated struct Errand: Equatable, Sendable { let what: String, back: String }

/// The browser tasks of the open chats, side by side. Each has a page of its own and they share the sign-ins. One page at a time is on the
/// screen, and only the person puts it there.
@Observable final class Browser {
    static let shared = Browser()

    private(set) var tasks: [BrowserTask] = []
    /// The task whose page is open over the app.
    var shown: BrowserTask?
    /// Pages at once. Each takes memory for as long as its task runs.
    private(set) var room: Int = Browser.deviceRoom
    @ObservationIgnored let desk = BrowserDesk(room: { Browser.deviceRoom })

    static var deviceRoom: Int { room(totalBytes: Int64(ProcessInfo.processInfo.physicalMemory)) }
    static func room(totalBytes: Int64) -> Int { totalBytes < 4_000_000_000 ? 2 : 3 }

    /// The tasks that are at work, in the order they came.
    var activeTasks: [BrowserTask] { tasks.filter { $0.mode.active } }

    /// What needs the person first, then what works, then what waits its turn, keeping the order of each group.
    var sortedActive: [BrowserTask] {
        tasks.enumerated().filter { $0.element.mode.active }.sorted { a, b in
            let x = rank(a.element.mode), y = rank(b.element.mode)
            return x == y ? a.offset < b.offset : x < y
        }.map(\.element)
    }

    private func rank(_ mode: Mode) -> Int { mode.needsYou ? 0 : mode == .queued ? 2 : 1 }

    /// The tasks of other chats, for the line under a card.
    func others(excluding own: BrowserTask?) -> [BrowserTask] {
        tasks.filter { $0 !== own && $0.mode.active }
    }

    /// What the line about other chats says.
    static func othersLine(_ tasks: [BrowserTask], more: Bool) -> String {
        let n = tasks.count
        let you = tasks.filter { $0.mode.needsYou }.count
        let need = you == 1 ? "needs you" : "need you"
        let head = "\(n) \(more ? "more " : "")browser task\(n == 1 ? "" : "s")"
        if you == 0 { return head }
        return you == n ? "\(head) \(need)" : "\(head), \(you) \(need)"
    }

    func adopt(_ task: BrowserTask) {
        if !tasks.contains(where: { $0 === task }) { tasks.append(task) }
    }

    func show(_ task: BrowserTask) {
        guard tasks.contains(where: { $0 === task }) else { return }
        let was = shown
        shown = task
        if let was, was !== task { was.closed() }
    }

    func hide() {
        guard let task = shown else { return }
        shown = nil
        task.closed()
        if task.privateTask, !task.active { task.discardPrivate() }
    }

    /// Ends each task that is at work. What needs the person and what waits its turn end too.
    func stopAll() {
        for task in activeTasks { task.stop() }
    }

    func drop(_ task: BrowserTask) {
        if shown === task { shown = nil }
        if task.privateTask { task.discardPrivate() }
        tasks.removeAll { $0 === task }
    }

    /// Opens `raw` in the panel with the person driving, with an empty jar when private.
    /// `plainName`: under WebKit's own name, as `PageDrawer` reads. A site ties a passed check to the name it saw.
    /// `errand`: when no chat sent the person.
    func openForUser(_ raw: String, privateTask: Bool = false, plainName: Bool = false, errand: Errand? = nil) {
        let task = BrowserTask(privateTask: privateTask)
        task.errand = errand
        if plainName { task.page.web.customUserAgent = nil }
        adopt(task)
        show(task)
        Task { try? await task.openAsUser(raw) }
    }

    /// For tests and a fresh run: forget every task and close its page.
    func reset() {
        shown = nil
        for task in tasks { task.closePage() }
        tasks = []
    }
}
