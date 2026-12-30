import Foundation

/// What a food or ride page shows, drawn from its entries and mails. Never steps, a return day, Track or the order number on the page.
nonisolated struct SpendSummary: Sendable {
    var kind: String
    var title: String
    /// "Mon 21 Dec, 17:32", or for a ride with two mail times "Mon 21 Dec, 08:12 to 08:31".
    var when: String
    /// "Lotus Kitchen, through Dashly" when another app sent the mail.
    var from: String
    var shop: String
    /// The app or company that sent the mail, by its name.
    var app: String
    var items: [(name: String, qty: Int, amount: String)]
    var routeFrom: String
    var routeTo: String
    var paid: String
    var method: String
    var receipt: String
    var receiptMailId: Int
    var orderNumber: String
    var day: Day
    var cents: Int
    var currency: String
    /// The receipt PDF that came with the mail, when there is one.
    var paper: FolderMail?
    /// All PDF papers linked to this ride/food purchase (e.g. passenger + fee invoices).
    var papers: [FolderMail] = []
    /// Optional ride/taxi breakdown extracted from attached PDFs and/or receipt mail (#464).
    var fare = ""
    var tip = ""
    var serviceFee = ""
    var tourId = ""
    var invoices: [RidePdf.Invoice] = []
    /// Empty when verified/paid; `"Check: paid?"` or `"Check: sums differ"` when incomplete or mismatched.
    var checkReason = ""
    var proofSource = ""

    static func shopOf(_ folder: Folder) -> String {
        // A receipt that names no item is kept under its shop alone.
        guard folder.name.contains(":") else { return folder.name == ShopName.unknown ? "" : folder.name }
        return ShopName.inName(folder.name)
    }

    static func currency(_ amount: String) -> String {
        let trimmed = amount.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        let u = trimmed.uppercased()
        if u.contains("INR") || trimmed.contains("₹") || u.range(of: #"\bRS\.?\s*\d"#, options: .regularExpression) != nil { return "INR" }
        if u.contains("GBP") || trimmed.contains("£") { return "GBP" }
        if u.contains("USD") || trimmed.contains("$") { return "USD" }
        if u.contains("EUR") || trimmed.contains("€") { return "EUR" }
        if u.contains("CHF") || u.contains("FR.") { return "CHF" }
        if let m = u.firstMatch(of: /\b([A-Z]{3})\b/), ShopMoney.codes.contains(String(m.1)) { return String(m.1) }
        return ""
    }

    static func build(folder: Folder, page: ShopPage, zone: TimeZone = .current) -> SpendSummary {
        let live = FolderPapers.counted(folder.mails, folder.entries).filter { !$0.gone }
        let mails = folder.mails.filter { $0.place == .inside && !$0.isPaper }.sorted { $0.at < $1.at }
        let shop = shopOf(folder)
        let first = mails.first
        let appName: String = {
            guard let m = first else { return shop }
            let n = m.name.trimmingCharacters(in: .whitespaces)
            return n.isEmpty || n.contains("@") ? ShopName.ofSender(m.sender) : n
        }()
        let items = live.filter { $0.kind == .item }.sorted { $0.id < $1.id }.map { (name: $0.words, qty: max(1, Int($0.label) ?? 1), amount: $0.value) }
        // The read keeps the delivery cost apart from the items; the page lists it after them.
        let delivery = live.last { $0.kind == .money && $0.label == "delivery" }.map { [(name: "Delivery", qty: 1, amount: $0.value)] } ?? []
        let to = live.last { $0.kind == .route && $0.label == "to" }?.value ?? ""
        let fromPlace = live.last { $0.kind == .route && $0.label == "from" }?.value ?? ""
        let title = FoodRides.title(kind: page.kind, items: items.map { ($0.name, $0.qty) }, to: to, shop: shop.isEmpty ? appName : shop)
        let start = first.map { Moment($0.at, zone) } ?? Moment(folder.created, zone)
        var when = "\(ActionRules.dayText(start.day)), \(ActionRules.timeText(start.minute))"
        if page.kind == Spend.ride, let last = mails.last, mails.count > 1 {
            let end = Moment(last.at, zone)
            if end.day == start.day, end.minute != start.minute { when += " to \(ActionRules.timeText(end.minute))" }
        }
        let shown = shop.isEmpty ? appName : shop
        let from = !shop.isEmpty && !appName.isEmpty && appName.lowercased() != shop.lowercased() ? "\(shop), through \(appName)" : shown
        let paidEntry = live.filter { $0.kind == .money && $0.label == "paid" }.max { $0.at < $1.at }
        let rideMeta = RidePdf.parseMeta(live)
        let invoices = RidePdf.parseInvoices(live)
        let fareEntry = live.last { $0.kind == .money && $0.label == "fare" }?.value ?? ""
        let tipEntry = live.last { $0.kind == .money && $0.label == "tip" }?.value ?? ""
        let feeEntry = live.last { $0.kind == .money && $0.label == "service_fee" }?.value ?? ""
        let tourId = rideMeta?.tourId.isEmpty == false ? rideMeta!.tourId : (live.last { $0.kind == .number && $0.label == "tour_id" }?.value ?? "")
        // Only a total the mail or verified linked PDF states counts; a sum of items would leave out fees and tips.
        let cents: Int = paidEntry.flatMap { ShopMoney.parseCents($0.value) } ?? rideMeta?.totalCents ?? -1
        let currency = [paidEntry?.value, rideMeta?.currency, items.first?.amount, fareEntry, feeEntry].compactMap { $0 }.map(Self.currency).first { !$0.isEmpty } ?? ""
        let receipt = mails.last.map { m in
            let t = Moment(m.at, zone)
            return "\(appName)'s mail, \(ActionRules.dayText(t.day)) \(ActionRules.timeText(t.minute))"
        } ?? ""
        let number = page.number.isEmpty ? (live.first { $0.kind == .number && $0.label == "order" }?.value ?? "") : page.number
        let papers = folder.mails.filter { $0.place == .inside && $0.isPaper && ($0.file?.kind == PaperFile.pdf || $0.subject.lowercased().hasSuffix(".pdf")) }
        let paper = papers.first
        let method = [paidEntry?.words.trimmingCharacters(in: .whitespaces) ?? "", rideMeta?.paymentMethod ?? ""]
            .map(BillMail.maskPaymentMethod)
            .first { !$0.isEmpty } ?? ""
        let proofSource = (!mails.isEmpty && !papers.isEmpty) ? "mail + PDF" : (!papers.isEmpty ? "PDF" : (!mails.isEmpty ? "mail" : ""))
        let checkReason = rideMeta?.checkReason ?? ""
        return SpendSummary(
            kind: page.kind, title: title, when: when, from: from, shop: shown, app: appName, items: items + delivery,
            routeFrom: fromPlace, routeTo: to,
            paid: paidEntry.map { let shown = ShopMoney.display($0.value); return currency.isEmpty && !shown.isEmpty ? "\(shown), \(BillTotals.noCoin)" : shown } ?? (cents >= 0 ? FoodRides.money(cents, currency) : ""),
            method: method,
            receipt: receipt, receiptMailId: mails.last?.id ?? 0, orderNumber: number,
            day: start.day, cents: cents, currency: currency, paper: paper,
            papers: papers,
            fare: fareEntry,
            tip: tipEntry,
            serviceFee: feeEntry,
            tourId: tourId,
            invoices: invoices,
            checkReason: checkReason,
            proofSource: proofSource
        )
    }

    var item: FoodRides.Item { FoodRides.Item(kind: kind, day: day, cents: cents, currency: currency) }

    /// "Pad Thai Box, Lotus Kitchen, Monday 21 December, 19 euros 13."
    var spoken: String {
        let money: String = {
            guard cents >= 0 else { return "" }
            let whole = cents / 100
            let unit = switch currency.uppercased() {
            case "EUR": whole == 1 ? "euro" : "euros"
            case "GBP": whole == 1 ? "pound" : "pounds"
            case "USD": whole == 1 ? "dollar" : "dollars"
            case "INR": whole == 1 ? "rupee" : "rupees"
            case "": BillTotals.noCoin
            default: currency
            }
            if currency.isEmpty { return cents % 100 == 0 ? ", \(whole), \(unit)" : ", \(whole).\(String(format: "%02d", cents % 100)), \(unit)" }
            return cents % 100 == 0 ? ", \(whole) \(unit)" : ", \(whole) \(unit) \(cents % 100)"
        }()
        return "\(title), \(shop), \(day.full.replacingOccurrences(of: " \(day.year)", with: ""))\(money)."
    }
}

extension Store {
    /// Kept order pages that are parcel orders: what Orders, All orders, Your turn and notices see.
    func parcelPages(parent: UUID? = nil) -> [(Folder, ShopPage)] { orderPages(parent: parent).filter { $0.1.isParcel } }

    /// Kept food and rides.
    func spendPages(parent: UUID? = nil) -> [(Folder, ShopPage)] { orderPages(parent: parent).filter { $0.1.isSpend } }

    func spendItems(parent: UUID? = nil) -> [(Folder, ShopPage, SpendSummary)] {
        spendPages(parent: parent).map { ($0.0, $0.1, SpendSummary.build(folder: $0.0, page: $0.1)) }
    }

    /// The marks, times, expected day and return time of a page, for `Spend.of`.
    static func spendFacts(_ f: Folder, zone: TimeZone) -> (marks: [String], times: [Moment], expected: Day?, returnDays: Int) {
        let live = FolderPapers.counted(f.mails, f.entries).filter { !$0.gone }
        let marks = live.filter { $0.kind == .spend }.map(\.value)
        let times = f.mails.filter { $0.place == .inside && !$0.isPaper && !$0.own }.map { Moment($0.at, zone) }
        let expected = live.filter { $0.kind == .expect }.compactMap { Day($0.due) ?? Day($0.value) }.max()
        let returnDays = live.filter { $0.kind == .returns && $0.label != "none" }.compactMap { Int($0.value) }.max() ?? 0
        return (marks, times, expected, returnDays)
    }

    /// Sets an order page's kind from its marks, the person's word and the structure checks. True when it became food or a ride.
    @discardableResult
    func settleSpend(_ f: Folder, zone: TimeZone = .current) -> Bool {
        guard let page = shopPage(for: f.id), page.isOrder else { return false }
        if page.sender.isEmpty, let m = f.mails.filter({ $0.place == .inside && !$0.isPaper }).min(by: { $0.at < $1.at }) {
            page.sender = Providers.domain(ShopGate.judged(m).sender).lowercased()
        }
        if page.kindBy == Spend.kept { return false }
        let word = page.kindBy == Spend.person ? page.kind
            : Spend.word(pages: shopPages.filter { $0.folderId != page.folderId }.map { Spend.Page(sender: $0.sender, kind: $0.kind, by: $0.kindBy, at: Int64(($0.kindAt ?? .distantPast).timeIntervalSince1970)) }, sender: page.sender)
        let facts = Self.spendFacts(f, zone: zone)
        let r = Spend.of(marks: facts.marks, times: facts.times, expected: facts.expected, returnDays: facts.returnDays, word: word)
        guard r.kind != page.kind else { return false }
        let was = page.kind
        page.kind = r.kind
        if page.kindBy != Spend.person { page.kindBy = r.why == "parcel" && was != Spend.order ? Spend.byParcel : "" }
        if r.kind != Spend.order { page.foundAt = nil }
        return r.kind != Spend.order
    }
}
