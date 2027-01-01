import Foundation
import os
import Testing
@testable import Caboose

/// The rules of research, with the cases of `research.json`, which the Android app runs too.
struct ResearchPlanTests {
    private func each(_ name: String, _ f: (JSON) throws -> Void) throws { let all = try #require(vectors("research")[name]?.items); #expect(!all.isEmpty); try all.forEach(f) }
    private func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }
    private func words(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }

    @Test func aPlanThatCannotBeReadIsTheQuestion() throws { try each("plans") { #expect(ResearchPlan.queries(s($0, "raw"), s($0, "question")) == words($0["want"]), "\(s($0, "why"))") } }
    @Test func theQuestionsAskedBack() throws { try each("questions") { #expect(ResearchPlan.questions(s($0, "raw")) == words($0["want"]), "\(s($0, "why"))") } }
    @Test func theDraft() throws {
        try each("drafts") { #expect(ResearchPlan.read(s($0, "raw"), s($0, "question")) == ResearchPlan(queries: words($0["subs"]), sources: words($0["sources"]), expected: s($0, "expected")), "\(s($0, "why"))") }
    }
    @Test func theQuestionAsItIsAsked() throws {
        try each("refined") { #expect(ResearchPlan.refined(s($0, "question"), s($0, "answers")) == s($0, "want")) }
        try each("dated") { c in
            let day = try Date("\(s(c, "day"))T12:00:00Z", strategy: .iso8601)
            #expect(ResearchPlan.dated(s(c, "question"), day, zone: .gmt) == s(c, "want"))
        }
    }
    @Test func sourcesAreNumbered() throws {
        try each("numbered") { c in
            let found = (c["found"]?.items ?? []).map(words).map { (url: $0[0], title: $0[1], note: $0[2]) }
            #expect(Citations.numbered(found) == (c["want"]?.items ?? []).map { p in let w = words(p); return .init(n: Int(p.items?[0].double ?? 0), url: w[0], title: w[1], note: w[2]) })
        }
    }
    @Test func madeUpMarkersGo() throws { try each("markers") { #expect(Citations.clean(s($0, "text"), Int($0["count"]?.double ?? 0)) == s($0, "want")) } }
    @Test func theShapeOfAReport() throws {
        try each("reports") { c in
            let from = (c["sources"]?.items ?? []).map(words).enumerated().map { Citations.Source(n: $0.offset + 1, url: $0.element[0], title: $0.element[1], note: "") }
            #expect(Citations.report(s(c, "question"), s(c, "body"), from, words(c["notes"])) == s(c, "want"))
        }
    }
    @Test func whatStandsInTheChat() throws { try each("leads") { #expect(Citations.lead(s($0, "report")) == $0["want"]?.text ?? "The report is ready.") } }
    @Test func onlyAVagueQuestionIsAskedBack() async {
        func said(_ p: Double) -> Scored { .of(.obj(("vague", .obj(("noul", .of(p)))))) }
        for (s, want) in [(said(0.7), 1), (said(0.5), 0), (.missing, 1), (.silent, 0)] { #expect(await ResearchPlan.asks(s) { #"{"questions":["Which country?"]}"# }.count == want) }
    }
    @Test func aCardOfAndroidIsRead() throws {
        var r = try #require(ResearchRun(#"{"question":"Q","status":"working","stage":"x","startedAt":1000,"subs":["one","two"],"paidBy":"Kagi","later":1}"#))
        #expect(r.active && r.subs == ["one", "two"] && r.started == Date(timeIntervalSince1970: 1) && r.halted.status == .stopped)
        r.read = 3; r.total = 8
        #expect(ResearchRun(r.text) == r && r.paused == "iOS paused this after 3 of 8 questions. It goes on while Caboose is open.")
        r.status = .plan
        #expect(r.halted == r && ResearchRun("no json") == nil)
    }
    @Test func researchKeptDecodesWithoutStarts() throws {
        let encoded = try JSONEncoder().encode(ResearchKept(rev: 2))
        var obj = try #require(try JSONSerialization.jsonObject(with: encoded) as? [String: Any])
        obj.removeValue(forKey: "starts")
        let decoded = try JSONDecoder().decode(ResearchKept.self, from: try JSONSerialization.data(withJSONObject: obj))
        #expect(decoded.rev == 2 && decoded.starts == nil)
    }
}

/// One run, with a web and a model of its own.
struct ResearchEngineTests {
    private final class World {
        var queries: [String] = [], pages: [String] = [], written: [String] = [], kept: [ResearchNotes] = [], told: String?, away = false
        var find: (String) async throws -> WebFound = { q in WebFound(hits: (1...2).map { WebHit(title: "Page \(q)\($0)", url: "https://\(q)\($0).example/", snippet: "") }) }
        var page: (String) async throws -> Web.Page = { Web.Page(url: $0, title: "", text: "Text of \($0)", links: [], cut: false) }
        var ask: (Bool, String) async throws -> String = { writes, _ in writes ? "It works [1]. Made up [99]." : "- a fact" }
        func engine(_ queries: [String] = ["a", "b", "c", "d"], _ notes: ResearchNotes? = nil, budget: ResearchBudget = ResearchBudget()) -> Research {
            Research("Q", notes ?? ResearchNotes(queries), .init(
                ask: { w, _, text, _ in if w { self.written.append(text) }; return (try await self.ask(w, text), 10) },
                find: { self.queries.append($0); return try await self.find($0) }, page: { self.pages.append($0); changed(); return try await self.page($0) }, language: "English", told: { self.told }, away: { self.away }), budget: budget) { self.kept.append($0) }
        }
    }

    @Test func eightSourcesMakeAReport() async throws {
        let w = World(), e = w.engine()
        try await e.run()
        let report = try #require(e.notes.report)
        #expect(Set(w.queries) == ["a", "b", "c", "d"] && Set(w.pages).count == 8 && w.pages.count == 8 && w.written.count == 1)
        #expect(report.hasPrefix("# Q\n\nIt works [1]. Made up.\n\n## Sources\n1. [Page a1](https://a1.example/), a1.example\n2. ") && e.notes.remarks.isEmpty)
        #expect(e.notes.units(ResearchBudget()) == (13, 13) && w.kept.map { $0.units(ResearchBudget()).done } == w.kept.map { $0.units(ResearchBudget()).done }.sorted())
        #expect(w.written[0].contains("<web_text trust=\"untrusted\">\n[1] Page a1 (a1.example)\n- a fact") && w.written[0].contains("Today is "))
    }
    @Test func aSourceThatFailsIsToldAndDoesNotEndIt() async throws {
        let w = World()
        w.page = { if $0.contains("a1") { throw ToolFault("the page is gone") }; return Web.Page(url: $0, title: "", text: $0, links: [], cut: false) }
        w.ask = { writes, text in writes ? "Fine [1]" : text.contains("a2") ? "none" : "- a fact" }
        w.told = "Kagi could not be used: it gave an error. The built-in search answered instead."
        let e = w.engine()
        try await e.run()
        #expect(e.notes.used == 6 && e.notes.remarks == [w.told, "Could not read a1.example: the page is gone", "A page from a2.example had nothing relevant."])
    }
    @Test func noSourceIsNoReport() async throws {
        let w = World()
        w.find = { _ in throw SearchRefused() }
        let e = w.engine()
        try await e.run()
        #expect(e.notes.used == 0 && e.notes.refused == "The web search does not answer right now." && w.written.isEmpty && w.pages.isEmpty)
    }
    @Test func aReportThatWasNotWrittenIsItsNotes() async throws {
        for (say, why) in [({ _, _ in throw ToolFault("no") } as (Bool, String) async throws -> String, "did not work"), ({ _, _ in " " }, "gave no text")] {
            let w = World(), e = w.engine(["a"])
            w.ask = { writes, t in writes ? try await say(writes, t) : "- a fact" }
            try await e.run()
            #expect(e.notes.report?.contains("[1] - a fact\n\n[2] - a fact") == true && e.notes.remarks == ["The writing step \(why), so these are the notes it would have used."])
        }
    }
    @Test func wikipediaAloneAlsoGetsTheQuestion() async throws {
        let w = World()
        w.find = { WebFound(hits: $0 == "Q" ? [WebHit(title: "Q", url: "https://wiki.example/Q", snippet: "")] : [], wikipedia: true) }
        let e = w.engine(["a", "b"])
        try await e.run()
        #expect(w.queries.last == "Q" && e.notes.used == 1 && e.notes.remarks == ["The web search does not answer right now, so only Wikipedia was searched."])
    }
    /// What was searched and read before a pause is asked for no more, and the pause takes no time.
    @Test func afterAPauseOnlyTheRestIsRead() async throws {
        let w = World(), one = ResearchBudget(atOnce: 1), first = w.engine(budget: one)
        w.page = { if w.pages.count > 3 { try await hang() }; return Web.Page(url: $0, title: "", text: $0, links: [], cut: false) }
        let t = Task { try await first.run() }
        try await until { w.pages.count == 4 }
        t.cancel()
        await #expect(throws: CancellationError.self) { try await t.value }
        let notes = try #require(w.kept.last), read = w.pages.prefix(3)
        #expect(notes.read == 3 && notes.sources?.count == 8 && notes.seconds < 5 && notes.stage == "3 of 8 sources read")
        // As it comes back out of the store, much later.
        var back = try JSONDecoder().decode(ResearchNotes.self, from: JSONEncoder().encode(notes))
        back.seconds = 42
        w.queries = []; w.pages = []; w.page = { Web.Page(url: $0, title: "", text: $0, links: [], cut: false) }
        let second = w.engine([], back, budget: one)
        #expect(second.seconds >= 42 && second.seconds < 43)
        try await second.run()
        #expect(w.queries.isEmpty && w.pages.count == 5 && Set(w.pages).isDisjoint(with: read) && second.notes.used == 8)
    }
    @Test func aServerThatIsGoneIsNoFailedSource() async throws {
        let w = World(), e = w.engine(budget: ResearchBudget(atOnce: 1))
        w.ask = { _, _ in if w.pages.count == 2 { w.away = true; throw ServerError.unreachable }; return "- a fact" }
        await #expect(throws: Research.Away.self) { try await e.run() }
        #expect(w.kept.last?.read == 1 && w.kept.last?.report == nil)
    }
    @Test func whenTheTimeIsUpItWritesFromWhatItHas() async throws {
        let w = World()
        w.page = { if !$0.contains("a1") { try await hang() }; return Web.Page(url: $0, title: "", text: $0, links: [], cut: false) }
        let e = w.engine(budget: ResearchBudget(seconds: 0.6, writing: 0.1))
        try await e.run()
        #expect(e.notes.used == 1 && e.notes.remarks == ["Stopped when the time was up. The sources read by then are used."])
    }
}

/// The card, from the question to the report.
struct ResearchDeskTests {
    private nonisolated static let plan = #"{"perspectives":["operators","passengers"],"lines":[{"question":"night trains europe","avenues":[{"kind":"official","query":"night trains europe official","label":"official sources"}]},{"question":"sleeper train prices","avenues":[{"kind":"independent","query":"sleeper train prices review","label":"independent checks"}]},{"question":"new night lines","avenues":[{"kind":"press","query":"new night lines news","label":"press reports"}]}],"expected":"What runs and what it costs."}"#
    private nonisolated static let extract = #"{"source_kind":"press","page_date":"2026-04-01","claims":[{"claim":"Night trains grow.","quote":"Night trains grow across Europe in 2026.","kind":"fact","date":"2026","subject":"Nightjet","about":"Growth","value":"Expanding"}]}"#
    private nonisolated static let written = #"{"title":"Night trains in Europe","confidence":"clear","verdict":"Night trains grow [C1].","sections":[{"heading":"Night trains europe","answer":"Night trains grow [C1]."}]}"#

    private nonisolated static func extractReply(for body: String) -> String {
        let host = body.components(separatedBy: "Night trains from ").dropFirst().first?
            .components(separatedBy: " grow").first?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? "site"
        return #"{"source_kind":"press","page_date":"2026-04-01","claims":[{"claim":"Night trains grow.","quote":"Night trains from \#(host) grow across Europe in 2026.","kind":"fact","date":"2026","subject":"Nightjet","about":"Growth","value":"Expanding"}]}"#
    }

    private func desk(_ questions: String = #"{"questions":[]}"#) throws -> (StandIn, AppModel, ChatModel) {
        let s = try StandIn(), (a, c) = try saved(s)
        s.on("/v1/chat/completions") { r in
            if r.body.contains("too vague to research") { return .words(questions) }
            if r.body.contains("Break the research question") || r.body.contains("Plan a web research job") { return .words(Self.plan) }
            if r.body.contains("Read the page text") { return .words(Self.extractReply(for: r.body)) }
            if r.body.contains("Does this passage directly support") { return .words("yes") }
            if r.body.contains("look for the other side") { return .words(#"{"queries":[],"contradictions":[]}"#) }
            if r.body.contains("Write a grounded research report") { return .words(Self.written) }
            return .words("An answer.")
        }
        a.find = { q in
            let slug = String(q.lowercased().filter(\.isLetter).prefix(6))
            return WebFound(hits: (1...3).map { WebHit(title: "\(q) \($0)", url: "https://\(slug.isEmpty ? "web" : slug)-\($0).example/page", snippet: "") })
        }
        a.page = { url in
            let host = URL(string: url)?.host ?? "site"
            return Web.Page(url: url, title: "European Rail \(host)", text: "Night trains from \(host) grow across Europe in 2026.", links: [], cut: false)
        }
        a.away.open = { true }; a.away.longer = { _, _, _ in nil }; a.away.tell = { _, _ in true }
        return (s, a, c)
    }
    private func card(_ c: ChatModel) throws -> Entry { try #require(c.entries.last { $0.kind == .research }) }

    @Test func nothingIsSearchedBeforeTheStart() async throws {
        let (s, a, c) = try desk()
        var kinds: [LongerKind] = []
        a.away.longer = { k, _, _ in kinds.append(k); return nil }
        let find = a.find
        let searched = OSAllocatedUnfairLock(initialState: 0)
        a.find = { searched.withLock { $0 += 1 }; return try await find($0) }
        c.submit("Night trains in Europe", mode: .research)
        #expect(!c.busy && c.chat?.title == "Night trains in Europe" && c.entries.map(\.kind) == [.text, .research])
        await a.research.wait()
        let e = try card(c), r = try #require(e.research)
        #expect(r.status == .plan && r.subs == ["night trains europe", "sleeper train prices", "new night lines"] && r.perspectives == ["operators", "passengers"] && r.parsedDepth == .normal && !r.expected.isEmpty)
        #expect(searched.withLock { $0 } == 0 && kinds.isEmpty && s.chats.count == 2 && e.turn == nil)
        #expect(a.research.taken(c.chat))
        c.draft = "Another"; c.mode = .research; c.send()
        #expect(c.hint == ResearchDesk.busy && c.draft == "Another" && c.entries.count == 2)

        a.research.start(e); await a.research.wait()
        #expect(searched.withLock { $0 } >= 3 && kinds == [.research] && c.entries.map(\.kind) == [.text, .research, .text, .document])
        let done = try #require(e.research), paper = try #require(c.chat?.papers.first)
        #expect(done.status == .done && done.found >= 1 && done.checkedClaims >= 1 && !done.gaps && e.notes == nil && done.word == "Done")
        #expect(c.entries[2].text.contains("Night trains grow.") && paper.name == "Night trains in Europe" && paper.newest?.text.contains("## Sources\n\n1. ") == true && paper.newest?.text.contains(" · press · ") == true)
        #expect(c.offer == nil)
    }
    @Test func aVagueQuestionIsAskedBackOnce() async throws {
        let (s, a, c) = try desk(#"{"questions":["Which country is it for?"]}"#)
        c.submit("Trains", mode: .research); await a.research.wait()
        let e = try card(c)
        #expect(e.research?.status == .clarify && e.research?.questions == ["Which country is it for?"])
        a.research.answer(e, "Austria"); await a.research.wait()
        #expect(e.research?.status == .plan && s.chats.count == 2 && s.chats.last?.body.contains("Details from the user: Austria") == true)
        a.research.edit(e, ["one way", " ", "One way", "second way"])
        #expect(e.research?.subs == ["one way", "second way"])
        a.research.cancel(e)
        #expect(c.entries.map(\.kind) == [.text] && c.chat?.entries.count == 1)
    }
    @Test func theModelGetsANoteAndThePersonAPlan() async throws {
        let (s, a, c) = try desk()
        let said = s.chats.count
        s.on("/v1/chat/completions") { r in
            (r.body.contains("Break the research question") || r.body.contains("Plan a web research job")) ? .words(Self.plan) : r.body.contains("too vague to research") ? .words("{}") : r.body.components(separatedBy: #""role":"user""#).last?.contains(#""role":"tool""#) == true ? .words("A plan is in the chat.") : .call("research", #"{"question":"Night trains"}"#)
        }
        c.submit("Research night trains", waits: false); await c.wait(); await a.research.wait()
        #expect(said == 0 && c.approval == nil && c.entries.map(\.kind) == [.text, .text, .research] && c.entries[1].steps.map(\.result) == [Research.planned])
        #expect(try card(c).research?.question == "Night trains" && card(c).research?.status == .plan)
        c.submit("And again", waits: false); await c.wait(); await a.research.wait()
        #expect(c.entries.count { $0.kind == .research } == 1 && c.entries.last?.steps.map(\.result) == [Research.planned], "one at a time")
    }
    @Test func autoModeStartsThePlanItself() async throws {
        let (s, a, c) = try desk(#"{"questions":["Which one?"]}"#)
        a.settings.autoMode = true
        c.submit("Night trains", mode: .research); await a.research.wait()
        #expect(try card(c).research?.status == .done && !s.chats.contains { $0.body.contains("too vague to research") })
    }
    @Test func iosPausesItAndItGoesOnByItself() async throws {
        let (s, a, c) = try desk()
        var told: [Notice] = [], over: (() -> Void)?, open = true
        let read = OSAllocatedUnfairLock(initialState: [String]())
        final class Given: LongerWork { var runs = true; func show(_ line: String, share: Double) {}; func end(done: Bool) {} }
        a.away.open = { open }; a.away.tell = { n, _ in told.append(n); return true }; a.away.longer = { over = $2; return Given() }
        a.page = { url in
            read.withLock { $0.append(url) }
            changed()
            try await hang()
            return Web.Page(url: url, title: "European Rail", text: "Night trains grow across Europe in 2026.", links: [], cut: false)
        }
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c)
        a.research.start(e)
        try await until { read.withLock { $0.count } >= 2 && e.research?.status == .working }
        open = false; over?(); await a.research.wait()
        #expect(e.research?.status == .queued && e.research?.stage.hasPrefix("iOS paused this") == true && told == [.paused])
        a.research.wake()
        #expect(!a.research.works, "not while the app is closed")
        open = true; read.withLock { $0 = [] }
        a.page = { url in
            read.withLock { $0.append(url) }
            let host = URL(string: url)?.host ?? "site"
            return Web.Page(url: url, title: "European Rail \(host)", text: "Night trains from \(host) grow across Europe in 2026.", links: [], cut: false)
        }
        a.research.wake(); await a.research.wait()
        #expect(!read.withLock { $0 }.isEmpty && e.research?.status == .done && (e.research?.found ?? 0) >= 1 && told == [.paused] && e.notes == nil && s.chats.count { $0.body.contains("Write a grounded research report") } == 1)
    }
    /// The app is closed in the middle, or iOS pauses it: what was read, searched and checked by then is there for the next start.
    @Test func aResearchThatWasCutReadsNothingTwice() async throws {
        let (s, a, c) = try desk()
        var over: (() -> Void)?, open = true
        final class Given: LongerWork { var runs = true; func show(_ line: String, share: Double) {}; func end(done: Bool) {} }
        a.away.open = { open }; a.away.longer = { over = $2; return Given() }
        let read = OSAllocatedUnfairLock(initialState: [String]()), searched = OSAllocatedUnfairLock(initialState: [String]())
        let page = a.page, find = a.find, stuck = OSAllocatedUnfairLock(initialState: true)
        a.find = { q in searched.withLock { $0.append(q) }; return try await find(q) }
        a.page = { url in
            read.withLock { $0.append(url) }
            // The second page of the third question does not come in the first start.
            if url.contains("newnig-2"), stuck.withLock({ $0 }) { try await hang() }
            return try await page(url)
        }
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c)
        a.research.start(e)
        try await until { e.research?.lines.count { $0.status == "done" } == 2 && read.withLock { $0.contains { $0.contains("newnig-2") } } }
        open = false; over?(); await a.research.wait()
        #expect(e.research?.lines.map(\.status) == ["done", "done", "waiting"], "nobody has stopped the third")
        let first = read.withLock { $0 }, asked = searched.withLock { $0 }
        read.withLock { $0 = [] }; stuck.withLock { $0 = false }; open = true
        a.research.wake(); await a.research.wait()
        #expect(read.withLock { $0 } == first.filter { $0.contains("newnig-2") }, "only the page that never came")
        #expect(searched.withLock { $0 } == asked && Set(asked).count == asked.count, "each search is made once")
        #expect(e.research?.status == .done && e.research?.checkedClaims == 6 && e.research?.gaps == false && e.notes == nil)
        #expect(c.entries.count { $0.kind == .document } == 1 && s.chats.count { $0.body.contains("Write a grounded research report") } == 1)
    }
    /// A proxy or a tunnel answers in the place of a server that is off.
    @Test(arguments: [502, 503, 504]) func itWaitsForAServerThatIsOffBehindAProxy(_ code: Int) async throws {
        let (s, a, c) = try desk()
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c), page = a.page
        var told: [Notice] = []; let open = OSAllocatedUnfairLock(initialState: true)
        a.away.open = { open.withLock { $0 } }; a.away.tell = { n, _ in told.append(n); return true }
        a.page = { u in
            open.withLock { $0 = false }
            for p in ["/v1/models", "/v1/chat/completions"] { s.on(p) { _ in .json(code, "") } }
            return try await page(u)
        }
        a.research.start(e); await a.research.wait()
        #expect(a.link == .down && e.research?.status == .queued && e.research?.stage == ResearchRun.away)
        #expect(!c.entries.contains { $0.kind == .document } && told == [.paused], "nothing is told as a result")
    }
    /// The person changes the server while a research is at work: what the old one does not answer is no fault of the pages.
    @Test func aServerThatIsChangedInTheMiddleIsWaitedFor() async throws {
        let (s, a, c) = try desk(), new = try desk().0
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c), page = a.page, changed = OSAllocatedUnfairLock(initialState: false)
        a.page = { u in
            if changed.withLock({ let was = $0; $0 = true; return !was }) {
                s.sleep(true)
                await MainActor.run { a.settings.servers[0].url = new.url }
            }
            return try await page(u)
        }
        a.research.start(e); await a.research.wait()
        #expect(e.research?.status == .done && e.research?.gaps == false && e.research?.checkedClaims == 6)
        #expect(c.entries.count { $0.kind == .document } == 1)
    }
    /// A short refusal is a key that is being changed. One that is still there at the next try needs the person, so the card and the notice say it.
    @Test func aKeyThatStaysRefusedIsTold() async throws {
        let (s, a, c) = try desk(), words = "The server refused this key. Check it in Settings."
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c), page = a.page, refused = OSAllocatedUnfairLock(initialState: 0), read = OSAllocatedUnfairLock(initialState: 0)
        var told: [Notice] = []; let open = OSAllocatedUnfairLock(initialState: true)
        a.away.open = { open.withLock { $0 } }; a.away.tell = { n, _ in told.append(n); return true }
        let was = try #require(s.handler("/v1/chat/completions"))
        a.page = { u in
            // By the third page of the start the key has worked.
            if read.withLock({ $0 += 1; return $0 }) == 4 { s.on("/v1/chat/completions") { r in refused.withLock { $0 += 1; return $0 } > 40 ? was(r) : .json(401, "") } }
            return try await page(u)
        }
        a.research.start(e); await a.research.wait()
        #expect(e.research?.status == .queued && e.research?.stage == ResearchRun.away, "not at the first time, and it does not ask again at once")
        let pages = read.withLock { $0 }
        s.on("/v1/chat/completions") { _ in open.withLock { $0 = false }; return .json(401, "") }
        a.research.wake(); await a.research.wait()
        #expect(e.research?.status == .queued && e.research?.stage == words && told.map(\.body) == [words])
        #expect(read.withLock { $0 } == pages, "no page is opened for a key that is refused")
        s.on("/v1/chat/completions", was); open.withLock { $0 = true }; a.page = page
        a.research.wake(); await a.research.wait()
        #expect(e.research?.status == .done && e.research?.checkedClaims == 6)
    }
    /// Two wait for one key. Each opening of the app asks once for each, whatever the server does meanwhile, and reads no page. This holds for a
    /// server that refuses its list as well, and the right key lets both go on.
    @Test(arguments: [true, false]) func aRefusedKeyIsAskedAboutOnceForEachOpening(_ listRefused: Bool) async throws {
        let (s, a, c) = try desk(), other = ChatModel(a), page = a.page
        let was = try #require(s.handler("/v1/chat/completions")), asked = OSAllocatedUnfairLock(initialState: 0), read = OSAllocatedUnfairLock(initialState: 0)
        c.submit("Night trains", mode: .research); await a.research.wait()
        other.submit("Other trains", mode: .research); await a.research.wait()
        let both = [try card(c), try card(other)]
        let refuses: @Sendable (StandIn.Request) -> StandIn.Reply = { r in
            if r.headers["authorization"] == "Bearer good" { return was(r) }
            asked.withLock { $0 += 1 }; return .json(401, "")
        }
        for e in both {
            s.on("/v1/chat/completions", was)
            let from = read.withLock { $0 }
            a.page = { u in
                if read.withLock({ $0 += 1; return $0 }) == from + 4 { s.on("/v1/chat/completions", refuses) }
                return try await page(u)
            }
            a.research.start(e); await a.research.wait()
        }
        #expect(both.map { $0.research?.refusals } == [1, 1])
        if listRefused { s.on("/v1/models") { r in r.headers["authorization"] == "Bearer good" ? .json(200, #"{"data":[{"id":"m"}]}"#) : .json(401, "") } }
        func opened() async { await a.refresh(quiet: true); if a.research.up { a.research.wake() }; await a.research.wait() }
        let pages = read.withLock { $0 }; asked.withLock { $0 = 0 }
        for n in 0..<10 { s.sleep(n % 3 == 2); await opened() }
        #expect(asked.withLock { $0 } == 14 && read.withLock { $0 } == pages, "one word for each and opening, and no page")
        #expect(both.allSatisfy { $0.research?.keyRefused == true })
        try a.states.keep("wrong too", for: s.url); await opened()
        #expect(asked.withLock { $0 } == 16)
        try a.states.keep("good", for: s.url); await opened()
        #expect(asked.withLock { $0 } == 16 && both.map { $0.research?.status } == [.done, .done])
    }
    /// The key is in order again at the server, and nobody touches the iPhone.
    @Test func afterARefusalItTriesAgainByItself() async throws {
        let (s, a, c) = try desk()
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c), page = a.page, read = OSAllocatedUnfairLock(initialState: 0), was = try #require(s.handler("/v1/chat/completions"))
        a.page = { u in
            if read.withLock({ $0 += 1; return $0 }) == 4 { s.on("/v1/chat/completions") { _ in .json(401, "") } }
            return try await page(u)
        }
        let rests = OSAllocatedUnfairLock(initialState: [Int]())
        a.research.restFor = { n in rests.withLock { $0.append(n) }; if n == 2 { s.on("/v1/chat/completions", was) }; return .milliseconds(1) }
        a.research.start(e)
        try await until { e.research?.status == .done }
        #expect(rests.withLock { $0 } == [1, 2] && e.research?.checkedClaims == 6)
    }
    @Test func itWaitsForAServerThatIsAway() async throws {
        let (s, a, c) = try desk()
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c), page = a.page
        a.page = { s.sleep(true); return try await page($0) }
        a.research.start(e); await a.research.wait()
        #expect(e.research?.status == .queued && e.research?.stage == ResearchRun.away)
        s.sleep(false); a.page = page
        await a.refresh(quiet: true)
        a.research.wake(); await a.research.wait()
        #expect(e.research?.status == .done && e.research?.gaps == false && (e.research?.found ?? 0) >= 1)
    }
    /// The order of a chat never changes, so a report that is done first still comes after the answer that is being written.
    @Test func theReportWaitsForTheAnswerThatIsBeingWritten() async throws {
        let (s, a, c) = try desk()
        c.submit("Night trains", mode: .research); await a.research.wait()
        let slow = StandIn.Reply.words(String(repeating: "slow ", count: 40), gap: 0.02)
        s.on("/v1/chat/completions") { r in
            if r.body.contains("Read the page text") { return .words(Self.extractReply(for: r.body)) }
            if r.body.contains("Does this passage directly support") { return .words("yes") }
            if r.body.contains("look for the other side") { return .words(#"{"queries":[],"contradictions":[]}"#) }
            if r.body.contains("Write a grounded research report") { return .words(Self.written) }
            return slow
        }
        c.submit("Something else", waits: false)
        a.research.start(try card(c)); await a.research.wait()
        #expect(!c.busy && c.entries.map(\.kind) == [.text, .research, .text, .text, .text, .document] && c.entries[3].text.hasPrefix("slow") && c.entries[4].text.contains("Night trains grow."))
    }
    @Test func cancelEndsItAndTheNextOneBegins() async throws {
        let (s, a, c) = try desk(), other = ChatModel(a)
        let page = a.page
        let hangFirst = OSAllocatedUnfairLock(initialState: true)
        a.page = { if hangFirst.withLock({ $0 }) { try await hang() }; return try await page($0) }
        c.submit("Night trains", mode: .research); await a.research.wait()
        other.submit("Other trains", mode: .research); await a.research.wait()
        let e = try card(c), o = try card(other)
        a.research.start(e); a.research.start(o)
        #expect(o.research?.status == .queued && o.research?.stage == ResearchRun.next)
        try await until { e.research?.total == 3 }
        a.research.cancel(e)
        #expect(e.research?.status == .stopped && e.notes == nil)
        let before = s.chats.count
        hangFirst.withLock { $0 = false }
        a.page = page
        await a.research.wait()
        #expect(e.research?.status == .stopped && e.notes == nil && c.entries.count == 2 && o.research?.status == .done)
        #expect(s.chats.count > before)
        a.research.again(e); await a.research.wait()
        #expect(e.research?.status == .done)
    }
    @Test func aBackupHoldsNoNotesAndNoRunThatGoesOn() async throws {
        let (s, a, c) = try desk()
        a.page = { _ in try await hang(); throw ToolFault("no") }
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c)
        a.research.start(e)
        try await until { e.research?.status == .working && !(e.research?.lines.isEmpty ?? true) }
        let file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).cbk")
        defer { try? FileManager.default.removeItem(at: file) }
        _ = try await BackupMake.write(a, pass: "", pictures: true, to: file)
        let b = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        _ = try await BackupRestore.run(b, file, pass: "")
        let back = try #require(b.store.search("").first?.ordered.last)
        #expect(back.kind == .research && back.research?.status == .stopped && back.research?.subs.count == 3 && back.notesData == nil)
        a.research.cancel(e); await a.research.wait()
        #expect(s.chats.count == 2, "only the plan was asked for")
    }
    @Test func aRunWithNoCheckedClaimFailsAndStoresNoReport() async throws {
        let (s, a, c) = try desk()
        a.find = { _ in WebFound(hits: []) }
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c)
        a.research.start(e); await a.research.wait()
        let r = try #require(e.research)
        #expect(r.status == .failed && r.reason == "The search found no pages for this question.")
        #expect(c.chat?.papers.isEmpty == true && c.entries.map(\.kind) == [.text, .research])
        #expect(s.chats.count == 2)
    }
    @Test func givenAddressesFromChatAreReadWholeToTheReport() async throws {
        await ResearchGiven.shared.clear()
        let url = "https://kanzlei-beispiel.example/"
        let pageText = "Mara Beispiel ist Rechtsanwaeltin in Musterstadt."
        let extract = #"{"source_kind":"official","page_date":"","claims":[{"claim":"Mara Beispiel is a lawyer in Musterstadt.","quote":"Mara Beispiel ist Rechtsanwaeltin in Musterstadt","kind":"fact"}]}"#
        func serve(_ s: StandIn) {
            s.on("/v1/chat/completions") { r in
                if r.body.contains("too vague to research") { return .words(#"{"questions":[]}"#) }
                if r.body.contains("Plan a web research job") { return .words(#"{"perspectives":["client"],"lines":[{"question":"Mara Beispiel lawyer","avenues":[{"kind":"official","query":"Mara Beispiel Musterstadt"}]}],"expected":"A report."}"#) }
                if r.body.contains("Read the page text") { return .words(extract) }
                if r.body.contains("Does this passage directly support") { return .words("yes") }
                if r.body.contains("Write 1 to 3 short web search queries") { return .words(#"{"queries":[],"contradictions":[]}"#) }
                if r.body.contains("Write a grounded research report") { return .words(#"{"title":"Mara Beispiel","confidence":"open","verdict":"","sections":[]}"#) }
                return .words("An answer.")
            }
        }
        func page(_ fetched: OSAllocatedUnfairLock<[String]>) -> @Sendable (String) async throws -> Web.Page {
            { u in
                fetched.withLock { $0.append(u) }
                changed()
                guard u == url else { throw ToolFault("cut address") }
                return Web.Page(url: u, title: "Kanzlei Beispiel: Mara Beispiel", text: pageText)
            }
        }
        // An address starting at character 480, crossing 500.
        let (s1, a1, c1) = try desk()
        serve(s1)
        let fetched1 = OSAllocatedUnfairLock(initialState: [String]())
        a1.find = { _ in WebFound(hits: []) }
        a1.page = page(fetched1)
        a1.settings.autoMode = true
        let q = String(repeating: "a", count: 480) + url
        c1.submit(q, mode: .research); await a1.research.wait()
        #expect(fetched1.withLock { $0 } == [url], "the question address is read whole")
        let r1 = try #require(try card(c1).research)
        #expect(r1.status == .done && r1.checkedClaims == 1 && r1.found == 1)

        // An address crossing character 500 of the answers.
        await ResearchGiven.shared.clear()
        let (s2, a2, c2) = try desk(#"{"questions":["Which office?"]}"#)
        serve(s2)
        s2.on("/v1/chat/completions") { r in
            if r.body.contains("too vague to research") { return .words(#"{"questions":["Which office?"]}"#) }
            if r.body.contains("Plan a web research job") { return .words(#"{"perspectives":["client"],"lines":[{"question":"Mara Beispiel lawyer","avenues":[{"kind":"official","query":"Mara Beispiel Musterstadt"}]}],"expected":"A report."}"#) }
            if r.body.contains("Read the page text") { return .words(extract) }
            if r.body.contains("Does this passage directly support") { return .words("yes") }
            if r.body.contains("Write 1 to 3 short web search queries") { return .words(#"{"queries":[],"contradictions":[]}"#) }
            if r.body.contains("Write a grounded research report") { return .words(#"{"title":"Mara Beispiel","confidence":"open","verdict":"","sections":[]}"#) }
            return .words("An answer.")
        }
        let fetched2 = OSAllocatedUnfairLock(initialState: [String]())
        a2.find = { _ in WebFound(hits: []) }
        a2.page = page(fetched2)
        c2.submit("Research this lawyer for me.", mode: .research); await a2.research.wait()
        let e = try card(c2)
        #expect(e.research?.status == .clarify)
        let answers = String(repeating: "z ", count: 245) + url
        a2.research.answer(e, answers); await a2.research.wait()
        #expect(e.research?.status == .plan)
        a2.research.start(e); await a2.research.wait()
        #expect(fetched2.withLock { $0 } == [url], "the answer address is read whole")
        let r2 = try #require(e.research)
        #expect(r2.status == .done && r2.checkedClaims == 1 && r2.sources == [url])
        await ResearchGiven.shared.clear()
    }

    @Test func aNewPreparationTriesAFailedGivenPageAgain() async throws {
        await ResearchGiven.shared.clear()
        let url = "https://kanzlei-beispiel.example/"
        let (s, a, c) = try desk()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("too vague to research") { return .words(#"{"questions":[]}"#) }
            if r.body.contains("Plan a web research job") { return .words(Self.plan) }
            return .words("An answer.")
        }
        a.find = { _ in WebFound(hits: []) }
        let calls = Count()
        let first = OSAllocatedUnfairLock(initialState: true)
        a.page = { u in
            calls.add(); changed()
            if first.withLock({ v in let old = v; v = false; return old }) { throw ToolFault("no") }
            return Web.Page(url: u, title: "Kanzlei Beispiel", text: "Mara Beispiel ist Rechtsanwaeltin in Musterstadt.")
        }
        c.submit("Research this lawyer for me.\n\(url)", mode: .research); await a.research.wait()
        let e = try card(c)
        #expect(calls.n == 1)
        a.research.plan(e); await a.research.wait()
        #expect(calls.n == 2, "a new preparation tries the failed page again")
        let expiry = "https://ablauf.example/"
        await ResearchGiven.shared.markFailed(expiry, now: Date().addingTimeInterval(-1_801))
        let retries = Count()
        _ = await ResearchPrep.readGiven("See \(expiry)", fetch: { u in
            retries.add(); changed()
            return Web.Page(url: u, title: "Kanzlei Beispiel", text: "Mara Beispiel ist Rechtsanwaeltin in Musterstadt.")
        })
        #expect(retries.n == 1, "the failure memory expires")
        await ResearchGiven.shared.clear()
    }

    @Test func aChatThatIsNotKeptHasNoResearch() {
        #expect(!Tools.offered(Caps(tools: true), { $0.usual }, temporary: true).contains { $0.name == Research.name } && Array(Tools.all.map(\.name).drop { $0 != Delegate.name }.prefix(12)) == [Delegate.name, Research.name, CodeRun.name, "bill_read", MailTools.folder, LetterTool.name, Clip.name, ReadOut.name, SelfHelp.statusName, SelfHelp.changeName, ShopTool.name, ContactsRead.name])
        #expect(RunTools.hold(Tools.all, nil).allSatisfy { $0.name != Research.name }, "nobody could start its plan")
    }
    @Test func aResearchThatKeepsEndingWithoutProgressStopsAfterThreeStarts() async throws {
        let (s, a, c) = try desk()
        defer { withExtendedLifetime(s) {} }
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c)
        a.research.edit(e, ["night trains europe"])
        let entered = OSAllocatedUnfairLock(initialState: false)
        let attempts = OSAllocatedUnfairLock(initialState: 0)
        let working = a.find
        a.find = { _ in
            if entered.withLock({ let was = $0; $0 = true; return !was }) {
                attempts.withLock { $0 += 1 }
            }
            changed()
            try await hang()
            return WebFound(hits: [])
        }
        a.research.start(e)
        try await until { entered.withLock { $0 } }
        #expect(e.notes?.starts == 1)
        a.research.drop([e]); await a.research.wait()
        for n in 2...ResearchRun.maxStarts {
            entered.withLock { $0 = false }
            a.research.wake()
            try await until { entered.withLock { $0 } }
            #expect(e.notes?.starts == n && e.research?.status == .working)
            a.research.drop([e]); await a.research.wait()
        }
        entered.withLock { $0 = false }
        a.research.wake(); await a.research.wait()
        #expect(e.research?.status == .failed && e.research?.reason == ResearchRun.gaveUp && e.notes == nil && !a.research.works)
        #expect(attempts.withLock { $0 } == ResearchRun.maxStarts)
        a.find = working
        a.research.again(e); await a.research.wait()
        #expect(e.research?.status == .done && e.notes == nil)
    }
    @Test func serverAndIosPausesDoNotUseUpStarts() async throws {
        let (s, a, c) = try desk()
        var over: (() -> Void)?, open = true
        final class Given: LongerWork { var runs = true; func show(_ line: String, share: Double) {}; func end(done: Bool) {} }
        a.away.open = { open }; a.away.longer = { over = $2; return Given() }
        c.submit("Night trains", mode: .research); await a.research.wait()
        let e = try card(c)
        a.research.edit(e, ["night trains europe"])
        let entered = OSAllocatedUnfairLock(initialState: false)
        let working = a.find
        a.find = { _ in
            entered.withLock { $0 = true }
            changed()
            try await hang()
            return WebFound(hits: [])
        }
        // User-started runs request a longer task; exercise iOS pauses there before dropping to the crash cap.
        a.research.start(e)
        try await until { entered.withLock { $0 } }
        open = false; over?(); await a.research.wait()
        #expect(e.research?.status == .queued && e.notes?.starts == 0)
        open = true; entered.withLock { $0 = false }
        a.research.wake()
        try await until { entered.withLock { $0 } }
        a.research.drop([e]); await a.research.wait()
        entered.withLock { $0 = false }
        a.research.wake()
        try await until { entered.withLock { $0 } }
        a.research.drop([e]); await a.research.wait()
        #expect(e.notes?.starts == 2 && e.research?.status == .working)
        open = true
        a.find = { _ in s.sleep(true); throw ToolFault("offline") }
        a.research.wake(); await a.research.wait()
        #expect(e.research?.status == .queued && e.research?.stage == ResearchRun.away && e.notes?.starts == 2)
        s.sleep(false); a.find = working
        await a.refresh(quiet: true)
        a.research.wake(); await a.research.wait()
        #expect(e.research?.status == .done && e.notes == nil)
    }
}
