package app.caboose.folders

/**
 * What a page drawn by a [Recipe] shows, block by block, see docs/design/generated-folders.md. A block that the app cannot draw yet draws
 * nothing, and a recipe that leaves nothing to draw is the general folder. Pure.
 */
object RecipeParts {
    sealed interface Part
    /** To pay next: open cases with a pay-by day, soonest first. */
    data class Due(val cases: List<BillCase>) : Part
    /** The month line under To pay next, and the month it opens. */
    data class Totals(val month: BillTotals.Month) : Part
    /**
     * The cases of one section in [BillCases.order], the first [show] before Show all. A case under To pay next is not here again. [section] is
     * the key of a [BillSections] section, or blank for one list of every case.
     */
    data class Bills(val cases: List<BillCase>, val show: Int, val section: String = "") : Part
    /** Subscriptions drawn as subscription rows, soonest next charge first, with the total line at the top of the section. */
    data class Subs(val subs: List<BillSubs.Sub>, val show: Int, val total: String) : Part
    /** A folder whose bills would be drawn has none yet. */
    data object Empty : Part
    data object Papers : Part
    data object Mails : Part

    /** The parts of [r] for a folder with [cases], or null when nothing of it can be drawn. [none] is true when the folder holds nothing at all, no paper and no mail: with papers found but no bill, the empty card would say "No bills yet" of a folder that has some. */
    fun of(r: Recipe, cases: List<BillCase>, today: java.time.LocalDate, none: Boolean = true): List<Part>? {
        val bills = r.blocks.any { it.block == "due" || it.isBills || it.isSubs }
        val hasSubs = r.blocks.any { it.isSubs }
        val shown = mutableSetOf<Long>()
        val parts = buildList {
            if (bills && cases.isEmpty() && none) add(Empty)
            for (b in r.blocks) when {
                b.block == "due" -> BillCases.next(cases, b.show ?: 3).takeIf { it.isNotEmpty() }?.let { add(Due(it)); shown += it.map(BillCase::id) }
                // Each case once on the page: what To pay next has, the section leaves out, and with nothing left there is no section.
                b.block == "totals" -> BillTotals.month(cases, today).takeIf { BillTotals.line(it) != null }?.let { add(Totals(it)) }
                b.isBills && b.by == "category" -> {
                    // A section with nothing in it is not drawn. A subscription block draws the subscriptions section itself.
                    val rest = BillCases.order(cases).filter { it.id !in shown }
                    for (s in BillSections.all) {
                        if (hasSubs && s.key == BillSections.SUBSCRIPTIONS) continue
                        rest.filter { it.section == s.key }.takeIf { it.isNotEmpty() }?.let { add(Bills(it, b.show ?: 5, s.key)) }
                    }
                }
                b.isBills -> BillCases.order(cases).filter { it.id !in shown }.takeIf { it.isNotEmpty() }?.let { add(Bills(it, b.show ?: 5)) }
                b.isSubs -> {
                    val all = BillSubs.of(cases, today)
                    val rest = all.filter { it.id !in shown }
                    if (rest.isNotEmpty()) {
                        add(Subs(rest, b.show ?: 5, BillSubs.total(all).orEmpty()))
                        shown += rest.map { it.id }
                    }
                }
                b.block == "papers" -> add(Papers)
                b.block == "mails" -> add(Mails)
            }
        }
        return parts.distinct().takeIf { it.isNotEmpty() }
    }

    /** A section of bill rows: one for each category when it says `by` category, else one list. */
    private val Block.isBills get() = block == "section" && rows == "bill"
    private val Block.isSubs get() = block == "section" && rows == "subscription"
}
