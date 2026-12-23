import Foundation

/// What one payment code holds.
nonisolated struct Payment: Codable, Equatable, Sendable {
    enum Kind: String, Codable { case epc, bezahlcode, swiss, payme, upi }
    var kind: Kind
    /// The contents of the code as they were.
    var text: String
    var payee: String?, account: String?, amount: String?, currency = "EUR", reference: String?, due: String?
    /// An account whose sum is wrong. It is never handed over.
    var wrong: String?
    /// Its reference passed its check, or it has none.
    var sound = true
    /// A sum stands in the code and its standard does not allow how it is written. The code asks for money that no card can name, so it is never handed over.
    var misread: Bool?
    /// Takes the sum as the code has it.
    mutating func take(_ sum: String?, _ read: (String) -> String?) {
        amount = sum.flatMap(read)
        misread = amount == nil && sum?.isBlank == false ? true : nil
    }

    /// Two codes beside each other that ask for the same.
    func same(_ p: Payment) -> Bool { account == p.account && amount == p.amount && currency == p.currency && BillCheck.bare(reference ?? "") == BillCheck.bare(p.reference ?? "") }
}

/// Reads the codes that bills carry, each by its own standard, and writes the European one. Everything else that is in a code is no payment:
/// one of the post, of an insurer, a web page.
nonisolated enum BillCode {
    static func read(_ text: String) -> Payment? {
        let lines = text.replacingOccurrences(of: "\r\n", with: "\n").split(separator: "\n", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
        return switch lines.first {
        case "BCD": epc(lines, text)
        case "SPC": swiss(lines, text)
        default: link(text.trimmingCharacters(in: .whitespacesAndNewlines))
        }
    }

    /// EPC069-12, versions 1 and 2.
    private static func epc(_ l: [String], _ text: String) -> Payment? {
        func line(_ i: Int) -> String? { i < l.count && !l[i].isEmpty ? l[i] : nil }
        guard ["001", "002"].contains(line(1)), line(3) == "SCT" else { return nil }
        var p = Payment(kind: .epc, text: text, payee: line(5))
        put(line(6), in: &p)
        if let a = line(7) {
            guard a.count > 3 else { return nil }
            p.currency = String(a.prefix(3)); p.take(String(a.dropFirst(3)), positive)
        }
        if let r = line(9) { p.reference = BillCheck.creditor(r); p.sound = p.reference != nil } else { p.reference = line(10) }
        return p
    }
    /// The Swiss QR-bill, version 2.
    private static func swiss(_ l: [String], _ text: String) -> Payment? {
        func line(_ i: Int) -> String? { i < l.count && !l[i].isEmpty ? l[i] : nil }
        guard line(1)?.hasPrefix("02") == true, line(2) == "1", let currency = line(19), ["CHF", "EUR"].contains(currency) else { return nil }
        var p = Payment(kind: .swiss, text: text, payee: line(5), currency: currency)
        put(line(3), in: &p)
        p.take(line(18), positive)
        switch line(27) {
        case "QRR": p.reference = line(28).flatMap(BillCheck.slip); p.sound = p.reference != nil
        case "SCOR": p.reference = line(28).flatMap(BillCheck.creditor); p.sound = p.reference != nil
        default: p.reference = line(29)
        }
        return p
    }
    private static func link(_ text: String) -> Payment? {
        guard !text.contains("\n"), let u = URLComponents(string: text), let query = u.percentEncodedQuery else { return nil }
        var all: [String: String] = [:]
        for part in query.split(separator: "&") {
            let p = part.split(separator: "=", maxSplits: 1).map { $0.replacingOccurrences(of: "+", with: " ").removingPercentEncoding?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "" }
            if p.count == 2, !p[1].isEmpty { all[p[0].uppercased()] = p[1] }
        }
        if u.scheme?.lowercased() == "upi", u.host?.lowercased() == "pay" {
            guard let pa = all["PA"]?.trimmingCharacters(in: .whitespacesAndNewlines), let pn = all["PN"]?.trimmingCharacters(in: .whitespacesAndNewlines), !pa.isEmpty, !pn.isEmpty else { return nil }
            if let cu = all["CU"]?.trimmingCharacters(in: .whitespacesAndNewlines), !cu.isEmpty, cu.uppercased() != "INR" { return nil }
            var amount: String?
            if let a = all["AM"]?.trimmingCharacters(in: .whitespacesAndNewlines), !a.isEmpty { guard let m = positive(a) else { return nil }; amount = m }
            let ref = all["TN"]?.isEmpty == false ? all["TN"] : all["TR"]
            var p = Payment(kind: .upi, text: text, payee: pn, amount: amount, currency: "INR", reference: ref?.isEmpty == false ? ref : nil)
            p.account = pa
            return p
        }
        if u.scheme?.lowercased() == "bank", u.host?.lowercased() == "singlepaymentsepa" {
            var p = Payment(kind: .bezahlcode, text: text, payee: all["NAME"], currency: all["CURRENCY"] ?? "EUR", reference: all["REASON"])
            p.take(all["AMOUNT"]) { positive($0.replacingOccurrences(of: ",", with: ".")) }
            put(all["IBAN"], in: &p)
            return p
        }
        // A bank may put its own name in front of the host, and nobody else may have it behind.
        guard u.scheme?.lowercased() == "https", let host = u.host?.lowercased(), host == "payme.sk" || host.hasSuffix(".payme.sk"), all["IBAN"] != nil else { return nil }
        var p = Payment(kind: .payme, text: text, payee: all["CN"], currency: all["CC"] ?? "EUR", reference: all["MSG"] ?? all["PI"])
        p.take(all["AM"], positive)
        if let d = all["DT"], d.count == 8, let n = Int(d) { p.due = BillCheck.day(n / 10_000, n / 100 % 100, n % 100) }
        put(all["IBAN"], in: &p)
        return p
    }
    private static func put(_ account: String?, in p: inout Payment) {
        guard let account else { return }
        p.account = BillCheck.account(account)
        if p.account == nil { p.wrong = BillCheck.bare(account) }
    }
    private static func positive(_ s: String) -> String? { BillCheck.cents(s).flatMap { $0 > 0 ? BillCheck.amount(cents: $0) : nil } }

    // MARK: Writing

    /// The European code for these fields. Nil when the standard has no place for them: only euros, an account with a right sum, and nothing that is cut.
    static func make(payee: String?, account: String?, amount: String?, currency: String, reference: String?) -> String? {
        guard currency == "EUR", let payee, !payee.isEmpty, payee.count <= 70, let account = account.flatMap(BillCheck.account) else { return nil }
        let words = reference ?? "", creditor = BillCheck.creditor(words)
        guard words.count <= 140, ![payee, words].contains(where: { $0.contains(where: \.isNewline) }) else { return nil }
        var sum = ""
        if let amount {
            guard let c = BillCheck.cents(amount), (1...99_999_999_999).contains(c) else { return nil }
            sum = "EUR" + BillCheck.amount(cents: c)
        }
        var l = ["BCD", "002", "1", "SCT", "", payee, account, sum, "", creditor ?? "", creditor == nil ? words : ""]
        while l.last?.isEmpty == true { l.removeLast() }
        let text = l.joined(separator: "\n")
        return text.utf8.count <= 331 ? text : nil
    }
    /// The code of the bill as it can be drawn again. The picture is written in UTF-8, so a code with other letters says that now.
    static func again(_ p: Payment) -> String? {
        guard [.epc, .swiss, .upi].contains(p.kind), p.account != nil, p.payee != nil, p.sound else { return nil }
        guard p.kind == .epc else { return p.text }
        var l = p.text.components(separatedBy: "\n")
        if l.count > 2 { l[2] = l[2].hasSuffix("\r") ? "1\r" : "1" }
        return l.joined(separator: "\n")
    }
    /// The public link of Slovak banks.
    static func payme(payee: String?, account: String?, amount: String?, reference: String?, due: String?) -> URL? {
        guard let payee, let account, account.hasPrefix("SK"), let amount else { return nil }
        var u = URLComponents(string: "https://payme.sk/2/p/PME")!
        u.queryItems = [("IBAN", account), ("AM", amount), ("CC", "EUR"), ("DT", due.map { $0.replacingOccurrences(of: "-", with: "") }), ("MSG", reference), ("CN", payee)].compactMap { n, v in v.map { URLQueryItem(name: n, value: $0) } }
        // A plus sign would be read as a gap.
        u.percentEncodedQuery = u.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        return u.url
    }
}
