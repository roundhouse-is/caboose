import Foundation

/// Pure verdict and red-flag rules for watched product prices. Matches `shopping.json["verdicts"]`.
nonisolated enum Verdict {
    struct Point: Equatable, Sendable {
        var day: Day
        var cents: Int
        var deliveryCents: Int
        var source: String = "page"
        var totalCents: Int { deliveryCents >= 0 ? cents + deliveryCents : cents }
    }

    struct Result: Equatable, Sendable {
        var verdict: String
        var words: String
        var deal: Bool
        var flag: String
    }

    static func of(record: [Point], markCents: Int, listCents: Int, toldCents: [Int], stated30Cents: Int = -1, pieces: Int = 1, unit: String = "", orderTotalCents: Int = -1, orderPieces: Int = 1, orderDay: String = "") -> Result {
        guard let newest = record.last else {
            return Result(verdict: "", words: "", deal: false, flag: "")
        }
        let earlier = Array(record.dropLast())
        let firstDay = record.map(\.day).min() ?? newest.day
        let daysOfRecord = firstDay.days(to: newest.day)
        let nowTotal = newest.totalCents

        var verdict: String
        var words: String
        if markCents >= 0 && nowTotal <= markCents {
            verdict = "mark"
            let base = "Under your \(ShopMoney.euro(markCents))."
            words = newest.deliveryCents >= 0 ? base : "\(base) Delivery not stated on the page."
        } else if daysOfRecord >= 7 && !earlier.isEmpty && earlier.allSatisfy({ nowTotal < $0.totalCents }) {
            verdict = "lowest"
            words = "The lowest Caboose has seen since it began watching on \(ActionRules.dayText(firstDay))."
        } else {
            verdict = ""
            words = ""
        }
        if !verdict.isEmpty, stated30Cents >= 0, stated30Cents > nowTotal {
            words += " \(ShopMoney.euro(stated30Cents - nowTotal)) under the shop's own lowest price of the last 30 days."
        }
        if verdict.isEmpty, orderTotalCents > 0, orderPieces > 0, pieces > 0 {
            let perToday = Int((Double(nowTotal) / Double(pieces)).rounded())
            let perOrder = Int((Double(orderTotalCents) / Double(orderPieces)).rounded())
            if perToday < perOrder {
                verdict = "piece"
                let u = unit.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "piece" : unit.trimmingCharacters(in: .whitespacesAndNewlines)
                let dayText = Day(String(orderDay.prefix(10))).map { ActionRules.dayText($0) } ?? orderDay
                words = "Cheaper per \(u) than last time: \(ShopMoney.euro(perToday)) a \(u). You paid \(ShopMoney.euro(perOrder)) on \(dayText)."
            }
        }

        let redFlag = listCents >= 0 && stated30Cents >= 0 && stated30Cents <= nowTotal
        var flag = ""
        if redFlag {
            verdict = ""
            words = ""
            flag = "Not lower than before. The shop's own lowest price of the last 30 days was \(ShopMoney.euro(stated30Cents))."
        } else if listCents >= 0 {
            flag = "The discount is from a list price, not from an earlier price at this shop."
            let atOrUnder = earlier.filter { $0.totalCents <= nowTotal }
            if let low = atOrUnder.min(by: { a, b in
                if a.totalCents != b.totalCents { return a.totalCents < b.totalCents }
                return a.day < b.day
            }) {
                flag += " Not lower than before. Caboose saw \(ShopMoney.euro(low.totalCents)) here on \(ActionRules.dayText(low.day))."
            }
        }

        let isDeal = !verdict.isEmpty && !toldCents.contains(nowTotal)
        return Result(verdict: verdict, words: words, deal: isDeal, flag: flag)
    }
}
