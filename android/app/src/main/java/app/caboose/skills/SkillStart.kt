package app.caboose.skills

import android.content.Context
import app.caboose.agent.ToolStep
import app.caboose.data.Prefs

/** What became of a tap on the icon of a skill. */
sealed interface SkillOpen {
    data class Ready(val skill: SkillFull) : SkillOpen
    /** Switched off, or not read yet. Its page has the switch, so that is what opens. */
    data class Off(val id: String, val why: String) : SkillOpen
    data class No(val why: String) : SkillOpen
}

/**
 * A chat that starts with one skill loaded. Its steps go into the frozen system prompt, after the index, so they hold for the
 * whole chat, also after a summary and with a model that calls no tools. Until the first message is out only the id is kept,
 * because the message may wait for the server longer than the app lives.
 */
class SkillStart private constructor(val id: String, val name: String, val version: Int, val block: String, private val text: String, val tokens: Int) {
    /** Shown with the first answer like a load the model asked for, which also tells the ledger after a restart. */
    val step get() = ToolStep(SkillStart.STEP, "skill", """{"op":"load","name":"$name"}""", "done", text.take(400), risk = "local")

    companion object {
        /** The id of [step], which no call of a model has. */
        const val STEP = "skill-start"

        fun of(f: SkillFull, needs: String, b: SkillBudget): SkillStart {
            val (text, tokens) = SkillText.envelope(f.row.name, f.row.head, null, SkillTest.source(f.row.source), f.content.body, needs, f.content.files.map { it.path }, b)
            return SkillStart(f.row.id, f.row.name, f.row.head, SkillTest.LOADED + text, text, tokens)
        }

        /** The index, then the loaded skill. The skill that is loaded needs no line in the index. */
        fun join(index: String, start: SkillStart?): String = listOf(index, start?.block.orEmpty()).filter { it.isNotEmpty() }.joinToString("\n\n")

        /** [found] is the skill as it is now. [on] is the Skills switch, [able] whether a model on the server can use skills. */
        fun open(found: SkillFull?, on: Boolean, able: Boolean): SkillOpen = when {
            found == null -> SkillOpen.No("That skill was deleted. You can remove its icon.")
            !on -> SkillOpen.No("Skills are switched off in Settings.")
            !able -> SkillOpen.No("No model on your server can use skills.")
            found.row.trust == "UNREVIEWED" -> SkillOpen.Off(found.row.id, "Read ${found.row.name} and enable it to use it.")
            !found.row.enabled -> SkillOpen.Off(found.row.id, "${found.row.name} is switched off. Switch it on to use it.")
            else -> SkillOpen.Ready(found)
        }

        /** "weekly-report" as "Weekly report". */
        fun title(name: String) = name.replace('-', ' ').replaceFirstChar { it.uppercase() }

        /** One or two letters for the icon: "WR" for weekly-report. */
        fun letters(name: String) = name.split('-').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }

        // ---- the chat a skill was picked for, until its first turn ----

        private fun sp(ctx: Context) = ctx.getSharedPreferences("skills", Context.MODE_PRIVATE)
        fun mark(ctx: Context, chat: String, id: String) = sp(ctx).edit().putString("start:$chat", id).apply()
        fun done(ctx: Context, chat: String) = sp(ctx).edit().remove("start:$chat").apply()

        /** The skill [chat] starts with, or null: none was picked, its first turn is over, or the skill went away meanwhile. */
        suspend fun waiting(ctx: Context, chat: String, window: Int, needs: (SkillContent) -> String): SkillStart? {
            val id = sp(ctx).getString("start:$chat", null) ?: return null
            val f = (open(SkillRuntime.repo(ctx).byId(id), SkillPrefs.get(ctx).on.value, true) as? SkillOpen.Ready)?.skill ?: return null
            return of(f, needs(f.content), SkillBudget.forCtx(window))
        }

        /** Looks for the id first: a skill that was deleted and imported again has a new one and the old name. */
        suspend fun find(ctx: Context, id: String, name: String): SkillOpen {
            val repo = SkillRuntime.repo(ctx)
            val found = repo.byId(id) ?: name.ifBlank { null }?.let { repo.byName(it) }
            return open(found, SkillPrefs.get(ctx).on.value, app.caboose.agent.Caps.of(Prefs.get(ctx).value).skills)
        }
    }
}
