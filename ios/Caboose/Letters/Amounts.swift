import Foundation

/// One amount of money in a line of words. `text` is as 1234.56.
nonisolated struct Priced { let value: Decimal, text: String, currency: String?, at: NSRange }

/// Amounts as papers print them, in German and English. What can be read in two ways is not read.
nonisolated enum Amounts {
    private static let sign = #"€|EUR|Euro|CHF|Fr\.|USD|\$|GBP|£"#
    private static let amount = Finder("(?i)(?<![\\d.,'])((?:\(sign))\\s?)?" + #"(\d{1,3}(?:[.,' \x{00A0}\x{202F}\x{2019}]\d{3})+[.,]\d{2}|\d{1,9}[.,]\d{2}|\d{1,9}(?=,-{1,2}|\s?(?:€|EUR\b|Euro\b|CHF\b)))(?![\d'])(?![.,]\d)(?:,-{1,2})?"# + "(\\s?(?:\(sign)))?")
    private static let day = Finder(#"^\d{1,2}\.\d{2}$"#), ends = Finder(#"^\.(\s|$)"#)

    private static func currency(_ s: String?) -> String? {
        switch (s ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased() { case "€", "eur", "euro": "EUR"; case "chf", "fr.": "CHF"; case "usd", "$": "USD"; case "gbp", "£": "GBP"; default: nil }
    }
    /// True when `value` holds an amount with its currency, such as EUR 99.00: money, never a number of a matter.
    static func money(_ value: String) -> Bool { of(value).contains { $0.currency != nil } }
    static func of(_ line: String) -> [Priced] {
        amount.all(in: line).compactMap { at, m in
            let after = (line as NSString).substring(from: at.upperBound), raw = m[2] ?? ""
            if after.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("%") { return nil }
            // "10.12." in a sentence is a day.
            if day.hit(raw), ends.hit(after), (1...12).contains(Int(raw.suffix(2)) ?? 0), m[1] == nil, m[3] == nil { return nil }
            let cents = raw.count > 2 && ".,".contains(raw.suffix(3).first!), digits = raw.filter(\.isNumber), whole = cents ? digits.dropLast(2) : digits[...]
            let front = whole.drop { $0 == "0" }, text = (front.isEmpty ? "0" : String(front)) + "." + (cents ? String(digits.suffix(2)) : "00")
            guard let v = Decimal(string: text, locale: Locale(identifier: "en_US_POSIX")) else { return nil }
            return Priced(value: v, text: text, currency: currency(m[1]) ?? currency(m[3]), at: at)
        }
    }
}
