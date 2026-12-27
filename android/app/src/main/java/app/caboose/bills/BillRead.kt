package app.caboose.bills

import app.caboose.scan.Amounts
import app.caboose.scan.Money
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.time.LocalDate

/** Why a field can be trusted as read, in the words of bills.json. */
@Serializable
@Suppress("EnumEntryName")
enum class Mark { code, sum, adds, printed, counted, compare, missing }

/** The code and the print do not say the same. [field] is account or amount. [currency] is that of the sum in the code, null on a card of an older version. */
@Serializable data class Differ(val field: String, val code: String, val print: String, val currency: String? = null)

/** The sender's tax number is from [sender], the account from [account]. */
@Serializable data class Abroad(val account: String, val sender: String)

@Serializable
data class Marks(
    val payee: Mark = Mark.missing, val account: Mark = Mark.missing, val amount: Mark = Mark.missing, val reference: Mark = Mark.missing, val due: Mark = Mark.missing,
    val biller: Mark = Mark.missing, val particulars: Mark = Mark.missing, val codeField: Mark = Mark.missing,
)

/** What a bill says. A field is null when it was not found or not confirmed enough to be handed over. */
@Serializable
data class Bill(
    val kind: String = PAY,
    val payee: String? = null, val account: String? = null, val amount: String? = null, val currency: String? = null, val reference: String? = null, val due: String? = null,
    val marks: Marks = Marks(),
    /** Several accounts with a right sum: the person picks. */
    val accounts: List<String> = emptyList(),
    /** Account numbers whose sum is wrong. */
    val wrong: List<String> = emptyList(),
    val differs: List<Differ> = emptyList(),
    val abroad: Abroad? = null,
    /** Different payments on one bill: the person picks. */
    val options: List<PayCode> = emptyList(),
    /** The exact text of the code on the bill, while nothing was changed by hand. */
    val raw: String? = null,
    /** A link that an app may open with the transfer filled in. */
    val link: String? = null,
    /** nz (New Zealand account), au (BPAY) or upi (a UPI code), null for the euro codes. */
    val scheme: String? = null,
    val biller: String? = null,
    val particulars: String? = null,
    val codeField: String? = null,
    /** [raw] and [link] while another sum stands on the card, for when the person picks the sum of the code after all. Never handed over from here. */
    val rawBefore: String? = null, val linkBefore: String? = null,
    /** The sum that the person confirmed on the letter of this bill, kept until one of several payments is picked. */
    val confirmed: String? = null,
    /** The paper leaves its currency open: the person picks one of these. [currency] is null until then. */
    val coins: List<String> = emptyList(),
    /** A gap in the sum can part two numbers, as in "2 250,00": the person picks one of these. [amount] is the first of them until then. */
    val sums: List<String> = emptyList(),
) {
    /** What a person has to compare with the paper before it goes to the bank. */
    val look: List<String> get() = listOf("payee" to marks.payee, "account" to marks.account, "amount" to marks.amount, "reference" to marks.reference,
        "biller" to marks.biller, "particulars" to marks.particulars, "code" to marks.codeField).filter { it.second == Mark.compare }.map { it.first }
    fun late(today: LocalDate) = due?.let { LocalDate.parse(it) < today } == true

    /**
     * Puts [value] and [currency] in place of the amount, with [mark]. The raw code and its link are the sum that was
     * read from the code, so another sum clears them and the code is made again from the card. A UPI or Swiss code without
     * a sum of its own stays: it says no other sum, and the app cannot make a new one.
     */
    fun withAmount(value: String?, currency: String? = this.currency, mark: Mark = marks.amount): Bill {
        val changed = value != amount || currency != this.currency
        fun stays(code: String?) = code?.takeIf { !changed || BillCode.read(it)?.let { c -> (c.kind == BillCode.UPI || c.kind == BillCode.SWISS) && c.amount == null && !c.misread && c.currency == currency } == true }
        val nextRaw = stays(raw); val nextLink = stays(link)
        return copy(amount = value, currency = currency, coins = if (currency == null) coins else emptyList(), sums = sums.takeIf { value == amount && mark == Mark.compare }.orEmpty(), marks = marks.copy(amount = mark), raw = nextRaw, link = nextLink,
            rawBefore = raw?.takeIf { nextRaw == null } ?: rawBefore, linkBefore = link?.takeIf { nextLink == null } ?: linkBefore)
    }

    /** The sum of the code in place of another one, with the code itself where it says all that the card says. */
    fun withCode(d: Differ): Bill {
        val b = if (amount == d.code && (d.currency ?: currency) == currency) this else withAmount(d.code, d.currency ?: currency, Mark.code)
        fun back(code: String?) = code?.takeIf { PaymentPicture.same(it, b) }
        return b.copy(raw = b.raw ?: back(b.rawBefore), link = b.link ?: back(b.linkBefore), rawBefore = null, linkBefore = null)
    }

    /**
     * The amount the person confirmed for the letter is the amount of this bill. Where the paper reads another one, or the source card was not
     * matched, the amount is marked to compare. With several payments on the paper it waits for the one that is picked.
     */
    fun confirming(text: String, compare: Boolean = false): Bill {
        if (kind == SEVERAL) return copy(confirmed = text)
        if (kind != PAY) return this
        val value = app.caboose.folders.FolderCheck.amount(text) ?: return this
        val coin = Regex("[A-Z]{3}").find(text.uppercase())?.value
        val paper = amount?.toBigDecimalOrNull()
        val differs = paper != null && (paper.compareTo(value) != 0 || (coin != null && currency != null && currency != coin))
        return withAmount(value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), coin ?: currency, if (differs || compare) Mark.compare else marks.amount)
    }

    companion object {
        const val PAY = "pay"
        /** The sender takes the money by direct debit. */
        const val COLLECTED = "collected"
        const val CREDIT = "credit"
        const val SEVERAL = "several"
        const val NOTHING = "nothing"
        const val NZ = "nz"
        const val AU = "au"
        const val UPI = "upi"
    }
}

/** A code and the page it stands on, the first is 1. */
data class Found(val page: Int, val text: String)

/** Reads a bill by rule, on the phone. [pages] are its words, page by page. */
object BillRead {
    fun read(pages: List<String>, codes: List<Found>, today: LocalDate): Bill {
        val words = words(pages.joinToString("\n"), today)
        fun Bill.open() = if (words.either.isEmpty() || amount != words.total?.money?.text || marks.amount == Mark.code) this else copy(sums = words.either, marks = marks.copy(amount = Mark.compare))
        val paid = codes.mapNotNull { BillCode.read(it.text) }.groupBy { it.same }.values.map { same -> same.minBy { ORDER.indexOf(it.kind) } to same.firstNotNullOfOrNull { it.link } }
        if (paid.size > 1) return Bill(Bill.SEVERAL, due = words.due?.first?.toString(), marks = Marks(due = words.due?.second ?: Mark.missing), options = paid.map { it.first })
        return paid.firstOrNull()?.let { (c, link) -> of(c, words).copy(link = link).open() } ?: plain(words).open()
    }

    /**
     * The words of a paper by the reading of its sums that adds up. A price of one that is as large as the end of the total proves nothing: "5 days at
     * 250,00" and "Total 1 250,00". Where a gap can part a quantity from a price and nothing on the paper tells which it is, [Words.either] has the
     * two sums. A quantity stands in a row or at a plain "Total", never at words such as "Amount due".
     */
    private fun words(text: String, today: LocalDate): Words {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }; val whole = Words(lines, today)
        if (whole.money.none { it.tail != null }) return whole
        val behind = Words(lines, today, behind = true); val a = whole.total; val b = behind.total
        if (a == null || b == null || a.money.text == b.money.text) return if (b?.mark == Mark.adds && a?.mark != Mark.adds) behind else whole
        val adds = a.mark == Mark.adds
        if (!adds && behind.above { behind.counted(it, first = true) || behind.counted(it) }) return behind
        if (if (adds) !behind.above { behind.counted(it) } else (a.rank < 2 || Amounts.gapped(whole.raw)) && !behind.above { true }) return whole
        return Words(lines, today, either = listOf(a.money.text, b.money.text))
    }

    /** One of several payments on the same bill, picked by the person. When it asks for another sum than the one they confirmed on the letter, they say which one is right. */
    fun pick(b: Bill, c: PayCode): Bill {
        val p = of(c, null).copy(link = c.link, due = c.due ?: b.due, marks = marks(c).copy(due = if (c.due != null) Mark.code else b.marks.due))
        val next = b.confirmed?.let(p::confirming) ?: return p
        return if (c.amount == null || next.amount == c.amount && next.currency == c.currency) next else next.copy(differs = listOf(Differ("amount", c.amount, next.amount!!, c.currency)))
    }

    /** The code whose picture a bank app reads most surely comes first. */
    private val ORDER = listOf(BillCode.EPC, BillCode.SWISS, BillCode.PAYME, BillCode.BEZAHL, BillCode.UPI)
    private fun mark(v: String?, m: Mark) = if (v == null) Mark.missing else m
    private fun marks(c: PayCode) = Marks(Mark.code, mark(c.account, Mark.code), mark(c.amount, Mark.code), mark(c.reference, Mark.code), mark(c.due, Mark.code))

    private fun of(c: PayCode, w: Words?): Bill {
        val m0 = marks(c); val sum = w?.total; val ref = w?.reference; val due = w?.due
        val m = if (c.kind == BillCode.UPI) m0.copy(payee = Mark.compare, amount = if (c.amount != null) Mark.compare else m0.amount) else m0
        val differs = listOfNotNull(
            w?.accounts?.good?.takeIf { it.isNotEmpty() && c.account != null && c.account !in it }?.let { Differ("account", c.account!!, it.first()) },
            sum?.takeIf { c.amount != null && BigDecimal(c.amount).let { a -> w.money.none { m -> m.value.compareTo(a) == 0 || m.tail?.compareTo(a) == 0 } } }?.let { Differ("amount", c.amount!!, it.money.text, c.currency) },
        )
        return Bill(
            kind = w?.kind ?: Bill.PAY, payee = c.payee, account = c.account, amount = c.amount ?: sum?.money?.text, currency = c.currency, reference = c.reference ?: ref?.first, due = c.due ?: due?.first?.toString(),
            marks = m.copy(amount = if (c.amount == null && sum != null) sum.mark else m.amount, reference = if (c.reference == null && ref != null) ref.second else m.reference, due = if (c.due == null && due != null) due.second else m.due),
            wrong = listOfNotNull(c.wrong), differs = differs, abroad = w?.abroad(c.account), raw = c.raw.takeIf { c.account != null && !c.misread && c.kind != BillCode.PAYME && c.kind != BillCode.BEZAHL },
            scheme = if (c.kind == BillCode.UPI) Bill.UPI else null,
        )
    }

    private fun localCurrency(printed: String?, text: String, local: String): String? = when {
        printed == null -> local
        printed == "USD" && !Regex("\\bUSD\\b").containsMatchIn(text) && '$' in text -> local
        else -> printed
    }

    private fun plain(w: Words): Bill {
        val a = w.accounts; val one = a.good.singleOrNull(); val sum = w.total; val ref = w.reference; val payee = w.payee; val due = w.due
        val nzGood = a.good.firstOrNull { BillCheck.nzCanonical(it) != null }
        val nzBad = a.wrong.firstOrNull { BillCheck.nzCanonical(it) != null }
        val isNz = nzGood != null || nzBad != null
        val paid = w.kind == Bill.PAY && w.paid
        // Many bills name no account that a transfer takes. A sum alone, without a day or a word that asks for it, stands on any paper.
        if (w.kind == Bill.PAY && !isNz && w.bpayBiller == null && a.good.isEmpty() && a.wrong.isEmpty() && (paid || sum == null || due == null && !w.paper.asks)) return Bill(Bill.NOTHING)
        if (w.bpayBiller != null && !isNz) {
            val account = a.good.singleOrNull()?.takeIf { it.take(2) in EURO }
            val reference = w.bpayReference ?: ref?.first
            return Bill(
                kind = w.kind, payee = payee, account = account, amount = sum?.money?.text, currency = localCurrency(sum?.currency, w.raw, "AUD"),
                reference = reference, due = due?.first?.toString(), scheme = Bill.AU, biller = w.bpayBiller,
                marks = Marks(mark(payee, Mark.compare), mark(account, Mark.sum), if (sum == null) Mark.missing else if (sum.currency == null) Mark.compare else sum.mark,
                    mark(reference, Mark.compare), due?.second ?: Mark.missing, mark(w.bpayBiller, Mark.compare)),
                wrong = if (account == null) a.wrong.filter { it.take(2) !in EURO } else emptyList(), abroad = w.abroad(account),
            )
        }
        if (isNz) {
            val account = nzGood
            val reference = (w.nzReference ?: ref?.first)?.take(12)
            return Bill(
                kind = w.kind, payee = payee, account = account, amount = sum?.money?.text, currency = localCurrency(sum?.currency, w.raw, "NZD"),
                reference = reference, due = due?.first?.toString(), scheme = Bill.NZ, particulars = w.nzParticulars, codeField = w.nzCode,
                marks = Marks(mark(payee, Mark.compare), if (account == null) Mark.missing else Mark.sum,
                    if (sum == null) Mark.missing else if (sum.currency == null) Mark.compare else sum.mark,
                    mark(reference, Mark.compare), due?.second ?: Mark.missing, Mark.missing, mark(w.nzParticulars, Mark.compare), mark(w.nzCode, Mark.compare)),
                accounts = a.good.filter { it != account }.takeIf { account == null && it.isNotEmpty() }.orEmpty(),
                wrong = if (account == null) a.wrong.filter { BillCheck.nzCanonical(it) != null }.ifEmpty { a.wrong } else emptyList(),
            )
        }
        // Without a printed currency the account gives one, and a person has to look.
        val coins = (sum?.coins ?: BillCoin.of(w.raw)).ifEmpty { if ((one ?: a.good.firstOrNull())?.take(2) in EURO) listOf("EUR") else BillCoin.USUAL }
        val currency = coins.singleOrNull()
        return Bill(
            kind = if (paid) Bill.NOTHING else w.kind, coins = if (currency == null) coins else emptyList(), payee = payee, account = one, amount = sum?.money?.text, currency = currency, reference = ref?.first, due = due?.first?.toString(),
            marks = Marks(mark(payee, Mark.compare), mark(one, Mark.sum), if (sum == null) Mark.missing else if (sum.currency == null) Mark.compare else sum.mark, ref?.second ?: Mark.missing, due?.second ?: Mark.missing),
            accounts = a.good.takeIf { it.size > 1 }.orEmpty(), wrong = a.wrong.takeIf { a.good.isEmpty() }.orEmpty(), abroad = w.abroad(one),
        )
    }

    private val EURO = "AD AT BE BG CY DE EE ES FI FR GR HR IE IT LT LU LV MC MT NL PT SI SK SM".split(" ").toSet()

    internal class Total(val at: Int, val rank: Int, val money: Money, val mark: Mark, /** What its currency can be, see [BillCoin.of]. */ val coins: List<String>, /** The largest sum on the line of the total, when the others there are its net sum and its tax. */ val gross: Money?) { val currency get() = coins.singleOrNull() }
    private fun total(text: String) = words(text, LocalDate.ofEpochDay(0)).total
    /** The total with its tax, when both stand on one line, such as "Gesamtbetrag 48,50 EUR inkl. 7,74 EUR MwSt". The card of a bill asks about such a line. */
    fun gross(text: String): String? = total(text)?.gross?.text
    /** The sums of a line in cents, one with a minus below zero. */
    internal fun cents(line: String, behind: Boolean = false): List<Long> = Amounts.of(line).map { if (behind) it.behind else it }.map { m -> m.value.movePointRight(2).toLong().let { if (MINUS.containsMatchIn(line.take(m.at.first)) || LESS.containsMatchIn(line.drop(m.at.last + 1))) -it else it } }
    /** What the sums on [text] say of each other. */
    internal fun sums(text: String): BillSums = words(text, LocalDate.ofEpochDay(0)).paper

    /** The fields that the words of a bill give, each by its own rule of docs/design/pay-a-bill.md. */
    internal class Words(private val lines: List<String>, private val today: LocalDate, behind: Boolean = false, val either: List<String> = emptyList()) {
        val raw = lines.joinToString("\n")
        val accounts = BillCheck.accounts(raw)
        private val sums = lines.map { l -> Amounts.of(l).map { if (behind) it.behind else it } }
        val money = sums.flatten()
        internal val paper = BillSums(lines, lines.map { cents(it, behind) })

        private fun labelled(re: Regex): String? = lines.indices.firstNotNullOfOrNull { i ->
            val m = re.find(lines[i]) ?: return@firstNotNullOfOrNull null
            val rest = m.groupValues[1].trim().trimStart(':').trim()
            val v = rest.ifEmpty {
                lines.getOrNull(i + 1)?.takeIf { it.isNotBlank() && !LABEL.containsMatchIn(it) && BillCheck.accounts(it).let { a -> a.good.isEmpty() && a.wrong.isEmpty() } }.orEmpty()
            }
            v.replace(Regex("\\s+"), " ").trim().takeIf { it.isNotEmpty() }
        }
        private fun digitsAt(re: Regex, range: IntRange): String? = labelled(re)?.replace(" ", "")?.takeIf { d -> d.length in range && d.all(Char::isDigit) }
        val nzParticulars: String? = labelled(Regex("(?i)^\\s*particulars?\\b\\s*:?\\s*(.*)$"))?.take(12)
        val nzCode: String? = labelled(Regex("(?i)^\\s*code\\b\\s*:?\\s*(.*)$"))?.take(12)
        val nzReference: String? = labelled(Regex("(?i)^\\s*reference\\b\\s*:?\\s*(.*)$"))?.take(12)
        val bpayBiller: String? = digitsAt(Regex("(?i)^\\s*(?:bpay\\s+)?biller(?:\\s+(?:code|no\\.?|number))?\\b\\s*:?\\s*(.*)$"), 2..12)
        val bpayReference: String? = digitsAt(Regex("(?i)^\\s*(?:ref|reference|customer\\s+reference(?:\\s+number)?|crn)\\b\\s*:?\\s*(.*)$"), 2..20)

        val kind: String = noPay(lines).ifEmpty { Bill.PAY }

        val total: Total? = run {
            var best = Int.MAX_VALUE; val hits = mutableListOf<Triple<Int, Money, Boolean>>(); val named = mutableListOf<Pair<Int, Money>>()
            lines.forEachIndexed { i, l ->
                val rank = paper.rank(l) ?: return@forEachIndexed
                val at = if (sums[i].isEmpty() && lines.getOrNull(i + 1)?.let { n -> sums[i + 1].size == 1 && n.count(Char::isLetter) <= 4 } == true) i + 1 else i
                val m = sums[at].lastOrNull()?.takeIf { it.value.signum() > 0 && !paper.net(it.value.movePointRight(2).toLong()) && !paper.tax(at) } ?: return@forEachIndexed
                named += at to m
                if (rank < best) { best = rank; hits.clear() }
                if (rank == best) hits += Triple(at, m, paper.early(l))
            }
            val chosen = hits.filter { !it.third }.ifEmpty { hits }
            val (at, m, _) = (if (paper.plan) chosen.firstOrNull() else chosen.lastOrNull()) ?: return@run null
            val label = if (paper.rank(lines[at]) == null && at > 0) lines[at - 1] else ""
            val one = hits.distinctBy { it.second.value }.size == 1
            val again = named.any { it.first != at && it.second.value == m.value }
            Total(at, best, m, if (one && !paper.plan && sums[at].size == 1 && (again || adds(sums.take(hits.first().first).mapNotNull { it.lastOrNull()?.value }, m.value))) Mark.adds else Mark.compare, BillCoin.at(m, lines[at], label, raw),
                gross = if (TAXED.containsMatchIn(lines[at])) sums[at].maxByOrNull { it.value } else null)
        }

        /** Some lines right after each other give the total. */
        private fun adds(above: List<BigDecimal>, total: BigDecimal): Boolean = above.indices.any { from ->
            var s = BigDecimal.ZERO
            for (i in from until above.size) { s += above[i]; if (s.compareTo(total) == 0) return@any true; if (s > total) break }
            false
        }

        /** At least two lines above the total give it, and each of them [fits]. */
        fun above(fits: (String) -> Boolean): Boolean = total?.let { t ->
            val rows = (0 until t.at).filter { sums[it].isNotEmpty() }
            rows.indices.any { from ->
                var s = BigDecimal.ZERO
                for (i in from until rows.size) { if (!fits(lines[rows[i]])) break; s += sums[rows[i]].last().value; if (i > from && s.compareTo(t.money.value) == 0) return@any true }
                false
            }
        } == true
        /** A number stands before the last sum of [l], or before its [first], as a quantity does. */
        fun counted(l: String, first: Boolean = false) = Amounts.of(l).let { if (first) it.first() else it.last() }.let { it.tail != null || COUNT_BEFORE.containsMatchIn(l.take(it.at.first)) }

        private val number: String? = named(INVOICE, TOKEN)

        /** What stands at [label] on its line, or alone on the next one. */
        private fun named(label: Regex, value: Regex): String? = lines.indices.firstNotNullOfOrNull { i ->
            val m = label.find(lines[i]) ?: return@firstNotNullOfOrNull null
            val rest = lines[i].drop(m.range.last + 1).trim().trimStart(':', '#').trim()
            value.matchAt(rest, 0)?.value ?: lines.getOrNull(i + 1)?.takeIf { rest.isEmpty() }?.let { value.matchEntire(it)?.value }
        }?.trimEnd('.', ',', '-', '/')

        val reference: Pair<String, Mark>? = run {
            val labelled = lines.indices.firstNotNullOfOrNull { i ->
                val m = PURPOSE.find(lines[i]) ?: return@firstNotNullOfOrNull null
                val rest = lines[i].drop(m.range.last + 1).trim().trimStart(':').trim()
                val v = rest.ifEmpty { lines.getOrNull(i + 1)?.takeUnless { LABEL.containsMatchIn(it) }.orEmpty() }
                // "Verwendungszweck: bitte Rechnungsnummer angeben" names no purpose.
                v.takeIf { it.isNotEmpty() && (it.any(Char::isDigit) || !ASK.containsMatchIn(it)) && BillCheck.accounts(it).good.isEmpty() }
            }
            val text = labelled ?: RF.findAll(lines.joinToString("\n")).map { it.value }.firstOrNull { Checks.creditor(Checks.compact(it)) } ?: asked() ?: number ?: return@run null
            val c = Checks.compact(text)
            if (Checks.reference(c)) c to Mark.sum else text.replace(Regex("\\s+"), " ").take(140) to Mark.compare
        }

        /** The number that the bill asks to state, see [ASK]. */
        private fun asked(): String? = lines.indices.firstNotNullOfOrNull { i ->
            if (!ASK.containsMatchIn(lines[i])) return@firstNotNullOfOrNull null
            val said = lines[i] + " " + lines.getOrNull(i + 1)?.takeIf { !lines[i].endsWith('.') && ':' !in it }.orEmpty()
            TOKEN.findAll(said).map { it.value.trimEnd('.', ',', '-', '/') }.firstOrNull { t -> t.count(Char::isDigit) >= 3 && BillCheck.dates(t).isEmpty() && Amounts.of(t).isEmpty() }
                ?: if (CUSTOMER.containsMatchIn(said)) named(CUSTOMER, TOKEN) else null
        }

        val payee: String? = run {
            lines.indices.firstNotNullOfOrNull { i ->
                val m = PAYEE.find(lines[i])?.takeUnless { lines[i].contains("zahler", true) && !lines[i].contains("empfänger", true) } ?: return@firstNotNullOfOrNull null
                val rest = lines[i].drop(m.range.last + 1).trim().trimStart(':').trim()
                (if (rest.isNotEmpty()) listOf(rest) else lines.drop(i + 1).take(2).dropWhile { BillCheck.accounts(it).let { a -> a.good.isNotEmpty() || a.wrong.isNotEmpty() } }.take(1)).firstNotNullOfOrNull(::name)
            } ?: run {
                val at = lines.indexOfFirst { l -> accounts.good.any { it in Checks.compact(l) } }.takeIf { it >= 0 } ?: lines.indexOfFirst { "IBAN" in it }
                if (at < 0) null else (listOf(at - 1, at - 2, at - 3, at + 1, at)).firstNotNullOfOrNull { lines.getOrNull(it)?.takeIf { l -> FIRM.containsMatchIn(l) && sums[lines.indexOf(l)].isEmpty() }?.let(::name) }
            }
        }

        private fun name(s: String): String? = s.substringBefore(',').substringBefore(" IBAN").trim().trimEnd(';', ':').takeIf { it.length in 3..70 && it.count(Char::isLetter) >= 3 && !LABEL.containsMatchIn(it) && BillCheck.accounts(it).good.isEmpty() }

        private val issued: LocalDate? = lines.indices.firstNotNullOfOrNull { i -> ISSUED.find(lines[i])?.let { m -> BillCheck.dates(lines[i].drop(m.range.first)).firstOrNull() ?: lines.getOrNull(i + 1)?.let { BillCheck.dates(it).singleOrNull() } } }
            ?: lines.firstNotNullOfOrNull { l -> if (INVOICE.containsMatchIn(l)) BillCheck.dates(l).firstOrNull() else null }

        val due: Pair<LocalDate, Mark>? = run {
            val near = today.minusYears(1)..today.plusYears(1)
            // The day for a smaller sum is not the one for the whole.
            lines.indices.sortedBy { paper.early(lines[it]) }.firstNotNullOfOrNull { i ->
                val m = DUE.find(lines[i]) ?: return@firstNotNullOfOrNull null
                val rest = lines[i].drop(m.range.last + 1)
                (BillCheck.dates(rest).firstOrNull() ?: lines.getOrNull(i + 1)?.takeIf { rest.count(Char::isLetterOrDigit) == 0 }?.let { BillCheck.dates(it).singleOrNull() })?.takeIf { it in near }
            }?.let { it to Mark.printed } ?: asked(near)?.let { it to Mark.printed } ?: issued?.let { from ->
                lines.indices.firstNotNullOfOrNull { i ->
                    val said = lines.getOrNull(i - 1).orEmpty() + " " + lines[i]
                    if (!PAYING.containsMatchIn(said) || APPEAL.containsMatchIn(said)) return@firstNotNullOfOrNull null
                    // With a discount for paying early the longest time is the one that counts.
                    WITHIN.findAll(lines[i]).mapNotNull { m ->
                        val n = m.groupValues[1].ifEmpty { m.groupValues[3] }.lowercase().let { it.toIntOrNull() ?: COUNT[it] } ?: return@mapNotNull null
                        if (m.groupValues[2].startsWith("w", true)) n * 7L else n.toLong()
                    }.filter { it in 1..120 }.maxOrNull()
                }?.let { from.plusDays(it) }?.takeIf { it in near }?.let { it to Mark.counted }
            }
        }

        /** The rule when no label stands at the date: "den Betrag bis zum 27.12.2026 auszugleichen". A sentence that says what is counted already names no day to pay by. */
        private fun asked(near: ClosedRange<LocalDate>): LocalDate? = lines.indices.firstNotNullOfOrNull { i ->
            val before = lines.getOrNull(i - 1)?.takeIf { !it.last().let { c -> c in ".!?:" } }
            val text = before?.let { "$it " }.orEmpty() + lines[i]
            text.split(Regex("(?<=[a-zäöüß)])[.!?]\\s")).firstNotNullOfOrNull { sentence ->
                if (!PAY_WORDS.containsMatchIn(sentence) || CUT_OFF.containsMatchIn(sentence)) return@firstNotNullOfOrNull null
                UNTIL.findAll(sentence).firstNotNullOfOrNull { m -> BillCheck.dates(sentence.drop(m.range.last + 1).take(24)).firstOrNull()?.takeIf { it in near } }
            }
        }

        /** The paper says that its sum was paid. One with a day to pay by still asks for it. */
        val paid: Boolean get() = due == null && total?.let { paper.paid(it.money.value.movePointRight(2).toLong()) } == true

        fun abroad(account: String?): Abroad? {
            val home = lines.firstNotNullOfOrNull { TAX.find(it)?.groupValues?.get(1) }?.let { if (it == "EL") "GR" else it } ?: return null
            val iban = account?.takeIf { a -> Checks.length(a.take(2))?.let { a.length == it } == true } ?: return null
            return iban.take(2).takeIf { it != home }?.let { Abroad(it, home) }
        }
    }

    /** True for a receipt or another paper that says that its sum was paid. */
    fun paid(text: String, today: LocalDate): Boolean = words(text, today).paid

    /** The edge of a word, spelled out: Android and the JVM do not agree whether a word can start with "Ü". */
    private const val EDGE = "(?:(?<![\\p{L}\\d])(?=[\\p{L}\\d])|(?<=[\\p{L}\\d])(?![\\p{L}\\d]))"
    private fun r(s: String) = Regex(s.replace("\\b", EDGE), RegexOption.IGNORE_CASE)
    private val TAXED = r("mwst|mehrwertsteuer|umsatzsteuer|\\bust\\b|\\bsteuer|\\bvat\\b|\\btax\\b|\\btva\\b|\\bnetto\\b|\\bnet\\b|\\bht\\b")
    /** A minus before a sum, or right after it. */
    private val MINUS = Regex("(^|\\s)[-\u2212\u2013]\\s?$"); private val LESS = Regex("^\\s?-(\\s|$)")
    /** [Bill.CREDIT] or [Bill.COLLECTED] when the words of a paper say that there may be nothing to pay, else blank. The cases are in bills-ways.json. */
    fun noPay(text: String): String = noPay(text.lines().map { it.trim() }.filter { it.isNotEmpty() })
    private fun noPay(lines: List<String>): String {
        val said = lines.joinToString(" ").split(Regex("(?<=[a-zäöüß)])[.!?]\\s"))
        return when {
            lines.any { CREDIT.matches(it) } || said.any { REFUND.containsMatchIn(it) } -> Bill.CREDIT
            said.any { DEBIT.containsMatchIn(it) && !OFFER.containsMatchIn(it) } -> Bill.COLLECTED
            else -> ""
        }
    }
    private val CREDIT = r("(gutschrift|credit note|stornorechnung|rechnungskorrektur)\\b[^€,]{0,25}")
    private val REFUND = r("\\b(wird|werden)\\b.*\\b(ihrem|ihnen|ihr)\\b.*\\b(gutgeschrieben|erstattet|überwiesen)|\\büberweisen wir (ihnen|auf ihr)|\\bwill be (refunded|credited)")
    private val DEBIT = r("\\b(buchen|ziehen|belasten|buchten) wir\\b.*(lastschrift|konto)|\\b(wird|werden|wurde)\\b.*(abgebucht|eingezogen|per (sepa-?)?lastschrift|per bankeinzug)|\\bcollected by direct debit|\\bwill be (collected|debited)\\b|\\bwill be (taken|charged)\\b.*\\b(from|to) your\\b.*\\b(account|card)\\b|\\bwe will (collect|debit)\\b|\\bwe will take\\b.*\\bfrom your\\b.*\\b(account|card)\\b")
    private val OFFER = r("\\b(nutzen sie|können sie|möchten sie|wünschen sie|wenn sie|falls sie|künftig|in zukunft|if you|you can|you could|would you like)\\b")
    private val PURPOSE = r("^(verwendungszweck|zahlungsreferenz|zahlungsgrund|payment reference|reference for payment|referenz(nummer)?|reference( number| no\\.?)?|kassenzeichen|buchungszeichen)\\b(\\s*\\([^)]*\\))?")
    private val ASK = r("\\b(bitte|please)\\b.*\\b(angeben|angabe|geben sie|state|quote|include|mention|use)\\b|\\b(unter|mit) angabe\\b|\\b(angeben|quote)\\b")
    private val INVOICE = r("\\b(rechnungs?[- ]?(nummer|nr\\b\\.?)|rechnung\\s+(nr\\b\\.?|nummer)|beleg-?(nummer|nr\\b\\.?)|bescheid-?(nummer|nr\\b\\.?)|invoice\\s*(number|no\\b\\.?|id|#)|bill (number|no\\b\\.?))")
    private val COUNT_BEFORE = Regex("(?:^|\\s)\\d{1,4}\\s*$")
    private val CUSTOMER = r("\\b(kunden-?(nummer|nr\\b\\.?)|mitglieds-?(nummer|nr\\b\\.?)|vertrags-?(nummer|nr\\b\\.?)|(customer|member|account) (number|no\\b\\.?))")
    private val TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9/._-]*\\d[A-Za-z0-9/._-]*|\\d")
    private val RF = Regex("\\bRF\\d{2}(?: ?[A-Z0-9]{1,4}){1,6}\\b")
    private val PAYEE = r("^(angaben zum )?(zahlungsempfänger(in)?|empfänger(in)?|kontoinhaber(in)?|begünstigte[rn]?|payee|beneficiary( name)?|account (holder|name|owner)|(konto / )?zahlbar an|pay(able)? to|make payment to|" +
        "name of( the)? account holder|name des kontoinhabers|(op|ten) name van|t\\. ?n\\. ?v\\.|(naam )?rekeninghouder|begunstigde|b[eéÉ]n[eéÉ]ficiaire|titulaire du compte|[aàÀäÄ] l['\u2019]ordre de|beneficiario|intestatario( del)?( conto)?|titular de la cuenta)(?![\\p{L}])|" +
        "\\b(zahlung|überweisung|überweisen( sie)?( bitte)?( den betrag)?) an\\b(?! die folgende| folgende| das)")
    private val FIRM = Regex("\\b(GmbH|mbH|AG|KG|OHG|UG|GbR|PartG|eG|SE|Ltd|LLC|Inc|SARL|BV|NV|Srl)\\b|\\be\\. ?[VK]\\.|\\b(S\\.A|B\\.V|S\\.r\\.l)\\.?")
    private val LABEL = r("^(iban|bic|swift|bank|betrag|amount|konto(nummer)?|blz|verwendungszweck|referenz|reference|zahlungsempfänger|empfänger|kontoinhaber|kreditinstitut|währung|datum|name|rechnungs|kunden|fällig|zahlbar|unterschrift)")
    private val ISSUED = r("\\b(rechnungsdatum|belegdatum|ausstellungsdatum|datum|invoice date|date of issue|issue date|date)\\b")
    private val DUE = r("\\b(zahlbar|zu zahlen|zu begleichen|begleichen sie\\b.*|überweisen\\b.*|zahlung\\b.*|zahlen sie\\b.*) bis( spätestens)?( zum)?\\b|\\bfällig(keit)?(sdatum|stag)?( am| bis| zum| zum:)?\\b|\\bzahlungstermin\\b|\\bzahlungsziel\\b|\\bdue( date| by| on)?\\b|\\b[aàÀäÄ] (r[eéÉ]gler|payer) avant( le)?\\b|\\b(betaal|betalen|voldoen) v[oó][oó]r\\b|\\b(payable|pay|paid) (by|before|until)\\b")
    private val UNTIL = r("\\b(bis( spätestens)?( zum)?|until|by|before)\\s+(?=\\d)")
    private val PAY_WORDS = r("betrag|ausgleich|begleich|überweis|\\bzahl|\\bpay|\\bsettle|\\bamount")
    private val CUT_OFF = r("berücksichtigt|eingegangen|verbucht|gebucht|zahlungseingang|considered|received|processed|credited|booked")
    private val PAYING = r("zahl|überweis|begleich|fällig|netto|\\bpay|\\bdue\\b|\\bsettle|\\bnet\\b")
    private val APPEAL = r("widerspruch|einspruch|widerruf|rückgabe|objection|appeal|withdraw|reklamation")
    private val WITHIN = r("\\b(\\d{1,3}|[a-zäöüß]+) (tagen?|wochen?|days?|weeks?)\\b|\\bnet (\\d{1,3})\\b")
    private val COUNT = mapOf("einer" to 1, "eine" to 1, "zwei" to 2, "drei" to 3, "vier" to 4, "sechs" to 6, "acht" to 8, "zehn" to 10, "vierzehn" to 14, "dreißig" to 30, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "six" to 6, "ten" to 10, "fourteen" to 14, "thirty" to 30)
    private val TAX = Regex("(?:USt|Umsatzsteuer|VAT|UID|TVA|ID-Nr)[^\\n]{0,24}?\\b([A-Z]{2})\\s?U?\\d[\\dA-Z ]{6,12}")
}
