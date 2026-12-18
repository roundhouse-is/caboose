import Foundation
import Testing
@testable import Caboose

/// Read cards in chat and bounded `BrowserStore` timeouts without WebKit. Live private-task and WebKit cookie-store tests are in `BrowserPrivateAndReadCardWebKitTests`.
@MainActor struct BrowserPrivateAndReadCardTests {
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
}
