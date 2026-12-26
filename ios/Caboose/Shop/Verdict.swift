import Foundation

/// What stands beside the newest price of a page: the shop's own discount, and the price for each piece of something bought before. What
/// counts as a drop is in `WatchRules.drops`. Matches `shopping.json["verdicts"]`.
nonisolated enum Verdict {
    struct Point: Equatable, Sendable {
        var day: Day
        var cents: Int
        var deliveryCents: Int
        var totalCents: Int { cents + max(0, deliveryCents) }
    }

    /// `void`: the shop's own lowest price of the last 30 days denies its discount, so the price is no drop.
    struct Result: Equatable, Sendable { var piece = "", flag = "", void = false }

    /// `pieces` is 0 while nobody knows how many are in a pack.
    static func of(record: [Point], listCents: Int, stated30Cents: Int = -1, pieces: Int = 1, unit: String = "", orderTotalCents: Int = -1, orderPieces: Int = 1, orderDay: String = "") -> Result {
        guard let last = record.last else { return Result() }
        let now = last.totalCents
        var out = Result(void: listCents >= 0 && stated30Cents >= 0 && stated30Cents <= now)
        if orderTotalCents > 0, orderPieces > 0, pieces > 0 {
            func each(_ cents: Int, _ n: Int) -> Int { Int((Double(cents) / Double(n)).rounded()) }
            let today = each(now, pieces), then = each(orderTotalCents, orderPieces), word = unit.trimmingCharacters(in: .whitespacesAndNewlines), u = word.isEmpty ? "piece" : word
            let day = Day(String(orderDay.prefix(10))).map(ActionRules.dayText) ?? orderDay
            if today < then { out.piece = "Cheaper per \(u) than last time: \(ShopMoney.euro(today)) a \(u). You paid \(ShopMoney.euro(then)) on \(day)." }
        }
        if out.void {
            out.flag = "Not lower than before. The shop's own lowest price of the last 30 days was \(ShopMoney.euro(stated30Cents))."
        } else if listCents >= 0 {
            out.flag = "The discount is from a list price, not from an earlier price at this shop."
            // Like with like: a sum with delivery is compared only with one that has it too.
            func beside(_ a: Point, _ b: Point) -> Int { a.deliveryCents >= 0 && b.deliveryCents >= 0 ? a.totalCents : a.cents }
            if let low = record.dropLast().filter({ beside($0, last) <= beside(last, $0) }).min(by: { (beside($0, last), $0.day) < (beside($1, last), $1.day) }) {
                out.flag += " Not lower than before. Caboose saw \(ShopMoney.euro(beside(low, last))) here on \(ActionRules.dayText(low.day))."
            }
        }
        return out
    }
}
