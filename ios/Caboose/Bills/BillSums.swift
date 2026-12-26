import Foundation

/// What the sums on a paper say of each other: which lines name a total, what was taken off or paid before, and whether each other sum is
/// explained by the one to pay. Pure. The same as BillSums.kt of the Android app, and both are held to bills-check.json.
nonisolated struct BillSums {
    private struct Sum { let at: Int, value: Int, signed: Int }
    private let lines: [String], each: [[Int]]
    /// The words of a sum: its line, or the line before it when it stands alone.
    private let words: [String]
    private let off: Set<Int>, all: [Sum], ends: [Sum]
    private var ranks: [Int?] = [], best: Int?, named: [Int] = []
    /// The totals of the first rank on the paper.
    private(set) var totals: Set<Int> = []
    /// The paper says that nothing is left to pay.
    private var settled = false
    private var taxes: Set<Int> = [], gross: Set<Int> = []
    /// Each sum at the words of a total, of the first rank on the paper.
    private var printed: Set<Int> = []

    init(_ lines: [String]) {
        let each = lines.map(Self.sums)
        self.lines = lines; self.each = each
        let words = lines.indices.map { i in i > 0 && each[i].count == 1 && each[i - 1].isEmpty && lines[i].count(where: \.isLetter) <= 4 ? "\(lines[i - 1]) \(lines[i])" : lines[i] }
        self.words = words
        let marked = Set(lines.indices.filter { !each[$0].isEmpty && Self.isOff(words[$0]) }), off = marked.subtracting(Self.parts(marked, words, each))
        self.off = off
        func last(_ i: Int) -> Sum { let v = each[i].last!; return Sum(at: i, value: abs(v), signed: off.contains(i) ? -abs(v) : v) }
        all = lines.indices.flatMap { i in off.contains(i) ? [last(i)] : each[i].map { Sum(at: i, value: abs($0), signed: $0) } }
        ends = lines.indices.filter { !each[$0].isEmpty }.map(last)
        let said = lines.indices.map { each[$0].isEmpty ? nil : rank(words[$0]) }
        gross = Set(lines.indices.filter { said[$0] != nil }.map(of))
        let part = all.filter { t in !off.contains(t.at) && t.value > 0 && Self.taxed.hit(words[t.at]) && gross.contains { t.value * 100 <= $0 * Self.mostTax } }.map(\.value)
        taxes = Set(part + [part.reduce(0, +)])
        ranks = lines.indices.map { said[$0] != nil && (net(of($0)) || tax($0)) ? nil : said[$0] }
        let total = lines.indices.filter { said[$0] != nil && last($0).value > 0 }, top = total.compactMap { said[$0] }.min()
        printed = Set(total.filter { said[$0] == top }.flatMap { each[$0].map(abs) })
        let some = lines.indices.filter { ranks[$0] != nil && last($0).value > 0 }
        best = some.compactMap { ranks[$0] }.min(); named = some.filter { ranks[$0] == best }
        totals = Set(named.map(of))
        settled = best != 0 && lines.indices.contains { ranks[$0] == 0 && last($0).value == 0 }
    }
    private func value(_ i: Int) -> Int { abs(each[i].last!) }
    private func of(_ i: Int) -> Int { Self.taxed.hit(lines[i]) ? each[i].map(abs).max()! : value(i) }

    /// The payments in part of `said` that this bill asks for: no word says that they are paid, and the lines above a total add up to it with them,
    /// such as the net sum of a month and its tax. A paper that names a smaller sum as what is left asks for that one.
    private static func parts(_ said: Set<Int>, _ words: [String], _ each: [[Int]]) -> Set<Int> {
        let open = said.filter { !paid.hit(words[$0]) }, rows = words.indices.filter { !each[$0].isEmpty }
        if open.isEmpty || rows.count > most { return [] }
        let sums = rows.map { i in let v = each[i].last!; return said.contains(i) && !open.contains(i) ? -abs(v) : v }
        let left = rows.map { rest.hit(words[$0]) || names[0].hit(words[$0]) }
        let rests = rows.indices.filter { r in left[r] && sums[r] > 0 && ![after, earlier, later].contains { $0.hit(words[rows[r]]) } }.map { sums[$0] }
        var out: Set<Int> = [], seen: Set<Int> = []
        var todo = rows.indices.filter { r in !said.contains(rows[r]) && !notTotal.hit(words[rows[r]]) && names.contains { $0.hit(words[rows[r]]) } }
        while !todo.isEmpty {
            let end = todo.removeFirst()
            guard seen.insert(end).inserted, !rests.contains(where: { $0 < sums[end] }) else { continue }
            for from in 0..<end {
                var s = 0
                for i in from..<end {
                    if left[i] { break }
                    s += sums[i]
                    if i > from, s == sums[end] { todo += Array(from...i); out.formUnion(rows[from...i].filter(open.contains)); break }
                }
            }
        }
        return out
    }
    /// True for the net sum of a total on the paper: one with the tax that stands there gives the total.
    func net(_ sum: Int) -> Bool { sum > 0 && taxes.contains { t in t > 0 && t * 100 <= sum * Self.mostRate && gross.contains { abs(sum + t - $0) <= 2 } } }
    /// True for a line with the tax of a total, also when it has a word of a total itself, such as "VAT amount".
    func tax(_ at: Int) -> Bool {
        !each[at].isEmpty && Self.taxed.hit(words[at]) && taxes.contains(of(at)) && all.contains { n in of(at) * 100 <= n.value * Self.mostRate && gross.contains { abs(n.value + of(at) - $0) <= 2 } }
    }
    /// True when the paper has a larger total than `sum` at such words, and `sum` is not what is left after something was taken off. The smaller one
    /// can be a sum before tax, whatever the words are.
    func smaller(_ sum: Int) -> Bool {
        printed.count > 1 && printed.contains { $0 > sum } && !left(sum) &&
            !all.contains { $0.value > 0 && ($0.signed < 0 || Self.cheaper.hit(words[$0.at]) && !Self.early.hit(words[$0.at])) && printed.contains(sum + $0.value) }
    }

    /// 0 for words that name what is to pay, 1 and 2 for a total, 3 for a rest of which nothing was taken off, or nil for a line that names no total.
    func rank(_ line: String) -> Int? {
        if Self.notTotal.hit(line) || Self.earlier.hit(line) || Self.later.hit(line) || Self.isOff(line) { return nil }
        if Self.rest.hit(line) { return Self.after.hit(line) ? nil : off.isEmpty ? 3 : 0 }
        return Self.names.firstIndex { $0.hit(line) }
    }

    /// What was taken off, without a payment of the bill before, and without a payment in part that is itself what `sum` asks for.
    private func taken(_ sum: Int) -> [Sum] {
        let old = Set(all.filter { !off.contains($0.at) && Self.earlier.hit(words[$0.at]) }.map(\.value)), first = named.first { of($0) == sum } ?? .max
        return all.filter { off.contains($0.at) && $0.value > 0 && !old.contains($0.value) && !($0.value == sum && $0.at < first && !Self.paid.hit(words[$0.at])) }
    }
    /// The sum that `o` was taken off of, when that leaves `sum`.
    private func whole(_ sum: Int, _ o: [Sum]) -> [Int] {
        (o.map { sum + $0.value } + [sum + o.reduce(0) { $0 + $1.value }]).filter { p in p > sum && all.contains { !off.contains($0.at) && $0.value == p } }
    }

    /// True when something was taken off and `sum` is what is left.
    private func left(_ sum: Int) -> Bool {
        let o = taken(sum)
        return !o.isEmpty && (!whole(sum, o).isEmpty || runs(sum).contains { $0.contains { off.contains($0.at) } })
    }

    /// True when something was paid or taken off already and `sum` is what stood there before that.
    func before(_ sum: Int) -> Bool {
        if settled { return true }
        let o = taken(sum)
        if o.isEmpty || left(sum) { return false }
        guard best == 0, let at = named.last(where: { of($0) == sum }) else { return true }
        return o.contains { $0.value == sum && $0.at > at } || (o.map { sum - $0.value } + [sum - o.reduce(0) { $0 + $1.value }]).contains { left in left > 0 && all.contains { $0.value == left } }
    }

    /// True when `sum` was paid already: nothing is left, the same sum stands after it as paid, or the two sums after it are what was given in cash
    /// and what came back.
    func paid(_ sum: Int) -> Bool {
        if settled { return true }
        guard let at = lines.indices.last(where: { ranks[$0] != nil && of($0) == sum }) else { return false }
        let after = all.filter { $0.at > at }
        return taken(sum).contains { $0.value == sum && $0.at > at } || zip(after, after.dropFirst()).contains { given, back in back.value > 0 && given.value - back.value == sum }
    }
    /// The paper names a sum as the one that is to pay, and not only as a total.
    var asks: Bool { best == 0 }

    /// Sums right after each other that give `sum`, before it first stands there or on its own line.
    private func runs(_ sum: Int) -> [ArraySlice<Sum>] {
        [all, ends].flatMap { l -> [ArraySlice<Sum>] in
            let first = l.firstIndex { $0.value == sum }
            var stops = l.indices.filter { l[$0].value == sum && ($0 == first || $0 > 0 && l[$0 - 1].at == l[$0].at) }
            if stops.isEmpty { stops = [l.count] }
            return stops.flatMap { end -> [ArraySlice<Sum>] in
                let low = first == nil || end == first ? 0 : l.firstIndex { $0.at == l[end].at }!
                return (low..<end).compactMap { from in
                    var s = 0
                    for i in from..<end { s += l[i].signed; if i > from, s == sum { return l[from...i] } }
                    return nil
                }
            }
        }
    }

    /// What speaks against `sum` as the only one to pay when nobody else read it: nil when each other sum is the same again, its net sum and tax, a
    /// part of it, or what was taken off. True when one of the others is called a total too.
    func open(_ sum: Int) -> Bool? {
        if settled { return true }
        var known: Set = [0, sum], todo = [sum]
        let o = taken(sum), both = o.reduce(0) { $0 + $1.value }
        func add(_ l: [Int]) { for v in l where known.insert(v).inserted { todo.append(v) } }
        // A payment of the bill before is no part of this one.
        for p in all where !off.contains(p.at) && Self.earlier.hit(words[p.at]) && off.contains(where: { value($0) == p.value }) { known.insert(p.value) }
        // The paper names it twice, as the total and as what is to pay: a smaller sum above both is one of its lines.
        let twice = lines.indices.filter { ranks[$0] != nil && ranks[$0] != 3 && of($0) == sum }
        if o.isEmpty, best == 0, twice.contains(where: { ranks[$0] == 0 }), twice.contains(where: { ranks[$0] != 0 }) { for l in all where l.at < twice[0] && l.value < sum && ranks[l.at] == nil { known.insert(l.value) } }
        if Set(all.map(\.value)).count > Self.most { return all.contains { !known.contains($0.value) && (ranks[$0.at] ?? 3) < 3 } }
        let taxes = all.filter { t in !off.contains(t.at) && t.value > 0 && (Self.taxed.hit(words[t.at]) || t.at > 0 && each[t.at - 1].isEmpty && Self.taxed.hit(lines[t.at - 1])) }
        while !todo.isEmpty {
            let k = todo.removeFirst()
            for r in runs(k) { add(r.map(\.value)) }
            for p in whole(k, o) { add([p] + (p == k + both ? o.map(\.value) : [p - k])) }
            for tax in taxes where tax.value * 100 <= k * Self.mostTax {
                if Self.within.hit(words[tax.at]) { add([tax.value]) }
                for a in all where !off.contains(a.at) && a.value > tax.value && abs(a.value + tax.value - k) <= 2 { add([a.value, tax.value]) }
            }
            // The price of one, on the line of its sum.
            for i in lines.indices where !off.contains(i) && ranks[i] == nil && each[i].count > 1 && value(i) == k { add(each[i].map(abs).filter { $0 > 0 && k % $0 == 0 }) }
        }
        let left = all.filter { !known.contains($0.value) }
        return left.isEmpty ? nil : left.contains { (ranks[$0.at] ?? 3) < 3 }
    }

    /// Where the words of a line with this rank stand.
    static func place(_ rank: Int, _ line: String) -> NSRange? { (rest.hit(line) ? rest : names[min(rank, 2)]).places(line).first }

    // MARK: Words

    private static let most = 200, mostTax = 22, mostRate = 28
    private static func word(_ s: String) -> Finder { Finder("(?i)" + s) }
    private static let names = [
        word(#"\bzahlbetrag|\bzahlungsbetrag|\bzu zahlen(de[rn]?)?\b|\boffene[rn]? (betrag|saldo|rest)|\bnoch offen|^offen\b|\bnachzahlung|\bnachforderung|\b(amount|total|balance) (now )?(due|payable|outstanding)\b|\bamount (to pay|owed)|\bnet [aàÀ] payer|\breste [aàÀ] payer|\bsolde\b"#),
        word(#"\brechnungsbetrag|\bgesamtbetrag|\bgesamtsumme|\bendbetrag|\bendsumme|\bbruttobetrag|\brechnungssumme|\b(invoice|grand) total\b|\btotal amount\b"#),
        word(#"\bsumme\b|\bgesamt\b|\btotal\b|\bbetrag\b|\bamount\b"#)
    ]
    private static let rest = word(#"\brestbetrag|\brestsumme|\brestzahlung|^rest\b|\bremaining (amount|balance)\b"#)
    /// What is left when this bill is paid.
    private static let after = word(#"\bnach (dieser|der|zahlung)\b|\bafter (this|payment)|\bapr[eèÈ]s\b"#)
    private static let notTotal = word(#"zwischensumme|sub-?total|\bnetto|\bnet\b(?! [aàÀ] payer)|\bsteuerbetrag|\bskonto|\bdiscount|\bmindest|sous-total|\b(ex|excl|excluding|without|before)\b\.? (vat|tax|gst)|\bohne (mwst|mehrwertsteuer|umsatzsteuer|ust|steuer)|\bexkl|\bzzgl|\bzuz[uüÜ]e?glich|^(?!.*\bttc\b).*\b(ht|hors taxes?)\b"#)
    /// Of the bill before this one.
    private static let earlier = word(#"\bvorherig|\bvorjahr|\bvormonat|\bletzte[rn]? (rechnung|abrechnung)|\balter saldo|\bsaldovortrag|\bprevious|\bprior\b|\blast (bill|invoice|statement|month|period)|\bbrought forward|pr[eéÉ]c[eéÉ]dent|\bancien solde"#)
    /// Of the time after it.
    private static let later = word(#"künftig|\bnächste|\bneue[rn]? (abschl|monat)|\bmonatliche[rn]? abschl|\bfuture\b|\bnext (bill|month|payment|instal)|\bprochain"#)
    private static let paid = word(#"abz[uüÜ]e?glich|\babzgl|\bless\b|\bminus\b|\b(bereits|schon) (\p{L}+ )?(ge|be|er|ab|ein|über|ver)|\b(gezahlte|bezahlte|erhaltene)|\bgeleistete[nrs]? (\p{L}+ )?(zahl|anzahl|abschl|vorausz|teilz)|\beingegangen|\bzahlungseingang|\balready|\bpayments? (received|made|to date)|(?<!be )(?<!not )(?<!if )\bpaid\b|\bd[eéÉ]j[aàÀ]|\bvers[eéÉ]e?s?\b|\bguthaben|\bcredit\b(?! card)|\bavoir\b"#)
    private static let part = word(#"anzahlung|abschl[aäÄ]g|vorauszahlung|teilzahlung|\bakonto|\bdown ?payment|\bprepayment|\badvance payment|\bdeposit\b|\bacompte"#)
    private static let cheaper = word(#"\bskonto|\bdiscount|\brabatt|\bnachlass|\bremise\b|\bescompte"#)
    /// Only for who pays early.
    private static let early = word(#"\bskonto|\bescompte"#)
    static let taxed = word(#"mwst|mehrwertsteuer|umsatzsteuer|\bust\b|\bsteuer|\bvat\b|\btax\b|\btva\b|\bnetto\b|\bnet\b|\bht\b"#)
    private static let within = word(#"\binkl|\bincl|\benthalten|\bdarin\b|\bdavon\b|\bdont\b"#)

    /// A line that says what was paid before or is taken off. A bill for a payment in part can name it at its total.
    private static func isOff(_ l: String) -> Bool {
        !cheaper.hit(l) && !later.hit(l) && !names[0].hit(l) && !rest.hit(l) && (paid.hit(l) || part.hit(l) && !names[1].hit(l))
    }

    // MARK: Money

    private static let sign = #"€|EUR|Euro|CHF|Fr\.|USD|AUD|NZD|INR|Rs\.?|₹|\$|GBP|£"#
    private static let money = try! NSRegularExpression(pattern: #"(?i)(?<![\d.,'])((?:"# + sign + #")\s?)?(\d{1,3}(?:[.,'\x{00A0}\x{202F} \x{2019}]\d{3})+[.,]\d{2}|\d{1,9}[.,]\d{2}|\d{1,9}(?=,-{1,2}|\s?(?:€|EUR\b|Euro\b|CHF\b)))(?![\d'])(?![.,]\d)(?:,-{1,2})?(\s?(?:"# + sign + "))?")
    private static let percent = Finder(#"^\s*%"#), day = Finder(#"^\d{1,2}\.(0[1-9]|1[0-2])$"#), dot = Finder(#"^\.(\s|$)"#)
    private static let minus = Finder(#"(^|\s)[-\x{2212}\x{2013}]\s?$"#), less = Finder(#"^\s?-(\s|$)"#)
    /// The sums of a line in cents as the Android app reads them (`Amounts`), one with a minus below zero.
    static func sums(_ line: String) -> [Int] {
        let l = line as NSString
        return money.matches(in: line, range: NSRange(location: 0, length: l.length)).compactMap { m in
            let raw = l.substring(with: m.range(at: 2)), rest = l.substring(from: m.range.upperBound), head = l.substring(to: m.range.location)
            if percent.hit(rest) { return nil }
            // "10.12." in a sentence is a day.
            if day.hit(raw), dot.hit(rest), m.range(at: 1).location == NSNotFound, m.range(at: 3).location == NSNotFound { return nil }
            let part = raw.count > 2 && ".,".contains(raw.dropLast(2).last!)
            guard let n = Int(raw.filter(\.isNumber)) else { return nil }
            return (part ? n : n * 100) * (minus.hit(head) || less.hit(rest) ? -1 : 1)
        }
    }
}
