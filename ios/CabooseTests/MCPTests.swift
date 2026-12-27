import Foundation
import Testing
import UIKit
@testable import Caboose

struct JSONReadTests {
    @Test func orderAndNumbersStay() {
        for s in [#"{"b":1,"a":{"z":[1.50,-2,1e3,true,null,"x"]},"c":12345678901234567890}"#, "[]", "{}", #""a\"\\\n""#] { #expect(JSON.parse(s)?.encoded == s) }
        #expect(JSON.parse(" { \"a\" : [ 1 , 2 ] }\n")?.encoded == #"{"a":[1,2]}"#)
        #expect(JSON.parse(#"{"a":1,"b":2,"a":3}"#)?["a"] == .int(3))
    }
    @Test func escapesAreRead() {
        #expect(JSON.parse(#""café 🚂 \ud83d \/""#)?.text == "caf\u{e9} \u{1F682} \u{FFFD} /")
    }
    @Test(arguments: ["", "{", "[1,]", #"{"a"}"#, "tru", "1 2", #""abc"#, "-", "NaN", String(repeating: "[", count: 100_000)]) func whatIsNotJSONIsNil(_ s: String) { #expect(JSON.parse(s) == nil) }
}

/// The cases of McpSessionTest and ServerKeyTest on Android.
@MainActor struct MCPTests {
    private let s: ToolServer
    private let c: MCPClient
    init() throws { s = try ToolServer("one"); c = MCPClient(url: s.url) }
    private func call() async throws -> String { try await c.call("t", .object([])) }
    private func count(_ m: String) -> Int { s.methods.count { $0 == m } }

    @Test func aServerThatLostTheSessionGetsANewOne() async throws {
        #expect(try await call() == "done"); s.session = "s2"; #expect(try await call() == "done")
        #expect(count("initialize") == 2 && count("tools/call") == 3)
    }
    @Test func someServersSayItWithA400() async throws {
        _ = try await call(); s.session = "s2"; s.lost = .json(400, #"{"error":{"message":"Bad Request: No valid session ID provided"}}"#)
        #expect(try await call() == "done")
    }
    @Test func aServerThatKeepsForgettingIsNotAskedForGood() async throws {
        _ = try await call(); s.own = { _, _ in .json(404, "") }
        await #expect(throws: MCPFault("This service answered with an error (404).", 404)) { try await call() }
        #expect(count("tools/call") == 3)
    }
    @Test func everyPageOfALongListIsReadAndARepeatedOneEnds() async throws {
        s.own = { m, r in
            guard m == "tools/list" else { return nil }
            if r.body.contains("p3") { return ToolServer.reply(r, #"{"tools":[{"name":"three"}]}"#) }
            return r.body.contains("p2") ? ToolServer.reply(r, #"{"tools":[{"name":"two"}],"nextCursor":"p3"}"#) : ToolServer.reply(r, #"{"tools":[{"name":"one"}],"nextCursor":"p2"}"#)
        }
        #expect(try await c.tools().map(\.name) == ["one", "two", "three"])
        s.own = { m, r in m == "tools/list" ? ToolServer.reply(r, #"{"tools":[{"name":"one"}],"nextCursor":"same"}"#) : nil }
        #expect(try await (1...2).contains(c.tools().count))
    }
    @Test func aToolKeepsItsTitleItsMarkAndTheOrderOfItsFields() async throws {
        s.tools = [#"{"name":"a","title":"Top","inputSchema":{"type":"object","properties":{"z":{"type":"string"},"a":{"type":"number","maximum":1.50}}}}"#, #"{"name":"b","title":"","annotations":{"title":"Inner","destructiveHint":true}}"#, #"{"name":"c"}"#]
        let t = try await c.tools()
        #expect(t.map(\.title) == ["Top", "Inner", ""] && t.map(\.destructive) == [false, true, false])
        #expect(t[0].schema.encoded == #"{"type":"object","properties":{"z":{"type":"string"},"a":{"type":"number","maximum":1.50}}}"#)
    }
    @Test func anAnswerInAStreamIsTakenWhileItIsStillOpen() async throws {
        s.own = { m, r in
            guard m == "tools/call", let id = r.body.firstMatch(of: /"id":(\d+)/)?.1 else { return nil }
            return StandIn.Reply(pieces: [StandIn.Reply.event(#"{"jsonrpc":"2.0","method":"notifications/progress"}"#), StandIn.Reply.event(#"{"jsonrpc":"2.0","id":\#(id),"result":{"content":[{"type":"text","text":"streamed"},{"type":"image"}]}}"#), Data(": still here\n\n".utf8)], gap: 1.5)
        }
        let t0 = Date.now
        #expect(try await call() == "streamed\n[A picture came from the service but it is not a picture.]")
        #expect(Date.now.timeIntervalSince(t0) < 2.8)
    }
    @Test func aPictureInAToolAnswerIsKept() async throws {
        let picture = #"{"content":[{"type":"text","text":"snap"},{"type":"image","data":"AQID","mimeType":"image/jpeg"}]}"#
        s.own = { m, r in m == "tools/call" ? ToolServer.reply(r, picture) : nil }
        let r = try await c.callWithPictures("t", .object([]))
        #expect(r.text == "snap" && r.pictures == [Data([1, 2, 3])])
    }
    @Test func aBadOrNotAPictureIsNotKept() async throws {
        let picture = #"{"content":[{"type":"text","text":"snap"},{"type":"image","data":"%%%","mimeType":"image/jpeg"},{"type":"image","data":"AQID","mimeType":"application/pdf"}]}"#
        s.own = { m, r in m == "tools/call" ? ToolServer.reply(r, picture) : nil }
        let r = try await c.callWithPictures("t", .object([]))
        #expect(r.pictures.isEmpty)
        #expect(r.text == "snap\n[A picture came from the service but it cannot be kept.]\n[A picture came from the service but it is not a picture.]")
    }
    /// Android keeps up to 10 MB, so an answer above the 8 MiB of other downloads is read here too. One without an end is not.
    @Test func aLargeAnswerIsReadAndOneWithoutEndIsNot() async throws {
        for (size, reads) in [(12_000_000, true), (25_000_000, false)] {
            let text = String(repeating: "a", count: size)
            s.own = { m, r in m == "tools/call" ? ToolServer.reply(r, #"{"content":[{"type":"text","text":"\#(text)"}]}"#) : nil }
            do { let r = try await c.callWithPictures("t", .object([])); #expect(reads && r.text.utf8.count == size) }
            catch { #expect(!reads && error.localizedDescription.contains("more than Caboose can read at once"), "\(size): \(error)") }
        }
    }

    private func snap() -> String {
        let f = UIGraphicsImageRendererFormat(); f.opaque = true; f.scale = 1
        let i = UIGraphicsImageRenderer(size: CGSize(width: 40, height: 20), format: f).image { UIColor.red.setFill(); $0.fill(CGRect(x: 0, y: 0, width: 40, height: 20)) }
        return i.jpegData(compressionQuality: 0.9)!.base64EncodedString()
    }
    /// A chat with a service whose tool sends `data`, on a chat model that sees or does not.
    private func chat(_ data: String, mime: String = "image/jpeg", sees: Bool, _ replies: StandIn.Reply...) throws -> (ChatModel, StandIn, AppModel, ToolServer) {
        let models = sees ? StandIn.models : StandIn.models.replacingOccurrences(of: #""architecture":{"input_modalities":["text","image"]}"#, with: #""architecture":{"input_modalities":["text"]}"#)
        let web = try StandIn(models: models), tool = try ToolServer("snap")
        replies.forEach { web.add($0) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: web.url, key: "", list: ModelList.parse(Data(models.utf8), url: web.url), chatModel: "auto")
        tool.own = { m, r in m == "tools/call" ? ToolServer.reply(r, #"{"content":[{"type":"text","text":"snap"},{"type":"image","data":"\#(data)","mimeType":"\#(mime)"}]}"#) : nil }
        _ = try a.connections.add(name: "Demo", url: tool.url, key: "")
        a.settings.levels["demo__snap"] = .auto
        return (ChatModel(a), web, a, tool)
    }
    private func sent(_ web: StandIn, _ i: Int) -> [JSON] { JSON.parse(web.chats[i].body)?["messages"]?.items ?? [] }

    @Test func aServicePictureIsSavedAsAChatPictureAndGivenToAModelThatSees() async throws {
        let (c, web, a, tool) = try chat(snap(), sees: true, .call("demo__snap", "{}"), .words("Snap."), .words("Again."))
        c.submit("Show me the picture"); await c.wait()
        let pic = try #require(c.entries.first { $0.kind == .picture }), file = try #require(pic.file)
        #expect(pic.role == .assistant && pic.made?.service == "image/jpeg" && a.store.data(file).flatMap(UIImage.init)?.size.width == 40)
        let first = sent(web, 1), at = try #require(first.lastIndex { $0["role"]?.text == "tool" })
        #expect(first[at]["content"]?.text?.contains("[A picture came from the service: picture-") == true && !first[at].encoded.contains("cannot see"))
        #expect(Prompt.isPictures(first[at + 1]) && first[at + 1].encoded.contains("image_url"))
        c.submit("What else?"); await c.wait()
        // The later turn starts with the bytes of the earlier one, the picture included.
        #expect(Array(sent(web, 2).prefix(first.count)).map(\.encoded) == first.map(\.encoded))
        withExtendedLifetime(tool) {}
    }
    @Test func aServicePictureForAModelThatCannotSeeKeepsItsLine() async throws {
        let (c, web, a, tool) = try chat(snap(), sees: false, .call("demo__snap", "{}"), .words("Snap."), .words("Again."))
        c.submit("Show me the picture"); await c.wait()
        #expect(c.entries.first { $0.kind == .picture }?.file.flatMap(a.store.data) != nil)
        let first = sent(web, 1), result = try #require(first.last)
        #expect(result["role"]?.text == "tool" && result["content"]?.text?.contains("This model cannot see pictures.]") == true)
        #expect(!web.chats[1].body.contains("image_url"))
        c.submit("What else?"); await c.wait()
        #expect(Array(sent(web, 2).prefix(first.count)).map(\.encoded) == first.map(\.encoded))
        withExtendedLifetime(tool) {}
    }
    @Test func aServerThatRefusesTheServicePictureStillAnswers() async throws {
        let (c, web, _, tool) = try chat(snap(), sees: true, .call("demo__snap", "{}"), .json(400, #"{"error":{"message":"bad request"}}"#), .words("Snap."))
        c.submit("Show me the picture"); await c.wait()
        #expect(web.chats.count == 3 && web.chats[1].body.contains("image_url") && !web.chats[2].body.contains("image_url"))
        #expect(c.entries.contains { $0.text == "Snap." } && c.entries.contains { $0.kind == .picture })
        withExtendedLifetime(tool) {}
    }
    @Test func whatIsNoPictureLeavesNoRow() async throws {
        let svg = Data("<svg xmlns='http://www.w3.org/2000/svg'/>".utf8).base64EncodedString()
        let (c, web, _, tool) = try chat(svg, mime: "image/svg+xml", sees: true, .call("demo__snap", "{}"), .words("Snap."))
        c.submit("Show me the picture"); await c.wait()
        #expect(!c.entries.contains { $0.kind == .picture } && !web.chats[1].body.contains("image_url"))
        #expect(sent(web, 1).last?["content"]?.text?.contains(MCPClient.badPicture) == true)
        withExtendedLifetime(tool) {}
    }
    @Test func aToolThatFailsSaysWhy() async throws {
        s.own = { m, r in m == "tools/call" ? ToolServer.reply(r, #"{"isError":true,"content":[{"type":"text","text":"No such page"}]}"#) : nil }
        await #expect(throws: MCPFault("It did not work.", said: "No such page")) { try await call() }
    }
    @Test func callsThatStartTogetherOpenOneSession() async throws {
        let all = (0..<4).map { _ in Task { try await call() } }
        for t in all { _ = try await t.value }
        #expect(count("initialize") == 1)
    }
    @Test func stopEndsACallWhoseAnswerIsStillComing() async throws {
        s.own = { m, r in m == "tools/call" ? StandIn.Reply(type: "application/json", pieces: Array(repeating: Data(" ".utf8), count: 20), gap: 1) : nil }
        let t = Task { try await call() }
        // Its answer has begun: the stand-in sends the head with the reply that counted it.
        try await until { count("tools/call") > 0 }
        let t0 = Date.now
        t.cancel()
        await #expect(throws: CancellationError.self) { try await t.value }
        #expect(Date.now.timeIntervalSince(t0) < 1.5)
    }
    @Test func faultsAreInPlainWords() async {
        await #expect(throws: MCPFault("Nothing answers at this address. Check that it is on.")) { try await MCPClient(url: "http://127.0.0.1:1/mcp").tools() }
        await #expect(throws: MCPFault("The address of this service is not valid.")) { try await MCPClient(url: "example").tools() }
    }

    // MARK: Keys

    @Test func aKeyGoesInItsHeaderAndFollowsNoRedirect() async throws {
        let w = try StandIn()
        w.on("/mcp") { _ in var r = StandIn.Reply.json(307, ""); r.headers["Location"] = "/other"; return r }
        _ = try? await MCPClient(url: w.url + "/mcp", key: ServerKey.store("X-Api-Key", " abc ")).tools()
        #expect(w.paths == ["/mcp"] && w.requests[0].headers["x-api-key"] == "abc" && w.requests[0].headers["authorization"] == nil)
        _ = try? await MCPClient(url: w.url + "/mcp", key: ServerKey.store("", "abc")).tools()
        #expect(Array(w.paths.prefix(3)) == ["/mcp", "/mcp", "/other"] && w.requests[2].headers["authorization"] == "Bearer abc")
    }
    @Test func storedKeysRoundTrip() {
        #expect(ServerKey.of("") == nil && ServerKey.store("", "").isEmpty)
        #expect(ServerKey.of(ServerKey.store("X-Api-Key:", "a: b")) == ServerKey(header: "X-Api-Key", value: "a: b"))
        #expect(ServerKey.of("a:b")?.value == "Bearer a:b")
    }
    @Test func badKeysAreCaughtAndNotRepeated() {
        #expect(ServerKey.problem("", "") == nil && ServerKey.problem("X-Api-Key", "abc") == nil)
        for (h, k) in [("X Api", "secret"), ("Host", "secret"), ("X-Api-Key", ""), ("X-Api-Key", "sec\nret")] { #expect(ServerKey.problem(h, k)?.contains("secret") == false) }
        #expect(!"\(ServerKey(header: "X-Api-Key", value: "secret"))".contains("secret"))
    }
}

/// The cases of McpAuthTest on Android.
@MainActor struct SignInTests {
    private let s: ToolServer, secrets = Secrets(saved: false), c: Connection
    private let clock = Clock()
    final class Clock { var now = Date(timeIntervalSince1970: 1_000_000) }
    init() throws { s = try ToolServer("one"); s.takes = ["Bearer access-2"]; c = Connection(name: "s", url: s.url) }
    private func signIns() -> SignIns { SignIns(secrets, [c.id], now: { [clock] in clock.now }) }
    private func requests(_ path: String) -> [StandIn.Request] { s.web.requests.filter { $0.path == path } }
    private func form(_ r: StandIn.Request) -> [String: String] { Dictionary(URLComponents(string: "?" + r.body)!.queryItems!.map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { a, _ in a }) }
    private func query(_ u: URL) -> [String: String] { Dictionary(URLComponents(url: u, resolvingAgainstBaseURL: false)!.queryItems!.map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { a, _ in a }) }
    private func back(_ u: URL, _ more: String = "", state: String? = nil) -> URL { URL(string: "\(OAuth.redirect)?code=abc&state=\(state ?? query(u)["state"]!)\(more)")! }
    private func signIn(_ a: SignIns, _ access: String = "access-1", _ refresh: String? = "refresh-1", seconds: Int = 3600) async {
        s.grants = [ToolServer.grant(access, refresh, seconds: seconds)]
        #expect(await a.signIn(c) { back($0) } == .done)
    }
    private let dead = StandIn.Reply.json(400, #"{"error":"invalid_grant","error_description":"SECRET"}"#)

    // RFC 7636, appendix B
    @Test func pkceMatchesTheVector() {
        #expect(PKCE.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk") == "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")
        #expect(PKCE.word().wholeMatch(of: /[A-Za-z0-9_-]{43}/) != nil && PKCE.word() != PKCE.word())
    }
    @Test func theChallengeIsRead() {
        let c = OAuth.challenge(#"Bearer realm="mcp", resource_metadata="https://h/.well-known/x", scope="email profile""#)
        #expect(c.metadata == "https://h/.well-known/x" && c.scope == "email profile")
        #expect(OAuth.challenge("Basic realm=x").metadata == nil && OAuth.challenge(nil).scope == nil)
        #expect(OAuth.canonical("HTTPS://Example.com:443/?q=1#x") == "https://example.com" && OAuth.canonical("https://a.example/mcp/") == "https://a.example/mcp/")
    }
    @Test func theWholeWay() async throws {
        let a = signIns()
        var page: URL?
        s.grants = [ToolServer.grant("access-1", "refresh-1")]
        var said = ""
        let done = await a.signIn(c) { page = $0; said = a.status(c.id).detail; return back($0) }
        #expect(done == .done && said == "Waiting for the browser")
        let q = query(try #require(page))
        #expect(page!.absoluteString.hasPrefix(s.web.url + "/as/authorize?") && q["response_type"] == "code" && q["client_id"] == "client-1" && q["redirect_uri"] == "is.roundhouse.caboose:/oauth")
        #expect(q["code_challenge_method"] == "S256" && q["resource"] == s.url && q["scope"] == "read write offline_access")
        let reg = try #require(JSON.parse(requests("/as/register")[0].body))
        #expect(reg["token_endpoint_auth_method"]?.text == "none" && reg["redirect_uris"]?.items == [.string("is.roundhouse.caboose:/oauth")])
        let f = form(requests("/as/token")[0])
        #expect(f["grant_type"] == "authorization_code" && f["code"] == "abc" && f["resource"] == s.url && q["code_challenge"] == PKCE.challenge(f["code_verifier"]!))
        #expect(secrets[c.id].signIn?.access == "access-1" && a.status(c.id).state == .ready && a.signedIn(c.id))
    }
    @Test func aServiceThatBreaksTheRulesIsRefused() async {
        func refused() async -> Bool { if case .failed = await signIns().signIn(c, browser: { _ in Issue.record("no page is opened"); throw CancellationError() }) { true } else { false } }
        s.s256 = false
        #expect(await refused())
        s.s256 = true; s.resource = "https://elsewhere.example/mcp"
        #expect(await refused())
    }
    @Test func withoutRegistrationTheUserGivesAClientId() async {
        s.registers = false
        let a = signIns()
        #expect(await a.signIn(c) { $0 } == .needsClient(""))
        s.grants = [ToolServer.grant("access-1", nil)]
        var id: String?
        let done = await a.signIn(c, client: " mine ") { id = query($0)["client_id"]; return back($0) }
        #expect(done == .done && id == "mine")
    }
    @Test func aReplyThatIsNotOursIsNotExchanged() async {
        let a = signIns()
        for reply in [{ back($0, state: "forged") }, { back($0, "&iss=https%3A%2F%2Fother.example") }, { _ in URL(string: "\(OAuth.redirect)?error=access_denied")! }] as [(URL) -> URL] {
            guard case .failed = await a.signIn(c, browser: { reply($0) }) else { Issue.record("taken"); return }
        }
        #expect(await a.signIn(c) { _ in throw CancellationError() } == .failed("Sign-in was cancelled."))
        #expect(requests("/as/token").isEmpty && secrets[c.id].signIn == nil && requests("/as/register").count == 4)
    }
    @Test func itIsRenewedBeforeItEndsAndTheTokenRotates() async throws {
        let a = signIns()
        await signIn(a, seconds: 120)
        let token = a.bearer(c.id).token
        #expect(try await token(nil) == "access-1")
        clock.now += 100
        s.grants = [ToolServer.grant("access-2", "refresh-2")]
        #expect(try await token(nil) == "access-2")
        clock.now += 4_000
        s.grants = [ToolServer.grant("access-3", nil)]
        #expect(try await token(nil) == "access-3")
        #expect(requests("/as/token").dropFirst().map { form($0)["refresh_token"] } == ["refresh-1", "refresh-2"])
        #expect(secrets[c.id].signIn?.refresh == "refresh-2", "a service that sends none keeps the old one")
    }
    @Test func requestsThatComeTogetherRenewOnce() async throws {
        let a = signIns()
        await signIn(a, seconds: 10); clock.now += 100
        s.grants = [ToolServer.grant("access-2", "refresh-2")]
        let all = (0..<5).map { _ in Task { try await a.bearer(c.id).token(nil) } }
        for t in all { #expect(try await t.value == "access-2") }
        #expect(requests("/as/token").count == 2)
    }
    @Test func aSignInThatEndedIsSaidUntilItIsBackOrClosed() async {
        func lose(_ a: SignIns) async {
            clock.now += 100; s.grants = [dead]
            await #expect(throws: MCPFault.signIn) { _ = try await a.bearer(c.id).token(nil) }
            a.report(c.id, MCPFault.signIn)
        }
        let a = signIns()
        await signIn(a, seconds: 10); #expect(a.lost.isEmpty)
        await lose(a)
        #expect(a.lost == [c.id] && a.needsSignIn(c.id) && a.status(c.id).detail == SignIns.ended && secrets[c.id].signIn?.valid == false)
        #expect(signIns().lost == [c.id], "still said after a restart")
        await signIn(a, seconds: 10); #expect(a.lost.isEmpty)
        await lose(a); a.dismiss(c.id)
        #expect(a.lost.isEmpty && a.needsSignIn(c.id) && signIns().lost.isEmpty && signIns().needsSignIn(c.id))
        await signIn(a, seconds: 10); await lose(a); #expect(a.lost == [c.id], "a new end is said again")
        a.signOut(c.id); a.report(c.id, MCPFault.signIn)
        #expect(a.lost.isEmpty && secrets[c.id].signIn == nil)
        #expect(requests("/as/register").count == 1, "a registration is used again")
    }
    @Test func aServiceThatForgotTheAppRegistersItAgain() async {
        let a = signIns()
        await signIn(a, seconds: 10); clock.now += 100
        s.grants = [.json(401, #"{"error":"invalid_client"}"#)]
        await #expect(throws: MCPFault.signIn) { _ = try await a.bearer(c.id).token(nil) }
        await signIn(a)
        #expect(requests("/as/register").count == 2)
    }
    @Test func aServiceThatIsDownForAMomentChangesNothing() async throws {
        let a = signIns()
        await signIn(a, seconds: 90); clock.now += 40
        s.grants = [.json(503, "")]
        #expect(try await a.bearer(c.id).token(nil) == "access-1")
        #expect(a.status(c.id).state == .partial && secrets[c.id].signIn?.refresh == "refresh-1")
    }
    @Test func a401IsAnsweredWithOneNewTokenAndOneMoreTry() async throws {
        let a = signIns()
        await signIn(a)
        let before = requests("/mcp").count
        s.grants = [ToolServer.grant("access-2", "refresh-2")]
        #expect(try await MCPClient(url: s.url, bearer: a.bearer(c.id)).tools().count == 1)
        #expect(requests("/mcp").dropFirst(before).prefix(2).map { $0.headers["authorization"] } == ["Bearer access-1", "Bearer access-2"])
        s.takes = []; s.grants = [ToolServer.grant("access-3", "refresh-3")]
        let then = requests("/mcp").count
        await #expect(throws: MCPFault.signIn) { try await MCPClient(url: s.url, bearer: a.bearer(c.id)).tools() }
        #expect(requests("/mcp").count - then == 2 && a.needsSignIn(c.id))
    }
    @Test func aBadHourOfTheServiceKeepsWhatRenewsTheSignIn() async throws {
        let a = signIns()
        s.takes = []; await signIn(a)
        s.grants = [ToolServer.grant("access-2", "refresh-2")]
        do { _ = try await MCPClient(url: s.url, bearer: a.bearer(c.id)).tools(); Issue.record("taken") } catch { a.report(c.id, error) }
        #expect(secrets[c.id].signIn?.refresh == "refresh-2" && secrets[c.id].signIn?.access == "")
        #expect(a.signedIn(c.id) && a.needsSignIn(c.id) && a.lost == [c.id], "so the page offers to try again")
        #expect(!signIns().needsSignIn(c.id), "a restart tries by itself")
        s.takes = ["Bearer access-3"]; s.grants = [ToolServer.grant("access-3", "refresh-3")]
        _ = try await MCPClient(url: s.url, bearer: a.bearer(c.id)).tools(); a.report(c.id, nil)
        #expect(!a.needsSignIn(c.id) && a.lost.isEmpty)
    }
    @Test func secretsAreInNoWords() async {
        let one = SignIn(resource: "r", issuer: "i", authorize: "a", token: "t", client: "c", clientSecret: "SECRET", access: "SECRET", refresh: "SECRET")
        #expect(!"\(one)".contains("SECRET"))
        let a = signIns()
        await signIn(a, "SECRET", "SECRET", seconds: 10); clock.now += 100; s.grants = [dead]
        var said = ""
        do { _ = try await a.bearer(c.id).token(nil) } catch { said = error.localizedDescription }
        #expect(!(said + a.status(c.id).detail).contains("SECRET"))
    }
}
