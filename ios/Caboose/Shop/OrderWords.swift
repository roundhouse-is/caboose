import Foundation

/// App-written two-sentence summary at the top of an order page.
nonisolated enum OrderWords {
    struct Expected: Equatable, Sendable {
        var from: Day
        var to: Day
        var by: String
    }

    private static let shortWeekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let shortMonths = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]

    static func dayNoMonth(_ d: Day) -> String {
        "\(shortWeekdays[d.weekday - 1]) \(d.day)"
    }

    static func spanText(_ from: Day, _ to: Day) -> String {
        if from == to { return ActionRules.dayText(from) }
        if from.year == to.year && from.month == to.month {
            return "\(dayNoMonth(from)) and \(ActionRules.dayText(to))"
        }
        return "\(ActionRules.dayText(from)) and \(ActionRules.dayText(to))"
    }

    static func expectedText(_ expected: Expected, fallbackShop: String = "") -> String {
        let by = expected.by.isEmpty ? (fallbackShop.isEmpty ? "the shop" : fallbackShop) : expected.by
        if expected.from == expected.to {
            return "\(by) expects it \(ActionRules.dayText(expected.from))"
        }
        return "\(by) expects delivery between \(spanText(expected.from, expected.to))"
    }

    static func of(
        shop: String,
        carrier: String,
        step: String,
        stageAt: Date?,
        expected: Expected?,
        arrived: Day?,
        lastReturnDay: Day?,
        zone: TimeZone = .current
    ) -> String {
        let stageDay = stageAt.map { Day($0, zone) }
        let shopName = shop.isEmpty ? "the shop" : shop

        if step == "cancelled" {
            if let d = stageDay {
                return "Cancelled by \(shopName) on \(ActionRules.dayText(d))."
            }
            return "Cancelled by \(shopName)."
        }

        if step == "received" {
            let first = arrived.map { "Received on \(ActionRules.dayText($0))." } ?? "Received."
            if let ret = lastReturnDay {
                return "\(first) Return until \(ActionRules.dayText(ret))."
            }
            return first
        }

        if step == "delivered" {
            let by = carrier.isEmpty ? "" : ", \(carrier) says"
            let first = arrived.map { "Delivered on \(ActionRules.dayText($0))\(by)." } ?? "Delivered\(by)."
            if let ret = lastReturnDay {
                return "\(first) Return until \(ActionRules.dayText(ret))."
            }
            return first
        }

        let first: String
        switch step {
        case "packed":
            if !carrier.isEmpty {
                first = "Packed at \(shopName), not yet with \(carrier)."
            } else {
                first = "Packed at \(shopName)."
            }
        case "paid":
            first = "Paid at \(shopName)."
        case "carrier":
            let who = carrier.isEmpty ? "the carrier" : carrier
            if let d = stageDay {
                first = "With \(who) since \(ActionRules.dayText(d))."
            } else {
                first = "With \(who)."
            }
        case "out":
            let who = carrier.isEmpty ? shopName : carrier
            first = "Out for delivery with \(who)."
        case "failed":
            first = "Delivery failed."
        case "return_sent":
            first = "Return sent to \(shopName)."
        case "refunded":
            first = "Refunded by \(shopName)."
        default:
            first = "Ordered at \(shopName)."
        }

        let second: String
        if let expected {
            second = "\(expectedText(expected, fallbackShop: shopName))."
        } else {
            second = "No delivery day given yet."
        }

        return "\(first) \(second)"
    }
}
