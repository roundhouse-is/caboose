import Foundation
import Observation
import Testing
@testable import Caboose

@Observable private final class WaitBox { var list: [BrowserWait] = [] }

/// The browser desk's room, one-task-per-site queueing and task summary words without WebKit. Live multi-task WebKit tests are in `BrowserTasksWebKitTests`.
@MainActor struct BrowserTasksTests {
    private func store() -> BrowserStore {
        let d = UserDefaults(suiteName: "browser-tasks-\(UUID().uuidString)")!
        let s = BrowserStore(defaults: d)
        s.add("127.0.0.1")
        s.add("localhost")
        return s
    }

    @Test func deskKeepsRoomOneTaskPerSiteAndWords() async throws {
        #expect(BrowserDesk.site("www.shop.example.com") == "example.com")
        #expect(BrowserDesk.site("pay.shop.example.co.uk") == "example.co.uk")
        #expect(BrowserDesk.site("127.0.0.1") == "127.0.0.1")
        #expect(BrowserDesk.site("localhost") == "localhost")

        final class Who {}
        let desk = BrowserDesk(room: { 1 })
        let a = Who(), b = Who()
        try await desk.claim(a, "one.example") { _ in Issue.record("the first task waits for nothing") }
        let waits = WaitBox()
        let other = Task { @MainActor in try await desk.claim(b, "two.example") { waits.list.append($0) } }
        defer { other.cancel() }
        try await until { waits.list == [.room] }
        desk.leave(a)
        try await other.value
        desk.leave(b)

        let sites = BrowserDesk(room: { 3 })
        let x = Who(), y = Who(), z = Who()
        try await sites.claim(x, "same.example") { _ in }
        let firstWait = WaitBox(), secondWait = WaitBox()
        let yTask = Task { @MainActor in try await sites.claim(y, "same.example") { firstWait.list.append($0) } }
        defer { yTask.cancel() }
        try await until { firstWait.list == [.site("same.example")] }
        let zTask = Task { @MainActor in try await sites.claim(z, "same.example") { secondWait.list.append($0) } }
        defer { zTask.cancel() }
        try await until { secondWait.list == [.site("same.example")] }
        sites.leave(x)
        try await yTask.value
        #expect(!secondWait.list.isEmpty && secondWait.list.allSatisfy { $0 == .site("same.example") })
        sites.leave(y)
        try await zTask.value
        sites.leave(z)

        let one = BrowserTask(store: store(), chatTitle: "One"), two = BrowserTask(store: store(), chatTitle: "Two")
        defer { one.closePage(); two.closePage() }
        one.mode = .running; two.mode = .waiting
        #expect(Browser.othersLine([one, two], more: true) == "2 more browser tasks, 1 needs you")
        one.mode = .waiting
        #expect(Browser.othersLine([one, two], more: false) == "2 browser tasks need you")
        one.mode = .queued; two.mode = .running
        #expect(Browser.othersLine([one], more: false) == "1 browser task")
    }
}
