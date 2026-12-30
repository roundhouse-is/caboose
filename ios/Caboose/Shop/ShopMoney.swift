import Foundation

/// Money formatting matching the shared shopping rules (`90\u{00A0}€`, `84.90\u{00A0}€`).
nonisolated enum ShopMoney {
    static let nbsp = "\u{00A0}"

    static func euro(_ cents: Int) -> String {
        if cents % 100 == 0 {
            return "\(cents / 100)\(nbsp)€"
        }
        let whole = cents / 100
        let frac = abs(cents % 100)
        return String(format: "%d.%02d%@€", whole, frac, nbsp)
    }

    static func display(_ amount: String) -> String {
        let trimmed = amount.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        if let cents = parseCents(trimmed) {
            let upper = trimmed.uppercased()
            if upper.contains("EUR") || upper.contains("€") {
                return euro(cents)
            }
        }
        return trimmed.split(whereSeparator: \.isWhitespace).joined(separator: nbsp)
    }

    /// An amount as a mail states it, in the phone's own way of writing money: `1.350,00 €` reads `1.350 €` in Germany and `€1,350` in the US.
    /// The currency is the ISO code in the text, else the sign, else euro. Text that holds no amount comes back trimmed.
    static func local(_ amount: String, locale: Locale = .current) -> String {
        let trimmed = amount.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let cents = parseCents(trimmed) else { return trimmed }
        let f = NumberFormatter()
        f.numberStyle = .currency
        f.locale = locale
        f.currencyCode = currency(trimmed)
        let whole = cents % 100 == 0
        f.minimumFractionDigits = whole ? 0 : 2
        f.maximumFractionDigits = whole ? 0 : 2
        return f.string(from: NSDecimalNumber(decimal: Decimal(cents) / 100)) ?? trimmed
    }

    static let codes = Set(Locale.commonISOCurrencyCodes)
    /// The ISO code of the currency of `text`: a code it names, else the code of its sign, else EUR.
    static func currency(_ text: String) -> String {
        for m in text.matches(of: /\b[A-Z]{3}\b/) where codes.contains(String(m.output)) { return String(m.output) }
        if text.contains("₹") || text.uppercased().range(of: #"\bRS\.?\s*\d"#, options: .regularExpression) != nil { return "INR" }
        if text.contains("$") { return "USD" }
        if text.contains("£") { return "GBP" }
        if text.contains("€") { return "EUR" }
        return "EUR"
    }

    struct Sum: Equatable, Sendable { var cents: Int, currency: String }
    private static let dollars: Set = ["AUD", "CAD", "HKD", "MXN", "NZD", "SGD", "TWD"], crowns: Set = ["DKK", "ISK", "NOK", "SEK"]
    private static let threes = Finder(#"(?<!\p{L})[A-Z]{3}(?!\p{L})"#)
    /// A sum as a person says it, with the currency they name, else that of their `home`.
    static func sum(_ text: String, home: String) -> Sum? {
        guard let cents = parseCents(text) else { return nil }
        let here = home.isEmpty ? "EUR" : home
        func says(_ words: String) -> Bool { Finder("(?i)(?<!\\p{L})(?:\(words))(?!\\p{L})").hit(text) }
        if let code = threes.groups(text).compactMap({ $0[0] }).first(where: codes.contains) { return Sum(cents: cents, currency: code) }
        let named = if text.contains("\u{20AC}") || says("euros?|eur") { "EUR" }
            else if text.contains("\u{00A3}") || says("pounds?") { "GBP" }
            else if text.contains("$") || says("dollars?") { dollars.contains(here) ? here : "USD" }
            else if text.contains("\u{00A5}") || says("yen") { here == "CNY" ? here : "JPY" }
            else if says("zł") { "PLN" }
            else if says("kr") { crowns.contains(here) ? here : "SEK" }
            else { here }
        return Sum(cents: cents, currency: named)
    }

    /// Parses decimal currency strings such as `"104.90"`, `"84,90"`, `"90"`, `"554.90 EUR"` into integer cents.
    static func parseCents(_ raw: String) -> Int? {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else { return nil }
        let digitsAndSep = cleaned.filter { $0.isNumber || $0 == "." || $0 == "," || $0 == "-" }
        guard !digitsAndSep.isEmpty else { return nil }
        var s = digitsAndSep
        if let lastComma = s.lastIndex(of: ","), let lastDot = s.lastIndex(of: ".") {
            if lastComma > lastDot {
                s = s.replacingOccurrences(of: ".", with: "").replacingOccurrences(of: ",", with: ".")
            } else {
                s = s.replacingOccurrences(of: ",", with: "")
            }
        } else if let lastComma = s.lastIndex(of: ",") {
            let tail = s[s.index(after: lastComma)...]
            if tail.count <= 2 {
                s = s.replacingOccurrences(of: ",", with: ".")
            } else {
                s = s.replacingOccurrences(of: ",", with: "")
            }
        } else if let lastDot = s.lastIndex(of: ".") {
            // A dot before exactly three digits, or one of several dots, groups thousands: 1.350 is 1350.
            let tail = s[s.index(after: lastDot)...]
            if tail.count == 3 || s.filter({ $0 == "." }).count > 1 {
                s = s.replacingOccurrences(of: ".", with: "")
            }
        }
        guard let d = Decimal(string: s, locale: Locale(identifier: "en_US_POSIX")) else { return nil }
        let scaled = d * 100
        return NSDecimalNumber(decimal: scaled).rounding(accordingToBehavior: NSDecimalNumberHandler(
            roundingMode: .plain, scale: 0, raiseOnExactness: false, raiseOnOverflow: false, raiseOnUnderflow: false, raiseOnDivideByZero: false
        )).intValue
    }
}

/// A shop or site as a person says it: no "www.", no top-level domain, first letter capitalised. Never an address.
nonisolated enum ShopName {
    /// The name part of an order folder whose shop is not known: a row shows no shop then, never an address or a payment service.
    static let unknown = "Order"
    /// The shop in the app's own name of an order folder, "<shop>: <item>", or empty when that name holds none. Never give it the person's
    /// name for the folder. Shared cases: `orderName`.
    static func inName(_ name: String) -> String {
        guard let colon = name.firstIndex(of: ":") else { return "" }
        let shop = String(name[..<colon]).trimmingCharacters(in: .whitespaces)
        return shop == unknown || shop.contains("@") ? "" : shop
    }
    static func of(_ host: String) -> String {
        var parts = host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().split(separator: ".").map(String.init)
        if parts.first == "www", parts.count > 1 { parts.removeFirst() }
        if parts.count > 1 { parts.removeLast() }
        guard let name = parts.last, let first = name.first else { return host }
        return first.uppercased() + name.dropFirst()
    }
    /// The site of a mail sender address, by name.
    static func ofSender(_ sender: String) -> String { of(sender.split(separator: "@").last.map(String.init) ?? sender) }
}
