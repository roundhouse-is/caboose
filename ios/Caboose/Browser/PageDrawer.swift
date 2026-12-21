import Foundation
import UIKit
import WebKit

/// Reads the whole document of a page the person asked Caboose to read, as the browser draws it, without showing it. It shares the browser's
/// cookie jar, so a sign-in, a consent or a check the person passed there holds here. It gives WebKit's own name for an app's web view.
@MainActor final class PageDrawer: NSObject, WKNavigationDelegate {
    private static var busy = 0
    private static var waiting: [CheckedContinuation<Void, Never>] = []
    /// A search by name draws several shops at once; more than two pages at a time only slows the phone.
    private static let room = 2
    private static let limit: Duration = .seconds(20)
    /// Looks in a row, half a second apart, that found the same words.
    private static let still = 8
    private static let enoughWords = 200

    /// Comes back as soon as `enough` says so, else when the page stopped changing, else with what is there at the end of the time.
    static func html(_ url: URL, enough: (String) -> Bool) async -> String? {
        if busy >= room { await withCheckedContinuation { waiting.append($0) } } else { busy += 1 }
        defer { if waiting.isEmpty { busy -= 1 } else { waiting.removeFirst().resume() } }
        guard !Task.isCancelled else { return nil }
        let drawer = PageDrawer()
        defer { drawer.close() }
        return await drawer.read(url, enough)
    }

    private let web: WKWebView
    private var failed = false

    private override init() {
        BrowserJar.prepare()
        let c = WKWebViewConfiguration()
        c.websiteDataStore = BrowserJar.store
        c.mediaTypesRequiringUserActionForPlayback = .all
        c.preferences.javaScriptCanOpenWindowsAutomatically = false
        web = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: c)
        super.init()
        web.navigationDelegate = self
        web.accessibilityElementsHidden = true
        // WebKit draws and runs pages best in a window. The page sits behind what the app shows.
        UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first?.insertSubview(web, at: 0)
    }

    private func close() { web.stopLoading(); web.navigationDelegate = nil; web.removeFromSuperview() }

    private func read(_ url: URL, _ enough: (String) -> Bool) async -> String? {
        web.load(URLRequest(url: url))
        let end = ContinuousClock.now + Self.limit
        var seen: String?, words = "", same = 0
        // Scripts go on drawing after the load ends, and a check of the site's own replaces the page when it is done.
        while !failed, same < Self.still, ContinuousClock.now < end, !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(500))
            if web.isLoading { continue }
            guard let html = try? await web.evaluateJavaScript("document.documentElement ? document.documentElement.outerHTML : ''") as? String, !html.isEmpty else { continue }
            seen = html
            if enough(html) { break }
            let now = (try? await web.evaluateJavaScript("document.body ? document.body.innerText : ''") as? String) ?? ""
            same = now.count >= Self.enoughWords && now == words ? same + 1 : 0
            words = now
        }
        return seen
    }

    func webView(_ w: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        // A page that goes on to another address before it has loaded ends the first one with "cancelled".
        if (error as? URLError)?.code != .cancelled { failed = true }
    }

    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        ["http", "https", "about"].contains(a.request.url?.scheme?.lowercased() ?? "") ? .allow : .cancel
    }
}
