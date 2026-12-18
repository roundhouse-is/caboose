import Foundation

/// Reads product prices from JSON-LD or microdata in HTML without using a model. Matches `shopping.json["offers"]`.
nonisolated enum PriceRead {
    struct Offer: Equatable, Sendable {
        var cents: Int
        var currency: String
        var deliveryCents: Int
        var listCents: Int
        var title: String
    }

    private static let ldJsonRx = Finder(#"(?is)<script\b[^>]*\btype\s*=\s*["']?application/ld\+json["']?[^>]*>(.*?)</script\s*>"#)
    private static let titleRx = Finder(#"(?is)<title\b[^>]*>(.*?)</title\s*>"#)
    private static let microPriceRx = Finder(#"(?is)<[a-z0-9]+\b[^>]*\bitemprop\s*=\s*["']price["'][^>]*\bcontent\s*=\s*["']([^"']+)["']"#)
    private static let microPriceTextRx = Finder(#"(?is)<[a-z0-9]+\b[^>]*\bitemprop\s*=\s*["']price["'][^>]*>([^<]+)</"#)
    private static let microCurrencyRx = Finder(#"(?is)<[a-z0-9]+\b[^>]*\bitemprop\s*=\s*["']priceCurrency["'][^>]*\bcontent\s*=\s*["']([^"']+)["']"#)
    private static let microCurrencyTextRx = Finder(#"(?is)<[a-z0-9]+\b[^>]*\bitemprop\s*=\s*["']priceCurrency["'][^>]*>([^<]+)</"#)
    private static let microNameRx = Finder(#"(?is)<[a-z0-9]+\b[^>]*\bitemprop\s*=\s*["']name["'][^>]*>([^<]+)</"#)
    private static let microScopeRx = Finder(#"(?is)schema\.org/(?:Product|Offer)"#)

    static func of(html: String, pageUrl: String) -> Offer? {
        let fallbackTitle = Web.decode(titleRx.groups(html).first?[1] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)

        var products: [[String: Any]] = []
        for match in ldJsonRx.groups(html) {
            guard let raw = match[1], let data = raw.data(using: .utf8),
                  let obj = try? JSONSerialization.jsonObject(with: data) else { continue }
            collectProducts(from: obj, into: &products)
        }

        if !products.isEmpty {
            let chosen: [String: Any]?
            if products.count == 1 {
                chosen = products[0]
            } else {
                let target = normalizeUrl(pageUrl)
                chosen = products.first { p in
                    let u = (p["url"] as? String).map(normalizeUrl) ?? ""
                    let id = (p["@id"] as? String).map(normalizeUrl) ?? ""
                    return (!u.isEmpty && u == target) || (!id.isEmpty && id == target)
                }
            }
            if let product = chosen, let offer = readProduct(product, fallbackTitle: fallbackTitle) {
                return offer
            }
            return nil
        }

        return readMicrodata(html: html, fallbackTitle: fallbackTitle)
    }

    private static func collectProducts(from node: Any, into out: inout [[String: Any]]) {
        if let dict = node as? [String: Any] {
            if isType(dict["@type"], name: "Product") {
                out.append(dict)
                return
            }
            if let graph = dict["@graph"] {
                collectProducts(from: graph, into: &out)
            }
        } else if let array = node as? [Any] {
            for item in array {
                collectProducts(from: item, into: &out)
            }
        }
    }

    private static func isType(_ raw: Any?, name: String) -> Bool {
        if let s = raw as? String {
            return s.caseInsensitiveCompare(name) == .orderedSame || s.lowercased().hasSuffix("/\(name.lowercased())")
        }
        if let arr = raw as? [Any] {
            return arr.contains { isType($0, name: name) }
        }
        return false
    }

    private static func readProduct(_ product: [String: Any], fallbackTitle: String) -> Offer? {
        let name = (product["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let title = name.isEmpty ? fallbackTitle : name
        guard let rawOffers = product["offers"] else { return nil }

        let offerDicts: [[String: Any]]
        if let d = rawOffers as? [String: Any] {
            offerDicts = [d]
        } else if let a = rawOffers as? [[String: Any]] {
            offerDicts = a
        } else {
            return nil
        }

        for offer in offerDicts {
            let isAgg = isType(offer["@type"], name: "AggregateOffer")
            let priceRaw = isAgg ? (offer["lowPrice"] ?? offer["price"]) : (offer["price"] ?? offer["lowPrice"])
            guard let cents = parseCents(priceRaw), cents >= 0 else { continue }
            let currency = ((offer["priceCurrency"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            let deliveryCents = parseDelivery(offer["shippingDetails"])
            let listCents = parseListPrice(offer["priceSpecification"])
            return Offer(cents: cents, currency: currency, deliveryCents: deliveryCents, listCents: listCents, title: title)
        }
        return nil
    }

    private static func parseDelivery(_ raw: Any?) -> Int {
        let details: [[String: Any]]
        if let d = raw as? [String: Any] {
            details = [d]
        } else if let a = raw as? [[String: Any]] {
            details = a
        } else {
            return -1
        }
        for d in details {
            if let rate = d["shippingRate"] as? [String: Any],
               let cents = parseCents(rate["value"]), cents >= 0 {
                return cents
            }
        }
        return -1
    }

    private static func parseListPrice(_ raw: Any?) -> Int {
        let specs: [[String: Any]]
        if let d = raw as? [String: Any] {
            specs = [d]
        } else if let a = raw as? [[String: Any]] {
            specs = a
        } else {
            return -1
        }
        for s in specs {
            guard let pt = (s["priceType"] as? String)?.lowercased() else { continue }
            if pt == "listprice" || pt.hasSuffix("/listprice") || pt == "strikethroughprice" || pt.hasSuffix("/strikethroughprice") {
                if let cents = parseCents(s["price"]), cents >= 0 {
                    return cents
                }
            }
        }
        return -1
    }

    private static func parseCents(_ raw: Any?) -> Int? {
        if let num = raw as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() { return nil }
            return Int((num.doubleValue * 100.0).rounded())
        }
        if let str = raw as? String {
            return ShopMoney.parseCents(str)
        }
        return nil
    }

    private static func readMicrodata(html: String, fallbackTitle: String) -> Offer? {
        guard microScopeRx.groups(html).first != nil else { return nil }
        let priceRaw = microPriceRx.groups(html).first?[1] ?? microPriceTextRx.groups(html).first?[1]
        guard let priceRaw, let cents = ShopMoney.parseCents(Web.decode(priceRaw)), cents >= 0 else { return nil }
        let curRaw = microCurrencyRx.groups(html).first?[1] ?? microCurrencyTextRx.groups(html).first?[1] ?? ""
        let currency = Web.decode(curRaw).trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let nameRaw = microNameRx.groups(html).first?[1] ?? ""
        let name = Web.decode(nameRaw).trimmingCharacters(in: .whitespacesAndNewlines)
        return Offer(cents: cents, currency: currency, deliveryCents: -1, listCents: -1, title: name.isEmpty ? fallbackTitle : name)
    }

    private static func normalizeUrl(_ raw: String) -> String {
        guard var comps = URLComponents(string: raw.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            return raw.lowercased()
        }
        comps.fragment = nil
        comps.scheme = comps.scheme?.lowercased()
        comps.host = comps.host?.lowercased()
        var out = comps.string ?? raw.lowercased()
        while out.count > 1 && out.hasSuffix("/") {
            out.removeLast()
        }
        return out
    }
}
