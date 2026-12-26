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
        let by = expected.by.isEmpty ? (fallbackShop.isEmpty ? seller : fallbackShop) : expected.by
        if expected.from == expected.to {
            return "\(by) expects it \(ActionRules.dayText(expected.from))"
        }
        return "\(by) expects delivery between \(spanText(expected.from, expected.to))"
    }

    /// Who sells, when no mail named the shop.
    static let seller = "the seller"

    /// A sentence that starts with a name starts with a capital: "The seller expects it Fri 18 Dec."
    static func capital(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }

    /// What the details say while no mail named a carrier or a day. Empty, and then no line at all, when `here`. Shared cases: `missing`.
    static func noCarrier(_ seller: String, here: Bool) -> String { here ? "" : "\(capital(seller)) has not named a carrier yet" }
    static func noDay(here: Bool) -> String { here ? "" : "No delivery day given yet" }

    /// `shop` is the shop a mail named, or empty when none did: then the words say "the seller". `here`: its parcel waits to be picked up, so
    /// nobody waits for the shop or the carrier. Shared cases: `words`.
    static func of(
        shop: String,
        carrier: String,
        step: String,
        stageAt: Date?,
        expected: Expected?,
        arrived: Day?,
        lastReturnDay: Day?,
        here: Bool = false,
        zone: TimeZone = .current
    ) -> String {
        let stageDay = stageAt.map { Day($0, zone) }
        let shopName = shop.isEmpty ? seller : shop
        let known = !shop.isEmpty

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
        var waits = false
        switch step {
        case "packed":
            let at = known ? " at \(shopName)" : ""
            first = carrier.isEmpty ? "Packed\(at)." : "Packed\(at), not yet with \(carrier)."
        case "paid":
            first = stageDay.map { "Paid on \(ActionRules.dayText($0))." } ?? "Paid."
            waits = true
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
            first = stageDay.map { "Ordered on \(ActionRules.dayText($0))." } ?? "Ordered."
            waits = true
        }

        if here { return capital(first) }
        let second: String
        if let expected {
            second = capital("\(expectedText(expected, fallbackShop: shop)).")
        } else if waits {
            second = "Waiting for \(shopName) to send it."
        } else {
            second = "No delivery day given yet."
        }

        return capital("\(first) \(second)")
    }
}
