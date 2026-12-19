package app.caboose.folders

/** The automatic tries after a mailbox fault, and the causes that wait for something else instead of a clock. */
object ReadRetry {
    private val ladderMinutes = intArrayOf(1, 5, 15, 60, 360)
    private const val SLOW_DOWN_MIN = 15
    private const val OPENING_MS = 60_000L
    private const val SLOW_DOWN_MS = SLOW_DOWN_MIN * 60_000L

    /** The kept try state of one folder and mailbox. [failures] counts tries since the last good step. */
    data class TryState(val cause: ReadCause? = null, val failures: Int = 0, val lastFailedAt: Long = 0)

    fun afterGood(): TryState = TryState()

    fun afterFailure(previous: TryState, cause: ReadCause, now: Long): TryState =
        previous.copy(cause = cause, failures = previous.failures + 1, lastFailedAt = now)

    /** Minutes until the next try, or null when only a sign-in, a fixed connection or the network starts it. */
    fun minutes(cause: ReadCause, failures: Int): Int? = when (cause) {
        ReadCause.NO_INTERNET, ReadCause.SIGNED_OUT, ReadCause.CERT -> null
        ReadCause.ASKED_TO_SLOW_DOWN -> maxOf(SLOW_DOWN_MIN, ladder(failures))
        ReadCause.SLOW, ReadCause.UNREACHABLE, ReadCause.SERVER, ReadCause.OTHER -> ladder(failures)
    }

    private fun ladder(failures: Int): Int = ladderMinutes[(failures.coerceIn(1, ladderMinutes.size)) - 1]

    fun waitMs(cause: ReadCause?, failures: Int): Long? = cause?.let { minutes(it, failures)?.let { m -> m * 60_000L } }

    fun nextAt(state: TryState, now: Long): Long? = waitMs(state.cause, state.failures)?.let { now + it }

    /**
     * True when a pass may start. Opening a folder starts one after the last try failed more than a minute ago (at least fifteen minutes
     * after the server asked to slow down). [networkBack] starts a folder that waited for the network. Signed out and certificate wait
     * for their own event.
     */
    fun due(state: TryState, now: Long, opening: Boolean = false, networkBack: Boolean = false): Boolean {
        val cause = state.cause ?: return false
        if (networkBack && cause == ReadCause.NO_INTERNET) return true
        if (minutes(cause, state.failures) == null) return false
        if (opening) {
            val least = if (cause == ReadCause.ASKED_TO_SLOW_DOWN) SLOW_DOWN_MS else OPENING_MS
            return now - state.lastFailedAt > least
        }
        val wait = waitMs(cause, state.failures) ?: return false
        return now - state.lastFailedAt >= wait
    }
}
