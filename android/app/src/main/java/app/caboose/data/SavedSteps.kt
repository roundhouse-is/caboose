package app.caboose.data

import android.content.Context
import app.caboose.agent.KeepRules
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
    private const val DONE = "steps_tidy_1"

    /** Null when there are none. */
    fun encode(steps: List<ToolStep>): String? = if (steps.isEmpty()) null else Json.encodeToString(steps.map(KeepRules::saved))

    /** Steps that an earlier version saved, by the same rules. Null when nothing is to change, or when they cannot be read. */
    fun tidy(json: String): String? {
        val was = runCatching { Json.decodeFromString<List<ToolStep>>(json) }.getOrNull() ?: return null
        val now = was.map(KeepRules::saved)
        return if (now == was) null else Json.encodeToString(now)
    }
    fun tidy(m: Message): Message = m.toolJson?.let(::tidy)?.let { m.copy(toolJson = it) } ?: m

    /** Goes over what earlier versions saved, once. Only the steps are touched, and one that changed meanwhile is left alone. */
    suspend fun tidyOnce(ctx: Context) {
        val sp = ctx.getSharedPreferences("tidy", Context.MODE_PRIVATE)
        if (sp.getBoolean(DONE, false)) return
        tidyAll(AppDb.get(ctx).dao()::stepRows, AppDb.get(ctx).dao()::setSteps)
        sp.edit().putBoolean(DONE, true).apply()
    }
    internal suspend fun tidyAll(rows: suspend () -> List<StepRow>, set: suspend (Long, String, String) -> Unit) =
        rows().forEach { r -> tidy(r.toolJson)?.let { set(r.id, r.toolJson, it) } }
}
