import Foundation

/// How much time, search breadth, and context a research run may spend.
nonisolated enum ResearchDepth: String, CaseIterable, Codable, Sendable {
    case quick, normal, deep

    var key: String { rawValue }
    var label: String {
        switch self {
        case .quick: "Quick"
        case .normal: "Normal"
        case .deep: "Deep"
        }
    }
    var maxLines: Int {
        switch self {
        case .quick: 3
        case .normal: 5
        case .deep: 8
        }
    }
    var avenuesPerLine: Int {
        switch self {
        case .quick: 2
        case .normal: 3
        case .deep: 4
        }
    }
    var maxPages: Int {
        switch self {
        case .quick: 10
        case .normal: 24
        case .deep: 48
        }
    }
    var shownMinutes: Int {
        switch self {
        case .quick: 3
        case .normal: 8
        case .deep: 20
        }
    }
    var hardStopMinutes: Int {
        switch self {
        case .quick: 6
        case .normal: 15
        case .deep: 35
        }
    }
    var maxTokens: Int {
        switch self {
        case .quick: 80_000
        case .normal: 200_000
        case .deep: 450_000
        }
    }
    var otherSideScope: String {
        switch self {
        case .quick: "major objections"
        case .normal: "conditions, exceptions, and complaints"
        case .deep: "all contradictions, primary disclosures, and dated objections"
        }
    }

    var budget: ResearchBudget {
        ResearchBudget(
            sources: maxPages,
            seconds: Double(hardStopMinutes * 60),
            tokens: maxTokens,
            avenuesPerLine: avenuesPerLine
        )
    }

    static func of(_ key: String?) -> ResearchDepth {
        allCases.first { $0.rawValue.caseInsensitiveCompare(key?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "") == .orderedSame } ?? .normal
    }

    static func defaultFor(_ lineCount: Int) -> ResearchDepth {
        lineCount <= 2 ? .quick : .normal
    }

    static func historyKey(_ depth: ResearchDepth, server: ModelServer, model: String) -> String {
        "\(depth.rawValue)|\(server.url.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())|\(model.trimmingCharacters(in: .whitespacesAndNewlines))"
    }

    static func medianMinutes(_ history: [Int], fallback: Int) -> Int {
        guard !history.isEmpty else { return fallback }
        let s = history.sorted()
        return s[s.count / 2]
    }
}

nonisolated enum SourceKind: String, CaseIterable, Codable, Sendable {
    case official, independent, people, press, aggregator

    var key: String { rawValue }
    static func of(_ raw: String?) -> SourceKind? {
        guard let t = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() else { return nil }
        return SourceKind(rawValue: t)
    }
}

nonisolated enum ClaimKind: String, CaseIterable, Codable, Sendable {
    case fact, marketing, opinion

    var key: String { rawValue }
    static func of(_ raw: String?) -> ClaimKind {
        guard let t = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() else { return .fact }
        return ClaimKind(rawValue: t) ?? .fact
    }
}

nonisolated enum ClaimState: String, CaseIterable, Codable, Sendable {
    case solid, marketing, contested, unfounded, contradicted
    case notConfirmed = "not_checked"
    case view = "opinion"
}

nonisolated enum SupportVerdict: Sendable {
    case yes, no, unsure
}

nonisolated struct ExtractedClaim: Equatable, Sendable {
    var claim: String
    var quote: String
    var kind: ClaimKind = .fact
    var date = ""
    var about = ""
    var subject = ""
    var value = ""
}

nonisolated struct ParsedPageClaims: Equatable, Sendable {
    var sourceKind: SourceKind
    var pageDate: String
    var claims: [ExtractedClaim]
}

nonisolated struct GroundedClaim: Codable, Equatable, Sendable {
    var id: String
    var lineId: String
    var sourceN: Int
    var host: String
    var sourceKind: SourceKind
    var sourceDate: String
    var text: String
    var quote: String
    var kind: ClaimKind
    var eventDate = ""
    var state: ClaimState = .solid
    var subject = ""
    var about = ""
    var value = ""
}

nonisolated struct SourceRecord: Codable, Equatable, Sendable {
    static let used = "used", read = "read", failed = "failed"
    var n: Int
    var url: String
    var title: String
    var host: String
    var kind: SourceKind
    var date: String
    var status: String
}

nonisolated struct Disagreement: Equatable, Sendable {
    var point: String
    var sideA: GroundedClaim
    var sideB: GroundedClaim
}

nonisolated struct OriginClaim: Equatable, Sendable {
    var host: String
    var quote: String
}

nonisolated struct LightSummary: Equatable, Sendable {
    var verdictOrigins: Int
    var answeredLines: Int
    var totalLines: Int
    var extractedClaims: Int
    var unfoundedClaims: Int
    var planFallback: Bool
    var checkedSupport: Int
    var unsureSupport: Int
    var givenOwn: Bool = false
}

nonisolated struct LightResult: Equatable, Sendable {
    var isLight: Bool
    var reasons: [String]
}

/// Code-enforced grounding: quote matching, origin independence, and claim state rules.
nonisolated enum ResearchGround {
    private static let hyphenBreak = Pattern(#"(\p{L})-\s*\r?\n\s*(\p{L})"#)
    private static let multiSpace = Pattern(#"[\s\x{00A0}\x{202F}]+"#)
    private static let minQuoteChars = 8

    static func normalise(_ text: String) -> String {
        let joined = hyphenBreak.replacing(text) { m in m.groups[1] + m.groups[2] }
        var out = String()
        out.reserveCapacity(joined.count)
        for ch in joined {
            switch ch {
            case "\u{2018}", "\u{2019}", "\u{201A}", "\u{201B}": out.append("'")
            case "\u{201C}", "\u{201D}", "\u{201E}", "\u{201F}", "\u{00AB}", "\u{00BB}": out.append("\"")
            case "\u{2013}", "\u{2014}", "\u{2212}", "\u{2011}": out.append("-")
            default: out.append(ch)
            }
        }
        return multiSpace.replacing(out, with: " ").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    }

    static func quoteFound(_ pageText: String, _ quote: String) -> Bool {
        let q = normalise(quote)
        guard q.count >= minQuoteChars else { return false }
        return normalise(pageText).contains(q)
    }

    static func passageAround(_ pageText: String, _ quote: String, pad: Int = 240) -> String {
        let words = normalise(quote).split(separator: " ").filter { $0.count >= 3 }.map(String.init)
        guard let anchor = words.max(by: { $0.count < $1.count }),
              let r = pageText.lowercased().range(of: anchor) else { return quote }
        let start = pageText.index(r.lowerBound, offsetBy: -pad, limitedBy: pageText.startIndex) ?? pageText.startIndex
        let end = pageText.index(r.upperBound, offsetBy: pad, limitedBy: pageText.endIndex) ?? pageText.endIndex
        return String(pageText[start..<end])
    }

    /// Two pages on the same host count once, and identical normalised quotes across hosts count once.
    static func independentOrigins(_ claims: [OriginClaim]) -> Int {
        var hosts = Set<String>(), quotes = Set<String>(), count = 0
        for c in claims {
            let h = c.host.lowercased().replacingOccurrences(of: "www.", with: "")
            let q = normalise(c.quote)
            guard !h.isEmpty, !q.isEmpty else { continue }
            let newHost = hosts.insert(h).inserted
            let newQuote = quotes.insert(q).inserted
            if newHost && newQuote { count += 1 }
        }
        return count
    }

    static func hostOf(_ url: String) -> String {
        let h = URL(string: url)?.host?.lowercased() ?? ""
        return h.hasPrefix("www.") ? String(h.dropFirst(4)) : h
    }
}

nonisolated enum ResearchClaims {
    static func parse(_ raw: String, defaultKind: SourceKind = .press) -> ParsedPageClaims {
        guard let from = raw.firstIndex(of: "{"), let to = raw.lastIndex(of: "}"), from <= to else {
            return ParsedPageClaims(sourceKind: defaultKind, pageDate: "", claims: [])
        }
        guard let obj = JSON.parse(String(raw[from...to])), obj.fields != nil else {
            return ParsedPageClaims(sourceKind: defaultKind, pageDate: "", claims: [])
        }
        let kind = SourceKind.of(obj["source_kind"]?.text) ?? defaultKind
        let date = (obj["page_date"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let arr = obj["claims"]?.items ?? []
        var out: [ExtractedClaim] = []
        for item in arr {
            guard item.fields != nil else { continue }
            let claim = (item["claim"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let quote = (item["quote"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if claim.isEmpty || quote.isEmpty { continue }
            out.append(ExtractedClaim(
                claim: claim,
                quote: quote,
                kind: ClaimKind.of(item["kind"]?.text),
                date: (item["date"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                about: (item["about"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                subject: (item["subject"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                value: (item["value"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            ))
        }
        return ParsedPageClaims(sourceKind: kind, pageDate: date, claims: out)
    }
}

nonisolated enum ResearchLight {
    static func evaluate(_ s: LightSummary) -> LightResult {
        var reasons: [String] = []
        if s.verdictOrigins < 2 {
            if s.givenOwn {
                reasons.append("Only their own website answered")
            } else {
                reasons.append(s.verdictOrigins == 0 ? "No independent source answered the main question" : "Only 1 source answered the main question")
            }
        }
        if s.totalLines > 0 && s.answeredLines * 2 < s.totalLines {
            reasons.append("only \(s.answeredLines) of \(s.totalLines) lines found checked answers")
        }
        if s.extractedClaims > 0 && s.unfoundedClaims * 3 > s.extractedClaims {
            reasons.append("\(s.unfoundedClaims) of \(s.extractedClaims) extracted claims had no verbatim quote on the page")
        }
        if s.planFallback {
            reasons.append("could not split the question into sub-questions")
        }
        if s.checkedSupport > 0 && s.unsureSupport * 2 > s.checkedSupport {
            reasons.append("\(s.unsureSupport) of \(s.checkedSupport) claims could not be confirmed by the check")
        }
        return LightResult(isLight: !reasons.isEmpty, reasons: reasons)
    }
}
