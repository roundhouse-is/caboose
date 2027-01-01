import Foundation

/// One amount of money in a line of words. `text` is as 1234.56. `tail` is what it is when a gap in it parts two numbers: "2 250,00" is 2250.00,
/// or 250.00 after a quantity. Nil when it can only be read in one way.
nonisolated struct Priced {
    let value: Decimal, text: String, currency: String?, at: NSRange
    var tail: String?
    /// Thousands without cents, such as 1.234 EUR.
    var round = false
}

/// Amounts as papers print them. The same as Amounts.kt of the Android app, and both are held to `sums` in bills.json.
nonisolated enum Amounts {
    private static let sign = #"€|EUR|Euro|CHF|Fr\.|USD|AUD|NZD|CAD|INR|Rs\.?|₹|\$|GBP|£|PLN|zł|CZK|Kč|SEK|NOK|DKK|kr"#
    /// A space of any width, as a paper prints it or as reading a picture puts one in.
    private static let gap = #"[ \t\x{00A0}\x{2000}-\x{200A}\x{202F}]"#
    /// Thousands with one and the same mark between them, or with gaps.
    private static let grouped = #"\d{1,3}(?:(?:G\d{3})+|(?:G?['\x{2019}\x{2018}´`]G?\d{3})+|(?:G?\.G?\d{3})+|(?:G?,G?\d{3})+)"#
    private static let split = #"(?:G[.,]G?|[.,]G)\d{2}"#, marked = #"G?(?:€|EUR\b|Euro\b|CHF\b)"#
    /// A dot and a dash for no cents, as in Fr. 50.-, and not in "12.-14.", "12.- 14. Januar" or "3.-class".
    private static let dash = #"\.[-\x{2013}]{1,2}(?![\d\x{2013}-]|\s\d{1,2}\.(?:\s|$|\d{1,2}\.)|(?!(?:S))\p{L})"#
    private static let amount = Finder((#"(?i)(?<![\d.,'\x{2019}])((?:[€₹$£]|(?<!\p{L})(?:S))\s?)?("# + "\(grouped)(?:[.,]\\d{2}|\(split)(?=G?(?:S)|\\s*$))|\\d{1,9}[.,]\\d{2}|\\d{1,9}\(split)(?=G?(?:S))|\(grouped)(?=,-{1,2}|\(dash)|\(marked))|\\d{1,9}(?=,-{1,2}|\(dash)|\(marked))"
        + #")(?![\d'])(?![.,]\d)(?:,-{1,2}|"# + "\(dash))?" + #"(\s?(?:S))?"#).replacingOccurrences(of: "G", with: gap).replacingOccurrences(of: "(?:S)", with: "(?:\(sign))"))
    private static let day = Finder(#"^\d{1,2}\.\d{2}$"#), ends = Finder(#"^\.(\s|$)"#)

    private static func currency(_ s: String?) -> String? {
        switch (s ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased() { case "€", "eur", "euro": "EUR"; case "chf", "fr.": "CHF"; case "usd", "$": "USD"; case "gbp", "£": "GBP"; case "aud": "AUD"; case "nzd": "NZD"; case "cad": "CAD"; case "inr", "rs", "rs.", "₹": "INR"; case "pln", "zł": "PLN"; case "czk", "kč": "CZK"; case "sek": "SEK"; case "nok": "NOK"; case "dkk": "DKK"; default: nil }
    }
    /// True when `value` holds an amount with its currency, such as EUR 99.00: money, never a number of a matter.
    static func money(_ value: String) -> Bool { of(value).contains { $0.currency != nil } }
    static func of(_ line: String) -> [Priced] {
        amount.all(in: line).compactMap { at, m in
            let after = (line as NSString).substring(from: at.upperBound), raw = m[2] ?? ""
            if after.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("%") { return nil }
            // Without a currency "50.-" is money only where the line ends.
            let matched = (line as NSString).substring(with: at)
            if (matched.contains(".-") || matched.contains(".\u{2013}")), gaps.replacing(raw) { _ in "" }.suffix(3).allSatisfy(\.isNumber), m[1] == nil, m[3] == nil, !after.allSatisfy(\.isWhitespace) { return nil }
            // "10.12." in a sentence is a day.
            if day.hit(raw), ends.hit(after), (1...12).contains(Int(raw.suffix(2)) ?? 0), m[1] == nil, m[3] == nil { return nil }
            // With the sign right before it nothing else can stand between the two.
            let tail = m[1] != nil ? nil : gaps.places(raw).reversed().lazy.map { (raw as NSString).substring(from: $0.upperBound) }.first { alone.hit(gaps.replacing($0) { _ in "" }) }
            guard let v = number(raw) else { return nil }
            return Priced(value: v.0, text: v.1, currency: currency(m[1]) ?? currency(m[3]), at: at, tail: tail.flatMap(number)?.1, round: raw.count > 3 && !raw.allSatisfy(\.isNumber) && gaps.replacing(raw) { _ in "" }.suffix(3).allSatisfy(\.isNumber))
        }
    }
    /// Papers in these languages and currencies part the thousands with a gap, so "1 250,00" on them is one number.
    private static let written = Finder(#"(?i)(?<!\p{L})(?:facture|montant|[aàÀäÄ] payer|tva|ttc|faktura|fakt[uú]ra|f[oöÖ]rfall\w*|forfall\w*|lasku|er[aäÄ]p[aäÄ]iv[aäÄ]|zap[lł]aty|splatnosti|chf|sek|nok|pln|czk|zł|Kč)(?!\p{L})"#)
    static func gapped(_ page: String) -> Bool { written.hit(page) }

    private static let gaps = Finder(gap), alone = Finder(#"^[1-9]\d{0,8}(?:[.,]\d{2})?$"#)
    private static func number(_ s: String) -> (Decimal, String)? {
        let raw = gaps.replacing(s) { _ in "" }, cents = raw.count > 2 && ".,".contains(raw.suffix(3).first!), digits = raw.filter(\.isNumber), whole = cents ? digits.dropLast(2) : digits[...]
        let front = whole.drop { $0 == "0" }, text = (front.isEmpty ? "0" : String(front)) + "." + (cents ? String(digits.suffix(2)) : "00")
        return Decimal(string: text, locale: Locale(identifier: "en_US_POSIX")).map { ($0, text) }
    }
}
