import UIKit
import WebKit

/// Reads a page whose words are put there by its scripts. A web view that nobody sees loads it without cookies or sign-ins, the words are
/// read when they stop changing, and the view goes to a blank page. Nothing in it is ever clicked. See docs/architecture/browser-lane.md.
final class DrawnPage: NSObject {
    /// No event says that scripts are done with a page, so its words are looked at each `step`, and it is read once they have stood still
    /// for `settled`, or for `unsure` while it is short or loading.
    private static let limit = Duration.seconds(20), step = Duration.milliseconds(250), settled = Duration.seconds(1.5), unsure = Duration.seconds(5)
    /// Seconds that one call into WebKit may take. Its pages run in a process of its own, which a busy phone or a script that never lets go
    /// can hold: on a busy GitHub Mac a look stalled for minutes. A phone answers within a fraction of a second.
    private static let answers = 10.0
    nonisolated static let stalled = ToolFault("The page did not answer in time. Try again later, or read another page.")
    /// With this many letters a page is more than its frame or a word that it is loading.
    private static let enough = 200
    private static let schemes: Set = ["http", "https"]
    /// What only looks or sounds. The words do not need it.
    private static let quiet = """
    [{"trigger":{"url-filter":".*","resource-type":["image","media","font"]},"action":{"type":"block"}}]
    """
    /// iOS would ask the person about the position for a page that they do not see.
    private static let still = "Object.defineProperty(Navigator.prototype, 'geolocation', { get: () => undefined });"
    /// Compiled once for each run of the app. Compiling writes a file each time, which a busy phone holds up.
    private static var rules: WKContentRuleList?
    /// Views that wait for the next page. A new store in memory and a new view for each page started a process of WebKit and ended that of
    /// the page before, and on a busy GitHub Mac the next page then got no process for 10 seconds, or one that did not answer for minutes.
    /// A view is used again with its store wiped. Two reads at once get a view each.
    private static var free: [DrawnPage] = [], kept = 2
    private static var watched = false

    private let web: WKWebView
    private var trail: Trail
    private var gone = false, moves = 0, leaving = false, blank = false

    /// Nil when the page shows no words in time, and `stalled` when WebKit stops answering. iOS stops the pages of an app that is not in
    /// front, so none is tried there.
    static func read(_ url: URL, most: Int) async throws -> Web.Page? {
        guard UIApplication.shared.applicationState != .background else { return nil }
        let trail = Trail(), p = try await reader(trail)
        var done = false
        defer { p.leave(done) }
        let page = try await p.words(url, most)
        done = true
        return page
    }

    private init(_ rules: WKContentRuleList?, _ trail: Trail) {
        self.trail = trail
        let c = WKWebViewConfiguration()
        c.websiteDataStore = .nonPersistent()
        c.mediaTypesRequiringUserActionForPlayback = .all
        c.preferences.javaScriptCanOpenWindowsAutomatically = false
        c.userContentController.addUserScript(WKUserScript(source: Self.still, injectionTime: .atDocumentStart, forMainFrameOnly: false, in: .page))
        if let rules { c.userContentController.add(rules) }
        web = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: c)
        super.init()
        web.customUserAgent = Web.agent
        web.navigationDelegate = self; web.uiDelegate = self
        web.isUserInteractionEnabled = false; web.accessibilityElementsHidden = true
    }

    /// A free view whose store holds nothing any more, else a new one.
    private static func reader(_ trail: Trail) async throws -> DrawnPage {
        watch()
        while let p = free.popLast() {
            p.trail = trail
            if p.blank, !p.gone, (try? await p.wipe()) != nil { p.show(); trail.saw("wiped"); return p }
            p.close()
        }
        if rules == nil {
            rules = try await wait(trail) {
                (try? await WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "words-only", encodedContentRuleList: quiet)).map(Rules.init)
            }?.value
            trail.saw("rules")
        }
        let p = DrawnPage(rules, trail)
        p.show()
        trail.saw("view")
        return p
    }
    /// A view that waits costs memory, so none waits while the phone is short of it or the app is not in front.
    private static func watch() {
        guard !watched else { return }
        watched = true
        for name in [UIApplication.didReceiveMemoryWarningNotification, UIApplication.didEnterBackgroundNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { _ in MainActor.assumeIsolated { free.forEach { $0.close() }; free = [] } }
        }
    }
    /// Cookies, storage, caches and workers of the pages before, and the name of the window, which outlives a page. Only a view that
    /// shows the blank page is wiped, so no page can write again.
    private func wipe() async throws {
        let store = web.configuration.websiteDataStore
        try await Self.wait(trail) { await store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) }
        guard try await ask("window.name = ''; return window.name", in: .page) as? String == "" else { throw WentQuiet() }
    }
    /// WebKit draws nothing for a view without a window, and some pages wait for that. It lies behind everything that the app shows.
    private func show() { UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first?.insertSubview(web, at: 0) }
    /// After a read that ended well the view goes to the blank page and waits for the next. One that stalled or lost its page is ended.
    private func leave(_ done: Bool) {
        web.stopLoading()
        web.removeFromSuperview()
        guard done, !gone, Self.free.count < Self.kept else { return close() }
        moves = 0; blank = false; leaving = true
        web.load(URLRequest(url: URL(string: "about:blank")!))
        Self.free.append(self)
    }
    private func close() { web.stopLoading(); web.navigationDelegate = nil; web.uiDelegate = nil; web.removeFromSuperview() }

    private func words(_ url: URL, _ most: Int) async throws -> Web.Page? {
        leaving = false
        web.load(URLRequest(url: url, timeoutInterval: 20))
        trail.saw("load")
        let clock = ContinuousClock(), end = clock.now + Self.limit
        var last = -1, since = clock.now
        while !gone, clock.now < end {
            try await Task.sleep(for: Self.step)
            let now = try await look()
            if now.count != last { last = now.count; since = clock.now }
            if clock.now - since > (now.ready && now.count >= Self.enough ? Self.settled : Self.unsure) { break }
        }
        guard !gone, last > 0, let at = web.url, Self.schemes.contains(at.scheme?.lowercased() ?? ""),
              let html = try await ask("return document.documentElement.outerHTML.slice(0, most)", ["most": most + 1]) as? String else { return nil }
        trail.saw("read")
        return await Web.read(html: html, at: at, cut: html.utf16.count > most)
    }
    /// How many letters can be seen, and whether the page says that it is loaded.
    private func look() async throws -> (count: Int, ready: Bool) {
        let said = try await ask("return [document.body?.innerText.trim().length ?? 0, document.readyState === 'complete' ? 1 : 0]") as? [Int]
        trail.saw("look")
        return (said?.first ?? 0, said?.last == 1)
    }
    /// What a script says, or nil when it fails. Throws `stalled` when WebKit does not answer.
    private func ask(_ script: String, _ arguments: [String: Any] = [:], in world: WKContentWorld = .defaultClient) async throws -> Any? {
        let web = web
        nonisolated(unsafe) let arguments = arguments
        return try await Self.wait(trail) { Answer(try? await web.callAsyncJavaScript(script, arguments: arguments, contentWorld: world)) }.value
    }
    /// One call into WebKit. A stall is told as `stalled`, and names the step of the page after which WebKit went quiet.
    private static func wait<T: Sendable>(_ trail: Trail, _ work: @escaping () async throws -> T) async throws -> T {
        do { return try await Patience.wait(quiet: answers, stalled: WentQuiet()) { _ in try await work() } } catch is WentQuiet { throw Stall(trail: trail.told) }
    }
}

extension DrawnPage: WKNavigationDelegate, WKUIDelegate {
    /// It may move on by itself a few times, as after a check of the language, but only on the web.
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        trail.saw("asked to go")
        guard let to = a.targetFrame else { return .cancel }
        let scheme = a.request.url?.scheme?.lowercased() ?? ""
        if leaving { return to.isMainFrame && a.request.url?.absoluteString == "about:blank" ? .allow : .cancel }
        guard to.isMainFrame else { return Self.schemes.contains(scheme) || scheme == "about" ? .allow : .cancel }
        moves += 1
        return Self.schemes.contains(scheme) && moves <= 6 ? .allow : .cancel
    }
    func webView(_ w: WKWebView, decidePolicyFor r: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        trail.saw("response")
        guard r.isForMainFrame else { return r.canShowMIMEType ? .allow : .cancel }
        let fits = r.response.mimeType?.contains("html") == true && (200..<300).contains((r.response as? HTTPURLResponse)?.statusCode ?? 0)
        if !fits { gone = true }
        return fits ? .allow : .cancel
    }
    func webView(_ w: WKWebView, respondTo c: URLAuthenticationChallenge) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        c.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust ? (.performDefaultHandling, nil) : (.rejectProtectionSpace, nil)
    }
    func webView(_ w: WKWebView, didStartProvisionalNavigation: WKNavigation!) { trail.saw("started") }
    func webView(_ w: WKWebView, didCommit: WKNavigation!) { trail.saw("committed") }
    func webView(_ w: WKWebView, didFinish: WKNavigation!) {
        trail.saw("finished")
        if leaving, w.url?.absoluteString == "about:blank" { blank = true }
    }
    func webView(_ w: WKWebView, didFailProvisionalNavigation: WKNavigation!, withError e: Error) { trail.saw("failed"); if web.url == nil { gone = true } }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) { trail.saw("process ended"); gone = true }
    func webView(_ w: WKWebView, requestMediaCapturePermissionFor: WKSecurityOrigin, initiatedByFrame: WKFrameInfo, type: WKMediaCaptureType, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) { decisionHandler(.deny) }
    func webView(_ w: WKWebView, requestDeviceOrientationAndMotionPermissionFor: WKSecurityOrigin, initiatedByFrame: WKFrameInfo, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) { decisionHandler(.deny) }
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
}

/// A stall, told as `DrawnPage.stalled`. Its description names the last steps of WebKit, for a test that fails.
nonisolated struct Stall: Told, CustomStringConvertible {
    let trail: String
    var errorDescription: String? { DrawnPage.stalled.errorDescription }
    var description: String { "WebKit went quiet. Seen: \(trail)" }
}

private nonisolated struct WentQuiet: Error {}

/// What WebKit gives, which it does not mark as safe to pass on, and which nobody changes.
private nonisolated struct Answer: @unchecked Sendable {
    let value: Any?
    init(_ value: Any?) { self.value = value }
}
private nonisolated struct Rules: @unchecked Sendable {
    let value: WKContentRuleList
    init(_ value: WKContentRuleList) { self.value = value }
}
