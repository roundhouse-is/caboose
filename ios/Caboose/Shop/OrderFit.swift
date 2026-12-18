import Foundation

/// Matches a carrier mail to a kept order strictly by sender domain and exact parcel number.
nonisolated enum OrderFit {
    struct Order: Equatable, Sendable {
        var id: String
        var parcel: String
        var carrierDomains: [String]
    }

    private static let knownCarrierHosts: [String] = Tracking.carriers.flatMap(\.hosts)

    static func carrier(sender: String, text: String, orders: [Order]) -> String {
        let domain = Providers.domain(sender).lowercased()
        guard !domain.isEmpty else { return "" }
        let isKnownHost = knownCarrierHosts.contains { TrackLink.hostMatches(domain, domain: $0) }
        for order in orders {
            guard !order.parcel.isBlank else { continue }
            let matchesOrderDomain = order.carrierDomains.contains { TrackLink.hostMatches(domain, domain: $0) }
            guard isKnownHost || matchesOrderDomain else { continue }
            if FolderCheck.has(text, order.parcel) {
                return order.id
            }
        }
        return ""
    }
}
