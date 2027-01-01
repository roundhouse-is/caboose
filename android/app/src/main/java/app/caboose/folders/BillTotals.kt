package app.caboose.folders

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * The month line of Your bills (docs/design/bills-folder.md, slice 4): what is due and what was paid this month, per currency, each case once,
 * and only amounts that were checked. A bill whose amount did not agree with its paper is not counted, and the line says so. No budget, no
 * chart and no advice. The cases are under `totals` in bills.json, which both apps are held to. Pure.
 */
object BillTotals {
    /** The line under a case in Not counted while its paper waits for Compare. */
    const val WAITING = "Waiting for your answer: is this the same bill?"
    data class Money(val currency: String, val cents: Long)

    /**
     * [open] are the cases that are due by the end of the month, late ones from before it too, since they are still owed. [paid] are those the
     * person marked paid in the month. [check] are the cases of both whose amount is not checked. [due] and [settled] add up the others.
     */
    data class Month(val name: String, val open: List<BillCase>, val paid: List<BillCase>, val check: List<BillCase>, /** Cases whose paper is still to be compared with an earlier bill, see [BillJoin], or that may be paid already, see [BillCase.asked]: not counted until the person answers. */ val waiting: List<BillCase>, val due: List<Money>, val settled: List<Money>, /** Old bills of which nobody knows whether they are paid: not counted as due. */ val unknown: List<BillCase> = emptyList(),
        /** Those of [open] and [paid] that are sure but for the money of their sum, see [coin]. They stand by themselves, and are in neither [due] nor [settled]. */ val coinless: List<BillCase> = emptyList(),
        /** Non-zero insurer rest excluded from owner spend totals, grouped by currency. */ val insurerRest: List<Money> = emptyList(),
        /** Expected insurer refunds waiting on their own separate line (never netted against cash paid), grouped by refund currency. */ val refundWaiting: List<Money> = emptyList(),
        /** Count of paid-full bills waiting for a refund whose sum is not stated yet. */ val refundUnstated: Int = 0)

    fun month(cases: List<BillCase>, today: LocalDate): Month {
        val here = YearMonth.from(today)
        val (unknown, open) = cases.filter { it.open && it.due != null && YearMonth.from(it.due) <= here && !it.info.unstatedShare && !it.info.shareCurrencyMismatch }.partition { it.unknown }
        val unstatedOpen = cases.filter { it.open && (it.info.unstatedShare || it.info.shareCurrencyMismatch) && (it.due == null || YearMonth.from(it.due) <= here) }
        val paid = cases.filter { c ->
            !c.open && !c.info.isInsurerPaysAll && c.paid != null && YearMonth.from(c.paid) == here &&
                (c.info.paper != BillPaper.DEBIT || c.paid <= today)
        }
        // A bill to pay that nothing names stands under Have a look, and what stands there is in no sum.
        fun sure(c: BillCase) = !c.info.check && !c.info.unstatedShare && !c.info.shareCurrencyMismatch && cents(c.info.payableAmount) != null && c.compare == null && !(c.open && BillsPage.nameless(c))
        // Whether there is anything to pay is asked about an old bill too.
        val (doubt, old) = unknown.filter { it.asked == null && it.compare == null }.partition { BillsPage.doubted(it.info) }
        fun sum(l: List<BillCase>) = l.filter { sure(it) && !it.info.isInsurerPaysAll && it.info.payableCurrency.isNotEmpty() }
            .groupBy { it.info.payableCurrency }.toSortedMap().map { (cur, v) -> Money(cur, v.sumOf { cents(it.info.payableAmount)!! }) }
        // A part counts in the month in which it was paid, also of a bill that is still open, and the last of a bill in that of its word.
        fun parts(c: BillCase): List<Pair<LocalDate?, Long>> = c.rest?.let { r -> r.paid.filter { !it.credit }.map { FolderCheck.date(it.day) to it.cents } + if (c.open || r.left == 0L) emptyList() else listOf(c.paid to r.left) }.orEmpty()
        val part = cases.filter { it.rest != null && sure(it) && it.info.payableCurrency.isNotEmpty() }.flatMap { c -> parts(c).filter { (d, _) -> d != null && YearMonth.from(d) == here }.map { Money(c.info.payableCurrency, it.second) } }
        val settled = (sum(paid.filter { it.rest == null }) + part).groupBy { it.currency }.toSortedMap().map { (cur, l) -> Money(cur, l.sumOf { it.cents }) }
        // Non-zero insurer rest across the month's split bills and insurer-pays-all bills, never mixing currencies.
        val insurerAllInMonth = cases.filter { c ->
            c.info.isInsurerPaysAll && !c.info.check && c.compare == null &&
                (c.due?.let { YearMonth.from(it) <= here } == true || c.paid?.let { YearMonth.from(it) == here } == true)
        }
        val insurerRest = (open + paid + insurerAllInMonth).distinctBy { it.id }
            .filter { !it.info.check && it.compare == null && it.info.currency.isNotEmpty() }
            .mapNotNull { c ->
                val restCents = c.info.insurerRest.takeIf { it.isNotEmpty() }?.let(::cents)?.takeIf { it > 0L } ?: return@mapNotNull null
                Money(c.info.currency, restCents)
            }
            .groupBy { it.currency }.toSortedMap().map { (cur, l) -> Money(cur, l.sumOf { it.cents }) }
        // Expected refunds wait on their own separate line in their own currency until matched or marked received.
        val refundWaiting = cases.filter { it.info.isRefundCase && it.info.refundState == FolderBill.REFUND_EXPECTED && it.info.refundCurrency.isNotEmpty() }
            .mapNotNull { c -> cents(c.info.refundExpected)?.takeIf { it > 0L }?.let { Money(c.info.refundCurrency, it) } }
            .groupBy { it.currency }.toSortedMap().map { (cur, l) -> Money(cur, l.sumOf { it.cents }) }
        val refundUnstated = cases.count { it.info.isRefundCase && it.info.refundState == FolderBill.REFUND_UNSTATED }
        return Month(today.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH), BillCases.order(open), BillCases.order(paid),
            BillCases.order((open + paid).filter { !sure(it) && it.compare == null } + doubt + unstatedOpen),
            BillCases.order((open + paid).filter { it.compare != null } + unknown.filter { it.asked != null || it.compare != null }),
            sum(open), settled, BillCases.order(old), BillCases.order((open + paid).filter { sure(it) && it.info.payableCurrency.isEmpty() }),
            insurerRest = insurerRest, refundWaiting = refundWaiting, refundUnstated = refundUnstated)
    }

    /** "December: 234.89 EUR due, 211.85 EUR paid. 1 bill still needs a check, so it is not in this total." Null when there is nothing to say. */
    fun line(m: Month): String? = body(m)?.let { "${m.name}: $it" }

    /** The line without the month, for the month page that already has the month as its title. */
    fun body(m: Month): String? {
        val currencies = (m.due.map { it.currency } + m.settled.map { it.currency }).distinct().sorted()
        val sums = (currencies.map { c ->
            listOfNotNull(m.due.firstOrNull { it.currency == c }?.let { "${text(it)} due" }, m.settled.firstOrNull { it.currency == c }?.let { "${text(it)} paid" }).joinToString(", ")
        } + m.coinless.map { "${plain(it)} ${if (it.open) "due" else "paid"}, $NO_COIN" }).joinToString("; ")
        val n = m.check.size
        val unchecked = if (n == 0) null else if (n == 1) "1 bill still needs a check, so it is not in this total." else "$n bills still need a check, so they are not in this total."
        val w = m.waiting.size
        val waits = if (w == 0) null else if (w == 1) "1 bill is waiting for your answer, so it is not in this total." else "$w bills are waiting for your answer, so they are not in this total."
        val u = m.unknown.size
        val old = if (u == 0) null else if (u == 1) "1 old bill may be paid already, so it is not in this total." else "$u old bills may be paid already, so they are not in this total."
        val notes = listOfNotNull(unchecked, waits, old)
        if (sums.isEmpty() && notes.isEmpty()) return null
        return (listOfNotNull(if (sums.isEmpty()) null else "$sums.") + notes).joinToString(" ")
    }

    internal const val NO_COIN = "currency not read"
    private fun plain(c: BillCase) = text(Money("", cents(c.info.amount) ?: 0))
    /** The row of a bill whose sum has no currency: "1,199.00, currency not read" and "Paid: Quill Books". */
    fun coinless(c: BillCase): Pair<String, String> = "${plain(c)}, $NO_COIN" to "${if (c.open) "To pay" else "Paid"}: ${c.name}"
    /**
     * The currency of the bill [i], or when nothing stands at its sum the one that is certain: the only one that the [texts] of its papers name, and
     * when they name none the only one of all the [others] of its company. Blank when nobody can say it. It is never guessed.
     */
    fun coin(i: FolderBill.Info, texts: List<String>, others: List<FolderBill.Info>): String {
        if (i.currency.isNotEmpty() || cents(i.amount) == null) return i.currency
        val own = texts.flatMap { it.lines() }.flatMap(app.caboose.scan.Amounts::of).mapNotNull { it.currency }.distinct(); if (own.isNotEmpty()) return own.singleOrNull().orEmpty()
        val key = BillSections.merchantKey(i.payee).ifEmpty { return "" }
        return others.filter { BillSections.merchantKey(it.payee) == key }.map { it.currency }.filter { it.isNotEmpty() }.distinct().singleOrNull().orEmpty()
    }

    private val plain = Regex("""\d+(\.\d{1,2})?""")
    /** The amount of a bill in cents, from "1,250.00" or "84.00", or null when it is not a plain number. */
    fun cents(amount: String): Long? {
        val s = amount.replace(",", "")
        if (!plain.matches(s)) return null
        val units = s.substringBefore('.').toLongOrNull() ?: return null
        val cents = s.substringAfter('.', "").padEnd(2, '0').toLong()
        return units * 100 + cents
    }

    /** The [amount] of a bill with its [currency] as it is shown, or as the paper has it when it is no plain number. */
    fun shown(amount: String, currency: String): String = cents(amount)?.takeIf { '.' in amount }?.let { text(Money(currency, it)) } ?: listOf(amount, currency).filter(String::isNotEmpty).joinToString(" ")

    /** "1,250.00 EUR": thousands apart by a comma, two decimals, then the currency when there is one. */
    fun text(m: Money): String {
        val units = (m.cents / 100).toString().reversed().chunked(3).joinToString(",").reversed()
        return listOf("$units.${(m.cents % 100).toString().padStart(2, '0')}", m.currency).filter(String::isNotEmpty).joinToString(" ")
    }
}
