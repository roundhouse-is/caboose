import AuthenticationServices
import Foundation
import Testing
@testable import Caboose

private final class ServerFaultsBundle {}

/// What each answer of a server means, from the table that the Android app reads too.
@MainActor struct ServerFaultsTests {
    private let web: StandIn, table: JSON

    init() throws {
        web = try StandIn()
        let url = try #require(Bundle(for: ServerFaultsBundle.self).url(forResource: "server-faults", withExtension: "json"))
        table = try #require(JSON.parse(String(decoding: Data(contentsOf: url), as: UTF8.self)))
    }
    private func rows(_ of: String) throws -> [JSON] { let r = try #require(table[of]?.items); #expect(!r.isEmpty); return r }
    /// Every one of `paths` gives this answer.
    private func says(_ code: Int, _ body: String = "", at paths: String...) { for p in paths { web.on(p) { _ in .json(code, body) } } }
    private func code(_ r: JSON) throws -> Int { try #require(r["code"]?.count) }

    @Test func aCalendar() async throws {
        for r in try rows("calendar") {
            says(try code(r), at: "/home/work/")
            let cal = RemoteCalendar(id: "work", name: "Work", href: web.url + "/home/work/")
            let e = await #expect(throws: CalDavFault.self) { _ = try await CalDavClient().events(calendar: cal, from: .now, to: .now + 60, user: "alex", password: "pw") }
            #expect(e?.message == r["line"]?.text && e?.refused == r["auth"]?.flag, "\(r.encoded)")
        }
    }

    @Test func aPlaceWhereACalendarCouldBe() async throws {
        for r in try rows("discovery") {
            says(try code(r), "<html></html>", at: "/.well-known/caldav")
            let guessed = r["guessed"]?.flag == true
            let e = await #expect(throws: CalDavFault.self) { _ = try await CalDavClient().discover(base: web.url, user: "alex", password: "pw", guessed: guessed) }
            #expect(e?.refused == r["auth"]?.flag && e?.none == r["none"]?.flag, "\(r["name"]?.text ?? "")")
        }
    }

    @Test func aCalendarLink() async throws {
        for r in try rows("link") {
            says(try code(r), at: "/share/family.ics")
            let e = await #expect(throws: CalDavFault.self) { _ = try await CalDavClient().fetchIcs(url: web.url + "/share/family.ics") }
            #expect(e?.message == r["line"]?.text && e?.refused == r["gone"]?.flag, "\(r.encoded)")
        }
    }

    @Test func aModelServer() async throws {
        for r in try rows("model") {
            says(try code(r), r["answer"]?.text ?? "", at: "/v1/audio/speech", "/v1/chat/completions")
            let server = Server(url: web.url, key: "k"), auth = r["auth"]?.flag == true
            let e = await #expect(throws: ServerError.self) { _ = try await server.speech("hi", model: "m", voice: "v") }
            #expect(e?.message == r["line"]?.text && (e?.code == 401) == auth, "\(r.encoded)")
            #expect(await server.probe("m") == (auth ? .refused : .failed), "\(r.encoded)")
        }
    }

    @Test func aLookAtAModelServer() async throws {
        for r in try rows("look") {
            says(try code(r), r["answer"]?.text ?? "", at: "/v1/models")
            let want: Checked = switch r["found"]?.text {
            case "refused": .refused
            case "not_allowed": .notAllowed(r["said"]?.text ?? "", key: r["names_key"]?.flag == true)
            case "needs_key": .needsKey
            default: .shut
            }
            #expect(await Server(url: web.url, key: r["key"]?.text ?? "").look() == want, "\(r.encoded)")
        }
    }

    /// The look that nobody asked for, when the app comes to the front.
    @Test func aRefusedKeyKeepsTheWordsOfTheServer() async throws {
        let app = AppModel(store: try .temporary(), defaults: try #require(UserDefaults(suiteName: UUID().uuidString)), secrets: Secrets(saved: false))
        try app.connect(url: web.url, key: "k", list: nil, chatModel: nil)
        says(403, #"{"error":{"code":"invalid_api_key","message":"This key ended on Monday."}}"#, at: "/v1/models")
        await app.refresh(quiet: true)
        #expect(app.link == .refused && app.keyTrouble.hasSuffix(" It said: This key ended on Monday."), "\(app.keyTrouble)")
        #expect(app.status(app.settings.main).words.hasPrefix("Refused its key. It said: This key ended on Monday."))
        says(401, at: "/v1/models"); await app.refresh(quiet: true)
        #expect(app.link == .refused && !app.keyTrouble.contains("It said"))
    }

    @Test func aSearchService() throws {
        for r in try rows("search") {
            let kind = try #require(SearchKind(rawValue: r["kind"]?.text ?? "")), auth = r["auth"]?.flag == true
            let e = try #require(SearchProvider.statusFault(kind, try code(r), retryHeader: nil, body: "", hasKey: r["key"]?.flag == true))
            #expect(e.why == r["why"]?.text && e.refused == auth && (e.kind == .keyRefused) == auth, "\(r.encoded)")
        }
    }

    @Test func aRefusalThatNamesTheKey() throws {
        for r in try rows("key_reasons") {
            let answer = r["answer"]?.text ?? "", key = r["key"]?.flag == true
            #expect(KeyReason.named(answer) == key, "\(r.encoded)")
            let e = try #require(SearchProvider.statusFault(.brave, 403, retryHeader: nil, body: answer, hasKey: true))
            #expect((e.refused && e.kind == .keyRefused) == key, "\(r.encoded)")
            let said = Reason.quote(ServerError.refused(403, body: Data(answer.utf8)).said)
            #expect(said.isEmpty || e.why + "." == "\(key ? "it did not accept the key" : "it did not allow the search").\(said)", "\(e.why)")
            #expect(SearchProvider.statusFault(.tavily, 403, retryHeader: nil, body: answer, hasKey: false)?.kind == .turnedAway)
        }
    }

    @Test func anAddressThatMoved() throws {
        for r in try rows("moved") {
            let asked = try #require(URL(string: r["asked"]?.text ?? "")), to = r["to"]?.text ?? ""
            let a = try #require(HTTPURLResponse(url: asked, statusCode: 301, httpVersion: nil, headerFields: to.isEmpty ? [:] : ["Location": to]))
            #expect(SameHost.elsewhere(a, base: r["base"]?.text ?? "") ?? "" == r["enter"]?.text, "\(r.encoded)")
        }
    }

    /// Red while a way that was not followed at the same address was only "Server error 307".
    @Test func aWayThatStoppedNamesTheAddress() async throws {
        for r in try rows("stopped") {
            let asked = try #require(URL(string: r["asked"]?.text ?? "")), to = r["to"]?.text ?? ""
            let a = try #require(HTTPURLResponse(url: asked, statusCode: 307, httpVersion: nil, headerFields: to.isEmpty ? [:] : ["Location": to]))
            #expect(SameHost.sentOn(a, base: r["base"]?.text ?? "") ?? "" == r["says"]?.text, "\(r.encoded)")
        }
        for (p, to) in [("/v1/chat/completions", "/one"), ("/one", "/two")] { web.on(p) { _ in var r = StandIn.Reply.json(307, ""); r.headers["Location"] = to; return r } }
        #expect(await Server(url: web.url, key: "").test("m") == "The server sends Caboose on to \(web.url)/two and gives no answer. Its settings need a look.")
    }

    @Test func memAndASearchServerSayWhereTheySendUs() async throws {
        let other = try StandIn(), away = other.url.replacingOccurrences(of: "127.0.0.1", with: "localhost")
        for p in ["/health", "/search"] { web.on(p) { _ in var r = StandIn.Reply.json(301, ""); r.headers["Location"] = away + p; return r } }
        let mem = await #expect(throws: MemFault.self) { try await MemClient(url: web.url, key: "k", space: "").check() }
        #expect(mem?.words.contains(away + ".") == true)
        let search = await #expect(throws: SearchFault.self) { _ = try await SearchProvider(.searxng, url: web.url, key: "k").hits("tides") }
        #expect(search?.why.contains(away + ".") == true && search?.refused == false)
        #expect(other.requests.isEmpty)
    }

    @Test func aKeyGoesFromHttpToHttpsOfItsHostAndNeverBack() throws {
        func ask(_ s: String) throws -> URLRequest { URLRequest(url: try #require(URL(string: s))) }
        var was = try ask("http://search.example/search"); was.setValue("Bearer k", forHTTPHeaderField: "Authorization")
        #expect(SameHost.next(was, try ask("https://search.example/search"))?.value(forHTTPHeaderField: "Authorization") == "Bearer k")
        #expect(SameHost.next(was, try ask("https://www.search.example/search")) == nil)
        was.url = URL(string: "https://search.example/search")
        #expect(SameHost.next(was, try ask("http://search.example/search")) == nil)
    }

    /// Red while a POST went on as a GET, whose answer looked like success.
    @Test func aPostStaysAPostOrIsNotSentOn() async throws {
        let other = try StandIn(), away = other.url.replacingOccurrences(of: "127.0.0.1", with: "localhost")
        for code in [301, 302] {
            for p in ["/memories", "/v1/chat/completions"] { web.on(p) { _ in var r = StandIn.Reply.json(code, ""); r.headers["Location"] = away + p; return r } }
            let mem = await #expect(throws: MemFault.self) { try await MemClient(url: web.url, key: "", space: "").save("The rope came on Monday.") }
            #expect(mem?.words.contains(away + ".") == true)
            #expect(await Server(url: web.url, key: "").test("m") == "The server sends Caboose on to \(away). If that is its address now, enter it in Settings.")
        }
        #expect(other.requests.isEmpty)
        var post = URLRequest(url: try #require(URL(string: "http://mem.example/memories")))
        post.httpMethod = "POST"; post.httpBody = Data("{}".utf8); post.setValue("k", forHTTPHeaderField: "X-NMEM-API-Key")
        func get(_ s: String) throws -> URLRequest { URLRequest(url: try #require(URL(string: s))) }
        // The task keeps the body, which the delegate needs.
        let was = URLSession.shared.dataTask(with: post).originalRequest
        for code in [301, 302] {
            let again = SameHost.next(was, try get("https://mem.example/memories"), code, strict: false)
            #expect(again?.httpMethod == "POST" && again?.httpBody == post.httpBody && again?.url?.scheme == "https" && again?.value(forHTTPHeaderField: "X-NMEM-API-Key") == "k")
            for to in ["https://www.mem.example/memories", "http://mem.example/memories/"] { #expect(SameHost.next(was, try get(to), code, strict: false) == nil, "\(to)") }
        }
        #expect(SameHost.next(was, try get("http://mem.example/done"), 303)?.httpMethod == "GET", "a 303 asks for a GET")
        #expect(SameHost.next(try get("http://mem.example/a"), try get("http://mem.example/there"), 301) != nil)
    }

    /// Red while a 307 or 308 took the conversation to the other host.
    @Test func aConversationDoesNotLeaveItsHost() async throws {
        let other = try StandIn(), away = other.url.replacingOccurrences(of: "127.0.0.1", with: "localhost"), path = "/v1/chat/completions"
        other.on(path) { _ in .json(200, "{}") }
        for code in [307, 308] {
            web.on(path) { _ in var r = StandIn.Reply.json(code, ""); r.headers["Location"] = away + path; return r }
            #expect(await Server(url: web.url, key: "").test("m") == "The server sends Caboose on to \(away). If that is its address now, enter it in Settings.")
        }
        #expect(other.requests.isEmpty && web.requests.filter { $0.path == path }.count == 2)
        func post(_ s: String) throws -> URLRequest { var r = URLRequest(url: try #require(URL(string: s))); r.httpMethod = "POST"; r.httpBody = Data("{}".utf8); return r }
        let was = try post("http://mem.example/memories")
        for to in ["https://mem.example/memories", "http://mem.example/there"] { #expect(SameHost.next(was, try post(to), 307, strict: false) != nil, "\(to)") }
        #expect(SameHost.next(was, try post("https://www.mem.example/memories"), 307, strict: false) == nil)
        #expect(SameHost.next(try post("https://mem.example/memories"), try post("http://mem.example/memories"), 307, strict: false) == nil, "never back to http")
        let get = URLRequest(url: try #require(URL(string: "https://other.example/")))
        #expect(SameHost.next(URLRequest(url: try #require(URL(string: "http://mem.example/a"))), get, 307, strict: false) != nil, "a question without a body goes on")
    }

    @Test func aFaultOfMemIsNotCalledSilence() {
        #expect(MemFault.of(403).shown == "Mem does not allow this." && MemFault.of(500).shown == "Mem has a fault (500)." && MemFault.away.shown == "Mem did not answer." && MemFault.of(401).shown == "Mem refused the key.")
    }

    @Test func memSaysWhatItAnswered() async throws {
        let app = AppModel(store: try .temporary(), defaults: try #require(UserDefaults(suiteName: UUID().uuidString)), secrets: Secrets(saved: false))
        app.settings.mem = MemSettings(on: true, url: web.url)
        for r in try rows("mem") {
            says(try code(r), at: "/health"); let auth = r["auth"]?.flag == true, line = r["line"]?.text ?? ""
            let e = await #expect(throws: MemFault.self) { try await MemClient(url: web.url, key: "k", space: "").check() }
            #expect(e?.words == line && (e?.kind == .refused) == auth, "\(r.encoded)")
            await app.mem.look()
            #expect(app.mem.status == (auth ? .refused : .unreachable) && app.mem.shown.line == line, "\(r.encoded)")
        }
    }

    @Test func aSignInPageThatDidNotOpenIsNoCancel() async throws {
        let closed = ASWebAuthenticationSessionError(.canceledLogin), stuck = ASWebAuthenticationSessionError(.presentationContextInvalid)
        #expect(SignInPage.words(closed) == "Sign-in was cancelled." && SignInPage.words(CancellationError()) == "Sign-in was cancelled.")
        #expect(SignInPage.words(stuck) == SignInPage.shut && SignInPage.words(URLError(.notConnectedToInternet)) == SignInPage.shut)
        let s = try ToolServer("one"), c = Connection(name: "s", url: s.url), a = SignIns(Secrets(saved: false), [c.id])
        s.takes = []
        #expect(await a.signIn(c) { _ in throw stuck } == .failed(SignInPage.shut))
        #expect(await a.signIn(c) { _ in throw closed } == .failed("Sign-in was cancelled."))
    }

    @Test func aBackupThatWasCutShortIsNotBlamedOnThePassphraseAlone() async throws {
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let f = dir.appending(path: "cut.cbk")
        try (Data("CBK1".utf8) + Data(0..<100)).write(to: f)
        let e = await #expect(throws: ToolFault.self) { _ = try await BackupFile.open(f, pass: "a good passphrase", to: dir) }
        #expect(e?.localizedDescription == "That passphrase does not open this backup, or the file is damaged.")
    }
}
