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
        // A page that was read joins the source line, never a card.
        #expect(ReadPageCard.sources([step]) == [card])
        #expect(ReadPageCard.fromSteps([step], hasAnswer: true).isEmpty)
    }

    @Test func onlyAFailedReadGetsACardAndNothingOnceBrowserIsUsed() {
        let url = "https://example.org/line-4/fares"
        // A page being read shows in the steps only.
        let reading = [Step(id: "1", tool: "browser_open", arguments: #"{"url":"\#(url)","private":true}"#, state: .running)]
        #expect(ReadPageCard.fromSteps(reading, finished: false).isEmpty)
        #expect(ReadPageCard.sources(reading).isEmpty)

        let failedCard = ReadPageCard.failed(url, status: 403, privateTask: true)
        #expect(failedCard.failed && failedCard.reason == "Could not read this page. It needs a sign-in.")
        let failedStep = Step(id: "1", tool: "web_fetch", arguments: #"{"url":"\#(url)"}"#, state: .failed, result: "needs sign-in", readPage: failedCard)
        let failedItems = ReadPageCard.fromSteps([failedStep])
        #expect(failedItems == [failedCard])

        let doneCard = ReadPageCard.done(Web.Page(url: url, title: "Fares", text: "Day pass 9.50."))
        let afterBrowser = ReadPageCard.fromSteps([
            Step(id: "1", tool: "browser_open", arguments: #"{"url":"\#(url)"}"#, state: .done, result: QuietRead.READ + "...", readPage: doneCard),
            Step(id: "2", tool: "browser_read", arguments: "{}", state: .done, result: "Page")
        ])
        #expect(afterBrowser.isEmpty)
        #expect(ReadPageCard.sources([
            Step(id: "1", tool: "browser_open", arguments: #"{"url":"\#(url)"}"#, state: .done, result: QuietRead.READ + "...", readPage: doneCard),
            Step(id: "2", tool: "browser_read", arguments: "{}", state: .done, result: "Page")
        ]).isEmpty)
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

    @Test func aFailedReadOutGetsTheReadCard() {
        let url = "https://example.org/signin"
        let card = ReadPageCard.failed(url, detail: "It needs a sign-in.")
        let out = Step(id: "1", tool: "read_out", arguments: #"{"source":"\#(url)"}"#, state: .failed, result: "failed", readPage: card)
        #expect(ReadPageCard.failedCard(out) == card)
        let other = Step(id: "2", tool: "read_out", arguments: #"{"source":"\#(url)"}"#, state: .failed, result: "Error: Could not read this page.")
        #expect(ReadPageCard.failedCard(other)?.host == "example.org")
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

    @Test func readCardsFollowSharedRecoveryVectors() throws {
        let cases = try #require(vectors("read-cards")["cases"]?.items)
        #expect(cases.count >= 15)
        for c in cases {
            let id = try #require(c["id"]?.text)
            let hasAnswer = try #require(c["hasAnswer"]?.flag)
            let finished = try #require(c["finished"]?.flag)
            var steps: [Step] = []
            for o in c["steps"]?.items ?? [] {
                let rawName = try #require(o["name"]?.text)
                let rawStatus = try #require(o["status"]?.text)
                let state: Step.State
                switch rawStatus {
                case "done": state = .done
                case "failed": state = .failed
                case "denied": state = .skipped
                case "waiting": state = .waiting
                default: state = .running
                }
                let sources: [SearchSource]? = o["sources"]?.items.map { arr in
                    arr.compactMap { s in
                        guard let title = s["title"]?.text, let url = s["url"]?.text else { return nil }
                        return SearchSource(title: title, url: url, date: s["date"]?.text ?? "", service: s["service"]?.text ?? "")
                    }
                }
                let problem = o["searchProblem"]?.text.map { SearchProblem(title: "Search turned away", words: "Refused", why: $0) }
                let card: ReadPageCard? = o["readPage"].flatMap { rp -> ReadPageCard? in
                    guard let url = rp["url"]?.text, let host = rp["host"]?.text else { return nil }
                    return ReadPageCard(
                        url: url,
                        host: host,
                        title: rp["title"]?.text ?? "",
                        words: rp["words"]?.count ?? 0,
                        excerpt: rp["excerpt"]?.text ?? "",
                        failed: rp["failed"]?.flag ?? false,
                        reason: rp["reason"]?.text ?? ""
                    )
                }
                steps.append(Step(
                    id: try #require(o["id"]?.text),
                    tool: rawName,
                    arguments: o["args"]?.text ?? "",
                    state: state,
                    result: o["result"]?.text ?? "",
                    sources: sources,
                    searchProblem: problem,
                    readPage: card
                ))
            }
            let got = ReadPageCard.fromSteps(steps, hasAnswer: hasAnswer, finished: finished).map { ($0.url, $0.failed) }
            let want = (c["expected"]?.items ?? []).compactMap { o -> (String, Bool)? in
                guard let url = o["url"]?.text, let failed = o["failed"]?.flag else { return nil }
                return (url, failed)
            }
            #expect(got.map(\.0) == want.map(\.0), "urls mismatch for \(id)")
            #expect(got.map(\.1) == want.map(\.1), "failed flags mismatch for \(id)")
            let wantReads = (c["reads"]?.items ?? []).compactMap(\.text)
            #expect(ReadPageCard.sources(steps).map(\.url) == wantReads, "source line reads mismatch for \(id)")

            if let wantFailed = c["failedSteps"]?.items {
                var byId: [String: (String, String)] = [:]
                for o in wantFailed {
                    if let sid = o["id"]?.text, let host = o["host"]?.text, let reason = o["reason"]?.text {
                        byId[sid] = (host, reason)
                    }
                }
                for step in steps {
                    let card = ReadPageCard.failedCard(step)
                    if let exp = byId[step.id] {
                        #expect(card?.host == exp.0, "host mismatch for \(id) step \(step.id)")
                        #expect(card?.reason == exp.1, "reason mismatch for \(id) step \(step.id)")
                    } else {
                        #expect(card == nil, "expected no failedCard for \(id) step \(step.id)")
                    }
                }
            }
        }
        let snakeSteps = [
            Step(id: "1", tool: "web_search", arguments: #"{"query":"Harbour Noodle"}"#, state: .done, result: "1 result", sources: [SearchSource(title: "Harbour Noodle", url: "https://harbour-noodle.example/menu", date: "2026-11-10", service: "Kagi")]),
            Step(id: "2", tool: "web_fetch", arguments: #"{"url":"https://noodle-zone.example/menu"}"#, state: .failed, result: "Error: HTTP 404"),
        ]
        #expect(ReadPageCard.fromSteps(snakeSteps, hasAnswer: true, finished: true).isEmpty)
        #expect(ReadPageCard.failedCard(snakeSteps[1])?.host == "noodle-zone.example")
    }

    @Test func sourceLineWordsFollowSharedVectors() throws {
        let lines = try #require(vectors("read-cards")["lines"]?.items)
        #expect(lines.count >= 10)
        for c in lines {
            let id = c["id"]?.text ?? ""
            let services = (c["services"]?.items ?? []).compactMap(\.text)
            let results = c["results"]?.count ?? 0
            let sources = (0..<results).map { i in SearchSource(title: "Result \(i)", url: "https://found.example/\(i)", date: "2026-12-0\(i % 9 + 1)", service: services[i % services.count]) }
            let note = c["note"]?.text ?? ""
            let reads = (c["reads"]?.items ?? []).compactMap(\.text)
            let readNote = c["readNote"]?.text ?? ""
            #expect(SearchLine.text(sources, note: note, reads: reads, readNote: readNote) == c["text"]?.text, "text for \(id)")
            #expect(SearchLine.spoken(sources, note: note, reads: reads, readNote: readNote) == c["spoken"]?.text, "spoken for \(id)")
        }
    }

    @Test func aFailedReadSaysWhyFollowingSharedVectors() throws {
        let reasons = try #require(vectors("read-cards")["reasons"]?.items)
        for o in reasons {
            let status = o["status"]?.count ?? 0, detail = o["detail"]?.text ?? ""
            #expect(ReadPageCard.failureLine(status, detail: detail) == o["reason"]?.text, "reason for \(status) '\(detail)'")
        }
    }
    /// From the address nothing answers at to the line on the card under the answer.
    @Test func aSiteThatDoesNotAnswerSaysSoOnTheCard() async throws {
        #expect(Web.late(URLError(.timedOut)) == "The site did not answer in time." && Web.late(URLError(.serverCertificateUntrusted)) == "The site has no safe connection." && Web.late(URLError(.cannotFindHost)) == nil)
        let url = "http://127.0.0.1:1/hours"
        let e = try await #require(throws: ToolFault.self) { _ = try await Web.page(url) }
        let step = Step(id: "1", tool: "web_fetch", arguments: #"{"url":"\#(url)"}"#, state: .failed, result: e.told("It did not work."))
        #expect(ReadPageCard.fromSteps([step], hasAnswer: true, finished: true).map(\.reason) == ["Could not read this page. The site could not be reached."])
    }
}
