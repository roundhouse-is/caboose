import Foundation

/// The currency of a bill as its paper prints it. Pure. The same as BillCoin.kt of the Android app, and both are held to `offline` in bills.json.
nonisolated enum BillCoin {
    /// What the card offers when the paper names none.
    static let usual = ["EUR", "CHF", "GBP", "USD"]
    /// Signs that several countries write. A dollar that the paper names nowhere stays the plain one.
    private static let shared = ["kr": ["SEK", "NOK", "DKK"], "¥": ["JPY", "CNY"], "$": ["USD", "CAD", "AUD", "NZD", "SGD", "HKD"]]
    private static let dollars = ["US": "USD", "A": "AUD", "AU": "AUD", "NZ": "NZD", "C": "CAD", "CA": "CAD", "S": "SGD", "HK": "HKD"]
    private static let signs = ["€": "EUR", "euro": "EUR", "euros": "EUR", "£": "GBP", "₹": "INR", "rs": "INR", "zł": "PLN", "kč": "CZK", "ft": "HUF", "fr": "CHF", "sfr": "CHF", "kr": "kr", "¥": "¥", "$": "$"]
    private static let printed = Finder(#"(?<![\p{L}\d])(US|AU?|NZ|CA?|S|HK)\$|[€£₹¥$]|(?<![\p{L}\d])(?:(?i:EUR|euros?|CHF|USD|GBP)|AUD|NZD|CAD|SGD|HKD|INR|JPY|CNY|CZK|PLN|SEK|NOK|DKK|HUF|RON|BGN|ISK|ZAR|BRL|MXN|AED)(?![\p{L}])|"#
        + #"(?<![\p{L}])(?i:Rs)\.?(?=\s?\d)|(?<![\p{L}])(?i:kr)\.?(?=\s?\d)|(?<=\d|\d\s)(?i:kr|zł|Kč|Ft|S?Fr)(?![\p{L}])|(?<![\p{L}])S?Fr\.?(?=\s?\d[\d'\x{2019} ]*[.,](?:\d{2}(?![\d.])|[-\x{2013}]))"#)

    private static func once(_ l: [String]) -> [String] { l.reduce(into: []) { if !$0.contains($1) { $0.append($1) } } }
    private static func named(_ text: String) -> [String] {
        once(printed.groups(text).compactMap { g in
            if let d = g[1] { return dollars[d] }
            let s = (g[0] ?? "").trimmingCharacters(in: CharacterSet(charactersIn: "."))
            return signs[s.lowercased()] ?? s.uppercased()
        })
    }
    /// The currencies that `text`, a part of `page`, can mean: one when it is clear, none when it prints none.
    static func of(_ text: String, _ page: String? = nil) -> [String] {
        let here = named(text)
        guard here.contains(where: { shared[$0] != nil }) else { return here }
        let there = named(page ?? text)
        return once(here.flatMap { s -> [String] in
            guard let l = shared[s] else { return [s] }
            let known = l.filter(there.contains)
            return known.isEmpty ? s == "$" ? ["USD"] : l : known
        })
    }
    /// That of the sum of `cents` on `line`, else of its `label`, else of the whole `page`.
    static func at(_ cents: Int, _ line: String, _ label: String, _ page: String) -> [String] {
        if let own = Amounts.of(line).last(where: { BillCheck.cents($0.text) == cents })?.currency, own != "USD" { return [own] }
        return [of(line, page), of(label, page), of(page)].first { !$0.isEmpty } ?? []
    }
}
