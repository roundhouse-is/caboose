import Foundation
import Testing
import WebKit
@testable import Caboose

/// Private tasks, the read card in chat and the signed-in site list, with invented local pages and cookies only.
@Suite(.serialized) @MainActor struct BrowserPrivateAndReadCardTests {
    private func store() -> BrowserStore {
        let d = UserDefaults(suiteName: "browser-private-\(UUID().uuidString)")!
        let s = BrowserStore(defaults: d)
        s.add("127.0.0.1")
        return s
    }
    private func fixture(_ s: StandIn, _ path: String, _ body: String) {
        s.on(path) { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(body.utf8)]) }
    }
    private func wait(within: Duration = .seconds(10), _ what: @escaping @MainActor () async -> Bool) async -> Bool {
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
        #expect(await BrowserJar.setCookie(saved))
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

            let persistent = await BrowserJar.allCookies()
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

    // MARK: Read card

    @Test func readCardCapturesHostOnlyWordCountAndThreeLineExcerpt() {
        let page = Web.Page(
            url: "https://example.org/line-4/fares?token=secret123",
            title: "  Departures and fares, Line 4  ",
            text: "Day pass is 9.50.\nEvening pass is 6.00.\nWeekend pass is 12.00.\nNight bus runs hourly."
        )
        let card = ReadPageCard.done(page, readBy: "Read through Parallel")
        #expect(card.title == "Departures and fares, Line 4")
        #expect(card.host == "example.org")
        #expect(!card.host.contains("token") && !card.host.contains("/line-4"))
        #expect(card.words > 0)
        #expect(card.excerpt.components(separatedBy: "\n").count <= 3)
        #expect(card.excerpt.contains("Day pass is 9.50.") && !card.excerpt.contains("Night bus"))
        #expect(!card.failed && card.privateTask == false && card.readBy == "Read through Parallel")

        let step = Step(id: "1", tool: "browser_open", arguments: #"{"url":"https://example.org/line-4/fares"}"#, state: .done, result: QuietRead.READ + "...", readPage: card)
        let items = ReadPageCard.fromSteps([step])
        #expect(items == [.ready(card)])
    }

    @Test func readCardShowsReadingFailedAndHidesOnceBrowserIsUsed() {
        let url = "https://example.org/line-4/fares"
        let reading = ReadPageCard.fromSteps([Step(id: "1", tool: "browser_open", arguments: #"{"url":"\#(url)","private":true}"#, state: .running)])
        #expect(reading == [.reading(url: url, host: "example.org", privateTask: true)])
        #expect(ReadPageCard.fromSteps([Step(id: "1", tool: "browser_open", arguments: #"{"url":"\#(url)"}"#, state: .running)], browserActive: true).isEmpty)

        let failedCard = ReadPageCard.failed(url, status: 403, privateTask: true)
        #expect(failedCard.failed && failedCard.reason == "Could not read this page. It needs a sign-in.")
        let failedStep = Step(id: "1", tool: "web_fetch", arguments: #"{"url":"\#(url)"}"#, state: .failed, result: "needs sign-in", readPage: failedCard)
        let failedItems = ReadPageCard.fromSteps([failedStep])
        #expect(failedItems == [.ready(failedCard)])

        let doneCard = ReadPageCard.done(Web.Page(url: url, title: "Fares", text: "Day pass 9.50."))
        let afterBrowser = ReadPageCard.fromSteps([
            Step(id: "1", tool: "browser_open", arguments: #"{"url":"\#(url)"}"#, state: .done, result: QuietRead.READ + "...", readPage: doneCard),
            Step(id: "2", tool: "browser_read", arguments: "{}", state: .done, result: "Page")
        ])
        #expect(afterBrowser.isEmpty)
    }

    @Test func readCardButtonsDecideDirectVsConfirmCopyAndShownUrls() {
        #expect(ReadCardActions.openDecision("https://example.org/line-4/fares") == .direct)
        #expect(ReadCardActions.openDecision("http://example.org/line-4") == .confirm)
        #expect(ReadCardActions.openDecision("https://xn--80ak6aa92e.example/") == .confirm)
        #expect(ReadCardActions.openDecision("https://user:pass@example.org/") == .confirm)
        #expect(ReadCardActions.openDecision("https://example.org/" + String(repeating: "x", count: 60)) == .confirm)
        #expect(ReadCardActions.openDecision("javascript:alert(1)") == .invalid)

        let card = ReadPageCard(url: "https://example.org/line-4/fares", host: "example.org", title: "Fares", words: 12, excerpt: "Day pass 9.50.")
        #expect(ReadCardActions.copyUrl(card) == "https://example.org/line-4/fares")
        let steps = [
            Step(id: "1", tool: "browser_open", arguments: #"{"url":"https://example.org/line-4/fares"}"#, state: .done, result: QuietRead.READ + "...", readPage: card),
            Step(id: "2", tool: "phone.open", arguments: #"{"url":"https://rooms.example/book"}"#, state: .done, result: "Opened")
        ]
        #expect(ReadPageCard.shownUrls(steps) == ["https://example.org/line-4/fares"])
    }

    @Test func readCardSecretsAreKeptOutOfSavedSteps() throws {
        let card = ReadPageCard(
            url: "https://example.org/",
            host: "example.org",
            title: "Key sk-abcdefghijklmnop1234",
            words: 4,
            excerpt: "Use sk-abcdefghijklmnop1234"
        )
        let step = Step(id: "1", tool: "web_fetch", arguments: #"{"url":"https://example.org/"}"#, state: .done, result: "ok", readPage: card)
        let saved = try #require(Kept.saved(step).readPage)
        #expect(!saved.title.contains("sk-abcdefghijklmnop1234"))
        #expect(!saved.excerpt.contains("sk-abcdefghijklmnop1234"))
        #expect(saved.excerpt.contains(Kept.hidden))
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
            #expect(await BrowserJar.setCookie(cookie))
        }
        let listed = await wait(within: .seconds(10)) {
            let names = await jar.signedInSites()
            return names.contains("alpha.example") && names.contains("beta.example")
        }
        let initial = await jar.signedInSites()
        #expect(listed, "cookies were not listed: \(initial)")

        await jar.signOut("alpha.example")
        let gone = await wait(within: .seconds(10)) { await !jar.signedInSites().contains("alpha.example") }
        let afterOne = await jar.signedInSites()
        #expect(gone && afterOne.contains("beta.example"), "after signing out one: \(afterOne)")
        let betaHas = await jar.hasCookies("beta.example")
        let alphaHas = await jar.hasCookies("alpha.example")
        #expect(betaHas && !alphaHas)

        await jar.clearAll()
        let cleared = await wait(within: .seconds(10)) { await jar.signedInSites().isEmpty }
        #expect(cleared)

        await jar.signOut("alpha.example")
        await jar.signOut("beta.example")
    }

    @Test func stalledDataStoreBoundsSignedInListAndCleanup() async throws {
        let stuck = Stuck()
        defer { stuck.free() }
        let d = UserDefaults(suiteName: "browser-stalled-\(UUID().uuidString)")!
        let jar = BrowserStore(
            defaults: d,
            timeout: .milliseconds(250),
            fetchCookieHosts: { await stuck.here(); return ["alpha.example"] },
            removeHostData: { _ in await stuck.here() },
            removeAllData: { await stuck.here() }
        )

        let sites = try await done("signedInSites", within: .seconds(5)) { await jar.signedInSites() }
        #expect(sites.isEmpty)
        let has = try await done("hasCookies", within: .seconds(5)) { await jar.hasCookies("alpha.example") }
        #expect(!has)
        try await done("signOut", within: .seconds(5)) { await jar.signOut("alpha.example") }
        try await done("clearAll", within: .seconds(5)) { await jar.clearAll() }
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
