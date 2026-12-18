import Foundation
import SwiftUI
import UIKit
import WebKit

/// One page in the agent's browser. The view is a WKWebView with its own persistent store, so the agent keeps the sign-ins the person makes
/// in the panel. It is shown in the panel and works while the panel is closed.
final class BrowserPage: NSObject {
    let web: WKWebView
    let dataStore: WKWebsiteDataStore
    weak var task: BrowserTask?
    private var waiting: CheckedContinuation<Bool, Never>?
    private var navigation: WKNavigation?
    private var timer: Task<Void, Never>?
    private(set) var lastLoadError: String?

    init(dataStore: WKWebsiteDataStore = BrowserJar.store) {
        self.dataStore = dataStore
        BrowserJar.prepare()
        let c = WKWebViewConfiguration()
        c.websiteDataStore = dataStore
        c.mediaTypesRequiringUserActionForPlayback = .all
        c.preferences.javaScriptCanOpenWindowsAutomatically = false
        let still = "Object.defineProperty(Navigator.prototype, 'geolocation', { get: () => undefined });"
        c.userContentController.addUserScript(WKUserScript(source: still, injectionTime: .atDocumentStart, forMainFrameOnly: false, in: .page))
        web = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: c)
        super.init()
        web.customUserAgent = Web.agent
        web.navigationDelegate = self
        web.uiDelegate = self
        web.allowsLinkPreview = false
    }

    /// WebKit draws and runs pages best in a window. The page sits behind what the app shows until the panel brings it forward.
    func ensureInWindow() {
        guard web.window == nil, let window = UIApplication.shared.connectedScenes.compactMap({ ($0 as? UIWindowScene)?.keyWindow }).first else { return }
        window.insertSubview(web, at: 0)
    }

    /// Loads [url] and comes back when the page finished, failed or 20 seconds passed.
    func load(_ url: URL, timeout: Duration = .seconds(20)) async -> Bool {
        ensureInWindow()
        finish(false, reason: "superseded")
        lastLoadError = nil
        return await withCheckedContinuation { (c: CheckedContinuation<Bool, Never>) in
            waiting = c
            timer?.cancel()
            timer = Task { @MainActor [weak self] in
                try? await Task.sleep(for: timeout)
                guard !Task.isCancelled else { return }
                self?.finish(false, reason: "timeout")
            }
            if let nav = web.load(URLRequest(url: url, timeoutInterval: 20)) {
                navigation = nav
            } else {
                finish(false, reason: "load-nil")
            }
        }
    }

    func stop() {
        web.stopLoading()
        finish(false, reason: "stopped")
    }

    /// Leaves nothing behind for a private task.
    func discard() {
        web.stopLoading()
        finish(false, reason: "discarded")
        web.navigationDelegate = nil
        web.uiDelegate = nil
        web.removeFromSuperview()
        let dataStore = dataStore
        Task { await dataStore.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) }
    }

    var isPersistent: Bool { dataStore.isPersistent }

    /// The cookie hosts held by this page's store, for tests that check a private task writes nothing.
    func cookieNames() async -> [String] {
        let records = (try? await dataStore.dataRecords(ofTypes: [WKWebsiteDataTypeCookies])) ?? []
        return records.map(\.displayName).filter { !$0.isEmpty }.sorted()
    }

    private func finish(_ ok: Bool, reason: String? = nil) {
        timer?.cancel(); timer = nil
        navigation = nil
        if !ok, let reason { lastLoadError = reason }
        let c = waiting; waiting = nil
        c?.resume(returning: ok)
    }

    /// Runs a script of `PageJs` and returns what it says as a string. WebKit callbacks all arrive on the main actor.
    func js(_ code: String) async -> String {
        ensureInWindow()
        do {
            let value = try await web.callAsyncJavaScript("return " + code, arguments: [:], contentWorld: .defaultClient)
            return value as? String ?? "null"
        } catch { return "null" }
    }

    func snapshot() async -> Snapshot? { Snapshots.parse(await js(PageJs.list)) }
    func described(_ i: Int) async -> El? { Snapshots.parseEl(await js(PageJs.describe(i))) }
}

extension BrowserPage: WKNavigationDelegate, WKUIDelegate {
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard let task, let url = a.request.url else { return .cancel }
        let scheme = url.scheme?.lowercased() ?? ""
        guard ["http", "https"].contains(scheme) else { return .cancel }
        guard a.targetFrame?.isMainFrame != false else { return .allow }
        // A server redirect is followed without a question, also to another site. Links and forms stay on the allowed list.
        if task.driving, a.navigationType == .linkActivated || a.navigationType == .formSubmitted {
            let host = url.host ?? ""
            if !task.allows(host) {
                task.blockedNote = "\(host) is not on your list. Open it with browser_open to ask."
                return .cancel
            }
            if !Browser.shared.desk.take(task, BrowserDesk.site(host)) {
                task.blockedNote = "another task is using \(host). Open it with browser_open to wait for it."
                return .cancel
            }
        }
        return .allow
    }

    func webView(_ w: WKWebView, decidePolicyFor r: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        r.isForMainFrame && !r.canShowMIMEType ? .cancel : .allow
    }

    func webView(_ w: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? { nil }
    func webView(_ w: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        if waiting != nil, self.navigation == nil, let navigation { self.navigation = navigation }
    }
    func webView(_ w: WKWebView, didFinish navigation: WKNavigation!) {
        if let active = self.navigation, let navigation, navigation !== active { return }
        finish(true)
    }
    func webView(_ w: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        if let active = self.navigation, let navigation, navigation !== active { return }
        let e = error as NSError
        if e.code == NSURLErrorCancelled { return }
        finish(false, reason: "fail \(e.domain) \(e.code)")
    }
    func webView(_ w: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        if let active = self.navigation, let navigation, navigation !== active { return }
        let e = error as NSError
        if e.code == NSURLErrorCancelled { return }
        finish(false, reason: "provisional \(e.domain) \(e.code)")
    }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) {
        task?.pageDied()
        finish(false, reason: "terminated")
    }
    func webView(_ w: WKWebView, requestMediaCapturePermissionFor origin: WKSecurityOrigin, initiatedByFrame frame: WKFrameInfo, type: WKMediaCaptureType, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) {
        decisionHandler(.deny)
    }
    func webView(_ w: WKWebView, requestDeviceOrientationAndMotionPermissionFor origin: WKSecurityOrigin, initiatedByFrame frame: WKFrameInfo, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) {
        decisionHandler(.deny)
    }
}

/// Puts the task's web view into SwiftUI, keeping its scroll and page when the panel opens again.
struct BrowserWebView: UIViewRepresentable {
    let task: BrowserTask

    func makeUIView(context: Context) -> WKWebView {
        task.page.web
    }
    func updateUIView(_ web: WKWebView, context: Context) {
        web.isUserInteractionEnabled = task.mode == .yours || task.openedByUser
    }
}
