import Foundation

/// Pure parser for Explain this report v2 answers. Splits optional line-1 Urgent marker, canonical H2 sections,
/// paragraph [n] refs, critical "Check on the paper:" lines, previews/counts, and falls back when Bottom line is absent.
nonisolated enum ExplainParse {
    struct Heading: Equatable, Sendable {
        let key: String
        let title: String
    }

    static let canonicalHeadings: [Heading] = [
        Heading(key: "bottom_line", title: "Bottom line"),
        Heading(key: "at_a_glance", title: "At a glance"),
        Heading(key: "next_steps", title: "Next steps to consider"),
        Heading(key: "what_it_says", title: "What the report says"),
        Heading(key: "words_explained", title: "Words explained"),
        Heading(key: "questions", title: "Questions for your doctor"),
        Heading(key: "reading_notes", title: "Reading notes"),
    ]

    private static let headingOrder: [String: Int] = Dictionary(uniqueKeysWithValues: canonicalHeadings.enumerated().map { ($1.key, $0) })
    private static let headingByLower: [String: Heading] = Dictionary(uniqueKeysWithValues: canonicalHeadings.map { ($0.title.lowercased(), $0) })

    struct Section: Equatable, Sendable, Identifiable {
        var id: String { key }
        let key: String
        let heading: String
        let body: String
        let items: [String]
        let refs: [Int]
        let count: Int
        let preview: String
    }

    struct Parsed: Equatable, Sendable {
        let structured: Bool
        let urgent: String?
        let sections: [Section]
        let checkBanner: String?
        let checkLines: [String]
        let refs: [Int]
        let fallbackText: String

        func section(_ key: String) -> Section? { sections.first { $0.key == key } }
        var bottomLine: Section? { section("bottom_line") }
        var atAGlance: Section? { section("at_a_glance") }
        var nextSteps: Section? { section("next_steps") }
        var whatItSays: Section? { section("what_it_says") }
        var wordsExplained: Section? { section("words_explained") }
        var questions: Section? { section("questions") }
        var readingNotes: Section? { section("reading_notes") }

        var plainSummary: String {
            [bottomLine?.body, atAGlance?.body].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: "\n\n")
        }

        var questionsText: String {
            (questions?.items ?? []).joined(separator: "\n")
        }
    }

    private static let urgentPattern = Finder(#"(?i)^(?:\*\*|__)?urgent:(?:\*\*|__)?\s*(.+)$"#)
    private static let h2Pattern = Finder(#"^##\s+(.+?)\s*#*\s*$"#)
    private static let itemPattern = Finder(#"^\s*(?:[-*\u2022]|\d+[.)])\s+(.+)$"#)
    private static let refPattern = Finder(#"\[(\d+(?:\s*,\s*\d+)*)\](?!\()"#)
    private static let openRefPattern = Finder(#"\[\d+(?:\s*,\s*\d*)*$"#)
    private static let checkPrefix = Finder(#"(?i)^check on the paper:\s*"#)
    private static let termSplit = Finder(#"\s+(?:-|--|\u2014|\u2013)\s+|: "#)
    private static let previewMax = 80

    static func parse(_ raw: String, streaming: Bool = false) -> Parsed {
        let normalized = raw.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        let lines = normalized.components(separatedBy: "\n")
        var start = 0
        while start < lines.count && lines[start].trimmingCharacters(in: .whitespaces).isEmpty { start += 1 }

        var urgent: String?
        if start < lines.count, let g = urgentPattern.groups(lines[start].trimmingCharacters(in: .whitespaces)).first, let val = g[1] {
            var cleaned = val.trimmingCharacters(in: .whitespaces)
            if cleaned.hasSuffix("**") { cleaned.removeLast(2) }
            if cleaned.hasSuffix("__") { cleaned.removeLast(2) }
            cleaned = cleaned.trimmingCharacters(in: .whitespaces)
            if !cleaned.isEmpty {
                urgent = cleaned
                start += 1
            }
        }

        let tailLines = Array(lines.dropFirst(start))
        let rest = tailLines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !rest.isEmpty else {
            return Parsed(structured: false, urgent: urgent, sections: [], checkBanner: nil, checkLines: [], refs: [], fallbackText: "")
        }

        var buckets: [String: [String]] = [:]
        var activeKey: String?
        for line in tailLines {
            let trimmed = line.trimmingCharacters(in: .whitespaces)
            if let g = h2Pattern.groups(trimmed).first, let rawTitle = g[1] {
                var t = rawTitle.trimmingCharacters(in: .whitespaces)
                while t.hasSuffix(":") { t.removeLast() }
                let canonical = headingByLower[t.trimmingCharacters(in: .whitespaces).lowercased()]
                activeKey = canonical?.key
                if let c = canonical, buckets[c.key] == nil {
                    buckets[c.key] = []
                }
                continue
            }
            if let key = activeKey {
                buckets[key, default: []].append(line)
            }
        }

        let bottomRaw = (buckets["bottom_line"] ?? []).joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
        let bottomClean = streaming ? stripOpenRef(bottomRaw) : bottomRaw
        guard !bottomClean.isEmpty else {
            let fallback = streaming ? stripOpenRef(rest) : rest
            return Parsed(structured: false, urgent: urgent, sections: [], checkBanner: nil, checkLines: [], refs: parseRefs(fallback), fallbackText: fallback)
        }

        let sections: [Section] = canonicalHeadings.compactMap { spec in
            guard let rawLines = buckets[spec.key] else { return nil }
            let joined = rawLines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            let body = (streaming ? stripOpenRef(joined) : joined).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !body.isEmpty else { return nil }
            let items = body.components(separatedBy: "\n").compactMap { l -> String? in
                itemPattern.groups(l).first.flatMap { $0[1] }?.trimmingCharacters(in: .whitespaces)
            }
            let refs = parseRefs(body)
            let count: Int
            switch spec.key {
            case "bottom_line": count = 1
            case "what_it_says": count = paragraphs(body).count
            default: count = items.isEmpty ? paragraphs(body).count : items.count
            }
            let preview = buildPreview(key: spec.key, body: body, items: items)
            return Section(key: spec.key, heading: spec.title, body: body, items: items, refs: refs, count: count, preview: preview)
        }.sorted { (headingOrder[$0.key] ?? .max) < (headingOrder[$1.key] ?? .max) }

        let checkLines: [String] = (sections.first { $0.key == "reading_notes" }?.body ?? "")
            .components(separatedBy: "\n")
            .compactMap { line in
                let stripped = itemPattern.groups(line).first.flatMap { $0[1] } ?? line
                let plain = stripEdgeBold(stripped.trimmingCharacters(in: .whitespaces))
                return checkPrefix.hit(plain) ? plain : nil
            }

        let allRefs = Array(Set(sections.flatMap(\.refs))).sorted()
        return Parsed(
            structured: true,
            urgent: urgent,
            sections: sections,
            checkBanner: checkLines.first,
            checkLines: checkLines,
            refs: allRefs,
            fallbackText: ""
        )
    }

    private static func stripOpenRef(_ text: String) -> String {
        guard let m = openRefPattern.places(text).last else { return text }
        let ns = text as NSString
        guard m.location + m.length == ns.length else { return text }
        return ns.substring(to: m.location).replacingOccurrences(of: #"\s+$"#, with: "", options: .regularExpression)
    }

    private static func parseRefs(_ text: String) -> [Int] {
        var found = Set<Int>()
        for g in refPattern.groups(text) {
            guard let list = g[1] else { continue }
            for part in list.split(separator: ",") {
                if let n = Int(part.trimmingCharacters(in: .whitespaces)), n > 0 {
                    found.insert(n)
                }
            }
        }
        return found.sorted()
    }

    private static func paragraphs(_ text: String) -> [String] {
        text.components(separatedBy: "\n")
            .reduce(into: [[String]]()) { acc, line in
                if line.trimmingCharacters(in: .whitespaces).isEmpty {
                    if !(acc.last?.isEmpty ?? true) { acc.append([]) }
                } else {
                    if acc.isEmpty { acc.append([]) }
                    acc[acc.count - 1].append(line)
                }
            }
            .map { $0.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    private static func stripEdgeBold(_ s: String) -> String {
        var out = s.trimmingCharacters(in: .whitespaces)
        while out.hasPrefix("**") && out.hasSuffix("**") && out.count > 4 {
            out = String(out.dropFirst(2).dropLast(2)).trimmingCharacters(in: .whitespaces)
        }
        while out.hasPrefix("__") && out.hasSuffix("__") && out.count > 4 {
            out = String(out.dropFirst(2).dropLast(2)).trimmingCharacters(in: .whitespaces)
        }
        if out.hasPrefix("**") {
            out.removeFirst(2)
            if let r = out.range(of: "**") { out.removeSubrange(r) }
            out = out.trimmingCharacters(in: .whitespaces)
        }
        if out.hasPrefix("__") {
            out.removeFirst(2)
            if let r = out.range(of: "__") { out.removeSubrange(r) }
            out = out.trimmingCharacters(in: .whitespaces)
        }
        return out
    }

    private static func cleanInline(_ s: String) -> String {
        let noRefs = refPattern.places(s).reversed().reduce(s) { cur, range in
            (cur as NSString).replacingCharacters(in: range, with: "")
        }
        return noRefs
            .replacingOccurrences(of: "**", with: "")
            .replacingOccurrences(of: "__", with: "")
            .replacingOccurrences(of: "`", with: "")
            .split(whereSeparator: \.isWhitespace)
            .joined(separator: " ")
    }

    private static func buildPreview(key: String, body: String, items: [String]) -> String {
        if key == "words_explained", !items.isEmpty {
            let terms = items.prefix(3).compactMap { item -> String? in
                let head: String
                if let range = termSplit.places(item).first {
                    head = (item as NSString).substring(to: range.location)
                } else {
                    head = item
                }
                let cleaned = cleanInline(head)
                return cleaned.isEmpty ? nil : cleaned
            }
            if !terms.isEmpty { return truncate(terms.joined(separator: ", ")) }
        }
        let first = items.first ?? body.components(separatedBy: "\n").first { !$0.trimmingCharacters(in: .whitespaces).isEmpty } ?? ""
        return truncate(cleanInline(first))
    }

    private static func truncate(_ s: String) -> String {
        guard s.count > previewMax else { return s }
        let prefix = String(s.prefix(previewMax))
        let cut: String
        if let space = prefix.lastIndex(of: " "), prefix.distance(from: prefix.startIndex, to: space) >= previewMax / 2 {
            cut = String(prefix[..<space])
        } else {
            cut = prefix
        }
        return cut.trimmingCharacters(in: CharacterSet(charactersIn: ",;: ")) + "..."
    }
}
