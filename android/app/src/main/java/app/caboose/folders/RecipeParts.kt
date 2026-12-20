package app.caboose.folders

/**
 * What a page drawn by a [Recipe] shows, block by block, see docs/design/generated-folders.md. A block that the app cannot draw yet draws
 * nothing, and a recipe that leaves nothing to draw is the general folder. Pure.
 */
object RecipeParts {
    sealed interface Part
    /** To pay next: open cases with a pay-by day, soonest first. */
    data class Due(val cases: List<BillCase>) : Part
    /** The cases of one section in [BillCases.order], the first [show] before Show all. A case under To pay next is not here again. */
    data class Bills(val cases: List<BillCase>, val show: Int) : Part
    /** A folder whose bills would be drawn has none yet. */
    data object Empty : Part
    data object Papers : Part
    data object Mails : Part

    /** The parts of [r] for a folder with [cases], or null when nothing of it can be drawn. */
    fun of(r: Recipe, cases: List<BillCase>): List<Part>? {
        val bills = r.blocks.any { it.block == "due" || it.isBills }
        val shown = mutableSetOf<Long>()
        val parts = buildList {
            if (bills && cases.isEmpty()) add(Empty)
            for (b in r.blocks) when {
                b.block == "due" -> BillCases.next(cases, b.show ?: 3).takeIf { it.isNotEmpty() }?.let { add(Due(it)); shown += it.map(BillCase::id) }
                // Each case once on the page: what To pay next has, the section leaves out, and with nothing left there is no section.
                b.isBills -> BillCases.order(cases).filter { it.id !in shown }.takeIf { it.isNotEmpty() }?.let { add(Bills(it, b.show ?: 5)) }
                b.block == "papers" -> add(Papers)
                b.block == "mails" -> add(Mails)
            }
        }
        return parts.distinct().takeIf { it.isNotEmpty() }
    }

    /** A section of bill rows. Their category headings come with bills slice 4; until then one heading holds them all. */
    private val Block.isBills get() = block == "section" && rows == "bill"
}
