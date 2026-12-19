package app.caboose.mail

/**
 * Reading a folder's mail in small kept steps. Pure: the bank of tests holds the batches and the kept cursors to the same numbers as the
 * iPhone app. A slow step halves the batch; two good steps double it, up to [MAX_BATCH]. A cursor says how far a mailbox got.
 */
class ReadPlan(initialBatch: Int = MAX_BATCH) {
    var batch: Int = initialBatch.coerceIn(MIN_BATCH, MAX_BATCH)
        private set
    private var good = 0

    /** A step that got no answer in time: smaller steps follow. */
    fun onSlow(): Int {
        batch = maxOf(MIN_BATCH, batch / 2)
        good = 0
        return batch
    }

    /** A step that worked: after two of them in a row the batch doubles, up to the cap. */
    fun onGood(): Int {
        good += 1
        if (good >= 2) {
            batch = minOf(MAX_BATCH, batch * 2)
            good = 0
        }
        return batch
    }

    fun next(remaining: List<Long>): List<Long> = remaining.take(batch)

    /** What is kept per folder and mailbox after every step. */
    data class Cursor(
        val since: String = "",
        val uidValidity: Long = 0,
        /** UIDs left to fetch, newest first. */
        val pending: List<Long> = emptyList(),
        val oldestDone: Long = 0,
    )

    data class Resume(val startsOver: Boolean, val cursor: Cursor, val skipped: List<Long> = emptyList())

    companion object {
        const val MAX_BATCH = 25
        const val MIN_BATCH = 3
        const val BODY_BATCH = 10
        const val STEP_MS = 30_000L

        /** One UID SEARCH per mailbox: the terms joined by OR, the window as SINCE, newest first. */
        fun search(terms: List<String>, since: String): String = ImapSearch.any(terms, since)

        fun start(since: String, uidValidity: Long, uids: List<Long>): Cursor =
            Cursor(since, uidValidity, uids.distinct().sortedDescending(), 0)

        /** After [fetched] finished, they leave the pending list. [oldestDone] is the lowest UID that is done. */
        fun done(cursor: Cursor, fetched: List<Long>): Cursor {
            if (fetched.isEmpty()) return cursor
            val set = fetched.toSet()
            val old = cursor.oldestDone
            val low = fetched.minOrNull() ?: 0
            return cursor.copy(pending = cursor.pending.filterNot { it in set }, oldestDone = if (old == 0L) low else minOf(old, low))
        }

        /**
         * Where the next pass starts. With the same UIDVALIDITY it starts at the first UID not done. A changed UIDVALIDITY starts that
         * mailbox again; a mail that is already in the folder is known by its Message-ID and skipped, not read twice.
         */
        fun resume(cursor: Cursor?, uidValidity: Long, uids: List<Long>, known: Map<Long, String> = emptyMap(), already: Set<String> = emptySet()): Resume {
            if (cursor != null && cursor.uidValidity == uidValidity) return Resume(false, cursor)
            val all = uids.distinct().sortedDescending()
            val skipped = all.filter { uid -> known[uid]?.let { it in already } == true }
            val skip = skipped.toSet()
            return Resume(true, Cursor(cursor?.since.orEmpty(), uidValidity, all.filterNot { it in skip }, 0), skipped)
        }
    }
}
