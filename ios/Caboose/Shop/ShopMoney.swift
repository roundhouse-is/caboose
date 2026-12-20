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
