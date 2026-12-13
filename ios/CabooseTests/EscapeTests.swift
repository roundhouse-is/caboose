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
        let ear = Ear()
        Ear.ask("control.none.leak.local")

        let c = WKWebViewConfiguration()
        c.defaultWebpagePreferences.allowsContentJavaScript = false; c.websiteDataStore = .nonPersistent()
        let free = WKWebView(frame: .zero, configuration: c)
        let sure: Set = ["img", "stylesheet", "video"]
        let (open, openCalls, time) = try await attack("open", until: sure) { free.loadHTMLString($0, baseURL: nil); return free }
        #expect(open.count >= 12 && open.isSuperset(of: sure) && openCalls > 0, "these ways work: \(open.sorted())")

        // On a slow machine what plays a video starts late. The locked page gets the same time, so the ways that work have had it too.
        print("The open page took \(time) to ask for \(sure.sorted())")
        var links: [String] = [], end: PageEnd?, page: LockedWeb?
        let (out, calls, _) = try await attack("locked", for: time) { html in
            let w = LockedWeb(PageSource(html: html, title: ""), .paper)
            w.onLink = { links.append($0.absoluteString) }
            page = w
            Task { end = await w.load() }
            return w.web
        }
        #expect(page != nil && end == .shown && out.isEmpty && calls == 0, "\(out.sorted()), \(calls)")
        #expect(links == ["http://tapped.locked.leak.local/"], "only the address of the tapped link goes on, to the app")
        // Where the names of the network around cannot be heard, only the ways above are known.
        if !ear.names("none").isEmpty { #expect(!ear.names("open").isEmpty && ear.names("locked").isEmpty, "\(ear.names("open")), \(ear.names("locked"))") }
    }

    /// What arrived: the paths that were asked for, how often somebody connected without asking, and how long it took until `until` was
    /// there. The taps come after that, because each one starts to leave the page, and what the page has not asked for by then it never does.
    private func attack(_ name: String, until: Set<String> = [], for time: Duration = .zero, _ show: (String) -> WKWebView) async throws -> (Set<String>, Int, Duration) {
        let began = ContinuousClock.now
        let server = try StandIn(), door = try Door(), web = show(Self.page(name, server.url, door.port))
        web.frame = CGRect(x: 0, y: 0, width: 390, height: 800)
        // A page that is not on the screen loads less.
        let window = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first.map(UIWindow.init(windowScene:))
        window?.addSubview(web); window?.isHidden = false
        func came() -> Set<String> { Set(server.paths.compactMap { $0.hasPrefix("/\(name)/") ? String($0.dropFirst(name.count + 2)) : nil }) }
        try await Task.sleep(for: max(time, .seconds(1.5)))
        while !came().isSuperset(of: until), ContinuousClock.now - began < .seconds(120) { try await Task.sleep(for: .milliseconds(100)) }
        let took = ContinuousClock.now - began
        for id in ["send", "tapped"] {
            _ = try? await web.callAsyncJavaScript("document.getElementById(id).click()", arguments: ["id": id], contentWorld: .defaultClient)
            try await Task.sleep(for: .milliseconds(300))
        }
        try await Task.sleep(for: .seconds(3))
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

    /// Counts who connects, also without saying anything.
    private nonisolated final class Door: @unchecked Sendable {
        private let listener: NWListener, lock = NSLock()
        private var n = 0
        var count: Int { lock.withLock { n } }
        var port: UInt16 { listener.port!.rawValue }
        init() throws {
            listener = try NWListener(using: .tcp, on: .any)
            let ready = DispatchSemaphore(value: 0)
            listener.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
            listener.newConnectionHandler = { [weak self] c in self?.lock.withLock { self?.n += 1 }; c.cancel() }
            listener.start(queue: .global())
            _ = ready.wait(timeout: .now() + 5)
        }
        deinit { listener.cancel() }
    }

    /// Hears which names are looked up: those that end in `.local` are asked for on the network around, where this listens too.
    private nonisolated final class Ear: @unchecked Sendable {
        private let lock = NSLock()
        private var heard = Set<String>()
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
            for m in t.matches(of: /([a-z0-9]+\.[a-z]+)\.leak\.local/) { lock.withLock { _ = heard.insert(String(m.1)) } }
        }
        func names(_ run: String) -> [String] { lock.withLock { heard.filter { $0.hasSuffix("." + run) }.map { String($0.dropLast(run.count + 1)) }.sorted() } }
        static func ask(_ name: String) { DispatchQueue.global().async { var r: UnsafeMutablePointer<addrinfo>?; getaddrinfo(name, "80", nil, &r) } }
    }
}
