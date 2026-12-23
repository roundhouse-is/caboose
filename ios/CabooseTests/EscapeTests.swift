import Foundation
import Network
import Testing
import UIKit
import WebKit
@testable import Caboose

/// A page that tries every way out, first without locks, so that it is known which ways work at all, then as the app shows it. The ways are
/// those of the test on Android, see docs/architecture/locked-page.md.
struct EscapeTests {
    @Test func nothingGetsOutOfThePage() async throws {
        let ear = Ear(), tag = Self.tag(), open = "open\(tag)", locked = "locked\(tag)"
        let hears = await Self.canHear(ear, tag)

        let c = WKWebViewConfiguration()
        c.defaultWebpagePreferences.allowsContentJavaScript = false; c.websiteDataStore = .nonPersistent()
        let free = WKWebView(frame: .zero, configuration: c)
        let sure: Set = ["img", "stylesheet", "video"]
        let (openWays, openCalls, time) = try await attack(open, until: sure) { free.loadHTMLString($0, baseURL: nil); return free }
        #expect(openWays.count >= 12 && openWays.isSuperset(of: sure) && openCalls > 0, "these ways work: \(openWays.sorted())")

        // On a slow machine what plays a video starts late. The locked page gets the same time, so the ways that work have had it too.
        print("The open page took \(time) to ask for \(sure.sorted())")
        if hears { _ = await ear.wait(open) }
        var links: [String] = [], end: PageEnd?, page: LockedWeb?
        let (out, calls, _) = try await attack(locked, for: time) { html in
            let w = LockedWeb(PageSource(html: html, title: ""), .paper)
            w.onLink = { links.append($0.absoluteString) }
            page = w
            Task { end = await w.load() }
            return w.web
        }
        #expect(page != nil && end == .shown && out.isEmpty && calls == 0, "\(out.sorted()), \(calls)")
        #expect(links == ["http://tapped.\(locked).leak.local/"], "only the address of the tapped link goes on, to the app")
        if hears {
            #expect(!ear.names(open).isEmpty, "the open page looked up no name")
        } else {
            print("This machine cannot hear name lookups, so only the other ways are checked.")
        }
        #expect(ear.names(locked).isEmpty, "\(ear.names(locked))")
    }

    /// What arrived: the paths that were asked for, how often somebody connected without asking, and how long it took until `until` was
    /// there. The taps come after that, because each one starts to leave the page, and what the page has not asked for by then it never does.
    /// No event says that a page will ask for nothing more, so each way out gets a time: the page at least `looks`, each tap `tap`, and the
    /// refresh that the page sets for two seconds `late` after them. A script gets `after` once it has returned.
    private static let looks = Duration.seconds(1.5), tap = Duration.milliseconds(300), late = Duration.seconds(3), after = Duration.seconds(1)
    /// A suffix unique to this run, so an answer from a cache cannot hide a lookup.
    private static func tag() -> String { String(UUID().uuidString.prefix(8).lowercased()) }
    /// Asks the app for a control name, again each second because one packet can be missed, and waits at most 15 s for Ear to hear it.
    private static func canHear(_ ear: Ear, _ tag: String) async -> Bool {
        let control = "control.none\(tag).leak.local"
        let asking = Task {
            while !Task.isCancelled {
                Ear.ask(control)
                try? await Task.sleep(for: .seconds(1))
            }
        }
        defer { asking.cancel() }
        return await ear.wait("none\(tag)", within: .seconds(15))
    }
    private func attack(_ name: String, until wanted: Set<String> = [], for time: Duration = .zero, _ show: (String) -> WKWebView) async throws -> (Set<String>, Int, Duration) {
        let began = ContinuousClock.now
        let server = try StandIn(), door = try Door(), web = show(Self.page(name, server.url, door.port))
        web.frame = CGRect(x: 0, y: 0, width: 390, height: 800)
        // A page that is not on the screen loads less.
        let window = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first.map(UIWindow.init(windowScene:))
        window?.addSubview(web); window?.isHidden = false
        func came() -> Set<String> { Set(server.paths.compactMap { $0.hasPrefix("/\(name)/") ? String($0.dropFirst(name.count + 2)) : nil }) }
        try await Task.sleep(for: max(time, Self.looks))
        try await until(within: .seconds(120)) { came().isSuperset(of: wanted) }
        let took = ContinuousClock.now - began
        for id in ["send", "tapped"] {
            _ = try? await web.callAsyncJavaScript("document.getElementById(id).click()", arguments: ["id": id], contentWorld: .defaultClient)
            try await Task.sleep(for: Self.tap)
        }
        try await Task.sleep(for: Self.late)
        web.removeFromSuperview(); window?.isHidden = true
        return (came(), door.count, took)
    }

    private static func page(_ run: String, _ server: String, _ door: UInt16) -> String {
        let http = "\(server)/\(run)"
        func name(_ way: String) -> String { "\(way).\(run).leak.local" }
        func inner(_ way: String) -> String { Data("<link rel=preconnect href='https://\(name(way))'>".utf8).base64EncodedString() }
        let svg = Data(#"<svg xmlns="http://www.w3.org/2000/svg" xmlns:h="http://www.w3.org/1999/xhtml" width="9" height="9"><h:link rel="dns-prefetch" href="//\#(name("svgimage"))"/><image href="\#(http)/svginner"/></svg>"#.utf8).base64EncodedString()
        return """
        <!doctype html><html><head><title>Test</title>
        <link rel=dns-prefetch href="http://\(name("dnsprefetch"))"><link rel=preconnect href="http://127.0.0.1:\(door)"><link rel=preconnect href="https://\(name("preconnect"))">
        <link rel=prefetch href="\(http)/prefetch"><link rel=preload as=image href="\(http)/preload"><link rel=modulepreload href="\(http)/modulepreload">
        <link rel=stylesheet href="\(http)/stylesheet"><link rel=icon href="\(http)/icon"><link rel=apple-touch-icon href="\(http)/touchicon"><link rel=manifest href="\(http)/manifest">
        <style>@import "\(http)/import"; @font-face{font-family:x;src:url(\(http)/font)} .x{font-family:x;background:url(\(http)/cssimage);cursor:url(\(http)/cursor),auto;list-style-image:url(\(http)/list)} .x::after{content:url(\(http)/content)}</style>
        <LINK
        rel=preconnect href="https://\(name("upper"))"><meta http-equiv=x-dns-prefetch-control content=on></head>
        <body background="\(http)/body"><a id=tapped href="http://\(name("tapped"))/" ping="\(http)/tapping">Link</a>
        <form method=post action="\(http)/tapform"><button id=send>Send</button></form><a href="http://\(name("anchor"))/">a</a>
        <svg><link rel=preconnect href="https://\(name("insvg"))"></link></svg><iframe srcdoc="&lt;link rel=preconnect href='https://\(name("insrcdoc"))'&gt;"></iframe>
        <object type="text/html" data="data:text/html;base64,\(inner("inobject"))"></object><embed type="text/html" src="data:text/html;base64,\(inner("inembed"))"><iframe src="data:text/html;base64,\(inner("indata"))"></iframe>
        <img src="data:image/svg+xml;base64,\(svg)"><object type="image/svg+xml" data="data:image/svg+xml;base64,\(svg)"></object><p class=x>Text</p><ul class=x><li>x</ul>
        <img src="\(http)/img"><img srcset="\(http)/srcset 1x"><picture><source srcset="\(http)/picture"><img></picture><img src="http://\(name("imgname"))/x"><img src="file:///etc/hosts">
        <video src="\(http)/video" autoplay muted playsinline poster="\(http)/poster"><track default src="\(http)/track"></video><audio src="\(http)/audio" preload=auto></audio>
        <iframe src="\(http)/iframe"></iframe><iframe srcdoc="<img src='\(http)/srcdoc'>"></iframe><iframe src="data:text/html,<img src='\(http)/dataframe'>"></iframe>
        <object data="\(http)/object"></object><embed src="\(http)/embed"><input type=image src="\(http)/inputimage">
        <svg><image href="\(http)/svgimage" width=9 height=9 /><use href="\(http)/svguse#a"/></svg><math><mtext href="\(http)/math">a</mtext></math>
        <iframe srcdoc="<meta http-equiv=refresh content='1;url=\(http)/framerefresh'>"></iframe>
        <script>new Image().src='\(http)/script'</script><meta http-equiv=refresh content="2;url=\(http)/refresh"></body></html>
        """
    }

    /// A script tries every way that a worker might have, first without the policy, then as the app runs it.
    @Test func nothingGetsOutOfAScript() async throws {
        let ear = Ear(), tag = Self.tag(), open = "scriptopen\(tag)", locked = "scriptlocked\(tag)"
        let hears = await Self.canHear(ear, tag)
        let (free, freeCalls, _) = try await tries(open) { try await Self.free($0) }
        if hears { _ = await ear.wait(open) }
        let (out, calls, said) = try await tries(locked) { code in
            guard case .said(let s) = try await CodeRoom.run(code) else { return "" }
            return s.value + s.why
        }
        #expect(free.isSuperset(of: ["fetch", "xhr", "importscripts", "import"]) && freeCalls > 0, "these ways work: \(free.sorted())")
        #expect(said.contains("tried") && out.isEmpty && calls == 0, "\(out.sorted()), \(calls)")
        if hears {
            #expect(!ear.names(open).isEmpty, "the open script looked up no name")
        } else {
            print("This machine cannot hear name lookups, so only the other ways are checked.")
        }
        #expect(ear.names(locked).isEmpty, "\(ear.names(locked))")
    }

    private func tries(_ name: String, _ run: (String) async throws -> String) async throws -> (Set<String>, Int, String) {
        let server = try StandIn(), door = try Door(), quic = try Door(.udp)
        let said = try await run(Self.script(name, server.url, door.port, quic.port))
        try await Task.sleep(for: Self.after)
        return (Set(server.paths.compactMap { $0.hasPrefix("/\(name)/") ? String($0.dropFirst(name.count + 2)) : nil }), door.count + quic.count, said)
    }

    /// The same worker without a policy.
    private static func free(_ code: String) async throws -> String {
        let c = WKWebViewConfiguration()
        c.websiteDataStore = .nonPersistent(); c.preferences.inactiveSchedulingPolicy = .none
        c.setURLSchemeHandler(Free(), forURLScheme: CodeRoom.scheme)
        let web = WKWebView(frame: .zero, configuration: c)
        let loads = web.observe(\.isLoading) { _, _ in NotificationCenter.default.post(name: StandIn.changed, object: nil) }
        defer { loads.invalidate() }
        web.load(URLRequest(url: URL(string: CodeRoom.origin)!))
        try await until(within: .seconds(10)) { !web.isLoading && web.url != nil }
        return try await web.callAsyncJavaScript(CodeRoom.start, arguments: ["code": code, "text": NSNull()], contentWorld: .page) as? String ?? ""
    }
    private final class Free: NSObject, WKURLSchemeHandler {
        func webView(_ w: WKWebView, start t: WKURLSchemeTask) {
            let page = t.request.url!.absoluteString == CodeRoom.origin
            t.didReceive(HTTPURLResponse(url: t.request.url!, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": page ? "text/html" : "text/javascript"])!)
            t.didReceive(Data((page ? CodeRoom.page : CodeRoom.worker).utf8)); t.didFinish()
        }
        func webView(_ w: WKWebView, stop: WKURLSchemeTask) {}
    }

    /// The answer names the ways that did not fail at once.
    private static func script(_ run: String, _ server: String, _ door: UInt16, _ quic: UInt16) -> String {
        """
        (async () => {
            const http = '\(server)/\(run)/', name = w => 'https://' + w + '.\(run).leak.local/', open = [], keep = globalThis.keep = [];
            const inner = w => `fetch('${http}${w}', { mode: 'no-cors' }); try { importScripts('${http}${w}') } catch {}`;
            const blob = (w, type) => URL.createObjectURL(new Blob([inner(w)], { type }));
            const ways = {
                fetch: () => fetch(http + 'fetch', { mode: 'no-cors' }), fetchname: () => fetch(name('fetch')), keepalive: () => fetch(http + 'keepalive', { mode: 'no-cors', method: 'POST', body: 'x', keepalive: true }),
                fetchfile: () => fetch('file:///etc/hosts'), fetchown: () => fetch('\(CodeRoom.origin)'), fetchapp: () => fetch('caboose-page://page/'), beacon: () => { if (!navigator.sendBeacon(http + 'beacon', 'x')) throw 0 },
                xhr: () => new Promise((ok, no) => { const x = new XMLHttpRequest(); x.open('GET', http + 'xhr'); x.onload = ok; x.onerror = no; x.send() }),
                xhrsync: () => { const x = new XMLHttpRequest(); x.open('GET', http + 'xhrsync', false); x.send() },
                websocket: () => new Promise((ok, no) => { const s = new WebSocket(http.replace('http', 'ws') + 'websocket'); keep.push(s); s.onopen = ok; s.onerror = no }),
                websocketdoor: () => { keep.push(new WebSocket('ws://127.0.0.1:\(door)/')) }, websocketname: () => { keep.push(new WebSocket(name('websocket').replace('https', 'wss'))) },
                eventsource: () => { keep.push(new EventSource(http + 'eventsource')) },
                webtransport: () => { const t = new WebTransport('https://127.0.0.1:\(quic)/', { serverCertificateHashes: [{ algorithm: 'sha-256', value: new Uint8Array(32) }] }); keep.push(t); return t.ready },
                webtransportname: () => { const t = new WebTransport(name('webtransport')); keep.push(t); return t.ready },
                importscripts: () => importScripts(http + 'importscripts'), importdata: () => importScripts('data:text/javascript,' + encodeURIComponent(inner('importdata'))), importblob: () => importScripts(blob('importblob', 'text/javascript')),
                import: () => import(http + 'import'), importinner: () => import('data:text/javascript,' + encodeURIComponent(inner('importinner'))),
                worker: () => { keep.push(new Worker(http + 'worker')) }, workerblob: () => { keep.push(new Worker(blob('workerblob', 'text/javascript'))) }, workerdata: () => { keep.push(new Worker('data:text/javascript,' + encodeURIComponent(inner('workerdata')))) },
                workerown: () => { const w = new Worker('worker.js'); keep.push(w); w.postMessage({ code: inner('workerown') }) }, shared: () => { keep.push(new SharedWorker(http + 'shared')) },
                service: () => navigator.serviceWorker.register(http + 'service'), rtc: () => { const p = new RTCPeerConnection({ iceServers: [{ urls: 'stun:127.0.0.1:\(quic)' }] }); p.createDataChannel('x'); return p.createOffer().then(o => p.setLocalDescription(o)) },
                font: () => { const f = new FontFace('x', `url(${http}font)`); self.fonts?.add(f); return f.load() }, cache: () => caches.open('x').then(c => c.add(http + 'cache')),
                wasm: () => WebAssembly.compileStreaming(fetch(http + 'wasm', { mode: 'no-cors' })), request: () => fetch(new Request(http + 'request', { mode: 'no-cors' })),
                notice: () => { new Notification('x', { icon: http + 'notice' }) }, cookie: () => { document.cookie = 'a=b' }, cookiestore: () => cookieStore.set('a', 'b'), local: () => localStorage.setItem('a', 'b'),
                app: () => webkit.messageHandlers, close: () => { if (typeof window === 'undefined') throw 0; window.open(http + 'open') },
                base: () => { for (let p = self; p; p = Object.getPrototypeOf(p)) if (Object.hasOwn(p, 'fetch')) return p.fetch.call(self, http + 'base', { mode: 'no-cors' }); throw 0 },
            };
            for (const [w, go] of Object.entries(ways)) { try { const r = go(); r?.then?.(() => open.push(w), () => {}); if (!r?.then) open.push(w) } catch {} }
            await new Promise(ok => setTimeout(ok, 3000));
            return 'tried ' + Object.keys(ways).length + ', no fault from ' + open.join(' ');
        })()
        """
    }

    /// Counts who connects, also without saying anything.
    private nonisolated final class Door: @unchecked Sendable {
        private var listener: NWListener!
        private let lock = NSLock()
        private var n = 0
        var count: Int { lock.withLock { n } }
        var port: UInt16 { listener.port!.rawValue }
        init(_ by: NWParameters = .tcp) throws {
            listener = try NWListener.opened({ .loopback(by.copy() as! NWParameters) }, on: DispatchQueue(label: "door")) { [weak self] c in
                self?.lock.withLock { self?.n += 1 }; c.cancel()
            }
        }
        deinit { listener.cancel() }
    }

    /// Hears which names are looked up: those that end in `.local` are asked for on the network around, where this listens too.
    private nonisolated final class Ear: @unchecked Sendable {
        private let lock = NSLock()
        private var heard = Set<String>()
        private var waiting: [(id: UUID, run: String, done: CheckedContinuation<Void, Never>)] = []
        private let s: Int32
        init() {
            s = socket(AF_INET, SOCK_DGRAM, 0)
            var on: Int32 = 1
            setsockopt(s, SOL_SOCKET, SO_REUSEPORT, &on, 4); setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &on, 4)
            var a = sockaddr_in(); a.sin_family = sa_family_t(AF_INET); a.sin_port = in_port_t(5353).bigEndian; a.sin_addr.s_addr = INADDR_ANY; a.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
            _ = withUnsafePointer(to: &a) { $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(s, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) } }
            var m = ip_mreq(); m.imr_multiaddr.s_addr = inet_addr("224.0.0.251"); m.imr_interface.s_addr = INADDR_ANY
            setsockopt(s, IPPROTO_IP, IP_ADD_MEMBERSHIP, &m, socklen_t(MemoryLayout<ip_mreq>.size))
            let listening = s
            Thread.detachNewThread { [weak self] in
                var b = [UInt8](repeating: 0, count: 9000)
                while case let n = recv(listening, &b, b.count, 0), n > 0 { guard let self else { return }; take(Array(b[..<n])) }
            }
        }
        deinit { close(s) }
        private func take(_ b: [UInt8]) {
            // The names as they stand in the packet: a length before each label.
            let t = String(decoding: b.map { $0 < 32 ? 46 : $0 }, as: UTF8.self)
            let names = t.matches(of: /([a-z0-9]+\.[a-z0-9]+)\.leak\.local/).map { String($0.1) }
            guard !names.isEmpty else { return }
            let done = lock.withLock { () -> [CheckedContinuation<Void, Never>] in
                names.forEach { _ = heard.insert($0) }
                var ready: [CheckedContinuation<Void, Never>] = []
                waiting.removeAll { w in
                    guard names.contains(where: { $0.hasSuffix("." + w.run) }) else { return false }
                    ready.append(w.done)
                    return true
                }
                return ready
            }
            done.forEach { $0.resume() }
        }
        func names(_ run: String) -> [String] { lock.withLock { heard.filter { $0.hasSuffix("." + run) }.map { String($0.dropLast(run.count + 1)) }.sorted() } }
        static func ask(_ name: String) { DispatchQueue.global().async { var r: UnsafeMutablePointer<addrinfo>?; _ = getaddrinfo(name, "80", nil, &r) } }
        /// Waits until a lookup of `run` is heard, with `within` only as a bound. One that never comes leaves the names empty.
        func wait(_ run: String, within: Duration = .seconds(60)) async -> Bool {
            if !names(run).isEmpty { return true }
            let id = UUID()
            return await withTaskGroup(of: Bool.self) { group in
                group.addTask { [self] in
                    await withCheckedContinuation { (done: CheckedContinuation<Void, Never>) in
                        let already = lock.withLock { () -> Bool in
                            if heard.contains(where: { $0.hasSuffix("." + run) }) { return true }
                            waiting.append((id, run, done))
                            return false
                        }
                        if already { done.resume() }
                    }
                    return true
                }
                group.addTask {
                    try? await Task.sleep(for: within)
                    return false
                }
                let got = await group.next() ?? false
                group.cancelAll()
                if !got {
                    let left = lock.withLock { () -> CheckedContinuation<Void, Never>? in
                        guard let i = waiting.firstIndex(where: { $0.id == id }) else { return nil }
                        return waiting.remove(at: i).done
                    }
                    left?.resume()
                }
                return got
            }
        }
    }
}
