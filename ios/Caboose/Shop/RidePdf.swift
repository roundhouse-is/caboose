import Foundation
import PDFKit

/// Pure splitter, linker, and cent-exact verifier for multi-invoice ride/taxi PDFs (#464).
/// Zero model arithmetic: extracts invoice headers, Tour/Fahrt IDs, VAT rates, fare/tip/fee sums,
/// and masked payment methods directly from PDF page text, links pages by shared ID, verifies
/// combined totals against the receipt email to the cent, and bundles PDFs for expense claims.
nonisolated enum RidePdf {
    enum Status: String, Codable, Equatable, Sendable {
        case verified
        case checkUnpaid
        case checkSumMismatch
    }

    struct Invoice: Codable, Equatable, Sendable, Identifiable {
        var pageIndices: [Int]
        var role: String // "passenger", "fee", or "invoice"
        var issuer: String
        var number: String
        var tourId: String
        var vatRate: String
        var fareCents: Int?
        var tipCents: Int?
        var feeCents: Int?
        var totalCents: Int?
        var currency: String
        var paymentMethod: String

        var id: String { "\(role)-\(number)-\(pageIndices.first ?? 0)" }

        var title: String {
            switch role {
            case "passenger": "Passenger invoice"
            case "fee": "Service fee invoice"
            default: "Invoice"
            }
        }
    }

    struct Meta: Codable, Equatable, Sendable {
        var tourId: String = ""
        var status: Status = .checkUnpaid
        var checkReason: String = ""
        var paymentMethod: String = ""
        var totalCents: Int? = nil
        var currency: String = ""
    }

    struct LinkedRide: Equatable, Sendable {
        var invoices: [Invoice]
        var tourId: String
        var fareCents: Int?
        var tipCents: Int?
        var feeCents: Int?
        var totalCents: Int?
        var currency: String
        var paymentMethod: String
        var status: Status
        var checkReason: String
        var matchedById: Bool
    }

    static let invoiceEntryLabel = "tax_invoice"
    static let linkEntryLabel = "ride_link"

    /// Extracts plain text of each page from a PDF on-device using `PDFKit`.
    static func pdfPages(_ data: Data) -> [String] {
        guard let doc = PDFDocument(data: data), doc.pageCount > 0 else { return [] }
        return (0..<doc.pageCount).map { doc.page(at: $0)?.string ?? "" }
    }

    /// Merges multiple PDF documents into one bundled PDF for expense-claim sharing.
    static func bundlePdfs(_ datas: [Data]) -> Data? {
        guard !datas.isEmpty else { return nil }
        let merged = PDFDocument()
        var outIndex = 0
        for data in datas {
            guard let doc = PDFDocument(data: data) else { continue }
            for i in 0..<doc.pageCount {
                guard let page = doc.page(at: i) else { continue }
                merged.insert(page, at: outIndex)
                outIndex += 1
            }
        }
        return outIndex > 0 ? merged.dataRepresentation().map { PdfMetadata.strip($0, keepTitle: false) } : nil
    }

    /// Splits a PDF into separate PDFs by 0-based page index groups.
    static func splitPdf(_ data: Data, groups: [[Int]]) -> [Data] {
        guard let doc = PDFDocument(data: data) else { return [] }
        return groups.compactMap { indices in
            let sub = PDFDocument()
            var out = 0
            for idx in indices where idx >= 0 && idx < doc.pageCount {
                if let page = doc.page(at: idx) {
                    sub.insert(page, at: out)
                    out += 1
                }
            }
            return out > 0 ? sub.dataRepresentation().map { PdfMetadata.strip($0, keepTitle: false) } : nil
        }
    }

    /// Splits pages by invoice header/number change, links by Tour/Fahrt ID, verifies sums to the cent,
    /// and inherits printed payment method across linked invoices.
    static func analyze(
        pages: [String],
        mailTotalCents: Int? = nil,
        mailCurrency: String = "",
        mailMethod: String = ""
    ) -> LinkedRide? {
        let nonEmpty = pages.enumerated().filter { !$0.element.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        guard !nonEmpty.isEmpty else { return nil }

        var rawInvoices: [Invoice] = []
        for (idx, text) in nonEmpty {
            let parsed = parsePage(index: idx, text: text)
            let isFeeHeader = feeHeaderRegex.hit(text)
            if var last = rawInvoices.last {
                let numberChanged = !parsed.number.isEmpty && !last.number.isEmpty && parsed.number.caseInsensitiveCompare(last.number) != .orderedSame
                let roleChanged = isFeeHeader && last.role != "fee"
                let newHeader = !last.number.isEmpty && parsed.number.isEmpty && isFeeHeader
                if numberChanged || roleChanged || newHeader {
                    rawInvoices.append(parsed)
                } else {
                    last.pageIndices.append(idx)
                    if last.number.isEmpty { last.number = parsed.number }
                    if last.tourId.isEmpty { last.tourId = parsed.tourId }
                    if last.vatRate.isEmpty { last.vatRate = parsed.vatRate }
                    if last.fareCents == nil { last.fareCents = parsed.fareCents }
                    if last.tipCents == nil { last.tipCents = parsed.tipCents }
                    if last.feeCents == nil { last.feeCents = parsed.feeCents }
                    if last.totalCents == nil { last.totalCents = parsed.totalCents }
                    if last.currency.isEmpty { last.currency = parsed.currency }
                    if last.paymentMethod.isEmpty { last.paymentMethod = parsed.paymentMethod }
                    rawInvoices[rawInvoices.count - 1] = last
                }
            } else {
                rawInvoices.append(parsed)
            }
        }

        // Only treat PDF as a structured ride/taxi invoice if at least one invoice has an amount, tour ID, or invoice number.
        guard rawInvoices.contains(where: { $0.totalCents != nil || !$0.tourId.isEmpty || !$0.number.isEmpty }) else {
            return nil
        }

        let tourIds = Set(rawInvoices.map { $0.tourId.uppercased() }.filter { !$0.isEmpty })
        let sharedTourId = tourIds.count == 1 ? (rawInvoices.first { !$0.tourId.isEmpty }?.tourId ?? "") : ""
        let matchedById = rawInvoices.count >= 2 && tourIds.count == 1

        // Currency resolution: never default silently to EUR.
        let currency = ([mailCurrency] + rawInvoices.map(\.currency))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() }
            .first { !$0.isEmpty } ?? ""

        // Payment method inherited across linked invoices and receipt email, masked to last 4 digits.
        let inheritedMethod = ([BillMail.maskPaymentMethod(mailMethod)] + rawInvoices.map(\.paymentMethod))
            .first { !$0.isEmpty } ?? ""

        // Sum invoices only when every invoice provides a stated total.
        let invoiceTotals = rawInvoices.compactMap(\.totalCents)
        let pdfTotal: Int? = invoiceTotals.count == rawInvoices.count && !invoiceTotals.isEmpty
            ? invoiceTotals.reduce(0, +)
            : nil

        let fareCents = rawInvoices.compactMap(\.fareCents).reduce(into: Optional<Int>.none) { acc, v in acc = (acc ?? 0) + v }
        let tipCents = rawInvoices.compactMap(\.tipCents).reduce(into: Optional<Int>.none) { acc, v in acc = (acc ?? 0) + v }
        let feeCents = rawInvoices.compactMap(\.feeCents).reduce(into: Optional<Int>.none) { acc, v in acc = (acc ?? 0) + v }

        let status: Status
        let checkReason: String
        let effectiveTotal: Int?
        if let mailTotalCents, let pdfTotal {
            if pdfTotal == mailTotalCents && (tourIds.count <= 1) {
                if inheritedMethod.isEmpty {
                    status = .checkUnpaid
                    checkReason = "Check: paid?"
                } else {
                    status = .verified
                    checkReason = ""
                }
                effectiveTotal = mailTotalCents
            } else {
                status = .checkSumMismatch
                checkReason = "Check: sums differ"
                effectiveTotal = mailTotalCents
            }
        } else if let mailTotalCents {
            status = inheritedMethod.isEmpty ? .checkUnpaid : .verified
            checkReason = inheritedMethod.isEmpty ? "Check: paid?" : ""
            effectiveTotal = mailTotalCents
        } else if let pdfTotal {
            // Page 1 alone without mail receipt or printed payment method stays in Check state.
            if inheritedMethod.isEmpty || (rawInvoices.count == 1 && rawInvoices[0].role == "passenger" && rawInvoices[0].paymentMethod.isEmpty) {
                status = .checkUnpaid
                checkReason = "Check: paid?"
            } else {
                status = .verified
                checkReason = ""
            }
            effectiveTotal = pdfTotal
        } else {
            status = .checkUnpaid
            checkReason = "Check: paid?"
            effectiveTotal = nil
        }

        // Propagate inherited method and currency onto linked invoices when verified.
        let finalized = rawInvoices.map { inv -> Invoice in
            var copy = inv
            if copy.currency.isEmpty { copy.currency = currency }
            if status == .verified, copy.paymentMethod.isEmpty, !inheritedMethod.isEmpty {
                copy.paymentMethod = inheritedMethod
            }
            return copy
        }

        return LinkedRide(
            invoices: finalized,
            tourId: sharedTourId.isEmpty ? (rawInvoices.first { !$0.tourId.isEmpty }?.tourId ?? "") : sharedTourId,
            fareCents: fareCents,
            tipCents: tipCents,
            feeCents: feeCents,
            totalCents: effectiveTotal,
            currency: currency,
            paymentMethod: status == .verified ? inheritedMethod : (rawInvoices.first { !$0.paymentMethod.isEmpty }?.paymentMethod ?? BillMail.maskPaymentMethod(mailMethod)),
            status: status,
            checkReason: checkReason,
            matchedById: matchedById
        )
    }

    static func parsePage(index: Int, text: String) -> Invoice {
        let lines = text.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        let isFee = feeHeaderRegex.hit(text)
        let isPassenger = passengerHeaderRegex.hit(text) || (!isFee && (text.localizedCaseInsensitiveContains("fahrt") || text.localizedCaseInsensitiveContains("trinkgeld") || text.localizedCaseInsensitiveContains("tip")))
        let role = isFee ? "fee" : (isPassenger ? "passenger" : "invoice")

        let number = firstCapture(invoiceNoRegex, in: text)
        let tourId = firstCapture(tourIdRegex, in: text).uppercased()
        let vatRaw = firstCapture(vatRegex, in: text)
        let vatRate = vatRaw.isEmpty ? "" : "\(vatRaw.replacingOccurrences(of: ",", with: "."))%"

        let issuer = extractIssuer(lines: lines)
        let method = BillMail.readPaymentMethod(text)

        var fareCents: Int?
        var tipCents: Int?
        var feeCents: Int?
        var totalCents: Int?
        var currency = ""

        for line in lines {
            if currency.isEmpty {
                let c = SpendSummary.currency(line)
                if !c.isEmpty { currency = c }
            }
            if let amt = lastAmount(in: line) {
                let low = line.lowercased()
                if totalLineRegex.hit(line) {
                    totalCents = amt.cents
                    if !amt.currency.isEmpty { currency = amt.currency }
                } else if tipLineRegex.hit(line) {
                    tipCents = amt.cents
                    if !amt.currency.isEmpty { currency = amt.currency }
                } else if feeLineRegex.hit(line), !low.contains("gesamt") && !low.contains("total") {
                    feeCents = amt.cents
                    if !amt.currency.isEmpty { currency = amt.currency }
                } else if fareLineRegex.hit(line) {
                    fareCents = amt.cents
                    if !amt.currency.isEmpty { currency = amt.currency }
                }
            }
        }
        if totalCents == nil {
            if isFee, let feeCents {
                totalCents = feeCents
            } else if let fare = fareCents {
                totalCents = fare + (tipCents ?? 0)
            }
        }
        if isFee, feeCents == nil, let totalCents {
            feeCents = totalCents
        }
        return Invoice(
            pageIndices: [index],
            role: role,
            issuer: issuer,
            number: number,
            tourId: tourId,
            vatRate: vatRate,
            fareCents: fareCents,
            tipCents: tipCents,
            feeCents: feeCents,
            totalCents: totalCents,
            currency: currency,
            paymentMethod: method
        )
    }

    /// Structured folder entries for a linked ride PDF (no `.bill` entries so nothing leaks into `Your bills`).
    static func entries(from linked: LinkedRide, mailId: Int, at: Date) -> [FolderEntry] {
        var out: [FolderEntry] = []
        let cur = linked.currency
        func fmt(_ cents: Int) -> String {
            let s = BillJoin.plain(cents)
            return cur.isEmpty ? s : "\(s) \(cur)"
        }
        if let fare = linked.fareCents {
            out.append(FolderEntry(kind: .money, label: "fare", words: "Fare", value: fmt(fare), quote: fmt(fare), mail: mailId, at: at))
        }
        if let tip = linked.tipCents, tip > 0 {
            out.append(FolderEntry(kind: .money, label: "tip", words: "Tip", value: fmt(tip), quote: fmt(tip), mail: mailId, at: at))
        }
        if let fee = linked.feeCents, fee > 0 {
            out.append(FolderEntry(kind: .money, label: "service_fee", words: "Service fee", value: fmt(fee), quote: fmt(fee), mail: mailId, at: at))
        }
        if !linked.tourId.isEmpty {
            out.append(FolderEntry(kind: .number, label: "tour_id", value: linked.tourId, quote: linked.tourId, mail: mailId, at: at))
        }
        let enc = JSONEncoder()
        for inv in linked.invoices {
            let plan = (try? enc.encode(inv)).flatMap { String(data: $0, encoding: .utf8) }
            out.append(FolderEntry(kind: .invoice, label: invoiceEntryLabel, words: inv.title, value: inv.number, quote: inv.issuer, mail: mailId, at: at, plan: plan))
        }
        let meta = Meta(
            tourId: linked.tourId,
            status: linked.status,
            checkReason: linked.checkReason,
            paymentMethod: linked.paymentMethod,
            totalCents: linked.totalCents,
            currency: linked.currency
        )
        let metaPlan = (try? enc.encode(meta)).flatMap { String(data: $0, encoding: .utf8) }
        out.append(FolderEntry(kind: .invoice, label: linkEntryLabel, words: linked.status.rawValue, value: linked.checkReason, quote: linked.tourId, mail: mailId, at: at, plan: metaPlan))
        return out
    }

    static func parseInvoices(_ entries: [FolderEntry]) -> [Invoice] {
        let dec = JSONDecoder()
        return entries.filter { !$0.gone && $0.kind == .invoice && $0.label == invoiceEntryLabel }
            .compactMap { $0.plan.flatMap { $0.data(using: .utf8) }.flatMap { try? dec.decode(Invoice.self, from: $0) } }
    }

    static func parseMeta(_ entries: [FolderEntry]) -> Meta? {
        let dec = JSONDecoder()
        return entries.last { !$0.gone && $0.kind == .invoice && $0.label == linkEntryLabel }
            .flatMap { $0.plan.flatMap { $0.data(using: .utf8) }.flatMap { try? dec.decode(Meta.self, from: $0) } }
    }

    static func looksLikeRidePdf(_ text: String) -> Bool {
        tourIdRegex.hit(text) || feeHeaderRegex.hit(text) || passengerHeaderRegex.hit(text)
    }

    private static func extractIssuer(lines: [String]) -> String {
        for (i, line) in lines.enumerated() {
            let low = line.lowercased()
            if low.contains("leistungserbringer") || low.contains("rechnungssteller") || low.contains("issuer") {
                if let colon = line.firstIndex(of: ":") {
                    let tail = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
                    if !tail.isEmpty { return tail }
                }
                if i + 1 < lines.count { return lines[i + 1] }
            }
        }
        return lines.first { line in
            let low = line.lowercased()
            return low.contains("gmbh") || low.contains("ag") || low.contains("ltd") || low.contains("inc") || low.contains("ug") || low.contains("taxi")
        } ?? lines.first ?? ""
    }

    private static func lastAmount(in line: String) -> (cents: Int, currency: String)? {
        guard let m = line.matches(of: /(?:€|£|\$|₹|EUR|USD|GBP|CHF|INR)?\s*\d{1,3}(?:[.,]\d{3})*[.,]\d{2}\s*(?:€|£|\$|₹|EUR|USD|GBP|CHF|INR)?/).last else {
            return nil
        }
        let raw = String(m.output).trimmingCharacters(in: .whitespaces)
        guard let cents = ShopMoney.parseCents(raw) else { return nil }
        return (cents, SpendSummary.currency(raw))
    }

    private static func firstCapture(_ finder: Finder, in text: String) -> String {
        for groups in finder.groups(text) {
            for g in groups.dropFirst() {
                if let g, !g.trimmingCharacters(in: .whitespaces).isEmpty {
                    return g.trimmingCharacters(in: .whitespaces)
                }
            }
        }
        return ""
    }

    private static let feeHeaderRegex = Finder(#"(?im)\b(rechnung\s+f[uü]r\s+(?:die\s+)?geb[uü]hr(?:en)?|service\s+fee\s+invoice|vermittlergeb[uü]hr|platform\s+fee\s+invoice|booking\s+fee\s+invoice)\b|^[ \t]*service[ \t]+fee[ \t]*$"#)
    private static let passengerHeaderRegex = Finder(#"(?i)\b(bef[oö]rderung(?:srechnung)?|passenger\s+invoice|fahrpreisrechnung|fahrtrechnung|leistungserbringer)\b"#)
    private static let invoiceNoRegex = Finder(#"(?i)\b(?:rechnungs?(?:-?nr\.?|nummer)|invoice\s*(?:no\.?|number|#)|inv\.?)\s*[:#]?\s*([A-Z0-9][A-Z0-9/_-]{2,24})"#)
    private static let tourIdRegex = Finder(#"(?i)\b(?:tour|fahrt|trip|ride)[\s_-]*(?:id|nr\.?|no\.?|nummer)\s*[:#]?\s*([A-Z0-9][A-Z0-9-]{3,20})"#)
    private static let vatRegex = Finder(#"(?i)(\d{1,2}(?:[.,]\d)?)\s*%\s*(?:mwst|ust|vat)|(?:mwst|ust|vat)[^\n\d]{0,12}(\d{1,2}(?:[.,]\d)?)\s*%"#)
    private static let totalLineRegex = Finder(#"(?i)\b(f[aä]lliger\s+gesamtbetrag|gesamtbetrag|gesamtsumme|brutto(?:betrag)?|total(?:\s+due)?|amount\s+due|zahlung\s+mit)\b"#)
    private static let tipLineRegex = Finder(#"(?i)\b(trinkgeld|tip)\b"#)
    private static let feeLineRegex = Finder(#"(?i)\b(service\s+fee|servicegeb[uü]hr|vermittlungsgeb[uü]hr|booking\s+fee|geb[uü]hr(?:en)?|fee)\b"#)
    private static let fareLineRegex = Finder(#"(?i)\b(fahrpreis|bef[oö]rderung|ride\s+fare|fare|subtotal|zwischensumme)\b"#)
}
