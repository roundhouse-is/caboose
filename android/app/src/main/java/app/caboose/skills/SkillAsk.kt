package app.caboose.skills

import android.content.Context
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.net.Decide
import app.caboose.net.Scored
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Finds out whether an answer is worth the offer of [SkillOffer]: from its steps, from what was asked in earlier chats, and from the decision model when the server has one. */
object SkillAsk {
    /** The line to show, or null for none. */
    suspend fun line(ctx: Context, m: Message, steps: List<ToolStep>): String? = withContext(Dispatchers.IO) {
        val dao = AppDb.get(ctx).dao()
        // A temporary chat is not in this store, and it uses no skills.
        val asked = dao.askedBefore(m.conversationId, m.id) ?: return@withContext null
        val before = dao.askedElsewhere(m.conversationId, LOOK_BACK).any { SkillOffer.alike(asked, it) }
        val w = SkillOffer.worth(steps, before)
        if (w == SkillOffer.Worth.No) return@withContext null
        val r = Decide.of(Prefs.get(ctx).value).scores(
            buildJsonObject { put("again", Decide.noul(SkillOffer.AGAIN)); put("changed", Decide.noul(SkillOffer.CHANGED)) },
            buildJsonObject { put("request", asked.take(600)); put("steps", steps.filter { it.status == "done" }.joinToString(", ") { ToolNames.full(it.name) }.take(600)) }, 4_000, "background") as? Scored.Of
        if (!SkillOffer.agreed(w, r?.p("again"), r?.p("changed"))) null
        else if (before) "You asked for this before. Save how it was done as a skill?" else "This took ${SkillOffer.count(steps)} steps. Save it as a skill?"
    }
    private const val LOOK_BACK = 500
}
