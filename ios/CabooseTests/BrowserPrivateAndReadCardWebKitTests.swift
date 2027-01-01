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

    @Test func privateTaskAcceptsServerSetCookieWithinTaskOnly() async throws {
        let s = try StandIn()
        s.on("/set-cookie") { _ in
            .init(
                type: "text/html; charset=utf-8",
                headers: ["Set-Cookie": "sid=priv-1; Path=/"],
                pieces: [Data("<title>Set</title><body><p>Set</p></body>".utf8)]
            )
        }
        s.on("/check-cookie") { req in
            let cookie = req.headers["cookie"] ?? ""
            let shown = cookie.isEmpty ? "none" : cookie
            let body = """
            <title>Check</title><body>
            <p>Header: \(shown)</p><p id="js"></p>
            <script>document.getElementById('js').textContent = 'JS: ' + (document.cookie || 'none');</script>
            </body>
            """
            return .init(type: "text/html; charset=utf-8", pieces: [Data(body.utf8)])
        }
        BrowserJar.prepare()
        let jar = store()
        let saved = try #require(HTTPCookie(properties: [
            .domain: "127.0.0.1", .path: "/", .name: "saved", .value: "1",
            .expires: Date.now.addingTimeInterval(3600)
        ]))
        #expect(await BrowserJar.setCookie(saved, within: Self.failure))
        let t1 = BrowserTask(store: jar, privateTask: true)
        let t2 = BrowserTask(store: jar, privateTask: true)
        Browser.shared.adopt(t1)
        Browser.shared.show(t1)
        defer {
            t1.closePage()
            Browser.shared.drop(t1)
            t2.closePage()
            withExtendedLifetime(s) {}
        }
        do {
            t1.begin()
            _ = try await t1.open("\(s.url)/set-cookie")
            let page1 = t1.page
            #expect(t1.privateTask && !page1.isPersistent)
            let setReq = try #require(s.requests.first { $0.path == "/set-cookie" })
            #expect(!(setReq.headers["cookie"] ?? "").contains("saved=1"))

            let check1 = try await t1.open("\(s.url)/check-cookie")
            let checkReq1 = try #require(s.requests.last { $0.path == "/check-cookie" })
            let header1 = checkReq1.headers["cookie"] ?? ""
            #expect(header1.contains("sid=priv-1") && !header1.contains("saved=1"), "HEADER1:\(header1)")
            #expect(check1.contains("Header: sid=priv-1") && check1.contains("JS: sid=priv-1"), "CHECK1:\(check1)")

            // Release the desk slot while keeping t1's private page alive so t2 can check the same host.
            t1.finish()
            #expect(!page1.isDiscarded && t1.hasPage)
            let page1Cookies = await BrowserJar.allCookies(in: page1.dataStore, within: Self.failure)
            #expect(page1Cookies.contains { $0.name == "sid" && $0.value == "priv-1" && $0.domain == "127.0.0.1" })

            t2.begin()
            let check2 = try await t2.open("\(s.url)/check-cookie?task=2")
            let checkReq2 = try #require(s.requests.last { $0.path == "/check-cookie?task=2" })
            let header2 = checkReq2.headers["cookie"] ?? ""
            #expect(!header2.contains("sid=priv-1") && !header2.contains("saved=1"), "HEADER2:\(header2)")
            #expect(!check2.contains("sid=priv-1"), "CHECK2:\(check2)")
            #expect(check2.contains("Header: none") && check2.contains("JS: none"), "CHECK2:\(check2)")
            t2.finish()

            let persistentDuring = await BrowserJar.allCookies(within: Self.failure)
            #expect(!persistentDuring.contains { $0.name == "sid" && $0.domain == "127.0.0.1" })
            #expect(persistentDuring.contains { $0.name == "saved" && $0.value == "1" })

            Browser.shared.hide()
            #expect(t1.url.isEmpty && !t1.hasPage && page1.isDiscarded)
            #expect(await page1.cookieNames().isEmpty)

            t1.begin()
            let after = try await t1.open("\(s.url)/check-cookie?task=after")
            let nextPage = t1.page
            #expect(nextPage !== page1 && nextPage.dataStore !== page1.dataStore && !nextPage.isPersistent)
            let afterReq = try #require(s.requests.last { $0.path == "/check-cookie?task=after" })
            let headerAfter = afterReq.headers["cookie"] ?? ""
            #expect(!headerAfter.contains("sid=priv-1") && !headerAfter.contains("saved=1"), "AFTER:\(headerAfter)")
            #expect(!after.contains("sid=priv-1"), "AFTER_PAGE:\(after)")
            #expect(after.contains("Header: none") && after.contains("JS: none"), "AFTER_PAGE:\(after)")
            t1.finish()

            let persistentAfter = await BrowserJar.allCookies(within: Self.failure)
            #expect(!persistentAfter.contains { $0.name == "sid" && $0.domain == "127.0.0.1" })
            #expect(persistentAfter.contains { $0.name == "saved" && $0.value == "1" })
        } catch {
            await jar.signOut("127.0.0.1")
            throw error
        }
        await jar.signOut("127.0.0.1")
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
        var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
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

        try await done("discarded page checks") {
            #expect(discarded.isDiscarded)
            #expect(await discarded.cookieNames().isEmpty)
            #expect(await discarded.js("1+1") == "null")
            #expect(await discarded.load(URL(string: "\(s.url)/plain")!) == false)
        }

        let live = BrowserTask(store: jar, privateTask: true)
        defer { live.closePage() }
        live.begin()
        _ = try await live.open("\(s.url)/plain")
        let stalled = try await done("stalled script") {
            await live.page.js("(() => { for (;;) {} })()", timeout: .milliseconds(300))
        }
        #expect(stalled == "null")
    }
}
