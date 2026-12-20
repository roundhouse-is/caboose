import Foundation

/// Pure return deadline rules matching `shopping.json["returns"]`.
nonisolated enum ReturnDay {
    struct Spec: Equatable, Sendable {
        var days: Int
        var from: String
        var none: Bool

        static func from(_ entry: FolderEntry?) -> Spec? {
            guard let entry else { return nil }
            let label = entry.label.lowercased()
            if label == "none" { return Spec(days: 0, from: "", none: true) }
            guard let days = Int(entry.value.trimmingCharacters(in: .whitespaces)), days > 0 else { return nil }
            return Spec(days: days, from: label, none: false)
        }
    }

    struct Result: Equatable, Sendable {
        var lastDay: Day?
        var source: String
        var line: String
        var row: Bool
    }

    static let eu27: Set<String> = [
        "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI",
        "FR", "DE", "GR", "HU", "IE", "IT", "LV", "LT", "LU",
        "MT", "NL", "PL", "PT", "RO", "SK", "SI", "ES", "SE",
    ]

    static func of(
        shop: String,
        returns: Spec?,
        ordered: Day?,
        arrived: Day?,
        region: String,
        today: Day,
        keeping: Bool
    ) -> Result {
        let shopLabel = shop.isEmpty ? "the shop" : shop

        if let spec = returns {
            if spec.none {
                return Result(lastDay: nil, source: "", line: "\(shop.isEmpty ? "The mail" : shop) says it cannot be returned", row: false)
            }
            if spec.days > 0 {
                let source = shop.isEmpty ? "The order mail" : "\(shop)'s order mail"
                let base: Day? = spec.from == "order" ? ordered : arrived
                if let base {
                    let last = base.plus(days: spec.days)
                    let line = "Return until \(ActionRules.dayText(last))"
                    let show = !keeping && today >= last.plus(days: -3) && today <= last
                    return Result(lastDay: last, source: source, line: line, row: show)
                }
                let line = spec.from == "order"
                    ? "\(spec.days) days from the day you ordered"
                    : "\(spec.days) days from the day it arrives"
                return Result(lastDay: nil, source: source, line: line, row: false)
            }
        }

        guard eu27.contains(region.uppercased()) else {
            return Result(lastDay: nil, source: "", line: "", row: false)
        }

        let source = "The law, 14 days"
        guard let arrived else {
            return Result(lastDay: nil, source: source, line: "14 days from the day it arrives, the law", row: false)
        }
        let last = arrived.plus(days: 14)
        let show = !keeping && today >= last.plus(days: -3) && today <= last
        return Result(lastDay: last, source: source, line: "Return until \(ActionRules.dayText(last))", row: show)
    }
}
