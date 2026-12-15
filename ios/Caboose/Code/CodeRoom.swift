import UIKit
import WebKit

/// How a script ended. `full` is too much memory, `left` is that Caboose was not on the screen, and `broken` that WebKit did not start.
nonisolated enum CodeEnd: Equatable {
    case said(CodeSaid), late, full, left, broken
    var good: Bool { if case .said(let s) = self { s.why.isEmpty } else { false } }
}

/// What a script printed, its last value, and why it stopped when it did not reach its end.
nonisolated struct CodeSaid: Equatable { var out = "", err = "", value = "", why = "" }

/// The room for one script: a worker without any connection, in a page of the app that nobody sees. Each script gets a new one, so nothing of
/// the last is there. What keeps it shut is in docs/architecture/code-on-iphone.md, and `EscapeTests` tries to get out.
final class CodeRoom: NSObject, WKNavigationDelegate {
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

    /// The first message ends the script, whoever sent it: the script can say what it likes, and it is read as text.
    nonisolated static let start = """
    globalThis.worker = new Worker('worker.js');
    try {
        return await new Promise(done => {
            worker.onmessage = e => done(typeof e.data === 'string' && e.data.length <= \(most) ? e.data : '');
            worker.onerror = e => done(e.message ? JSON.stringify({ why: String(e.message).slice(0, 4000) }) : null);
            worker.postMessage({ code, text });
        });
    } finally { worker.terminate(); }
    """
    /// `eval` gives the value of the last expression. A promise is waited for.
    nonisolated static let worker = """
    onmessage = async ({ data: { code, text } }) => {
        onmessage = null;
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

    private let web: WKWebView, code: String, text: String?, seconds: Double
    private var done: CheckedContinuation<CodeEnd, Never>?, clock: Task<Void, Never>?

    private init(_ code: String, _ text: String?, _ seconds: Double) {
        self.code = code; self.text = text; self.seconds = seconds
        let c = WKWebViewConfiguration()
        c.websiteDataStore = .nonPersistent()
        // A view that is in no window would be held.
        c.preferences.inactiveSchedulingPolicy = .none
        c.setURLSchemeHandler(Files(), forURLScheme: Self.scheme)
        web = WKWebView(frame: .zero, configuration: c)
        super.init()
        web.navigationDelegate = self
    }

    /// Runs a script that has `text` in a variable of that name. It ends with the task it is called from.
    static func run(_ code: String, text: String? = nil, seconds: Double = CodeRun.seconds) async throws -> CodeEnd {
        guard UIApplication.shared.applicationState != .background else { return .left }
        let room = CodeRoom(code, text, seconds)
        let left = Task {
            for await _ in NotificationCenter.default.notifications(named: UIApplication.didEnterBackgroundNotification).map({ _ in }) { room.end(.left) }
        }
        defer { left.cancel(); room.close() }
        let end = await withTaskCancellationHandler { await room.open() } onCancel: { Task { @MainActor in room.end(.late) } }
        try Task.checkCancellation()
        return end
    }

    private func open() async -> CodeEnd {
        await withCheckedContinuation { c in
            done = c
            wait(10, .broken)
            web.load(URLRequest(url: URL(string: Self.origin)!))
        }
    }
    private func wait(_ seconds: Double, _ e: CodeEnd) {
        clock?.cancel()
        clock = Task { [weak self] in try? await Task.sleep(for: .seconds(seconds)); if !Task.isCancelled { self?.end(e) } }
    }
    private func end(_ e: CodeEnd) { clock?.cancel(); done?.resume(returning: e); done = nil }

    /// Ends the worker, also one that hangs, and then the page. A page that does not answer is stopped after `closes`.
    private func close() {
        web.navigationDelegate = nil
        web.evaluateJavaScript("globalThis.worker?.terminate()", in: nil, in: .page) { [web] _ in web.stopLoading() }
        Task { [weak web] in try? await Task.sleep(for: Self.closes); web?.stopLoading() }
    }
    private static let closes = Duration.seconds(1)

    func webView(_ w: WKWebView, didFinish: WKNavigation!) {
        wait(seconds, .late)
        Task { [weak self, web, code, text] in
            // In the world of the page: a worker that another world starts passes by the policy and reaches the network.
            let said = try? await web.callAsyncJavaScript(Self.start, arguments: ["code": code, "text": text ?? NSNull()], contentWorld: .page) as? String
            self?.end(said.map { CodeRun.read($0) } ?? .broken)
        }
    }
    func webView(_ w: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy { a.request.url?.absoluteString == Self.origin ? .allow : .cancel }
    func webView(_ w: WKWebView, didFail: WKNavigation!, withError: Error) { end(.broken) }
    func webView(_ w: WKWebView, didFailProvisionalNavigation: WKNavigation!, withError: Error) { end(.broken) }
    func webViewWebContentProcessDidTerminate(_ w: WKWebView) { end(.full) }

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
