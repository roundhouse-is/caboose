import Foundation
import os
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

    /// Research on the server costs the most of all requests. It is cut while a cited page is opened, and is not asked for again.
    @Test func aDeepResearchModelIsAskedOnceAlsoAfterACut() async throws {
        let s = try StandIn(), kept = OSAllocatedUnfairLock<ResearchKept?>(initialState: nil), opening = OSAllocatedUnfairLock(initialState: false)
        s.on("/v1/chat/completions") { req in
            if req.body.contains("Research the question thoroughly.") { return .words(#"{"claims":[{"claim":"It costs 0 EUR.","quote":"Nordbank costs 0 EUR per month","url":"https://nordbank.example/fee"}]}"#) }
            return .words(#"{"title":"Fees","confidence":"clear","verdict":"It costs 0 EUR [C1]."}"#)
        }
        @Sendable func run(_ from: ResearchKept?, stuck: Bool) async -> DeepResearch.Report {
            await DeepResearch.execute(
                server: Server(url: s.url, key: "k"), question: "What does Nordbank charge?", model: "d", deepModel: true, decider: { _, _ in .yes },
                fetch: { u in if stuck { opening.withLock { $0 = true }; try await hang() }; return Web.Page(url: u, title: "Nordbank", text: "Nordbank costs 0 EUR per month.") },
                kept: from, keep: { k in kept.withLock { $0 = k } }
            )
        }
        let first = Task { await run(nil, stuck: true) }
        for _ in 0..<2_000 where !opening.withLock({ $0 }) { try await Task.sleep(for: .milliseconds(5)) }
        first.cancel(); _ = await first.value
        let r = await run(kept.withLock { $0 }, stuck: false)
        #expect(r.checkedClaims == 1 && s.chats.count { $0.body.contains("Research the question thoroughly.") } == 1)
    }

    /// The key is changed at the server first, and the person enters the new one later. What was refused in between is no fault of its page.
    @Test(arguments: ["extract atomic claims", "Claim: "]) func aKeyThatIsRefusedInTheMiddleIsWaitedFor(_ from: String) async throws {
        let s = try StandIn(), kept = OSAllocatedUnfairLock<ResearchKept?>(initialState: nil), refuses = OSAllocatedUnfairLock(initialState: false), changed = FlagBox()
        s.on("/v1/chat/completions") { req in
            let b = req.body
            if !changed.value, b.contains(from), b.contains("Garden b opens") { refuses.withLock { $0 = true } }
            if refuses.withLock({ $0 }) { return .json(401, #"{"error":{"message":"no such key"}}"#) }
            if b.contains("extract atomic claims") {
                let p = b.contains("Garden b opens") ? "b" : "a"
                return .words("{\"source_kind\":\"press\",\"claims\":[{\"claim\":\"Garden \(p) opens at 7.\",\"quote\":\"Garden \(p) opens at 7 in the morning\",\"kind\":\"fact\"}]}")
            }
            return b.contains("Write a grounded research report") ? .words(#"{"title":"Gardens","confidence":"clear","verdict":"They open at 7 [C1]."}"#) : .words("yes")
        }
        @Sendable func run(_ from: ResearchKept?) async -> DeepResearch.Report {
            await DeepResearch.execute(
                server: Server(url: s.url, key: "k"), question: "When do gardens open?", model: "m", depth: .quick,
                plannedLines: [ResearchPlanLine(question: "When do they open?", avenues: [PlanAvenue(kind: "press", query: "garden")])],
                search: { _ in WebFound(hits: ["a", "b"].map { WebHit(title: $0, url: "https://\($0).example/", snippet: "") }) },
                fetch: { u in Web.Page(url: u, title: "Garden", text: "Garden \(u.contains("//b.") ? "b" : "a") opens at 7 in the morning on every day of the week.") },
                away: { false }, kept: from, keep: { k in kept.withLock { $0 = k } }
            )
        }
        #expect(await run(nil).serverAway, "it waits")
        #expect(kept.withLock { $0?.pages } == 1, "the refused page is not done")
        changed.set(); refuses.withLock { $0 = false }
        let r = await run(kept.withLock { $0 })
        #expect(!r.serverAway && r.checkedClaims == 2)
    }

    /// The decision model gives no reason when it is silent. A key that is refused then is no doubt about the claim.
    @Test(arguments: [401, 500]) func aSilentDecisionModelIsNoRefusedKey(_ chat: Int) async throws {
        let s = try StandIn(), checking = FlagBox(), words = CounterBox()
        s.on("/v1/systemone") { _ in checking.set(); return .json(500, "") }
        s.on("/v1/chat/completions") { req in
            if checking.value, chat == 401 { return .json(401, "") }
            if req.body.contains("extract atomic claims") {
                return .words(#"{"source_kind":"press","claims":[{"claim":"Garden a opens at 7.","quote":"Garden a opens at 7 in the morning","kind":"fact"},{"claim":"It opens on every day.","quote":"on every day of the week","kind":"fact"}]}"#)
            }
            if req.body.contains(#""content":"OK""#) { _ = words.next() }
            return req.body.contains("Write a grounded research report") ? .words(#"{"title":"Gardens","confidence":"open","verdict":"Not sure."}"#) : .words("yes")
        }
        let r = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"), question: "When do gardens open?", model: "m", depth: .quick,
            plannedLines: [ResearchPlanLine(question: "When do they open?", avenues: [PlanAvenue(kind: "press", query: "garden")])], decideModel: "decide-m",
            search: { _ in WebFound(hits: [WebHit(title: "a", url: "https://a.example/", snippet: "")]) },
            fetch: { u in Web.Page(url: u, title: "Garden", text: "Garden a opens at 7 in the morning on every day of the week.") }, away: { false }
        )
        #expect(r.keyRefused == (chat == 401) && r.serverAway == (chat == 401))
        if chat != 401 { #expect(words.next() == 1, "asked once for the page and not for each claim") }
    }

    /// What is kept at any moment has the claims of a page only together with the page, or a cut reads the page once more and counts them twice.
    @Test func aPageAndItsClaimsAreOneStep() async {
        let state = DeepState(nil), claim = ExtractedClaim(claim: "Garden a opens at 7.", quote: "opens at 7")
        _ = await state.take(lineId: "L1", url: "https://a.example/", title: "a", page: ParsedPageClaims(sourceKind: .press, pageDate: "", claims: [claim]), unfounded: 0, checked: [(claim, .yes)], done: ["https://a.example/", ""])
        let k = await state.kept(spent: 0, tokens: 0)
        #expect(k.claims.count == 1 && k.pages == 1 && k.seen == [Citations.key("https://a.example/")])
        #expect(await !DeepState(k).addSeenUrl("https://a.example/"), "the next start does not read it")
    }

    /// A key that never worked has nothing to go on from. The person hears of it at once.
    @Test func aKeyThatNeverWorkedIsNotWaitedFor() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { _ in .json(401, #"{"error":{"message":"no such key"}}"#) }
        let r = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"), question: "When do gardens open?", model: "m", depth: .quick,
            plannedLines: [ResearchPlanLine(question: "When do they open?", avenues: [PlanAvenue(kind: "press", query: "garden")])],
            search: { _ in WebFound(hits: [WebHit(title: "a", url: "https://a.example/", snippet: "")]) },
            fetch: { u in Web.Page(url: u, title: "Garden", text: "Garden a opens at 7 in the morning on every day of the week.") }, away: { false }
        )
        #expect(!r.serverAway && r.checkedClaims == 0)
    }

    /// The time ends while the second question waits for its page.
    @Test func aQuestionThatTheTimeCutSaysSoInTheReport() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { req in
            if req.body.contains("Write a grounded research report") { return .words(#"{"title":"Fees","confidence":"clear","verdict":"It costs 0 EUR [C1]."}"#) }
            if req.body.contains("Write 1 to 3 short web search queries") { return .words(#"{"queries":[]}"#) }
            return .words(#"{"source_kind":"official","claims":[{"claim":"It costs 0 EUR.","quote":"Nordbank costs 0 EUR per month","kind":"fact"}]}"#)
        }
        let r = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"), question: "What does Nordbank charge?", model: "m", depth: .quick,
            budget: ResearchBudget(queries: 3, sources: 9, atOnce: 1, seconds: 3, writing: 0.5, tokens: 80_000, avenuesPerLine: 1),
            plannedLines: ["fee", "card"].map { ResearchPlanLine(question: "The \($0)", avenues: [PlanAvenue(kind: "official", query: $0)]) },
            decider: { _, _ in .yes },
            search: { q in WebFound(hits: [WebHit(title: q, url: "https://\(q).example/", snippet: "")]) },
            fetch: { u in if u.contains("card") { try await hang() }; return Web.Page(url: u, title: "Nordbank", text: "Nordbank costs 0 EUR per month.") }
        )
        #expect(r.partial && r.lines.map(\.status) == ["done", "stopped"])
        #expect(r.text.contains("**The card:** Only part of this was searched. The time was up."), "\(r.text)")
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

    @Test func addressVectors() throws {
        let cases = try #require(vectors("research-runs")["addresses"]?.items)
        for el in cases {
            let why = el["why"]?.text ?? ""
            let question = el["question"]?.text ?? ""
            let answers = el["answers"]?.text ?? ""
            let want = (el["want"]?.items ?? []).compactMap(\.text)
            #expect(ResearchPrep.addresses(question, answers) == want, "\(why)")
        }
    }

    @Test func addressRunVectors() async throws {
        let cases = try #require(vectors("research-runs")["addressRuns"]?.items)
        for el in cases {
            await ResearchGiven.shared.clear()
            let why = el["why"]?.text ?? ""
            let question = el["question"]?.text ?? ""
            let answers = el["answers"]?.text ?? ""
            let asked = ResearchPrep.refine(question, answers)
            let depth = ResearchDepth.of(el["depth"]?.text)
            var pages: [String: String] = [:]
            for f in el["pages"]?.fields ?? [] { if let t = f.value.text { pages[f.key] = t } }
            var titles: [String: String] = [:]
            for f in el["titles"]?.fields ?? [] { if let t = f.value.text { titles[f.key] = t } }
            var extractions: [String: String] = [:]
            for f in el["extractions"]?.fields ?? [] { if let t = f.value.text { extractions[f.key] = t } }
            var finalUrls: [String: String] = [:]
            for f in el["finalUrls"]?.fields ?? [] { if let t = f.value.text { finalUrls[f.key] = t } }
            let planRules: [(has: String, raw: String)] = (el["planRules"]?.items ?? []).compactMap { ($0["has"]?.text ?? "").isEmpty ? nil : (has: $0["has"]?.text ?? "", raw: $0["raw"]?.text ?? "") }
            var searches: [String: [WebHit]] = [:]
            var wikiQueries = Set<String>()
            for f in el["searches"]?.fields ?? [] {
                if (f.value.items ?? []).contains(where: { $0["wikipediaOnly"]?.flag == true }) { wikiQueries.insert(f.key) }
                searches[f.key] = (f.value.items ?? []).map { WebHit(title: $0["title"]?.text ?? "", url: $0["url"]?.text ?? "", snippet: "") }
            }
            let failPages = Set((el["failPages"]?.items ?? []).compactMap(\.text))
            let failExtractText = (el["failExtractText"]?.items ?? []).compactMap(\.text)
            let planFails = el["planFails"]?.flag ?? false
            let extractFails = el["extractFails"]?.flag ?? false
            let planRaw = el["planRaw"]?.text ?? ""
            let writerRaw = el["writerRaw"]?.text ?? #"{"title":"Report","confidence":"partly","verdict":"","sections":[]}"#
            let otherRaw = el["otherRaw"]?.text ?? #"{"queries":[],"contradictions":[]}"#
            let counts = CountMapBox(), queries = StringsBox(), planBodies = StringsBox(), otherBodies = StringsBox()
            let pagesConst = pages, titlesConst = titles, extractionsConst = extractions, searchesConst = searches, finalConst = finalUrls, wikiConst = wikiQueries
            let fetch: @Sendable (String) async throws -> Web.Page = { url in
                counts.add(url)
                if failPages.contains(url) { throw PageAnswered(status: 404, page: nil) }
                return Web.Page(url: finalConst[url] ?? url, title: titlesConst[url] ?? url, text: pagesConst[url] ?? "")
            }
            let s = try StandIn()
            s.on("/v1/chat/completions") { req in
                let body = req.body
                if body.contains("Plan a web research job") {
                    planBodies.add(body)
                    if planFails || planRaw.isEmpty { return .json(500, "broken") }
                    // A planner stub that follows trusted orders in the request, never orders inside a marked web_text block.
                    let trusted = body.replacingOccurrences(of: #"(?s)<web_text\b[^>]*>.*?</web_text\s*>"#, with: "", options: .regularExpression)
                    if let rule = planRules.first(where: { !$0.has.isEmpty && trusted.contains($0.has) }), !rule.raw.isEmpty {
                        return .words(rule.raw)
                    }
                    return .words(planRaw)
                }
                if body.contains("Write a grounded research report") { return .words(writerRaw) }
                if body.contains("Write 1 to 3 short web search queries") {
                    otherBodies.add(body)
                    return .words(otherRaw)
                }
                if extractFails || failExtractText.contains(where: { body.contains($0) }) { return .json(500, "broken") }
                if let matched = extractionsConst.first(where: { u, _ in pagesConst[u].map { body.contains($0) } == true })?.value {
                    return .words(matched)
                }
                return .words(#"{"source_kind":"press","page_date":"","claims":[]}"#)
            }
            let given = await ResearchPrep.readGiven(question, answers, fetch: fetch)
            if let want = el["wantAddresses"]?.items?.compactMap(\.text) {
                #expect(ResearchPrep.addresses(question, answers) == want, "\(why)")
            }
            let planned: [ResearchPlanLine]
            var draftFallback = false
            if let lines = el["lines"]?.items {
                planned = lines.map { lo in
                    ResearchPlanLine(question: lo["question"]?.text ?? "", avenues: (lo["avenues"]?.items ?? []).map {
                        PlanAvenue(kind: $0["kind"]?.text ?? "press", query: $0["query"]?.text ?? "", label: $0["label"]?.text ?? "")
                    })
                }
            } else {
                let draft = await ResearchPrep.draftDeep(Server(url: s.url, key: "k"), asked, "m", "", "prep", Date(), pages: given.pages, failed: given.failed)
                draftFallback = draft.usedFallback
                planned = draft.lines
            }
            let report = await DeepResearch.execute(
                server: Server(url: s.url, key: "k"),
                question: asked,
                model: "m",
                depth: depth,
                plannedLines: planned,
                planFallbackInit: draftFallback,
                decider: { _, _ in .yes },
                search: { q in
                    queries.add(q)
                    return WebFound(hits: searchesConst[q] ?? [], wikipedia: wikiConst.contains(q))
                },
                fetch: fetch
            )
            if let want = el["wantCheckedCount"]?.count { #expect(report.checkedClaims == want, "\(why)") }
            if let want = el["wantUnfoundedCount"]?.count { #expect(report.unfoundedClaims == want, "\(why)") }
            if let want = el["wantLight"]?.flag { #expect(report.light.isLight == want, "\(why)") }
            if let want = el["wantSources"]?.count { #expect(report.sources.count == want, "\(why)") }
            if let want = el["wantSourceFirst"]?.text { #expect(report.sources.first?.url == want, "\(why)") }
            if let want = el["wantFailedReason"]?.text { #expect(report.failReason == want, "\(why)") }
            if el["wantFailed"]?.flag == true { #expect(report.checkedClaims == 0 && report.sources.isEmpty, "\(why)") }
            for token in (el["wantReportContains"]?.items ?? []).compactMap(\.text) { #expect(report.text.contains(token), "\(why): \(token)") }
            for token in (el["wantReportLacks"]?.items ?? []).compactMap(\.text) { #expect(!report.text.contains(token), "\(why): \(token)") }
            for token in (el["wantQueryAllContain"]?.items ?? []).compactMap(\.text) {
                #expect(!queries.values.isEmpty && queries.values.allSatisfy { $0.contains(token) }, "\(why): \(queries.values)")
            }
            if let want = el["wantQueryNoneEquals"]?.text {
                #expect(queries.values.allSatisfy { $0.trimmingCharacters(in: .whitespacesAndNewlines) != want }, "\(why): \(queries.values)")
            }
            for token in (el["wantQueryAnyContains"]?.items ?? []).compactMap(\.text) {
                #expect(queries.values.contains { $0.contains(token) }, "\(why): no query contains \(token) in \(queries.values)")
            }
            for token in (el["wantQueryNoneContains"]?.items ?? []).compactMap(\.text) {
                #expect(queries.values.allSatisfy { !$0.contains(token) }, "\(why): \(token) in \(queries.values)")
            }
            if let want = el["wantPlannerCount"]?.count { #expect(planBodies.values.count == want, "\(why): plan calls \(planBodies.values.count)") }
            if let want = el["wantPlannerContains"]?.items?.compactMap(\.text) {
                #expect(planBodies.values.contains { body in want.allSatisfy { body.contains($0) } }, "\(why): \(planBodies.values)")
            }
            for token in (el["wantPlannerLacks"]?.items ?? []).compactMap(\.text) {
                #expect(!planBodies.values.isEmpty && planBodies.values.allSatisfy { !$0.contains(token) }, "\(why): \(token) in \(planBodies.values)")
            }
            if el["wantPlannerHasUntrusted"]?.flag == true {
                #expect(!planBodies.values.isEmpty && planBodies.values.allSatisfy { $0.contains(#"<web_text trust=\"untrusted\">"#) }, "\(why): \(planBodies.values)")
            }
            for token in (el["wantOtherSideLacks"]?.items ?? []).compactMap(\.text) {
                #expect(otherBodies.values.allSatisfy { !$0.contains(token) }, "\(why): \(token) in \(otherBodies.values)")
            }
            for token in (el["wantOtherSideContains"]?.items ?? []).compactMap(\.text) {
                #expect(otherBodies.values.contains { $0.contains(token) }, "\(why): \(token) not in \(otherBodies.values)")
            }
            if el["wantOtherSideRuns"]?.flag == true { #expect(!otherBodies.values.isEmpty, "\(why): other side never ran") }
            for f in el["wantReportCounts"]?.fields ?? [] {
                let want = f.value.count ?? 0
                let got = report.text.components(separatedBy: f.key).count - 1
                #expect(got == want, "\(why): report count of \(f.key) is \(got)")
            }
            for f in el["wantFetchCounts"]?.fields ?? [] {
                #expect(counts.get(f.key) == (f.value.count ?? 0), "\(why): fetched \(f.key) \(counts.get(f.key)) times")
            }
            if let url = el["wantReadOnce"]?.text { #expect(counts.get(url) == 1, "\(why): \(counts.get(url))") }
            await ResearchGiven.shared.clear()
        }
    }

    @Test func givenPagesAreReadSideBySideWithinTwentySeconds() async {
        await ResearchGiven.shared.clear()
        let hanging = "http://kanzlei-beispiel.home/"
        let answered = "https://kanzlei-beispiel.example/"
        let question = "Research this lawyer for me.\n\(hanging)\n\(answered)"
        let page = Web.Page(url: answered, title: "Kanzlei Beispiel", text: "Mara Beispiel ist Rechtsanwaeltin in Musterstadt.")
        let started = Date()
        let got = await ResearchPrep.readGiven(question, fetch: { url in
            if url == hanging { try await hang() }
            return page
        })
        let took = Date().timeIntervalSince(started)
        #expect(got.entries.map(\.url) == [answered])
        #expect(got.failed == [hanging])
        #expect(took < 24, "all read inside one 20 s bound, took \(took) s")
        await ResearchGiven.shared.clear()
    }

    @Test func aGivenPageThatFailedInPreparationIsNotTriedAgain() async {
        await ResearchGiven.shared.clear()
        let url = "https://kanzlei-beispiel.example/"
        let question = "Research this lawyer for me.\n\(url)"
        let calls = Count()
        let fail: @Sendable (String) async throws -> Web.Page = { _ in calls.add(); throw ToolFault("no") }
        let first = await ResearchPrep.readGiven(question, fetch: fail)
        #expect(first.failed == [url])
        #expect(calls.n == 1)
        let again = await ResearchPrep.readGiven(question, fetch: fail)
        #expect(calls.n == 1, "not retried in the run")
        #expect(again.failed == [url])
        await ResearchGiven.shared.clear()
    }

    @Test func aKeptGivenPageExpiresAfterThirtyMinutes() async {
        await ResearchGiven.shared.clear()
        let url = "https://kanzlei-beispiel.example/"
        let page = Web.Page(url: url, title: "Kanzlei Beispiel", text: "Mara Beispiel ist Rechtsanwaeltin in Musterstadt.")
        await ResearchGiven.shared.keep(url, page, now: Date().addingTimeInterval(-1_801))
        let calls = Count()
        let got = await ResearchPrep.readGiven("See \(url)", fetch: { _ in calls.add(); return page })
        #expect(calls.n == 1)
        #expect(got.entries.count == 1)
        await ResearchGiven.shared.clear()
    }

    @Test func refineKeepsAddressesWholeAcrossCuts() {
        let first = "https://eins.example/", second = "https://zwei.example/"
        let question = String(repeating: "x", count: 975) + first
        let answers = String(repeating: "y", count: 30) + " " + second
        let refined = ResearchPrep.refine(question, answers)
        #expect(refined.contains(first))
        #expect(refined.contains(second))
        let url = "https://kanzlei-beispiel.example/"
        let crossing = "Siehe " + String(repeating: "z ", count: 245) + url
        let at = crossing.distance(from: crossing.startIndex, to: crossing.range(of: url)!.lowerBound)
        #expect(at < 500 && at + url.count > 500)
        let ref2 = ResearchPrep.refine("Research this lawyer for me.", crossing)
        #expect(ref2.contains(url), "crossing address kept whole")
        #expect(!ref2.contains("kanzlei-beispie\n") && !ref2.contains("kanzlei-beispi "), "no cut address")
    }

    @MainActor @Test func cancelledGivenReadIsNotStoredAsFailed() async throws {
        await ResearchGiven.shared.clear()
        let url = "https://kanzlei-beispiel.example/"
        let started = Count()
        let task = Task {
            await ResearchPrep.readGiven("Research this lawyer for me.\n\(url)") { _ in
                started.add()
                changed()
                try await hang()
                return Web.Page(url: url, text: "")
            }
        }
        try await until { started.n == 1 }
        task.cancel()
        _ = await task.value
        let calls = Count()
        let page = Web.Page(url: url, title: "Kanzlei Beispiel", text: "Mara Beispiel ist Rechtsanwaeltin in Musterstadt.")
        let got = await ResearchPrep.readGiven("Research this lawyer for me.\n\(url)") { _ in
            calls.add()
            return page
        }
        #expect(calls.n == 1, "a cancelled read is not a failed page")
        #expect(got.entries.count == 1 && got.failed.isEmpty)
        await ResearchGiven.shared.clear()
    }

    @Test func failedGivenPageExpiresAfterThirtyMinutes() async {
        await ResearchGiven.shared.clear()
        let url = "https://kanzlei-beispiel.example/"
        let page = Web.Page(url: url, title: "Kanzlei Beispiel", text: "Mara Beispiel ist Rechtsanwaeltin in Musterstadt.")
        await ResearchGiven.shared.markFailed(url, now: Date().addingTimeInterval(-1_801))
        let calls = Count()
        let got = await ResearchPrep.readGiven("See \(url)") { _ in
            calls.add()
            return page
        }
        #expect(calls.n == 1, "the failure memory expired")
        #expect(got.entries.count == 1 && got.failed.isEmpty)
        await ResearchGiven.shared.clear()
    }

    @Test func aHangingServerIsReportedAsServerFailure() async throws {
        await ResearchGiven.shared.clear()
        let s = try StandIn()
        s.hold("/v1/chat/completions")
        let report = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"),
            question: "Who repairs bicycles in Musterstadt?",
            model: "m",
            depth: .quick,
            plannedLines: [ResearchPlanLine(question: "Bicycle repair", avenues: [PlanAvenue(kind: "official", query: "bicycle repair")])],
            decider: { _, _ in .yes },
            search: { _ in WebFound(hits: [WebHit(title: "Radwerkstatt", url: "https://radwerkstatt.example/", snippet: "")]) },
            fetch: { url in Web.Page(url: url, title: "Radwerkstatt", text: "Radwerkstatt Musterstadt repairs bicycles.") },
            away: { false }
        )
        #expect(report.checkedClaims == 0)
        #expect(report.failReason == "The server stopped answering while the pages were read.")
        await ResearchGiven.shared.clear()
    }

    @Test func writerPromptAndReportAvoidInternalClaimJargon() async throws {
        let sys = DeepResearch.writeSystem("English")
        #expect(!sys.localizedCaseInsensitiveContains("checked claim"))
        #expect(!sys.localizedCaseInsensitiveContains("provided claim"))
        #expect(sys.localizedCaseInsensitiveContains("facts from the sources read"))

        let writerSys = StringsBox()
        let writerUser = StringsBox()
        let s = try StandIn()
        s.on("/v1/chat/completions") { req in
            if let root = JSON.parse(req.body), let msgs = root["messages"]?.items, msgs.count >= 2 {
                let msgSys = msgs[0]["content"]?.text ?? ""
                let msgUser = msgs[1]["content"]?.text ?? ""
                if msgSys.contains("Write a grounded research report") {
                    writerSys.add(msgSys)
                    writerUser.add(msgUser)
                    return .words(#"{"title":"Fees","confidence":"partly","verdict":"Fee is 0 EUR [C1].","sections":[]}"#)
                }
                if msgSys.contains("Write 1 to 3 short web search queries") {
                    return .words(#"{"queries":[]}"#)
                }
            }
            return .words(#"{"source_kind":"official","claims":[{"claim":"Fee is 0 EUR.","quote":"Fee is 0 EUR on page","kind":"fact"}]}"#)
        }
        let report = await DeepResearch.execute(
            server: Server(url: s.url, key: "k"),
            question: "What are Nordbank fees?",
            model: "m",
            depth: .quick,
            plannedLines: [
                ResearchPlanLine(question: "Account fee", avenues: [PlanAvenue(kind: "official", query: "q1")]),
                ResearchPlanLine(question: "Card shipping", avenues: [PlanAvenue(kind: "official", query: "q2")]),
            ],
            decider: { _, _ in .yes },
            search: { q in q == "q1" ? WebFound(hits: [WebHit(title: "A", url: "https://a.example/1", snippet: "")]) : WebFound(hits: []) },
            fetch: { u in Web.Page(url: u, title: "Bank", text: "Fee is 0 EUR on page.") }
        )
        #expect(writerSys.values.count == 1)
        #expect(!writerSys.values[0].localizedCaseInsensitiveContains("checked claim"))
        #expect(!writerSys.values[0].localizedCaseInsensitiveContains("provided claim"))
        #expect(!writerUser.values[0].localizedCaseInsensitiveContains("checked claim"))
        #expect(!writerUser.values[0].localizedCaseInsensitiveContains("provided claim"))
        #expect(writerUser.values[0].localizedCaseInsensitiveContains("facts from the sources read"))
        #expect(!report.text.localizedCaseInsensitiveContains("checked claim"))
        #expect(!report.text.localizedCaseInsensitiveContains("provided claim"))
        #expect(!report.text.localizedCaseInsensitiveContains("claims found"))
        #expect(report.text.contains("1 fact found, 1 confirmed"))
        #expect(report.text.contains("No page read answered this sub-question."))

        let assembled = ResearchReport.assemble(ReportAssembly(
            question: "What are Nordbank fees?",
            proposedTitle: "",
            depth: .quick,
            pagesRead: 0,
            minutes: 1,
            date: Date(timeIntervalSince1970: 1_767_225_600),
            light: LightResult(isLight: true, reasons: ["no sources"]),
            confidence: "open",
            verdict: "",
            sections: [],
            table: nil,
            claims: [],
            disagreements: [],
            unknowns: [],
            sources: [],
            extractedCount: 0,
            unfoundedCount: 0,
            notConfirmedCount: 0,
            modelName: "m"
        ))
        #expect(!assembled.localizedCaseInsensitiveContains("checked claim"))
        #expect(assembled.contains("No source read settled this question."))
    }
}

nonisolated private final class StringsBox: @unchecked Sendable {
    private let lock = NSLock()
    private var items: [String] = []
    func add(_ s: String) { lock.withLock { items.append(s) } }
    var values: [String] { lock.withLock { items } }
}

nonisolated private final class CountMapBox: @unchecked Sendable {
    private let lock = NSLock()
    private var counts: [String: Int] = [:]
    func add(_ s: String) { lock.withLock { counts[s, default: 0] += 1 } }
    func get(_ s: String) -> Int { lock.withLock { counts[s] ?? 0 } }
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
