import Foundation

nonisolated struct ReportTable: Equatable, Sendable {
    var title: String
    var cols: [String]
    var rows: [[String]]
}

nonisolated struct ReportSection: Equatable, Sendable {
    var heading: String
    var answer: String
}

nonisolated struct ReportUnknown: Equatable, Sendable {
    var label: String
    var why: String
}

nonisolated struct ReportAssembly: Sendable {
    var question: String
    var proposedTitle: String
    var depth: ResearchDepth
    var pagesRead: Int
    var minutes: Int
    var date: Date
    var light: LightResult
    var confidence: String
    var verdict: String
    var sections: [ReportSection]
    var table: ReportTable?
    var claims: [GroundedClaim]
    var disagreements: [Disagreement]
    var unknowns: [ReportUnknown]
    var sources: [SourceRecord]
    var extractedCount: Int
    var unfoundedCount: Int
    var notConfirmedCount: Int
    var modelName: String
}

/// Builds and checks the structured research report strictly from grounded claims.
nonisolated enum ResearchReport {
    static let titleMax = 70
    private static let claimId = Pattern(#"\[(C\w+)\]"#)
    private static let numberToken = Pattern(#"(?<![A-Za-z\[])-?\d+(?:[.,]\d+)?"#)
    private static let headUnit = Pattern(#"[(\[]([^)\]]{1,16})[)\]]\s*$|([€$£%])"#)
    private static let multiSpace = Pattern(#"\s+"#)

    static func formatDate(_ date: Date) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "d MMM yyyy"
        return f.string(from: date)
    }

    static func title(_ proposed: String?, question: String) -> String {
        let fullQ = multiSpace.replacing(question.trimmingCharacters(in: .whitespacesAndNewlines), with: " ")
        var p = multiSpace.replacing((proposed ?? "").trimmingCharacters(in: .whitespacesAndNewlines), with: " ")
        if p.hasPrefix("#") { p = p.drop(while: { $0 == "#" }).trimmingCharacters(in: .whitespacesAndNewlines) }
        if p.isEmpty || p.count > titleMax || p.contains("\u{2026}") || p.contains("...") { return fullQ }
        return p
    }

    static func titleOf(_ report: String) -> String? {
        for raw in report.split(separator: "\n", omittingEmptySubsequences: false) {
            let line = String(raw)
            if line.hasPrefix("# ") {
                let t = line.dropFirst(2).trimmingCharacters(in: .whitespacesAndNewlines)
                return t.isEmpty ? nil : t
            }
        }
        return nil
    }

    static func tableIfValid(_ table: ReportTable?) -> ReportTable? {
        guard let table, table.cols.count >= 3, table.rows.count >= 2 else { return nil }
        let fixed = table.rows.map { r in
            (0..<table.cols.count).map { i in
                let cell = i < r.count ? r[i].trimmingCharacters(in: .whitespacesAndNewlines) : ""
                return cell.isEmpty ? "not found" : cell
            }
        }
        return ReportTable(title: table.title, cols: table.cols, rows: fixed)
    }

    static func chartFromTable(_ table: ReportTable) -> String? {
        guard let valid = tableIfValid(table), valid.rows.count >= 3 else { return nil }
        for colIdx in 1..<valid.cols.count {
            let cells = valid.rows.map { $0[colIdx] }
            if cells.contains(where: { $0.caseInsensitiveCompare("not found") == .orderedSame || $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }) {
                continue
            }
            let parsed = ChartNumbers.column(cells)
            if parsed.mixed || parsed.values.contains(where: { $0 == nil }) { continue }
            let headUnit = headUnit.first(valid.cols[colIdx]).map { !$0.groups[1].isEmpty ? $0.groups[1] : $0.groups[2] } ?? ""
            let rawUnit = parsed.unit.isEmpty ? headUnit : parsed.unit
            let unit = String(rawUnit.prefix(ChartData.mostUnit))
            let title = valid.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? valid.cols[colIdx] : valid.title
            var fields: [JSON.Field] = [
                .init("kind", .string("bar")),
                .init("title", .string(title)),
            ]
            if !unit.isEmpty { fields.append(.init("unit", .string(unit))) }
            fields.append(.init("x", .array(valid.rows.map { .string($0[0]) })))
            fields.append(.init("series", .array([.object([
                .init("name", .string("")),
                .init("y", .array(parsed.values.map { JSON.of($0!) })),
            ])])))
            let json = JSON.object(fields).encoded
            if Cards.chart("chart", json) != nil { return json }
        }
        return nil
    }

    static func timelineIfValid(_ claims: [GroundedClaim]) -> [GroundedClaim] {
        let dated = claims.filter { !$0.eventDate.isEmpty && $0.state != .unfounded && $0.state != .contradicted }
        return Set(dated.map(\.eventDate)).count >= 3 ? dated : []
    }

    static func checkSentences(_ text: String, claims: [String: GroundedClaim]) -> String {
        let lines = text.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
        var keptLines: [String] = []
        for raw in lines {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty { keptLines.append(""); continue }
            let sentences = splitSentences(trimmed)
            var kept: [String] = []
            for s in sentences {
                let ids = claimId.each(s).map { $0.groups[1] }
                guard !ids.isEmpty, ids.allSatisfy({ claims[$0] != nil }) else { continue }
                let cited = ids.compactMap { claims[$0] }
                let stripped = claimId.replacing(s, with: "")
                let nums = numberToken.each(stripped).map { normaliseNum($0.groups[0]) }
                let evidence = cited.map { normaliseNum("\($0.text) \($0.quote)") }.joined(separator: " ")
                if nums.contains(where: { !evidence.contains($0) }) { continue }
                var seenSources = Set<Int>()
                let rewritten = claimId.replacing(s) { m in
                    let n = claims[m.groups[1]]!.sourceN
                    return seenSources.insert(n).inserted ? "[\(n)]" : ""
                }
                let clean = multiSpace.replacing(rewritten, with: " ").replacingOccurrences(of: " .", with: ".").trimmingCharacters(in: .whitespacesAndNewlines)
                if !clean.isEmpty { kept.append(clean) }
            }
            if !kept.isEmpty { keptLines.append(kept.joined(separator: " ")) }
        }
        return keptLines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func normaliseNum(_ s: String) -> String {
        s.replacingOccurrences(of: ",", with: ".")
    }

    private static func splitSentences(_ line: String) -> [String] {
        var out: [String] = []
        let chars = Array(line)
        var start = 0
        for i in chars.indices {
            let c = chars[i]
            if c == "." || c == "!" || c == "?" {
                let atEnd = i + 1 >= chars.count
                if atEnd || chars[i + 1].isWhitespace {
                    let part = String(chars[start...i]).trimmingCharacters(in: .whitespacesAndNewlines)
                    if !part.isEmpty { out.append(part) }
                    start = i + 1
                }
            }
        }
        if start < chars.count {
            let tail = String(chars[start...]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !tail.isEmpty { out.append(tail) }
        }
        return out
    }

    static func assemble(_ a: ReportAssembly) -> String {
        let validTable = tableIfValid(a.table)
        let chartJson = validTable.flatMap(chartFromTable)
        let timeline = timelineIfValid(a.claims)
        let titleText = title(a.proposedTitle, question: a.question)
        let dateStr = formatDate(a.date)
        let pagesWord = a.pagesRead == 1 ? "page" : "pages"
        let mins = max(1, a.minutes)

        var lines: [String] = []
        lines.append("# \(titleText)")
        lines.append("")
        lines.append("RESEARCH · \(dateStr) · \(a.depth.label) · \(a.pagesRead) \(pagesWord), \(mins) min")
        lines.append("")

        if a.light.isLight {
            let summary = a.light.reasons.joined(separator: ", ").trimmingCharacters(in: CharacterSet(charactersIn: "."))
            lines.append("> **Light report:** \(summary).")
            lines.append("")
        }

        let confLabel: String = switch a.confidence.lowercased() {
        case "clear": "Clear answer"
        case "partly": "Partly answered"
        default: "Open question"
        }
        lines.append("> **\(confLabel)**")
        let verdictBody = a.verdict.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? "No checked claim settled this question."
            : a.verdict.trimmingCharacters(in: .whitespacesAndNewlines)
        for vLine in verdictBody.split(separator: "\n", omittingEmptySubsequences: false) {
            lines.append("> \(vLine)")
        }
        lines.append("")

        for sec in a.sections where !sec.answer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            lines.append("## \(sec.heading.trimmingCharacters(in: .whitespacesAndNewlines))")
            lines.append("")
            lines.append(sec.answer.trimmingCharacters(in: .whitespacesAndNewlines))
            lines.append("")
        }

        if let t = validTable {
            if !t.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                lines.append("## \(t.title.trimmingCharacters(in: .whitespacesAndNewlines))")
                lines.append("")
            }
            lines.append("| " + t.cols.map { escCell($0) }.joined(separator: " | ") + " |")
            lines.append("| " + t.cols.map { _ in "---" }.joined(separator: " | ") + " |")
            for r in t.rows {
                lines.append("| " + r.map { escCell($0) }.joined(separator: " | ") + " |")
            }
            lines.append("")
            if let cj = chartJson {
                lines.append("```chart")
                lines.append(cj)
                lines.append("```")
                lines.append("")
            }
        }

        if !timeline.isEmpty {
            lines.append("## Timeline")
            lines.append("")
            for item in timeline {
                lines.append("- **\(item.eventDate):** \(item.text) [\(item.sourceN)]")
            }
            lines.append("")
        }

        if !a.disagreements.isEmpty {
            lines.append("## Where sources disagreed")
            lines.append("")
            for d in a.disagreements {
                lines.append("- **\(d.point):** \(d.sideA.text) [\(d.sideA.sourceN)] vs. \(d.sideB.text) [\(d.sideB.sourceN)]")
            }
            lines.append("")
        }

        if !a.unknowns.isEmpty {
            lines.append("## What stayed unknown")
            lines.append("")
            for u in a.unknowns {
                lines.append("- **\(u.label):** \(u.why)")
            }
            lines.append("")
        }

        lines.append("## Sources")
        lines.append("")
        if a.sources.isEmpty {
            lines.append("None.")
        } else {
            for s in a.sources {
                let titleClean = multiSpace.replacing(s.title, with: " ").replacingOccurrences(of: "[", with: "(").replacingOccurrences(of: "]", with: ")").trimmingCharacters(in: .whitespacesAndNewlines)
                let label = titleClean.isEmpty || titleClean == s.url ? s.url : "[\(titleClean)](\(s.url.replacingOccurrences(of: "(", with: "%28").replacingOccurrences(of: ")", with: "%29")))"
                let readDate = s.date.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? dateStr : s.date
                let stLabel = switch s.status {
                case SourceRecord.used: "used"
                case SourceRecord.read: "read, not used"
                default: "could not read"
                }
                let hostPart = s.host.isEmpty ? "" : " · \(s.host)"
                lines.append("\(s.n). \(label)\(hostPart) · \(s.kind.key) · read \(readDate) · \(stLabel)")
            }
        }
        lines.append("")

        lines.append("## How this was checked")
        lines.append("")
        lines.append("\(a.extractedCount) claims found, \(a.claims.count) checked, \(a.unfoundedCount) left out because their quote was not on the page, \(a.notConfirmedCount) not confirmed. Research model: \(a.modelName.isEmpty ? "chat model" : a.modelName).")

        return lines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func escCell(_ s: String) -> String {
        multiSpace.replacing(s, with: " ").replacingOccurrences(of: "|", with: "\\|").trimmingCharacters(in: .whitespacesAndNewlines)
    }
}
