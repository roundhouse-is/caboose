import Foundation
import Observation

/// The browser tasks of the open chats. One page at a time is on the screen, and only the person puts it there.
@Observable final class Browser {
    static let shared = Browser()

    private(set) var tasks: [BrowserTask] = []
    /// The task whose page is open over the app.
    var shown: BrowserTask?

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

    func drop(_ task: BrowserTask) {
        if shown === task { shown = nil }
        if task.privateTask { task.discardPrivate() }
        tasks.removeAll { $0 === task }
    }

    /// Opens [raw] in the panel with the person driving, with an empty jar when private.
    func openForUser(_ raw: String, privateTask: Bool = false) {
        let task = BrowserTask(privateTask: privateTask)
        adopt(task)
        show(task)
        Task { try? await task.openAsUser(raw) }
    }

    /// For tests and a fresh run: forget every task and close its page.
    func reset() {
        for task in tasks { task.finish() }
        shown = nil
        tasks = []
    }
}
