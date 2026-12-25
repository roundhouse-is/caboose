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
    /// The way to the next page, until that page is there. The old one stays and answers so long.
    private var provisional: WKNavigation?
    var leaving: Bool { provisional != nil }
    /// What the site answered with: for the page that comes, and for the one that is there with its address.
    private var coming = 0, there = (url: "", status: 0)
    /// The status of the page at `url`, or 0 when nothing is known of it.
    func status(_ url: String) -> Int {
        func bare(_ s: String) -> Substring { s.prefix { $0 != "#" } }
        return bare(there.url) == bare(url) ? there.status : 0
    }
    private var timer: Task<Void, Never>?
    private var loadToken = 0
    private(set) var isDiscarded = false
    private(set) var lastLoadError: String?
    private(set) var lastLoadCallbacks: [String] = []

    /// Short reason and callback trail of the last load, with no URL or page content.
    var loadDiagnostic: String {
        let reason = lastLoadError ?? "none"
        let seen = lastLoadCallbacks.isEmpty ? "none" : lastLoadCallbacks.joined(separator: ",")
        return "\(reason); callbacks: \(seen)"
    }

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
        guard !isDiscarded else {
            lastLoadError = "discarded"
            return false
        }
        guard !Task.isCancelled else {
            lastLoadError = "cancelled"
            return false
        }
        ensureInWindow()
        finish(false, reason: "superseded")
        lastLoadError = nil
        lastLoadCallbacks = []
        if web.window == nil { lastLoadCallbacks.append("no-window") }
        loadToken += 1
        let token = loadToken
        let secs = max(1.0, Double(timeout.components.seconds) + Double(timeout.components.attoseconds) / 1e18)
        return await withTaskCancellationHandler {
            await withCheckedContinuation { (c: CheckedContinuation<Bool, Never>) in
                if Task.isCancelled || isDiscarded {
                    lastLoadError = isDiscarded ? "discarded" : "cancelled"
                    c.resume(returning: false)
                    return
                }
                waiting = c
                timer?.cancel()
                timer = Task { @MainActor [weak self] in
                    try? await Task.sleep(for: timeout)
                    guard !Task.isCancelled, let self, self.loadToken == token, self.waiting != nil else { return }
                    self.finish(false, reason: "timeout")
                }
                if let nav = web.load(URLRequest(url: url, timeoutInterval: secs)) {
                    navigation = nav
                } else {
                    finish(false, reason: "load-nil")
                }
            }
        } onCancel: {
            Task { @MainActor [weak self] in
                guard let self, self.loadToken == token, self.waiting != nil else { return }
                self.web.stopLoading()
                self.finish(false, reason: "cancelled")
            }
        }
    }

    func stop() {
        web.stopLoading()
        provisional = nil
        finish(false, reason: "stopped")
    }

    /// Leaves nothing behind for a private task.
    func discard() {
        guard !isDiscarded else { return }
        isDiscarded = true
        web.stopLoading()
        provisional = nil
        finish(false, reason: "discarded")
        web.navigationDelegate = nil
        web.uiDelegate = nil
        web.removeFromSuperview()
        if !dataStore.isPersistent {
            let store = dataStore
            Task { await BrowserJar.removeAll(from: store) }
        }
    }

    var isPersistent: Bool { dataStore.isPersistent }

    /// The cookie hosts held by this page's store, bounded and never querying a discarded store.
    func cookieNames(within: Duration = BrowserJar.timeout) async -> [String] {
        guard !isDiscarded else { return [] }
        let names = await BrowserJar.recordNames(ofTypes: [WKWebsiteDataTypeCookies], in: dataStore, within: within)
        return names.filter { !$0.isEmpty }.sorted()
    }

    private func finish(_ ok: Bool, reason: String? = nil) {
        timer?.cancel(); timer = nil
        navigation = nil
        if !ok, let reason { lastLoadError = reason }
        let c = waiting; waiting = nil
        c?.resume(returning: ok)
    }

    /// Runs a script of `PageJs` and returns what it says as a string, bounded so a stalled WebContent process cannot hang callers.
    func js(_ code: String, timeout: Duration = .seconds(10)) async -> String {
        guard !isDiscarded else { return "null" }
        ensureInWindow()
        let web = web
        return await first(within: timeout) { @MainActor in
            do {
                let value = try await web.callAsyncJavaScript("return " + code, arguments: [:], contentWorld: .defaultClient)
                return value as? String ?? "null"
            } catch { return "null" }
        } ?? "null"
    }

    func snapshot() async -> Snapshot? { Snapshots.parse(await js(PageJs.list)) }
    func described(_ i: Int) async -> El? { Snapshots.parseEl(await js(PageJs.describe(i))) }
}

extension BrowserPage: WKNavigationDelegate, WKUIDelegate {
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard let task, let url = a.request.url else {
            lastLoadCallbacks.append("action:cancel(no-task)")
            return .cancel
        }
        let scheme = url.scheme?.lowercased() ?? ""
        guard ["http", "https"].contains(scheme) else {
            lastLoadCallbacks.append("action:cancel(scheme)")
            return .cancel
        }
        guard a.targetFrame?.isMainFrame != false else {
            lastLoadCallbacks.append("action:allow")
            return .allow
        }
        // A server redirect is followed without a question, also to another site. Links and forms stay on the allowed list.
        if task.driving, a.navigationType == .linkActivated || a.navigationType == .formSubmitted {
            let host = url.host ?? ""
            if !task.allows(host) {
                task.blockedNote = "\(host) is not on your list. Open it with browser_open to ask."
                lastLoadCallbacks.append("action:cancel(host)")
                return .cancel
            }
            if !Browser.shared.desk.take(task, BrowserDesk.site(host)) {
                task.blockedNote = "another task is using \(host). Open it with browser_open to wait for it."
                lastLoadCallbacks.append("action:cancel(desk)")
                return .cancel
            }
        }
        lastLoadCallbacks.append("action:allow")
        return .allow
    }

    func webView(_ w: WKWebView, decidePolicyFor r: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        let status = (r.response as? HTTPURLResponse)?.statusCode ?? 0
        let allow = !(r.isForMainFrame && !r.canShowMIMEType)
        if r.isForMainFrame { coming = status }
        lastLoadCallbacks.append(allow ? "response:allow(\(status))" : "response:cancel(\(status))")
        return allow ? .allow : .cancel
    }

    func webView(_ w: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? { nil }
    func webView(_ w: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        provisional = navigation; coming = 0
        if waiting != nil, self.navigation == nil, let navigation { self.navigation = navigation }
        if let active = self.navigation, let navigation, navigation !== active { return }
        lastLoadCallbacks.append("start")
    }
    func webView(_ w: WKWebView, didCommit navigation: WKNavigation!) {
        there = (w.url?.absoluteString ?? "", coming); coming = 0
        if navigation === provisional { provisional = nil }
        if let active = self.navigation, let navigation, navigation !== active { return }
        lastLoadCallbacks.append("commit")
    }
    func webView(_ w: WKWebView, didFinish navigation: WKNavigation!) {
        if let active = self.navigation, let navigation, navigation !== active { return }
        lastLoadCallbacks.append("finish")
        finish(true)
    }
    func webView(_ w: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        if navigation === provisional { provisional = nil }
        if let active = self.navigation, let navigation, navigation !== active { return }
        let e = error as NSError
        if e.code == NSURLErrorCancelled {
            lastLoadCallbacks.append("fail-cancelled")
            return
        }
        lastLoadCallbacks.append("fail(\(e.domain):\(e.code))")
        finish(false, reason: "fail \(e.domain) \(e.code)")
    }
    func webView(_ w: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        if navigation === provisional { provisional = nil }
        if let active = self.navigation, let navigation, navigation !== active { return }
        let e = error as NSError
        if e.code == NSURLErrorCancelled {
            lastLoadCallbacks.append("provisional-cancelled")
            return
        }
        lastLoadCallbacks.append("provisional(\(e.domain):\(e.code))")
        finish(false, reason: "provisional \(e.domain) \(e.code)")
    }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) {
        lastLoadCallbacks.append("terminated")
        provisional = nil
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
