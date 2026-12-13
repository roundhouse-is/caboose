package app.caboose.mail

/** The folder position after a job: where the next one starts. */
data class Watermark(val uidValidity: Long, val lastUid: Long)

/** What one job reads. [reset] means the watermark moves to "now" and nothing is replayed. */
data class SyncPlan(val reset: Boolean, val afterUid: Long)

object Sync {
    const val CATCHUP_DAYS = 3
    const val CATCHUP_MAX = 50
    const val POLL_MIN = 15
    const val BACKOFF_MAX_MIN = 240

    /** First run and a changed UIDVALIDITY both start from now. A UID from the old validity means nothing. */
    fun plan(prev: Watermark?, box: Mailbox): SyncPlan =
        if (prev == null || prev.uidValidity == 0L || prev.uidValidity != box.uidValidity) SyncPlan(true, maxOf(0L, box.uidNext - 1)) else SyncPlan(false, prev.lastUid)

    /** After an outage: the newest [CATCHUP_MAX] messages from the last [CATCHUP_DAYS] days, oldest first. */
    fun catchUp(found: List<Header>, nowMs: Long): List<Header> {
        val cutoff = nowMs - CATCHUP_DAYS * 86_400_000L
        return found.filter { it.dateMs >= cutoff }.sortedByDescending { it.uid }.take(CATCHUP_MAX).sortedBy { it.uid }
    }

    /** The highest UID the job has seen, or the old mark when it saw none. */
    fun advance(prev: Long, seen: List<Long>): Long = maxOf(prev, seen.maxOrNull() ?: prev)

    /** 15, 30, 60, 120, 240 minutes and no more. */
    fun backoff(currentMin: Int): Int = if (currentMin < POLL_MIN) POLL_MIN * 2 else minOf(BACKOFF_MAX_MIN, currentMin * 2)

    fun due(nextAt: Long, now: Long) = now >= nextAt

    /** A fault raises one notification per cause. */
    fun shouldNotifyFault(lastCause: String, cause: String) = cause.isNotBlank() && cause != lastCause
}
