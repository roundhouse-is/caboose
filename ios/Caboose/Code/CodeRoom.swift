import UIKit
import WebKit

/// How a script ended. `full` is too much memory, `left` is that Caboose was not on the screen, and `broken` that WebKit did not start.
nonisolated enum CodeEnd: Equatable {
    case said(CodeSaid), late, full, left, broken
    var good: Bool { if case .said(let s) = self { s.why.isEmpty } else { false } }
}

/// What a script printed, its last value, and why it stopped when it did not reach its end.
nonisolated struct CodeSaid: Equatable { var out = "", err = "", value = "", why = "" }

/// What a page of a room says while it starts: once for each `load`, `started` when the worker begins the script, and `ended` whenever
/// its web process ends.
enum CodePageEvent { case ready, started, ended, failed }

/// Where a room runs its script. Apart from the room so that a test can hand it one that is slow to start.
protocol CodePage: AnyObject {
    var heard: ((CodePageEvent) -> Void)? { get set }
    func load()
    /// The first message of the worker, or nil when the page could not run the script.
    func run(_ code: String, _ text: String?) async -> String?
    func close()
}

/// The room for one script: a worker without any connection, in a page of the app that nobody sees. Each script gets a new one, so nothing of
/// the last is there. What keeps it shut is in docs/architecture/code-on-iphone.md, and `EscapeTests` tries to get out.
final class CodeRoom {
    nonisolated static let scheme = "caboose-code", origin = "\(scheme)://room/"
    nonisolated static let page = "<!doctype html><title>Code</title>"
    /// The page may start the worker and load nothing. The worker may run the words it is handed and load nothing, also not another worker.
    nonisolated static let pagePolicy = "default-src 'none'; worker-src \(scheme):", workerPolicy = "default-src 'none'; script-src 'unsafe-eval'"
    #if DEBUG
    /// Posted when a worker is fetched, so that a test can stop a script that runs without waiting for a time.
    nonisolated static let working = Notification.Name("CodeRoom.working")
    #endif
    /// More than is ever shown, and little enough to take from a script that prints without end.
    nonisolated static let most = 100_000
    /// Bounds the start of a page, all loads together. Just after a script that took too much memory, WebKit took 10.8 seconds on a
    /// slow Mac to start the next web process.
    static let starts = 30.0
    /// A page whose web process ends this often before the script starts is broken. Once is the last script, which took the memory.
    static let loads = 3

    /// The worker sends this before it runs the script, so a web process that ends before it starts is loaded again.
    nonisolated static let began = "__caboose_started__"
    /// The first message ends the script, whoever sent it: the script can say what it likes, and it is read as text.
    nonisolated static let start = """
    globalThis.worker = new Worker('worker.js');
    try {
        let began = false;
        return await new Promise(done => {
            worker.onmessage = e => {
                if (!began && e.data === '\(CodeRoom.began)') {
                    began = true;
                    globalThis.webkit?.messageHandlers?.started?.postMessage?.('started');
                    return;
                }
                done(typeof e.data === 'string' && e.data.length <= \(most) ? e.data : '');
            };
            worker.onerror = e => done(e.message ? JSON.stringify({ why: String(e.message).slice(0, 4000) }) : null);
            worker.postMessage({ code, text });
        });
    } finally { worker.terminate(); }
    """
    /// `eval` gives the value of the last expression. A promise is waited for.
    nonisolated static let worker = """
    onmessage = async ({ data: { code, text } }) => {
        onmessage = null;
        postMessage('\(CodeRoom.began)');
        const most = 4001, send = postMessage.bind(self), pack = JSON.stringify, run = eval, said = { out: '', err: '', value: '', why: '' };
        const word = v => {
            if (typeof v !== 'object' || v === null || v instanceof Error) return String(v);
            try { return pack(v) ?? String(v); } catch { return Object.prototype.toString.call(v); }
        };
        const add = to => (...all) => { if (said[to].length < most) said[to] = (said[to] + all.map(word).join(' ').slice(0, most) + '\\n').slice(0, most); };
        const print = add('out'), warn = add('err');
        self.print = print;
        self.console = { log: print, info: print, debug: print, table: print, warn, error: warn };
        if (typeof text === 'string') self.text = text;
        try {
            const v = await run(code);
            if (v !== undefined) said.value = word(v).slice(0, most);
        } catch (e) {
            said.why = (String(e) + (e?.line ? ` (line ${e.line})` : '')).slice(0, most);
        }
        send(pack(said, (_, v) => v.toWellFormed?.() ?? v));
    };
    """

    private let page: CodePage, code: String, text: String?, seconds: Double
    private var done: CheckedContinuation<CodeEnd, Never>?, clock: Task<Void, Never>?, loaded = 0, running = false

    private init(_ page: CodePage, _ code: String, _ text: String?, _ seconds: Double) {
        self.page = page; self.code = code; self.text = text; self.seconds = seconds
        page.heard = { [weak self] in self?.heard($0) }
    }

    /// Runs a script that has `text` in a variable of that name. It ends with the task it is called from.
    static func run(_ code: String, text: String? = nil, seconds: Double = CodeRun.seconds) async throws -> CodeEnd {
        guard UIApplication.shared.applicationState != .background else { return .left }
        return try await run(code, text: text, seconds: seconds, in: WebPage())
    }
    static func run(_ code: String, text: String? = nil, seconds: Double = CodeRun.seconds, in page: CodePage) async throws -> CodeEnd {
        let room = CodeRoom(page, code, text, seconds)
        let left = Task {
            for await _ in NotificationCenter.default.notifications(named: UIApplication.didEnterBackgroundNotification).map({ _ in }) { room.end(.left) }
        }
        defer { left.cancel(); page.heard = nil; page.close() }
        let end = await withTaskCancellationHandler { await room.open() } onCancel: { Task { @MainActor in room.end(.late) } }
        try Task.checkCancellation()
        return end
    }

    private func open() async -> CodeEnd {
        await withCheckedContinuation { c in
            done = c
            wait(Self.starts, .broken)
            load()
        }
    }
    private func load() { loaded += 1; page.load() }
    private func wait(_ seconds: Double, _ e: CodeEnd) {
        clock?.cancel()
        clock = Task { [weak self] in try? await Task.sleep(for: .seconds(seconds)); if !Task.isCancelled { self?.end(e) } }
    }
    private func end(_ e: CodeEnd) { clock?.cancel(); done?.resume(returning: e); done = nil }

    /// A web process that ends before the script starts is not the script's: it may go with the last script, which took too much memory.
    /// The page is loaded again. One that ends while the script runs is the script's.
    private func heard(_ e: CodePageEvent) {
        guard done != nil else { return }
        switch (e, running) {
        case (.ready, false):
            let attempt = loaded
            Task { [weak self, page, code, text] in
                let said = await page.run(code, text)
                guard let self, self.done != nil, self.loaded == attempt else { return }
                // A process that ended before the worker said it started is reloaded by the ended event or broken by the start bound.
                if said == nil && !self.running { return }
                self.end(said.map { CodeRun.read($0) } ?? .broken)
            }
        case (.started, false):
            running = true
            wait(seconds, .late)
        case (.ended, true): end(.full)
        case (.ended, false) where loaded < Self.loads: load()
        case (_, false): end(.broken)
        case (_, true): break
        }
    }
}

/// Tells [WebPage] when a worker starts its script. A separate object because the view's configuration takes it before the page is made.
private final class StartedHandler: NSObject, WKScriptMessageHandler {
    var heard: ((CodePageEvent) -> Void)?
    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        if message.name == "started" { heard?(.started) }
    }
}

/// A hidden web view with the page of the room, and a store that is not kept.
private final class WebPage: NSObject, CodePage, WKNavigationDelegate {
    var heard: ((CodePageEvent) -> Void)?
    private let web: WKWebView
    private let scripts: WKUserContentController
    private let starter: StartedHandler
    /// The load that is answered. What WebKit says of an earlier one, such as that it failed with its process, is not heard twice.
    private var now: WKNavigation?

    override init() {
        let c = WKWebViewConfiguration()
        c.websiteDataStore = .nonPersistent()
        // A view that is in no window would be held.
        c.preferences.inactiveSchedulingPolicy = .none
        c.setURLSchemeHandler(Files(), forURLScheme: CodeRoom.scheme)
        let m = WKUserContentController(), h = StartedHandler()
        m.add(h, name: "started")
        c.userContentController = m
        web = WKWebView(frame: .zero, configuration: c)
        scripts = m
        starter = h
        super.init()
        web.navigationDelegate = self
        h.heard = { [weak self] e in self?.heard?(e) }
    }

    func load() { now = web.load(URLRequest(url: URL(string: CodeRoom.origin)!)) }
    private func say(_ e: CodePageEvent, of n: WKNavigation?) {
        guard n != nil, n === now else { return }
        now = nil
        heard?(e)
    }

    func run(_ code: String, _ text: String?) async -> String? {
        // In the world of the page: a worker that another world starts passes by the policy and reaches the network.
        try? await web.callAsyncJavaScript(CodeRoom.start, arguments: ["code": code, "text": text ?? NSNull()], contentWorld: .page) as? String
    }

    /// Ends the worker, also one that hangs, and then the page. A page that does not answer is stopped after `closes`.
    func close() {
        scripts.removeScriptMessageHandler(forName: "started")
        web.navigationDelegate = nil
        web.evaluateJavaScript("globalThis.worker?.terminate()", in: nil, in: .page) { [web] _ in web.stopLoading() }
        Task { [weak web] in try? await Task.sleep(for: Self.closes); web?.stopLoading() }
    }
    private static let closes = Duration.seconds(1)

    func webView(_ w: WKWebView, didFinish n: WKNavigation!) { say(.ready, of: n) }
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy { a.request.url?.absoluteString == CodeRoom.origin ? .allow : .cancel }
    func webView(_ w: WKWebView, didFail n: WKNavigation!, withError e: Error) { say(Self.ended(e) ? .ended : .failed, of: n) }
    func webView(_ w: WKWebView, didFailProvisionalNavigation n: WKNavigation!, withError e: Error) { say(Self.ended(e) ? .ended : .failed, of: n) }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) { now = nil; heard?(.ended) }
    private static func ended(_ e: Error) -> Bool { (e as? WKError)?.code == .webContentProcessTerminated }

    /// Answers with the page and the worker, and with nothing else.
    private final class Files: NSObject, WKURLSchemeHandler {
        func webView(_ w: WKWebView, start t: WKURLSchemeTask) {
            let file: (String, String, String)? = switch t.request.url?.absoluteString {
            case CodeRoom.origin: ("text/html", CodeRoom.page, CodeRoom.pagePolicy)
            case CodeRoom.origin + "worker.js": ("text/javascript", CodeRoom.worker, CodeRoom.workerPolicy)
            default: nil
            }
            #if DEBUG
            if file?.1 == CodeRoom.worker { NotificationCenter.default.post(name: CodeRoom.working, object: nil) }
            #endif
            guard let file, let head = HTTPURLResponse(url: t.request.url!, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": file.0 + "; charset=utf-8", "Content-Security-Policy": file.2]) else { return t.didFailWithError(URLError(.fileDoesNotExist)) }
            t.didReceive(head); t.didReceive(Data(file.1.utf8)); t.didFinish()
        }
        func webView(_ w: WKWebView, stop: WKURLSchemeTask) {}
    }
}
