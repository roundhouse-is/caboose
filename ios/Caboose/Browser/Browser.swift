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
    }

    func drop(_ task: BrowserTask) {
        if shown === task { shown = nil }
        tasks.removeAll { $0 === task }
    }

    /// For tests and a fresh run: forget every task and close its page.
    func reset() {
        for task in tasks { task.finish() }
        shown = nil
        tasks = []
    }
}
