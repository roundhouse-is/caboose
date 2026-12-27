import Foundation

/// Whether a value that a reading calls an order or booking number looks like one. Only its form counts, never a word of some company: a
/// ticket prints ages, cards with their count, days and prices beside the number, and a reading can take one of them for it.
nonisolated enum NumberShape: String, Sendable {
    /// `doubt`: it may be one, so it keeps the word of the mail and waits behind More. `no`: an amount, a day, an age range or a card with its count.
    case yes, doubt, no

    // The dash of a range can be a hyphen or an en dash.
    private static let ages = Finder(#"^\d{1,2}\s*[-\x{2013}]\s*\d{1,3}(\s+\p{L}+|\p{L}{4,})\.?$"#)
    private static let card = Finder(#"^\d{1,2}\s*x?\s+\p{L}{2,}\.?\s?\d{0,3}\s+\d{1,2}$"#)
    private static let dotted = Finder(#"^(?:(\d{1,2})([./-])\s?(\d{1,2})\2\s?\d{4}|(\d{1,2})\.\s?(\d{1,2})\.\s?\d{2})$"#)
    private static let iso = Finder(#"^(19|20)\d{2}-\d{2}-\d{2}(T.*)?$"#)
    private static let spelled = Finder(#"^\d{1,2}\.?\s+\p{L}{3,}\.?\s+(19|20)\d{2}$"#)
    private static let part = Finder(#"^(?:\d{1,3}\s*[-\x{2013}/]\s*\d{1,3}|\d{1,2}[./](19|20)\d{2}|(19|20)\d{2}|\d{1,4}[.,]\d{2})$"#)
    private static let locator = Finder("^[A-Z]{6}$")
    private static let glued = Finder(#"^\p{L}{3,}\d{1,2}$"#)

    private static func day(_ v: String) -> Bool {
        if iso.hit(v) || spelled.hit(v) { return true }
        guard let g = dotted.groups(v).first else { return false }
        let a = Int((g[1] ?? g[4]) ?? "") ?? 0, b = Int((g[3] ?? g[5]) ?? "") ?? 0
        return (1...31).contains(a) && (1...12).contains(b) || (1...12).contains(a) && (1...31).contains(b)
    }

    /// What `value` looks like. `booking`: the reading calls it a booking number, and six capitals are the form of an airline's.
    static func of(_ value: String, booking: Bool = true) -> NumberShape {
        let v = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if Amounts.money(v) || ages.hit(v) || card.hit(v) || day(v) { return .no }
        func digits(_ s: some StringProtocol) -> Int { s.count { $0.isASCII && $0.isNumber } }
        let all = digits(v)
        if all == 0 { return booking && locator.hit(v) ? .yes : .doubt }
        if part.hit(v) || glued.hit(v) || dotted.hit(v) { return .doubt }
        let parts = v.split(whereSeparator: \.isWhitespace), letters = v.contains(where: \.isLetter)
        // "BahnCard 25" and "2. Klasse" are words with a small number, "BC25 2" is a card and its count.
        func word(_ p: Substring) -> Bool { p.count(where: \.isLetter) >= 2 && digits(p) == 0 && p.contains(where: \.isLowercase) }
        func lone(_ p: Substring) -> Bool { (1...2).contains(digits(p)) && !p.contains(where: \.isLetter) }
        if all < 5, parts.contains(where: word) || letters && parts.contains(where: lone) { return .doubt }
        // "1st class": less than three digits among small letters.
        if all < 3, v.contains(where: \.isLowercase) { return .doubt }
        let signs = v.count { $0.isLetter || $0.isNumber }
        return signs >= 5 || signs == 4 && all == 4 ? .yes : .doubt
    }
}
