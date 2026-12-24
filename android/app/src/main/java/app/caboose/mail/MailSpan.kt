package app.caboose.mail

/** How far a pass over a span came. [left] are the mails it did not get to, [error] what ended it, and [stopped] that its caller did. */
class SpanResult(val uidValidity: Long, val left: Int = 0, val error: Throwable? = null, val stopped: Boolean = false) {
    val whole get() = error == null && !stopped && left == 0
}

/**
 * A whole span of a mailbox, read gently: every pass is one sign-in and one connection, in small steps with a pause between them. What a step
 * gave is the caller's to keep, so a pass that breaks off loses one step. A step that answers false ends the pass.
 */
object MailSpan {
    /** Between two steps. A year of mail is a few minutes of small requests and never a flood. */
    const val PAUSE_MS = 200L
    const val HEADS = "HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID IN-REPLY-TO REFERENCES LIST-ID LIST-UNSUBSCRIBE AUTHENTICATION-RESULTS RESENT-FROM CONTENT-TYPE)"
    /** For a mailbox that is no server, as in a test. */
    private const val ALL = 100_000

    internal fun <T> steps(uids: List<Long>, plan: ReadPlan, most: Int, pause: () -> Unit, fetch: (List<Long>) -> T, step: (List<Long>, T, Int) -> Boolean, validity: Long): SpanResult {
        var pending = uids
        try {
            while (pending.isNotEmpty()) {
                val batch = pending.take(minOf(plan.batch, most))
                val got = fetch(batch)
                plan.onGood()
                pending = pending.drop(batch.size)
                if (!step(batch, got, pending.size)) return SpanResult(validity, pending.size, stopped = true)
                if (pending.isNotEmpty()) pause()
            }
        } catch (e: Exception) { return SpanResult(validity, pending.size, e) }
        return SpanResult(validity)
    }

    /**
     * The headers of all mails that fit [criteria], newest first, without those that [known] has for this UIDVALIDITY. [step] gets each batch
     * and how many are still to come. An error before the first step is thrown.
     */
    fun heads(box: MailBackend, criteria: String, known: (Long) -> Set<Long>, plan: ReadPlan = ReadPlan(), pause: () -> Unit = { Thread.sleep(PAUSE_MS) }, step: (List<Full>, Int) -> Boolean): SpanResult {
        if (box is ImapBackend) return box.heads(criteria, known, plan, pause, step)
        val had = known(0); val got = box.list("all", criteria, ALL).filter { it.header.uid !in had }.sortedByDescending { it.header.dateMs }
        return SpanResult(0, stopped = !step(got, 0))
    }

    /** The mails [uids] with the start of their text. [step] gets those that were asked for and those that are still there. A mailbox that numbers its mails anew gives none. */
    fun bodies(box: MailBackend, uids: List<Long>, uidValidity: Long, plan: ReadPlan = ReadPlan(), pause: () -> Unit = { Thread.sleep(PAUSE_MS) }, step: (List<Long>, List<Full>) -> Boolean): SpanResult {
        if (uids.isEmpty()) return SpanResult(uidValidity)
        if (box is ImapBackend) return box.bodies(uids, uidValidity, plan, pause, step)
        val want = uids.toSet(); val all = box.list("all", "UID " + uids.joinToString(","), ALL).filter { it.header.uid in want }.associateBy { it.header.uid }
        return steps(uids, plan, ReadPlan.BODY_BATCH, {}, { b -> b.mapNotNull(all::get) }, { b, got, _ -> step(b, got) }, 0)
    }
}
