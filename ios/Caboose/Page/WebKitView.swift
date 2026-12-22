import UIKit
import WebKit

/// The view of `DrawnPage`: a web view of WebKit with a store in memory, that loads no pictures, sound or fonts, opens no window and
/// asks the person nothing.
final class WebKitView: NSObject, PageView {
    /// What only looks or sounds. The words do not need it.
    private static let blocked = """
    [{"trigger":{"url-filter":".*","resource-type":["image","media","font"]},"action":{"type":"block"}}]
    """
    /// iOS would ask the person about the position for a page that they do not see.
    private static let still = "Object.defineProperty(Navigator.prototype, 'geolocation', { get: () => undefined });"
    /// Compiled once for each run of the app. Compiling writes a file each time, which a busy phone holds up.
    private static var rules: WKContentRuleList?

    weak var page: DrawnView?
    private let web: WKWebView

    /// A new view. The first compiles the rules, which may take `quiet` seconds.
    static func make(_ trail: Trail, quiet: Double) async throws -> any PageView {
        if rules == nil {
            rules = try await trail.bounded(quiet) {
                (try? await WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "words-only", encodedContentRuleList: blocked)).map(Rules.init)
            }?.value
            trail.saw("rules")
        }
        return WebKitView(rules)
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
    }

    var url: URL? { web.url }
    func load(_ url: URL) -> Bool { web.load(URLRequest(url: url, timeoutInterval: 20)) != nil }
    func blank() { web.load(URLRequest(url: URL(string: "about:blank")!)) }
    func letters() async -> (count: Int, ready: Bool)? {
        guard let said = await ask("return [document.body?.innerText.trim().length ?? 0, document.readyState === 'complete' ? 1 : 0]") as? [Int] else { return nil }
        return (said.first ?? 0, said.last == 1)
    }
    func markup(_ most: Int) async -> String? { await ask("return document.documentElement.outerHTML.slice(0, most)", ["most": most + 1]) as? String }
    func emptyStore() async { await web.configuration.websiteDataStore.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) }
    func clearName() async -> Bool { await ask("window.name = ''; return window.name", in: .page) as? String == "" }
    /// The key window, where it lies behind everything that the app shows.
    func show() -> Bool {
        let window = UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first
        window?.insertSubview(web, at: 0)
        return window != nil
    }
    func hide() { web.stopLoading(); web.removeFromSuperview() }
    func close() { web.stopLoading(); web.navigationDelegate = nil; web.uiDelegate = nil; web.removeFromSuperview() }

    /// What a script says, or nil when it fails.
    private func ask(_ script: String, _ arguments: [String: Any] = [:], in world: WKContentWorld = .defaultClient) async -> Any? {
        do { return try await web.callAsyncJavaScript(script, arguments: arguments, contentWorld: world) } catch {
            let e = error as NSError
            page?.trail.saw("no answer, \(e.domain) \(e.code)")
            return nil
        }
    }
}

extension WebKitView: WKNavigationDelegate, WKUIDelegate {
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        page?.mayGo(to: a.request.url, main: a.targetFrame?.isMainFrame) == true ? .allow : .cancel
    }
    func webView(_ w: WKWebView, decidePolicyFor r: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        let status = (r.response as? HTTPURLResponse)?.statusCode ?? 0
        return page?.mayShow(main: r.isForMainFrame, type: r.response.mimeType, status: status, showable: r.canShowMIMEType) == true ? .allow : .cancel
    }
    func webView(_ w: WKWebView, respondTo c: URLAuthenticationChallenge) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        c.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust ? (.performDefaultHandling, nil) : (.rejectProtectionSpace, nil)
    }
    func webView(_ w: WKWebView, didStartProvisionalNavigation: WKNavigation!) { page?.started() }
    func webView(_ w: WKWebView, didCommit: WKNavigation!) { page?.committed() }
    func webView(_ w: WKWebView, didFinish: WKNavigation!) { page?.finished() }
    func webView(_ w: WKWebView, didFailProvisionalNavigation: WKNavigation!, withError e: Error) { failed(e) }
    func webView(_ w: WKWebView, didFail: WKNavigation!, withError e: Error) { failed(e) }
    private func failed(_ e: Error) { let e = e as NSError; page?.failed(e.domain, e.code) }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) { page?.ended() }
    func webView(_ w: WKWebView, requestMediaCapturePermissionFor: WKSecurityOrigin, initiatedByFrame: WKFrameInfo, type: WKMediaCaptureType, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) { decisionHandler(.deny) }
    func webView(_ w: WKWebView, requestDeviceOrientationAndMotionPermissionFor: WKSecurityOrigin, initiatedByFrame: WKFrameInfo, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) { decisionHandler(.deny) }
}

private nonisolated struct Rules: @unchecked Sendable {
    let value: WKContentRuleList
    init(_ value: WKContentRuleList) { self.value = value }
}
