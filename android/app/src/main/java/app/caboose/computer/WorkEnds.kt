package app.caboose.computer

/**
 * Brings the end of each work onto the phone, with every page of the files that did not work. Each page is on the disk before the next one is
 * asked for, so it goes on from there when the app was closed in between. [showList] asks the computer, with the work and `after`.
 */
class WorkEnds(
    private val keep: ComputerKeep,
    private val computer: ComputerId,
    private val now: () -> Long,
    private val showList: suspend (ComputerId, String?) -> ComputerCallResult,
) {
    /**
     * Whether everything that the computer has of this end is on the phone. Only then does the book hear [ComputerBook.stored], and only then
     * may the computer hear `seen`. [shown] is the work in the state, null when it is not there. After false or an error it is tried again.
     */
    suspend fun fetch(work: ComputerId, shown: ComputerWork?): Boolean {
        var kept = keep[computer, work]
        if (kept?.whole == true) return true
        if (shown != null && !WorkRules.isOver(shown)) return false
        if (shown != null && kept?.shown == null)
            kept = keep.change(computer, work, now()) { it.copy(shown = shown.copy(tried = null), tried = shown.tried, whole = shown.tried?.more == null) }
        while (kept?.whole != true) {
            val after = kept?.tried?.more
            kept = when (val said = showList(work, after)) {
                is ComputerCallResult.Tried -> keep.change(computer, work, now()) { it.with(said.content, after) }
                is ComputerCallResult.Fault -> when (said.content.why) {
                    // Nothing failed, or the list is gone there. An older computer has none.
                    ComputerWhy.NotFound, ComputerWhy.Expired, ComputerWhy.CallNotKnown -> keep.change(computer, work, now()) { it.copy(whole = true) }
                    else -> return false
                }
                else -> return false
            }
        }
        return true
    }

    /** A page that does not go on from what is here came twice. One that leads nowhere is the last. */
    private fun KeptWork.with(page: ComputerTried, after: String?): KeptWork {
        if (whole || tried?.more != after) return this
        val all = page.copy(files = tried?.files.orEmpty() + page.files)
        return copy(tried = all, whole = page.more == null || page.more == after)
    }
}
