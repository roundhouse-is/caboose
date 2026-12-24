import UIKit

/// Reads a page whose words are put there by its scripts. A view that nobody sees loads it without cookies or sign-ins, the words are
/// read when they stop changing, and the view goes to a blank page. Nothing in it is ever clicked. See docs/architecture/browser-lane.md.
/// `WebKitView` is the view of the app. A test gives views of its own, to try the reasons, the retry, the wipe and the bounds.
final class DrawnPage {
    static let shared = DrawnPage()
    nonisolated static let stalled = ToolFault("The page did not answer in time. Try again later, or read another page.")

    struct Pace: Sendable {
        /// No event says that scripts are done with a page, so its words are looked at each `step`, and it is read once they have stood
        /// still for `settled`, or for `unsure` while it is short or loading. After `limit` it is read as it is.
        var limit = Duration.seconds(20), step = Duration.milliseconds(250), settled = Duration.seconds(1.5), unsure = Duration.seconds(5)
        /// Seconds that one call into WebKit may take. Its pages run in a process of its own, which a busy phone or a script that never
        /// lets go can hold: on a busy GitHub Mac a look stalled for minutes. A phone answers within a fraction of a second.
        var answers = 10.0
        /// The whole read, whatever it waits for: twice the `limit` of the page, which leaves the rules, the wipe, the markup and a second
        /// view room on a slow phone. Bounds of each call add up, and a chat should not wait longer for one page when it can read another.
        var cap = Duration.seconds(40)
    }
    /// The time that `limit`, `step`, `settled` and `unsure` are measured in. A test moves one by hand. A call that hangs is bounded in real time.
    struct Time {
        var now: @MainActor () -> ContinuousClock.Instant = { .now }
        var sleep: @MainActor (Duration) async throws -> Void = { try await Task.sleep(for: $0) }
    }

    let pace: Pace
    private let time: Time
    private let inBackground: @MainActor () -> Bool
    private let make: @MainActor (Trail, Double) async throws -> any PageView
    /// Views that wait for the next page. A new store in memory and a new view for each page started a process of WebKit and ended that of
    /// the page before, and on a busy GitHub Mac the next page then got no process for 10 seconds, or one that did not answer for minutes.
    /// A view is used again with its store wiped. Two reads at once get a view each.
    private var free: [DrawnView] = []
    private let kept = 2
    private var watched = false

    init(pace: Pace = Pace(), time: Time = Time(), inBackground: @escaping @MainActor () -> Bool = { UIApplication.shared.applicationState == .background }, make: @escaping @MainActor (Trail, Double) async throws -> any PageView = WebKitView.make) {
        self.pace = pace
        self.time = time
        self.inBackground = inBackground
        self.make = make
    }

    /// The page, or why there is none: no words in time, or a load that failed. Throws `stalled` when WebKit stops answering or the read
    /// passes its cap. The cap is kept off the main thread, so a read ends in time also when WebKit holds that.
    @concurrent func read(_ url: URL, most: Int) async throws -> BrowserOutcome {
        let trail = Trail()
        let got = await first(within: pace.cap) { () async -> Result<BrowserOutcome, Error> in
            do { return .success(try await self.reading(url, most, trail)) } catch { return .failure(error) }
        }
        guard let got else {
            try Task.checkCancellation()
            trail.saw("over the cap")
            throw Stall(trail: trail.told)
        }
        return try got.get()
    }

    /// iOS stops the pages of an app that is not in front, so none is tried there.
    private func reading(_ url: URL, _ most: Int, _ trail: Trail) async throws -> BrowserOutcome {
        guard !inBackground() else { return .didNotRun(why: "the app is in the background") }
        var p = try await view(trail, fresh: false), page = try await attempt(p, url, most)
        // A view that is used again and never showed the page is no answer about the page. A new view is, as before views were kept.
        if page == nil, p.reused, !p.shown {
            trail.saw("\(p.why ?? "no words") in a kept view, again in a new one")
            leave(p, false)
            p = try await view(trail, fresh: true)
            page = try await attempt(p, url, most)
        }
        let why = page == nil ? "\(p.why ?? "no words"). Seen: \(trail.told)" : ""
        let nothing = p.end == .nothing
        leave(p, page != nil)
        if let page { return .words(page) }
        if inBackground() { return .didNotRun(why: "the app is in the background") }
        return nothing ? .nothing(why: why) : .didNotRun(why: why)
    }
    /// The words, and a view that is ended when WebKit stalls or the read is stopped.
    private func attempt(_ p: DrawnView, _ url: URL, _ most: Int) async throws -> Web.Page? {
        do { return try await p.words(url, most) } catch { leave(p, false); throw error }
    }

    /// A free view whose store holds nothing any more, else a new one. A wipe that fails or stalls ends its view.
    private func view(_ trail: Trail, fresh: Bool) async throws -> DrawnView {
        watch()
        while !fresh, let p = free.popLast() {
            p.trail = trail
            guard p.blank, !p.gone else { p.close(); continue }
            do {
                try await p.wipe()
                p.show(); p.reused = true; trail.saw("wiped")
                return p
            } catch {
                p.close()
                try Task.checkCancellation()
            }
        }
        let p = DrawnView(try await make(trail, pace.answers), trail, pace, time, inBackground)
        p.show()
        trail.saw("view")
        return p
    }
    /// After a read that ended well the view goes to the blank page and waits for the next. One that stalled or lost its page is ended.
    private func leave(_ p: DrawnView, _ done: Bool) {
        p.view.hide()
        guard done, !p.gone, free.count < kept else { return p.close() }
        p.park()
        free.append(p)
    }
    /// A view that waits costs memory, so none waits while the phone is short of it or the app is not in front.
    private func watch() {
        guard !watched else { return }
        watched = true
        for name in [UIApplication.didReceiveMemoryWarningNotification, UIApplication.didEnterBackgroundNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.free.forEach { $0.close() }; self?.free = [] }
            }
        }
    }
}

/// What a read needs of a view of a page. Its events go to `page`.
protocol PageView: AnyObject {
    var page: DrawnView? { get set }
    var url: URL? { get }
    /// False when the load did not start.
    func load(_ url: URL) -> Bool
    /// Goes to the blank page.
    func blank()
    /// How many letters can be seen, and whether the page says that it is loaded. None when the script failed.
    func letters() async -> (count: Int, ready: Bool)?
    /// The markup, `most` letters and one more, or nil.
    func markup(_ most: Int) async -> String?
    /// Cookies, storage, caches and workers of the pages before.
    func emptyStore() async
    /// The name of the window, which outlives a page. False when it is not empty after.
    func clearName() async -> Bool
    /// Into a window, behind all that the app shows. False when there is none.
    func show() -> Bool
    func hide()
    func close()
}

/// One view and what it saw of its page. The first reason why it gives no words counts.
final class DrawnView {
    private static let schemes: Set = ["http", "https"]
    /// With this many letters a page is more than its frame or a word that it is loading.
    private static let enough = 200
    /// The only two ways a read says nothing: the page loaded and stood empty for the longer wait, or the load ended with a definite answer.
    /// Every other end stays did not run.
    enum End { case didNotRun, nothing }

    let view: any PageView
    var trail: Trail
    private let pace: DrawnPage.Pace, time: DrawnPage.Time
    private let inBackground: @MainActor () -> Bool
    private(set) var blank = false, shown = false
    var reused = false
    private var moves = 0, leaving = false, movedOn = false
    private var loadedAt: ContinuousClock.Instant?
    private(set) var why: String?
    private(set) var end: End = .didNotRun
    var gone: Bool { why != nil }

    init(_ view: any PageView, _ trail: Trail, _ pace: DrawnPage.Pace, _ time: DrawnPage.Time, _ inBackground: @escaping @MainActor () -> Bool) {
        self.view = view; self.trail = trail; self.pace = pace; self.time = time; self.inBackground = inBackground
        view.page = self
    }

    /// WebKit draws nothing for a view without a window, and some pages wait for that.
    func show() {
        let shown = view.show()
        trail.saw("\(shown ? "in window" : "no window"), app \(["active", "inactive", "background"][UIApplication.shared.applicationState.rawValue])")
    }
    func park() {
        moves = 0; blank = false; leaving = true; why = nil; end = .didNotRun; loadedAt = nil; movedOn = false
        view.blank()
    }
    func close() { view.close() }
    /// Only a view that shows the blank page is wiped, so no page can write again.
    func wipe() async throws {
        try await trail.bounded(pace.answers) { await self.view.emptyStore() }
        guard try await trail.bounded(pace.answers, { await self.view.clearName() }) else { throw Stall(trail: trail.told) }
    }

    func words(_ url: URL, _ most: Int) async throws -> Web.Page? {
        leaving = false; shown = false; loadedAt = nil; movedOn = false; end = .didNotRun
        guard view.load(url) else { why = "WebKit did not start the load"; return nil }
        trail.saw("load")
        let limit = time.now() + pace.limit
        var last = -1, since = time.now(), ready = false, failedLook = false
        while !gone, time.now() < limit {
            try await time.sleep(pace.step)
            let now = try await trail.bounded(pace.answers) { await self.view.letters() }
            trail.saw("look")
            if inBackground() { why = "the app is in the background"; return nil }
            guard let now else { if loadedAt != nil { failedLook = true }; continue }
            if !shown {
                last = -1; ready = false; since = time.now()
                continue
            }
            if now.count != last || now.ready != ready { last = now.count; since = time.now() }
            ready = now.ready
            if now.ready {
                if now.count >= Self.enough {
                    if time.now() - since > pace.settled { break }
                } else if now.count > 0 {
                    if time.now() - since > pace.unsure { break }
                } else if let loadedAt, time.now() - max(since, loadedAt) > pace.unsure {
                    break
                }
            } else if now.count >= Self.enough, time.now() - since > pace.unsure {
                break
            }
        }
        if gone { return nil }
        if !shown { why = "the page did not come in time"; return nil }
        guard let at = view.url, Self.schemes.contains(at.scheme?.lowercased() ?? "") else { why = "it ended at \(view.url?.scheme ?? "no address")"; return nil }
        let looked = time.now()
        guard let html = try await trail.bounded(pace.answers, { await self.view.markup(most) }) else { why = "its markup could not be read"; return nil }
        trail.saw("read")
        let page = await Web.read(html: html, at: at, cut: html.utf16.count > most)
        if inBackground() { why = "the app is in the background"; return nil }
        if last > 0 || page.signIn || page.form { return page }
        // Nothing is said only when this page itself loaded and stood without words, sign-in or form for the full longer wait,
        // with every look of that wait answered. Every other end stays did not run.
        if let loadedAt, !movedOn, !failedLook, looked - max(since, loadedAt) > pace.unsure {
            why = "no words for \(pace.unsure)"
            end = .nothing
        } else if failedLook {
            why = "its letters could not be read"
        } else if movedOn {
            why = "the page moved on"
        } else if loadedAt == nil {
            why = "the page did not finish loading"
        } else {
            why = "no words in \(pace.limit)"
        }
        return nil
    }

    // What WebKit tells and asks of the page.

    /// It may move on by itself a few times, as after a check of the language, but only on the web. `main` is nil for a new window.
    func mayGo(to url: URL?, main: Bool?) -> Bool {
        trail.saw("asked to go")
        guard let main else { return false }
        let scheme = url?.scheme?.lowercased() ?? ""
        if leaving { return main && url?.absoluteString == "about:blank" }
        guard main else { return Self.schemes.contains(scheme) || scheme == "about" }
        if shown { movedOn = true }
        moves += 1
        return Self.schemes.contains(scheme) && moves <= 6
    }
    func mayShow(main: Bool, type: String?, status: Int, showable: Bool) -> Bool {
        trail.saw("response")
        guard main else { return showable }
        let fits = type?.contains("html") == true && (200..<300).contains(status)
        if !fits, why == nil {
            why = "the answer was \(status) \(type ?? "")"
            if !shown { end = .nothing }
        }
        return fits
    }
    func started() { trail.saw("started"); if shown { movedOn = true } }
    func committed() {
        trail.saw("committed")
        guard !leaving else { return }
        if shown { movedOn = true }
        shown = true; loadedAt = nil
    }
    func finished() {
        trail.saw("finished")
        if leaving, view.url?.absoluteString == "about:blank" { blank = true }
        if !leaving { loadedAt = time.now() }
    }
    /// A page that moves on cancels the load before it. That is no failure as long as the next one comes.
    func failed(_ domain: String, _ code: Int) {
        trail.saw("failed, \(domain) \(code)")
        guard !leaving, code != NSURLErrorCancelled, why == nil, view.url == nil || view.url?.absoluteString == "about:blank" else { return }
        why = "the load failed, \(domain) \(code)"
        if !shown, domain == NSURLErrorDomain, [NSURLErrorCannotFindHost, NSURLErrorCannotConnectToHost].contains(code) { end = .nothing }
    }
    func ended() { trail.saw("process ended"); if why == nil { why = "its process ended" } }
}

/// The steps of WebKit for one page, with the seconds since the read began. A step that comes many times in a row is counted once.
nonisolated final class Trail: @unchecked Sendable {
    private let lock = NSLock(), start = ContinuousClock.now
    private var steps: [(name: String, at: Duration, times: Int)] = []
    func saw(_ name: String) {
        let at = ContinuousClock.now - start
        lock.withLock {
            if steps.last?.name == name { steps[steps.count - 1].at = at; steps[steps.count - 1].times += 1 } else { steps.append((name, at, 1)) }
        }
    }
    /// Such as `rules 0.0 s, load 0.1 s, look 4.9 s (18 times), quiet at 15.0 s`.
    var told: String {
        let now = Self.seconds(ContinuousClock.now - start)
        return lock.withLock { steps.map { "\($0.name) \(Self.seconds($0.at)) s" + ($0.times > 1 ? " (\($0.times) times)" : "") } }.joined(separator: ", ") + ", quiet at \(now) s"
    }
    private static func seconds(_ d: Duration) -> String { String(format: "%.1f", Double(d.components.seconds) + Double(d.components.attoseconds) / 1e18) }

    /// One call into WebKit, which may take `quiet` seconds. A stall is told as `DrawnPage.stalled`, and names the step of the page after
    /// which WebKit went quiet.
    @MainActor func bounded<T: Sendable>(_ quiet: Double, _ work: @escaping () async throws -> T) async throws -> T {
        do { return try await Patience.wait(quiet: quiet, stalled: WentQuiet()) { _ in try await work() } } catch is WentQuiet { throw Stall(trail: told) }
    }
}

/// A stall, told as `DrawnPage.stalled`. Its description names the last steps of WebKit, for a test that fails.
nonisolated struct Stall: Told, CustomStringConvertible {
    let trail: String
    var errorDescription: String? { DrawnPage.stalled.errorDescription }
    var description: String { "WebKit went quiet. Seen: \(trail)" }
}

private nonisolated struct WentQuiet: Error {}
