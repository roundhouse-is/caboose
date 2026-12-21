import Foundation
import Observation
import Testing
@testable import Caboose

/// The reading of a page drawn by its scripts, with views that stand in for WebKit: why a page gives no words, the second view, the wipe
/// and the bounds. `WebKitPageTests` reads such pages in WebKit itself, on a Mac and by hand. See docs/contribution/ci.md.
@MainActor struct DrawnPageTests {
    private let url = URL(string: "https://example.com/page")!

    @Test func aPageWithoutWordsSaysWhy() async throws {
        let cases: [(FakeView.How, String)] = [(.empty, "no words for"), (.fails(-1004), "the load failed, NSURLErrorDomain -1004"), (.status(404), "the answer was 404 text/html"), (.ends, "its process ended")]
        for (how, why) in cases {
            let s = Stage([how]), got = try await s.reader.read(url, most: 10_000)
            #expect(got.page == nil && got.why.hasPrefix(why) && got.why.contains(". Seen: "), "\(got.why)")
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
        let start = ContinuousClock.now
        #expect(try await s.reader.read(url, most: 10_000).page != nil)
        #expect(s.doings.all.suffix(7) == ["wipe 2", "close 2", "new 3", "show 3", "load 3", "hide 3", "blank 3"], "\(s.doings.all)")
        #expect(ContinuousClock.now - start < .seconds(3))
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
        let s = Stage([.words, .words]), start = ContinuousClock.now
        defer { s.stuck.free() }
        s.stuckLook = true
        let error = await #expect(throws: Stall.self) { _ = try await s.reader.read(url, most: 10_000) }
        #expect(error?.errorDescription == DrawnPage.stalled.errorDescription && error.map { "\($0)" }?.contains("load") == true && ContinuousClock.now - start < .seconds(3))
        #expect(s.doings.all.last == "close 1")
        s.stuckLook = false
        #expect(try await s.reader.read(url, most: 10_000).page != nil && s.doings.all.contains("new 2"))
    }
    /// Each call answers in time, but a page that never stands still and a slow phone together would take longer than a chat should wait.
    @Test func noReadOutlastsItsCap() async throws {
        var pace = Stage.fast
        pace.limit = .seconds(30); pace.cap = .milliseconds(500)
        let s = Stage([.growing], pace: pace), start = ContinuousClock.now
        let error = await #expect(throws: Stall.self) { _ = try await s.reader.read(url, most: 10_000) }
        #expect(error.map { "\($0)" }?.contains("over the cap") == true && ContinuousClock.now - start < .seconds(3))
        try await until { s.doings.all.last == "close 1" }
    }
}

/// What the views of one test did, in order, such as `load 1`.
@Observable @MainActor final class Doings { var all: [String] = [] }

/// A reader whose views stand in for WebKit, made as `hows` says.
@MainActor final class Stage {
    let doings = Doings(), stuck = Stuck()
    var views: [FakeView] = [], stuckLook = false
    private(set) var reader: DrawnPage!
    /// Short enough that a test takes a second at most.
    static let fast = DrawnPage.Pace(limit: .seconds(3), step: .milliseconds(10), settled: .milliseconds(50), unsure: .milliseconds(200), answers: 0.3, cap: .seconds(5))
    init(_ hows: [FakeView.How], pace: DrawnPage.Pace = Stage.fast) {
        reader = DrawnPage(pace: pace) { [unowned self] _, _ in
            let v = FakeView(self.views.count + 1, hows[self.views.count], self)
            self.views.append(v)
            self.doings.all.append("new \(v.n)")
            return v
        }
    }
}

/// A view that answers at once, as WebKit would, or as `how` says.
@MainActor final class FakeView: PageView {
    enum How { case words, empty, growing, silent, status(Int), fails(Int), ends }
    weak var page: DrawnView?
    var url: URL?
    let n: Int
    var how: How, staysOnPage = false, stuckWipe = false
    /// Weak: a reading can still call the view after its test has ended and its stage is gone.
    private weak var stage: Stage?
    private var count = 0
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
        var status = 200
        if case .status(let s) = how { status = s }
        guard page.mayShow(main: true, type: "text/html", status: status, showable: true) else { return true }
        url = to; page.committed(); page.finished()
        if case .empty = how { count = 0 } else { count = 400 }
        return true
    }
    func blank() {
        did("blank")
        guard !staysOnPage, let page, page.mayGo(to: URL(string: "about:blank"), main: true) else { return }
        url = URL(string: "about:blank"); count = 0
        page.committed(); page.finished()
    }
    func letters() async -> (count: Int, ready: Bool) {
        if let stage, stage.stuckLook { await stage.stuck.here() }
        if case .growing = how { count += 1 }
        return (count, true)
    }
    func markup(_ most: Int) async -> String? { url?.scheme == "https" ? Self.html : nil }
    func emptyStore() async { did("wipe"); if stuckWipe, let stage { await stage.stuck.here() } }
    func clearName() async -> Bool { did("name"); return true }
    func show() -> Bool { did("show"); return true }
    func hide() { did("hide") }
    func close() { did("close") }
}
