package app.caboose.skills

import android.content.Context
import androidx.room.withTransaction
import app.caboose.agent.*
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Skill settings. Kept beside the skill tables so the feature owns its own switches; a later pass may fold them into Prefs. */
class SkillPrefs private constructor(ctx: Context) : SuggestStore {
    private val sp = ctx.getSharedPreferences("skills", Context.MODE_PRIVATE)
    private val _on = MutableStateFlow(sp.getBoolean("on", true))
    private val _offer = MutableStateFlow(sp.getBoolean("offer", true))
    /** Skills on or off. Off hides every skill surface and the tool, and keeps the library. */
    val on: StateFlow<Boolean> = _on
    /** The offer line after a multi-step task. */
    val offer: StateFlow<Boolean> = _offer
    private val _every = MutableStateFlow(sp.getInt("suggestEvery", SuggestRule.DEFAULT))
    /** Suggest improvements after this many uses. 0 is off. */
    val suggestEvery: StateFlow<Int> = _every
    fun setSuggestEvery(v: Int) { sp.edit().putInt("suggestEvery", v).apply(); _every.value = v }
    override fun checkedAt(id: String) = sp.getLong("checked:$id", 0)
    override fun setChecked(id: String, at: Long) { sp.edit().putLong("checked:$id", at).apply() }
    @Synchronized override fun takeRequest(now: Long): Boolean {
        val day = now / 86_400_000L
        val n = if (sp.getLong("suggestDay", -1) == day) sp.getInt("suggestCount", 0) else 0
        if (n >= SuggestRule.DAILY) return false
        sp.edit().putLong("suggestDay", day).putInt("suggestCount", n + 1).apply()
        return true
    }
    fun setOn(v: Boolean) { sp.edit().putBoolean("on", v).apply(); _on.value = v }
    fun setOffer(v: Boolean) { sp.edit().putBoolean("offer", v).apply(); _offer.value = v }

    /** Chats that already got the offer line, and the dismissals that mute it. */
    fun wasOffered(chat: String) = chat in sp.getStringSet("offered", emptySet()).orEmpty()
    fun markOffered(chat: String) { sp.edit().putStringSet("offered", (sp.getStringSet("offered", emptySet()).orEmpty() + chat).toList().takeLast(200).toSet()).apply() }
    val mutedUntil: Long get() = sp.getLong("mutedUntil", 0)
    fun dismissed(now: Long) { val (n, until) = SkillOffer.afterDismiss(sp.getInt("dismissals", 0), now); sp.edit().putInt("dismissals", n).apply { if (until > 0) putLong("mutedUntil", until) }.apply() }
    fun accepted() { sp.edit().putInt("dismissals", 0).apply() }
    companion object {
        @Volatile private var inst: SkillPrefs? = null
        fun get(ctx: Context): SkillPrefs = inst ?: synchronized(this) { inst ?: SkillPrefs(ctx.applicationContext).also { inst = it } }
    }
}

/** Wires the pure skill code to the app: the database, the tool registry and the chat. */
object SkillRuntime {
    fun repo(ctx: Context): SkillRepo { val db = AppDb.get(ctx); return SkillRepo(db.skills(), { SkillMem.on(Prefs.get(ctx).value) }) { b -> db.withTransaction { b() } } }

    /** What the user's registry holds for a tool name, by name or by label. */
    fun toolState(env: ToolEnv): (String) -> ToolState = { n ->
        val d = env.tools.firstOrNull { it.name == n || it.label == n }
        when {
            d == null -> ToolState.Missing
            env.prefs.value.toolOn[d.name] == false || (env.prefs.value.toolPerm[d.name] ?: d.defaultPerm) == "off" -> ToolState.Off
            else -> ToolState.Ok
        }
    }

    /** A helper may use a skill only when every tool it names is a read-only tool in the registry. */
    fun readOnly(env: ToolEnv): (String) -> Boolean = { n -> env.tools.firstOrNull { it.name == n || it.label == n }?.risk == "read" }

    fun engine(env: ToolEnv) = SkillEngine(repo(env.ctx), toolState(env), readOnly(env), mem = { SkillMem.read(env.prefs.value, it) })

    /** The first turn of a chat that starts with a skill has reached the server: the use is logged and the mark for it goes. */
    suspend fun started(ctx: Context, chat: String, s: SkillStart, ses: SkillSession, b: SkillBudget) {
        SkillStart.done(ctx, chat)
        runCatching { repo(ctx).logUse(s.id, s.version, chat, "CHAT", b.tier, s.tokens, System.currentTimeMillis()) }.getOrNull()?.let { ses.useIds[s.name] = it; ses.tracker.onLoad(it) }
    }

    private fun window(env: ToolEnv) = Catalog.find(env.model)?.ctx ?: 0

    val def = ToolDef(SkillTool.NAME, "skill", SkillTool.DESCRIPTION, SkillTool.schema(false), "local", "auto", "Built in") { a, env ->
        engine(env).run(a, env.chat, window(env), false)
    }

    /** The variant a sub-agent gets: no draft, read only. Not in the registry, so it never reaches the main tool block. */
    val helperDef = ToolDef(SkillTool.NAME, "skill", SkillTool.HELPER_DESCRIPTION, SkillTool.schema(true), "read", "auto", "Built in") { a, env ->
        engine(env).run(a, env.chat, window(env), true)
    }
}
