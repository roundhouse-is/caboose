package app.caboose.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A research run as it shows in the thread. It lives in one message (`kind = "research"`, role `system`, so no
 * model ever reads it), rewritten in place as the run moves. The report itself is a separate assistant message.
 */
@Serializable
data class ResearchRun(
    val question: String,
    /** plan | queued | working | writing | done | stopped | failed */
    val status: String = PLAN,
    val stage: String = "",
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val found: Int = 0,
    val gaps: Boolean = false,
    val reason: String = "",
    /** What was asked back, what the user answered, and the plan they approve. */
    val questions: List<String> = emptyList(),
    val answers: String = "",
    val subs: List<String> = emptyList(),
    val sources: List<String> = emptyList(),
    val expected: String = "",
    /** The search service that bills the user for this plan, named on its card. Blank when searching is free. */
    val paidBy: String = "",
) {
    companion object {
        /** Checking whether the question needs clarifying, then drafting the plan. Nothing is searched. */
        const val PREP = "prep"
        /** Waiting for the user to answer up to three questions. */
        const val CLARIFY = "clarify"
        const val PLAN = "plan"
        const val QUEUED = "queued"
        const val WORKING = "working"
        const val WRITING = "writing"
        const val DONE = "done"
        const val STOPPED = "stopped"
        const val FAILED = "failed"
        /** A run takes 5 minutes at most. A job still "running" long after that was cut off with its process. */
        const val STALE_MS = 20 * 60_000L
        const val PREP_STALE_MS = 2 * 60_000L
    }

    val active get() = status == QUEUED || status == WORKING || status == WRITING
    val preparing get() = status == PREP
}

object ResearchJob {
    const val KIND = "research"
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(j: ResearchRun) = json.encodeToString(j)
    fun decode(s: String): ResearchRun? = runCatching { json.decodeFromString<ResearchRun>(s) }.getOrNull()

    /** The question as the plan and the engine see it: what was asked, plus the user's answers. */
    fun asked(j: ResearchRun) = ResearchPrep.refine(j.question, j.answers)

    fun workName(messageId: Long) = "research-$messageId"

    /** Not running now, but it starts by itself when it can. */
    fun waiting(j: ResearchRun, why: String = "Waiting for the server") = j.copy(status = ResearchRun.QUEUED, stage = why, endedAt = 0, reason = "")

    /** The worker was stopped. Only a cancel is the end: after a lost network or a system stop, Android starts the job again. */
    fun interrupted(j: ResearchRun, cancelled: Boolean, now: Long) =
        if (cancelled) j.copy(status = ResearchRun.STOPPED, stage = "", endedAt = now) else waiting(j, "Waiting to start again")

    /** The end of a run that read [sources] pages. A run that read none has no report. [refused] says why the search itself did not work. */
    fun ended(j: ResearchRun, sources: Int, partial: Boolean, now: Long, refused: String = "") =
        if (sources == 0) j.copy(status = ResearchRun.FAILED, stage = "", endedAt = now, found = 0, reason = refused.ifBlank { "No usable sources were found, so there is no report." })
        else j.copy(status = ResearchRun.DONE, stage = "", endedAt = now, found = sources, gaps = partial)

    /** A job that was running when its process died shows as failed instead of working for ever. One that waits may wait long. */
    fun effective(j: ResearchRun, now: Long): ResearchRun =
        when {
            j.active && j.status != ResearchRun.QUEUED && j.startedAt > 0 && now - j.startedAt > ResearchRun.STALE_MS -> j.copy(status = ResearchRun.FAILED, reason = "Interrupted. Run it again.")
            j.preparing && j.startedAt > 0 && now - j.startedAt > ResearchRun.PREP_STALE_MS -> j.copy(status = ResearchRun.FAILED, reason = "Interrupted. Run it again.")
            else -> j
        }

    /** Word beside the lamp. */
    fun label(j: ResearchRun) = when (j.status) {
        ResearchRun.PREP -> "PLANNING"
        ResearchRun.CLARIFY -> "NEEDS YOU"
        ResearchRun.PLAN -> "PLAN READY"
        ResearchRun.QUEUED -> "WAITING"
        ResearchRun.WORKING -> "WORKING"
        ResearchRun.WRITING -> "WRITING"
        ResearchRun.DONE -> if (j.gaps) "DONE, GAPS" else "DONE"
        ResearchRun.STOPPED -> "STOPPED"
        else -> "FAILED"
    }

    /** What a run can cost at most, from the budget the engine enforces. The engine may finish sooner. */
    fun estimate(b: ResearchBudget = ResearchBudget()) =
        "Up to ${b.timeMs / 60_000} min, from up to ${b.maxSources} sources."

    /** The engine's progress lines mapped to a status. */
    fun statusOf(stage: String) = if (stage.startsWith("Writing")) ResearchRun.WRITING else ResearchRun.WORKING

    /** "Report ready" and its gap variant, for the notification. */
    fun doneTitle(j: ResearchRun) = if (j.gaps) "Report ready, with gaps" else "Report ready"

    fun doneText(j: ResearchRun): String {
        val mins = ((j.endedAt - j.startedAt) / 60_000L).coerceAtLeast(1)
        val n = if (j.found == 1) "1 source" else "${j.found} sources"
        val q = app.caboose.surfaces.NoticeText.cut(j.question, 60)
        return "$q${if (q.endsWith("…")) "" else "."} $n, $mins min."
    }

    fun elapsed(j: ResearchRun, now: Long): String {
        val s = (((if (j.endedAt > 0) j.endedAt else now) - j.startedAt) / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }
}
