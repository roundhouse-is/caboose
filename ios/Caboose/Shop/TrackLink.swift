import Foundation

/// Picks the Track the parcel link strictly from the mail's own sender domains or the #26 carrier table.
nonisolated enum TrackLink {
    struct Result: Equatable, Sendable {
        var url: String
        var source: String
    }

    static func compact(_ s: String) -> String {
        s.filter { !$0.isWhitespace }.lowercased()
    }

    static func hostMatches(_ host: String, domain: String) -> Bool {
        let h = host.lowercased()
        let d = domain.lowercased()
        guard !h.isEmpty, !d.isEmpty else { return false }
        return h == d || h.hasSuffix("." + d)
    }

    static func of(links: [String], senderDomains: [String], carrier: String, parcel: String, order: String) -> Result {
        let cParcel = compact(parcel)
        let cOrder = compact(order)

        for raw in links {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let comp = URLComponents(string: trimmed),
                  let scheme = comp.scheme?.lowercased(),
                  scheme == "http" || scheme == "https",
                  let host = comp.host?.lowercased() else { continue }
            guard senderDomains.contains(where: { hostMatches(host, domain: $0) }) else { continue }
            let hay = compact(trimmed)
            let hasParcel = !cParcel.isEmpty && hay.contains(cParcel)
            let hasOrder = !cOrder.isEmpty && hay.contains(cOrder)
            if hasParcel || hasOrder {
                return Result(url: trimmed, source: "mail")
            }
        }

        let cCarrier = carrier.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if !cCarrier.isEmpty, !cParcel.isEmpty {
            if let entry = Tracking.carriers.first(where: { c in
                c.name.lowercased() == cCarrier || c.aliases.contains { $0.lowercased() == cCarrier }
            }) {
                let rawNumber = parcel.filter { !$0.isWhitespace }
                return Result(url: entry.url(rawNumber), source: "table")
            }
        }

        return Result(url: "", source: "")
    }
}
