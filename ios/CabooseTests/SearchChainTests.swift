import Foundation
import Testing
@testable import Caboose

private final class SearchHere {}
private nonisolated func svec(_ path: String) throws -> JSON {
    let parts = path.split(separator: "/")
    let name = String(parts.last ?? "")
    let dir = (["search"] + parts.dropLast().map(String.init)).joined(separator: "/")
    let file = name.hasSuffix(".json") ? name : name + ".json"
    let at = Bundle(for: SearchHere.self).bundleURL.appendingPathComponent(dir).appendingPathComponent(file)
    return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
}
private nonisolated func fixture(_ service: String, _ name: String) throws -> JSON { try svec("\(service)/\(name)") }
private nonisolated func fbody(_ service: String, _ name: String) throws -> String { try #require(try fixture(service, name)["body"]?.text) }
private nonisolated func fstatus(_ service: String, _ name: String) throws -> Int { try fixture(service, name)["status"]?.count ?? 200 }
private nonisolated func fretry(_ service: String, _ name: String) throws -> String? { try fixture(service, name)["headers"]?["Retry-After"]?.text }

/// The same shared vectors and chain rules as SearchChainTest on Android.
struct SearchChainTests {
    @Test func sharedOrderQuestionsAndDates() throws {
        let p = try svec("providers.json"), e = try svec("expected.json")
        #expect(p["freeOrder"]?.items?.compactMap(\.text) == SearchTable.freeOrder.map(\.id))
        #expect(p["order"]?.items?.compactMap(\.text) == SearchTable.order.map(\.id))
        #expect(p["checkDate"]?.text == SearchTable.checkDate)
        #expect(p["questions"]?.items?.compactMap(\.text) == SearchTable.questions)
        #expect(SearchTable.questions.count == 20)
        for el in e["dates"]?.items ?? [] {
            #expect(SearchNormal.day(el["in"]?.text ?? "") == el["want"]?.text, "\(el["in"]?.text ?? "")")
        }
    }

    @Test func storedAnswersReadIntoTheSameHits() throws {
        let e = try #require(try svec("expected.json")["normal"])
        func want(_ service: String) -> [WebHit] {
            (e[service]?.items ?? []).map { WebHit(title: $0["title"]?.text ?? "", url: $0["url"]?.text ?? "", snippet: $0["snippet"]?.text ?? "", date: $0["date"]?.text ?? "", service: $0["service"]?.text ?? "") }
        }
        let pn = try fbody("parallel", "normal"), en = try fbody("exa", "normal"), tn = try fbody("tavily", "normal"), fn = try fbody("firecrawl", "normal"), bn = try fbody("brave", "normal"), mn = try fbody("mojeek", "normal")
        #expect(try SearchProvider.parseMcp(.parallel, pn) == want("parallel"))
        #expect(try SearchProvider.parseMcp(.exa, en) == want("exa"))
        #expect(try SearchProvider.parseText(.tavily, tn) == want("tavily"))
        #expect(try SearchProvider.parseText(.firecrawl, fn) == want("firecrawl"))
        #expect(try SearchProvider.parseText(.brave, bn) == want("brave"))
        #expect(try SearchProvider.parseText(.mojeek, mn) == want("mojeek"))
        let dn = try fbody("duckduckgo", "normal"), wn = try fbody("wikipedia", "normal")
        let ddg = Web.results(dn).map { WebHit(title: $0.title, url: $0.url, snippet: $0.snippet, date: $0.date, service: "DuckDuckGo") }
        #expect(ddg == want("duckduckgo"))
        let wiki = Web.encyclopedia(Data(wn.utf8), language: "de").map { WebHit(title: $0.title, url: $0.url, snippet: $0.snippet, date: $0.date, service: "Wikipedia") }
        #expect(wiki == want("wikipedia"))
        let pe = try fbody("parallel", "empty"), ee = try fbody("exa", "empty"), te = try fbody("tavily", "empty"), fe = try fbody("firecrawl", "empty"), we = try fbody("wikipedia", "empty"), de = try fbody("duckduckgo", "empty")
        #expect(try SearchProvider.parseMcp(.parallel, pe).isEmpty)
        #expect(try SearchProvider.parseMcp(.exa, ee).isEmpty)
        #expect(try SearchProvider.parseText(.tavily, te).isEmpty)
        #expect(try SearchProvider.parseText(.firecrawl, fe).isEmpty)
        #expect(Web.encyclopedia(Data(we.utf8)).isEmpty)
        #expect(Web.results(de).isEmpty)
        for (kind, service) in [(SearchKind.parallel, "parallel"), (.exa, "exa"), (.tavily, "tavily"), (.firecrawl, "firecrawl")] {
            let body = try fbody(service, "unreadable")
            var failed = false
            do {
                if kind == .parallel || kind == .exa { _ = try SearchProvider.parseMcp(kind, body) }
                else { _ = try SearchProvider.parseText(kind, body) }
            } catch is SearchFault { failed = true } catch {}
            #expect(failed)
        }
        let du = try fbody("duckduckgo", "unreadable")
        #expect(Web.refused(200, du))
    }

    @Test func faultsFollowTheRestsTable() throws {
        for (kind, service, useHttp) in [(SearchKind.parallel, "parallel", false), (.tavily, "tavily", true), (.firecrawl, "firecrawl", true), (.exa, "exa", false)] {
            func fault(_ name: String, _ key: String = "") throws -> SearchFault {
                let st = try fstatus(service, name), rh = try fretry(service, name), b = try fbody(service, name)
                let f = SearchProvider.statusFault(kind, st, retryHeader: rh, body: b, hasKey: !key.isEmpty)
                let _ = useHttp
                #expect(f != nil)
                return f ?? SearchFault(why: "no fault for \(service) \(name) \(st)")
            }
            let retry = try fault("too-many-retry"); #expect(retry.kind == .rateLimited && retry.retryAfter == 120)
            let many = try fault("too-many"); #expect(many.kind == .rateLimited && many.retryAfter == nil)
            #expect(try fault("quota").kind == .quota)
            #expect(try fault("turned-away").kind == .turnedAway)
            #expect(try fault("fault").kind == .fault)
            if service == "tavily" { #expect(try fault("keyless-limit").kind == .rateLimited) }
        }
        #expect(SearchProvider.retryAfter("9999") == 3600 && SearchProvider.retryAfter("120") == 120)
        let braveBody = try fbody("brave", "key-refused")
        let brave = SearchProvider.statusFault(.brave, 401, retryHeader: nil, body: braveBody, hasKey: true)!
        #expect(brave.kind == .keyRefused && brave.refused)
    }

    @Test func chainOrderEmptyStopsFaultMovesOnAndRests() async throws {
        func hit(_ k: SearchKind) -> WebHit { WebHit(title: "T", url: "https://a.example/\(k.id)", snippet: "", date: "", service: k.label) }
        var order: [String] = []
        let all = SearchEngine(settings: Settings(), login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in order.append(k.id); return [hit(k)] })
        let first = await all.run("q")
        #expect(order == ["parallel"] && first.hits.single?.service == "Parallel")
        var asked: [String] = []
        let empty = SearchEngine(settings: Settings(), login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in asked.append(k.id); return [] })
        let none = await empty.run("q")
        #expect(none.hits.isEmpty && asked == ["parallel"])
        var moved: [String] = []
        let faulting = SearchEngine(settings: Settings(), login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in
            moved.append(k.id)
            if k == .parallel { throw SearchFault(why: "it had a fault", kind: .fault) }
            return [hit(k)]
        })
        let second = await faulting.run("q")
        #expect(second.hits.single?.service == "Tavily" && moved == ["parallel", "tavily"])
        let allFail = SearchEngine(settings: Settings(), login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in
            if k == .wikipedia { return [] }
            throw SearchFault(why: "too many", kind: .rateLimited)
        })
        let fail = await allFail.run("q")
        #expect(fail.problem?.title == "No web search answers right now")
        #expect(fail.problem?.words.hasPrefix("Parallel, Tavily, Firecrawl, Exa and DuckDuckGo took too many searches") == true)
        #expect(fail.problem?.words.contains("No web search answers right now") == false)
        #expect(fail.problem?.words.contains("Wikipedia had nothing on it") == true)
        #expect(fail.problem?.action == "Try again now")
    }

    @Test func restsKeepTimesAcrossARestartAndClear() async throws {
        let t0 = Date(timeIntervalSince1970: 1_000_000)
        let s = Settings()
        let first = SearchEngine(settings: s, login: { _ in SearchLoginValue() }, now: { t0 }, call: { k, _, _, _ in
            switch k {
            case .parallel: throw SearchFault(why: "too many", kind: .rateLimited, retryAfter: 120)
            case .tavily: throw SearchFault(why: "too many", kind: .rateLimited)
            case .firecrawl: throw SearchFault(why: "no credit", kind: .quota)
            case .exa: throw SearchFault(why: "away", kind: .turnedAway)
            default: return [WebHit(title: "W", url: "https://wiki.example", snippet: "", date: "", service: "Wikipedia")]
            }
        })
        let out = await first.run("q")
        #expect(out.rests["parallel"]?.until == t0.addingTimeInterval(120) && out.rests["parallel"]?.reason == "too_many")
        #expect(out.rests["tavily"]?.until == t0.addingTimeInterval(60))
        #expect(out.rests["firecrawl"]?.until == t0.addingTimeInterval(900) && out.rests["firecrawl"]?.reason == "no_more")
        #expect(out.rests["exa"]?.until == t0.addingTimeInterval(900) && out.rests["exa"]?.reason == "turned_away")
        var next = s; next.searchRests = out.rests
        var asked: [String] = []
        let again = SearchEngine(settings: next, login: { _ in SearchLoginValue() }, now: { t0.addingTimeInterval(61) }, call: { k, _, _, _ in asked.append(k.id); return [WebHit(title: "T", url: "https://a.example", snippet: "", service: k.label)] })
        let two = await again.run("q")
        #expect(two.hits.single?.service == "Tavily" && asked == ["tavily"])
        var cleared = next; cleared.searchRests = [:]; cleared.searchLast = [:]
        asked = []
        let fresh = SearchEngine(settings: cleared, login: { _ in SearchLoginValue() }, now: { t0.addingTimeInterval(15 * 60) }, call: { k, _, _, _ in asked.append(k.id); return [WebHit(title: "T", url: "https://a.example", snippet: "", service: k.label)] })
        let freshOut = await fresh.run("q")
        #expect(freshOut.hits.single?.service == "Parallel" && asked == ["parallel"])
    }

    @Test func ownServiceFirstFallbackSwitchAndNeverAnotherPaid() async throws {
        var s = Settings(); s.searchBy = "brave"
        var asked: [String] = []
        let fine = SearchEngine(settings: s, login: { k in SearchLoginValue(url: "", key: k == .brave ? "secret" : "") }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in asked.append(k.id); return [WebHit(title: "T", url: "https://a.example", snippet: "", service: k.label)] })
        let fineOut = await fine.run("q")
        #expect(fineOut.hits.single?.service == "Brave" && asked == ["brave"])
        var fb: [String] = []
        let quota = SearchEngine(settings: s, login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in
            fb.append(k.id)
            if k == .brave { throw SearchFault(why: "it had no credit left", kind: .quota) }
            return [WebHit(title: "T", url: "https://a.example", snippet: "", service: k.label)]
        })
        let out = await quota.run("q")
        #expect(out.hits.single?.service == "Parallel" && fb == ["brave", "parallel"])
        #expect(out.trace.note == "Brave had no credit left, so Parallel answered.")
        let paid: Set<String> = [SearchKind.kagi.id, SearchKind.mojeek.id, SearchKind.staan.id, SearchKind.searxng.id]
        let borrowedPaid = fb.contains { paid.contains($0) }
        #expect(!borrowedPaid)
        var off = s; off.searchFreeFallback = false
        var offAsked: [String] = []
        let stopped = SearchEngine(settings: off, login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in offAsked.append(k.id); throw SearchFault(why: "it did not answer in time", kind: .fault) })
        let p = await stopped.run("q")
        #expect(offAsked == ["brave"])
        #expect(p.problem?.words.contains("Nothing else was asked, as you set") == true)
        let refused = SearchEngine(settings: s, login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in
            if k == .brave { throw SearchFault(why: "it did not accept the key", refused: true, kind: .keyRefused) }
            return [WebHit(title: "T", url: "https://a.example", snippet: "", service: k.label)]
        })
        let r = await refused.run("q")
        #expect(r.hits.single?.service == "Parallel" && r.trace.note.contains("did not accept the key"))
    }

    @Test func doNotUseOfflineAndOnlyWikipedia() async throws {
        var s = Settings(); s.searchOff = ["parallel", "tavily"]
        var asked: [String] = []
        let by = SearchEngine(settings: s, login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in asked.append(k.id); return [WebHit(title: "T", url: "https://a.example", snippet: "", service: k.label)] })
        let byOut = await by.run("q")
        #expect(byOut.hits.single?.service == "Firecrawl" && asked == ["firecrawl"])
        var undone = s; undone.searchOff.remove("parallel")
        var back: [String] = []
        let again = SearchEngine(settings: undone, login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in back.append(k.id); return [WebHit(title: "T", url: "https://a.example", snippet: "", service: k.label)] })
        let againOut = await again.run("q")
        #expect(againOut.hits.single?.service == "Parallel" && back == ["parallel"])
        let offline = SearchEngine(settings: Settings(), login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { _, _, _, _ in throw SearchFault(why: "it could not be reached", kind: .offline, offline: true) })
        let o = await offline.run("q")
        #expect(o.problem?.title == "No connection" && o.problem?.words == "This phone cannot reach the web. Nothing was searched." && o.rests.isEmpty)
        var rest = Settings()
        for k in SearchTable.freeOrder { rest.searchRests[k.id] = SearchRest(until: Date(timeIntervalSince1970: 600), reason: "too_many") }
        let resting = SearchEngine(settings: rest, login: { _ in SearchLoginValue() }, now: { Date(timeIntervalSince1970: 0) }, call: { k, _, _, _ in
            #expect(k == .wikipedia); return [WebHit(title: "W", url: "https://wiki.example", snippet: "", date: "2026-12-02", service: "Wikipedia")]
        })
        let w = await resting.run("q")
        #expect(w.wikipedia && w.trace.note == "Only Wikipedia answered. The web searches are resting.")
    }

    @Test func everyRequestNamesCabooseAndSendsNoKeyToKeyless() async throws {
        let s = try StandIn()
        let tavilyBody = try fbody("tavily", "normal")
        s.on("/base/search") { _ in .json(200, tavilyBody) }
        _ = try await SearchProvider(.tavily, url: s.url + "/base", key: "").hits(" heat pump ")
        var r = try #require(s.requests.last)
        #expect(r.headers["user-agent"] == Web.appAgent && Web.appAgent.hasPrefix("Caboose/") && Web.appAgent.contains("(iPhone app;") && !Web.appAgent.contains("Mozilla"))
        #expect(r.headers["authorization"] == nil && r.headers["x-tavily-access-mode"] == "keyless")
        let firecrawlBody = try fbody("firecrawl", "normal")
        s.on("/base/v2/search") { _ in .json(200, firecrawlBody) }
        _ = try await SearchProvider(.firecrawl, url: s.url + "/base", key: "").hits("q")
        r = try #require(s.requests.last)
        #expect(r.headers["user-agent"] == Web.appAgent && r.headers["authorization"] == nil && r.path.hasSuffix("/v2/search"))
        s.on("/base/search") { _ in .json(200, tavilyBody) }
        _ = try await SearchProvider(.tavily, url: s.url + "/base", key: "secret-1").hits("q")
        r = try #require(s.requests.last)
        #expect(r.headers["authorization"] == "Bearer secret-1" && r.headers["x-tavily-access-mode"] == nil && r.headers["user-agent"] == Web.appAgent)
        let braveBody = try fbody("brave", "normal")
        s.on("/base/res/v1/web/search") { _ in .json(200, braveBody) }
        _ = try await SearchProvider(.brave, url: s.url + "/base", key: "secret-2").hits("q")
        r = try #require(s.requests.last)
        #expect(r.headers["x-subscription-token"] == "secret-2" && r.headers["authorization"] == nil && r.headers["user-agent"] == Web.appAgent)
        let mojeekBody = try fbody("mojeek", "normal")
        s.on("/base/search") { _ in .json(200, mojeekBody) }
        _ = try await SearchProvider(.mojeek, url: s.url + "/base", key: "secret-3").hits("q")
        r = try #require(s.requests.last)
        #expect(r.headers["authorization"] == "Bearer secret-3" && r.headers["user-agent"] == Web.appAgent)
        var missing: SearchFault?
        do { _ = try await SearchProvider(.kagi, url: s.url + "/base", key: "").hits("q") } catch let e as SearchFault { missing = e } catch {}
        #expect(missing?.why == "it needs a key" && !String(describing: missing).contains("secret"))
    }

    @Test func freeServicesThatMayTrainSayWhatTheyKeep() {
        for k in [SearchKind.parallel, .tavily, .exa] {
            #expect(k.keeps.contains("may keep the words searched for and train on them"), "\(k.label)")
        }
    }

    @Test func sourceLineNamesServiceAndResults() {
        let p = SearchSource(title: "Ferry timetable", url: "https://ferry.example/times", date: "2026-12-02", service: "Parallel")
        let t = SearchSource(title: "Getting there", url: "https://visit.example", date: "", service: "Tavily")
        #expect(SearchLine.text([p]) == "Searched with Parallel · 1 result")
        #expect(SearchLine.text([p, t]) == "Searched with Parallel and Tavily · 2 results")
        #expect(SearchLine.text([p], note: "Brave had no credit left, so Parallel answered.") == "Brave had no credit left, so Parallel answered.")
        #expect(SearchLine.spoken([p, t]) == "Searched with Parallel and Tavily, 2 results, opens the sources")
    }
}

private extension Array where Element == WebHit {
    var single: WebHit? { count == 1 ? first : nil }
}
