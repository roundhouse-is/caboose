import Foundation

/// Pure state progression for an order page.
nonisolated enum OrderStep {
    static let six = ["ordered", "paid", "packed", "carrier", "out", "delivered"]
    static let terminal: Set<String> = ["cancelled", "return_sent", "refunded"]

    enum StepState: Equatable, Sendable {
        case reached
        case noMail
        case notYet
    }

    static func stepStates(reached: [String]) -> [(key: String, state: StepState)] {
        let reachedSet = Set(reached)
        let latestIdx = six.indices.last { reachedSet.contains(six[$0]) } ?? -1
        return six.enumerated().map { idx, key in
            if reachedSet.contains(key) {
                return (key, .reached)
            }
            return (key, idx < latestIdx ? .noMail : .notYet)
        }
    }

    /// The steps not reached yet, in one line: "packed, with the carrier, out for delivery, delivered". Empty when the order is over,
    /// as `now` says: received, cancelled, sent back or refunded.
    static func next(_ states: [(key: String, state: StepState)], now: String = "") -> String {
        now == "received" || terminal.contains(now) ? "" : states.filter { $0.state == .notYet }.map { stepName($0.key).lowercased() }.joined(separator: ", ")
    }

    struct Stage: Equatable, Sendable {
        var step: String
        var at: Date
        /// `"shop"` or `"carrier"`.
        var from: String
        var words: String
        var amount: String = ""
        var mailId: Int = 0
    }

    struct Result: Equatable, Sendable {
        var step: String
        var label: String
        var words: String
        var line: String
        var furthest: String
        var reached: [String]
        var stageAt: Date?
        var from: String
        var mailId: Int
    }

    static func stepName(_ key: String, carrier: String = "", from: String = "") -> String {
        switch key {
        case "ordered": "Ordered"
        case "paid": "Paid"
        case "packed": "Packed"
        case "carrier": "With the carrier"
        case "out": "Out for delivery"
        case "delivered": from == "carrier" && !carrier.isEmpty ? "Delivered, \(carrier) says" : "Delivered"
        case "received": "Received"
        case "cancelled": "Cancelled"
        case "return_sent": "Return sent"
        case "refunded": "Refunded"
        case "failed": "Delivery failed"
        default: key.capitalized
        }
    }

    static func of(stages: [Stage], receivedAt: Date?, shop: String, carrier: String, zone: TimeZone = .current) -> Result {
        let sorted = stages.sorted { $0.at < $1.at }
        let reachedSet = Set(sorted.map(\.step))
        let reached = six.filter { reachedSet.contains($0) }

        var furthestIdx = -1
        var furthestStage: Stage?
        for s in sorted {
            if let idx = six.firstIndex(of: s.step), idx >= furthestIdx {
                if idx > furthestIdx || s.at >= (furthestStage?.at ?? .distantPast) {
                    furthestIdx = idx
                    furthestStage = s
                }
            }
        }
        let furthestKey = furthestStage?.step ?? ""

        if let receivedAt {
            let d = Day(receivedAt, zone)
            return Result(
                step: "received",
                label: "Received",
                words: "",
                line: "You tapped I have it, \(ActionRules.dayText(d))",
                furthest: furthestKey,
                reached: reached,
                stageAt: receivedAt,
                from: "person",
                mailId: 0
            )
        }

        if let end = sorted.last(where: { terminal.contains($0.step) }) {
            let d = Day(end.at, zone)
            let label: String
            switch end.step {
            case "refunded":
                let amt = ShopMoney.display(end.amount)
                label = "Refunded \(amt), \(shop)'s mail of \(ActionRules.dayText(d))"
            case "cancelled":
                label = "Cancelled"
            case "return_sent":
                label = "Return sent"
            default:
                label = stepName(end.step, carrier: carrier, from: end.from)
            }
            return Result(
                step: end.step,
                label: label,
                words: end.words,
                line: "",
                furthest: furthestKey,
                reached: reached,
                stageAt: end.at,
                from: end.from,
                mailId: end.mailId
            )
        }

        if let last = sorted.last, last.step == "failed" {
            return Result(
                step: "failed",
                label: last.words.isEmpty ? "Delivery failed" : last.words,
                words: last.words,
                line: "",
                furthest: furthestKey,
                reached: reached,
                stageAt: last.at,
                from: last.from,
                mailId: last.mailId
            )
        }

        if let rec = sorted.last(where: { $0.step == "received" }) {
            let d = Day(rec.at, zone)
            return Result(
                step: "received",
                label: "Received",
                words: "",
                line: "Your receipt, \(ActionRules.dayText(d))",
                furthest: furthestKey,
                reached: reached,
                stageAt: rec.at,
                from: "person",
                mailId: 0
            )
        }

        if let f = furthestStage {
            return Result(
                step: f.step,
                label: stepName(f.step, carrier: carrier, from: f.from),
                words: f.words,
                line: "",
                furthest: f.step,
                reached: reached,
                stageAt: f.at,
                from: f.from,
                mailId: f.mailId
            )
        }

        return Result(step: "", label: "Ordered", words: "", line: "", furthest: "", reached: [], stageAt: nil, from: "shop", mailId: 0)
    }
}
