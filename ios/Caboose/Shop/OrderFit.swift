import Foundation

/// Matches a carrier mail to a kept order strictly by sender domain and exact parcel number.
nonisolated enum OrderFit {
    struct Order: Equatable, Sendable {
        var id: String
        var parcel: String
        var carrierDomains: [String]
    }

    private static let knownCarrierHosts: [String] = Tracking.carriers.flatMap(\.hosts)

    /// True only for a mail from a carrier (a Tracking host or an order's carrier domain) that passed the sender check and holds an order's parcel number.
    static func carrierChecked(sender: String, text: String, failed: Bool, orders: [Order]) -> Bool {
        guard !failed else { return false }
        let domain = Providers.domain(sender).lowercased()
        guard !domain.isEmpty else { return false }
        let known = knownCarrierHosts.contains { TrackLink.hostMatches(domain, domain: $0) }
        for order in orders where !order.parcel.isBlank {
            let carrierDomain = order.carrierDomains.contains { TrackLink.hostMatches(domain, domain: $0) }
            guard known || carrierDomain else { continue }
            if FolderCheck.has(text, order.parcel) { return true }
        }
        return false
    }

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
