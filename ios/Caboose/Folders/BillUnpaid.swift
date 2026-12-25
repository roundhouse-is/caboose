import Foundation

/// What a paper itself says against being paid (docs/design/bills-folder.md, "An invoice that you sent"): a paid sum of 0, a sum that is still
/// open, an if, or a payment for an earlier bill. A model may take each of these for a payment, so code looks before a bill is closed by its paper,
/// and the person is asked when one is there. The words are those of the languages that `BillSums` reads. The cases are under `unpaid` in
/// bills-side.json, which both apps are held to. Pure. The same as BillUnpaid.kt of the Android app.
nonisolated enum BillUnpaid {
    /// True when the paper `text` speaks against it that its bill of `amount` is paid. `words` are those that the model quoted for it, blank for none.
    /// `number` is that of the bill, and `receipt` is true for a paper that only says what was paid with it, whatever else is open.
    /// `mail` is true while the mail that brought the paper may still say that the sum was charged: then a sum that is due says nothing yet.
    static func against(_ text: String, _ words: String, amount: String = "", number: String = "", receipt: Bool = false, mail: Bool = false) -> Bool {
        let lines = lines(text), sum = BillTotals.cents(amount), all = sentences(lines)
        var said = of(all, words)
        if said.isEmpty { said = words.isBlank ? all.filter(pay.hit) : sentences([words]) }
        if open(lines, said, sum, receipt, mail) { return true }
        return !said.isEmpty && said.allSatisfy { s in
            if doubt.hit(s) { return true }
            if receipt { return false }
            let sums = BillSums.sums(s).map(abs)
            return older(s, number) || sum.map { !sums.isEmpty && !sums.contains($0) } == true
        }
    }

    /// True when `words` speak of a payment at all, and not only name the paper.
    static func speaks(_ words: String) -> Bool { pay.hit(words) }
    /// True when the `words` of `text` only say what holds if something is so, such as "if you have already paid".
    static func conditional(_ text: String, _ words: String) -> Bool { let l = quoted(text, words); return !l.isEmpty && l.allSatisfy(doubt.hit) }
    /// True when the `words` of `text` are about the payment of an earlier bill.
    static func earlier(_ text: String, _ words: String) -> Bool { let l = quoted(text, words); return !l.isEmpty && l.allSatisfy { older($0, "") } }

    private static func older(_ s: String, _ number: String) -> Bool {
        if last.hit(s) { return true }
        let own = BillJoin.key(number)
        if own.isEmpty { return false }
        return named.groups(s).compactMap { $0[1] }.contains { n in
            var n = n
            while let c = n.last, ".-/".contains(c) { n.removeLast() }
            // A day or a sum after the word is no number.
            guard n.count(where: \.isNumber) >= 3, BillSums.sums(n).isEmpty, !day.hit(n) else { return false }
            let k = BillJoin.key(n)
            return !k.contains(own) && !own.contains(k)
        }
    }

    private static func open(_ lines: [String], _ said: [String], _ sum: Int?, _ receipt: Bool, _ mail: Bool) -> Bool {
        func sums(_ label: Finder) -> [Int] { lines.indices.filter { !other.hit(lines[$0]) }.flatMap { i in label.places(lines[i]).compactMap { at(lines, i, $0) } } }
        let paid = sums(paid), left = sums(rest).last, due = sums(due).last
        if !paid.isEmpty, paid.allSatisfy({ $0 == 0 }) { return true }
        if receipt, let sum, paid.contains(sum) { return false }
        // A sum that is due and was paid too stands on many a paid invoice.
        if let left { return left > 0 }
        if mail, !said.contains(where: pay.hit) { return false }
        return due.map { d in d > 0 && !paid.contains(d) && !said.contains { BillSums.sums($0).contains(d) } } ?? false
    }
    /// The sum in cents that belongs to the label at `at` of line `i`: after it, before it, or alone on the next line.
    private static func at(_ lines: [String], _ i: Int, _ at: NSRange) -> Int? {
        let line = lines[i] as NSString, after = line.substring(from: at.upperBound), head = BillSums.sums(line.substring(to: at.location)).last
        if let next = BillSums.sums(after).first, after.prefix(while: { !$0.isNumber }).count(where: \.isLetter) <= most,
           !(head != nil && after.first { !$0.isWhitespace }.map { ",;.)".contains($0) } == true) { return next }
        if let head { return head }
        guard !after.contains(where: \.isNumber), i + 1 < lines.count, lines[i + 1].count(where: \.isLetter) <= 4 else { return nil }
        let next = BillSums.sums(lines[i + 1])
        return next.count == 1 ? next[0] : nil
    }

    private static func lines(_ text: String) -> [String] { text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty } }
    /// The sentences of `lines`. One that runs over a line break is one, and a row of a table ends with its line.
    private static func sentences(_ lines: [String]) -> [String] {
        var out: [String] = []
        for (i, l) in lines.enumerated() {
            if i > 0, let p = Optional(lines[i - 1]), let c = p.last, !".!?:".contains(c),
               l.first?.isLowercase == true || p.split(separator: " ").count(where: { $0.contains(where: \.isLetter) }) >= 3 && BillSums.sums(p).isEmpty { out[out.count - 1] += " " + l } else { out.append(l) }
        }
        return out.flatMap { l in
            let s = l as NSString
            var parts: [String] = [], from = 0
            for r in end.places(l) { parts.append(s.substring(with: NSRange(location: from, length: r.location - from))); from = r.upperBound }
            return parts + [s.substring(from: from)]
        }.map(plain).filter { !$0.isEmpty }
    }
    private static func plain(_ s: String) -> String { s.split(whereSeparator: \.isWhitespace).joined(separator: " ") }
    private static func bare(_ s: String) -> String { var s = s; while let c = s.last, ".!?".contains(c) { s.removeLast() }; return s }
    private static func of(_ all: [String], _ words: String) -> [String] {
        let w = bare(plain(words))
        if w.isEmpty { return [] }
        return all.filter { $0.range(of: w, options: .caseInsensitive) != nil || $0.count >= long && w.range(of: bare($0), options: .caseInsensitive) != nil }
    }
    private static func quoted(_ text: String, _ words: String) -> [String] { let l = of(sentences(lines(text)), words); return l.isEmpty ? sentences([words]) : l }

    private static let most = 12, long = 12
    /// The end of a sentence, and not the one of "17." or "No.".
    private static let end = Finder(#"(?<!(?:^|\D)\d{1,2})(?<!\b(?i:nr|no|inv|dr|st|ca|bzw))[.!?]\s+(?=[\p{Lu}\d€])"#)
    private static let day = Finder(#"^\d{1,4}[./-]\d{1,2}[./-]\d{1,4}$"#)
    private static func word(_ s: String) -> Finder { Finder("(?i)" + s) }
    /// What was paid.
    private static let paid = word(#"\b(amount|total|sum|already|previously) paid\b|(?<!be )(?<!not )(?<!if )\bpaid\b|\bpayments\b|\bpayment received\b|\bamount received\b|\b(gezahlt|bezahlt|beglichen)(e[nrs]?)?\b|\b(geleistete|erhaltene|bisherige|eingegangene)[nrs]? (zahlung|anzahlung|vorauszahlung|teilzahlung)(en)?\b|\bzahlung(en)? (erhalten|eingegangen)\b|\bzahlungen\b|\bzahlungseing[aäÄ]nge?\b|\bpay[eéÉ]e?s?\b|\br[eéÉ]gl[eéÉ]e?s?\b|\bvers[eéÉ]e?s?\b|\bpaiements? re[cçÇ]us?\b"#)
    /// What is still open.
    private static let rest = word(#"\b(outstanding|remaining|open|unpaid) (balance|amount|sum|total)\b|\b(amount|total|balance) (now |still )?(outstanding|owed|owing|remaining|unpaid)\b|\bbalance( due)?\b|\bstill (due|owed|open|to pay)\b|\bleft to pay\b|\boffene[nrsm]? (betrag|saldo|rest|restbetrag|forderung|posten|summe)|\bnoch (offen|ausstehend|zu (be)?zahlen)|^offen\b|\brestbetrag|\brestsumme|\brestzahlung|\brestschuld|\bausstehende[nrsm]? (betrag|saldo|summe|zahlung)|\breste ([aàÀ] payer|d[uûÛ])|\bsolde\b|\brestant d[uûÛ]"#)
    /// What the paper asks for, which one that was paid may name too.
    private static let due = word(#"\b(amount|total) (now )?(due|payable)\b|\bmontant d[uûÛ]\b"#)
    /// Of the bill before this one, of what comes after it, or a sum that the person has to their credit.
    private static let other = word(#"\bvorherig|\bvormonat|\bvorjahr|\balter saldo|\bsaldovortrag|\bprevious (balance|bill|invoice|amount)|\blast (bill|invoice|statement|month|period)|\bbrought forward|pr[eéÉ]c[eéÉ]dent|\bancien solde|\bnach (dieser|der) zahlung\b|\bafter this payment|\bapr[eèÈ]s ce|künftig|\bnächste|\bnext (bill|month|payment|instal)|\bprochain|\bcredit balance|\bguthaben"#)
    /// Words that speak of a payment, also of one that did not come.
    private static let pay = word(#"\bpaid\b|\bpayments? (was |were )?received|\byour payment\b|\bihre zahlung|\bvotre paiement|\breceived the payment|\bcharged\b|\bdebited\b|\b(gezahlt|bezahlt|beglichen|überwiesen|abgebucht|eingezogen)\b|\bzahlung (dankend )?(erhalten|eingegangen)|\bpay[eéÉ]e?s?\b|\br[eéÉ]gl[eéÉ]e?s?\b"#)
    private static let doubt = word(#"\b(if|unless|in case|should you|as soon as|once (you|we|your|paid)|you can|you could|you may|would you like)\b|\b(falls|wenn|sofern|sobald|sollten? (sie|ihre|die|der|das)|können sie|möchten sie|wünschen sie)\b|\b(si|s['\x{2019}]il|au cas o[uùÙ]|d[eèÈ]s que|vous pouvez)\b"#)
    private static let last = word(#"\b(last|previous|prior|earlier) (\p{L}+ )?(payment|bill|invoice|month|statement|balance)\b|\b(letzte|vorherige|vorige|frühere)[nrsm]? (\p{L}+ )?(zahlung|rechnung|abbuchung|abrechnung|monat)|\bvormonat|\bvorjahr|\b(dernier|derni[eèÈ]re) (paiement|facture)|\b(paiement|facture) pr[eéÉ]c[eéÉ]dente?"#)
    private static let named = word(#"\b(?:invoice|bill|rechnung|rechnungsnummer|facture)\b\s*(?:(?:number|nummer|no|nr|n°|id)\b\.?|n°|#)?\s*:?\s*([\p{L}\d][\p{L}\d./_-]*)"#)
}
