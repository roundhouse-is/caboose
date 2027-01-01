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
    /// True when the paper asks for the next rate of a plan and not for its whole sum. What it names as due goes first, an offer to pay in rates
    /// asks for nothing, and a total that is made of the rate, such as one with a fee, is what is to pay.
    private(set) var plan = false
    private var rates: Set<String> = [], sooner: Set<String> = [], demoted: Set<String> = []
    private var promoted: [String: Int] = [:]

    init(_ lines: [String], behind: Bool = false) {
        let each = lines.map { Self.sums($0, behind: behind) }
        self.lines = lines; self.each = each
        let words = lines.indices.map { i in i > 0 && each[i].count == 1 && each[i - 1].isEmpty && lines[i].count(where: \.isLetter) <= 4 ? "\(lines[i - 1]) \(lines[i])" : lines[i] }
        self.words = words
        let marked = Set(lines.indices.filter { !each[$0].isEmpty && Self.isOff(words[$0]) }), off = marked.subtracting(Self.parts(marked, words, each))
        self.off = off
        func last(_ i: Int) -> Sum { let v = each[i].last!; return Sum(at: i, value: abs(v), signed: off.contains(i) ? -abs(v) : v) }
        all = lines.indices.flatMap { i in off.contains(i) ? [last(i)] : each[i].map { Sum(at: i, value: abs($0), signed: $0) } }
        ends = lines.indices.filter { !each[$0].isEmpty }.map(last)
        let monthly = lines.indices.filter { i in
            !each[i].isEmpty && !off.contains(i) && value(i) > 0 && Self.rate.hit(words[i]) && ![Self.notTotal, Self.earlier, Self.later, Self.offered].contains { $0.hit(words[i]) }
                && !(i > 0 && each[i - 1].isEmpty && Self.offered.hit(lines[i - 1]))
        }
        let others = monthly.isEmpty ? [] : lines.indices.filter { !monthly.contains($0) && !each[$0].isEmpty && value($0) > 0 && common(words[$0]) != nil }
        if let most = monthly.map(value).max(), let whole = others.map(value).max() {
            plan = !others.contains { common(words[$0]) == 0 } && !lines.contains(where: Self.reminds.hit) && whole >= 2 * most
                && !others.contains { o in runs(value(o)).contains { r in r.contains { monthly.contains($0.at) } } }
        }
        func texts(_ l: [Int]) -> Set<String> { Set(l.flatMap { words[$0] == lines[$0] ? [lines[$0]] : [words[$0], lines[$0 - 1]] }) }
        if plan || others.isEmpty { rates = texts(monthly) }
        // A later total made of a higher-ranked one and further lines (such as a reminder fee) replaces it.
        var eff: [Int?] = lines.indices.map { i in
            guard !each[i].isEmpty else { return nil }
            if rates.contains(lines[i]) || rates.contains(words[i]) { return plan ? 0 : 2 }
            return common(words[i])
        }
        var up: [Int: Int] = [:], down: Set<Int> = []
        for o in lines.indices {
            guard let r = eff[o], (1...2).contains(r), last(o).value > 0 else { continue }
            guard let run = runs(of(o)).first(where: { run in
                run.allSatisfy { $0.value > 0 && $0.at < o && !Self.later.hit(words[$0.at]) && !Self.rest.hit(words[$0.at]) && !Self.earlyIf.hit(words[$0.at]) && !Self.early.hit(words[$0.at]) } &&
                    run.contains { eff[$0.at].map { $0 < r } ?? false }
            }) else { continue }
            guard let top = run.compactMap({ eff[$0.at] }).filter({ $0 < r }).min() else { continue }
            eff[o] = top; up[o] = top
            for s in run where eff[s.at] != nil { eff[s.at] = nil; up.removeValue(forKey: s.at); down.insert(s.at) }
        }
        for (i, r) in up { for t in texts([i]) { promoted[t] = r } }
        demoted = texts(Array(down))
        let said = lines.indices.map { each[$0].isEmpty ? nil : rawRank(words[$0]) }
        gross = Set(lines.indices.filter { said[$0] != nil }.map(of))
        let part = all.filter { t in !off.contains(t.at) && t.value > 0 && Self.taxed.hit(words[t.at]) && gross.contains { t.value * 100 <= $0 * Self.mostTax } }.map(\.value)
        taxes = Set(part + [part.reduce(0, +)])
        let afterTax = lines.indices.map { said[$0] != nil && (net(of($0)) || tax($0)) ? nil : said[$0] }
        func otherTotals(_ i: Int) -> Set<Int> { Set(lines.indices.filter { j in j != i && words[j] != words[i] && afterTax[j].map { $0 < 3 } == true && last(j).value > 0 }.flatMap { each[$0].map(abs) }) }
        let earlySome = lines.indices.filter { afterTax[$0] != nil && last($0).value > 0 }
        let earlyBest = earlySome.compactMap { afterTax[$0] }.min()
        named = earlySome.filter { afterTax[$0] == earlyBest }
        sooner = texts(lines.indices.filter { i in afterTax[i] != nil && last(i).value > 0 && Self.earlyIf.hit(words[i]) && smallerIn(last(i).value, otherTotals(i).union([last(i).value])) })
        ranks = lines.indices.map { sooner.contains(words[$0]) ? nil : afterTax[$0] }
        let total = lines.indices.filter { said[$0] != nil && !sooner.contains(words[$0]) && last($0).value > 0 }, top = total.compactMap { said[$0] }.min()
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
    private func smallerIn(_ sum: Int, _ pool: Set<Int>) -> Bool {
        pool.count > 1 && pool.contains { $0 > sum } && !left(sum) &&
            !all.contains { $0.value > 0 && ($0.signed < 0 || Self.cheaper.hit(words[$0.at]) && !Self.early.hit(words[$0.at])) && pool.contains(sum + $0.value) }
    }
    /// True when the paper has a larger total than `sum` at such words, and `sum` is not what is left after something was taken off. The smaller one
    /// can be a sum before tax, whatever the words are.
    func smaller(_ sum: Int) -> Bool { smallerIn(sum, printed) }

    /// True when `line` names a smaller total that holds only when paid early.
    func early(_ line: String) -> Bool { sooner.contains(line) }

    private func rawRank(_ line: String) -> Int? {
        if let p = promoted[line] { return p }
        if demoted.contains(line) { return nil }
        return rates.contains(line) ? (plan ? 0 : 2) : common(line)
    }
    /// 0 for words that name what is to pay, 1 and 2 for a total, 3 for a rest of which nothing was taken off, or nil for a line that names no total.
    func rank(_ line: String) -> Int? { sooner.contains(line) ? nil : rawRank(line) }
    private func common(_ line: String) -> Int? {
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

    /// True when `sum` was paid already: nothing is left after it, the same sum stands after it as paid, or the two sums after it are what was given
    /// in cash and what came back. A bill that vanishes costs the person more than a paid one that is shown. So a reminder is never paid, nor is a
    /// payment for another month or a line to fill in, and where the paper asks for `sum` itself the payment has to say how it was made.
    func paid(_ sum: Int) -> Bool {
        guard let at = lines.indices.last(where: { ranks[$0] != nil && of($0) == sum }) else { return false }
        if settled, lines.indices.contains(where: { $0 > at && ranks[$0] == 0 && value($0) == 0 }) { return true }
        if lines.contains(where: Self.reminds.hit) { return false }
        let after = all.filter { $0.at > at }
        return taken(sum).contains { $0.value == sum && $0.at > at && !Self.form.hit(words[$0.at]) && !Self.elsewhen.hit(words[$0.at]) && !Self.earlier.hit(words[$0.at]) && (ranks[at] != 0 || Self.by.hit(words[$0.at])) }
            || zip(after, after.dropFirst()).contains { given, back in back.value > 0 && given.value - back.value == sum && Self.change.hit(words[back.at]) }
    }
    /// The paper names a sum as the one that is to pay, and not only as a total.
    var asks: Bool { best == 0 && !plan }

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
    static func place(_ rank: Int, _ line: String) -> NSRange? {
        if rest.hit(line) { return rest.places(line).first }
        return names[min(rank, 2)...].lazy.compactMap { $0.places(line).first }.first ?? rate.places(line).first
    }

    // MARK: Words

    private static let most = 200, mostTax = 22, mostRate = 28
    private static func word(_ s: String) -> Finder { Finder("(?i)" + s) }
    private static let names = [
        word(#"\bzahlbetrag|\bzahlungsbetrag|\bzu zahlen(de[rn]?)?\b|\boffene[rn]? (betrag|saldo|rest)|\bte betalen\b|\bstill (due|owed|open|to pay)\b|\bnoch offen|^offen\b|\bnachzahlung|\bnachforderung|\b(amount|total|balance) (now )?(due|payable|outstanding)\b|\bamount (to pay|owed)|\bnet [aàÀäÄ] payer|\breste [aàÀäÄ] payer|\bmontant [aàÀäÄ] payer(?! (apr[eèÈ]s|en cas)\b)|\bsolde\b"#),
        word(#"\brechnungsbetrag|\bgesamtbetrag|\bgesamtsumme|\bendbetrag|\bendsumme|\bbruttobetrag|\brechnungssumme|\b(invoice|grand) total\b|\btotal amount\b"#),
        word(#"\bsumme\b|\bgesamt\b|\btotal\b|\bbetrag\b|\bamount\b"#)
    ]
    /// One rate of a plan.
    private static let rate = word(#"\bmonatliche[rn]? rate\b|\bmonthly instal{1,2}ment\b|\bmensualit[eéÉ]\b"#)
    /// A rate that the person can choose, or one of a later time.
    private static let offered = word(#"\bab\b|m[öÖ]glich|\boption|\boder\b|\bor\b|wunsch|wahlweise|alternativ|verf[üÜ]gbar|\bavailable\b|\bpossible|\bfrom\b|\bif\b|\bou\b|\bd[èÈ]s\b|[aàÀ] partir|\bau choix\b|\bneue[rn]?\b|\bnew\b|\bnouvelle"#)
    private static let rest = word(#"\brestbetrag|\brestsumme|\brestzahlung|^rest\b|\bremaining (amount|balance)\b"#)
    private static let reminds = word(#"\bnot (yet )?(been )?paid\b|\bnoch nicht\b|\bpas encore\b|mahnung|erinnerung|\breminder\b|\boverdue\b|\bunpaid\b|\brappel\b|\brelance\b|\bimpay|\bherinnering|\baanmaning|\bp[aåÅ]minnelse"#)
    private static let form = word(#"_{2,}|\.{4,}|[☐□]|\btick\b|ankreuz|\bcocher\b| / .* / "#)
    private static let elsewhen = word(#"\b(für|for|pour) (\p{L}+ )?(jan|feb|f[eéÉ]v|mar|mär|apr|avr|mai\b|may\b|ju[nl]|juin|juil|aug|ao[uûÛ]t|sep|o[ck]t|nov|de[zc]|d[eéÉ]c)|\b(last|latest|previous|letzte[rn]?|vorige[rn]?|derni[eèÈ]re?) (\p{L}+ )?(payment|zahlung|paiement|versement|r[eéÉ]glement)"#)
    private static let by = word(#"karte|\bcard\b|\bcarte\b|\bvisa\b|mastercard|\bmaestro\b|\bpaypal\b|\bcash\b|\bbar\b|\besp[eèÈ]ces\b"#)
    private static let change = word(#"\bchange\b|r[uüÜ]e?ckgeld|wechselgeld|\bzur[uüÜ]e?ck\b|\brendu\b|\bmonnaie\b|\bwisselgeld|\bresto\b|\bcambio\b"#)
    /// What is left when this bill is paid.
    private static let after = word(#"\bnach (dieser|der|zahlung)\b|\bafter (this|payment)|\bapr[eèÈ]s\b"#)
    private static let notTotal = word(#"zwischensumme|sub-?total|\bnetto|\bnet\b(?! [aàÀäÄ] payer)|\bsteuerbetrag|\bskonto|\bdiscount|\bmindest|sous-total|\b(ex|excl|excluding|without|before)\b\.? (vat|tax|gst)|\bohne (mwst|mehrwertsteuer|umsatzsteuer|ust|steuer)|\bexkl|\bzzgl|\bzuz[uüÜ]e?glich|^(?!.*\bttc\b).*\b(ht|hors taxes?)\b"#)
    /// Words for a sum that holds only when paid early.
    private static let earlyIf = word(#"\bbei\s+(zahlung|[uüÜ]berweisung)\s+(bis|vor|innerhalb)\b|\bif\s+(paid|you\s+pay)\s+(by|before|within)\b|\bearly\s+payment\b"#)
    /// Of the bill before this one.
    private static let earlier = word(#"\bvorherig|\bvorjahr|\bvormonat|\bletzte[rn]? (rechnung|abrechnung)|\balter saldo|\bsaldovortrag|\bprevious|\bprior\b|\blast (bill|invoice|statement|month|period)|\bbrought forward|pr[eéÉ]c[eéÉ]dent|\bancien solde"#)
    /// Of the time after it.
    private static let later = word(#"künftig|\bnächste|\bneue[rn]? (abschl|monat)|\bmonatliche[rn]? abschl|\bfuture\b|\bnext (bill|month|payment|instal)|\bprochain"#)
    private static let paid = word(#"abz[uüÜ]e?glich|\babzgl|\bless\b|\bminus\b|\b(bereits|schon) (\p{L}+ )?(ge|be|er|ab|ein|über|ver)|\b(gezahlte|bezahlte|erhaltene)|\bgeleistete[nrs]? (\p{L}+ )?(zahl|anzahl|abschl|vorausz|teilz)|\beingegangen|\bzahlungseingang|\balready|\bpayments? (received|made|to date)|(?<!be )(?<!not )(?<!if )\bpaid\b|\bd[eéÉ]j[aàÀäÄ]|\bvers[eéÉ]e?s?\b|\bguthaben|\bcredit\b(?! card)|\bavoir\b|(?<!être )(?<!non )(?<!si )\bpay[éÉ]e?s? (par|en|le)\b"#)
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

    private static let minus = Finder(#"(^|\s)[-\x{2212}\x{2013}]\s?$"#), less = Finder(#"^\s?-(\s|$)"#)
    /// The sums of a line in cents, one with a minus below zero. With `behind` a gap in one parts two numbers, see `Priced.tail`.
    static func sums(_ line: String, behind: Bool = false) -> [Int] {
        let l = line as NSString
        return Amounts.of(line).compactMap { m in
            BillCheck.cents(behind ? m.tail ?? m.text : m.text).map { $0 * (minus.hit(l.substring(to: m.at.location)) || less.hit(l.substring(from: m.at.upperBound)) ? -1 : 1) }
        }
    }
}
