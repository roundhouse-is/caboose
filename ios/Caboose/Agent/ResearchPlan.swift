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
        if out.isEmpty { return [q] }
        return (out.count >= fewest || out.contains { $0.caseInsensitiveCompare(q) == .orderedSame }) ? out : Array((out + [q]).prefix(most))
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
        case .missing: break
        case .silent: return []
        }
        return questions(await ask())
    }

    static func refined(_ question: String, _ answers: String) -> String {
        let q = tidy(question), a = line(answers)
        guard !a.isEmpty else { return q }
        return String("\(q)\nDetails from the user: \(String(a.prefix(500)))".prefix(1_000))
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

nonisolated enum ResearchPrep {
    static let mostQuestions = 3, mostSubs = 8

    static let deepPlanSystem = "Plan a web research job as parallel lines of investigation with diverse perspectives. "
        + "First list 2 to 4 viewpoints that should be heard. Then break the question into sub-questions, each with 2 to 4 avenues naming the source kind "
        + "(official, independent, people, press, aggregator), a short label, and a search query. "
        + "Include at least one official or primary source avenue and one independent or critical avenue where opinions differ. "
        + "Reply with JSON only: {\"perspectives\":[...],\"lines\":[{\"question\":\"...\",\"avenues\":[{\"kind\":\"official\",\"label\":\"short label\",\"query\":\"search query\"}]}],\"expected\":\"...\"}."

    static func parseQuestions(_ raw: String) -> [String] { ResearchPlan.questions(raw) }

    static func parseDraft(_ raw: String, _ asked: String) -> ResearchDraft {
        let p = ResearchPlan.read(raw, asked)
        return ResearchDraft(subquestions: p.queries, expected: p.expected)
    }

    static func parseDeepDraft(_ raw: String, _ asked: String, maxLines: Int = mostSubs) -> DeepPlanDraft {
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
        let legacy = ResearchPlan.read(raw, asked)
        let hadSub = !(obj?["sub_questions"]?.items?.isEmpty ?? true) || !(obj?["subquestions"]?.items?.isEmpty ?? true)
        let lines = legacy.queries.prefix(maxLines).map { ResearchPlanLine(question: $0, avenues: defaultAvenues($0)) }
        return DeepPlanDraft(lines: Array(lines), sources: legacy.sources, perspectives: perspectives, expected: legacy.expected, usedFallback: !hadSub)
    }

    static func defaultAvenues(_ subquestion: String) -> [PlanAvenue] {
        let base = String(subquestion.trimmingCharacters(in: .whitespacesAndNewlines).prefix(140))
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
    static func dated(_ text: String, _ today: Date = Date()) -> String { ResearchPlan.dated(text, today) }

    static func clarify(_ s: Server, _ question: String, _ model: String, _ session: String = "prep", _ today: Date = Date()) async -> [String] {
        parseQuestions(await s.ask(model, ResearchPlan.clarify, dated(question, today), session: session, seconds: 25) ?? "")
    }

    static func draftDeep(_ s: Server, _ asked: String, _ model: String, _ memory: String = "", _ session: String = "prep", _ today: Date = Date()) async -> DeepPlanDraft {
        let m = memory.trimmingCharacters(in: .whitespacesAndNewlines)
        let note = m.isEmpty ? "" : "\nContext about the user: \(String(m.prefix(120)))"
        return parseDeepDraft(await s.ask(model, deepPlanSystem, dated(asked + note, today), session: session, seconds: 35) ?? "", asked)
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
