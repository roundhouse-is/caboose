import Foundation
import Testing
@testable import Caboose

/// Takes the certificate of the stand-in, which no phone trusts.
private final class Trusting: NSObject, URLSessionDelegate {
    func urlSession(_ s: URLSession, didReceive c: URLAuthenticationChallenge) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        guard let t = c.protectionSpace.serverTrust else { return (.performDefaultHandling, nil) }
        return (.useCredential, URLCredential(trust: t))
    }
}

/// A request that saves or costs something, sent on more than once.
@MainActor struct RedirectChainTests {
    /// Made for these tests alone, with the password "stand-in".
    private static let certificate = "MIIDggIBAzCCA0AGCSqGSIb3DQEHAaCCAzEEggMtMIIDKTCCAh8GCSqGSIb3DQEHBqCCAhAwggIMAgEAMIICBQYJKoZIhvcNAQcBMBwGCiqGSIb3DQEMAQYwDgQIWDsYNUP0p3MCAggAgIIB2Lioet897RfwLEkfygO00JB2E7uOhm6XuPrPIpSYzhBHyL25UZC8NHYxWXiMDXZd7WR0G89q1boq4iv9pu1yWX1/gTprhh+vYmi81Iy24WwTIxDx8nVcEkc7EbD4TZf9sFp61vLRboAnOwj2/BTFqQIc/sZ4ii0OUx72Gg0+1SpfMY5nsZTqJdPDErj37i+DotZKiSuyprBivEwBTloPv+nZjRrgEvSx9kbxC3fdRUuDICKqZPWGkoz56r+aqs1nmITID5KIzv51ClFmRBSxz7zWs7TTQ1NWpKgGX6SJJx94Xf8ECUGAYYmBkASh54KCPyPQoAfgUaj+jsAqaN18aP4IdWnlBf/Ld6FSILh0sJGYO+CeuoOOXlxNzQ5b5bggz2IYtGOw0hmWgXjY1iKlo1La5b99k1L/4jSva/uviZdDkngj9zDAXL0Fc51QhIGAPvTvt/YvLOKJ4NCXvWW7yscfAImharwhVAw3Bz+sQyVQllRhqam+Mt6s1qkLl/2RYbHHdtTm2KDpYgbWH/Q7ze3KXW7TyX1WHmbw0FJ/Cu7UwDUVZ80Ln7Q8A8xyrqmKIcsa+GqUwSG3Yb5/2+qx6Mbrc3Tg8JKFkL2/ImKRptSXUlIvTR5bPkcwggECBgkqhkiG9w0BBwGggfQEgfEwge4wgesGCyqGSIb3DQEMCgECoIG0MIGxMBwGCiqGSIb3DQEMAQMwDgQIepktautpA9ECAggABIGQVnyQiV+ohe2f+0uMsW0VhmxFcs2BiKOFBD48V+tHyi7GvMNfrwvWvO3YN0UlCg6+TOnGw758IDdyxMlSCCe6w7SyBV67iiVWj0DTtTTCTRzccuZf/vA8OTijrjVt274m9qU3vKDIQv1wJNTmGrLSS+yoGqpvpYmVFbzN1YfP2PWLKOx9s/5Vh/SkPZl3N7CfMSUwIwYJKoZIhvcNAQkVMRYEFLfpNxijWHXymiShZ1pI43esx5jrMDkwITAJBgUrDgMCGgUABBSpaNGgl7ZBLommAJZ7Gul5z67N8AQQAnzVmVT1FNvva25EObLnQQICCAA="
    private let http: StandIn, https: StandIn, session: URLSession

    init() throws {
        var found: CFArray?
        let data = try #require(Data(base64Encoded: Self.certificate))
        #expect(SecPKCS12Import(data as CFData, [kSecImportExportPassphrase: "stand-in"] as CFDictionary, &found) == errSecSuccess)
        let first = try #require((found as? [[CFString: Any]])?.first?[kSecImportItemIdentity])
        http = try StandIn(); https = try StandIn(tls: first as! SecIdentity)
        session = URLSession(configuration: .ephemeral, delegate: Trusting(), delegateQueue: nil)
    }
    private func leads(_ s: StandIn, _ path: String, _ code: Int, to: String) { s.on(path) { _ in var r = StandIn.Reply.json(code, ""); r.headers["Location"] = to; return r } }
    /// Sends one that saves, and gives the code of the answer that came of it.
    private func save(_ strict: Bool) async throws -> Int? {
        var r = URLRequest(url: try #require(URL(string: http.url + "/memories")))
        r.httpMethod = "POST"; r.httpBody = Data(body.utf8); r.setValue("Bearer k", forHTTPHeaderField: "Authorization")
        return (try await session.data(for: r, hops: strict ? SameHost.rule : SameHost.loose).1 as? HTTPURLResponse)?.statusCode
    }
    private let body = #"{"text":"The rope came on Monday."}"#
    private var posts: [StandIn.Request] { https.requests.filter { $0.method == "POST" } }

    @Test(arguments: [301, 302], [true, false]) func aPostGoesFromHttpToHttpsOnceAndNotFurther(code: Int, strict: Bool) async throws {
        leads(http, "/memories", code, to: https.url + "/memories"); leads(https, "/memories", code, to: https.url + "/there")
        #expect(try await save(strict) == code)
        #expect(posts.map(\.path) == ["/memories"] && posts.first?.body == body && posts.first?.headers["authorization"] == "Bearer k")
        #expect(https.requests.count == 1 && http.requests.count == 1)
    }

    @Test(arguments: [301, 302], [true, false]) func whatWasSavedIsNotSentAgainAfterTheAnswerMoved(code: Int, strict: Bool) async throws {
        leads(http, "/memories", 303, to: https.url + "/memories/7"); leads(https, "/memories/7", code, to: https.url + "/there")
        https.on("/there") { _ in .json(200, "{}") }
        #expect(try await save(strict) == 200)
        #expect(posts.isEmpty && http.requests.count == 1, "\(posts.map(\.path))")
        #expect(https.requests.map(\.method) == ["GET", "GET"] && https.requests.last?.headers["authorization"] == "Bearer k")
    }

    /// These codes keep the POST by themselves, and a chain can mix them.
    @Test(arguments: [(307, 307), (308, 302), (301, 308)], [true, false]) func noChainSendsAPostTwiceMore(codes: (Int, Int), strict: Bool) async throws {
        leads(http, "/memories", codes.0, to: https.url + "/memories"); leads(https, "/memories", codes.1, to: https.url + "/there")
        #expect(try await save(strict) == codes.1)
        #expect(posts.map(\.path) == ["/memories"] && posts.first?.body == body)
    }

    @Test func aKeyDoesNotFollowAChainToAnotherHost() async throws {
        let away = try StandIn(), there = away.url.replacingOccurrences(of: "127.0.0.1", with: "localhost")
        leads(http, "/memories", 303, to: there + "/a"); leads(away, "/a", 302, to: there + "/b")
        away.on("/b") { _ in .json(200, "{}") }
        #expect(try await save(false) == 200)
        #expect(away.requests.map(\.path) == ["/a", "/b"] && away.requests.allSatisfy { $0.headers["authorization"] == nil })
    }

    /// Red while one task followed the first redirect and was refused the second: in some of these chains URLSession then gave neither an answer
    /// nor an error, and the app stopped.
    @Test func aChainThatStopsAlwaysHasItsAnswer() async throws {
        let away = "http://localhost:9/there"
        leads(http, "/one", 302, to: "/two"); leads(http, "/two", 302, to: away)
        let r = URLRequest(url: try #require(URL(string: http.url + "/one")))
        for _ in 0..<100 {
            let s = URLSession(configuration: .ephemeral)
            defer { s.invalidateAndCancel() }
            #expect((try await s.data(for: r, hops: SameHost.rule).1 as? HTTPURLResponse)?.statusCode == 302)
            let (bytes, answer) = try await s.bytes(for: r, hops: SameHost.rule)
            bytes.task.cancel()
            #expect((answer as? HTTPURLResponse)?.statusCode == 302 && answer.url?.path() == "/two")
        }
        #expect(http.requests.count == 400)
    }

    /// The ways of the app that read an answer by themselves.
    @Test func speechAndTheMailSettingsStopWhereTheyMust() async throws {
        let sound = Data(count: 4_800)
        leads(http, "/v1/audio/speech", 307, to: "/v2/speech"); http.on("/v2/speech") { _ in StandIn.Reply(type: "audio/pcm", pieces: [sound]) }
        #expect(try await Server(url: http.url, key: "k").speech("The rope came.", model: "m", voice: "").pcm == sound)
        #expect(http.requests.last?.method == "POST" && http.requests.last?.body.contains("The rope came.") == true && http.requests.last?.headers["authorization"] == "Bearer k")
        http.on("/v2/speech") { _ in var r = StandIn.Reply.json(307, ""); r.headers["Location"] = "http://localhost:9/v1/audio/speech"; return r }
        for _ in 0..<20 {
            let e = await #expect(throws: ServerError.self) { _ = try await Server(url: http.url, key: "k").speech("The rope came.", model: "m", voice: "") }
            #expect(e?.message.contains("http://localhost:9") == true, "\(e?.message ?? "")")
        }
        leads(http, "/mail", 302, to: "/mail2"); leads(http, "/mail2", 302, to: "http://plain.example/mail")
        let from = try #require(URL(string: http.url + "/mail"))
        for _ in 0..<20 { #expect(await MailLookup.autoconfig("example.org", urls: [from], allowLocalHttp: true) == nil) }
        #expect(http.requests.count { $0.path == "/mail2" } == 20)
    }

    /// A chain that never comes to its end, 0.4 seconds a step, for a session that waits a second.
    private func slow() throws -> (URLSession, URLRequest) {
        http.on("/slow") { _ in Thread.sleep(forTimeInterval: 0.4); var r = StandIn.Reply.json(302, ""); r.headers["Location"] = "/slow"; return r }
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 1
        return (URLSession(configuration: c), URLRequest(url: try #require(URL(string: http.url + "/slow"))))
    }
    /// Red while the limit began again at each redirect: then the chain went on to the 21st request.
    @Test func aChainOfSlowRedirectsHasTheTimeOfOneRequest() async throws {
        let (s, r) = try slow()
        #expect(await #expect(throws: URLError.self) { _ = try await s.data(for: r, hops: SameHost.rule) }?.code == .timedOut)
        #expect(http.requests.count <= 3)
    }
    @Test func aStreamAfterSlowRedirectsHasTheTimeOfOneRequest() async throws {
        let (s, r) = try slow()
        #expect(await #expect(throws: URLError.self) { _ = try await s.bytes(for: r, hops: SameHost.rule) }?.code == .timedOut)
        #expect(http.requests.count <= 3)
    }

    /// Red while the time that was left for the chain was also the longest pause of its last answer.
    @Test func theAnswerAfterASlowRedirectMayPauseAsAnyOther() async throws {
        http.on("/a") { _ in Thread.sleep(forTimeInterval: 1.4); var r = StandIn.Reply.json(302, ""); r.headers["Location"] = "/b"; return r }
        http.on("/b") { _ in var r = StandIn.Reply.json(200, "{"); r.pieces.append(Data("}".utf8)); r.gap = 1.2; return r }
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 2
        let s = URLSession(configuration: c), r = URLRequest(url: try #require(URL(string: http.url + "/a")))
        #expect(String(decoding: try await s.data(for: r, hops: SameHost.rule).0, as: UTF8.self) == "{}")
        var text = ""
        for try await line in try await s.bytes(for: r, hops: SameHost.rule).0.lines { text += line }
        #expect(text == "{}")
    }
    /// Red while the time that a body takes to go out counted for the chain, so that a redirect after a long one was a fault.
    @Test func theTimeToSendABodyIsNotThatOfTheChain() async throws {
        func after(_ path: String, _ code: Int, to: String) { http.on(path) { _ in Thread.sleep(forTimeInterval: 1.2); var r = StandIn.Reply.json(code, ""); r.headers["Location"] = to; return r } }
        after("/a", 307, to: "/b"); after("/b", 303, to: "/c"); http.on("/c") { _ in .json(200, "{}") }
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 2
        var r = URLRequest(url: try #require(URL(string: http.url + "/a")))
        r.httpMethod = "POST"; r.httpBody = Data(body.utf8)
        #expect(String(decoding: try await URLSession(configuration: c).data(for: r, hops: SameHost.rule).0, as: UTF8.self) == "{}")
        #expect(http.requests.map(\.method) == ["POST", "POST", "GET"])
    }

    /// Red while the body of a redirect was read to its end, which never comes here.
    @Test func theBodyOfARedirectIsNotWaitedFor() async throws {
        http.on("/a") { _ in var r = StandIn.Reply.forever("moved"); r.code = 302; r.headers["Location"] = "/b"; return r }
        http.on("/b") { _ in .json(200, "{}") }
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForResource = 10
        let s = URLSession(configuration: c), r = URLRequest(url: try #require(URL(string: http.url + "/a")))
        #expect(String(decoding: try await s.data(for: r, hops: SameHost.rule).0, as: UTF8.self) == "{}")
        let (bytes, answer) = try await s.bytes(for: r, hops: SameHost.rule)
        bytes.task.cancel()
        #expect((answer as? HTTPURLResponse)?.statusCode == 200 && http.paths == ["/a", "/b", "/a", "/b"])
    }

    @Test(arguments: [true, false]) func aCancelDuringALaterRequestEndsTheChain(whole: Bool) async throws {
        leads(http, "/a", 302, to: "/b"); http.hold("/b")
        let s = URLSession(configuration: .ephemeral), r = URLRequest(url: try #require(URL(string: http.url + "/a")))
        let ask = Task { if whole { _ = try await s.data(for: r, hops: SameHost.rule) } else { _ = try await s.bytes(for: r, hops: SameHost.rule) } }
        try await until { http.waiting("/b") == 1 }
        ask.cancel()
        #expect(await #expect(throws: URLError.self) { try await ask.value }?.code == .cancelled)
    }

    @Test func aHopKeepsWhatWasAskedAndAChainEnds() throws {
        func ask(_ s: String) throws -> URLRequest { URLRequest(url: try #require(URL(string: s))) }
        func answer(_ s: String, _ code: Int) throws -> HTTPURLResponse {
            let at = try #require(URL(string: s))
            return try #require(HTTPURLResponse(url: at, statusCode: code, httpVersion: nil, headerFields: nil))
        }
        var post = try ask("http://mem.example/a"); post.httpMethod = "POST"; post.httpBody = Data(body.utf8); post.timeoutInterval = 600
        var new = try ask("http://mem.example/b"); new.httpMethod = "POST"
        var hops = Hops(post, SameHost.rule)
        #expect(try hops.goOn(new, answer("http://mem.example/a", 307)))
        #expect(hops.request.url == new.url && hops.request.httpBody == post.httpBody && hops.request.timeoutInterval == 600)
        #expect(try hops.goOn(ask("http://mem.example/done"), answer("http://mem.example/b", 303)))
        #expect(hops.request.httpMethod == "GET" && hops.request.httpBody == nil && hops.request.timeoutInterval == 600)
        #expect(try !hops.goOn(nil, answer("http://mem.example/done", 200)))

        let round = try ask("http://mem.example/round")
        var more = Hops(round, SameHost.rule)
        for _ in 0..<20 { #expect(try more.goOn(round, answer("http://mem.example/round", 302))) }
        #expect(throws: URLError(.httpTooManyRedirects)) { try more.goOn(round, answer("http://mem.example/round", 302)) }
    }

    /// A cookie of one host does not come along to another as a header.
    @Test func aCookieStaysWithItsHost() async throws {
        let away = try StandIn(), there = away.url.replacingOccurrences(of: "127.0.0.1", with: "localhost")
        http.on("/a") { _ in var r = StandIn.Reply.json(302, ""); r.headers["Location"] = "/b"; r.headers["Set-Cookie"] = "s=1; Path=/"; return r }
        leads(http, "/b", 302, to: there + "/c"); away.on("/c") { _ in .json(200, "{}") }
        _ = try await session.data(for: URLRequest(url: try #require(URL(string: http.url + "/a"))), hops: SameHost.loose)
        #expect(http.requests.last?.headers["cookie"] == "s=1" && away.requests.count == 1 && away.requests.first?.headers["cookie"] == nil)
    }
}
