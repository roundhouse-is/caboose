import Foundation

/// Decides when an order is late and the line under its step.
nonisolated enum OrderLate {
    struct Result: Equatable, Sendable {
        var kind: String
        var line: String
        var dueDay: Day?

        var isLate: Bool { kind == "order_late" }
    }

    static let terminal: Set<String> = ["delivered", "failed", "cancelled", "return_sent", "refunded"]

    static func of(
        shop: String,
        expected: OrderWords.Expected?,
        stages: [OrderStep.Stage],
        receivedAt: Date?,
        lateAt: Date?,
        today: Day,
        zone: TimeZone = .current
    ) -> Result {
        guard let exp = expected else { return Result(kind: "none", line: "", dueDay: nil) }
        let moved = stages.contains { s in
            terminal.contains(s.step) || Day(s.at, zone) > exp.to
        }
        let past = today > exp.to
        let shopName = shop.isEmpty ? "The shop" : shop
        let line = past && !moved && receivedAt == nil
            ? "\(shopName) expected it by \(ActionRules.dayText(exp.to)). No mail since."
            : ""
        let late = past && !moved && receivedAt == nil && lateAt == nil
        return Result(kind: late ? "order_late" : "none", line: line, dueDay: late ? exp.to.plus(days: 1) : nil)
    }
}
