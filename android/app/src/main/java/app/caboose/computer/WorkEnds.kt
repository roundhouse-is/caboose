package app.caboose.computer

/** What is known of the end of a work. Only after [Here] the book hears [ComputerBook.stored], and only then may the computer hear `seen`. */
enum class EndOf {
    /** Everything that the computer has of it is on the phone. */
    Here,
    /** It still goes on, or no answer came. Ask again later. */
    NotYet,
    /** The computer has neither the work nor its list. The page says that the end is not known, and never that all is done. */
    NotKnown,
}

/**
 * Brings the end of each work onto the phone, with every page of the files that did not work. Each page is on the disk before the next one is
 * asked for, so it goes on from there when the app was closed in between. [showList] asks the computer, with the work and `after`. [state]
 * takes the works of its state anew, null when none came.
 */
class WorkEnds(
    private val works: KeptWorks,
    private val now: () -> Long,
    private val state: suspend () -> List<ComputerWork>?,
    private val showList: suspend (ComputerId, String?) -> ComputerCallResult?,
) {
    /** [shown] is the work in the last state, null when it is not there: then the state is taken again, because the list alone does not say how it ended. */
    suspend fun fetch(work: ComputerId, shown: ComputerWork?): EndOf {
        var kept = works[work]
        if (kept?.whole == true) return EndOf.Here
        val end = shown ?: kept?.shown ?: (state() ?: return EndOf.NotYet).firstOrNull { it.work == work }
        if (end != null && !WorkRules.isOver(end)) return EndOf.NotYet
        if (end != null && kept?.shown == null)
            kept = works.change(work, now()) { k -> k.copy(shown = end.copy(tried = null), tried = end.tried, whole = end.tried?.let { it.more == null || it.files.size >= minOf(it.failed, MOST) } != false) }
        val asked = mutableSetOf<String?>()
        var anew = false
        // The mark that the computer refused. The pages of before stay until the first new one is here: it may have none any more.
        var old: String? = null
        while (kept?.whole != true) {
            val after = if (old == null) kept?.tried?.more else null
            // The rest comes with the next look.
            if (asked.size == PAGES) return EndOf.NotYet
            asked += after
            kept = when (val said = showList(work, after)) {
                is ComputerCallResult.Tried -> works.change(work, now()) { if (old != null && !it.whole && it.tried?.more == old) it.copy(tried = null).with(said.content, null, asked) else it.with(said.content, after, asked) }.also { old = null }
                is ComputerCallResult.Fault -> when (said.content.why) {
                    // The mark is of another list. That one cannot go on, so all of it is fetched once more.
                    ComputerWhy.Changed -> {
                        if (after == null || anew) return EndOf.NotYet
                        anew = true
                        asked.clear()
                        old = after
                        kept
                    }
                    // The computer does not have it any more: what is here is all. Before contract 3 it has no such list.
                    ComputerWhy.NotFound, ComputerWhy.Expired, ComputerWhy.CallNotKnown ->
                        if (kept?.shown == null) return EndOf.NotKnown else works.change(work, now()) { it.copy(whole = true) }
                    else -> return EndOf.NotYet
                }
                else -> return EndOf.NotYet
            }
        }
        return EndOf.Here
    }

    /**
     * A page that does not go on from what is here came twice. The last one is the one that says so, that has nothing, that leads back to a
     * page of before, or that brings all that failed. [MOST] ends it in any case.
     */
    private fun KeptWork.with(page: ComputerTried, after: String?, asked: Set<String?>): KeptWork {
        if (whole || tried?.more != after) return this
        val here = tried?.files.orEmpty()
        val back = page.more != null && page.more in asked
        val files = here + if (back) page.files.filter { it !in here } else page.files
        val all = files.size >= minOf(page.failed, MOST)
        return copy(tried = page.copy(files = files.take(MOST), more = page.more.takeUnless { all }), whole = all || page.more == null || back || page.files.isEmpty())
    }

    private companion object {
        /** A job has at most 500 files, a zip 5,000, and a sort as many as lie in its folder. What is over it stays in `failed`. */
        const val MOST = 10_000
        /** In one go. Full ones would be 50. */
        const val PAGES = 200
    }
}
