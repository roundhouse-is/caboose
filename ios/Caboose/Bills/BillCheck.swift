import Foundation

/// The rules that a field of a bill has to pass. They find a misread digit and say nothing about whose account it is. Nothing here guesses one.
nonisolated enum BillCheck {
    // MARK: Numbers with a check sum

    /// How long the account number of each country is, by the register of ISO 13616.
    private static let lengths = [
        "AD": 24, "AE": 23, "AL": 28, "AT": 20, "AZ": 28, "BA": 20, "BE": 16, "BG": 22, "BH": 22, "BR": 29, "CH": 21, "CR": 22, "CY": 28, "CZ": 24, "DE": 22, "DK": 18, "DO": 28, "EE": 20, "EG": 29, "ES": 24,
        "FI": 18, "FO": 18, "FR": 27, "GB": 22, "GE": 22, "GI": 23, "GL": 18, "GR": 27, "GT": 28, "HR": 21, "HU": 28, "IE": 22, "IL": 23, "IS": 26, "IT": 27, "JO": 30, "KW": 30, "KZ": 20, "LB": 28, "LI": 21,
        "LT": 20, "LU": 20, "LV": 21, "MC": 27, "MD": 24, "ME": 22, "MK": 19, "MT": 31, "NL": 18, "NO": 15, "PL": 28, "PT": 25, "QA": 29, "RO": 24, "RS": 22, "SA": 24, "SE": 24, "SI": 19, "SK": 24, "SM": 27,
        "TN": 24, "TR": 26, "UA": 29, "VA": 22, "XK": 20,
    ]
    static func length(_ country: some StringProtocol) -> Int? { lengths[String(country)] }
    static func bare(_ s: String) -> String { s.filter { !$0.isWhitespace }.uppercased() }

    /// The account without its gaps, or nil when its length or its sum is wrong.
    static func account(_ s: String) -> String? {
        let t = bare(s)
        return length(t.prefix(2)) == t.count && whole(t) ? t : nil
    }
    /// A creditor reference of ISO 11649.
    static func creditor(_ s: String) -> String? {
        let t = bare(s)
        return t.hasPrefix("RF") && (5...25).contains(t.count) && whole(t) ? t : nil
    }
    /// The 27 digits of a Swiss bill, whose last one is a check digit modulo 10 that carries over.
    static func slip(_ s: String) -> String? {
        let t = bare(s), d = t.compactMap(\.wholeNumberValue)
        guard t.count == 27, d.count == 27, t.allSatisfy(\.isASCII), d.contains(where: { $0 > 0 }) else { return nil }
        let carry = d.dropLast().reduce(0) { [0, 9, 4, 6, 8, 2, 7, 1, 3, 5][($0 + $1) % 10] }
        return (10 - carry) % 10 == d[26] ? t : nil
    }
    /// Modulo 97 over the number with its first four characters at the end and letters as 10 to 35.
    private static func whole(_ t: String) -> Bool {
        guard t.count > 4, t.prefix(2).allSatisfy(\.isLetter), t.dropFirst(2).prefix(2).allSatisfy(\.isNumber) else { return false }
        var rest = 0
        for c in t.dropFirst(4) + t.prefix(4) {
            guard c.isASCII, let v = c.wholeNumberValue ?? c.asciiValue.flatMap({ (65...90).contains($0) ? Int($0) - 55 : nil }) else { return false }
            rest = (rest * (v > 9 ? 100 : 10) + v) % 97
        }
        return rest == 1
    }

    // MARK: New Zealand accounts

    private static let nzBanks: Set<String> = ["01", "02", "03", "04", "05", "06", "08", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "30", "31", "38", "88"]
    private static let nzWeights: [Character: [Int]] = [
        "A": [0, 0, 6, 3, 7, 9, 0, 0, 10, 5, 8, 4, 2, 1, 0, 0, 0, 0],
        "B": [0, 0, 0, 0, 0, 0, 0, 0, 10, 5, 8, 4, 2, 1, 0, 0, 0, 0],
        "D": [0, 0, 0, 0, 0, 0, 0, 7, 6, 5, 4, 3, 2, 1, 0, 0, 0, 0],
        "E": [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 5, 4, 3, 2, 0, 0, 0, 1],
        "F": [0, 0, 0, 0, 0, 0, 0, 1, 7, 3, 1, 7, 3, 1, 0, 0, 0, 0],
        "G": [0, 0, 0, 0, 0, 0, 0, 1, 3, 7, 1, 3, 7, 1, 0, 3, 7, 1],
    ]
    private struct NZ { let bank, branch, base, suffix: String
        var canonical: String {
            let b = base.count == 8 && base.hasPrefix("0") ? String(base.dropFirst()) : String(repeating: "0", count: max(0, 7 - base.count)) + base
            let br = String(repeating: "0", count: max(0, 4 - branch.count)) + branch
            let sf = suffix.count <= 2 ? String(repeating: "0", count: 2 - suffix.count) + suffix : suffix
            return "\(bank)-\(br)-\(b)-\(sf)"
        }
    }
    private static let nzGrouped = Finder(#"^(?<![\d-])(\d{2})[ -](\d{2,4})[ -](\d{5,8})[ -](\d{2,4})(?![\d-])$"#)
    private static let nzAny = Finder(#"(?<![\d-])(\d{2})[ -](\d{2,4})[ -](\d{5,8})[ -](\d{2,4})(?![\d-])"#)
    private static let nzCompact = Finder(#"(?<![\d])(\d{15,16})(?![\d])"#)
    private static let nzWord = Finder(#"(?i)account|konto"#)
    private static func nzParts(_ s: String) -> [NZ] {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if let g = nzGrouped.groups(t).first, let bank = g[1], let branch = g[2], let base = g[3], let suffix = g[4] {
            guard nzBanks.contains(bank), (1...4).contains(branch.count), (4...8).contains(base.count), (1...4).contains(suffix.count) else { return [] }
            return [NZ(bank: bank, branch: branch, base: base, suffix: suffix)]
        }
        let d = t.filter(\.isNumber)
        guard t.allSatisfy({ $0.isNumber || $0 == "-" || $0 == " " }), [15, 16].contains(d.count) else { return [] }
        let a = Array(d)
        let bank = String(a[0..<2]); guard nzBanks.contains(bank) else { return [] }
        func part(_ from: Int, _ to: Int) -> String { String(a[from..<to]) }
        if a.count == 15 { return [NZ(bank: bank, branch: part(2, 6), base: part(6, 13), suffix: part(13, 15))] }
        return [NZ(bank: bank, branch: part(2, 6), base: part(6, 13), suffix: part(13, 16)), NZ(bank: bank, branch: part(2, 6), base: part(6, 14), suffix: part(14, 16))]
    }
    private static func nzPad(_ s: String, _ n: Int) -> String { String(repeating: "0", count: max(0, n - s.count)) + s }
    private static func nzSum(_ p: NZ) -> Bool {
        let digits = Array(nzPad(p.bank, 2) + nzPad(p.branch, 4) + nzPad(p.base, 8) + nzPad(p.suffix, 4))
        guard digits.count == 18 else { return false }
        let algo: Character = switch p.bank {
        case "08": "D"; case "25": "F"; case "31": "X"; case "26": "G"
        default: String(digits[6..<14]).compare("00990000") == .orderedAscending ? "A" : "B"
        }
        if algo == "X" { return true }
        let w = nzWeights[algo]!
        func sumDigits(_ n: Int) -> Int { n / 10 + n % 10 }
        var total = 0
        for i in 0..<18 {
            guard let d = digits[i].wholeNumberValue else { return false }
            var product = d * w[i]
            if algo == "E" || algo == "G" { product = sumDigits(product); product = sumDigits(product) }
            total += product
        }
        return total % (algo == "F" || algo == "G" ? 10 : 11) == 0
    }
    static func nzCanonical(_ s: String) -> String? { nzParts(s).first?.canonical }
    /// The canonical New Zealand account, or nil when its bank, shape or sum is wrong.
    static func nzAccount(_ s: String) -> String? { nzParts(s).first(where: nzSum)?.canonical }
    static func nzAccounts(_ text: String) -> (good: [String], bad: [String]) {
        var good: [String] = [], bad: [String] = []
        func add(_ raw: String) {
            let parts = nzParts(raw); guard !parts.isEmpty else { return }
            if let ok = parts.first(where: nzSum) { if !good.contains(ok.canonical) { good.append(ok.canonical) } }
            else if !bad.contains(parts[0].canonical) { bad.append(parts[0].canonical) }
        }
        for g in nzAny.groups(text) { if let v = g[0] { add(v) } }
        for g in nzCompact.groups(text) {
            guard let v = g[0], let at = g[0].flatMap({ _ in text.range(of: v)?.lowerBound }) else { continue }
            let before = String(text[..<at].suffix(24))
            if nzWord.hit(before) { add(v) }
        }
        return (good, bad.filter { !good.contains($0) })
    }

    // MARK: Money

    /// An amount is kept as "84.30".
    static func amount(cents: Int) -> String { "\(cents / 100).\(cents % 100 < 10 ? "0" : "")\(cents % 100)" }
    static func cents(_ amount: String?) -> Int? {
        let p = (amount ?? "").split(separator: ".", omittingEmptySubsequences: false)
        guard (1...2).contains(p.count), let whole = Int(p[0]), whole >= 0, p[0].count <= 12, p[0].allSatisfy(\.isNumber) else { return nil }
        guard p.count == 2 else { return whole * 100 }
        guard (1...2).contains(p[1].count), p[1].allSatisfy(\.isNumber), let part = Int(p[1]) else { return nil }
        return whole * 100 + (p[1].count == 1 ? part * 10 : part)
    }
    private static let money = Finder(#"(-\s?)?(?<![\d.,])(\d{1,3}(?:([.,'\x{2019}])\d{3})(?:\3\d{3})*|\d+)([.,])(\d{2})(?!\d|[.,]\d|\s?%)"#)
    private static let spaced = Finder(#"(-\s?)?(?<![\d.,])(\d{1,3}(?:([.,'\x{2019}\x{00A0}\x{202F} ])\d{3})(?:\3\d{3})*|\d+)([.,])(\d{2})(?!\d|[.,]\d|\s?%)"#)
    /// Every amount with two decimals, in cents. `spaces` also takes "1 949.75" as one, which Swiss bills print.
    static func amounts(_ s: String, spaces: Bool = false) -> [Int] {
        (spaces ? spaced : money).groups(s).compactMap { g in
            guard let whole = g[2], let part = g[5], g[3] == nil || g[3] != g[4], let n = Int(whole.filter(\.isNumber)), n < 1_000_000_000_000, let c = Int(part) else { return nil }
            return (n * 100 + c) * (g[1] == nil ? 1 : -1)
        }
    }
    private static let round = Finder(#"^\D{0,6}(\d{1,3}(?:[.,' ]\d{3})+|\d{1,9})(?:[.,][-\x{2013}\x{2014}]+)?\D{0,6}$"#)
    /// One amount in words of its own, also "240 Euro".
    static func one(_ s: String) -> Int? {
        let all = amounts(s, spaces: true)
        if all.count == 1, all[0] > 0 { return all[0] }
        return all.isEmpty ? round.groups(s).first?[1].flatMap { Int($0.filter(\.isNumber)) }.flatMap { $0 > 0 ? $0 * 100 : nil } : nil
    }

    // MARK: Days

    private static let months = ["jan", "feb", "mär|mar|mrz", "apr", "mai|may", "jun", "jul", "aug", "sep", "okt|oct", "nov", "dez|dec"].map { $0.split(separator: "|").map(String.init) }
    private static func month(_ name: String) -> Int? { let n = name.lowercased(); return FolderDates.month(name) ?? months.firstIndex { $0.contains { n.hasPrefix($0) } }.map { $0 + 1 } }
    private static let names = #"(jan(?:uar|uary)?|feb(?:ruar|ruary)?|mär(?:z)?|mar(?:ch)?|mrz|apr(?:il)?|mai|may|jun[ie]?|jul[iy]?|aug(?:ust)?|sept?(?:ember)?|o[kc]t(?:ober)?|nov(?:ember)?|de[zc](?:ember)?|"# + FolderDates.monthNames.map(NSRegularExpression.escapedPattern).joined(separator: "|") + #")\b\.?"#
    private static let forms: [(Finder, (Int, Int, Int))] = [
        (Finder(#"(?<![\d.])(\d{1,2})\.\s?(\d{1,2})\.\s?(\d{4}|\d{2})(?!\d)"#), (3, 2, 1)), (Finder(#"(?<!\d)(\d{1,2})/(\d{1,2})/(\d{4})(?!\d)"#), (3, 2, 1)), (Finder(#"(?<![\d-])(\d{4})-(\d{2})-(\d{2})(?![\d-])"#), (1, 2, 3)),
        (Finder(#"(?i)(?<!\d)(\d{1,2})(?:\.|st|nd|rd|th|er|º)?\s*(?:de\s|d')?"# + names + #"\s*(?:de\s)?(\d{4})(?!\d)"#), (3, 2, 1)), (Finder(#"(?i)\b"# + names + #"\s+(\d{1,2})(?:st|nd|rd|th)?,?\s+(\d{4})(?!\d)"#), (3, 1, 2)),
    ]
    /// Every real date, as "2026-12-28", in the order of the words.
    static func days(_ s: String) -> [String] {
        forms.flatMap { f, at in
            zip(f.places(s), f.groups(s)).compactMap { p, g -> (Int, String)? in
                guard let y = g[at.0].flatMap({ Int($0) }), let m = g[at.1].flatMap({ Int($0) ?? month($0) }), let d = g[at.2].flatMap({ Int($0) }) else { return nil }
                return day(y < 100 ? 2000 + y : y, m, d).map { (p.location, $0) }
            }
        }.sorted { $0.0 < $1.0 }.map(\.1)
    }
    static func day(_ y: Int, _ m: Int, _ d: Int) -> String? {
        guard (1...12).contains(m), (2000...2099).contains(y), let first = calendar.date(from: DateComponents(year: y, month: m)), calendar.range(of: .day, in: .month, for: first)?.contains(d) == true else { return nil }
        return String(format: "%04d-%02d-%02d", y, m, d)
    }
    /// The days of a bill are those of its calendar, wherever the phone is.
    private static let calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .current; return c }()
    static func date(_ day: String?) -> Date? {
        let p = (day ?? "").split(separator: "-").compactMap { Int($0) }
        return p.count == 3 ? calendar.date(from: DateComponents(year: p[0], month: p[1], day: p[2])) : nil
    }
    static func day(_ d: Date) -> String { let c = calendar.dateComponents([.year, .month, .day], from: d); return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!) }
    static func add(_ n: Int, _ unit: Calendar.Component, to day: String) -> String? { date(day).flatMap { calendar.date(byAdding: unit, value: n, to: $0) }.map(Self.day) }
    /// Not more than a year away, which a misread year is.
    static func near(_ day: String, _ today: String) -> Bool { abs((date(day) ?? .distantPast).timeIntervalSince(date(today) ?? .now)) <= 366 * 86_400 }
}
