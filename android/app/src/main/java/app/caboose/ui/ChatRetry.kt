package app.caboose.ui

/** The eye of a tap on Try again: Trying... stays a moment, and Still not answering. Tried just now. is for this server only and only a minute. */
data class ChatRetry(
    val step: Step = Step.Away,
    val server: String = "",
    val startedAt: Long = 0L,
    val at: Long = 0L,
    val token: Long = 0L,
) {
    enum class Step { Away, Trying, StillAway }
    val trying get() = step == Step.Trying
    val stillAway get() = step == Step.StillAway
    /** What this line shows now: nothing after another server or an answer, and not "just now" after a minute. */
    fun shown(server: String, link: Link, now: Long): ChatRetry =
        if (this.server != server || link != Link.Down || (step == Step.StillAway && now - at >= JUST_NOW_MS)) Away else this

    companion object {
        const val TRY_MS = 500L
        const val JUST_NOW_MS = 60_000L
        val Away = ChatRetry()
    }
}
