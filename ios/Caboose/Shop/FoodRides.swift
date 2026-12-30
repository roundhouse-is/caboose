import Foundation

/// Whether a kept purchase is an order, food or a ride (docs/design/shopping.md, Food and rides). The decision model marks each mail
/// (`OrderRead.mark`); code checks what the model cannot fake: no parcel, nothing past one day, no return time. Shared cases: `spendKinds`
/// and `spendWord` in shopping.json. Pure.
nonisolated enum Spend {
    static let order = "order", food = "food", ride = "ride", parcel = "parcel"
    /// `ShopPage.kindBy`: the person said so, a parcel mail moved it, or Undo of the once re-sort kept it an order.
    static let person = "person", byParcel = "parcel", kept = "kept"

    struct Result: Equatable, Sendable { var kind: String; var why: String }

    static func of(marks: [String], times: [Moment], expected: Day?, returnDays: Int, word: String) -> Result {
        if !word.isEmpty { return Result(kind: word, why: "person") }
        let f = marks.filter { $0 == food }.count, r = marks.filter { $0 == ride }.count
        if f + r == 0 { return Result(kind: order, why: "") }
        if marks.contains(parcel) { return Result(kind: order, why: "parcel") }
        if returnDays > 0 { return Result(kind: order, why: "returns") }
        if let first = times.min(), let last = times.max() {
            let minutes = first.day.days(to: last.day) * 1440 + last.minute - first.minute
            if minutes > 1440 { return Result(kind: order, why: "days") }
            if let expected, expected > first.day { return Result(kind: order, why: "days") }
        }
        return Result(kind: r > f ? ride : food, why: "")
    }

    struct Page: Sendable { var sender: String; var kind: String; var by: String; var at: Int64 }

    /// The person's newest word for a purchase from `sender`; a kind set by code is no word.
    static func word(pages: [Page], sender: String) -> String {
        guard !sender.isEmpty else { return "" }
        return pages.filter { $0.sender == sender && $0.by == person }.max { $0.at < $1.at }?.kind ?? ""
    }
}

/// The Food and rides part of Your shopping, its months and its words. Shared cases: `spendMonths`, `spendTitle`, `spendTrip` and
/// `spendMoved` in shopping.json. Pure.
nonisolated enum FoodRides {
    struct Item: Sendable, Equatable {
        var kind: String
        var day: Day
        /// -1 when the mails state no amount.
        var cents: Int
        var currency: String
        var id: UUID? = nil
    }

    struct Month: Sendable {
        var year: Int, month: Int
        var label: String
        var counts: String
        var total: String
        var items: [Item]
    }

    private static let monthNames = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]

    static func counts(food: Int, ride: Int) -> String {
        var parts: [String] = []
        if food > 0 { parts.append(food == 1 ? "1 food delivery" : "\(food) food deliveries") }
        if ride > 0 { parts.append(ride == 1 ? "1 ride" : "\(ride) rides") }
        return parts.joined(separator: ", ")
    }

    static func money(_ cents: Int, _ currency: String) -> String {
        let code = currency.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        let num = cents % 100 == 0 ? "\(cents / 100)" : String(format: "%d.%02d", cents / 100, abs(cents % 100))
        if code.isEmpty { return "\(num), \(BillTotals.noCoin)" }
        let symbol: String = switch code { case "EUR": "€"; case "GBP": "£"; case "USD": "$"; case "INR": "₹"; default: code }
        // As every other price of the app: no line break between the amount and its sign.
        return "\(num)\(ShopMoney.nbsp)\(symbol)"
    }

    /// Totals per currency, each purchase once and only stated amounts. Missing currency is never defaulted to EUR.
    static func total(_ items: [Item]) -> String {
        var sums: [String: Int] = [:]
        for i in items where i.cents >= 0 { sums[i.currency.trimmingCharacters(in: .whitespacesAndNewlines).uppercased(), default: 0] += i.cents }
        return sums.keys.sorted { a, b in
            if a.isEmpty != b.isEmpty { return !a.isEmpty }
            return a < b
        }.map { money(sums[$0]!, $0) }.joined(separator: ", ")
    }

    static func months(_ items: [Item], today: Day) -> [Month] {
        let byMonth = Dictionary(grouping: items) { $0.day.year * 100 + $0.day.month }
        return byMonth.keys.sorted(by: >).map { key in
            let list = byMonth[key]!.sorted { $0.day > $1.day }
            let y = key / 100, m = key % 100
            let label = monthNames[m - 1] + (y == today.year ? "" : " \(y)")
            return Month(year: y, month: m, label: label,
                         counts: counts(food: list.filter { $0.kind == Spend.food }.count, ride: list.filter { $0.kind == Spend.ride }.count),
                         total: total(list), items: list)
        }
    }

    /// The one row on Your shopping: this month, else the newest month. Nil when there are none.
    static func row(_ items: [Item], today: Day) -> (title: String, line: String)? {
        let all = months(items, today: today)
        guard let m = all.first(where: { $0.year == today.year && $0.month == today.month }) ?? all.first else { return nil }
        let current = m.year == today.year && m.month == today.month
        return ("\(m.label): \(m.counts)", m.total.isEmpty ? "" : m.total + (current ? " so far" : ""))
    }

    static func title(kind: String, items: [(name: String, qty: Int)], to: String, shop: String) -> String {
        if kind == Spend.ride, !to.isEmpty { return "Ride to \(to)" }
        let names = items.filter { !$0.name.isEmpty }.map { $0.qty > 1 ? "\($0.qty) \($0.name)" : $0.name }
        if names.count > 2 { return names.prefix(2).joined(separator: ", ") + " and \(names.count - 2) more" }
        if !names.isEmpty { return names.joined(separator: ", ") }
        if kind == Spend.ride { return shop.isEmpty ? "Ride" : "Ride with \(shop)" }
        return shop.isEmpty ? "Food delivery" : "Food from \(shop)"
    }

    /// The row a trip folder shows for the food and rides of its days, from and to included.
    static func trip(_ items: [Item], from: Day, to: Day) -> String? {
        let inside = within(items, from: from, to: to)
        guard !inside.isEmpty else { return nil }
        let t = total(inside)
        return "Food and rides on this trip: \(inside.count)" + (t.isEmpty ? "" : ", \(t)")
    }

    static func within(_ items: [Item], from: Day, to: Day) -> [Item] { items.filter { from <= $0.day && $0.day <= to } }

    static func moved(_ n: Int) -> String { "\(n) moved to Food and rides" }
}
