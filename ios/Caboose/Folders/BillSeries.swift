import Foundation

/// Pure recurring-series grouper on top of `BillCase` (#463, Decision 3).
/// Keyed by `(merchantKey, currency, cadence)`. Never splits a series just because amounts vary:
/// absorbs small drift (`max(2%, 1.00 unit)`) and variable recurring amounts (utilities, usage-based
/// plans), flags only large jumps (>50% above recent median), keeps currencies strictly isolated, and
/// preserves distinct invoices inside the same month separately in history.
nonisolated enum BillSeries {
    enum Cadence: String, Codable, Sendable, CaseIterable {
        case monthly, quarterly, yearly

        var label: String {
            switch self {
            case .monthly: "Monthly"
            case .quarterly: "Quarterly"
            case .yearly: "Yearly"
            }
        }

        var unit: String {
            switch self {
            case .monthly: "month"
            case .quarterly: "quarter"
            case .yearly: "year"
            }
        }

        var dayRange: ClosedRange<Int> {
            switch self {
            case .monthly: 21...38
            case .quarterly: 80...105
            case .yearly: 340...390
            }
        }

        func next(from day: Day) -> Day {
            switch self {
            case .monthly: day.plus(months: 1)
            case .quarterly: day.plus(months: 3)
            case .yearly: day.plus(months: 12)
            }
        }
    }

    struct Series: Equatable, Identifiable, Sendable {
        let key: String
        let merchantKey: String
        let merchantCurrencyKey: String
        let name: String
        let currency: String
        let cadence: Cadence
        /// All distinct invoices in this series, newest first.
        let cases: [BillCase]
        let latest: BillCase
        let usualCents: Int?
        let minCents: Int?
        let maxCents: Int?
        let steadyDrift: Bool
        /// Set when latest amount is more than 50% above the recent median (Decision 3).
        let largeJumpPercent: Int?
        let latestMonthKey: String
        let latestMonthLabel: String
        let monthCases: [BillCase]
        let earlierCases: [BillCase]
        let monthTotalText: String
        let nextEstimate: Day?
        let autoPay: Bool
        let autoPaySource: String
        /// Per-bill drift delta against the previous charge in the series, e.g. `+0.05 EUR`.
        let deltas: [Int: String]
        /// Optional disambiguating suffix tag for distinct invoices in the same month (e.g. `Plan ··481`).
        let planTags: [Int: String]
        var id: String { key }

        var monthCount: Int { monthCases.count }
        var hasVariance: Bool { minCents != nil && maxCents != nil && minCents != maxCents }

        var historyLine: String {
            if monthCount > 1, let m = latestAnchorDay {
                return "\(monthCount) in \(shortMonths[m.month - 1])"
            }
            return "\(cases.count) in history"
        }

        var latestAnchorDay: Day? { BillSeries.anchor(latest) }

        var amountLine: String {
            guard let usual = usualCents else { return BillTotals.noCoin }
            let prefix = hasVariance ? "~" : ""
            return "\(prefix)\(BillTotals.text(.init(currency: currency, cents: usual))) / \(cadence.unit)"
        }

        var bigAmount: String {
            guard let latestCents = BillTotals.cents(latest.info.amount) ?? usualCents else { return latest.amount }
            let prefix = hasVariance ? "~" : ""
            return "\(prefix)\(BillTotals.text(.init(currency: currency, cents: latestCents)))"
        }

        func rangeLine(today: Day) -> String {
            var parts: [String] = []
            if let lo = minCents, let hi = maxCents {
                if lo == hi {
                    parts.append("Usually \(BillTotals.text(.init(currency: currency, cents: lo)))")
                } else {
                    parts.append("Usually \(BillJoin.plain(lo)) to \(BillJoin.plain(hi))\(currency.isEmpty ? "" : " \(currency)")")
                }
            }
            if let nextEstimate {
                parts.append("Next ~\(BillCases.short(nextEstimate, today)) (est.)")
            }
            return parts.joined(separator: " · ")
        }

        var jumpLine: String? {
            guard let pct = largeJumpPercent else { return nil }
            return "Higher than usual (+\(pct)%)"
        }
    }

    struct Result: Equatable, Sendable {
        let series: [Series]
        let singles: [BillCase]
        let seriesBillIds: Set<Int>
    }

    /// One row under `Have a look`, collapsing duplicate receipt pairs into a calm single entry.
    struct LookRow: Equatable, Identifiable, Sendable {
        let id: Int
        let bill: BillCase
        let title: String
        let line: String
    }

    private static let monthNames = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
    private static let shortMonths = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]

    static func merchantCurrencyKey(_ name: String, currency: String) -> String {
        "\(BillSections.merchantKey(name))|\(currency.trimmingCharacters(in: .whitespacesAndNewlines).uppercased())"
    }

    static func seriesKey(merchantKey: String, currency: String, cadence: Cadence) -> String {
        "\(merchantKey)|\(currency)|\(cadence.rawValue)"
    }

    /// Anchor day of a bill for cadence detection and history ordering: paid day, due day, or first paper day.
    static func anchor(_ c: BillCase) -> Day? {
        c.paid ?? c.due ?? c.papers.compactMap(\.day).first
    }

    /// Groups recurring `BillCase`s into `Series` while leaving one-offs, split bills, and ambiguous duplicates separate.
    static func group(
        _ cases: [BillCase],
        today: Day,
        notRecurring: Set<String> = [],
        splitSteps: Set<Int> = [],
        autoPayOverrides: [String: Bool] = [:]
    ) -> Result {
        // Bills waiting for Compare or explicitly split out of series stay outside grouping.
        let eligible = cases.filter { c in
            c.compare == nil && !splitSteps.contains(c.id) && !c.medical
                && !BillSections.merchantKey(c.read).isEmpty
        }
        let buckets = Dictionary(grouping: eligible) { c in
            merchantCurrencyKey(c.read, currency: c.info.currency)
        }
        var allSeries: [Series] = []
        var groupedIds = Set<Int>()
        for (_, rawItems) in buckets {
            let items = rawItems.sorted { a, b in
                let dA = anchor(a) ?? Day("0001-01-01")!
                let dB = anchor(b) ?? Day("0001-01-01")!
                return (dA, a.id) > (dB, b.id)
            }
            guard let first = items.first else { continue }
            let mKey = BillSections.merchantKey(first.read)
            let cur = first.info.currency.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            let mcKey = "\(mKey)|\(cur)"
            guard let cadence = detectCadence(items) else { continue }
            let sKey = seriesKey(merchantKey: mKey, currency: cur, cadence: cadence)
            if notRecurring.contains(sKey) || notRecurring.contains(mcKey) { continue }
            let s = buildSeries(
                key: sKey,
                merchantKey: mKey,
                merchantCurrencyKey: mcKey,
                currency: cur,
                cadence: cadence,
                items: items,
                today: today,
                autoPayOverride: autoPayOverrides[mcKey] ?? autoPayOverrides[sKey]
            )
            allSeries.append(s)
            groupedIds.formUnion(items.map(\.id))
        }
        let sortedSeries = allSeries.sorted { a, b in
            let aOpen = a.latest.open && !a.autoPay
            let bOpen = b.latest.open && !b.autoPay
            if aOpen != bOpen { return aOpen }
            if (a.largeJumpPercent != nil) != (b.largeJumpPercent != nil) { return a.largeJumpPercent != nil }
            let dA = anchor(a.latest) ?? Day("0001-01-01")!
            let dB = anchor(b.latest) ?? Day("0001-01-01")!
            if dA != dB { return dA > dB }
            return a.name.localizedCaseInsensitiveCompare(b.name) == .orderedAscending
        }
        let singles = cases.filter { !groupedIds.contains($0.id) }
        return Result(series: sortedSeries, singles: singles, seriesBillIds: groupedIds)
    }

    /// Detects cadence from distinct-month anchors (collapsing multiple charges within the same month so
    /// intra-month multi-charge series like 25 Dec + 27 Dec still detect as monthly).
    static func detectCadence(_ items: [BillCase]) -> Cadence? {
        let billingHint = items.lazy.map { $0.info.sub.billing }.first { !$0.isEmpty } ?? ""
        let byMonth = Dictionary(grouping: items.compactMap(anchor)) { "\($0.year)-\($0.month)" }
        let monthAnchors = byMonth.values.compactMap { $0.sorted().last }.sorted()
        if monthAnchors.count >= 2 {
            let gaps = zip(monthAnchors, monthAnchors.dropFirst()).map { $0.days(to: $1) }.filter { $0 > 0 }
            if let med = median(gaps) {
                if Cadence.monthly.dayRange.contains(med) { return .monthly }
                if Cadence.quarterly.dayRange.contains(med) { return .quarterly }
                if Cadence.yearly.dayRange.contains(med) { return .yearly }
            }
        }
        // Single-bill series only allowed when paper explicitly declares recurring billing frequency.
        if billingHint == BillSubs.month { return .monthly }
        if billingHint == BillSubs.year { return .yearly }
        return nil
    }

    /// Tolerance for steady recurring drift: `max(2%, 1.00 unit)` in minor units (cents).
    static func driftTolerance(_ medianCents: Int) -> Int {
        max((medianCents * 2) / 100, 100)
    }

    private static func buildSeries(
        key: String,
        merchantKey: String,
        merchantCurrencyKey: String,
        currency: String,
        cadence: Cadence,
        items: [BillCase],
        today: Day,
        autoPayOverride: Bool?
    ) -> Series {
        let latest = items[0]
        let name = cleanSeriesName(latest.name)
        let amounts = items.compactMap { BillTotals.cents($0.info.amount) }.filter { $0 >= 0 }
        let usual = median(amounts)
        let lo = amounts.min(), hi = amounts.max()
        let steady: Bool = {
            guard let usual else { return true }
            let tol = driftTolerance(usual)
            return amounts.allSatisfy { abs($0 - usual) <= tol }
        }()
        // Large jump check (Decision 3): only flag when strictly > 50% above recent median (covers >2x too).
        let priorAmounts = items.dropFirst().compactMap { BillTotals.cents($0.info.amount) }.filter { $0 > 0 }
        let baseline = median(priorAmounts) ?? usual
        let jumpPercent: Int? = {
            guard let latestCents = BillTotals.cents(latest.info.amount), let base = baseline, base > 0 else { return nil }
            guard latestCents * 2 > base * 3 else { return nil }
            return Int((((latestCents - base) * 100) + (base / 2)) / base)
        }()
        // Current month bucket (distinct invoices kept separate).
        let anchorDay = anchor(latest)
        let mKey = anchorDay.map { "\($0.year)-\($0.month)" } ?? ""
        let mLabel = anchorDay.map { "\(monthNames[$0.month - 1])" + ($0.year == today.year ? "" : " \($0.year)") } ?? "Current"
        let monthCases = anchorDay == nil ? items : items.filter { c in
            guard let d = anchor(c) else { return false }
            return "\(d.year)-\(d.month)" == mKey
        }
        let earlierCases = items.filter { c in !monthCases.contains(where: { $0.id == c.id }) }
        let monthSum = monthCases.compactMap { BillTotals.cents($0.info.amount) }.reduce(0, +)
        let monthTotalText = monthCases.contains { BillTotals.cents($0.info.amount) != nil }
            ? BillTotals.text(.init(currency: currency, cents: monthSum))
            : ""
        // Per-bill drift deltas relative to the next older charge in the series.
        var deltas: [Int: String] = [:]
        for idx in items.indices where idx + 1 < items.count {
            guard let cur = BillTotals.cents(items[idx].info.amount),
                  let prev = BillTotals.cents(items[idx + 1].info.amount),
                  cur != prev else { continue }
            let diff = cur - prev
            let sign = diff > 0 ? "+" : "-"
            deltas[items[idx].id] = "\(sign)\(BillJoin.plain(abs(diff)))\(currency.isEmpty ? "" : " \(currency)")"
        }
        // Optional short plan tags when multiple distinct invoices land in the same month with distinct references/numbers.
        var planTags: [Int: String] = [:]
        if monthCases.count > 1 {
            for c in items {
                let ref = c.info.reference.trimmingCharacters(in: .whitespacesAndNewlines)
                let digits = ref.filter(\.isNumber)
                if digits.count >= 3 {
                    planTags[c.id] = "Plan ··\(String(digits.suffix(3)))"
                }
            }
        }
        let inferredAuto = latest.info.paper == BillPaper.debit || items.prefix(2).contains { $0.info.paper == BillPaper.debit }
        let autoPay = autoPayOverride ?? inferredAuto
        let autoPaySource: String = {
            if let ov = autoPayOverride { return ov ? "You set it" : "Pay by hand (you set it)" }
            if inferredAuto { return "Direct debit (SEPA) · from bill" }
            return "Pay by hand"
        }()
        let nextEst: Day? = {
            if latest.open, let due = latest.due, due >= today { return due }
            return anchorDay.map { cadence.next(from: $0) }
        }()
        return Series(
            key: key,
            merchantKey: merchantKey,
            merchantCurrencyKey: merchantCurrencyKey,
            name: name,
            currency: currency,
            cadence: cadence,
            cases: items,
            latest: latest,
            usualCents: usual,
            minCents: lo,
            maxCents: hi,
            steadyDrift: steady,
            largeJumpPercent: jumpPercent,
            latestMonthKey: mKey,
            latestMonthLabel: mLabel,
            monthCases: monthCases,
            earlierCases: earlierCases,
            monthTotalText: monthTotalText,
            nextEstimate: nextEst,
            autoPay: autoPay,
            autoPaySource: autoPaySource,
            deltas: deltas,
            planTags: planTags
        )
    }

    /// Strips noisy legal tails only for display when two casings would differ, while preserving crisp names like `Nordtel GmbH`.
    private static func cleanSeriesName(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? BillCases.nameless : trimmed
    }

    private static func median(_ values: [Int]) -> Int? {
        guard !values.isEmpty else { return nil }
        let s = values.sorted()
        let mid = s.count / 2
        return s.count % 2 == 1 ? s[mid] : (s[mid - 1] + s[mid]) / 2
    }

    /// Calm currency-split month lines for `Your bills` home: never summed across currencies.
    static func monthLines(_ m: BillTotals.Month) -> [String] {
        let currencies = Set(m.due.map(\.currency) + m.settled.map(\.currency)).sorted()
        var out: [String] = []
        for cur in currencies {
            let due = m.due.first { $0.currency == cur }?.cents ?? 0
            let paid = m.settled.first { $0.currency == cur }?.cents ?? 0
            let waiting = m.waiting.count { $0.info.currency.uppercased() == cur.uppercased() }
            if due > 0 { out.append("\(BillTotals.text(.init(currency: cur, cents: due))) to pay") }
            if paid > 0 || waiting > 0 {
                let waitSuffix = waiting > 0 ? " · \(waiting) waiting" : ""
                out.append("\(BillTotals.text(.init(currency: cur, cents: paid))) paid\(waitSuffix)")
            }
            if due == 0 { out.append("\(BillTotals.text(.init(currency: cur, cents: 0))) to pay") }
        }
        return out
    }

    /// Collapses `paidTwice` duplicates under `Have a look` into `"Looma AI: 2 receipts?"` / `"170.00 EUR · 28 Dec · Compare"`.
    static func groupHaveALook(_ l: [BillCase], today: Day) -> [LookRow] {
        l.map { c in
            if let cmp = c.compare, cmp.rule == BillJoin.paidTwice {
                let shortName = c.info.named.isEmpty ? BillSections.shortDisplayName(c.name) : c.name
                let sum = BillsPage.sum(c)
                let day = c.paid.map { BillCases.short($0, today) } ?? ""
                let line = [sum, day, "Compare"].filter { !$0.isEmpty }.joined(separator: " · ")
                return LookRow(id: c.id, bill: c, title: "\(shortName): 2 receipts?", line: line)
            }
            let title = c.compare != nil && c.info.named.isEmpty ? BillSections.shortDisplayName(c.name) : c.name
            return LookRow(id: c.id, bill: c, title: title, line: BillsPage.look(c))
        }
    }
}
