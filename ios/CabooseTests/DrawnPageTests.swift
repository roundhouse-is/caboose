import Foundation
import Observation
import Testing
@testable import Caboose

/// The reading of a page drawn by its scripts, with views that stand in for WebKit: why a page gives no words, the second view, the wipe
/// and the bounds. `WebKitPageTests` reads such pages in WebKit itself, on a Mac and by hand. See docs/contribution/ci.md.
@MainActor struct DrawnPageTests {
    private let url = URL(string: "https://example.com/page")!

    @Test func aPageWithoutWordsSaysWhy() async throws {
        let cases: [(FakeView.How, String, Bool)] = [(.empty, "no words for", false), (.fails(-1004), "the load failed, NSURLErrorDomain -1004", false), (.fails(-1003), "the load failed, NSURLErrorDomain -1003", false), (.status(404), "the answer was 404 text/html", false), (.pdf, "the answer was 200 application/pdf", false), (.fails(-1001), "the load failed, NSURLErrorDomain -1001", true), (.fails(-1005), "the load failed, NSURLErrorDomain -1005", true), (.ends, "its process ended", true)]
        for (how, why, didNotRun) in cases {
            let s = Stage([how]), got = try await s.reader.read(url, most: 10_000)
            #expect(got.page == nil && got.why.hasPrefix(why) && got.why.contains(". Seen: "), "\(got.why)")
            #expect(got.isDidNotRun == didNotRun, "\(why)")
            #expect(s.doings.all.last == "close 1", "a view that lost its page is ended: \(s.doings.all)")
            let shown = await WebPages.show(Web.Page(url: url.absoluteString, text: "", why: got.why), "", "", 6_000)
            #expect(shown.hasSuffix("This page has no text of its own.") && shown.contains("Not drawn: \(why)"))
        }
    }
    @Test func aPageIsReadAndItsViewWaits() async throws {
        let s = Stage([.words]), got = try await s.reader.read(url, most: 10_000)
        #expect(got.page?.title == "App" && got.page?.text.contains("first platform") == true && got.why.isEmpty)
        #expect(s.doings.all == ["new 1", "show 1", "load 1", "hide 1", "blank 1"])
    }
    /// A view is wiped only once it shows the blank page, and before it shows the next. One that is not blank, or whose wipe stalls, is ended.
    @Test func theWipeComesFirstAndOnlyOnABlankView() async throws {
        let s = Stage([.words, .words, .words])
        _ = try await s.reader.read(url, most: 10_000)
        s.views[0].staysOnPage = true
        #expect(try await s.reader.read(url, most: 10_000).page != nil)
        #expect(s.doings.all == ["new 1", "show 1", "load 1", "hide 1", "blank 1", "wipe 1", "name 1", "show 1", "load 1", "hide 1", "blank 1"])
        #expect(try await s.reader.read(url, most: 10_000).page != nil)
        #expect(s.doings.all.suffix(6) == ["close 1", "new 2", "show 2", "load 2", "hide 2", "blank 2"], "\(s.doings.all)")
        s.views[1].stuckWipe = true
        defer { s.stuck.free() }
        #expect(try await s.reader.read(url, most: 10_000).page != nil, "the read goes on while the wipe still hangs")
        #expect(s.doings.all.suffix(7) == ["wipe 2", "close 2", "new 3", "show 3", "load 3", "hide 3", "blank 3"], "\(s.doings.all)")
    }
    /// A kept view that never shows the page says nothing about the page, so it is read again in a new view.
    @Test func aKeptViewThatShowsNothingIsLeftForANewOne() async throws {
        let s = Stage([.words, .words])
        _ = try await s.reader.read(url, most: 10_000)
        s.views[0].how = .silent
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page?.title == "App")
        #expect(s.doings.all.suffix(11) == ["wipe 1", "name 1", "show 1", "load 1", "hide 1", "close 1", "new 2", "show 2", "load 2", "hide 2", "blank 2"], "\(s.doings.all)")
    }
    /// A call that never answers, and does not hear that it was stopped, ends the read with a fault that names the steps, and its view.
    @Test func aStallEndsTheReadAndItsView() async throws {
        let s = Stage([.words, .words])
        defer { s.stuck.free() }
        s.stuckLook = true
        let error = await #expect(throws: Stall.self) { _ = try await s.reader.read(url, most: 10_000) }
        #expect(error?.errorDescription == DrawnPage.stalled.errorDescription && error.map { "\($0)" }?.contains("load") == true, "the read ends while the look still hangs")
        #expect(s.doings.all.last == "close 1")
        s.stuckLook = false
        #expect(try await s.reader.read(url, most: 10_000).page != nil && s.doings.all.contains("new 2"))
    }
    /// Each call answers in time, but a page that never stands still and a slow phone together would take longer than a chat should wait.
    @Test func noReadOutlastsItsCap() async throws {
        var pace = Stage.fast
        pace.limit = .seconds(30); pace.cap = .milliseconds(500)
        let s = Stage([.growing], pace: pace)
        let error = await #expect(throws: Stall.self) {
            _ = try await done("the read", within: .seconds(20)) { try await s.reader.read(url, most: 10_000) }
        }
        #expect(error.map { "\($0)" }?.contains("over the cap") == true, "the cap ends the read, not its 30 s limit")
        try await until { s.doings.all.last == "close 1" }
    }

    @MainActor private final class ChainHost: PageReadingHost {
        let settings = Settings()
        let draw: (URL) async throws -> BrowserOutcome
        var freeCalls = 0
        var articleYes = false
        var phonePage: Web.Page?
        init(_ draw: @escaping (URL) async throws -> BrowserOutcome) { self.draw = draw }
        func look(_ model: String, _ system: String, _ user: String, _ jpeg: Data) async throws -> String { "" }
        func image(_ url: String) async -> Data? { nil }
        func phone(_ url: String) async throws -> Web.Page { phonePage ?? Web.Page(url: url, text: "") }
        func browser(_ url: String) async throws -> BrowserOutcome { try await draw(URL(string: url)!) }
        func freeRead(_ kind: SearchKind, _ url: String) async throws -> String? { freeCalls += 1; return "Words from Parallel." }
        func isPublic(_ url: String) -> Bool { true }
        func article(_ url: String, _ title: String, _ text: String) async -> Bool { articleYes }
    }

    private func chain(_ s: Stage) async -> (error: Error?, host: ChainHost) {
        let host = ChainHost { [reader = s.reader!] url in try await reader.read(url, most: 10_000) }
        do { _ = try await PageReading.read(url.absoluteString, host); return (nil, host) }
        catch { return (error, host) }
    }

    @Test func aShortDrawnPageStopsTheChainAndCallsNoReader() async {
        let s = Stage([.markup("<html><head><title>Hours</title></head><body><p>Open Mon to Fri, 9 to 17. Closed on holidays.</p></body></html>")])
        let (error, host) = await chain(s)
        #expect(error is PageUnread && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
    }

    @Test func aDrawnSignInPageStopsTheChainAndCallsNoReader() async {
        let html = "<html><body><form><input type=\"password\"><p>Email</p><p>Password</p><button>Log in</button></form></body></html>"
        let s = Stage([.markup(html)])
        let (error, host) = await chain(s)
        #expect(error is PageUnread && (error as? PageUnread)?.why == PageUnread.signIn && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
    }

    @Test func aSignInPageWithoutVisibleLettersStopsTheChainAndCallsNoReader() async {
        let html = "<html><body><form><input type=\"password\" placeholder=\"Password\"><input type=\"submit\" value=\"Log in\"></form></body></html>"
        let s = Stage([.markupBlank(html)])
        let (error, host) = await chain(s)
        #expect(error is PageUnread && (error as? PageUnread)?.why == PageUnread.signIn && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
    }

    @Test func inTheBackgroundTheBrowserDidNotRunAndNoReaderIsCalled() async {
        let s = Stage([.words], background: true)
        let (error, host) = await chain(s)
        #expect(error is PageUnread && (error as? PageUnread)?.why == PageUnread.noBrowser && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
        #expect(s.doings.all.isEmpty)
    }

    @Test func backgroundDuringTheReadIsDidNotRunNotNothing() async throws {
        let s = Stage([.empty])
        s.flipToBackground = true
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.isDidNotRun && got.why.contains("background"), "\(got.why)")
        let c = Stage([.empty])
        c.flipToBackground = true
        let (error, host) = await chain(c)
        #expect(error is PageUnread && (error as? PageUnread)?.why == PageUnread.noBrowser && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
    }

    @Test func lettersScriptFailureIsDidNotRunNotNothing() async throws {
        let s = Stage([.noLetters])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.isDidNotRun && got.why.contains("letters"), "\(got.why)")
        let c = Stage([.noLetters])
        let (error, host) = await chain(c)
        #expect(error is PageUnread && (error as? PageUnread)?.why == PageUnread.noBrowser && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
    }

    @Test func aStallStopsTheChainAndCallsNoReader() async {
        let s = Stage([.words, .words])
        defer { s.stuck.free() }
        s.stuckLook = true
        let (error, host) = await chain(s)
        #expect(error is PageUnread && (error as? PageUnread)?.why == PageUnread.noBrowser && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
        #expect(s.doings.all.last == "close 1")
    }

    @Test func aFailedLetterLookIsTriedAgainAndStillReads() async throws {
        let s = Stage([.lettersFailOnce])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page?.title == "App", "\(got.why)")
        #expect(got.page?.text.contains("first platform") == true)
        #expect(!got.isDidNotRun)
    }

    @Test func aFailedLookDuringTheWaitIsDidNotRun() async throws {
        let s = Stage([.lettersFailThenEmpty])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.isDidNotRun && got.why.contains("letters"), "\(got.why)")
    }

    @Test func aLookAtTheBlankPageBeforeItCommitsIsNotStill() async throws {
        let s = Stage([.lateCommit(60)])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page?.title == "App" && got.page?.text.contains("first platform") == true, "\(got.why)")
    }

    @Test func aPageThatNeverShowsIsDidNotRun() async throws {
        let s = Stage([.lateCommit(10_000)])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && got.why.contains("did not come in time"), "\(got.why)")
    }

    @Test func aLookThatFailsBeforeThePageShowsIsDidNotRun() async throws {
        let s = Stage([.lettersFailBeforeCommit])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && got.why.contains("did not come in time"), "\(got.why)")
    }

    @Test func looksBeforeTheLoadEndsDoNotCountAsStill() async throws {
        let s = Stage([.loadingThenReady(30)])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page?.title == "App", "\(got.why)")
        #expect(got.page?.text.contains("first platform") == true)
    }

    @Test func aLongArticleBesideALoadThatNeverEndsIsReadAfterTheLongerWait() async throws {
        var pace = Stage.fast
        pace.limit = .seconds(3_600); pace.cap = .seconds(3_600)
        let s = Stage([.longArticleHang], pace: pace), start = ContinuousClock.now
        let got = try await done("the read") { try await s.reader.read(url, most: 10_000) }
        let took = ContinuousClock.now - start
        #expect(got.page?.title == "App" && got.page?.text.contains("first platform") == true, "\(got.why)")
        #expect(took >= .milliseconds(180), "it waits the longer wait: \(took)")
    }

    @Test func wordsSeenBeforeA403OrPdfAreDidNotRun() async throws {
        for how in [FakeView.How.wordsThen403, .wordsThenPdf] {
            let s = Stage([how])
            let got = try await s.reader.read(url, most: 10_000)
            #expect(got.page == nil && got.isDidNotRun, "\(how): \(got.why)")
        }
    }

    @Test func anEmptyPageThatLoadedAndStoodGoesOnToReaders() async {
        let s = Stage([.empty])
        let host = ChainHost { [reader = s.reader!] url in try await reader.read(url, most: 10_000) }
        host.articleYes = true
        do {
            let p = try await PageReading.read(url.absoluteString, host)
            #expect(p.text.contains("Words from Parallel.") && p.readBy == SearchKind.parallel.label && host.freeCalls == 1, "\(p) free \(host.freeCalls)")
        } catch {
            Issue.record("an empty page that loaded and stood did not reach a reader: \(error)")
        }
    }

    @Test func aPageThatLoadsTooLateToStandEmptyIsDidNotRun() async throws {
        let s = Stage([.lateEmpty(35)], pace: Stage.short)
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && (got.why.contains("no words in") || got.why.contains("did not come in time")), "\(got.why)")
    }

    @Test func aSlowMarkupDoesNotTurnATooShortWaitIntoNothing() async throws {
        var pace = Stage.short
        pace.limit = .milliseconds(800); pace.step = .milliseconds(10); pace.unsure = .milliseconds(600); pace.answers = 2.0
        let hand = HandTime(), s = Stage([.lateEmpty(40)], pace: pace, time: hand.time)
        s.duringMarkup = { hand.passes(.milliseconds(400)) }
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && got.why.contains("no words in"), "\(got.why)")
    }

    @Test func aPageThatNeverFinishesLoadingIsDidNotRun() async throws {
        let s = Stage([.emptyNoFinish], pace: Stage.short)
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && got.why.contains("finish loading"), "\(got.why)")
    }

    @Test func aPageStillChangingIsDidNotRun() async throws {
        let s = Stage([.changingEmpty], pace: Stage.short)
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && got.why.contains("no words in"), "\(got.why)")
    }

    @Test func aPageThatMovedOnIsDidNotRun() async throws {
        let s = Stage([.emptyMovesOn])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && got.why.contains("moved on"), "\(got.why)")
    }

    /// It showed words, dropped them and moved to an address that failed, so nothing is known of what it says.
    @Test func aPageThatDroppedItsWordsAndMovedOnCallsNoReader() async {
        let (error, host) = await chain(Stage([.wordsEmptyThenFails]))
        #expect((error as? PageUnread)?.why == PageUnread.noBrowser && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
    }

    @Test func aMarkupThatCannotBeReadIsDidNotRun() async throws {
        let s = Stage([.markupFails])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && got.why.contains("markup"), "\(got.why)")
    }

    @Test func aPageThatEndsAtNoWebAddressIsDidNotRun() async throws {
        let s = Stage([.endsAtAbout])
        let got = try await s.reader.read(url, most: 10_000)
        #expect(got.page == nil && got.isDidNotRun && got.why.contains("it ended at"), "\(got.why)")
    }

    @Test func everyDidNotRunStopsTheChainAndCallsNoReader() async {
        let cases: [(FakeView.How, DrawnPage.Pace)] = [(.fails(-1001), Stage.short), (.fails(-1005), Stage.short), (.fails(-1009), Stage.short), (.noLetters, Stage.short), (.lettersFailThenEmpty, Stage.short), (.lateCommit(10_000), Stage.short), (.emptyNoFinish, Stage.short), (.changingEmpty, Stage.short), (.emptyMovesOn, Stage.short), (.markupFails, Stage.short), (.endsAtAbout, Stage.short), (.ends, Stage.short), (.wordsThen403, Stage.fast), (.wordsThenPdf, Stage.fast)]
        for (how, pace) in cases {
            let s = Stage([how], pace: pace)
            let (error, host) = await chain(s)
            #expect(error is PageUnread && (error as? PageUnread)?.why == PageUnread.noBrowser && host.freeCalls == 0, "\(how): \(String(describing: error)) free \(host.freeCalls)")
        }
    }

    @Test func aFormPageStaysOnThePhone() async {
        let html = "<html><body><form><input name=\"q\"><input type=\"submit\" value=\"Search\"></form></body></html>"
        let s = Stage([.markupBlank(html)])
        let (error, host) = await chain(s)
        #expect(error is PageUnread && (error as? PageUnread)?.why == PageUnread.form && host.freeCalls == 0, "\(String(describing: error)) free \(host.freeCalls)")
    }

    @Test func aFormPageFromThePhoneStaysOnThePhone() async {
        let host = ChainHost { _ in .nothing(why: "") }
        host.phonePage = Web.Page(url: url.absoluteString, text: "", form: true)
        do {
            _ = try await PageReading.read(url.absoluteString, host)
            Issue.record("a form page did not stop")
        } catch let e as PageUnread {
            #expect(e.why == PageUnread.form && host.freeCalls == 0, "\(e) free \(host.freeCalls)")
        } catch {
            Issue.record("a form page threw \(error)")
        }
    }

    @Test func aSignInPageWithoutVisibleLettersWithoutDecisionModelSaysSignIn() async {
        let html = "<html><body><form><input type=\"password\" placeholder=\"Password\"><input type=\"submit\" value=\"Log in\"></form></body></html>"
        let s = Stage([.markupBlank(html)])
        let host = ChainHost { [reader = s.reader!] url in try await reader.read(url, most: 10_000) }
        host.articleYes = true
        do {
            _ = try await PageReading.read(url.absoluteString, host)
            Issue.record("a sign-in page without letters came back empty")
        } catch let e as PageUnread {
            #expect(e.why == PageUnread.signIn && host.freeCalls == 0, "\(e) free \(host.freeCalls)")
        } catch {
            Issue.record("a sign-in page threw \(error)")
        }
    }
}

/// What the views of one test did, in order, such as `load 1`.
@Observable @MainActor final class Doings { var all: [String] = [] }

/// A time that passes only as far as the reader waits, so a busy machine changes nothing.
@MainActor final class HandTime {
    private var now = ContinuousClock.now
    func passes(_ by: Duration) { now += by }
    var time: DrawnPage.Time { .init(now: { self.now }, sleep: { self.passes($0); await Task.yield() }) }
}

/// Whether the app is in the background now; a test may turn it on mid-read.
@MainActor final class Background { var on: Bool; init(_ on: Bool) { self.on = on } }

/// A reader whose views stand in for WebKit, made as `hows` says.
@MainActor final class Stage {
    let doings = Doings(), stuck = Stuck()
    var views: [FakeView] = [], stuckLook = false
    /// What happens while the markup is read.
    var duringMarkup: (() -> Void)?
    let bg: Background
    var flipToBackground = false
    private(set) var reader: DrawnPage!
    /// Short enough that a test takes a second at most.
    static let fast = DrawnPage.Pace(limit: .seconds(3), step: .milliseconds(10), settled: .milliseconds(50), unsure: .milliseconds(200), answers: 0.3, cap: .seconds(5))
    /// For ends that run out the time, so a row of the table takes a fraction of a second.
    static let short = DrawnPage.Pace(limit: .milliseconds(400), step: .milliseconds(10), settled: .milliseconds(50), unsure: .milliseconds(150), answers: 0.3, cap: .seconds(5))
    init(_ hows: [FakeView.How], pace: DrawnPage.Pace = Stage.fast, time: DrawnPage.Time = .init(), background: Bool = false) {
        bg = Background(background)
        let bg = self.bg
        reader = DrawnPage(pace: pace, time: time, inBackground: { bg.on }) { [unowned self] _, _ in
            let v = FakeView(self.views.count + 1, hows[self.views.count], self)
            self.views.append(v)
            self.doings.all.append("new \(v.n)")
            return v
        }
    }
}

/// A view that answers at once, as WebKit would, or as `how` says.
@MainActor final class FakeView: PageView {
    enum How { case words, empty, growing, silent, noLetters, status(Int), pdf, fails(Int), ends, markup(String), markupBlank(String), lettersFailOnce, lettersFailThenEmpty, lettersFailBeforeCommit, loadingThenReady(Int), lateCommit(Int), lateEmpty(Int), emptyNoFinish, changingEmpty, emptyMovesOn, markupFails, endsAtAbout, longArticleHang, wordsThen403, wordsThenPdf, wordsEmptyThenFails }
    weak var page: DrawnView?
    var url: URL?
    let n: Int
    var how: How, staysOnPage = false, stuckWipe = false
    /// Weak: a reading can still call the view after its test has ended and its stage is gone.
    private weak var stage: Stage?
    private var count = 0, looks = 0, failedOnce = false
    private var pendingURL: URL?
    private(set) var readied = false
    private static let html = "<html><head><title>App</title></head><body><main><h1>Departures</h1>" + String(repeating: "<p>A train leaves from the first platform, right behind the old clock tower.</p>", count: 6) + "</main></body></html>"

    init(_ n: Int, _ how: How, _ stage: Stage) { self.n = n; self.how = how; self.stage = stage }
    private func did(_ what: String) { stage?.doings.all.append("\(what) \(n)") }

    func load(_ to: URL) -> Bool {
        did("load")
        guard let page else { return true }
        switch how {
        case .silent: return true
        case .fails(let code): page.started(); page.failed(NSURLErrorDomain, code); return true
        case .ends: page.ended(); return true
        default: break
        }
        guard page.mayGo(to: to, main: true) else { return true }
        page.started()
        var status = 200, type = "text/html", showable = true
        if case .status(let s) = how { status = s }
        if case .pdf = how { type = "application/pdf"; showable = false }
        guard page.mayShow(main: true, type: type, status: status, showable: showable) else { return true }
        if case .lateCommit = how { pendingURL = to; return true }
        if case .lateEmpty = how { pendingURL = to; return true }
        if case .lettersFailBeforeCommit = how { pendingURL = to; return true }
        url = to; page.committed()
        if case .emptyNoFinish = how { count = 0; return true }
        page.finished()
        switch how {
        case .empty, .markupBlank, .emptyMovesOn, .changingEmpty: count = 0
        case .endsAtAbout: count = 400; url = URL(string: "about:blank")
        default: count = 400
        }
        return true
    }
    func blank() {
        did("blank")
        guard !staysOnPage, let page, page.mayGo(to: URL(string: "about:blank"), main: true) else { return }
        url = URL(string: "about:blank"); count = 0
        page.committed(); page.finished()
    }
    func letters() async -> (count: Int, ready: Bool)? {
        if let stage, stage.stuckLook { await stage.stuck.here() }
        if let stage, stage.flipToBackground { stage.bg.on = true }
        switch how {
        case .noLetters, .lettersFailBeforeCommit: return nil
        case .lateCommit(let n):
            looks += 1
            if looks > n, let pendingURL { url = pendingURL; count = 400; self.pendingURL = nil; page?.committed(); page?.finished() }
            return (count, true)
        case .lateEmpty(let n):
            looks += 1
            if looks > n, let pendingURL { url = pendingURL; count = 0; self.pendingURL = nil; page?.committed(); page?.finished() }
            return (count, true)
        case .changingEmpty: looks += 1; return (0, looks % 2 == 0)
        case .emptyMovesOn:
            looks += 1
            if looks == 2 { _ = page?.mayGo(to: URL(string: "https://example.com/moved")!, main: true) }
            return (0, true)
        case .emptyNoFinish: return (0, true)
        case .growing: count += 1
        case .lettersFailOnce: if !failedOnce { failedOnce = true; return nil }
        case .lettersFailThenEmpty: looks += 1; if looks == 1 { return nil }; return (0, true)
        case .loadingThenReady(let n):
            looks += 1
            let now = looks > n
            if now { readied = true }
            return (now ? 400 : 100, now)
        case .longArticleHang: return (count, false)
        case .wordsEmptyThenFails:
            looks += 1
            if looks == 3, let page {
                _ = page.mayGo(to: URL(string: "https://example.com/moved"), main: true)
                page.started(); page.failed(NSURLErrorDomain, NSURLErrorCannotConnectToHost)
            }
            return (looks == 1 ? 400 : 0, true)
        case .wordsThen403, .wordsThenPdf:
            looks += 1
            if looks == 2 {
                switch how {
                case .wordsThen403: page?.mayShow(main: true, type: "text/html", status: 403, showable: false)
                default: page?.mayShow(main: true, type: "application/pdf", status: 200, showable: false)
                }
            }
        default: break
        }
        return (count, true)
    }
    func markup(_ most: Int) async -> String? {
        stage?.duringMarkup?()
        if case .markup(let html) = how { return html }
        if case .markupBlank(let html) = how { return html }
        if case .markupFails = how { return nil }
        if case .loadingThenReady = how {
            return readied ? Self.html : "<html><head><title>Loading</title></head><body>Loading</body></html>"
        }
        return url?.scheme == "https" ? Self.html : nil
    }
    func emptyStore() async { did("wipe"); if stuckWipe, let stage { await stage.stuck.here() } }
    func clearName() async -> Bool { did("name"); return true }
    func show() -> Bool { did("show"); return true }
    func hide() { did("hide") }
    func close() { did("close") }
}
