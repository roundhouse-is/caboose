import Foundation
import Observation
import Testing
import WebKit
@testable import Caboose

@Observable private final class WaitBox { var list: [BrowserWait] = [] }

/// Several browser tasks at once: the desk, pages and steps kept apart, Stop for one and for all, and approvals that stay with their task.
@MainActor @Suite(.serialized) struct BrowserTasksTests {
    private func store() -> BrowserStore {
        let d = UserDefaults(suiteName: "browser-tasks-\(UUID().uuidString)")!
        let s = BrowserStore(defaults: d)
        s.add("127.0.0.1")
        s.add("localhost")
        return s
    }

    private func fixture(_ s: StandIn, _ path: String, _ body: String) {
        s.on(path) { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(body.utf8)]) }
    }

    private func url(_ s: StandIn, _ host: String, _ path: String) -> String {
        let port = URLComponents(string: s.url)?.port ?? 0
        return "http://\(host):\(port)\(path)"
    }

    private func task(_ store: BrowserStore, _ name: String, privateTask: Bool = false) -> BrowserTask {
        let t = BrowserTask(store: store, privateTask: privateTask, chatTitle: name)
        Browser.shared.adopt(t)
        t.begin()
        return t
    }

    @Test func twoTasksRunAtOnceWithoutMixingPagesOrSteps() async throws {
        let s = try StandIn()
        fixture(s, "/alpha", "<title>Alpha</title><body><p>Alpha page words.</p></body>")
        fixture(s, "/beta", "<title>Beta</title><body><p>Beta page words.</p></body>")
        Browser.shared.reset()
        defer { Browser.shared.reset() }

        let jar = store()
        let a = task(jar, "Alpha")
        let b = task(jar, "Beta")
        s.hold("/alpha")
        s.hold("/beta")
        var openError: Error?
        let first = Task { @MainActor in
            do { return try await a.open(url(s, "127.0.0.1", "/alpha")) }
            catch { openError = error; changed(); throw error }
        }
        let second = Task { @MainActor in
            do { return try await b.open(url(s, "localhost", "/beta")) }
            catch { openError = error; changed(); throw error }
        }
        defer { s.release("/alpha"); s.release("/beta"); first.cancel(); second.cancel(); withExtendedLifetime(s) {} }
        try await until(within: .seconds(20)) { openError != nil || (s.waiting("/alpha") == 1 && s.waiting("/beta") == 1) }
        if let openError { throw openError }
        // Both are on their way before either answers, so they really run at once.
        #expect(a.mode == .running && b.mode == .running)
        s.release("/alpha")
        s.release("/beta")
        let ra = try await first.value
        let rb = try await second.value

        #expect(ra.contains("Alpha page words.") && !ra.contains("Beta page words."))
        #expect(rb.contains("Beta page words.") && !rb.contains("Alpha page words."))
        #expect(a.url == url(s, "127.0.0.1", "/alpha") && b.url == url(s, "localhost", "/beta"))
        #expect(a.trace.map(\.verb) == ["Open"] && b.trace.map(\.verb) == ["Open"])
        #expect(a.trace.map(\.target) == ["127.0.0.1"] && b.trace.map(\.target) == ["localhost"])
        #expect(a.step == 1 && b.step == 1)
        #expect(a.page.web !== b.page.web)
        #expect(a.page.dataStore === BrowserJar.store && b.page.dataStore === BrowserJar.store)
        #expect(a.mode == .running && b.mode == .running)
    }

    @Test func eachPrivateTaskHasItsOwnNonPersistentStore() async throws {
        let jar = store()
        let normal1 = BrowserTask(store: jar, chatTitle: "Normal one")
        let normal2 = BrowserTask(store: jar, chatTitle: "Normal two")
        let p1 = BrowserTask(store: jar, privateTask: true, chatTitle: "Private one")
        let p2 = BrowserTask(store: jar, privateTask: true, chatTitle: "Private two")
        defer {
            normal1.closePage(); normal2.closePage(); p1.closePage(); p2.closePage()
        }
        #expect(normal1.page.web !== normal2.page.web && normal1.page.dataStore === normal2.page.dataStore)
        #expect(p1.page.web !== p2.page.web && p1.page.web !== normal1.page.web)
        #expect(p1.page.dataStore !== p2.page.dataStore && p1.page.dataStore !== normal1.page.dataStore)
        #expect(!p1.page.isPersistent && !p2.page.isPersistent && normal1.page.isPersistent)
    }

    @Test func stopOneLeavesTheOtherRunningAndFreesItsSite() async throws {
        let s = try StandIn()
        fixture(s, "/alpha", "<title>Alpha</title><body><p>Alpha page words.</p></body>")
        fixture(s, "/beta", "<title>Beta</title><body><p>Beta page words.</p></body>")
        Browser.shared.reset()
        defer { Browser.shared.reset() }

        let jar = store()
        let a = task(jar, "Alpha")
        let b = task(jar, "Beta")
        let first = Task { @MainActor in try await a.open(url(s, "127.0.0.1", "/alpha")) }
        let second = Task { @MainActor in try await b.open(url(s, "localhost", "/beta")) }
        defer { first.cancel(); second.cancel(); withExtendedLifetime(s) {} }
        _ = try await first.value
        _ = try await second.value

        a.stop()
        #expect(a.mode == .stopped && a.approval == nil && a.trace.allSatisfy { $0.state != "running" })
        #expect(b.mode == .running && b.url == url(s, "localhost", "/beta"))
        let still = try await b.read()
        #expect(still.contains("Beta page words."))
        #expect(b.mode == .running && b.page.web.url != nil)

        // The stopped task let go of its site, so a new task can open there while the other goes on.
        let c = task(jar, "Alpha again")
        _ = try await c.open(url(s, "127.0.0.1", "/alpha"))
        #expect(c.mode == .running && b.mode == .running)
        withExtendedLifetime(s) {}
    }

    @Test func anApprovalInOneTaskDoesNotBlockAnother() async throws {
        let s = try StandIn()
        fixture(s, "/alpha/form", "<title>Alpha note</title><body><form action='/alpha/sent' method='post'><button type='submit'>Send message</button></form></body>")
        fixture(s, "/alpha/sent", "<title>Alpha sent</title><body><p>Alpha note sent.</p></body>")
        fixture(s, "/beta/form", "<title>Beta note</title><body><form action='/beta/sent' method='post'><button type='submit'>Send message</button></form></body>")
        fixture(s, "/beta/sent", "<title>Beta sent</title><body><p>Beta note sent.</p></body>")
        Browser.shared.reset()
        defer { Browser.shared.reset() }

        let jar = store()
        let a = task(jar, "Alpha")
        let b = task(jar, "Beta")
        _ = try await a.open(url(s, "127.0.0.1", "/alpha/form"))
        _ = try await b.open(url(s, "localhost", "/beta/form"))

        var errorA: Error?
        let sendingA = Task { @MainActor in
            do { return try await a.click(0) }
            catch { errorA = error; changed(); throw error }
        }
        defer { sendingA.cancel(); withExtendedLifetime(s) {} }
        try await until(within: .seconds(15)) { errorA != nil || (a.mode == .waiting && a.approval != nil) }
        if let errorA { throw errorA }
        // The second task opens and reads while the first waits for its answer.
        let beta = try await b.read()
        #expect(beta.contains("Alpha") == false && beta.contains("Beta note"))
        #expect(a.mode == .waiting && a.approval != nil && b.approval == nil)

        var errorB: Error?
        let sendingB = Task { @MainActor in
            do { return try await b.click(0) }
            catch { errorB = error; changed(); throw error }
        }
        defer { sendingB.cancel() }
        try await until(within: .seconds(15)) { errorB != nil || (b.mode == .waiting && b.approval != nil) }
        if let errorB { throw errorB }
        let cardA = try #require(a.approval), cardB = try #require(b.approval)
        #expect(cardA.id != cardB.id && cardA.host == "127.0.0.1" && cardB.host == "localhost")

        b.answer(cardB, BrowserTask.once)
        let outB = try await sendingB.value
        #expect(outB.contains("Beta note sent."))
        #expect(s.paths.contains("/beta/sent") && !s.paths.contains("/alpha/sent"))
        #expect(a.mode == .waiting && a.approval?.id == cardA.id)

        a.answer(cardA, BrowserTask.once)
        let outA = try await sendingA.value
        #expect(outA.contains("Alpha note sent."))
        #expect(s.paths.contains("/alpha/sent"))
        #expect(a.mode == .running && b.mode == .running)
    }

    @Test func stopAllEndsEveryTaskIncludingAQueuedOne() async throws {
        let s = try StandIn()
        fixture(s, "/form", "<title>Note</title><body><form action='/sent' method='post'><button type='submit'>Send message</button></form></body>")
        fixture(s, "/beta", "<title>Beta</title><body><p>Beta page words.</p></body>")
        Browser.shared.reset()
        defer { Browser.shared.reset() }

        let jar = store()
        let a = task(jar, "Alpha")
        let b = task(jar, "Beta")
        _ = try await a.open(url(s, "127.0.0.1", "/form"))
        _ = try await b.open(url(s, "localhost", "/beta"))
        var errorA: Error?
        let sending = Task { @MainActor in
            do { return try await a.click(0) }
            catch { errorA = error; changed(); throw error }
        }
        defer { sending.cancel(); withExtendedLifetime(s) {} }
        try await until(within: .seconds(15)) { errorA != nil || (a.mode == .waiting && a.approval != nil) }
        if let errorA { throw errorA }

        let c = task(jar, "Waits for Beta")
        var errorC: Error?
        let waiting = Task { @MainActor in
            do { return try await c.open(url(s, "localhost", "/beta")) }
            catch { errorC = error; changed(); throw error }
        }
        defer { waiting.cancel() }
        try await until(within: .seconds(15)) { errorC != nil || (c.mode == .queued && c.wait == .site("localhost")) }
        if let errorC { throw errorC }
        #expect(Browser.shared.sortedActive.map(\.chatTitle) == ["Alpha", "Beta", "Waits for Beta"])

        Browser.shared.stopAll()
        let stopped = await #expect(throws: ToolFault.self) { _ = try await sending.value }
        let queued = await #expect(throws: ToolFault.self) { _ = try await waiting.value }
        #expect(stopped?.errorDescription == "The user stopped the browser. Do not use it again in this reply.")
        #expect(queued?.errorDescription == "The user stopped the browser. Nothing more was done.")
        #expect(a.mode == .stopped && b.mode == .stopped && c.mode == .stopped)
        #expect(a.approval == nil && b.approval == nil && c.approval == nil)
        #expect(a.wait == nil && b.wait == nil && c.wait == nil)
        #expect([a, b, c].allSatisfy { t in t.trace.allSatisfy { $0.state != "running" } })
        #expect(Browser.shared.activeTasks.isEmpty)
        #expect(!s.paths.contains("/sent"))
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
