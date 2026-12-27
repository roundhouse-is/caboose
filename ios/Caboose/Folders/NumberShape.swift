import Foundation

/// Whether a value that a reading calls an order or booking number looks like one. Only its form counts, never a word of some company: a
/// ticket prints ages, cards with their count, days and prices beside the number, and a reading can take one of them for it.
nonisolated enum NumberShape: String, Sendable {
    /// `doubt`: it may be one, so it keeps the word of the mail and waits behind More. `no`: an amount, a day, an age range or a card with its count.
    case yes, doubt, no

    // The dash of a range can be a hyphen or an en dash.
    private static let ages = Finder(#"^(\d{1,2})\s*[-\x{2013}]\s*(\d{1,3})(?:\s+(\p{L}+\.?)|(\p{L}{4,}\.?))?$"#)
    private static let card = Finder(#"^\d\s*x?\s+(\p{L}{2,})\.?(\s?)(\d{0,3})\s+\d$"#)
    private static let dated = Finder(#"^(\d{1,2})([./-])\s?(\d{1,2})\2\s?(?:19|20)\d{2}$"#)
    private static let iso = Finder(#"^(?:19|20)\d{2}-(\d{2})-(\d{2})(?:T\d{2}:.*)?$"#)
    private static let spelled = Finder(#"^\d{1,2}\.?\s+\p{L}{3,}\.?\s+(19|20)\d{2}$"#)
    private static let part = Finder(#"^(?:\d{1,2}[./](19|20)\d{2}|(19|20)\d{2}|\d{1,4}[.,]\d{2}|\d{1,2}\.\s?\d{1,2}\.\s?\d{2})$"#)
    private static let locator = Finder("^(?=.*[A-Z])[A-Z0-9]{6}$")
    private static let glued = Finder(#"^\p{L}{3,}\d{1,2}$"#)

    private static func number(_ s: String?) -> Int { s.flatMap { Int($0) } ?? 0 }
    private static func small(_ s: String) -> Bool { s.contains(where: \.isLowercase) }
    private static func day(_ v: String) -> Bool {
        if let g = iso.groups(v).first { return (1...12).contains(number(g[1])) && (1...31).contains(number(g[2])) }
        if spelled.hit(v) { return small(v) }
        guard let g = dated.groups(v).first else { return false }
        let a = number(g[1]), b = number(g[3])
        return (1...31).contains(a) && (1...12).contains(b) || (1...12).contains(a) && (1...31).contains(b)
    }

    /// `no` for "27-64 J.", `doubt` for "27-64" and "27-64 J", nil for "12-345 AB", which is no range of ages.
    private static func range(_ v: String) -> NumberShape? {
        guard let g = ages.groups(v).first, number(g[2]) <= 120, number(g[1]) < number(g[2]) else { return nil }
        let word = (g[3] ?? "") + (g[4] ?? "")
        return small(word) || word.hasSuffix(".") ? .no : word.count < 2 ? .doubt : nil
    }

    /// `no` for "2 BC25 5" and "1 BahnCard 50 2", `doubt` for "2 BC 25 5", which can be a number in groups.
    private static func cards(_ v: String) -> NumberShape? {
        guard let g = card.groups(v).first else { return nil }
        let size = (g[3] ?? "").count
        return small(g[1] ?? "") || (g[2] ?? "").isEmpty && (1...2).contains(size) ? .no : size < 3 ? .doubt : nil
    }

    /// What `value` looks like. `booking`: the reading calls it a booking number, and six capitals and digits are the form of an airline's.
    static func of(_ value: String, booking: Bool = true) -> NumberShape {
        let v = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if Amounts.money(v) || day(v) { return .no }
        if booking && locator.hit(v) { return .yes }
        if let s = range(v) ?? cards(v) { return s }
        func digits(_ s: some StringProtocol) -> Int { s.count { $0.isASCII && $0.isNumber } }
        let all = digits(v)
        if all == 0 || part.hit(v) || glued.hit(v) || dated.hit(v) || spelled.hit(v) { return .doubt }
        let parts = v.split(whereSeparator: \.isWhitespace), letters = v.contains(where: \.isLetter)
        // "BahnCard 25" and "2. Klasse" are words with a small number, "BC25 2" is a card and its count.
        func word(_ p: Substring) -> Bool { p.count(where: \.isLetter) >= 2 && digits(p) == 0 && p.contains(where: \.isLowercase) }
        func lone(_ p: Substring) -> Bool { (1...2).contains(digits(p)) && !p.contains(where: \.isLetter) }
        if all < 5 && parts.contains(where: word) || all < 4 && letters && parts.contains(where: lone) { return .doubt }
        // "1st class": less than three digits among small letters.
        if all < 3, v.contains(where: \.isLowercase) { return .doubt }
        let signs = v.count { $0.isLetter || $0.isNumber }
        return signs >= 5 || signs == 4 && all == 4 ? .yes : .doubt
    }
}
