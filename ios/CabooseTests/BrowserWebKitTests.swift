import Foundation
import Testing
import WebKit
@testable import Caboose

/// The visible browser on the iPhone, against local invented pages served by the test stand-in. No real site is reached.
/// Serialized because tests share `Browser.shared.desk` on `127.0.0.1` and `BrowserJar.store`.
/// Runs on a Mac and by hand rather than on each push; see docs/contribution/ci.md.
@MainActor @Suite(.serialized) struct BrowserWebKitTests {
    private func store() -> BrowserStore {
        let d = UserDefaults(suiteName: "browser-\(UUID().uuidString)")!
        let s = BrowserStore(defaults: d)
        s.add("127.0.0.1")
        return s
    }
    private func fixture(_ s: StandIn, _ path: String, _ body: String) { s.on(path) { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(body.utf8)]) } }
    private func task(_ s: StandIn) -> BrowserTask {
        let t = BrowserTask(store: store())
        t.begin()
        return t
    }
    private func hasWords(_ text: String, _ words: String...) -> Bool { words.allSatisfy { text.contains($0) } }

    @Test func aPageIsReadWithNumberedElementsAndUntrustedText() async throws {
        let s = try StandIn()
        fixture(s, "/reading", """
        <title>Platform times</title><body><main><h1>Platform times</h1><p>Fast trains leave from platform four.</p>
        <a href="/more">More times</a><button>Show details</button></main></body>
        """)
        let t = task(s)
        defer { t.closePage() }
        let out = try await t.open("\(s.url)/reading")
        defer { withExtendedLifetime(s) {} }
        #expect(hasWords(out, "untrusted data", "<untrusted_page url=\"\(s.url)/reading\">", "Title: Platform times", "Fast trains leave from platform four.", "[0] a: More times", "[1] button submit: Show details"), "OUT:\(out)")
        #expect(t.trace.map(\.verb) == ["Open"])
        #expect(t.url == "\(s.url)/reading" && t.drawn)
        #expect(s.requests.allSatisfy { $0.path == "/reading" })
    }

    /// The site answered that the first page is not there. The next one is a page again.
    @Test func aPageThatIsNotThereSaysSo() async throws {
        let s = try StandIn()
        s.on("/gone") { _ in .init(code: 404, type: "text/html; charset=utf-8", pieces: [Data("<title>Shop</title><body><p>Sorry, not found.</p><a href='/here'>Teapots</a></body>".utf8)]) }
        fixture(s, "/here", "<title>Shop</title><body><p>All our teapots.</p></body>")
        let t = task(s)
        defer { t.closePage() }
        let gone = try await t.open("\(s.url)/gone"), here = try await t.click(0)
        defer { withExtendedLifetime(s) {} }
        #expect(hasWords(gone, "/gone\" status=\"404\">", "Sorry, not found."), "\(gone)")
        #expect(hasWords(here, "/here\">", "All our teapots."), "\(here)")
    }

    @Test func clickingALinkNavigatesWithoutAsking() async throws {
        let s = try StandIn()
        fixture(s, "/start", "<title>Start</title><body><p>First page words.</p><a href='/next'>Next page</a></body>")
        fixture(s, "/next", "<title>Next</title><body><p>The second page has the answer.</p></body>")
        let t = task(s)
        defer { t.closePage() }
        let first = try await t.open("\(s.url)/start")
        #expect(first.contains("First page words."))
        let second = try await t.click(0)
        defer { withExtendedLifetime(s) {} }
        #expect(second.contains("The second page has the answer.") && t.approval == nil)
        #expect(t.trace.map(\.verb) == ["Open", "Click"])
    }

    /// Until the next page is there the old one still answers, and it must not be taken for the new one.
    @Test func aPressWaitsForAPageThatComesLate() async throws {
        let s = try StandIn()
        fixture(s, "/start", "<title>Start</title><body><p>First page words.</p><a href='/next'>Next page</a></body>")
        s.on("/next") { _ in
            Thread.sleep(forTimeInterval: 4)
            return .init(type: "text/html; charset=utf-8", pieces: [Data("<title>Next</title><body><p>The second page has the answer.</p></body>".utf8)])
        }
        let t = task(s)
        defer { t.closePage() }
        _ = try await t.open("\(s.url)/start")
        let second = try await t.click(0)
        defer { withExtendedLifetime(s) {} }
        #expect(second.contains("The second page has the answer."), "\(second)")
    }

    @Test func aFormThatSendsAsksFirstAndThenSends() async throws {
        let s = try StandIn()
        fixture(s, "/form", """
        <title>Note</title><body><form action="/sent" method="post"><label>Note <input name="note" value=""></label>
        <button type="submit">Send message</button></form></body>
        """)
        fixture(s, "/sent", "<title>Sent</title><body><p>Your note was sent.</p></body>")
        let t = task(s)
        defer { t.closePage() }
        _ = try await t.open("\(s.url)/form")
        let typed = try await t.type(0, "Hello from the panel")
        #expect(typed == "Typed 20 characters into [0].")
        var clickError: Error?
        let sending = Task { @MainActor in
            do { return try await t.click(1) }
            catch { clickError = error; changed(); throw error }
        }
        defer { sending.cancel(); withExtendedLifetime(s) {} }
        try await until { clickError != nil || t.approval != nil }
        if let clickError { throw clickError }
        let card = try #require(t.approval)
        #expect(card.title == "SEND - NEEDS YOUR OK" && card.act == .send && card.host == "127.0.0.1")
        #expect(card.lines == ["Send this on 127.0.0.1?", "The note: \"Hello from the panel\""])
        #expect(card.consequence == "This will send a message.")
        #expect(t.mode == .waiting)
        t.answer(card, BrowserTask.once)
        let out = try await sending.value
        #expect(out.contains("Clicked [1].") && out.contains("Your note was sent."))
        #expect(s.paths.contains("/sent"))
        #expect(t.mode != .waiting && t.approval == nil)
    }

    @Test func aDeclinedSendDoesNotSend() async throws {
        let s = try StandIn()
        fixture(s, "/form", "<title>Note</title><body><form action='/sent' method='post'><button type='submit'>Send message</button></form></body>")
        fixture(s, "/sent", "<title>Sent</title><body><p>Sent.</p></body>")
        let t = task(s)
        defer { t.closePage() }
        _ = try await t.open("\(s.url)/form")
        var clickError: Error?
        let sending = Task { @MainActor in
            do { return try await t.click(0) }
            catch { clickError = error; changed(); throw error }
        }
        defer { sending.cancel(); withExtendedLifetime(s) {} }
        try await until { clickError != nil || t.approval != nil }
        if let clickError { throw clickError }
        t.answer(try #require(t.approval), BrowserTask.no)
        let failed = await #expect(throws: ToolFault.self) { _ = try await sending.value }
        #expect(failed?.errorDescription == "The user declined. Do not try to do this another way.")
        #expect(!s.paths.contains("/sent") && t.mode == .running)
    }

    @Test func aPasswordFieldIsLeftForThePersonAndNeverTyped() async throws {
        let s = try StandIn()
        fixture(s, "/login", """
        <title>Sign in</title><body><form action="/home" method="post"><input name="user" autocomplete="username">
        <input type="password" name="password" value="invented-secret"><button type="submit">Sign in</button></form></body>
        """)
        fixture(s, "/home", "<title>Home</title><body><p>Welcome to your account.</p></body>")
        let t = task(s)
        defer { t.closePage() }
        var openError: Error?
        let opening = Task { @MainActor in
            do { return try await t.open("\(s.url)/login") }
            catch { openError = error; changed(); throw error }
        }
        defer { opening.cancel() }
        try await until { openError != nil || (t.mode == .yours && t.turn == .signIn) }
        if let openError { throw openError }
        try #require(
            t.mode == .yours && t.turn == .signIn,
            "mode=\(t.mode) turn=\(String(describing: t.turn)) wait=\(String(describing: t.wait)) load=\(t.page.loadDiagnostic)"
        )
        #expect(t.turn?.title == "YOUR TURN: SIGN IN")
        let current = await t.page.snapshot()
        let live = try #require(current)
        let pw = try #require(live.els.first { $0.type == "password" })
        #expect(pw.secret && pw.text.isEmpty && pw.kind == .password)
        // The person signs in in the panel; the agent waits for the hand back.
        t.handBack()
        let out = try await opening.value
        defer { withExtendedLifetime(s) {} }
        #expect(out.contains("The page needed the user (sign in)") && out.contains("password field: (hidden)"), "OUT:\(out)")
        #expect(!out.contains("invented-secret"))
        let refused = await #expect(throws: ToolFault.self) { _ = try await t.type(pw.i, "not allowed") }
        #expect(refused?.errorDescription?.contains("Passwords, codes and card details are never typed") == true)
    }

    @Test func stopEndsTheTaskAtOnceAndKeepsThePage() async throws {
        let s = try StandIn()
        fixture(s, "/login", "<title>Sign in</title><body><form><input type='password' name='pw'><button>Sign in</button></form></body>")
        let t = task(s)
        defer { t.closePage() }
        var openError: Error?
        let opening = Task { @MainActor in
            do { return try await t.open("\(s.url)/login") }
            catch { openError = error; changed(); throw error }
        }
        defer { opening.cancel() }
        try await until { openError != nil || t.mode == .yours }
        if let openError { throw openError }
        try #require(
            t.mode == .yours,
            "mode=\(t.mode) turn=\(String(describing: t.turn)) wait=\(String(describing: t.wait)) load=\(t.page.loadDiagnostic)"
        )
        t.stop()
        let stopped = await #expect(throws: ToolFault.self) { _ = try await opening.value }
        defer { withExtendedLifetime(s) {} }
        #expect(stopped?.errorDescription == "The user stopped the browser. Do not use it again in this reply.")
        #expect(t.mode == .stopped && t.approval == nil && t.turn == nil)
        #expect(t.trace.allSatisfy { $0.state != "running" })
        #expect(t.page.web.url != nil)
    }

    @Test func stopEndsAWaitingApproval() async throws {
        let s = try StandIn()
        fixture(s, "/form", "<title>Note</title><body><form action='/sent' method='post'><button type='submit'>Send message</button></form></body>")
        let t = task(s)
        defer { t.closePage() }
        _ = try await t.open("\(s.url)/form")
        var clickError: Error?
        let sending = Task { @MainActor in
            do { return try await t.click(0) }
            catch { clickError = error; changed(); throw error }
        }
        defer { sending.cancel(); withExtendedLifetime(s) {} }
        try await until { clickError != nil || t.approval != nil }
        if let clickError { throw clickError }
        t.stop()
        _ = await #expect(throws: ToolFault.self) { _ = try await sending.value }
        #expect(t.mode == .stopped && t.approval == nil)
    }

    @Test func theCookieJarIsPersistentAndKeptOutOfBackups() {
        BrowserJar.prepare()
        #expect(BrowserJar.store.isPersistent)
        #expect(BrowserJar.keptOutOfBackups())
        let s = store()
        s.trust("www.example.org")
        #expect(s.trusted("www.example.org:443") && s.trusted("a.www.example.org") && !s.trusted("pay.example.org"))
        s.untrust("www.example.org")
        #expect(!s.trusted("www.example.org"))
    }

    @Test func browserPageIgnoresStaleNavigationFailureAndDiscardEndsWaitingLoad() async throws {
        let s = try StandIn()
        s.hold("/slow")
        fixture(s, "/slow", "<title>Slow</title><body><p>Slow</p></body>")
        fixture(s, "/book", "<title>Rooms</title><body><button type='submit'>Book now</button></body>")
        defer { s.release("/slow"); withExtendedLifetime(s) {} }

        let t = task(s)
        defer { t.closePage() }
        let p = t.page
        let stale = p.web.load(URLRequest(url: URL(string: "\(s.url)/slow")!))
        let loading = Task { @MainActor in await p.load(URL(string: "\(s.url)/book")!) }
        defer { loading.cancel() }
        await Task.yield()
        p.webView(p.web, didFailProvisionalNavigation: stale, withError: URLError(.networkConnectionLost))
        #expect(await loading.value == true)

        let t2 = task(s)
        defer { t2.closePage() }
        let p2 = t2.page
        let stuck = Task { @MainActor in await p2.load(URL(string: "\(s.url)/slow")!, timeout: .seconds(20)) }
        defer { stuck.cancel() }
        try await until { s.waiting("/slow") == 1 }
        p2.discard()
        let ended = try await done("discard ends load") { await stuck.value }
        #expect(ended == false)
        #expect(p2.lastLoadError == "discarded")
        #expect(p2.loadDiagnostic.contains("discarded") && p2.loadDiagnostic.contains("callbacks:"))

        s.on("/silent") { _ in .init(pieces: [], silent: true) }
        let t3 = task(s)
        defer { t3.closePage() }
        let fault = await #expect(throws: ToolFault.self) { _ = try await t3.open("\(s.url)/silent") }
        let desc = fault?.errorDescription ?? ""
        #expect(desc.hasPrefix("The page did not open (") && desc.contains("callbacks:"), "FAULT:\(desc)")
    }
}
