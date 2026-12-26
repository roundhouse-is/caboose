import Foundation

/// One currency-bearing amount on a line of a letter.
nonisolated struct LetterMoney: Sendable { let value: Decimal, text: String, currency: String, at: NSRange }

/// Reads amounts and total lines of a letter only. What cannot be read whole is not read.
nonisolated enum LetterSums {
    private static let sign = "(?:€|EUR|Euro|CHF|Fr\\.|USD|AUD|NZD|INR|₹|(?<!\\p{L})Rs\\.?(?!\\p{L})|\\$|GBP|£)"
    private static let space = "[ \u{00A0}\u{202F}]"
    private static let blanks = " \u{00A0}\u{202F}"
    private static let pattern = "(?i)(?<![\\d.,'])(\(sign)\(space)?)?(\\d{1,3}(?:[.,' \(blanks)\u{2019}]\\d{3})+[.,]\\d{2}|\\d{1,9}[.,]\\d{2}|\\d{1,9}(?=,-{1,2}|\(space)?(?:€|EUR\\b|Euro\\b|CHF\\b|USD\\b|AUD\\b|NZD\\b|GBP\\b|£)(?!\(space)?\\d)))(?![\\d'])(?![.,]\\d)(?:,-{1,2})?(\(space)?\(sign))?"
    private static let amount = try! NSRegularExpression(pattern: pattern)
    private static let prefixInt = try! NSRegularExpression(pattern: "(?i)(?<![\\d.,'])(\(sign)\(space)?)(\\d{1,9})(?![\\d.,'])(?!\(space)\\d{3})")
    private static let gap = try! NSRegularExpression(pattern: "(?i)(?<![\\d.,])(?:\(sign)\(space)?)?\\d{1,9}[.,]\(space)+\\d{2}(?!\\d)|(?<![\\d.,])\\d{1,9}[.,]\(space)+\\d{2}\(space)?(?:\(sign))")
    private static let day = try! NSRegularExpression(pattern: "^\\d{1,2}\\.\\d{2}$")
    private static let ends = try! NSRegularExpression(pattern: "^\\.(\\s|$)")
    private static let edge = "(?:(?<![\\p{L}\\d])(?=[\\p{L}\\d])|(?<=[\\p{L}\\d])(?![\\p{L}\\d]))"
    private static func r(_ s: String) -> Finder { Finder("(?i)" + s.replacingOccurrences(of: #"\b"#, with: edge)) }
    private static let totals = [
        r("\\bzu zahlen\\w*|\\bzahlbetrag|\\bzahlungsbetrag|\\boffener betrag|\\bnoch offen\\b|\\b(amount|total|balance) (due|payable)\\b|\\bamount to pay\\b|\\bto pay\\b"),
        r("\\brechnungsbetrag|\\brechnungsendbetrag|\\brechnungsgesamtbetrag|\\brechnungsendsumme|\\bgesamtbetrag|\\bgesamtsumme|\\bendbetrag|\\bendsumme|\\bbruttobetrag|\\brechnungssumme|\\b(invoice|grand) total\\b|\\btotal amount\\b|\\bgesamt\\b"),
        r("\\bsumme\\b|\\btotal\\b|\\bbetrag\\b|\\bamount\\b"),
    ]
    private static let notTotal = r("zwischensumme|sub-?total|\\bnetto|\\bnet\\b|\\bsteuerbetrag|\\bskonto|\\bdiscount|\\bmindest|\\bbereits bezahlt|\\bbereits gezahlt|\\balready paid")
    private static let coin = Finder("(?i)€|\\bEUR\\b|\\bEuro\\b|\\bCHF\\b|\\bUSD\\b|\\bAUD\\b|\\bNZD\\b|\\bINR\\b|₹|(?<!\\p{L})Rs\\.?(?!\\p{L})|\\$|\\bGBP\\b|£")

    private static func currency(_ s: String?) -> String? {
        switch (s ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "€", "eur", "euro": "EUR"
        case "chf", "fr.": "CHF"
        case "usd", "$": "USD"
        case "aud": "AUD"
        case "nzd": "NZD"
        case "inr", "rs", "rs.", "₹": "INR"
        case "gbp", "£": "GBP"
        default: nil
        }
    }
    private struct Found { let value: Decimal, text: String, currency: String?, at: NSRange }

    private static func parse(_ line: String) -> [Found] {
        let ns = line as NSString
        let gaps = gap.matches(in: line, range: NSRange(location: 0, length: ns.length)).map(\.range)
        var out: [Found] = []
        func add(_ g: [String?], _ at: NSRange) {
            if gaps.contains(where: { NSIntersectionRange($0, at).length > 0 }) { return }
            let after = ns.substring(from: at.upperBound), raw = g[2] ?? "", prefix = g[1], suffix = g[3]
            if after.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("%") { return }
            let afterRange = NSRange(location: 0, length: (after as NSString).length)
            if day.firstMatch(in: raw, range: NSRange(location: 0, length: (raw as NSString).length)) != nil, ends.firstMatch(in: after, range: afterRange) != nil,
               (1...12).contains(Int(raw.suffix(2)) ?? 0), (prefix ?? "").trimmingCharacters(in: .whitespaces).isEmpty, (suffix ?? "").trimmingCharacters(in: .whitespaces).isEmpty { return }
            let before = ns.substring(to: at.location)
            let chars = Array(raw), rawAt = at.location + (g[1]?.utf16.count ?? 0)
            if chars.count == 3, chars.allSatisfy(\.isNumber), rawAt >= 2 {
                let prev = Array(ns.substring(with: NSRange(location: rawAt - 2, length: 2)))
                if prev.count == 2, prev[0].isNumber, prev[1] == " " || prev[1] == "\u{00A0}" || prev[1] == "\u{202F}" { return }
            }
            if chars.allSatisfy(\.isNumber), rawAt >= 3 {
                let p1 = ns.substring(with: NSRange(location: rawAt - 1, length: 1)), p2 = ns.substring(with: NSRange(location: rawAt - 2, length: 1)), p3 = ns.substring(with: NSRange(location: rawAt - 3, length: 1))
                if p3.first?.isNumber == true, p2 == "." || p2 == ",", p1 == " " || p1 == "\u{00A0}" || p1 == "\u{202F}" { return }
            }
            let cents = chars.count > 2 && ".,".contains(chars[chars.count - 3]), digits = raw.filter(\.isNumber)
            let whole = cents ? String(digits.dropLast(2)) : digits
            let front = whole.drop { $0 == "0" }, text = (front.isEmpty ? "0" : String(front)) + "." + (cents ? String(digits.suffix(2)) : "00")
            guard let v = Decimal(string: text, locale: Locale(identifier: "en_US_POSIX")) else { return }
            out.append(Found(value: v, text: text, currency: currency(prefix) ?? currency(suffix), at: at))
            _ = before
        }
        for m in amount.matches(in: line, range: NSRange(location: 0, length: ns.length)) {
            let g = (0..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? nil : ns.substring(with: m.range(at: $0)) }
            add(g, m.range)
        }
        for m in prefixInt.matches(in: line, range: NSRange(location: 0, length: ns.length)) where !out.contains(where: { $0.at.location == m.range.location }) {
            let g = (0..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? nil : ns.substring(with: m.range(at: $0)) } + [nil]
            add(Array(g.prefix(4)), m.range)
        }
        return out.sorted { $0.at.location < $1.at.location }
    }

    /// Currency-bearing amounts in `line`, safe ones only.
    static func of(_ line: String) -> [LetterMoney] {
        var seen = Set<String>()
        return parse(line).compactMap { f in
            guard let c = f.currency, seen.insert("\(f.at.location)|\(f.value)").inserted else { return nil }
            return LetterMoney(value: f.value, text: f.text, currency: c, at: f.at)
        }
    }
    /// True when a decimal amount is printed with a blank after its decimal separator, so it is not read safely.
    static func unread(_ line: String) -> Bool { gap.firstMatch(in: line, range: NSRange(location: 0, length: (line as NSString).length)) != nil }

    /// How many amounts, with or without a currency, stand on `line`.
    static func count(_ line: String) -> Int { parse(line).count }

    private static func norm(_ s: String) -> String { s.replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces) }
    /// The pay sentence `quote` itself, as printed on `page`.
    static func payLines(_ page: String, _ quote: String) -> [String] {
        let lines = page.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }, q = norm(quote)
        let hits = lines.indices.filter { i in let t = norm(lines[i]); return !t.isEmpty && (q.contains(t) || t.contains(q)) }
        var out: [String] = []
        for l in quote.components(separatedBy: "\n").map({ $0.trimmingCharacters(in: .whitespaces) }) + hits.map({ lines[$0] }) where !l.isEmpty && !out.contains(l) { out.append(l) }
        return out
    }
    /// The line after the pay sentence `quote` on `page`.
    static func nextLine(_ page: String, _ quote: String) -> String? {
        let lines = page.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }, q = norm(quote)
        let hits = lines.indices.filter { i in let t = norm(lines[i]); return !t.isEmpty && (q.contains(t) || t.contains(q)) }
        guard let last = hits.max(), last + 1 < lines.count else { return nil }
        return lines[last + 1]
    }
    /// The printed amount lines of the total, at the best label.
    static func totalLines(_ page: String) -> [String] {
        let lines = page.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }, each = lines.map(parse)
        var best = Int.max, out: [String] = []
        for (i, l) in lines.enumerated() {
            guard let rank = totals.firstIndex(where: { $0.hit(l) }) else { continue }
            let at = each[i].isEmpty && i + 1 < lines.count && each[i + 1].count == 1 && lines[i + 1].filter(\.isLetter).count <= 4 ? i + 1 : i
            guard !each[at].isEmpty else { continue }
            let first = each[at][0].at.location, ns = lines[at] as NSString
            let before = (at == i ? "" : l + " ") + ns.substring(to: min(first, ns.length))
            guard !notTotal.hit(before) else { continue }
            if rank < best { best = rank; out = [] }
            if rank == best, !out.contains(lines[at]) { out.append(lines[at]) }
        }
        return out
    }
    /// The amount lines of the total of a bill to pay; none for a credit, a direct debit or a paper that was paid.
    static func totalLinesOf(_ page: String, _ today: Day) -> [String] {
        let kind = BillRead.read([page.components(separatedBy: "\n")], codes: [], today: today.iso).kind
        return kind == .credit || kind == .collected || BillRead.paid(page, today: today.iso) ? [] : totalLines(page)
    }
    /// The currency that stands on a line without an amount, such as a total label.
    static func currencyIn(_ line: String) -> String? {
        guard let g = coin.groups(line).first, let token = g.first ?? nil else { return nil }
        return currency(token)
    }
    /// The dollar that a bare sign means on this page: that of the scheme of its bill to pay, else the only one of Australia or New Zealand that
    /// is written out at an amount that also stands there with the bare sign.
    static func local(_ page: String, _ today: Day) -> String? {
        if let s = scheme(page, today) { return s }
        let all = page.components(separatedBy: "\n").flatMap { ln in of(ln).map { (named(ln, $0), $0) } }, bare = Set(all.filter { $0.1.currency == "USD" }.map(\.1.value))
        let found = Set(all.filter { bare.contains($0.1.value) }.compactMap(\.0))
        return found.count == 1 ? found.first : nil
    }
    /// The dollar of Australia or New Zealand that is written out at the amount `m` on `line`, also beside a sign, as in AUD $84.30.
    private static func named(_ line: String, _ m: LetterMoney) -> String? {
        if m.currency == "AUD" || m.currency == "NZD" { return m.currency }
        let ns = line as NSString
        return (written.groups(ns.substring(with: m.at)).first ?? before.groups(ns.substring(to: m.at.location)).first)?.last ?? nil
    }
    private static let written = Finder("\\b(AUD|NZD)\\b"), before = Finder("\\b(AUD|NZD)\\s*$")
    private static func scheme(_ page: String, _ today: Day) -> String? {
        let bill = BillRead.read([page.components(separatedBy: "\n")], codes: [], today: today.iso)
        guard bill.kind == .pay else { return nil }
        switch bill.scheme { case "au": return "AUD"; case "nz": return "NZD"; default: return nil }
    }
}
