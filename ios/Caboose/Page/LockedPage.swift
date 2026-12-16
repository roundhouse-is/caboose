import SwiftUI
import WebKit

/// What became of a page. `stopped` is one that took too long or too much memory.
enum PageEnd { case loading, shown, stopped }

/// One page on the screen.
@Observable final class PageState {
    fileprivate(set) var end = PageEnd.loading
    /// How far it is scrolled. A page that is loaded again, because its text or the theme changed, goes on there.
    @ObservationIgnored fileprivate var at: CGFloat = 0
    /// For another try after `stopped`.
    func again() { end = .loading }
}

/// The one place in the app where HTML of a model is shown. It scrolls by itself. The page runs no script, loads nothing from anywhere and
/// cannot leave. `onLink` gets a link that a person tapped, which the caller opens as a link of an answer.
struct LockedPage: View {
    let source: PageSource, state: PageState
    let onLink: (URL) -> Void
    @Environment(\.self) private var all
    @ScaledMetric(relativeTo: .body) private var zoom: CGFloat = 100

    private struct Key: Hashable { let html: String, look: PageLook, zoom: Int }
    var body: some View {
        let key = Key(html: source.html, look: .of(all), zoom: Int(zoom))
        Shown(source: source, look: key.look, zoom: key.zoom, state: state, onLink: onLink).id(key)
    }

    private struct Shown: UIViewRepresentable {
        let source: PageSource, look: PageLook, zoom: Int, state: PageState, onLink: (URL) -> Void
        func makeCoordinator() -> LockedWeb { LockedWeb(source, look, zoom: zoom) }
        func makeUIView(context: Context) -> WKWebView {
            let page = context.coordinator, web = page.web, state = state
            // No white flash before a dark page.
            web.isOpaque = false; web.backgroundColor = .clear
            Task {
                let end = await page.load()
                if end == .shown { page.follow(state) }
                state.end = end
                page.onGone = { state.end = .stopped }
            }
            return web
        }
        func updateUIView(_ web: WKWebView, context: Context) { context.coordinator.onLink = onLink }
        static func dismantleUIView(_ web: WKWebView, coordinator: LockedWeb) { coordinator.stop() }
    }
}

extension PageLook {
    static func of(_ all: EnvironmentValues) -> PageLook {
        func hex(_ c: Color) -> String {
            let r = c.resolve(in: all)
            return "#" + [r.red, r.green, r.blue].map { String(format: "%02x", Int((min(max($0, 0), 1) * 255).rounded())) }.joined()
        }
        return PageLook(ground: hex(Ink.ground), surface: hex(Ink.surface), text: hex(Ink.text), soft: hex(Ink.soft), line: hex(Ink.line), accent: hex(Ink.redText), dark: all.colorScheme == .dark)
    }
}

/// A view of WebKit with its locks. What each one closes is in docs/architecture/locked-page.md, and `EscapeTests` tries to get past them.
final class LockedWeb: NSObject, WKNavigationDelegate {
    let web: WKWebView
    var onLink: (URL) -> Void = { _ in }
    /// Its process died after it was shown, for want of memory for one.
    var onGone: () -> Void = {}
    private var done: CheckedContinuation<PageEnd, Never>?, late: Task<Void, Never>?, scrolled: NSKeyValueObservation?
    private static let opens: Set = ["https", "http", "mailto", "tel"]
    /// WebKit looks up the name of a link as soon as a finger is on it, long before it asks whether to go there. So no link keeps its address: it
    /// gets one that only the app can read. This is a script of the app, in a world that the page cannot reach.
    private static let aside = "\(PageSource.scheme)://to/"
    private static let links = """
    for (const a of document.querySelectorAll('a, area')) {
        const to = a.href?.baseVal ?? a.href;
        if (!to || to.startsWith('#') || to.startsWith(document.URL.split('#')[0] + '#')) continue;
        a.removeAttributeNS('http://www.w3.org/1999/xlink', 'href');
        a.setAttribute('href', '\(aside)' + encodeURIComponent(to));
    }
    """

    init(_ source: PageSource, _ look: PageLook, zoom: Int = 100) {
        let c = WKWebViewConfiguration()
        c.defaultWebpagePreferences.allowsContentJavaScript = false
        c.websiteDataStore = .nonPersistent()
        c.setURLSchemeHandler(Answers(source, look, zoom), forURLScheme: PageSource.scheme)
        c.userContentController.addUserScript(WKUserScript(source: Self.links, injectionTime: .atDocumentEnd, forMainFrameOnly: true, in: .defaultClient))
        web = WKWebView(frame: .zero, configuration: c)
        super.init()
        web.navigationDelegate = self
        // Holding a link would load what is behind it.
        web.allowsLinkPreview = false
    }

    /// A view shows after `within` that nothing came. Paper has no bound: a busy phone can take longer to draw a long page, and the person waits for it
    /// or cancels.
    func load(within: Duration? = .seconds(10)) async -> PageEnd {
        await withTaskCancellationHandler {
            await withCheckedContinuation { c in
                done = c
                if let within { late = Task { [weak self] in try? await Task.sleep(for: within); if !Task.isCancelled { self?.stop() } } }
                web.load(URLRequest(url: URL(string: PageSource.origin)!))
            }
        } onCancel: { Task { @MainActor [weak self] in self?.stop() } }
    }
    /// The view is gone.
    func stop() { web.stopLoading(); end(.stopped) }
    private func end(_ e: PageEnd) { late?.cancel(); done?.resume(returning: e); done = nil }

    /// Goes on where the page was, and keeps that up to date.
    fileprivate func follow(_ state: PageState) {
        let view = web.scrollView
        // Its height is known only once it is drawn.
        scrolled = view.observe(\.contentSize) { [weak self] view, _ in
            MainActor.assumeIsolated {
                guard view.contentSize.height > view.bounds.height || state.at == 0 else { return }
                view.contentOffset.y = min(state.at, max(0, view.contentSize.height - view.bounds.height))
                self?.scrolled = view.observe(\.contentOffset) { v, _ in MainActor.assumeIsolated { state.at = v.contentOffset.y } }
            }
        }
    }

    /// A page can move on by itself, and a form can send. Only a place in the page is gone to, and only a tap is passed on.
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
        let to = a.request.url?.absoluteString ?? ""
        if a.navigationType == .linkActivated, to.hasPrefix(Self.aside), let u = to.dropFirst(Self.aside.count).removingPercentEncoding.flatMap(URL.init(string:)), Self.opens.contains(u.scheme?.lowercased() ?? "") { onLink(u) }
        return to == PageSource.origin || to.hasPrefix(PageSource.origin + "#") ? .allow : .cancel
    }
    func webView(_ w: WKWebView, didFinish: WKNavigation!) { end(.shown) }
    func webView(_ w: WKWebView, didFail: WKNavigation!, withError: Error) { end(.stopped) }
    func webView(_ w: WKWebView, didFailProvisionalNavigation: WKNavigation!, withError: Error) { end(.stopped) }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) { onGone(); end(.stopped) }

    /// Answers what the page asks for in its own scheme: the page and the pictures it was given. Its policy lets it ask for nothing else.
    private final class Answers: NSObject, WKURLSchemeHandler {
        private let source: PageSource, html: Data
        private static let policy = "default-src 'none'; style-src 'unsafe-inline'; img-src data: \(PageSource.scheme):; font-src data:; form-action 'none'"
        init(_ source: PageSource, _ look: PageLook, _ zoom: Int) { self.source = source; html = Data(source.file(look, zoom: zoom).utf8) }
        func webView(_ w: WKWebView, start t: WKURLSchemeTask) {
            guard let u = t.request.url else { return t.didFailWithError(URLError(.badURL)) }
            let found: PagePicture? = u.absoluteString == PageSource.origin ? PagePicture(mime: "text/html; charset=utf-8", bytes: html) : source.picture(at: u.absoluteString)
            guard let found, let head = HTTPURLResponse(url: u, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": found.mime, "Content-Security-Policy": Self.policy]) else { return t.didFailWithError(URLError(.fileDoesNotExist)) }
            t.didReceive(head); t.didReceive(found.bytes); t.didFinish()
        }
        func webView(_ w: WKWebView, stop: WKURLSchemeTask) {}
    }
}
