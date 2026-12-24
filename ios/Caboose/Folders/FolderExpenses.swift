import Foundation

/// Trip expenses: photo two-reading verification, mail receipt window, mail+photo deduplication,
/// per-currency and per-day totals, CSV export, and expense claim PDF generation.
nonisolated enum FolderExpenses {
    struct PhotoCheck: Equatable, Sendable {
        let agreed: Bool
        let serverValue: String
        let otherAmount: String
    }

    struct ExpenseItem: Identifiable, Equatable, Sendable {
        let id: Int
        let entry: FolderEntry
        let amount: Decimal
        let currency: String
        let day: Day
        let merchant: String
        var paidWith: String
        let otherAmount: String
        let needsCompare: Bool
        let sourceLabel: String
        var isPaper: Bool
        var isMail: Bool
        var mailId: Int
        var file: PaperFile?
        var duplicateNote = ""
        var refund = false
        /// The entries that this row speaks for besides its own.
        var with: [Int] = []
        /// The person typed or said the same payment, and it is this row.
        var alsoTyped = false

        var counted: Bool { !needsCompare && !refund }
        var shown: String { shownAmount(amount, currency) }
        var line: String { [merchant.isBlank ? "Expense" : merchant, shown, FolderTrip.on(day)].joined(separator: ", ") }
        /// Only the person says that it was paid, no mail and no receipt.
        fileprivate var typed: Bool { (entry.added || entry.said) && !isMail && !isPaper }
        fileprivate var read: Bool { (isMail || isPaper) && !alsoTyped }
    }

    /// A payment that the person typed or said and one from a mail or a receipt that may be the same.
    struct Twin: Equatable, Sendable {
        let typed: ExpenseItem, read: ExpenseItem
        /// Under this the answer is kept in `FolderTold.movedSame`.
        var key: String { FolderState.pairKey(typed.id, read.id) }
    }

    struct CurrencyTotal: Equatable, Identifiable, Sendable {
        var id: String { currency }
        let currency: String
        let total: Decimal
        var shown: String { shownAmount(total, currency) }
    }

    struct DayExpenses: Identifiable, Equatable, Sendable {
        var id: String { day.iso }
        let day: Day
        let items: [ExpenseItem]
        let totals: [CurrencyTotal]
    }

    private static let totalLabel = Finder(#"(?i)\b(total|summe|gesamt|betrag|zu\s+zahlen|amount\s+due|total\s+due|paid|balance\s+due)\b"#)
    static let queryTerms = ["receipt", "invoice", "uber", "bolt", "taxi", "ride", "hotel", "stay", "booking", "reservation", "rail", "flight", "train", "restaurant", "parking", "fuel", "bus", "rechnung", "quittung"]

    static func parseInfo(_ e: FolderEntry) -> ExpenseInfo {
        guard let raw = e.plan, raw.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{"),
              let data = raw.data(using: .utf8),
              let info = try? JSONDecoder().decode(ExpenseInfo.self, from: data) else { return ExpenseInfo() }
        return info
    }

    static func encodeInfo(_ info: ExpenseInfo) -> String? {
        guard info != ExpenseInfo(), let data = try? JSONEncoder().encode(info) else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    static func currency(_ value: String) -> String {
        let upper = value.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        if let m = upper.firstMatch(of: /\b([A-Z]{3})\b/) { return String(m.1) }
        if value.contains("€") || upper.contains("EUR") { return "EUR" }
        if value.contains("£") || upper.contains("GBP") { return "GBP" }
        if upper.contains("CHF") || upper.contains("FR.") { return "CHF" }
        if value.contains("$") || upper.contains("USD") { return "USD" }
        return "EUR"
    }

    static func shownAmount(_ amount: Decimal, _ currency: String) -> String {
        var rounded = amount, src = amount
        NSDecimalRound(&rounded, &src, 2, .plain)
        let n = NSDecimalNumber(decimal: rounded)
        return String(format: "%.2f %@", n.doubleValue, currency)
    }

    static func verifyPhotoAmount(serverValue: String, ocrText: String) -> PhotoCheck {
        guard let serverAmt = FolderCheck.amount(serverValue) else { return PhotoCheck(agreed: false, serverValue: serverValue, otherAmount: "") }
        let serverCur = currency(serverValue)
        let lines = ocrText.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let lineAmounts = lines.map { Amounts.of($0) }
        var totalCandidates: [Priced] = []
        for i in lines.indices where totalLabel.hit(lines[i]) {
            if let m = lineAmounts[i].last {
                totalCandidates.append(m)
            } else if i + 1 < lines.count, lineAmounts[i + 1].count == 1, lines[i + 1].count(where: \.isLetter) <= 6 {
                totalCandidates.append(lineAmounts[i + 1][0])
            }
        }
        let picked = totalCandidates.last ?? lineAmounts.joined().max { $0.value < $1.value }
        guard let picked else { return PhotoCheck(agreed: false, serverValue: serverValue, otherAmount: "") }
        let diff = abs(NSDecimalNumber(decimal: picked.value - serverAmt).doubleValue)
        let sameCurrency = picked.currency.map { $0.caseInsensitiveCompare(serverCur) == .orderedSame } ?? true
        if diff < 0.005, sameCurrency { return PhotoCheck(agreed: true, serverValue: serverValue, otherAmount: "") }
        let other = shownAmount(picked.value, picked.currency ?? serverCur)
        return PhotoCheck(agreed: false, serverValue: serverValue, otherAmount: other)
    }

    private static func normMerchant(_ s: String) -> String { String(s.lowercased().filter { $0.isLetter || $0.isNumber }) }

    /// The trip's days from its first day to the day after its last.
    static func tripWindow(_ trip: FolderTrip) -> ClosedRange<Day>? {
        let days = trip.days.map(\.day) + trip.stops.flatMap { [$0.day, $0.endDay].compactMap { $0 } }
        guard let first = days.min(), let last = days.max() else { return nil }
        return first...last.plus(days: 1)
    }

    /// The day an expense form starts with: `today` on a trip, else its first day while it is to come and its last day once it is over.
    static func formDay(_ folder: Folder, _ state: FolderState, today: Day) -> Day {
        let frame = folder.kindName == Folder.tripKind ? state.frame(folder.trip, line: folder.shown, today: today) : nil
        let days: ClosedRange<Day>? = if let frame, !frame.month, let first = frame.first { first...(frame.last ?? first) }
            else { state.trip.flatMap(tripWindow).map { $0.lowerBound...$0.upperBound.plus(days: -1) } }
        return days.map { min(max(today, $0.lowerBound), $0.upperBound) } ?? today
    }

    /// Whether an expense of the folder already is what `offer` would add: the same amount and currency,
    /// a day within the trip and, when both name a merchant, the same one. Such an expense has no paper
    /// link to take the receipt, so the offer is not shown.
    static func covered(_ offer: ReceiptOffer, items: [ExpenseItem], trip: FolderTrip, zone: TimeZone) -> Bool {
        guard let amount = FolderCheck.amount(offer.amount), let window = tripWindow(trip), window.contains(Day(offer.at, zone)) else { return false }
        let cur = currency(offer.amount), name = normMerchant(offer.senderName)
        return items.contains { it in
            let m = normMerchant(it.merchant)
            return window.contains(it.day) && it.currency == cur && it.amount == amount && !it.refund
                && (name.isEmpty || m.isEmpty || m == name || m.contains(name) || name.contains(m))
        }
    }

    /// Days between which a typed payment and one that was read may be the same: a mail often comes later, or the person typed another day.
    private static let near = 3

    private static func samePayment(_ a: ExpenseItem, _ b: ExpenseItem) -> Bool { a.currency == b.currency && a.amount == b.amount && !a.refund && !b.refund }
    /// What the person said about two rows, by any of the entries that they speak for. Nil when nothing.
    private static func said(_ a: ExpenseItem, _ b: ExpenseItem, _ same: [String: Bool]) -> Bool? {
        let l = (a.with + [a.id]).flatMap { x in (b.with + [b.id]).compactMap { same[FolderState.pairKey(x, $0)] } }
        return l.isEmpty ? nil : l.contains(true)
    }

    /// What the person is asked about: a typed and a read payment that both count, of one sum and one seller and near in time, about which they
    /// said nothing yet in `same`. Only the person can tell, since two rides can cost the same.
    static func twins(_ items: [ExpenseItem], _ same: [String: Bool]) -> [Twin] {
        items.filter { $0.typed && $0.counted }.compactMap { t in
            let name = normMerchant(t.merchant)
            return items.first { r in
                guard r.read, r.counted, samePayment(t, r), abs(t.day.days(to: r.day)) <= near, said(t, r, same) == nil else { return false }
                let m = normMerchant(r.merchant)
                return name.isEmpty || m.isEmpty || m == name || m.contains(name) || name.contains(m)
            }.map { Twin(typed: t, read: $0) }
        }
    }

    /// A typed payment and one that was read are one row only when the person said so in `same`, see `FolderTold.movedSame` and `twins`.
    static func items(state: FolderState, zone: TimeZone = .current, same: [String: Bool] = [:]) -> [ExpenseItem] {
        // A trip counts what is dated from its first day to the day after its last. What the person typed or said they paid always
        // counts: people pay before and after a trip.
        let tripWindow = state.trip.flatMap(Self.tripWindow)
        let raw = state.timeline.compactMap { e -> ExpenseItem? in
            guard e.kind == .money else { return nil }
            let refund = e.label == "refund"
            let paid = e.label == "paid" || (e.label.isEmpty && (e.said || e.added))
            guard refund || paid else { return nil }
            guard let amt = FolderCheck.amount(e.value) else { return nil }
            let cur = currency(e.value)
            let info = parseInfo(e)
            let day = FolderCheck.date(info.day) ?? Day(e.at, zone)
            let own = paid && (e.added || e.said)
            if !own, let w = tripWindow, !w.contains(day) { return nil }
            let m = state.mail(e)
            let fallbackMerchant = m.flatMap { !$0.isPaper && !$0.own ? ($0.name.isBlank ? $0.sender : $0.name) : nil } ?? e.words
            let merchant = (info.merchant.isBlank ? fallbackMerchant : info.merchant).trimmingCharacters(in: .whitespacesAndNewlines)
            let isPaper = m?.isPaper == true
            let isMail = m != nil && !isPaper
            let srcLabel: String = if e.added { "Added by hand" } else if e.said { "You said this" } else if let m, isPaper {
                m.subject.isBlank ? "Photo receipt" : m.subject
            } else if let m {
                m.name.isBlank ? (m.subject.isBlank ? "Mail" : m.subject) : m.name
            } else { "Added by hand" }
            return ExpenseItem(
                id: e.id, entry: e, amount: amt, currency: cur, day: day, merchant: merchant,
                paidWith: info.paidWith, otherAmount: info.otherAmount,
                needsCompare: e.doubt == .compare && !e.sure, sourceLabel: srcLabel,
                isPaper: isPaper, isMail: isMail, mailId: m?.id ?? 0, file: m?.file, refund: refund
            )
        }.sorted { ($0.day.iso, $0.id) < ($1.day.iso, $1.id) }

        var out: [ExpenseItem] = []
        for item in raw {
            let mNorm = normMerchant(item.merchant)
            if let dupIndex = out.firstIndex(where: { existing in
                let eNorm = normMerchant(existing.merchant)
                return existing.day == item.day && existing.currency == item.currency && existing.amount == item.amount &&
                    ((existing.isMail && item.isPaper) || (existing.isPaper && item.isMail)) &&
                    !mNorm.isEmpty && !eNorm.isEmpty && (eNorm == mNorm || eNorm.contains(mNorm) || mNorm.contains(eNorm))
            }) {
                let prev = out[dupIndex]
                let preferNew = (!prev.isMail && item.isMail) || (prev.needsCompare && !item.needsCompare)
                var kept = preferNew ? item : prev
                let extra = preferNew ? prev : item
                let note = extra.isPaper ? "Also matched photo: \(extra.sourceLabel)" : "Also matched mail: \(extra.sourceLabel)"
                kept = ExpenseItem(
                    id: kept.id, entry: kept.entry, amount: kept.amount, currency: kept.currency, day: kept.day,
                    merchant: kept.merchant, paidWith: kept.paidWith, otherAmount: kept.otherAmount,
                    needsCompare: kept.needsCompare, sourceLabel: kept.sourceLabel,
                    isPaper: kept.isPaper || extra.isPaper, isMail: kept.isMail || extra.isMail,
                    mailId: kept.mailId != 0 ? kept.mailId : extra.mailId,
                    file: kept.file ?? extra.file, duplicateNote: note, refund: kept.refund || extra.refund,
                    with: kept.with + [extra.id] + extra.with
                )
                out[dupIndex] = kept
            } else {
                out.append(item)
            }
        }
        for typed in out.filter(\.typed) {
            guard let i = out.firstIndex(where: { $0.read && samePayment(typed, $0) && said(typed, $0, same) == true }) else { continue }
            let read = out[i]
            var one = read.needsCompare ? typed : read
            one.alsoTyped = true
            if read.needsCompare {
                // While the amount of the receipt is not checked, what the person typed counts.
                one.isPaper = read.isPaper; one.isMail = read.isMail; one.mailId = read.mailId; one.file = read.file; one.with = read.with + [read.id]
                one.duplicateNote = "Also matched \(read.isMail ? "mail" : "photo"): \(read.sourceLabel)"
            } else {
                if one.paidWith.isBlank { one.paidWith = typed.paidWith }
                one.with = read.with + [typed.id]
                one.duplicateNote = [read.duplicateNote, typed.entry.said ? "You said this too" : "Added by hand too"].filter { !$0.isEmpty }.joined(separator: " · ")
            }
            out[i] = one
            out.removeAll { $0.typed && $0.id == typed.id }
        }
        return out
    }

    static func totals(_ items: [ExpenseItem]) -> [CurrencyTotal] {
        var order: [String] = [], sums: [String: Decimal] = [:]
        for item in items where item.counted {
            if sums[item.currency] == nil { order.append(item.currency) }
            sums[item.currency, default: 0] += item.amount
        }
        return order.map { CurrencyTotal(currency: $0, total: sums[$0] ?? 0) }
    }

    static func byDay(_ items: [ExpenseItem]) -> [DayExpenses] {
        var order: [Day] = [], map: [Day: [ExpenseItem]] = [:]
        for item in items {
            if map[item.day] == nil { order.append(item.day) }
            map[item.day, default: []].append(item)
        }
        return order.sorted { $0.iso < $1.iso }.map { d in
            let list = map[d] ?? []
            return DayExpenses(day: d, items: list, totals: totals(list))
        }
    }

    static func receiptWindow(trip: FolderTrip?, today: Day) -> (from: Day, before: Day)? {
        let allDays = (trip?.days.map(\.day) ?? []) + (trip?.stops.flatMap { [$0.day, $0.endDay].compactMap(\.self) } ?? [])
        guard let first = allDays.min(), let last = allDays.max() else { return nil }
        guard today >= first, today <= last.plus(days: 7) else { return nil }
        return (first, last.plus(days: 1))
    }

    /// The key that "Not these" keeps, also when the mail has no Message-ID.
    static func receiptKey(_ m: FolderMail) -> String { m.messageId.isEmpty ? "\(m.box):\(m.uid)" : m.messageId }

    /// What the decision model is shown for one candidate receipt mail.
    static func receiptAsk(_ m: FolderMail, _ trip: FolderTrip, _ window: (from: Day, before: Day), _ zone: TimeZone) -> JSON {
        var places: [String] = [], seen = Set<String>()
        func add(_ s: String) { if !s.isEmpty, seen.insert(s).inserted { places.append(s) } }
        for s in trip.stops {
            for p in [s.leg.from, s.leg.to] { for x in [p.name, p.code, p.address] { add(x) } }
            add(s.leg.name)
        }
        let days = Array(Set(trip.days.map(\.day))).sorted()
        return .obj(
            ("trip_days", .array(days.map { .string($0.iso) })),
            ("window", .obj(("from", .string(window.from.iso)), ("to", .string(window.before.iso)))),
            ("places", .array(places.prefix(24).map { .string($0) })),
            ("mail", .obj(
                ("date", .string(Day(m.at, zone).iso)),
                ("sender", .string(m.sender)),
                ("sender_name", .string(m.name)),
                ("subject", .string(m.subject)),
                ("text", .string(String(MailText.clean(FolderRead.fresh(m.text)).prefix(1500))))
            )),
            ("receipt", .obj(
                ("merchant", .string(m.name.isBlank ? m.sender : m.name)),
                ("place", .string("")),
                ("day", .string(Day(m.at, zone).iso)),
                ("amount", .string(Amounts.of(m.text).max { $0.value < $1.value }.map { "\($0.text) \($0.currency ?? "EUR")" } ?? ""))
            ))
        )
    }

    static func csv(_ items: [ExpenseItem]) -> String {
        let header = ["Day", "Merchant", "Amount", "Currency", "Paid with", "Source", "Status"]
        let rows = items.map { item -> [String] in
            var rounded = item.amount, src = item.amount
            NSDecimalRound(&rounded, &src, 2, .plain)
            let amtStr = String(format: "%.2f", NSDecimalNumber(decimal: rounded).doubleValue)
            return [
                item.day.iso, item.merchant, amtStr, item.currency, item.paidWith, item.sourceLabel,
                item.refund ? "Money back (not counted)" : item.needsCompare ? "Compare (\(item.otherAmount.isEmpty ? "check amount" : item.otherAmount))" : "Counted",
            ]
        }
        return Csv.format([header] + rows)
    }

    static func makeClaimPdf(folderName: String, items: [ExpenseItem], store: Store, today: Day = Day(.now, .current)) async throws -> (data: Data, lost: String) {
        var chosen: [(n: Int, paper: FolderMail)] = []
        var rowNumbers: [Int: String] = [:]
        var n = 0
        for item in items {
            if let file = item.file, file.kind != PaperFile.pass {
                n += 1
                rowNumbers[item.id] = "#\(n)"
                var p = FolderMail()
                p.subject = item.merchant.isBlank ? "Receipt #\(n)" : item.merchant
                p.at = item.entry.at
                p.paper = .shared
                p.file = file
                chosen.append((n, p))
            }
        }
        let totalsList = totals(items)
        let daysList = byDay(items)
        var lines: [String] = ["# \(folderName) - Expense claim", "", "Prepared with Caboose on \(today.long)."]
        if !totalsList.isEmpty {
            lines.append("")
            lines.append("## Totals by currency")
            lines.append("")
            lines.append("| Currency | Total |")
            lines.append("| --- | --- |")
            for t in totalsList { lines.append("| \(t.currency) | \(t.shown) |") }
        }
        let uncounted = items.count { $0.needsCompare }
        if uncounted > 0 {
            lines.append("")
            lines.append("\(uncounted) item(s) still marked Compare were not included in totals.")
        }
        if !daysList.isEmpty {
            lines.append("")
            lines.append("## Expenses")
            lines.append("")
            lines.append("| Day | Merchant | Amount | Paid with | Receipt |")
            lines.append("| --- | --- | --- | --- | --- |")
            for d in daysList {
                for item in d.items {
                    let receiptCol = rowNumbers[item.id] ?? MailText.header(item.sourceLabel)
                    lines.append("| \(d.day.iso) | \(MailText.header(item.merchant.isBlank ? "Expense" : item.merchant)) | \(item.shown) | \(MailText.header(item.paidWith)) | \(receiptCol) |")
                }
            }
        }
        return try await FolderPdf.make(name: "\(folderName) - Expense claim", markdown: lines.joined(separator: "\n"), chosen: chosen, store: store)
    }
}
