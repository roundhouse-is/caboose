package app.caboose.data

import android.content.Context
import app.caboose.agent.KeepRules
import app.caboose.agent.KeptTurn
import app.caboose.agent.ToolStep
import app.caboose.net.Json
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** A message with steps, for [SavedSteps.tidy]. */
data class StepRow(val id: Long, val toolJson: String)

/**
 * The one way from the steps of an answer to [Message.toolJson]. The screen shows a result while the answer runs. What is saved, and so
 * what a backup carries, follows [KeepRules], the same rules as for what the model is sent again.
 */
object SavedSteps {
    /** Counts up when the rules find more than before. */
    private const val DONE = "steps_tidy_2"

    /** Null when there are none. */
    fun encode(steps: List<ToolStep>): String? = if (steps.isEmpty()) null else Json.encodeToString(steps.map(KeepRules::saved))

    /** The steps of [json] once the card of the step [id] has added [made]. Null when they cannot be read, and then nothing is written over them. */
    fun setUp(json: String?, id: String, made: app.caboose.skills.SetupMade): String? =
        json?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }?.let { l -> encode(l.map { if (it.id == id && it.setup != null) it.copy(setup = it.setup.copy(made = made)) else it }) }

    /** The steps that nobody allowed, without those whose same call was done later: asked for again, it would be done twice. */
    fun waiting(steps: List<ToolStep>): List<ToolStep> {
        fun args(s: ToolStep) = runCatching { Json.parseToJsonElement(s.args.ifBlank { "{}" }) }.getOrDefault(s.args)
        return steps.filterIndexed { i, s -> (s.status == "denied" || s.decision == "skipped") && steps.drop(i + 1).none { it.status == "done" && it.name == s.name && args(it) == args(s) } }
    }

    /** Steps that an earlier version saved, by the same rules. Null when nothing is to change, or when they cannot be read. */
    fun tidy(json: String): String? {
        val was = runCatching { Json.decodeFromString<List<ToolStep>>(json) }.getOrNull() ?: return null
        val now = was.map(KeepRules::saved)
        return if (now == was) null else Json.encodeToString(now)
    }
    fun tidy(m: Message): Message = m.toolJson?.let(::tidy)?.let { m.copy(toolJson = it) } ?: m

    /** Goes over what earlier versions saved, once. Only what tools were sent and said is touched, and a row that changed meanwhile is left alone. */
    suspend fun tidyOnce(ctx: Context) {
        val sp = ctx.getSharedPreferences("tidy", Context.MODE_PRIVATE)
        if (sp.getBoolean(DONE, false)) return
        tidyAll(AppDb.get(ctx).dao()::stepRows, AppDb.get(ctx).dao()::setSteps)
        AppDb.get(ctx).dao().let { tidyTurns(it::turnIds, it::turnRounds, it::setTurnRounds) }
        sp.edit().putBoolean(DONE, true).apply()
    }
    /** What the model is sent again. One row at a time, since a row can hold whole pages. The next turn of such a chat is read again from there, once. */
    internal suspend fun tidyTurns(ids: suspend () -> List<Long>, read: suspend (Long) -> String?, set: suspend (Long, String, String) -> Unit) =
        ids().forEach { id -> read(id)?.let { was -> KeptTurn.tidy(was)?.let { set(id, was, it) } } }
    internal suspend fun tidyAll(rows: suspend () -> List<StepRow>, set: suspend (Long, String, String) -> Unit) =
        rows().forEach { r -> tidy(r.toolJson)?.let { set(r.id, r.toolJson, it) } }
}
