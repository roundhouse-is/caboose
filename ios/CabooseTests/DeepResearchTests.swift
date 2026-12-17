import Foundation
import Testing
@testable import Caboose

/// Tests the six shared deep-research JSON vectors and the grounded research engine against a local StandIn server.
struct DeepResearchTests {
    @Test func depthVectors() throws {
        let v = try vectors("research-depth")
        for el in v["defaults"]?.items ?? [] {
            let lines = try #require(el["lines"]?.count)
            let want = try #require(el["want"]?.text)
            #expect(ResearchDepth.defaultFor(lines).key == want)
        }
        for el in v["depths"]?.items ?? [] {
            let key = try #require(el["key"]?.text)
            let d = ResearchDepth.of(key)
            #expect(d.label == el["label"]?.text)
            #expect(d.maxLines == el["maxLines"]?.count)
            #expect(d.avenuesPerLine == el["avenuesPerLine"]?.count)
            #expect(d.maxPages == el["maxPages"]?.count)
            #expect(d.shownMinutes == el["shownMinutes"]?.count)
            #expect(d.hardStopMinutes == el["hardStopMinutes"]?.count)
            #expect(d.maxTokens == el["maxTokens"]?.count)
            #expect(ResearchRun.estimate(d, historyMinutes: [], price: nil).shown == el["shown"]?.text)
        }
    }

    @Test func groundVectors() throws {
        let v = try vectors("research-ground")
        for el in v["quotes"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            let page = try #require(el["page"]?.text)
            let quote = try #require(el["quote"]?.text)
            let want = try #require(el["want"]?.flag)
            #expect(ResearchGround.quoteFound(page, quote) == want, "\(why)")
        }
        for el in v["origins"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            let claims = (el["claims"]?.items ?? []).map {
                OriginClaim(host: $0["host"]?.text ?? "", quote: $0["quote"]?.text ?? "")
            }
            #expect(ResearchGround.independentOrigins(claims) == el["want"]?.count, "\(why)")
        }
    }

    @Test func claimExtractionVectors() throws {
        let v = try vectors("research-claims")
        for el in v["cases"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            let raw = try #require(el["raw"]?.text)
            let def = try #require(SourceKind.of(el["defaultKind"]?.text))
            let parsed = ResearchClaims.parse(raw, defaultKind: def)
            #expect(parsed.sourceKind.key == el["wantKind"]?.text, "\(why)")
            #expect(parsed.pageDate == el["wantDate"]?.text, "\(why)")
            let want = el["want"]?.items ?? []
            #expect(parsed.claims.count == want.count, "\(why)")
            for (idx, w) in want.enumerated() where idx < parsed.claims.count {
                let g = parsed.claims[idx]
                #expect(g.claim == w["claim"]?.text, "\(why)")
                #expect(g.quote == w["quote"]?.text, "\(why)")
                #expect(g.kind.key == w["kind"]?.text, "\(why)")
                #expect(g.date == w["date"]?.text, "\(why)")
            }
        }
    }

    @Test func lightVectors() throws {
        let v = try vectors("research-light")
        for el in v["cases"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            let summary = LightSummary(
                verdictOrigins: try #require(el["verdictOrigins"]?.count),
                answeredLines: try #require(el["answeredLines"]?.count),
                totalLines: try #require(el["totalLines"]?.count),
                extractedClaims: try #require(el["extractedClaims"]?.count),
                unfoundedClaims: try #require(el["unfoundedClaims"]?.count),
                planFallback: try #require(el["planFallback"]?.flag),
                checkedSupport: try #require(el["checkedSupport"]?.count),
                unsureSupport: try #require(el["unsureSupport"]?.count)
            )
            #expect(ResearchLight.evaluate(summary).isLight == el["wantLight"]?.flag, "\(why)")
        }
    }

    @Test func reportVectors() throws {
        let v = try vectors("research-report")
        for el in v["titles"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            #expect(ResearchReport.title(el["proposed"]?.text, question: el["question"]?.text ?? "") == el["want"]?.text, "\(why)")
        }
        for el in v["tables"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            let cols = (el["cols"]?.items ?? []).compactMap(\.text)
            let rows = (el["rows"]?.items ?? []).compactMap { $0.items?.compactMap(\.text) }
            let got = ResearchReport.tableIfValid(ReportTable(title: "Comparison", cols: cols, rows: rows))
            if el["wantTable"]?.flag != true {
                #expect(got == nil, "\(why)")
            } else {
                let t = try #require(got, "\(why)")
                let wantRows = (el["wantRows"]?.items ?? []).compactMap { $0.items?.compactMap(\.text) }
                #expect(t.rows == wantRows, "\(why)")
            }
        }
        for el in v["charts"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            let cols = (el["cols"]?.items ?? []).compactMap(\.text)
            let rows = (el["rows"]?.items ?? []).compactMap { $0.items?.compactMap(\.text) }
            let json = ResearchReport.chartFromTable(ReportTable(title: "Fees", cols: cols, rows: rows))
            if el["wantChart"]?.flag != true {
                #expect(json == nil, "\(why)")
            } else {
                let raw = try #require(json, "\(why)")
                let chart = try #require(Cards.chart("chart", raw), "\(why)")
                #expect(chart.unit == el["wantUnit"]?.text, "\(why)")
                let wantY = (el["wantValues"]?.items ?? []).compactMap(\.double)
                #expect(chart.series.first?.y == wantY, "\(why)")
            }
        }
        for el in v["sentenceChecks"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            var claimMap: [String: GroundedClaim] = [:]
            for c in el["claims"]?.items ?? [] {
                let id = try #require(c["id"]?.text)
                claimMap[id] = GroundedClaim(
                    id: id,
                    lineId: "L1",
                    sourceN: try #require(c["sourceN"]?.count),
                    host: "example.com",
                    sourceKind: .official,
                    sourceDate: "",
                    text: try #require(c["text"]?.text),
                    quote: try #require(c["quote"]?.text),
                    kind: .fact
                )
            }
            #expect(ResearchReport.checkSentences(el["text"]?.text ?? "", claims: claimMap) == el["want"]?.text, "\(why)")
        }
    }

    @Test func endToEndRunVectors() async throws {
        let v = try vectors("research-runs")
        for el in v["cases"]?.items ?? [] {
            let why = el["why"]?.text ?? ""
            let question = try #require(el["question"]?.text)
            let depth = ResearchDepth.of(el["depth"]?.text)
            let lines: [ResearchPlanLine] = (el["lines"]?.items ?? []).map { lo in
                let avs: [PlanAvenue] = (lo["avenues"]?.items ?? []).map {
                    PlanAvenue(kind: $0["kind"]?.text ?? "press", query: $0["query"]?.text ?? "")
                }
                return ResearchPlanLine(question: lo["question"]?.text ?? "", avenues: avs)
            }
            var searches: [String: [WebHit]] = [:]
            for f in el["searches"]?.fields ?? [] {
                searches[f.key] = (f.value.items ?? []).map {
                    WebHit(title: $0["title"]?.text ?? "", url: $0["url"]?.text ?? "", snippet: "")
                }
            }
            var pages: [String: String] = [:]
            for f in el["pages"]?.fields ?? [] {
                if let p = f.value.text { pages[f.key] = p }
            }
            var extractions: [String: String] = [:]
            for f in el["extractions"]?.fields ?? [] {
                if let e = f.value.text { extractions[f.key] = e }
            }
            let searchesConst = searches, pagesConst = pages, extractionsConst = extractions

            let s = try StandIn()
            s.on("/v1/chat/completions") { req in
                let body = req.body
                if body.contains("Write a grounded research report") {
                    return .words(#"{"title":"Comparison report","confidence":"clear","verdict":"Verified summary [C1].","sections":[]}"#)
                }
                if body.contains("Write 1 to 3 short web search queries") {
                    return .words(#"{"queries":[]}"#)
                }
                let matched = extractionsConst.first { u, _ in pagesConst[u].map { body.contains($0) } == true }?.value
                    ?? #"{"source_kind":"press","claims":[]}"#
                return .words(matched)
            }

            let holder = ProgressBox()
            let report = await DeepResearch.execute(
                server: Server(url: s.url, key: "k"),
                question: question,
                model: "m",
                depth: depth,
                plannedLines: lines,
                decider: { _, _ in .yes },
                search: { q in WebFound(hits: searchesConst[q] ?? []) },
                fetch: { u in Web.Page(url: u, title: u, text: pagesConst[u] ?? "") },
                progress: { p in holder.set(p) }
            )
            #expect(report.checkedClaims == el["wantCheckedCount"]?.count, "\(why)")
            #expect(report.unfoundedClaims == el["wantUnfoundedCount"]?.count, "\(why)")
            #expect(report.light.isLight == el["wantLight"]?.flag, "\(why)")
            let finalLines = holder.latest?.lines ?? []
            #expect(finalLines.filter { $0.status == ResearchLineState.done }.count == el["wantAnsweredLines"]?.count, "\(why)")
            #expect(finalLines.filter { $0.status != ResearchLineState.done }.count == el["wantUnknownLines"]?.count, "\(why)")
        }
    }

    @Test func unfindableQuoteDroppedAndCountedUnfounded() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { req in
            if req.body.contains("Write a grounded research report") {
                return .words(#"{"title":"Bank fee","confidence":"open","verdict":"Nordbank gives 99% bonus [C1]."}"#)
            }
            if req.body.contains("Write 1 to 3 short web search queries") {
                return .words(#"{"queries":[]}"#)
            }
            return .words(#"{"source_kind":"official","page_date":"12 Dec 2026","claims":[{"claim":"Nordbank gives a 99% bonus.","quote":"Nordbank gives a 99% bonus","kind":"fact"}]}"#)
        }
        let r = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"),
            question: "Does Nordbank pay a balance bonus?",
            model: "m",
            depth: .quick,
            plannedLines: [ResearchPlanLine(question: "Balance bonus terms", avenues: [PlanAvenue(kind: "official", query: "nordbank bonus")])],
            decider: { _, _ in .yes },
            search: { _ in WebFound(hits: [WebHit(title: "Nordbank", url: "https://nordbank.example/terms", snippet: "")]) },
            fetch: { u in Web.Page(url: u, title: "Nordbank", text: "Nordbank standard checking has a 0 EUR base fee.") }
        )
        #expect(r.checkedClaims == 0)
        #expect(r.unfoundedClaims == 1)
        #expect(r.light.isLight)
        #expect(!r.text.contains("99%"))
    }

    @Test func decisionEndpointAndFallbackDropUnsupportedAndUnsureClaims() async throws {
        // Part 1: /v1/systemone returns 0.2 (No) and 0.5 (Unsure).
        let s1 = try StandIn()
        let callCounter = CounterBox()
        s1.on("/v1/systemone") { _ in
            let n = callCounter.next()
            let score = n == 0 ? 0.2 : 0.5
            return .json(200, #"{"answers":{"answer":{"noul":\#(score)}}}"#)
        }
        s1.on("/v1/chat/completions") { req in
            if req.body.contains("Write 1 to 3 short web search queries") { return .words(#"{"queries":[]}"#) }
            if req.body.contains("Write a grounded research report") { return .words(#"{"title":"Fees","confidence":"open","verdict":"Done."}"#) }
            return .words(#"{"source_kind":"official","claims":[{"claim":"Claim A","quote":"Nordbank costs 0 EUR per month.","kind":"fact"},{"claim":"Claim B","quote":"Card shipping is 4.90 EUR once.","kind":"fact"}]}"#)
        }
        let r1 = await DeepResearch.execute(
            server: Server(url: s1.url, key: "k"),
            question: "What does Nordbank charge?",
            model: "m",
            depth: .quick,
            plannedLines: [ResearchPlanLine(question: "Nordbank costs", avenues: [PlanAvenue(kind: "official", query: "nordbank costs")])],
            decideModel: "decide-m",
            search: { _ in WebFound(hits: [WebHit(title: "Nordbank", url: "https://nordbank.example/costs", snippet: "")]) },
            fetch: { u in Web.Page(url: u, title: "Nordbank", text: "Nordbank costs 0 EUR per month. Card shipping is 4.90 EUR once.") }
        )
        #expect(r1.checkedClaims == 0)
        #expect(r1.light.isLight)

        // Part 2: /v1/systemone 404 -> fallback model word check returns no, unsure, yes.
        let s2 = try StandIn()
        let wordCounter = CounterBox()
        s2.on("/v1/systemone") { _ in .json(404, "{}") }
        s2.on("/v1/chat/completions") { req in
            if req.body.contains("Answer with one word and nothing else: yes, no or unsure.") {
                let n = wordCounter.next()
                return .words(n == 0 ? "no" : (n == 1 ? "unsure" : "yes"))
            }
            if req.body.contains("Write 1 to 3 short web search queries") { return .words(#"{"queries":[]}"#) }
            if req.body.contains("Write a grounded research report") {
                return .words(#"{"title":"Nordbank charges","confidence":"partly","verdict":"Third verified: card shipping costs 4.90 EUR [C1][C2]."}"#)
            }
            return .words(#"{"source_kind":"official","claims":[{"claim":"First unsupported","quote":"Nordbank costs 0 EUR per month.","kind":"fact"},{"claim":"Second unsure","quote":"SEPA instant is available daily.","kind":"fact"},{"claim":"Third verified: card shipping costs 4.90 EUR.","quote":"Card shipping is 4.90 EUR once.","kind":"fact"}]}"#)
        }
        let r2 = await DeepResearch.execute(
            server: Server(url: s2.url, key: "k"),
            question: "What does Nordbank charge?",
            model: "m",
            depth: .quick,
            plannedLines: [ResearchPlanLine(question: "Nordbank costs", avenues: [PlanAvenue(kind: "official", query: "nordbank costs")])],
            decideModel: "decide-m",
            search: { _ in WebFound(hits: [WebHit(title: "Nordbank", url: "https://nordbank.example/costs", snippet: "")]) },
            fetch: { u in Web.Page(url: u, title: "Nordbank", text: "Nordbank costs 0 EUR per month. SEPA instant is available daily. Card shipping is 4.90 EUR once.") }
        )
        #expect(r2.checkedClaims == 1)
        #expect(r2.text.contains("4.90 EUR"))
        #expect(!r2.text.contains("First unsupported"))
        #expect(!r2.text.contains("Second unsure"))
    }

    @Test func emptyAndFailedPagesMoveLineOnToNextHitAndAvenue() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { req in
            if req.body.contains("Write 1 to 3 short web search queries") { return .words(#"{"queries":[]}"#) }
            if req.body.contains("Write a grounded research report") { return .words(#"{"title":"Card terms","confidence":"partly","verdict":"ATM fee is 2 EUR [C1]."}"#) }
            if req.body.contains("Nordbank portal landing text") { return .words(#"{"source_kind":"official","claims":[]}"#) }
            return .words(#"{"source_kind":"independent","claims":[{"claim":"ATM fee outside euro is 2 EUR.","quote":"ATM fee outside euro is 2 EUR","kind":"fact"}]}"#)
        }
        let box = ProgressBox()
        let r = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"),
            question: "What are ATM fees outside euro?",
            model: "m",
            depth: .normal,
            plannedLines: [ResearchPlanLine(question: "Abroad ATM charges", avenues: [PlanAvenue(kind: "official", query: "nordbank atm portal"), PlanAvenue(kind: "independent", query: "nordbank atm test")])],
            decider: { _, _ in .yes },
            search: { q in
                if q.contains("portal") {
                    return WebFound(hits: [WebHit(title: "Broken", url: "https://nordbank.example/broken", snippet: ""), WebHit(title: "Empty", url: "https://nordbank.example/empty", snippet: "")])
                }
                return WebFound(hits: [WebHit(title: "Test", url: "https://geldtest.example/atm", snippet: "")])
            },
            fetch: { url in
                if url.contains("broken") { throw ToolFault("timeout") }
                if url.contains("empty") { return Web.Page(url: url, title: "Portal", text: "Nordbank portal landing text") }
                return Web.Page(url: url, title: "Geldtest", text: "Measured ATM fee outside euro is 2 EUR per cash withdrawal.")
            },
            progress: { box.set($0) }
        )
        #expect(r.checkedClaims == 1)
        #expect(box.latest?.lines.first?.status == ResearchLineState.done)
        #expect(box.latest?.lines.first?.claims == 1)
    }

    @Test func deepModelUnverifiedClaimsDroppedAndMarkedLightAndLongTitleUncut() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { req in
            if req.body.contains("Research the question thoroughly.") {
                return .words(#"{"claims":[{"claim":"Verified fee is 0 EUR.","quote":"Monthly fee is strictly 0 EUR","url":"https://nordbank.example/fee","title":"Nordbank Fee","source_kind":"official","date":"12 Dec 2026"},{"claim":"Invented cashback is 5%.","quote":"Customers receive 5% unlimited cashback","url":"https://nordbank.example/fee","title":"Nordbank Fee","source_kind":"official","date":"12 Dec 2026"}]}"#)
            }
            if req.body.contains("Write a grounded research report") {
                return .words(#"{"title":"A much too long generated title that goes well past seventy chars...","confidence":"partly","verdict":"Verified fee is 0 EUR [C1]."}"#)
            }
            return .words("{}")
        }
        let longQ = "Which free euro checking account in Germany offers instant SEPA transfers without a monthly income threshold and zero physical debit card cost?"
        let r = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"),
            question: longQ,
            model: "deep-research-v1",
            depth: .normal,
            deepModel: true,
            decider: { _, _ in .yes },
            fetch: { u in Web.Page(url: u, title: "Nordbank Fee", text: "Monthly fee is strictly 0 EUR for active accounts.") }
        )
        #expect(r.deepModel)
        #expect(r.checkedClaims == 1)
        #expect(r.unfoundedClaims == 1)
        #expect(r.light.isLight)
        #expect(!r.text.contains("5% unlimited cashback"))
        #expect(ResearchReport.titleOf(r.text) == longQ)
        #expect(Citations.lead(r.text).hasPrefix("Verified fee is 0 EUR"))
    }

    @Test func promptPrefixByteStableAndPerLineStopCancelsOnlyOneLine() async throws {
        let captured = PrefixBox()
        let s = try StandIn()
        s.on("/v1/chat/completions") { req in
            if let root = JSON.parse(req.body), let msgs = root["messages"]?.items, msgs.count >= 2 {
                let sys = msgs[0]["content"]?.text ?? ""
                let user = msgs[1]["content"]?.text ?? ""
                if sys.contains("Read the page text") {
                    let prefix = user.components(separatedBy: "<web_text").first ?? ""
                    captured.add(sys: sys, prefix: prefix)
                    return .words(#"{"source_kind":"official","claims":[{"claim":"Fee is 0 EUR.","quote":"Fee is 0 EUR on page","kind":"fact"}]}"#)
                }
            }
            if req.body.contains("Write 1 to 3 short web search queries") { return .words(#"{"queries":[]}"#) }
            return .words(#"{"title":"Fees","confidence":"partly","verdict":"Fee is 0 EUR [C1]."}"#)
        }

        let r = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"),
            question: "What are bank fees?",
            model: "m",
            depth: .quick,
            plannedLines: [
                ResearchPlanLine(question: "Account A", avenues: [PlanAvenue(kind: "official", query: "q1")]),
                ResearchPlanLine(question: "Account B", avenues: [PlanAvenue(kind: "official", query: "q2")]),
            ],
            decider: { _, _ in .yes },
            search: { q in
                if q == "q1" { return WebFound(hits: [WebHit(title: "A", url: "https://a.example/1", snippet: "")]) }
                return WebFound(hits: [WebHit(title: "B", url: "https://b.example/2", snippet: "")])
            },
            fetch: { u in Web.Page(url: u, title: "Bank", text: "Fee is 0 EUR on page.") }
        )
        #expect(r.checkedClaims == 2)
        #expect(captured.pairs.count == 2)
        #expect(captured.pairs[0].sys == captured.pairs[1].sys)
        #expect(captured.pairs[0].prefix == captured.pairs[1].prefix)

        // Per-line stop cancels only L1 while L2 finishes cleanly.
        let sStop = try StandIn()
        sStop.on("/v1/chat/completions") { req in
            if req.body.contains("Write 1 to 3 short web search queries") { return .words(#"{"queries":[]}"#) }
            if req.body.contains("Write a grounded research report") { return .words(#"{"title":"Fees","confidence":"partly","verdict":"Line two finished [C1]."}"#) }
            return .words(#"{"source_kind":"official","claims":[{"claim":"Line two finished cleanly.","quote":"Line two finished cleanly","kind":"fact"}]}"#)
        }
        let stoppedOnce = FlagBox()
        let reportStop = await DeepResearch.execute(
            server: Server(url: sStop.url, key: "k"),
            question: "Bank check",
            model: "m",
            depth: .quick,
            plannedLines: [
                ResearchPlanLine(question: "Slow line", avenues: [PlanAvenue(kind: "official", query: "slow")]),
                ResearchPlanLine(question: "Fast line", avenues: [PlanAvenue(kind: "official", query: "fast")]),
            ],
            decider: { _, _ in .yes },
            search: { q in
                if q == "slow" {
                    try? await Task.sleep(for: .seconds(5))
                    try Task.checkCancellation()
                    return WebFound(hits: [WebHit(title: "S", url: "https://s.example", snippet: "")])
                }
                return WebFound(hits: [WebHit(title: "F", url: "https://f.example", snippet: "")])
            },
            fetch: { u in Web.Page(url: u, title: "Bank", text: "Line two finished cleanly.") },
            progress: { dp in
                if !stoppedOnce.value, let l1 = dp.lines.first(where: { $0.id == "L1" && !$0.stopKey.isEmpty }) {
                    stoppedOnce.set()
                    Task { await ResearchLines.shared.stop(l1.stopKey) }
                }
            }
        )
        #expect(reportStop.checkedClaims == 1)
        #expect(reportStop.lines.first { $0.id == "L1" }?.status == ResearchLineState.stopped)
        #expect(reportStop.lines.first { $0.id == "L2" }?.status == ResearchLineState.done)
    }
}

nonisolated private final class ProgressBox: @unchecked Sendable {
    private let lock = NSLock()
    private var cur: DeepProgress?
    func set(_ p: DeepProgress) { lock.withLock { cur = p } }
    var latest: DeepProgress? { lock.withLock { cur } }
}

nonisolated private final class CounterBox: @unchecked Sendable {
    private let lock = NSLock()
    private var n = 0
    func next() -> Int { lock.withLock { defer { n += 1 }; return n } }
}

nonisolated private final class PrefixBox: @unchecked Sendable {
    private let lock = NSLock()
    private var items: [(sys: String, prefix: String)] = []
    func add(sys: String, prefix: String) { lock.withLock { items.append((sys, prefix)) } }
    var pairs: [(sys: String, prefix: String)] { lock.withLock { items } }
}

nonisolated private final class FlagBox: @unchecked Sendable {
    private let lock = NSLock()
    private var flag = false
    func set() { lock.withLock { flag = true } }
    var value: Bool { lock.withLock { flag } }
}
