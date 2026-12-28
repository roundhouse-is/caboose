package app.caboose.agent

import app.caboose.net.Price
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/** One parallel line of a research run, shown as a row while running. */
@Serializable
data class ResearchLineState(
    val id: String,
    val question: String,
    val avenues: List<PlanAvenue> = emptyList(),
    val status: String = WAITING,
    val detail: String = "",
    val claims: Int = 0,
    val sources: Int = 0,
    val views: Int = 0,
    @Transient val stopKey: String = "",
) {
    val ended get() = status == DONE || status == SPENT || status == STOPPED

    companion object {
        const val WAITING = "waiting"
        const val WORKING = "working"
        const val DONE = "done"
        const val SPENT = "spent"
        const val STOPPED = "stopped"
    }
}

/** Active research lines that the person can stop individually without stopping the whole run. */
object ResearchLines {
    private val running = ConcurrentHashMap<String, Job>()

    fun stop(key: String) {
        if (key.isNotEmpty()) running[key]?.cancel(CancellationException("Stopped by user"))
    }

    suspend fun <R> stoppable(key: String, block: suspend CoroutineScope.() -> R): R? = coroutineScope {
        val work = async(block = block)
        if (key.isNotEmpty()) running[key] = work
        try {
            work.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            if (key.isNotEmpty()) running.remove(key)
        }
    }
}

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
    /** Selected depth key: quick | normal | deep */
    val depth: String = ResearchDepth.Normal.key,
    val depthChosen: Boolean = false,
    val lines: List<ResearchLineState> = emptyList(),
    val perspectives: List<String> = emptyList(),
    val forYou: String = "",
    val planFallback: Boolean = false,
    val checkedClaims: Int = 0,
    val disagreements: Int = 0,
    val light: Boolean = false,
    val lightReasons: List<String> = emptyList(),
    val deepModel: Boolean = false,
    val docId: Long = 0,
    val priceNote: String = "",
    /** Addresses taken from the full question before it was cut to 500 characters. */
    val given: List<String> = emptyList(),
    /** The addresses of the pages it opened, see [FoundLinks]. [sources] are those of the plan, which nobody opened yet. */
    val opened: List<String> = emptyList(),
    /** How often in a row the server refused the key that it had taken before. */
    val refusals: Int = 0,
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
        /** Deep runs allow up to 35 minutes; a job still "running" long after that was cut off with its process. */
        const val STALE_MS = 45 * 60_000L
        const val PREP_STALE_MS = 2 * 60_000L
    }

    val active get() = status == QUEUED || status == WORKING || status == WRITING
    val preparing get() = status == PREP
    /** The key was still refused at the next try, so the person has to act. The first time it may only be changing. [stage] says it. */
    val keyRefused get() = status == QUEUED && refusals > 1
    val parsedDepth get() = ResearchDepth.of(depth)
}

object ResearchJob {
    const val KIND = "research"
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(j: ResearchRun) = json.encodeToString(j)
    fun decode(s: String): ResearchRun? = runCatching { json.decodeFromString<ResearchRun>(s) }.getOrNull()

    /** The question as the plan and the engine see it: what was asked, plus the user's answers. */
    fun asked(j: ResearchRun) = ResearchPrep.refine(j.question, j.answers)

    /** The addresses the person gave, taken from the full question and answers before any cut. */
    fun givenAddresses(j: ResearchRun): List<String> =
        j.given.distinctBy { Citations.key(it) }.take(3)

    /** Android has stopped it or the server is away, and it goes on from its steps without anybody. */
    const val LATER = "It goes on by itself"

    /** The line of the notice meanwhile. */
    fun laterText(j: ResearchRun): String {
        if (j.keyRefused) return j.stage
        val done = j.lines.count { it.ended }
        return if (done == 0) "$LATER." else "$done of ${j.lines.size} questions are done. $LATER."
    }

    /** Why it was given up, for its report. */
    const val GAVE_UP = "Caboose was stopped ${app.caboose.data.WorkStep.MAX_STARTS} times without getting on."
    const val AWAY = "The server went away and did not come back."

    fun workName(messageId: Long) = "research-$messageId"

    /** Not running now, but it starts by itself when it can. A question that was at work waits like the others. */
    fun waiting(j: ResearchRun, why: String = "Waiting for the server") = j.copy(
        status = ResearchRun.QUEUED, stage = why, endedAt = 0, reason = "",
        lines = j.lines.map { if (it.status == ResearchLineState.WORKING) it.copy(status = ResearchLineState.WAITING, detail = "Waiting") else it },
    )

    /** The worker was stopped. Only a cancel is the end: after a lost network or a system stop, Android starts the job again. */
    fun interrupted(j: ResearchRun, cancelled: Boolean, now: Long) =
        if (cancelled) j.copy(status = ResearchRun.STOPPED, stage = "", endedAt = now) else waiting(j, LATER)

    /** The end of a run that read [sources] pages. A run that read none has no report. [refused] says why the search itself did not work. */
    fun ended(
        j: ResearchRun,
        sources: Int,
        partial: Boolean,
        now: Long,
        refused: String = "",
        light: Boolean = false,
        lightReasons: List<String> = emptyList(),
        docId: Long = 0,
        checkedClaims: Int = -1,
        reason: String = "",
    ) = if (if (checkedClaims >= 0) checkedClaims == 0 else sources == 0) {
        j.copy(status = ResearchRun.FAILED, stage = "", endedAt = now, found = 0, reason = reason.ifBlank { refused.ifBlank { "No usable sources were found, so there is no report." } })
    } else {
        j.copy(status = ResearchRun.DONE, stage = "", endedAt = now, found = sources, gaps = partial, light = light, lightReasons = lightReasons, docId = docId)
    }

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
        ResearchRun.QUEUED -> if (j.keyRefused) "NEEDS YOU" else "WAITING"
        ResearchRun.WORKING -> "WORKING"
        ResearchRun.WRITING -> "WRITING"
        ResearchRun.DONE -> if (j.gaps || j.light) "DONE, GAPS" else "DONE"
        ResearchRun.STOPPED -> "STOPPED"
        else -> "FAILED"
    }

    /** What a run can cost at most, from the budget the engine enforces. The engine may finish sooner. */
    fun estimate(b: ResearchBudget = ResearchBudget()) =
        "Up to ${b.timeMs / 60_000} min, from up to ${b.maxSources} sources."

    fun estimate(depth: ResearchDepth, historyMinutes: List<Int> = emptyList(), price: Price? = null): Pair<String, String> =
        depth.estimate(historyMinutes) to depth.priceEstimate(price)

    /** The engine's progress lines mapped to a status. */
    fun statusOf(stage: String) = if (stage.startsWith("Writing") || stage.startsWith("Check and write")) ResearchRun.WRITING else ResearchRun.WORKING

    /** "Report ready" and its gap variant, for the notification. */
    fun doneTitle(j: ResearchRun) = if (j.gaps || j.light) "Report ready, with gaps" else "Report ready"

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
