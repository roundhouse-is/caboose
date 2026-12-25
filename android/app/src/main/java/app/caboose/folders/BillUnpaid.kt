package app.caboose.folders

import app.caboose.bills.BillRead

/**
 * What a paper itself says against being paid (docs/design/bills-folder.md, "An invoice that you sent"): a paid sum of 0, a sum that is still
 * open, an if, or a payment for an earlier bill. A model may take each of these for a payment, so code looks before a bill is closed by its paper,
 * and the person is asked when one is there. The words are those of the languages that [app.caboose.bills.BillSums] reads. The cases are under
 * `unpaid` in bills-side.json, which both apps are held to. Pure.
 */
object BillUnpaid {
    /**
     * True when the paper [text] speaks against it that its bill of [amount] is paid. [words] are those that the model quoted for it, blank for none.
     * [number] is that of the bill, and [receipt] is true for a paper that only says what was paid with it, whatever else is open.
     * [mail] is true while the mail that brought the paper may still say that the sum was charged: then a sum that is due says nothing yet.
     */
    fun against(text: String, words: String, amount: String = "", number: String = "", receipt: Boolean = false, mail: Boolean = false): Boolean {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }; val sum = BillTotals.cents(amount)
        val said = sentences(lines).let { all -> of(all, words).ifEmpty { if (words.isBlank()) all.filter(PAY::containsMatchIn) else sentences(listOf(words)) } }
        return open(lines, said, sum, receipt, mail) || said.isNotEmpty() && said.all { s -> iffy(s) || !receipt && (older(s, number) || sum != null && BillRead.cents(s).let { it.isNotEmpty() && sum !in it.map(Math::abs) }) }
    }

    /** True when [words] speak of a payment at all, and not only name the paper. */
    fun speaks(words: String): Boolean = PAY.containsMatchIn(words)
    /** True when the [words] of [text] only say what holds if something is so, such as "if you have already paid". */
    fun conditional(text: String, words: String): Boolean = quoted(text, words).let { l -> l.isNotEmpty() && l.all(::iffy) }
    /** True when the [words] of [text] are about the payment of an earlier bill. */
    fun earlier(text: String, words: String): Boolean = quoted(text, words).let { l -> l.isNotEmpty() && l.all { older(it, "") } }

    private fun iffy(s: String) = IF.containsMatchIn(s)
    private fun older(s: String, number: String): Boolean = LAST.containsMatchIn(s) || BillJoin.key(number).let { own ->
        // A day or a sum after the word is no number.
        own.isNotEmpty() && NUMBER.findAll(s).map { it.groupValues[1].trimEnd('.', '-', '/') }.filter { n -> n.count(Char::isDigit) >= 3 && BillRead.cents(n).isEmpty() && !DAY.matches(n) }.map(BillJoin::key).any { own !in it && it !in own }
    }

    private fun open(lines: List<String>, said: List<String>, sum: Long?, receipt: Boolean, mail: Boolean): Boolean {
        fun sums(label: Regex) = lines.indices.filter { !OTHER.containsMatchIn(lines[it]) }.flatMap { i -> label.findAll(lines[i]).mapNotNull { at(lines, i, it.range) } }
        val paid = sums(PAID); val left = sums(OPEN).lastOrNull(); val due = sums(DUE).lastOrNull()
        if (paid.isNotEmpty() && paid.all { it == 0L }) return true
        if (receipt && sum != null && sum in paid) return false
        // A sum that is due and was paid too stands on many a paid invoice.
        return if (left != null) left > 0 else !(mail && said.none(PAY::containsMatchIn)) && due != null && due > 0 && due !in paid && said.none { due in BillRead.cents(it) }
    }
    /** The sum in cents that belongs to the label at [at] of line [i]: after it, before it, or alone on the next line. */
    private fun at(lines: List<String>, i: Int, at: IntRange): Long? {
        val before = lines[i].take(at.first); val after = lines[i].drop(at.last + 1); val head = BillRead.cents(before).lastOrNull(); val next = BillRead.cents(after).firstOrNull()
        return when {
            next != null && after.takeWhile { !it.isDigit() }.count(Char::isLetter) <= MOST && !(head != null && after.trimStart().take(1) in ENDS) -> next
            head != null -> head
            else -> lines.getOrNull(i + 1)?.takeIf { after.none(Char::isDigit) && it.count(Char::isLetter) <= 4 }?.let { BillRead.cents(it).singleOrNull() }
        }
    }

    /** The sentences of [lines]. One that runs over a line break is one, and a row of a table ends with its line. */
    private fun sentences(lines: List<String>): List<String> {
        val out = StringBuilder()
        lines.forEachIndexed { i, l ->
            val on = i > 0 && lines[i - 1].let { p -> p.last() !in ".!?:" && (l.first().isLowerCase() || p.split(' ').count { w -> w.any(Char::isLetter) } >= 3 && BillRead.cents(p).isEmpty()) }
            if (i > 0) out.append(if (on) " " else "\n"); out.append(l)
        }
        return out.lines().flatMap { it.split(END) }.map { it.replace(SPACE, " ").trim() }.filter { it.isNotEmpty() }
    }
    private fun of(all: List<String>, words: String): List<String> { val w = words.replace(SPACE, " ").trim().trimEnd('.', '!', '?'); return if (w.isEmpty()) emptyList() else all.filter { it.contains(w, true) || it.length >= LONG && w.contains(it.trimEnd('.', '!', '?'), true) } }
    private fun quoted(text: String, words: String) = of(sentences(text.lines().map { it.trim() }.filter { it.isNotEmpty() }), words).ifEmpty { sentences(listOf(words)) }

    private const val MOST = 12; private const val LONG = 12
    private val ENDS = listOf(",", ";", ".", ")")
    private val SPACE = Regex("\\s+")
    /** The end of a sentence, and not the one of "17." or "No.". */
    private val END = Regex("(?<!(?:^|\\D)\\d{1,2})(?<!\\b(?i:nr|no|inv|dr|st|ca|bzw))[.!?]\\s+(?=[\\p{Lu}\\d€])")
    private val DAY = Regex("\\d{1,4}[./-]\\d{1,2}[./-]\\d{1,4}")
    /** The edge of a word, spelled out: Android and the JVM do not agree whether a word can start with "Ü". */
    private const val EDGE = "(?:(?<![\\p{L}\\d])(?=[\\p{L}\\d])|(?<=[\\p{L}\\d])(?![\\p{L}\\d]))"
    private fun r(s: String) = Regex(s.replace("\\b", EDGE), RegexOption.IGNORE_CASE)
    /** What was paid. */
    private val PAID = r("\\b(amount|total|sum|already|previously) paid\\b|(?<!be )(?<!not )(?<!if )\\bpaid\\b|\\bpayments\\b|\\bpayment received\\b|\\bamount received\\b|" +
        "\\b(gezahlt|bezahlt|beglichen)(e[nrs]?)?\\b|\\b(geleistete|erhaltene|bisherige|eingegangene)[nrs]? (zahlung|anzahlung|vorauszahlung|teilzahlung)(en)?\\b|\\bzahlung(en)? (erhalten|eingegangen)\\b|\\bzahlungen\\b|\\bzahlungseing[aäÄ]nge?\\b|" +
        "\\bpay[eéÉ]e?s?\\b|\\br[eéÉ]gl[eéÉ]e?s?\\b|\\bvers[eéÉ]e?s?\\b|\\bpaiements? re[cçÇ]us?\\b")
    /** What is still open. */
    private val OPEN = r("\\b(outstanding|remaining|open|unpaid) (balance|amount|sum|total)\\b|\\b(amount|total|balance) (now |still )?(outstanding|owed|owing|remaining|unpaid)\\b|\\bbalance( due)?\\b|\\bstill (due|owed|open|to pay)\\b|\\bleft to pay\\b|" +
        "\\boffene[nrsm]? (betrag|saldo|rest|restbetrag|forderung|posten|summe)|\\bnoch (offen|ausstehend|zu (be)?zahlen)|^offen\\b|\\brestbetrag|\\brestsumme|\\brestzahlung|\\brestschuld|\\bausstehende[nrsm]? (betrag|saldo|summe|zahlung)|" +
        "\\breste ([aàÀ] payer|d[uûÛ])|\\bsolde\\b|\\brestant d[uûÛ]")
    /** What the paper asks for, which one that was paid may name too. */
    private val DUE = r("\\b(amount|total) (now )?(due|payable)\\b|\\bmontant d[uûÛ]\\b")
    /** Of the bill before this one, of what comes after it, or a sum that the person has to their credit. */
    private val OTHER = r("\\bvorherig|\\bvormonat|\\bvorjahr|\\balter saldo|\\bsaldovortrag|\\bprevious (balance|bill|invoice|amount)|\\blast (bill|invoice|statement|month|period)|\\bbrought forward|pr[eéÉ]c[eéÉ]dent|\\bancien solde|" +
        "\\bnach (dieser|der) zahlung\\b|\\bafter this payment|\\bapr[eèÈ]s ce|künftig|\\bnächste|\\bnext (bill|month|payment|instal)|\\bprochain|\\bcredit balance|\\bguthaben")
    /** Words that speak of a payment, also of one that did not come. */
    private val PAY = r("\\bpaid\\b|\\bpayments? (was |were )?received|\\byour payment\\b|\\bihre zahlung|\\bvotre paiement|\\breceived the payment|\\bcharged\\b|\\bdebited\\b|\\b(gezahlt|bezahlt|beglichen|überwiesen|abgebucht|eingezogen)\\b|\\bzahlung (dankend )?(erhalten|eingegangen)|\\bpay[eéÉ]e?s?\\b|\\br[eéÉ]gl[eéÉ]e?s?\\b")
    private val IF = r("\\b(if|unless|in case|should you|as soon as|once (you|we|your|paid)|you can|you could|you may|would you like)\\b|\\b(falls|wenn|sofern|sobald|sollten? (sie|ihre|die|der|das)|können sie|möchten sie|wünschen sie)\\b|\\b(si|s['\u2019]il|au cas o[uùÙ]|d[eèÈ]s que|vous pouvez)\\b")
    private val LAST = r("\\b(last|previous|prior|earlier) (\\p{L}+ )?(payment|bill|invoice|month|statement|balance)\\b|\\b(letzte|vorherige|vorige|frühere)[nrsm]? (\\p{L}+ )?(zahlung|rechnung|abbuchung|abrechnung|monat)|\\bvormonat|\\bvorjahr|\\b(dernier|derni[eèÈ]re) (paiement|facture)|\\b(paiement|facture) pr[eéÉ]c[eéÉ]dente?")
    private val NUMBER = r("\\b(?:invoice|bill|rechnung|rechnungsnummer|facture)\\b\\s*(?:(?:number|nummer|no|nr|n°|id)\\b\\.?|n°|#)?\\s*:?\\s*([\\p{L}\\d][\\p{L}\\d./_-]*)")
}
