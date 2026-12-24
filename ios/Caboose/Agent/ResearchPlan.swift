import Foundation

nonisolated struct PlanAvenue: Codable, Equatable, Sendable {
    var kind: String
    var query: String
    var label: String

    init(kind: String, query: String, label: String = "") {
        self.kind = kind
        self.query = query
        self.label = label
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? SourceKind.press.key
        query = try c.decodeIfPresent(String.self, forKey: .query) ?? ""
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
    }
}

nonisolated struct ResearchPlanLine: Codable, Equatable, Sendable {
    var question: String
    var avenues: [PlanAvenue]

    init(question: String, avenues: [PlanAvenue] = []) {
        self.question = question
        self.avenues = avenues
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        question = try c.decodeIfPresent(String.self, forKey: .question) ?? ""
        avenues = try c.decodeIfPresent([PlanAvenue].self, forKey: .avenues) ?? []
    }
}

nonisolated struct DeepPlanDraft: Equatable, Sendable {
    var lines: [ResearchPlanLine]
    var sources: [String] = []
    var perspectives: [String] = []
    var expected = ""
    var usedFallback = false
}

nonisolated struct ResearchDraft: Equatable, Sendable {
    let subquestions: [String]
    let expected: String
}

/// Legacy and deep planning parsers. Keeps `research.json` parity while adding multi-line avenues.
nonisolated struct ResearchPlan: Equatable, Sendable {
    let queries: [String]
    let sources: [String]
    let expected: String

    static let fewest = 3, most = 6, usual = "A short report with numbered sources."
    static let draft = "Plan a web research job. Reply with JSON only: {\"sub_questions\":[3 to 6 short search queries from different angles],\"expected\":\"one sentence\"}."
    static let vague = Question(name: "vague", words: "Is this research question too vague or underspecified to search well without asking the user for more detail?")
    static let limit = 0.6
    static let clarify = "Decide whether this research question is too vague to research well. If it is clear enough, reply {\"questions\":[]}. "
        + "Otherwise ask up to three short questions that would most narrow what to look for, such as scope, timeframe, place, or what kind of sources matter. "
        + "Only ask what actually changes the research. Reply with JSON only: {\"questions\":[...]}."

    static func queries(_ raw: String, _ question: String) -> [String] {
        queries(object(raw)?["queries"], question)
    }

    private static func queries(_ list: JSON?, _ question: String) -> [String] {
        let q = String(tidy(question).prefix(300))
        let out = Array(once((list?.items ?? []).compactMap(\.text).map { tidy($0) }.filter { $0.count >= 3 && $0.count <= 200 && !$0.contains("\n") }).prefix(most))
        if out.isEmpty { return q.isEmpty ? [] : [q] }
        if out.count >= fewest || out.contains(where: { $0.caseInsensitiveCompare(q) == .orderedSame }) { return out }
        return q.isEmpty ? out : Array((out + [q]).prefix(most))
    }

    static func read(_ raw: String, _ question: String) -> ResearchPlan {
        let o = object(raw)
        let qs = queries(o?["sub_questions"]?.items == nil ? (o?["subquestions"]?.items == nil ? o?["queries"] : o?["subquestions"]) : o?["sub_questions"], question)
        let srcs = once((o?["sources"]?.items ?? []).compactMap(\.text).map { tidy($0) }.filter { !$0.isEmpty && !$0.contains("\n") }.map { shorten($0, 90) })
        let expected = line(o?["expected"]?.text ?? "")
        return ResearchPlan(queries: qs, sources: Array(srcs.prefix(4)), expected: expected.isEmpty ? usual : shorten(expected, 300))
    }

    static func edited(_ all: [String]) -> [String] {
        Array(once(all.map { String(tidy($0).prefix(200)) }.filter { $0.count >= 3 }).prefix(most))
    }

    static func questions(_ raw: String) -> [String] {
        Array(once((object(raw)?["questions"]?.items ?? []).compactMap(\.text).map { line($0) }.filter { (5...160).contains($0.count) }).prefix(3))
    }

    static func asks(_ said: Scored, _ ask: () async -> String) async -> [String] {
        switch said {
        case .of: if (said.chance(vague.name) ?? 1.0) < limit { return [] }
        case .missing, .unread: break
        case .silent: return []
        }
        return questions(await ask())
    }

    static func refined(_ question: String, _ answers: String) -> String {
        let q = tidy(question), a = line(answers)
        guard !a.isEmpty else { return q }
        let addrs = PageReading.addresses(question + "\n" + answers)
        let base = "\(q)\nDetails from the user: \(PageReading.cutWithoutSplit(a, 500))"
        var missing = addrs.filter { !base.contains($0) }
        if base.count <= 1_000 && missing.isEmpty { return base }
        var head = base
        for _ in 0..<(addrs.count + 3) {
            let tail = missing.isEmpty ? "" : "\n" + missing.joined(separator: " ")
            let room = max(0, 1_000 - tail.count)
            head = PageReading.cutWithoutSplit(base, room).trimmingCharacters(in: .whitespacesAndNewlines)
            let still = addrs.filter { !head.contains($0) }
            if still.isEmpty { return head }
            if still.count == missing.count && still.allSatisfy({ missing.contains($0) }) {
                return head + "\n" + still.joined(separator: " ")
            }
            missing = still
        }
        let tail = missing.isEmpty ? "" : "\n" + missing.joined(separator: " ")
        let room = max(0, 1_000 - tail.count)
        return PageReading.cutWithoutSplit(base, room).trimmingCharacters(in: .whitespacesAndNewlines) + tail
    }

    static func dated(_ question: String, _ on: Date = .now, zone: TimeZone = .current) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = zone
        f.dateFormat = "d MMMM yyyy"
        return "\(question)\n\nToday is \(f.string(from: on))."
    }

    private static func object(_ raw: String) -> JSON? {
        guard let a = raw.firstIndex(of: "{"), let b = raw.lastIndex(of: "}"), a <= b else { return nil }
        return JSON.parse(String(raw[a...b]))
    }

    private static func once(_ all: [String]) -> [String] {
        var seen = Set<String>()
        return all.filter { seen.insert($0.lowercased()).inserted }
    }

    private static func tidy(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }
    static func line(_ s: String) -> String { s.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
    static func shorten(_ s: String, _ most: Int) -> String { s.count <= most ? s : String(s.prefix(max(0, most - 3))) + "..." }
}

/// Pages the person gave as addresses, kept in memory for the next run.
actor ResearchGiven {
    static let shared = ResearchGiven()
    private let keepAge: TimeInterval = 1_800
    private var held: [String: (page: Web.Page, at: Date)] = [:]
    private var failed: [String: Date] = [:]

    func recall(_ url: String, now: Date = .now) -> Web.Page? {
        let key = Citations.key(url)
        guard let h = held[key] else { return nil }
        guard now.timeIntervalSince(h.at) < keepAge else { held[key] = nil; return nil }
        return h.page
    }

    func failed(_ url: String, now: Date = .now) -> Bool {
        let key = Citations.key(url)
        guard let at = failed[key] else { return false }
        guard now.timeIntervalSince(at) < keepAge else { failed[key] = nil; return false }
        return true
    }

    func markFailed(_ url: String, now: Date = .now) {
        failed[Citations.key(url)] = now
        if failed.count > 24 { failed = failed.filter { now.timeIntervalSince($0.value) < keepAge } }
    }

    func keep(_ url: String, _ page: Web.Page, now: Date = .now) {
        var keys = Set([key(url)])
        if !page.url.isEmpty { keys.insert(key(page.url)) }
        for k in keys { held[k] = (page, now); failed.removeValue(forKey: k) }
        if held.count > 12 { held = held.filter { now.timeIntervalSince($0.value.at) < keepAge } }
    }

    func clear() { held = [:]; failed = [:] }

    /// A new preparation or a rerun by the person tries failed pages again.
    func forgetFailures() { failed = [:] }

    private func key(_ url: String) -> String { Citations.key(url) }
}

nonisolated struct GivenPage: Sendable {
    var url: String
    var page: Web.Page
}

nonisolated struct GivenPages: Sendable {
    var entries: [GivenPage]
    var failed: [String]
    var pages: [Web.Page] { entries.map(\.page) }
}

nonisolated enum ResearchPrep {
    static let mostQuestions = 3, mostSubs = 8
    static let givenWait: Double = 20

    static let deepPlanSystem = "Plan a web research job as parallel lines of investigation with diverse perspectives. "
        + "First list 2 to 4 viewpoints that should be heard. Then break the question into sub-questions, each with 2 to 4 avenues naming the source kind "
        + "(official, independent, people, press, aggregator), a short label, and a search query. "
        + "Include at least one official or primary source avenue and one independent or critical avenue where opinions differ. "
        + "Reply with JSON only: {\"perspectives\":[...],\"lines\":[{\"question\":\"...\",\"avenues\":[{\"kind\":\"official\",\"label\":\"short label\",\"query\":\"search query\"}]}],\"expected\":\"...\"}. "
        + "Resolve \"this\", \"they\" and \"here\" from any page the user gave. Every search query names the subject (name, town, trade, or product and maker) and stands on its own."

    /// Up to three addresses the person gave in the question or their answers, before any cut.
    static func addresses(_ question: String, _ answers: String = "") -> [String] {
        PageReading.addresses(answers.isEmpty ? question : "\(question)\n\(answers)")
    }

    /// The text with every web address removed, also one joined to quotes, markdown or a colon.
    static func withoutAddresses(_ text: String) -> String { PageReading.withoutAddresses(text) }

    static func cutWithoutSplit(_ text: String, _ most: Int) -> String { PageReading.cutWithoutSplit(text, most) }

    /// The public host of a given address, empty when it is private or carries a long token.
    static func publicHost(_ url: String) -> String {
        guard PageReading.isPublic(url), !PageReading.hasLongToken(url), let u = URLComponents(string: url), let h = u.host?.lowercased() else { return "" }
        return h.hasPrefix("www.") ? String(h.dropFirst(4)) : h
    }

    static func failedPublicHosts(_ failed: [String]) -> [String] {
        var seen = Set<String>()
        return failed.map(publicHost).filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    /// The subject-bearing fallback query for Wikipedia: page title, else public host, else the question.
    static func subjectQuery(_ question: String, pageTitle: String = "", publicHosts: [String] = []) -> String {
        let title = pageTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        return fallbackQuery(question, pageTitle: title.isEmpty ? (publicHosts.first ?? "") : title)
    }

    /// The fallback query when it cannot be planned: the whole question without the address, plus the page title.
    static func fallbackQuery(_ question: String, pageTitle: String = "") -> String {
        let asked = ResearchPlan.line(withoutAddresses(question))
        let page = ResearchPlan.line(pageTitle)
        let combined: String
        if asked.isEmpty { combined = page }
        else if page.isEmpty || asked.caseInsensitiveCompare(page) == .orderedSame { combined = asked }
        else { combined = "\(asked) \(page)" }
        return String(combined.trimmingCharacters(in: .whitespacesAndNewlines).prefix(300))
    }

    /// Every address this page was reached through, from the address given to the last redirect.
    static func pageAddresses(_ page: Web.Page) -> [String] {
        var seen = Set<String>()
        return ([page.url] + page.via).filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    /// A page whose given address or any redirect address is not public, or carries a long token.
    static func isPrivatePage(_ page: Web.Page) -> Bool {
        pageAddresses(page).contains { !PageReading.isPublic($0) || PageReading.hasLongToken($0) }
    }

    /// The given pages whose words may go to the planner and the other-side step.
    static func shareablePages(_ pages: [Web.Page]) -> [Web.Page] {
        pages.filter { !isPrivatePage($0) && !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
    }

    private static func pageBlocks(_ pages: [Web.Page]) -> String {
        shareablePages(pages).map { Web.marked("Page: \($0.title)\n\n\(String($0.text.prefix(3_000)))") }.joined(separator: "\n\n")
    }

    /// Reads the addresses the person gave before the vague check and the plan, at most 20 s for all together.
    static func readGiven(_ question: String, _ answers: String = "", fetch: @escaping @Sendable (String) async throws -> Web.Page, given: [String]? = nil) async -> GivenPages {
        let addresses = (given ?? addresses(question, answers)).reduce(into: [String]()) { out, a in
            if !out.contains(where: { Citations.key($0) == Citations.key(a) }) { out.append(a) }
        }.prefix(3).map { $0 }
        if addresses.isEmpty { return GivenPages(entries: [], failed: []) }
        let deadline = Date().addingTimeInterval(givenWait)
        let results: [(i: Int, a: String, page: Web.Page?, cancelled: Bool)] = await withTaskGroup(of: (Int, String, Web.Page?, Bool).self, returning: [(Int, String, Web.Page?, Bool)].self) { group in
            for (i, a) in addresses.enumerated() {
                group.addTask {
                    if let cached = await ResearchGiven.shared.recall(a) { return (i, a, cached, false) }
                    if await ResearchGiven.shared.failed(a) { return (i, a, nil, false) }
                    let left = deadline.timeIntervalSinceNow
                    if left <= 0 {
                        if Task.isCancelled { return (i, a, nil, true) }
                        await ResearchGiven.shared.markFailed(a)
                        return (i, a, nil, false)
                    }
                    let page: Web.Page? = await first(within: .seconds(left)) { () -> Web.Page? in try? await fetch(a) } ?? nil
                    if Task.isCancelled { return (i, a, nil, true) }
                    if var p = page, Web.hasWords(p.text) {
                        var seen = Set(p.via)
                        for u in [a, p.url] where !u.isEmpty && seen.insert(u).inserted { p.via.append(u) }
                        await ResearchGiven.shared.keep(a, p)
                        return (i, a, p, false)
                    }
                    await ResearchGiven.shared.markFailed(a)
                    return (i, a, nil, false)
                }
            }
            var out: [(Int, String, Web.Page?, Bool)] = []
            for await r in group { out.append(r) }
            return out.sorted { $0.0 < $1.0 }
        }
        var entries: [GivenPage] = [], failed: [String] = []
        for r in results {
            if r.cancelled { continue }
            if var p = r.page {
                var seen = Set(p.via)
                for u in [r.a, p.url] where !u.isEmpty && seen.insert(u).inserted { p.via.append(u) }
                entries.append(GivenPage(url: r.a, page: p))
            } else { failed.append(r.a) }
        }
        return GivenPages(entries: entries, failed: failed)
    }

    /// The planner's user text: the question without the address, the date, then each given page at the tail, wrapped.
    static func planPrompt(_ question: String, pages: [Web.Page] = [], memory: String = "", today: Date = .now, failedHosts: [String] = []) -> String {
        let shown = shareablePages(pages)
        let cleaned = withoutAddresses(question).trimmingCharacters(in: .whitespacesAndNewlines)
        let firstTitle = shown.first?.title.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let base = !cleaned.isEmpty ? cleaned : firstTitle
        let hosts = failedHosts.filter { !$0.isEmpty }.reduce(into: [String]()) { out, h in if !out.contains(h) { out.append(h) } }
        let clue = hosts.isEmpty ? "" : "The address given could not be opened: \(hosts.joined(separator: " and "))."
        let joined = [base, clue].filter { !$0.isEmpty }.joined(separator: "\n")
        let m = memory.trimmingCharacters(in: .whitespacesAndNewlines)
        let head = m.isEmpty ? joined : "\(joined)\nContext about the user: \(String(m.prefix(120)))"
        let blocks = pageBlocks(shown)
        return dated(head, today) + (blocks.isEmpty ? "" : "\n\n\(blocks)")
    }

    /// The first given page title the planner may see, for the fallback query.
    static func publicPageTitle(_ pages: [Web.Page]) -> String { shareablePages(pages).first?.title ?? "" }

    static func parseQuestions(_ raw: String) -> [String] { ResearchPlan.questions(raw) }

    static func parseDraft(_ raw: String, _ asked: String) -> ResearchDraft {
        let p = ResearchPlan.read(raw, asked)
        return ResearchDraft(subquestions: p.queries, expected: p.expected)
    }

    static func parseDeepDraft(_ raw: String, _ asked: String, maxLines: Int = mostSubs, pageTitle: String = "") -> DeepPlanDraft {
        let fallback = fallbackQuery(asked, pageTitle: pageTitle)
        let obj: JSON? = if let a = raw.firstIndex(of: "{"), let b = raw.lastIndex(of: "}"), a <= b {
            JSON.parse(String(raw[a...b]))
        } else { nil }
        let perspectives = (obj?["perspectives"]?.items ?? []).compactMap(\.text)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty && $0.count <= 100 }
            .prefix(4).map { $0 }
        let linesItems: [JSON] = obj?["lines"]?.items ?? []
        let rawLines = linesItems.compactMap { item -> ResearchPlanLine? in
            guard item.fields != nil,
                  let q = item["question"]?.text?.trimmingCharacters(in: .whitespacesAndNewlines),
                  q.count >= 4 && q.count <= 180 && !q.contains("\n") else { return nil }
            let avItems: [JSON] = item["avenues"]?.items ?? []
            let avs = avItems.compactMap { ao -> PlanAvenue? in
                guard ao.fields != nil,
                      let query = ao["query"]?.text?.trimmingCharacters(in: .whitespacesAndNewlines),
                      !query.isEmpty else { return nil }
                let kind = SourceKind.of(ao["kind"]?.text)?.key ?? SourceKind.press.key
                let label = (ao["label"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                return PlanAvenue(kind: kind, query: String(query.prefix(180)), label: label.isEmpty ? avenueLabel(kind) : String(label.prefix(50)))
            }
            return ResearchPlanLine(question: q, avenues: avs.isEmpty ? defaultAvenues(q) : Array(avs.prefix(4)))
        }
        if !rawLines.isEmpty {
            let exp = (obj?["expected"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return DeepPlanDraft(lines: Array(rawLines.prefix(maxLines)), sources: [], perspectives: perspectives, expected: String(exp.prefix(240)), usedFallback: false)
        }
        let safeAsked = withoutAddresses(asked)
        let legacy = ResearchPlan.read(raw, safeAsked)
        let hadSub = !(obj?["sub_questions"]?.items?.isEmpty ?? true) || !(obj?["subquestions"]?.items?.isEmpty ?? true) || !(obj?["queries"]?.items?.isEmpty ?? true)
        let chosen = hadSub ? Array(legacy.queries.prefix(maxLines)) : [fallback]
        let lines = chosen.map { ResearchPlanLine(question: $0, avenues: defaultAvenues($0)) }
        return DeepPlanDraft(lines: lines, sources: legacy.sources, perspectives: perspectives, expected: legacy.expected, usedFallback: !hadSub)
    }

    static func defaultAvenues(_ subquestion: String) -> [PlanAvenue] {
        let base = String(subquestion.trimmingCharacters(in: .whitespacesAndNewlines).prefix(140))
        guard !base.isEmpty else { return [] }
        return [
            PlanAvenue(kind: SourceKind.official.key, query: base, label: "official sources"),
            PlanAvenue(kind: SourceKind.independent.key, query: "\(base) comparison test", label: "independent checks"),
            PlanAvenue(kind: SourceKind.people.key, query: "\(base) experience problems", label: "people's reports"),
        ]
    }

    static func avenueLabel(_ kind: String) -> String {
        switch SourceKind.of(kind) {
        case .official: "official sources"
        case .independent: "independent checks"
        case .people: "people's reports"
        case .press: "press reports"
        case .aggregator: "price lists and directories"
        case nil: "web sources"
        }
    }

    static func refine(_ question: String, _ answers: String) -> String { ResearchPlan.refined(question, answers) }

    static func planRaw(_ s: Server, _ asked: String, _ model: String, _ memory: String = "", _ session: String = "prep", _ today: Date = Date(), pages: [Web.Page] = [], failed: [String] = []) async -> String {
        await s.ask(model, deepPlanSystem, planPrompt(asked, pages: pages, memory: memory, today: today, failedHosts: failedPublicHosts(failed)), session: session, seconds: 60) ?? ""
    }

    static func draftDeep(_ s: Server, _ asked: String, _ model: String, _ memory: String = "", _ session: String = "prep", _ today: Date = Date(), pages: [Web.Page] = [], failed: [String] = []) async -> DeepPlanDraft {
        let canPlan = !withoutAddresses(asked).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !shareablePages(pages).isEmpty
        if !canPlan { return DeepPlanDraft(lines: [], expected: ResearchPlan.usual, usedFallback: true) }
        let raw = await planRaw(s, asked, model, memory, session, today, pages: pages, failed: failed)
        return parseDeepDraft(raw, asked, pageTitle: publicPageTitle(pages))
    }
    static func dated(_ text: String, _ today: Date = Date()) -> String { ResearchPlan.dated(text, today) }

    static func clarify(_ s: Server, _ question: String, _ model: String, _ session: String = "prep", _ today: Date = Date()) async -> [String] {
        parseQuestions(await s.ask(model, ResearchPlan.clarify, dated(question, today), session: session, seconds: 25) ?? "")
    }


}

/// Numbering and cleaning of page references inside a finished report. Keeps `research.json` parity.
nonisolated enum Citations {
    struct Source: Equatable, Sendable { var n: Int, url: String, title: String, note: String }
    typealias Src = Source

    private static let marker = Pattern(#"\s?\[(\d{1,3})\]"#), marks = Pattern(#"[\s*`]+"#)

    static func key(_ url: String) -> String {
        guard let u = URLComponents(string: url), let h = u.host?.lowercased() else { return url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
        let p = u.percentEncodedPath.hasSuffix("/") ? String(u.percentEncodedPath.dropLast()) : u.percentEncodedPath
        let q = (u.queryItems ?? []).filter { !$0.name.hasPrefix("utm_") }.sorted { $0.name < $1.name }
            .map { "\($0.name)=\($0.value ?? "")" }.joined(separator: "&")
        return h + p + (q.isEmpty ? "" : "?\(q)")
    }

    static func host(_ url: String) -> String { URLComponents(string: url)?.host ?? "a source" }

    static func numbered(_ found: [(url: String, title: String, note: String)]) -> [Source] {
        var seen = Set<String>(), out: [Source] = []
        for s in found where seen.insert(key(s.url)).inserted {
            out.append(Source(n: out.count + 1, url: s.url, title: s.title.isEmpty ? s.url : s.title, note: s.note))
        }
        return out
    }

    static func clean(_ text: String, _ count: Int) -> String {
        marker.replacing(text) { m in (1...max(count, 1)).contains(Int(m.groups[1]) ?? 0) && count > 0 ? m.groups[0] : "" }
    }

    static func bare(_ text: String) -> String { clean(text, 0) }

    private static func link(_ s: Source) -> String {
        let h = URL(string: s.url)?.host.map { $0.hasPrefix("www.") ? String($0.dropFirst(4)) : $0 } ?? ""
        let t = String(marks.replacing(s.title.replacingOccurrences(of: "[", with: "(").replacingOccurrences(of: "]", with: ")"), with: " ").trimmingCharacters(in: .whitespacesAndNewlines).prefix(100))
        if t.isEmpty || t == s.url { return s.url }
        return "[\(t)](\(s.url.replacingOccurrences(of: "(", with: "%28").replacingOccurrences(of: ")", with: "%29")))\(h.isEmpty ? "" : ", \(h)")"
    }

    static func report(_ question: String, _ body: String, _ sources: [Source], _ notes: [String]) -> String {
        var s = "# \(String(question.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).prefix(120)))\n\n"
        s += "\(clean(body, sources.count).trimmingCharacters(in: .whitespacesAndNewlines))\n\n## Sources\n"
        s += sources.isEmpty ? "None.\n" : sources.map { "\($0.n). \(link($0))\n" }.joined()
        if !notes.isEmpty { s += "\n## Notes\n" + notes.map { "- \($0)\n" }.joined() }
        return s.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func lead(_ report: String) -> String {
        let blocks = Markdown.blocks(report)
        for b in blocks {
            if case .quote(let t) = b, !t.hasPrefix("**Light report:") {
                let cleaned = t.components(separatedBy: "\n").drop(while: { $0.hasPrefix("**Clear") || $0.hasPrefix("**Partly") || $0.hasPrefix("**Open") }).joined(separator: " ")
                let out = bare(cleaned).trimmingCharacters(in: .whitespacesAndNewlines)
                if !out.isEmpty { return String(out.prefix(600)) }
            }
        }
        for b in blocks {
            if case .paragraph(let t) = b, !t.hasPrefix("RESEARCH · ") {
                let out = bare(t).trimmingCharacters(in: .whitespacesAndNewlines)
                if !out.isEmpty { return String(out.prefix(600)) }
            }
        }
        return "The report is ready."
    }
}
