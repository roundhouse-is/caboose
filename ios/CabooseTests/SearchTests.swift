import Foundation
import Testing
@testable import Caboose

/// The cases of SearchProvidersTest and SearchCheckTest on Android.
@MainActor struct SearchTests {
    private func ask(_ k: SearchKind, _ body: String, code: Int = 200, key: String = "k-1") async throws -> (hits: [WebHit], request: StandIn.Request) {
        let s = try StandIn()
        for p in ["/base/search", "/base/search/web"] { s.on(p) { _ in .json(code, body) } }
        let hits = try await SearchProvider(k, url: s.url + "/base/", key: key).hits(" heat pump ")
        return (hits, try #require(s.requests.first))
    }
    private func why(_ k: SearchKind, _ code: Int = 200, _ body: String = "{}", key: String = "k-1") async -> String {
        do { _ = try await ask(k, body, code: code, key: key); return "" } catch { return error.localizedDescription }
    }

    @Test func kagi() async throws {
        let r = try await ask(.kagi, #"{"meta":{},"data":{"search":[{"url":"https://a.example/1","title":"A","snippet":"<strong>Heat</strong> pumps, today&#39;s"},{"url":"","title":"No address"}],"news":[{"url":"https://n.example"}]}}"#)
        #expect(r.hits == [WebHit(title: "A", url: "https://a.example/1", snippet: "Heat pumps, today's", date: "", service: "Kagi")])
        #expect(r.request.method == "POST" && r.request.path == "/base/search" && r.request.headers["authorization"] == "Bearer k-1" && r.request.body.hasPrefix(#"{"query":"heat pump","limit":6"#))
    }
    @Test func tavily() async throws {
        let r = try await ask(.tavily, #"{"results":[{"url":"https://a.example/1","title":"A","content":"text","score":0.9}]}"#)
        #expect(r.hits.map(\.snippet) == ["text"] && r.request.body.contains(#""max_results":6"#))
    }
    @Test func staan() async throws {
        let r = try await ask(.staan, #"{"web":{"results":[{"url":"https://a.example/1","title":"A","snippet":"s"}]}}"#)
        #expect(r.hits.map(\.url) == ["https://a.example/1"] && r.request.method == "GET" && r.request.path.hasPrefix("/base/search/web?q=heat%20pump&market="))
        #expect(SearchProvider.market("de") == "de-de" && SearchProvider.market("ml") == "en-gb")
    }
    @Test func searxngNeedsNoKey() async throws {
        let r = try await ask(.searxng, #"{"results":[{"url":"https://a.example/1","title":"A","content":"c"}]}"#, key: "")
        #expect(r.hits.map(\.snippet) == ["c"] && r.request.headers["authorization"] == nil && r.request.path.contains("format=json"))
    }
    @Test func nothingFoundIsNotAFaultButAnotherFormatIs() async throws {
        #expect(try await ask(.tavily, #"{"results":[]}"#).hits.isEmpty)
        #expect(await why(.kagi, 200, #"{"results":[]}"#) == "its answer had no results list")
        #expect(await why(.searxng, 200, "<html>") == "its answer could not be read")
    }
    @Test func faultsAreInPlainWordsAndNeverHoldTheKey() async throws {
        #expect(await why(.kagi, 401, "k-1 is bad") == "it did not accept the key")
        #expect(await why(.searxng, 403, key: "").contains("json"))
        #expect(await why(.tavily, 432) == "there is no credit left")
        #expect(await why(.staan, 429) == "there were too many searches at once")
        #expect(await why(.kagi, key: "") == "it needs a key")
        #expect(await why(.kagi, key: "a\u{2026}b") == "the key has a character that does not belong there")
        await #expect(throws: SearchFault(why: "its address is not valid")) { try await SearchProvider(.searxng, url: "not an address").hits("q") }
        await #expect(throws: SearchFault(why: "it could not be reached")) { try await SearchProvider(.searxng, url: "http://127.0.0.1:1").hits("q") }
    }
    @Test func aKeyDoesNotFollowARedirectToAnotherHost() async throws {
        let s = try StandIn(), other = try StandIn()
        let away = other.url.replacingOccurrences(of: "127.0.0.1", with: "localhost")
        s.on("/search") { _ in var r = StandIn.Reply.json(307, ""); r.headers["Location"] = away + "/search"; return r }
        s.on("/moved/search") { _ in var r = StandIn.Reply.json(307, ""); r.headers["Location"] = "/there/search"; return r }
        s.on("/there/search") { _ in .json(200, #"{"results":[]}"#) }
        await #expect(throws: SearchFault(why: "it refused the search (307)")) { try await SearchProvider(.tavily, url: s.url, key: "k").hits("q") }
        #expect(other.requests.isEmpty)
        #expect(try await SearchProvider(.tavily, url: s.url + "/moved", key: "k").hits("q").isEmpty)
        #expect(s.requests.last?.headers["authorization"] == "Bearer k")
    }
    @Test func aServiceThatFailsIsAskedOnceAndTold() async throws {
        var calls = 0
        let trace = { SearchTrace(sources: [SearchSource(title: "A", url: "https://a.example", service: "Parallel")], services: ["Parallel"]) }
        let s = WebSearches("Kagi", chosen: { _ in calls += 1; throw SearchFault(why: "it did not accept the key", refused: true, kind: .keyRefused) }, usual: { "usual \($0)" }, readTrace: trace)
        for _ in 0..<3 { #expect(try await s.text("q") == "usual q") }
        #expect(calls == 1)
        #expect(s.lastTrace?.note == "Kagi did not accept the key, so Parallel answered.")
        let fine = WebSearches("Kagi", chosen: { _ in [] }, usual: { _ in "not asked" })
        #expect(try await fine.text("q") == "No results.")
    }
    @Test func savingNeedsWhatTheServiceNeeds() {
        #expect(SearchKind.kagi.ready(url: "", hasKey: true) && !SearchKind.kagi.ready(url: "", hasKey: false))
        #expect(!SearchKind.searxng.ready(url: "", hasKey: true) && SearchKind.searxng.ready(url: "http://10.0.0.2:8080", hasKey: false) && !SearchKind.searxng.ready(url: "search.example", hasKey: false))
    }
    @Test func aFirstSearchIsTheMessageAndALaterOneIsWrittenOut() async throws {
        #expect(SearchCheck.tidy("\n- \"Tour de France 2024 winner\"\nThat should do.") == "Tour de France 2024 winner" && SearchCheck.tidy(" \n").isEmpty)
        let s = try StandIn(.words("From memory."), .words("First."), .words("From memory."), .words("\"Tour de France 2023 winner\""), .words("Second."))
        let (a, c) = try saved(s)
        a.search = { "Found for \($0)" }
        c.submit("Who won the Tour de France 2024?", mode: .search); await c.wait()
        c.submit("And the year before?", mode: .search); await c.wait()
        let steps = c.entries.flatMap(\.steps).map(\.result)
        #expect(steps == ["Found for Who won the Tour de France 2024?", "Found for Tour de France 2023 winner"], "\(steps)")
        #expect(c.entries.map(\.text) == ["Who won the Tour de France 2024?", "First.", "And the year before?", "Second."])
    }
    @Test func anAnswerWithNoSearchBehindItSaysSo() async throws {
        let s = try StandIn(.call("memory_search", #"{"query":"tea"}"#), .words("From memory."), .words("From memory."), .words("From the web."), .words("Plain."))
        let (a, c) = try saved(s)
        a.search = { _ in "Found" }
        c.submit("Tea?", mode: .search); await c.wait()
        #expect(c.unsearched(try #require(c.entries.last)), "another tool is not a search")
        c.regenerate(); await c.wait()
        let again = try #require(c.entries.last)
        #expect(again.text == "From the web." && !c.unsearched(again), "asking again stays in Search mode")
        c.submit("Thanks"); await c.wait()
        #expect(!c.unsearched(try #require(c.entries.last)))
        #expect(SearchCheck.searched([Step(id: "1", tool: "kagi__search_web", arguments: "", state: .done)]) && !SearchCheck.searched([Step(id: "1", tool: "web_search", arguments: "", state: .failed)]))
    }
    @Test func theEngineIsAskedAsCabooseAndWikipediaFollowsThePersonsLanguage() {
        #expect(Web.appAgent.hasPrefix("Caboose/") && Web.appAgent.contains("(iPhone app;") && !Web.appAgent.contains("Mozilla"))
        #expect(Web.wikiLanguage("de", phone: "en") == "de" && Web.wikiLanguage("", phone: "fr-FR") == "fr" && Web.wikiLanguage("en-US", phone: "de") == "en")
    }
    @Test func searchGroupsFollowTheSharedCases() throws {
        final class Here {}
        let url = try #require(Bundle(for: Here.self).url(forResource: "search-groups", withExtension: "json"))
        struct Doc: Decodable {
            struct Case: Decodable {
                struct Expect: Decodable {
                    struct Group: Decodable { let key: String; let title: String; let count: Int; let rows: [String] }
                    let groups: [Group]
                }
                let id: String; let query: String; let hits: FoundHits; let expect: Expect
            }
            let cases: [Case]
        }
        let doc = try JSONDecoder().decode(Doc.self, from: Data(contentsOf: url))
        for c in doc.cases {
            let got = Found.groups(query: c.query, hits: c.hits)
            #expect(got.map(\.key) == c.expect.groups.map(\.key), "\(c.id): keys")
            for (i, want) in c.expect.groups.enumerated() {
                #expect(got[i].title == want.title, "\(c.id): title \(i)")
                #expect(got[i].count == want.count, "\(c.id): count \(i)")
                #expect(got[i].rows.map(\.id) == want.rows, "\(c.id): rows \(i)")
            }
        }
    }

    @Test func theIPhoneRestsAfterARefusalLikeAndroid() {
        var now = Date(timeIntervalSince1970: 0)
        let r = Web.Rest { now }
        r.begin(); r.refused(); #expect(!r.away)
        r.sure(); #expect(r.away)
        r.begin(); r.refused(); #expect(!r.away)
        r.sure(); now = Date(timeIntervalSince1970: 301); #expect(!r.away)
        r.clear(); #expect(!r.away)
    }
    @Test func theKeyOfAServiceIsInTheKeychainOnly() throws {
        let name = UUID().uuidString, d = UserDefaults(suiteName: name)!
        let a = AppModel(store: try .temporary(), defaults: d)
        defer { a.removeSearch(.staan) }
        try a.useSearch(SearchProvider(.staan, url: "https://eu.example", key: "secret-1"))
        #expect(a.searchLogin(.staan) == ("https://eu.example", "secret-1") && a.settings.search == .staan)
        #expect(!String(decoding: d.data(forKey: "settings") ?? Data(), as: UTF8.self).contains("secret-1"))
        a.settings.searchBy = ""
        #expect(a.searchLogin(.staan).key == "secret-1", "going back to the built-in search keeps the key")
        a.removeSearch(.staan)
        #expect(a.searchLogin(.staan) == ("", ""))
    }
}

/// An app with a store and settings of its own that is connected to `s`, and a new chat in it.
@MainActor func saved(_ s: StandIn) throws -> (AppModel, ChatModel) {
    let a = AppModel(store: try .saved(at: .temporaryDirectory.appending(path: UUID().uuidString)), defaults: UserDefaults(suiteName: UUID().uuidString)!)
    try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
    return (a, ChatModel(a))
}
