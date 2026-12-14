import Foundation

/// The rules of research that need no server: what is read from a model's plan, and the fixed shape of a report. The prompts and the cases of
/// `research.json` are those of the Android app, see docs/architecture/research-and-subagents.md. What a model writes is never trusted:
/// anything that does not check out falls back to the question of the person.
nonisolated struct ResearchPlan: Equatable {
    static let fewest = 3, most = 6, usual = "A short report with numbered sources."
    var queries: [String], sources: [String] = [], expected = usual

    static let draft = "Plan a web research job. Reply with JSON only: {\"sub_questions\":[3 to 6 short search queries from different angles],"
        + "\"sources\":[up to 4 kinds of source to try, like official docs or news],\"expected\":\"one sentence on what the report will contain\"}"

    static func queries(_ raw: String, _ question: String) -> [String] { queries(object(raw)?["queries"], question) }
    private static func queries(_ list: JSON?, _ question: String) -> [String] {
        let q = String(tidy(question).prefix(300))
        let all = Array(once((list?.items ?? []).compactMap(\.text).map(tidy).filter { (3...200).contains($0.count) && !$0.contains("\n") }).prefix(most))
        if all.isEmpty { return [q] }
        // Too few are filled up with the question itself, which is always a sound search.
        return all.count >= fewest || all.contains { $0.caseInsensitiveCompare(q) == .orderedSame } ? all : all + [q]
    }
    static func read(_ raw: String, _ question: String) -> ResearchPlan {
        let o = object(raw), expected = line(o?["expected"]?.text ?? "")
        let sources = once((o?["sources"]?.items ?? []).compactMap(\.text).map(tidy).filter { !$0.isEmpty && !$0.contains("\n") }.map { shorten($0, 90) })
        return ResearchPlan(queries: queries(o?["sub_questions"]?.items == nil ? o?["queries"] : o?["sub_questions"], question), sources: Array(sources.prefix(4)), expected: expected.isEmpty ? usual : shorten(expected, 300))
    }
    /// The queries as a person left them.
    static func edited(_ all: [String]) -> [String] { Array(once(all.map { String(tidy($0).prefix(200)) }.filter { $0.count >= 3 }).prefix(most)) }

    // MARK: Asking back

    /// From here on a decision model finds the question too vague.
    static let vague = Question(name: "vague", words: "Is this research question too vague or underspecified to search well without asking the user for more detail?"), limit = 0.6
    static let clarify = "Decide whether this research question is too vague to research well. If it is clear enough, reply {\"questions\":[]}. "
        + "Otherwise ask at most 3 tight questions that would change what is searched, each under 120 characters. Reply with JSON only: {\"questions\":[\"...\"]}"

    static func questions(_ raw: String) -> [String] {
        Array(once((object(raw)?["questions"]?.items ?? []).compactMap(\.text).map(line).filter { (5...160).contains($0.count) }).prefix(3))
    }
    /// Up to three questions, or none when it is clear. A decision model makes the cheap first check. Without one the model that writes the
    /// questions decides, and a late answer goes straight to the plan.
    static func asks(_ said: Scored, _ ask: () async -> String) async -> [String] {
        let vague = switch said { case .of: (said.chance(Self.vague.name) ?? 1) >= limit; case .missing: true; case .silent: false }
        return vague ? questions(await ask()) : []
    }
    /// The question with the answers of the person, as the plan and the searches see it.
    static func refined(_ question: String, _ answers: String) -> String {
        answers.isBlank ? tidy(question) : String((tidy(question) + "\nDetails from the user: " + line(answers).prefix(500)).prefix(1_000))
    }
    /// Without the date a model plans for the year it was trained in.
    static func dated(_ question: String, _ on: Date = .now, zone: TimeZone = .current) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "d MMMM yyyy"
        return "\(question)\n\nToday is \(f.string(from: on))."
    }

    // MARK: Text

    private static func object(_ raw: String) -> JSON? {
        guard let from = raw.firstIndex(of: "{"), let to = raw.lastIndex(of: "}"), from < to else { return nil }
        return JSON.parse(String(raw[from...to]))
    }
    private static func once(_ all: [String]) -> [String] { var seen = Set<String>(); return all.filter { seen.insert($0.lowercased()).inserted } }
    private static func tidy(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }
    static func line(_ s: String) -> String { s.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
    static func shorten(_ s: String, _ most: Int) -> String {
        guard s.count > most else { return s }
        let cut = s.prefix(most), next = s[s.index(s.startIndex, offsetBy: most)]
        let whole = next.isWhitespace ? cut : cut.lastIndex(of: " ").map { cut[..<$0] }.flatMap { $0.count >= most / 2 ? $0 : nil } ?? cut
        return String(whole.reversed().drop { " ,;:.-".contains($0) }.reversed()) + "…"
    }
}

/// The numbers of the sources and the fixed shape of a report.
nonisolated enum Citations {
    struct Source: Equatable { var n: Int, url: String, title: String, note: String }

    /// What makes two addresses the same page.
    static func key(_ url: String) -> String {
        guard let u = URLComponents(string: url), let host = u.host else { return url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
        var path = u.percentEncodedPath
        while path.hasSuffix("/") { path.removeLast() }
        let query = (u.queryItems ?? []).filter { !$0.name.hasPrefix("utm_") }.map { "\($0.name)=\($0.value ?? "")" }.sorted().joined(separator: "&")
        return host.lowercased() + path + (query.isEmpty ? "" : "?\(query)")
    }
    static func host(_ url: String) -> String { URLComponents(string: url)?.host ?? "a source" }

    /// One number for each page, in the order given.
    static func numbered(_ found: [(url: String, title: String, note: String)]) -> [Source] {
        var seen = Set<String>()
        return found.filter { seen.insert(key($0.url)).inserted }.enumerated().map { Source(n: $0.offset + 1, url: $0.element.url, title: $0.element.title.isBlank ? $0.element.url : $0.element.title, note: $0.element.note) }
    }

    private static let marker = Pattern(#"\s?\[(\d{1,3})\]"#), marks = Pattern(#"[\s*`]+"#)
    /// Takes out the markers that point at no source.
    static func clean(_ text: String, _ count: Int) -> String { marker.replacing(text) { m in (1...max(count, 1)).contains(Int(m.groups[1]) ?? 0) && count > 0 ? m.groups[0] : "" } }
    /// Without any of them, for the chat, where the numbers mean nothing.
    static func bare(_ text: String) -> String { clean(text, 0) }

    /// The title as a link, with the site behind it. Brackets would end the link early.
    private static func link(_ s: Source) -> String {
        let title = marks.replacing(s.title.replacingOccurrences(of: "[", with: "(").replacingOccurrences(of: "]", with: ")"), with: " ").trimmingCharacters(in: .whitespaces)
        if title == s.url || title.isEmpty { return s.url }
        let host = URLComponents(string: s.url)?.host.map { $0.hasPrefix("www.") ? String($0.dropFirst(4)) : $0 } ?? ""
        return "[\(ResearchPlan.shorten(title, 100))](\(s.url.replacingOccurrences(of: "(", with: "%28").replacingOccurrences(of: ")", with: "%29")))" + (host.isEmpty ? "" : ", \(host)")
    }
    static func report(_ question: String, _ body: String, _ sources: [Source], _ notes: [String]) -> String {
        let list = sources.isEmpty ? "None." : sources.map { "\($0.n). \(link($0))" }.joined(separator: "\n")
        return "# \(ResearchPlan.line(question).prefix(120))\n\n\(clean(body, sources.count).trimmingCharacters(in: .whitespacesAndNewlines))\n\n## Sources\n\(list)" + (notes.isEmpty ? "" : "\n\n## Notes\n" + notes.map { "- \($0)" }.joined(separator: "\n"))
    }
    /// What stands in the chat in the place of a report: its first paragraph.
    static func lead(_ report: String) -> String {
        for case .paragraph(let t) in Markdown.blocks(report) { let words = bare(t).trimmingCharacters(in: .whitespacesAndNewlines); if !words.isEmpty { return ResearchPlan.shorten(words, 600) } }
        return "The report is ready."
    }
}
