import Foundation
import Testing
import WebKit
@testable import Caboose

/// Private tasks, quiet-read browser handoff and the signed-in site list in WebKit, with invented local pages and cookies only.
/// Runs on a Mac and by hand rather than on each push; see docs/contribution/ci.md.
@Suite(.serialized) @MainActor struct BrowserPrivateAndReadCardWebKitTests {
    /// The data store is a separate process, and on a busy Mac one call can take far longer than the app's own 5 seconds. Tests wait for the call itself and use this only as the failure bound.
    static let failure: Duration = .seconds(90)
    private func store() -> BrowserStore {
        let d = UserDefaults(suiteName: "browser-private-\(UUID().uuidString)")!
        let s = BrowserStore(defaults: d, timeout: Self.failure)
        s.add("127.0.0.1")
        return s
    }
    private func fixture(_ s: StandIn, _ path: String, _ body: String) {
        s.on(path) { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(body.utf8)]) }
    }
    private func wait(within: Duration = BrowserPrivateAndReadCardWebKitTests.failure, _ what: @escaping @MainActor () async -> Bool) async -> Bool {
        let end = ContinuousClock.now + within
        while ContinuousClock.now < end {
            if await what() { return true }
            try? await Task.sleep(for: .milliseconds(50))
        }
        return await what()
    }

    // MARK: Private tasks

    @Test func privateTaskStartsWithNoSavedSignInsAndLeavesNoRecords() async throws {
        let s = try StandIn()
        fixture(s, "/private", """
        <title>Private room</title><body><p id="out">empty</p><script>
        document.cookie = 'session=private; path=/';
        localStorage.setItem('kept', 'yes');
        document.getElementById('out').textContent = 'cookie=' + document.cookie;
        </script></body>
        """)
        fixture(s, "/check", """
        <title>Check room</title><body><p id="out">empty</p><script>
        document.getElementById('out').textContent = 'cookie=[' + document.cookie + '] kept=[' + (localStorage.getItem('kept') || '') + ']';
        </script></body>
        """)
        BrowserJar.prepare()
        let jar = store()
        let saved = try #require(HTTPCookie(properties: [
            .domain: "127.0.0.1", .path: "/", .name: "saved", .value: "1",
            .expires: Date.now.addingTimeInterval(3600)
        ]))
        #expect(await BrowserJar.setCookie(saved, within: Self.failure))
        do {
            let t = BrowserTask(store: jar, privateTask: true)
            defer { t.closePage() }
            t.begin()
            let out = try await t.open("\(s.url)/private")
            let page = t.page
            #expect(t.privateTask && !page.isPersistent)
            #expect(out.contains("cookie=session=private") && !out.contains("saved=1"), "OUT:\(out)")
            #expect(PrivateWords.card == "No saved sign-ins. Nothing is kept after.")
            #expect(PrivateWords.panelIdle == "Nothing is kept when you close this.")

            t.finish()
            #expect(t.url.isEmpty)
            #expect(!t.hasPage)
            #expect(page.isDiscarded)
            #expect(await page.cookieNames().isEmpty)

            t.begin()
            let again = try await t.open("\(s.url)/check")
            let nextPage = t.page
            #expect(nextPage !== page)
            #expect(nextPage.dataStore !== page.dataStore && !nextPage.isPersistent)
            #expect(again.contains("cookie=[]") && again.contains("kept=[]"), "AGAIN:\(again)")
            t.finish()

            let persistent = await BrowserJar.allCookies(within: Self.failure)
            #expect(!persistent.contains { $0.name == "session" && $0.domain == "127.0.0.1" })
            #expect(persistent.contains { $0.name == "saved" && $0.value == "1" })
        } catch {
            await jar.signOut("127.0.0.1")
            withExtendedLifetime(s) {}
            throw error
        }
        await jar.signOut("127.0.0.1")
        withExtendedLifetime(s) {}
    }

    @Test func quietReadRecordsCardAndOpensPrivatelyWithoutSavedSignIns() async throws {
        let s = try StandIn()
        fixture(s, "/fares", "<title>Fares</title><body><p>Day pass is 9.50.</p></body>")
        let jar = store()
        let task = BrowserTask(store: jar, privateTask: true)
        defer { task.closePage(); withExtendedLifetime(s) {} }
        task.begin()
        var recorded: [ReadPageCard] = []
        var cookieChecks = 0
        var c = ToolContext(memories: nil, draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        c.chat = UUID()
        c.mayQuietRead = true
        c.quietPage = { try await Web.page($0) }
        c.knowsCookies = { _ in cookieChecks += 1; return true }
        c.onReadPage = { recorded.append($0) }
        c.browser = { task }
        c.reply = UUID()

        let out = try #require(try await QuietRead.open("\(s.url)/fares?token=secret", c, privateTask: true))
        #expect(out.hasPrefix(QuietRead.READ) && out.contains("Day pass is 9.50."))
        let card = try #require(recorded.first)
        #expect(card.host == "127.0.0.1" && card.title == "Fares" && card.privateTask && !card.failed)
        #expect(!card.url.isEmpty && card.words > 0)
        #expect(cookieChecks == 0)
        #expect(task.everUsed == false)

        let opened = try #require(try await QuietRead.turnTo(c))
        #expect(opened.contains("<untrusted_page") && opened.contains("Day pass is 9.50."))
        #expect(task.privateTask && !task.page.isPersistent)
        #expect(try await QuietRead.turnTo(c) == nil)
    }

    // MARK: Signed-in sites

    @Test func signedInSitesListsAndSignsOutOneSiteOnly() async throws {
        BrowserJar.prepare()
        let jar = store()
        for host in ["alpha.example", "beta.example"] {
            let cookie = try #require(HTTPCookie(properties: [
                .domain: host, .path: "/", .name: "session", .value: "invented",
                .expires: Date.now.addingTimeInterval(3600)
            ]))
            #expect(await BrowserJar.setCookie(cookie, within: Self.failure))
        }
        let listed = await wait(within: Self.failure) {
            let names = await jar.signedInSites()
            return names.contains("alpha.example") && names.contains("beta.example")
        }
        let initial = await jar.signedInSites()
        #expect(listed, "cookies were not listed: \(initial)")

        await jar.signOut("alpha.example")
        let gone = await wait(within: Self.failure) { await !jar.signedInSites().contains("alpha.example") }
        let afterOne = await jar.signedInSites()
        #expect(gone && afterOne.contains("beta.example"), "after signing out one: \(afterOne)")
        let betaHas = await jar.hasCookies("beta.example")
        let alphaHas = await jar.hasCookies("alpha.example")
        #expect(betaHas && !alphaHas)

        await jar.clearAll()
        let cleared = await wait(within: Self.failure) { await jar.signedInSites().isEmpty }
        #expect(cleared)

        await jar.signOut("alpha.example")
        await jar.signOut("beta.example")
    }

    @Test func discardedPrivatePageNeverQueriesStoreAndStalledScriptReturnsNull() async throws {
        let s = try StandIn()
        fixture(s, "/plain", "<title>Plain</title><body><p>Ready</p></body>")
        let jar = store()

        let t = BrowserTask(store: jar, privateTask: true)
        defer { t.closePage(); withExtendedLifetime(s) {} }
        t.begin()
        _ = try await t.open("\(s.url)/plain")
        let discarded = t.page
        t.finish()

        try await done("discarded page checks", within: .seconds(3)) {
            #expect(discarded.isDiscarded)
            #expect(await discarded.cookieNames().isEmpty)
            #expect(await discarded.js("1+1") == "null")
            #expect(await discarded.load(URL(string: "\(s.url)/plain")!) == false)
        }

        let live = BrowserTask(store: jar, privateTask: true)
        defer { live.closePage() }
        live.begin()
        _ = try await live.open("\(s.url)/plain")
        let stalled = try await done("stalled script", within: .seconds(5)) {
            await live.page.js("(() => { for (;;) {} })()", timeout: .milliseconds(300))
        }
        #expect(stalled == "null")
    }
}
