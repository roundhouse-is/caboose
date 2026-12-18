import Foundation

/// RFC 9309 robots.txt rules for token `Caboose`, matching `shopping.json["robots"]`.
nonisolated enum Robots {
    enum Answer: String, Equatable, Sendable {
        case allowed
        case refused
        case notnow
    }

    struct Rule: Sendable {
        let allow: Bool
        let pattern: String
    }

    static let token = "caboose"

    static func allows(body: String, status: Int, path: String) -> Answer {
        if status == 0 || (500..<600).contains(status) { return .notnow }
        if (400..<500).contains(status) { return .allowed }
        guard (200..<300).contains(status) else { return .notnow }

        let groups = parse(body)
        let own = groups.filter { $0.agents.contains(token) }.flatMap(\.rules)
        let fallback = groups.filter { $0.agents.contains("*") }.flatMap(\.rules)
        let rules = own.isEmpty ? fallback : own
        if rules.isEmpty { return .allowed }

        let target = path.isEmpty ? "/" : path
        var bestLen = -1
        var bestAllow = true
        for rule in rules {
            guard !rule.pattern.isEmpty else { continue }
            guard matches(pattern: rule.pattern, path: target) else { continue }
            let len = rule.pattern.utf8.count
            if len > bestLen || (len == bestLen && rule.allow) {
                bestLen = len
                bestAllow = rule.allow
            }
        }
        return bestLen >= 0 ? (bestAllow ? .allowed : .refused) : .allowed
    }

    private struct Group {
        var agents: [String] = []
        var rules: [Rule] = []
    }

    private static func parse(_ body: String) -> [Group] {
        var groups: [Group] = []
        var current = Group()
        var seenRule = false

        for rawLine in body.split(whereSeparator: \.isNewline) {
            let line = rawLine.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
            let trimmed = line.trimmingCharacters(in: .whitespaces)
            guard !trimmed.isEmpty, let colon = trimmed.firstIndex(of: ":") else { continue }

            let field = trimmed[..<colon].trimmingCharacters(in: .whitespaces).lowercased()
            let value = trimmed[trimmed.index(after: colon)...].trimmingCharacters(in: .whitespaces)

            switch field {
            case "user-agent":
                if seenRule {
                    if !current.agents.isEmpty { groups.append(current) }
                    current = Group()
                    seenRule = false
                }
                if !value.isEmpty {
                    current.agents.append(value.lowercased())
                }
            case "allow":
                seenRule = true
                if !current.agents.isEmpty && !value.isEmpty {
                    current.rules.append(Rule(allow: true, pattern: value))
                }
            case "disallow":
                seenRule = true
                if !current.agents.isEmpty && !value.isEmpty {
                    current.rules.append(Rule(allow: false, pattern: value))
                }
            default:
                continue
            }
        }
        if !current.agents.isEmpty { groups.append(current) }
        return groups
    }

    private static func matches(pattern: String, path: String) -> Bool {
        let p = Array(pattern.utf8)
        let s = Array(path.utf8)
        let anchoredEnd = p.last == UInt8(ascii: "$")
        let pat = anchoredEnd ? Array(p.dropLast()) : p

        // DP matching over pattern (with `*` wildcard) against path prefix (or full path if `$`).
        let m = pat.count
        let n = s.count
        var dp = Array(repeating: Array(repeating: false, count: n + 1), count: m + 1)
        dp[0][0] = true
        for i in 1...m {
            if pat[i - 1] == UInt8(ascii: "*") {
                dp[i][0] = dp[i - 1][0]
            }
        }
        if m > 0 {
            for i in 1...m {
                for j in 1...n {
                    if pat[i - 1] == UInt8(ascii: "*") {
                        dp[i][j] = dp[i - 1][j] || dp[i][j - 1]
                    } else if pat[i - 1] == s[j - 1] {
                        dp[i][j] = dp[i - 1][j - 1]
                    }
                }
            }
        }
        if anchoredEnd { return dp[m][n] }
        for j in 0...n where dp[m][j] { return true }
        return false
    }
}
