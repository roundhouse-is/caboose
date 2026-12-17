import UIKit
import WebKit

/// Reads a page whose words are put there by its scripts. A web view that nobody sees loads it without cookies or sign-ins, the words are
/// read when they stop changing, and the page is thrown away. Nothing in it is ever clicked. See docs/architecture/browser-lane.md.
final class DrawnPage: NSObject {
    /// No event says that scripts are done with a page, so its words are looked at each `step`, and it is read once they have stood still
    /// for `settled`, or for `unsure` while it is short or loading.
    private static let limit = Duration.seconds(20), step = Duration.milliseconds(250), settled = Duration.seconds(1.5), unsure = Duration.seconds(5)
    /// Seconds that one call into WebKit may take. Its pages run in a process of its own, which a busy phone or a script that never lets go
    /// can hold: on a busy GitHub Mac a look stalled for minutes. A phone answers within a fraction of a second.
    private static let answers = 10.0
    static let stalled = ToolFault("The page did not answer in time. Try again later, or read another page.")
    /// With this many letters a page is more than its frame or a word that it is loading.
    private static let enough = 200
    private static let schemes: Set = ["http", "https"]
    /// What only looks or sounds. The words do not need it.
    private static let quiet = """
    [{"trigger":{"url-filter":".*","resource-type":["image","media","font"]},"action":{"type":"block"}}]
    """
    /// iOS would ask the person about the position for a page that they do not see.
    private static let still = "Object.defineProperty(Navigator.prototype, 'geolocation', { get: () => undefined });"

    private let web: WKWebView
    private var gone = false, moves = 0

    /// Nil when the page shows no words in time, and `stalled` when WebKit stops answering. iOS stops the pages of an app that is not in
    /// front, so none is tried there.
    static func read(_ url: URL, most: Int) async throws -> Web.Page? {
        guard UIApplication.shared.applicationState != .background else { return nil }
        let p = DrawnPage(try await rules())
        defer { p.close() }
        return try await p.words(url, most)
    }

    private init(_ rules: WKContentRuleList?) {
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
        // WebKit draws nothing for a view without a window, and some pages wait for that. It lies behind everything that the app shows.
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first?.insertSubview(web, at: 0)
    }
    /// WebKit keeps them by their name, so this is quick after the first time.
    private static func rules() async throws -> WKContentRuleList? {
        try await Patience.wait(quiet: answers, stalled: stalled) { _ in
            (try? await WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "words-only", encodedContentRuleList: quiet)).map(Rules.init)
        }?.value
    }
    private func close() { web.stopLoading(); web.navigationDelegate = nil; web.uiDelegate = nil; web.removeFromSuperview() }

    private func words(_ url: URL, _ most: Int) async throws -> Web.Page? {
        web.load(URLRequest(url: url, timeoutInterval: 20))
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
        return await Web.read(html: html, at: at, cut: html.utf16.count > most)
    }
    /// How many letters can be seen, and whether the page says that it is loaded.
    private func look() async throws -> (count: Int, ready: Bool) {
        let said = try await ask("return [document.body?.innerText.trim().length ?? 0, document.readyState === 'complete' ? 1 : 0]") as? [Int]
        return (said?.first ?? 0, said?.last == 1)
    }
    /// What a script says, or nil when it fails. Throws `stalled` when WebKit does not answer.
    private func ask(_ script: String, _ arguments: [String: Any] = [:]) async throws -> Any? {
        let web = web
        nonisolated(unsafe) let arguments = arguments
        return try await Patience.wait(quiet: Self.answers, stalled: Self.stalled) { _ in
            Answer(try? await web.callAsyncJavaScript(script, arguments: arguments, contentWorld: .defaultClient))
        }.value
    }
}

extension DrawnPage: WKNavigationDelegate, WKUIDelegate {
    /// It may move on by itself a few times, as after a check of the language, but only on the web.
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard let to = a.targetFrame else { return .cancel }
        let scheme = a.request.url?.scheme?.lowercased() ?? ""
        guard to.isMainFrame else { return Self.schemes.contains(scheme) || scheme == "about" ? .allow : .cancel }
        moves += 1
        return Self.schemes.contains(scheme) && moves <= 6 ? .allow : .cancel
    }
    func webView(_ w: WKWebView, decidePolicyFor r: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        guard r.isForMainFrame else { return r.canShowMIMEType ? .allow : .cancel }
        let fits = r.response.mimeType?.contains("html") == true && (200..<300).contains((r.response as? HTTPURLResponse)?.statusCode ?? 0)
        if !fits { gone = true }
        return fits ? .allow : .cancel
    }
    func webView(_ w: WKWebView, respondTo c: URLAuthenticationChallenge) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        c.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust ? (.performDefaultHandling, nil) : (.rejectProtectionSpace, nil)
    }
    func webView(_ w: WKWebView, didFailProvisionalNavigation: WKNavigation!, withError e: Error) { if web.url == nil { gone = true } }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) { gone = true }
    func webView(_ w: WKWebView, requestMediaCapturePermissionFor: WKSecurityOrigin, initiatedByFrame: WKFrameInfo, type: WKMediaCaptureType, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) { decisionHandler(.deny) }
    func webView(_ w: WKWebView, requestDeviceOrientationAndMotionPermissionFor: WKSecurityOrigin, initiatedByFrame: WKFrameInfo, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) { decisionHandler(.deny) }
}

/// What WebKit gives, which it does not mark as safe to pass on, and which nobody changes.
private nonisolated struct Answer: @unchecked Sendable {
    let value: Any?
    init(_ value: Any?) { self.value = value }
}
private nonisolated struct Rules: @unchecked Sendable {
    let value: WKContentRuleList
    init(_ value: WKContentRuleList) { self.value = value }
}
