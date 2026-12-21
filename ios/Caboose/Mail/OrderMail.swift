import Foundation

/// One carrier tracking link built from the number in a mail.
nonisolated struct TrackingLink: Equatable { let carrier: String, number: String, url: String }

/// The public tracking URL patterns of the carriers that shop and shipping mails name. One table, so a link is built the same way for
/// every mail and every caller. No network request is made here.
nonisolated enum Tracking {
    struct Carrier: @unchecked Sendable { let name: String, aliases: [String], hosts: [String], number: Finder, url: @Sendable (String) -> String }

    static let carriers: [Carrier] = [
        Carrier(name: "DPD", aliases: ["dpd"], hosts: ["dpd.de", "dpd.com", "tracking.dpd.de"], number: Finder(#"\b\d{10,15}\b"#)) { "https://tracking.dpd.de/status/en_US/parcel/\($0)" },
        Carrier(name: "DHL", aliases: ["dhl"], hosts: ["dhl.com", "dhl.de"], number: Finder(#"\b(?:\d{10,14}|JJD[0-9A-Z]{10,20})\b"#)) { "https://www.dhl.com/global-en/home/tracking.html?tracking-id=\($0)" },
        Carrier(name: "Hermes", aliases: ["hermes", "evri"], hosts: ["myhermes.de", "hermesworld.com", "evri.com"], number: Finder(#"\b\d{10,16}\b"#)) { "https://www.myhermes.de/empfangen/sendungsverfolgung/sendungsinformation/#\($0)" },
        Carrier(name: "GLS", aliases: ["gls"], hosts: ["gls-group.eu", "gls-group.com"], number: Finder(#"\b\d{8,11}\b"#)) { "https://gls-group.eu/EU/en/parcel-tracking?match=\($0)" },
        Carrier(name: "UPS", aliases: ["ups"], hosts: ["ups.com"], number: Finder(#"\b1Z[0-9A-Z]{16}\b"#)) { "https://www.ups.com/track?tracknum=\($0)" },
        Carrier(name: "Deutsche Post", aliases: ["deutsche post", "deutschepost", "einschreiben"], hosts: ["deutschepost.de"], number: Finder(#"\b(?:R[A-Z0-9]{6,20}DE|\d{12,14})\b"#)) { "https://www.deutschepost.de/sendung/simpleQuery.html?locale=de_DE&form.barcode=\($0)" },
        Carrier(name: "FedEx", aliases: ["fedex"], hosts: ["fedex.com"], number: Finder(#"\b(?:\d{12}|\d{15}|\d{20})\b"#)) { "https://www.fedex.com/fedextrack/?trknbr=\($0)" },
    ]

    /// The carrier of a parcel number typed by hand, from the formats above: spaces count for nothing, the whole number has to fit one carrier's
    /// format, and only one carrier may fit. Else empty, and the person picks. Shared cases: `carrierGuess`.
    static func guess(_ number: String) -> String {
        let n = number.filter { !$0.isWhitespace }.uppercased()
        guard !n.isEmpty else { return "" }
        let fits = carriers.filter { c in c.number.groups(n).contains { $0[0] == n } }
        return fits.count == 1 ? fits[0].name : ""
    }

    /// The carrier whose own site `host` is, or under which it lies.
    static func carrier(host: String) -> Carrier? {
        let h = host.lowercased()
        return carriers.first { c in c.hosts.contains { h == $0 || h.hasSuffix("." + $0) } }
    }

    private static let trackingWord = Finder(#"(?i)\b(tracking|track|sendung|sendungsnummer|sendungsverfolgung|parcel|package|paket|shipment|barcode|einschreiben)\b"#)
    private static let urlInText = Finder(#"https?://[^\s<>"']+"#)

    /// Carrier links found in the words of `text` and in the `links` of the mail, each carrier and number once.
    static func links(_ text: String, _ links: [String] = []) -> [TrackingLink] {
        var keys: [String] = [], out: [String: TrackingLink] = [:]
        func add(_ c: Carrier, _ number: String) {
            guard !number.isEmpty else { return }
            let k = c.name + "\n" + number
            if out[k] == nil { keys.append(k); out[k] = TrackingLink(carrier: c.name, number: number, url: c.url(number)) }
        }
        let lines = text.components(separatedBy: "\n")
        for i in lines.indices {
            let line = lines[i]
            let around = [i > 0 ? lines[i - 1] : "", line, i + 1 < lines.count ? lines[i + 1] : ""].joined(separator: " ")
            for c in carriers {
                let named = c.aliases.contains { word($0, around) } || c.hosts.contains { around.lowercased().contains($0) }
                guard named else { continue }
                let likely = trackingWord.hit(line) || c.aliases.contains { word($0, line) } || c.hosts.contains { line.lowercased().contains($0) }
                guard likely else { continue }
                for m in c.number.groups(line) { if let s = m[0] { add(c, s) } }
            }
        }
        var all: [String] = []
        for raw in links + urlInText.groups(text).compactMap({ $0[0] }) where !all.contains(raw) { all.append(raw) }
        for raw in all {
            let url = raw.trimmingCharacters(in: CharacterSet(charactersIn: ".,;)]"))
            guard let host = URLComponents(string: url)?.host?.lowercased() else { continue }
            guard let c = carriers.first(where: { x in x.hosts.contains { host == $0 || host.hasSuffix("." + $0) } }) else { continue }
            let decoded = url.removingPercentEncoding ?? url
            if let m = c.number.groups(decoded).first, let s = m[0] { add(c, s) }
        }
        return keys.compactMap { out[$0] }
    }

    private static func word(_ w: String, _ text: String) -> Bool {
        Finder("(?i)(?<![\\p{L}\\p{N}])" + NSRegularExpression.escapedPattern(for: w) + "(?![\\p{L}\\p{N}])").hit(text)
    }
}

/// What an order or shipping mail states, in the app's own labels. No status is guessed from an address or from tracking.
nonisolated struct OrderFacts: Equatable {
    var status = "", address = "", delivered = false
    var lines: [String] {
        var out: [String] = []
        if !status.isEmpty { out.append("Status: \(status)") }
        if !address.isEmpty { out.append((delivered ? "Delivered to: " : "Ships to: ") + address) }
        return out
    }
}

nonisolated enum MailOrder {
    private static let statusLine = Finder(#"(?i)^\s*(?:order|shipping|delivery|shipment|parcel|tracking|package|bestell|sendungs|liefer|versand)?\s*(?:status|state)\s*[:：\-]\s*(.+?)\s*$"#)
    private static let addressLine = Finder(#"(?i)^\s*(?:(?:delivery|shipping|ship|ships|deliver|delivered|liefer|versand|zustell)(?:ing|ed|s)?\s*(?:address|adresse|anschrift|to)|lieferadresse|versandadresse|lieferanschrift|versandanschrift)\s*[:：]\s*(.*?)\s*$"#)
    private static let fieldLine = Finder(#"(?i)^\s*[\p{L} ]{2,32}\s*[:：]\s*\S"#)
    private static let deliveredStatus = Finder(#"(?i)\b(delivered|zugestellt|ausgeliefert)\b"#)
    private static let notDelivered = Finder(#"(?i)\b(?:not|nicht|noch\s+nicht|never|un)\s*(?:yet\s+)?(?:delivered|zugestellt|ausgeliefert)\b"#)
    private static let deliveredSentence = Finder(#"(?i)\b(?:was|were|has\s+been|have\s+been|is|are)\s+delivered\b|\b(?:wurde|ist)\s+(?:erfolgreich\s+)?zugestellt\b"#)

    private static func saysDelivered(_ s: String) -> Bool { deliveredStatus.hit(s) && !notDelivered.hit(s) }

    static func of(_ text: String) -> OrderFacts {
        let lines = text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n").components(separatedBy: "\n")
        var status = "", address = "", labelDelivered = false, delivered = false, addressRaw = ""
        for i in lines.indices {
            let line = lines[i]
            if status.isEmpty, let m = statusLine.groups(line).first, let s = m[1] { status = String(s.trimmingCharacters(in: .whitespaces).prefix(160)) }
            if address.isEmpty, let m = addressLine.groups(line).first, let raw = m[1] {
                addressRaw = line
                labelDelivered = line.trimmingCharacters(in: .whitespaces).lowercased().hasPrefix("delivered")
                let first = raw.trimmingCharacters(in: .whitespaces)
                if !first.isEmpty { address = first }
                else {
                    var more: [String] = [], j = i + 1
                    while j < lines.count, more.count < 5 {
                        let next = lines[j].trimmingCharacters(in: .whitespaces)
                        if next.isEmpty || fieldLine.hit(next) { break }
                        more.append(next); j += 1
                    }
                    address = more.joined(separator: ", ")
                }
            }
            if !delivered, deliveredSentence.hit(line), !notDelivered.hit(line) { delivered = true }
        }
        if !status.isEmpty, saysDelivered(status) { delivered = true }
        if labelDelivered, !notDelivered.hit(addressRaw) { delivered = true }
        return OrderFacts(status: String(status.prefix(120)), address: String(address.prefix(300)), delivered: delivered)
    }

    /// The lines the mail reader gives the model for an order or shipping mail, empty for any other mail.
    static func block(_ text: String) -> String {
        let l = of(text).lines
        return l.isEmpty ? "" : "order facts:\n" + l.joined(separator: "\n")
    }
}
