package app.caboose.bills

/**
 * What the sums on a paper say of each other: which lines name a total, what was taken off or paid before, and whether each other sum is
 * explained by the one to pay. [each] holds the sums of each of the [lines] in cents, one with a minus below zero. Pure. The cases are in
 * bills-check.json, and the iPhone has the same in BillSums.swift.
 */
internal class BillSums(private val lines: List<String>, private val each: List<List<Long>>) {
    private class Sum(val at: Int, val value: Long, val signed: Long)
    /** The words of a sum: its line, or the line before it when it stands alone. */
    private val words = lines.indices.map { i -> if (i > 0 && each[i].size == 1 && each[i - 1].isEmpty() && lines[i].count(Char::isLetter) <= 4) "${lines[i - 1]} ${lines[i]}" else lines[i] }
    private val off = lines.indices.filter { each[it].isNotEmpty() && isOff(words[it]) }.let { l -> l - parts(l) }
    private val all = lines.indices.flatMap { i -> if (i in off) listOf(last(i)) else each[i].map { Sum(i, Math.abs(it), it) } }
    private val ends = lines.indices.filter { each[it].isNotEmpty() }.map(::last)
    private fun last(i: Int) = each[i].last().let { v -> Sum(i, Math.abs(v), if (i in off) -Math.abs(v) else v) }

    /**
     * The payments in part of [said] that this bill asks for: no word says that they are paid, and the lines above a total add up to it with them,
     * such as the net sum of a month and its tax. A paper that names a smaller sum as what is left asks for that one.
     */
    private fun parts(said: List<Int>): Set<Int> {
        val open = said.filter { !PAID.containsMatchIn(words[it]) }.toSet(); if (open.isEmpty()) return emptySet()
        val rows = lines.indices.filter { each[it].isNotEmpty() }; if (rows.size > MOST) return emptySet()
        val sums = rows.map { i -> Math.abs(each[i].last()).let { if (i in said && i !in open) -it else if (each[i].last() < 0) -it else it } }
        val left = rows.map { REST.containsMatchIn(words[it]) || TOTALS[0].containsMatchIn(words[it]) }
        val rests = rows.indices.filter { left[it] && sums[it] > 0 && listOf(AFTER, BEFORE, LATER).none { w -> w.containsMatchIn(words[rows[it]]) } }.map { sums[it] }
        val out = mutableSetOf<Int>(); val seen = mutableSetOf<Int>()
        val todo = ArrayDeque(rows.indices.filter { r -> rows[r] !in said && !NOT_TOTAL.containsMatchIn(words[rows[r]]) && TOTALS.any { it.containsMatchIn(words[rows[r]]) } })
        while (todo.isNotEmpty()) {
            val end = todo.removeFirst(); if (!seen.add(end) || rests.any { it < sums[end] }) continue
            for (from in 0 until end) { var s = 0L
                for (i in from until end) { if (left[i]) break; s += sums[i]; if (i > from && s == sums[end]) { (from..i).forEach { todo += it; if (rows[it] in open) out += rows[it] }; break } } }
        }
        return out
    }

    /** 0 for words that name what is to pay, 1 and 2 for a total, 3 for a rest of which nothing was taken off, or null for a line that names no total. */
    fun rank(line: String): Int? = if (line in sooner) null else rawRank(line)
    private fun common(line: String): Int? = when {
        NOT_TOTAL.containsMatchIn(line) || BEFORE.containsMatchIn(line) || LATER.containsMatchIn(line) || isOff(line) -> null
        REST.containsMatchIn(line) -> if (AFTER.containsMatchIn(line)) null else if (off.isNotEmpty()) 0 else 3
        else -> TOTALS.indexOfFirst { it.containsMatchIn(line) }.takeIf { it >= 0 }
    }
    private val monthly = lines.indices.filter { i -> each[i].isNotEmpty() && i !in off && last(i).value > 0 && RATE.containsMatchIn(words[i]) &&
        listOf(NOT_TOTAL, BEFORE, LATER, OFFERED).none { it.containsMatchIn(words[i]) } && !(i > 0 && each[i - 1].isEmpty() && OFFERED.containsMatchIn(lines[i - 1])) }
    private val others = if (monthly.isEmpty()) emptyList() else lines.indices.filter { it !in monthly && each[it].isNotEmpty() && last(it).value > 0 && common(words[it]) != null }
    /**
     * True when the paper asks for the next rate of a plan and not for its whole sum. What it names as due goes first, an offer to pay in rates
     * asks for nothing, and a total that is made of the rate, such as one with a fee, is what is to pay.
     */
    val plan: Boolean = monthly.isNotEmpty() && others.isNotEmpty() && others.none { common(words[it]) == 0 } && lines.none { REMINDS.containsMatchIn(it) } &&
        others.maxOf { last(it).value } >= 2 * monthly.maxOf { last(it).value } && others.none { o -> runs(last(o).value).any { r -> r.any { it.at in monthly } } }
    private fun texts(l: Iterable<Int>): Set<String> = l.flatMap { i -> if (words[i] == lines[i]) listOf(lines[i]) else listOf(words[i], lines[i - 1]) }.toSet()
    private val rates: Set<String> = if (plan || others.isEmpty()) texts(monthly) else emptySet()
    /** A later total made of a higher-ranked one and further lines (such as a reminder fee) replaces it. */
    private val promoted: Map<String, Int>
    private val demoted: Set<String>
    init {
        val eff = lines.indices.map { i -> if (each[i].isEmpty()) null else if (lines[i] in rates || words[i] in rates) (if (plan) 0 else 2) else common(words[i]) }.toMutableList()
        val up = mutableMapOf<Int, Int>(); val down = mutableSetOf<Int>()
        for (o in lines.indices) {
            val r = eff[o]?.takeIf { it in 1..2 } ?: continue
            if (last(o).value <= 0) continue
            val run = runs(of(o)).firstOrNull { run ->
                run.all { it.value > 0 && it.at < o && !LATER.containsMatchIn(words[it.at]) && !REST.containsMatchIn(words[it.at]) && !EARLY_IF.containsMatchIn(words[it.at]) && !EARLY.containsMatchIn(words[it.at]) } &&
                    run.any { eff[it.at]?.let { er -> er < r } == true }
            } ?: continue
            val top = run.mapNotNull { eff[it.at] }.filter { it < r }.minOrNull() ?: continue
            eff[o] = top; up[o] = top
            for (s in run) if (eff[s.at] != null) { eff[s.at] = null; up.remove(s.at); down += s.at }
        }
        promoted = buildMap { for ((i, r) in up) for (t in texts(listOf(i))) put(t, r) }
        demoted = texts(down)
    }
    private fun rawRank(line: String): Int? = promoted[line] ?: if (line in demoted) null else if (line in rates) (if (plan) 0 else 2) else common(line)
    private val said = lines.indices.map { if (each[it].isEmpty()) null else rawRank(words[it]) }
    private val gross = lines.indices.filter { said[it] != null }.map(::of).toSet()
    private val taxes = all.filter { t -> t.at !in off && t.value > 0 && TAXED.containsMatchIn(words[t.at]) && gross.any { t.value * 100 <= it * MOST_TAX } }.map { it.value }.let { l -> (l + l.sum()).distinct() }
    /** True for the net sum of a total on the paper: one with the tax that stands there gives the total. */
    fun net(sum: Long): Boolean = sum > 0 && taxes.any { t -> t > 0 && t * 100 <= sum * MOST_RATE && gross.any { Math.abs(sum + t - it) <= 2 } }
    /** True for a line with the tax of a total, also when it has a word of a total itself, such as "VAT amount". */
    fun tax(at: Int): Boolean = each[at].isNotEmpty() && TAXED.containsMatchIn(words[at]) && of(at) in taxes && all.any { n -> of(at) * 100 <= n.value * MOST_RATE && gross.any { Math.abs(n.value + of(at) - it) <= 2 } }
    private val afterTax = lines.indices.map { i -> said[i].takeUnless { it != null && (net(of(i)) || tax(i)) } }
    private fun otherTotals(i: Int): Set<Long> = lines.indices.filter { j -> j != i && words[j] != words[i] && afterTax[j] != null && afterTax[j]!! < 3 && last(j).value > 0 }.flatMap { j -> each[j].map(Math::abs) }.toSet()
    private val earlyNamed = lines.indices.filter { afterTax[it] != null && last(it).value > 0 }.let { l -> val b = l.minOfOrNull { afterTax[it]!! }; l.filter { afterTax[it] == b } }
    private val sooner = texts(lines.indices.filter { i -> afterTax[i] != null && last(i).value > 0 && EARLY_IF.containsMatchIn(words[i]) && smallerIn(last(i).value, otherTotals(i) + last(i).value, earlyNamed) })
    private val ranks = lines.indices.map { i -> afterTax[i].takeUnless { words[i] in sooner } }
    /** Each sum at the words of a total, of the first rank on the paper. */
    private val printed = lines.indices.filter { said[it] != null && words[it] !in sooner && last(it).value > 0 }.let { l -> l.filter { i -> said[i] == l.minOf { said[it]!! } } }.flatMap { i -> each[i].map(Math::abs) }.toSet()

    private fun smallerIn(sum: Long, pool: Set<Long>, from: List<Int> = named): Boolean = pool.any { it > sum } && pool.size > 1 && !left(sum, from) &&
        all.none { l -> l.value > 0 && (l.signed < 0 || CHEAPER.containsMatchIn(words[l.at]) && !EARLY.containsMatchIn(words[l.at])) && sum + l.value in pool }

    /**
     * True when the paper has a larger total than [sum] at such words, and [sum] is not what is left after something was taken off. The smaller
     * one can be a sum before tax, whatever the words are.
     */
    fun smaller(sum: Long): Boolean = smallerIn(sum, printed)
    private val best = lines.indices.filter { ranks[it] != null && last(it).value > 0 }.minOfOrNull { ranks[it]!! }
    private val named = lines.indices.filter { ranks[it] != null && ranks[it] == best && last(it).value > 0 }
    private fun of(i: Int) = if (TAXED.containsMatchIn(lines[i])) each[i].maxOf(Math::abs) else last(i).value
    /** The totals of the first rank on the paper. */
    val totals: Set<Long> = named.map(::of).toSet()
    /** The paper says that nothing is left to pay. */
    private val settled = best != 0 && lines.indices.any { ranks[it] == 0 && last(it).value == 0L }

    /** What was taken off, without a payment of the bill before, and without a payment in part that is itself what [sum] asks for. */
    private fun taken(sum: Long, from: List<Int> = named): List<Sum> {
        val old = all.filter { it.at !in off && BEFORE.containsMatchIn(words[it.at]) }.map { it.value }; val first = from.firstOrNull { of(it) == sum } ?: Int.MAX_VALUE
        return off.map(::last).filter { it.value > 0 && it.value !in old && !(it.value == sum && it.at < first && !PAID.containsMatchIn(words[it.at])) }
    }
    /** The sum that [o] was taken off of, when that leaves [sum]. */
    private fun whole(sum: Long, o: List<Sum>) = (o.map { sum + it.value } + (sum + o.sumOf { it.value })).filter { p -> p > sum && all.any { it.at !in off && it.value == p } }

    /** True when something was taken off and [sum] is what is left. */
    private fun left(sum: Long, from: List<Int> = named): Boolean = taken(sum, from).let { o -> o.isNotEmpty() && (whole(sum, o).isNotEmpty() || runs(sum).any { r -> r.any { it.at in off } }) }

    /** True when something was paid or taken off already and [sum] is what stood there before that. */
    fun before(sum: Long): Boolean {
        if (settled) return true
        val o = taken(sum); if (o.isEmpty() || left(sum)) return false
        if (best != 0 || sum !in totals) return true
        val at = named.last { of(it) == sum }
        return o.any { it.value == sum && it.at > at } || (o.map { sum - it.value } + (sum - o.sumOf { it.value })).any { left -> left > 0 && all.any { it.value == left } }
    }

    /**
     * True when [sum] was paid already: nothing is left after it, the same sum stands after it as paid, or the two sums after it are what was given
     * in cash and what came back. A bill that vanishes costs the person more than a paid one that is shown. So a reminder is never paid, nor is a
     * payment for another month or a line to fill in, and where the paper asks for [sum] itself the payment has to say how it was made.
     */
    fun paid(sum: Long): Boolean {
        val at = lines.indices.lastOrNull { ranks[it] != null && of(it) == sum } ?: return false
        if (settled && lines.indices.any { it > at && ranks[it] == 0 && last(it).value == 0L }) return true
        if (lines.any { REMINDS.containsMatchIn(it) }) return false
        return taken(sum).any { it.value == sum && it.at > at && !FORM.containsMatchIn(words[it.at]) && !ELSEWHEN.containsMatchIn(words[it.at]) && !BEFORE.containsMatchIn(words[it.at]) && (ranks[at] != 0 || BY.containsMatchIn(words[it.at])) } ||
            all.filter { it.at > at }.zipWithNext().any { (given, back) -> back.value > 0 && given.value - back.value == sum && CHANGE.containsMatchIn(words[back.at]) }
    }
    /** The paper names a sum as the one that is to pay, and not only as a total. */
    val asks: Boolean get() = best == 0 && !plan
    /** True when [line] names a smaller total that holds only when paid early. */
    fun early(line: String): Boolean = line in sooner

    /** Sums right after each other that give [sum], before it first stands there or on its own line. */
    private fun runs(sum: Long): List<List<Sum>> = listOf(all, ends).flatMap { l ->
        val first = l.indexOfFirst { it.value == sum }; val stops = l.indices.filter { l[it].value == sum && (it == first || it > 0 && l[it - 1].at == l[it].at) }.ifEmpty { listOf(l.size) }
        stops.flatMap { end -> val low = if (end == first || first < 0) 0 else l.indexOfFirst { it.at == l[end].at }
            (low until end).mapNotNull { from -> var s = 0L; (from until end).firstOrNull { i -> s += l[i].signed; i > from && s == sum }?.let { l.subList(from, it + 1) } } }
    }

    /**
     * What speaks against [sum] as the only one to pay when nobody else read it: null when each other sum is the same again, its net sum and
     * tax, a part of it, or what was taken off. True when one of the others is called a total too.
     */
    fun open(sum: Long): Boolean? {
        if (settled) return true
        val known = mutableSetOf(0L, sum); val todo = ArrayDeque(listOf(sum)); val o = taken(sum)
        fun add(l: List<Long>) = l.forEach { if (known.add(it)) todo += it }
        // A payment of the bill before is no part of this one.
        for (p in all) if (p.at !in off && BEFORE.containsMatchIn(words[p.at]) && off.any { last(it).value == p.value }) known += p.value
        // The paper names it twice, as the total and as what is to pay: a smaller sum above both is one of its lines.
        val twice = lines.indices.filter { ranks[it] != null && ranks[it] != 3 && of(it) == sum }
        if (o.isEmpty() && best == 0 && twice.any { ranks[it] == 0 } && twice.any { ranks[it] != 0 }) for (l in all) if (l.at < twice.first() && l.value < sum && ranks[l.at] == null) known += l.value
        if (all.distinctBy { it.value }.size > MOST) return all.any { it.value !in known && (ranks[it.at] ?: 3) < 3 }
        while (todo.isNotEmpty()) {
            val k = todo.removeFirst()
            runs(k).forEach { r -> add(r.map { it.value }) }
            whole(k, o).forEach { p -> add(listOf(p) + if (p == k + o.sumOf { it.value }) o.map { it.value } else listOf(p - k)) }
            for (tax in all) if (tax.at !in off && tax.value > 0 && tax.value * 100 <= k * MOST_TAX && (TAXED.containsMatchIn(words[tax.at]) || tax.at > 0 && each[tax.at - 1].isEmpty() && TAXED.containsMatchIn(lines[tax.at - 1]))) {
                if (WITHIN.containsMatchIn(words[tax.at])) add(listOf(tax.value))
                all.filter { it.at !in off && it.value > tax.value && Math.abs(it.value + tax.value - k) <= 2 }.forEach { add(listOf(it.value, tax.value)) }
            }
            // The price of one, on the line of its sum.
            for (i in lines.indices) if (i !in off && ranks[i] == null && each[i].size > 1 && last(i).value == k) add(each[i].map(Math::abs).filter { it > 0 && k % it == 0L })
        }
        val left = all.filter { it.value !in known }
        return if (left.isEmpty()) null else left.any { (ranks[it.at] ?: 3) < 3 }
    }

    private companion object {
        const val MOST = 200; const val MOST_TAX = 22; const val MOST_RATE = 28
        /** The edge of a word, spelled out: Android and the JVM do not agree whether a word can start with "Ü". */
        const val EDGE = "(?:(?<![\\p{L}\\d])(?=[\\p{L}\\d])|(?<=[\\p{L}\\d])(?![\\p{L}\\d]))"
        fun r(s: String) = Regex(s.replace("\\b", EDGE), RegexOption.IGNORE_CASE)
        val TOTALS = listOf(
            r("\\bzahlbetrag|\\bzahlungsbetrag|\\bzu zahlen(de[rn]?)?\\b|\\boffene[rn]? (betrag|saldo|rest)|\\bte betalen\\b|\\bstill (due|owed|open|to pay)\\b|\\bnoch offen|^offen\\b|\\bnachzahlung|\\bnachforderung|\\b(amount|total|balance) (now )?(due|payable|outstanding)\\b|\\bamount (to pay|owed)|\\bnet [aàÀäÄ] payer|\\breste [aàÀäÄ] payer|\\bmontant [aàÀäÄ] payer(?! (apr[eèÈ]s|en cas)\\b)|\\bsolde\\b"),
            r("\\brechnungsbetrag|\\bgesamtbetrag|\\bgesamtsumme|\\bendbetrag|\\bendsumme|\\bbruttobetrag|\\brechnungssumme|\\b(invoice|grand) total\\b|\\btotal amount\\b"),
            r("\\bsumme\\b|\\bgesamt\\b|\\btotal\\b|\\bbetrag\\b|\\bamount\\b"),
        )
        /** One rate of a plan. */
        val RATE = r("\\bmonatliche[rn]? rate\\b|\\bmonthly instal{1,2}ment\\b|\\bmensualit[eéÉ]\\b")
        /** A rate that the person can choose, or one of a later time. */
        val OFFERED = r("\\bab\\b|m[öÖ]glich|\\boption|\\boder\\b|\\bor\\b|wunsch|wahlweise|alternativ|verf[üÜ]gbar|\\bavailable\\b|\\bpossible|\\bfrom\\b|\\bif\\b|\\bou\\b|\\bd[èÈ]s\\b|[aàÀ] partir|\\bau choix\\b|\\bneue[rn]?\\b|\\bnew\\b|\\bnouvelle")
        val REST = r("\\brestbetrag|\\brestsumme|\\brestzahlung|^rest\\b|\\bremaining (amount|balance)\\b")
        /** What is left when this bill is paid. */
        val AFTER = r("\\bnach (dieser|der|zahlung)\\b|\\bafter (this|payment)|\\bapr[eèÈ]s\\b")
        val NOT_TOTAL = r("zwischensumme|sub-?total|\\bnetto|\\bnet\\b(?! [aàÀäÄ] payer)|\\bsteuerbetrag|\\bskonto|\\bdiscount|\\bmindest|sous-total|\\b(ex|excl|excluding|without|before)\\b\\.? (vat|tax|gst)|\\bohne (mwst|mehrwertsteuer|umsatzsteuer|ust|steuer)|\\bexkl|\\bzzgl|\\bzuz[uüÜ]e?glich|^(?!.*\\bttc\\b).*\\b(ht|hors taxes?)\\b")
        /** Words for a sum that holds only when paid early. */
        val EARLY_IF = r("\\bbei\\s+(zahlung|[uüÜ]berweisung)\\s+(bis|vor|innerhalb)\\b|\\bif\\s+(paid|you\\s+pay)\\s+(by|before|within)\\b|\\bearly\\s+payment\\b")
        /** Of the bill before this one. */
        val BEFORE = r("\\bvorherig|\\bvorjahr|\\bvormonat|\\bletzte[rn]? (rechnung|abrechnung)|\\balter saldo|\\bsaldovortrag|\\bprevious|\\bprior\\b|\\blast (bill|invoice|statement|month|period)|\\bbrought forward|pr[eéÉ]c[eéÉ]dent|\\bancien solde")
        /** Of the time after it. */
        val LATER = r("künftig|\\bnächste|\\bneue[rn]? (abschl|monat)|\\bmonatliche[rn]? abschl|\\bfuture\\b|\\bnext (bill|month|payment|instal)|\\bprochain")
        val PAID = r("abz[uüÜ]e?glich|\\babzgl|\\bless\\b|\\bminus\\b|\\b(bereits|schon) (\\p{L}+ )?(ge|be|er|ab|ein|über|ver)|\\b(gezahlte|bezahlte|erhaltene)|\\bgeleistete[nrs]? (\\p{L}+ )?(zahl|anzahl|abschl|vorausz|teilz)|\\beingegangen|\\bzahlungseingang|\\balready|\\bpayments? (received|made|to date)|(?<!be )(?<!not )(?<!if )\\bpaid\\b|\\bd[eéÉ]j[aàÀäÄ]|\\bvers[eéÉ]e?s?\\b|\\bguthaben|\\bcredit\\b(?! card)|\\bavoir\\b|(?<!être )(?<!non )(?<!si )\\bpay[éÉ]e?s? (par|en|le)\\b")
        val PART = r("anzahlung|abschl[aäÄ]g|vorauszahlung|teilzahlung|\\bakonto|\\bdown ?payment|\\bprepayment|\\badvance payment|\\bdeposit\\b|\\bacompte")
        val REMINDS = r("\\bnot (yet )?(been )?paid\\b|\\bnoch nicht\\b|\\bpas encore\\b|mahnung|erinnerung|\\breminder\\b|\\boverdue\\b|\\bunpaid\\b|\\brappel\\b|\\brelance\\b|\\bimpay|\\bherinnering|\\baanmaning|\\bp[aåÅ]minnelse")
        val FORM = r("_{2,}|\\.{4,}|[☐□]|\\btick\\b|ankreuz|\\bcocher\\b| / .* / ")
        val ELSEWHEN = r("\\b(für|for|pour) (\\p{L}+ )?(jan|feb|f[eéÉ]v|mar|mär|apr|avr|mai\\b|may\\b|ju[nl]|juin|juil|aug|ao[uûÛ]t|sep|o[ck]t|nov|de[zc]|d[eéÉ]c)|\\b(last|latest|previous|letzte[rn]?|vorige[rn]?|derni[eèÈ]re?) (\\p{L}+ )?(payment|zahlung|paiement|versement|r[eéÉ]glement)")
        val BY = r("karte|\\bcard\\b|\\bcarte\\b|\\bvisa\\b|mastercard|\\bmaestro\\b|\\bpaypal\\b|\\bcash\\b|\\bbar\\b|\\besp[eèÈ]ces\\b")
        val CHANGE = r("\\bchange\\b|r[uüÜ]e?ckgeld|wechselgeld|\\bzur[uüÜ]e?ck\\b|\\brendu\\b|\\bmonnaie\\b|\\bwisselgeld|\\bresto\\b|\\bcambio\\b")
        val CHEAPER = r("\\bskonto|\\bdiscount|\\brabatt|\\bnachlass|\\bremise\\b|\\bescompte")
        /** Only for who pays early. */
        val EARLY = r("\\bskonto|\\bescompte")
        val TAXED = r("mwst|mehrwertsteuer|umsatzsteuer|\\bust\\b|\\bsteuer|\\bvat\\b|\\btax\\b|\\btva\\b|\\bnetto\\b|\\bnet\\b|\\bht\\b")
        val WITHIN = r("\\binkl|\\bincl|\\benthalten|\\bdarin\\b|\\bdavon\\b|\\bdont\\b")

        /** A line that says what was paid before or is taken off. A bill for a payment in part can name it at its total. */
        fun isOff(l: String): Boolean = !CHEAPER.containsMatchIn(l) && !LATER.containsMatchIn(l) && !TOTALS[0].containsMatchIn(l) && !REST.containsMatchIn(l) &&
            (PAID.containsMatchIn(l) || PART.containsMatchIn(l) && !TOTALS[1].containsMatchIn(l))
    }
}
