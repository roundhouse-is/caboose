package app.caboose.folders

/**
 * What a page drawn by a [Recipe] shows, block by block, see docs/design/generated-folders.md. A block that the app cannot draw yet draws
 * nothing, and a recipe that leaves nothing to draw is the general folder. The words are in [BillsPage] and [People]. Pure.
 */
object RecipeParts {
    sealed interface Part
    /** One question about the bills that were found long after their day. */
    data class Old(val cases: List<BillCase>) : Part
    /** To pay next: every bill to pay, soonest first. The first [show] are drawn, the rest is behind "2 more". With [card] the first one stands out, with its buttons. */
    data class Due(val cases: List<BillCase>, val show: Int, val card: Boolean) : Part
    /** Have a look: the bills with something missing, and how many senders may have sent bills. */
    data class Look(val cases: List<BillCase>, val senders: Int) : Part
    /** The month: what is to pay and what was paid, and what is [notCounted]. */
    data class Totals(val month: BillTotals.Month, val notCounted: String) : Part
    data class Subs(val subs: List<BillsPage.Taken>) : Part
    /** Recurring merchant series with multi-charge history, plus any ungrouped debit subscriptions. */
    data class Recurring(val series: List<BillSeries.Series>, val extraSubs: List<BillsPage.Taken> = emptyList()) : Part
    /** The one row that opens every bill by section. */
    data class All(val line: String) : Part
    /** The one quiet row that opens the invoices that the person sent. */
    data class Sent(val line: String) : Part
    /** A folder whose bills would be drawn has none yet. */
    data object Empty : Part
    /** Your people: who has something in the next days. */
    data class Coming(val rows: List<People.Row>) : Part
    /** Your people: everybody on the list from A to Z, and how many are put away. */
    data class Everybody(val rows: List<People.Row>, val away: Int) : Part
    data object Papers : Part
    data object Mails : Part

    /**
     * The parts of [r] for a folder with [cases], or null when nothing of it can be drawn. [senders] are those whose mails may be bills. While the
     * [first] look goes on there is no month and no question about old bills: half a sum is a wrong sum, and a reminder may still come.
     */
    fun of(r: Recipe, cases: List<BillCase>, today: java.time.LocalDate, senders: Int = 0, first: Boolean = false, sent: Int = 0, series: List<BillSeries.Series> = emptyList()): List<Part>? {
        // A bill holds its papers and mails, so a page of bills has no lists of them.
        val bills = r.blocks.any { it.block == "due" || it.isBills }
        val parts = buildList {
            if (bills && cases.isEmpty() && senders == 0 && sent == 0) add(Empty)
            var all: All? = null
            for (b in r.blocks) when {
                b.block == "due" -> {
                    val old = if (first) emptyList() else BillsPage.old(cases)
                    if (old.isNotEmpty()) add(Old(old))
                    BillsPage.next(cases).takeIf { it.isNotEmpty() }?.let { add(Due(it, b.show ?: 3, card = old.isEmpty())) }
                    BillsPage.needs(cases).let { if (it.isNotEmpty() || senders > 0) add(Look(it, senders)) }
                }
                b.block == "totals" -> if (!first) BillTotals.month(cases, today).let { m -> if (m.due.isNotEmpty() || m.settled.isNotEmpty() || m.coinless.isNotEmpty() || m.insurerRest.isNotEmpty() || m.refundWaiting.isNotEmpty() || m.refundUnstated > 0) add(Totals(m, BillsPage.notCounted(cases, m.unknown.size))) }
                b.isBills -> all = BillsPage.allLine(cases, today)?.let(::All)
                b.isSubs -> if (series.isNotEmpty()) {
                    val inSeries = series.flatMapTo(HashSet()) { s -> s.cases.map { it.id } }
                    val extra = BillsPage.taken(cases, today).filter { it.sub.id !in inSeries }
                    add(Recurring(series, extra))
                } else {
                    BillsPage.taken(cases, today).takeIf { it.isNotEmpty() }?.let { add(Subs(it)) }
                }
                b.block == "papers" -> if (!bills) add(Papers)
                b.block == "mails" -> if (!bills) add(Mails)
            }
            all?.let(::add)
            if (bills && sent > 0) add(Sent(BillsPage.sentLine(sent)))
        }
        return parts.distinct().takeIf { it.isNotEmpty() }
    }

    /** The parts of [r] for Your people. A folder with nobody in it has the first visit alone. */
    fun people(r: Recipe, book: People.Book): List<Part> = if (book.people.isEmpty() && book.away.isEmpty()) listOf(Empty) else r.blocks.filter { it.block == "section" }.mapNotNull { b ->
        when (b.of) {
            "coming_up" -> Coming(book.coming).takeIf { it.rows.isNotEmpty() }
            "people" -> Everybody(book.all, book.away.size)
            else -> null
        }
    }

    /** A section of bill rows. */
    private val Block.isBills get() = block == "section" && rows == "bill"
    private val Block.isSubs get() = block == "section" && rows == "subscription"
}
