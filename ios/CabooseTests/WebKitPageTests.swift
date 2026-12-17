import Foundation
import Testing
import WebKit
@testable import Caboose

/// Pages drawn by their scripts, read in WebKit itself. On a busy GitHub Mac its process stalls or shows nothing at random, also when
/// the same commit passes on the next machine, so these run on a Mac and by hand, not on each push. `DrawnPageTests` tries the logic
/// around WebKit with views that stand in for it, on each push. See docs/contribution/ci.md.
@MainActor struct WebKitPageTests {
    private func site(_ body: String) throws -> StandIn {
        let s = try StandIn()
        s.on("/page") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(body.utf8)]) }
        return s
    }
    private func read(_ s: StandIn, search: String = "") async throws -> String {
        // It gives its port away when nobody holds it any more, and then the stand-in of another test answers.
        defer { withExtendedLifetime(s) {} }
        return try await WebPages.read("\(s.url)/page#top", search: search, parts: "", room: 6_000)
    }

    @Test func aPageDrawnByItsScriptsSaysSo() async throws {
        #expect(try await read(site("<title>App</title><body><div id=root></div><script>draw()</script></body>")).hasSuffix("This page has no text of its own."))
    }
    /// The words come late and in two steps, the page wants to be clicked, to leave and to ask, and none of that happens.
    @Test func aPageDrawnByItsScriptsIsRead() async throws {
        let s = try site("""
        <title>App</title><body><div id=root></div><img src=/photo.png><a id=go href=/clicked></a><script>
        document.cookie = 'seen=1';
        const root = document.getElementById('root');
        setTimeout(() => { root.textContent = 'Loading'; document.getElementById('go').textContent = 'More trains'; }, 300);
        setTimeout(async () => {
            const rows = await (await fetch('/rows')).json();
            root.innerHTML = '<main><h1>Departures</h1>' + rows.map(r => '<p>' + r + ' leaves from the first platform, right behind the old clock tower.</p>').join('') + '</main>';
            window.open('/window'); location.href = 'caboose://leave'; alert('Stop');
            navigator.geolocation?.getCurrentPosition(() => fetch('/position'));
        }, 1500);
        </script></body>
        """)
        s.on("/rows") { _ in .json(200, #"["Bern","Chur","Basel","Geneva","Lugano"]"#) }
        for p in ["/photo.png", "/clicked", "/window", "/position"] { s.on(p) { _ in .json(200, "{}") } }
        let said = try await read(s)
        #expect(said.contains("Title: App") && said.contains("# Departures") && said.contains("Lugano leaves from the first platform") && !said.contains("no text of its own"))
        #expect(Set(s.paths).isDisjoint(with: ["/photo.png", "/clicked", "/window", "/position"]), "\(s.paths)")
        #expect(try await read(s, search: "Lugano").contains("Lugano leaves") && s.paths.count { $0 == "/rows" } == 1, "it is kept like any other page")
    }
    /// What one page leaves behind is not there for the next, from the same site or another, and nothing is left in the window. A view of
    /// WebKit is used again, so this is what keeps them apart.
    @Test func aDrawnPageHasNoPast() async throws {
        let s = try site("""
        <body><div id=root></div><script>
        const had = 'Cookies: ' + document.cookie + ' Store: ' + (localStorage.was ?? '') + ' Session: ' + (sessionStorage.was ?? '') + ' Name: ' + window.name;
        const show = base => root.textContent = had + ' Base: ' + base + '. ' + 'Words to read, enough that the page counts as loaded. '.repeat(5);
        document.cookie = 'was=here'; localStorage.was = 'here'; sessionStorage.was = 'here'; window.name = 'here';
        const open = indexedDB.open('past');
        open.onupgradeneeded = () => open.result.createObjectStore('was');
        open.onerror = () => show('failed');
        open.onsuccess = () => {
            const store = open.result.transaction('was', 'readwrite').objectStore('was'), get = store.get(1);
            get.onsuccess = () => { show(get.result ?? ''); store.put('here', 1); };
        };
        </script></body>
        """)
        let sites = ["http://127.0.0.1", "http://localhost"].map { s.url.replacingOccurrences(of: "http://127.0.0.1", with: $0) }
        for n in 0..<5 {
            let said = try await WebPages.read("\(sites[n % 2])/page", search: "", parts: "", room: 6_000)
            #expect(said.contains("Cookies: Store: Session: Name: Base: ."), "page \(n + 1): \(said.suffix(400))")
        }
        withExtendedLifetime(s) {}
        #expect(!UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.contains { $0.subviews.contains { $0 is WKWebView } })
    }
    /// Views wait for the next page only while the app is in front and the phone has memory to spare. Neither warning stops a read.
    @Test func aReadAfterAWarningIsRead() async throws {
        let s = try site("<body><div id=root></div><script>setTimeout(() => root.textContent = 'Drawn late. '.repeat(30), 300)</script></body>")
        for warning in [UIApplication.didReceiveMemoryWarningNotification, UIApplication.didEnterBackgroundNotification, nil] {
            #expect(try await read(s).contains("Drawn late."), "\(warning?.rawValue ?? "none")")
            if let warning { NotificationCenter.default.post(name: warning, object: nil) }
        }
    }
    /// A script that never lets go holds the process of the page, and WebKit answers nothing. The reading ends with a fault in time.
    @Test func aPageThatHoldsWebKitIsLeftInTime() async throws {
        let s = try site("<body><div id=root></div><script>for (;;) {}</script></body>"), start = ContinuousClock.now
        let said = try await done("A page that holds WebKit", within: .seconds(60)) { () async -> String in
            do { return try await self.read(s) } catch { return error.told("") }
        }
        #expect(said == DrawnPage.stalled.errorDescription && ContinuousClock.now - start < .seconds(45), "\(said.suffix(200))")
    }
}
