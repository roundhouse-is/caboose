package app.caboose.agent

import android.content.Context
import app.caboose.data.Conversation
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.RhModel

/** Harder is one more answer from a model that was asked for by name, the next step up or any other: it never pins a model, compacts the chat or shares its session. */
enum class Action { Main, Harder, Vision, Live, Background, Scheduled }
enum class Tri { Yes, No, Unknown }

data class Pick(val model: String, val reason: String, val intent: String = "interactive")

/** The expiry rules for what was learned, apart from where it is stored. */
object LearnedRule {
    const val YES_TTL_MS = 7L * 86_400_000
    const val NO_TTL_MS = 86_400_000L

    fun read(raw: String?, now: Long): Tri {
        raw ?: return Tri.Unknown
        val (flag, until) = raw.split('|').let { it[0] to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
        if (now > until) return Tri.Unknown
        return if (flag == "y") Tri.Yes else Tri.No
    }

    /** A streamed tool call proves support for a week. A 400 with no output rules it out for a day. */
    fun write(yes: Boolean, now: Long): String = (if (yes) "y" else "n") + "|" + (now + if (yes) YES_TTL_MS else NO_TTL_MS)
}

/** What this phone has learned about a gateway's models from real requests. Survives restarts, expires on its own. */
object Learned {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("learned", Context.MODE_PRIVATE)
    private fun k(url: String, model: String) = "tools:${url.trimEnd('/')}:$model"

    fun tools(ctx: Context, url: String, model: String): Tri =
        LearnedRule.read(sp(ctx).getString(k(url, model), null), System.currentTimeMillis())

    fun record(ctx: Context, url: String, model: String, yes: Boolean) {
        sp(ctx).edit().putString(k(url, model), LearnedRule.write(yes, System.currentTimeMillis())).apply()
    }
}

/**
 * Chooses a model per action from what the gateway says each model can do. Rules only, no model call.
 * The main turn always runs on the chat model in Settings. Only a feature may ask for another one.
 */
object Router {
    /** Roundhouse's agent and coding pools. Harnesses send tools to these, so tools are assumed until a request says otherwise. */
    private val agentPools = setOf("auto", "chat", "fast", "haiku", "sonnet", "opus", "coder", "long", "1m", "research", "task", "background", "bonsai", "inkling", "ainow")
    internal val noTools = setOf("embed", "extract", "vision", "ocr", "savant")

    fun tools(ctx: Context, s: Settings, id: String): Tri = toolSupport(Learned.tools(ctx, s.url, id), id, Catalog.lists.value[s.of(ModelJob.Chat).id]?.models.orEmpty())

    /** A learned answer wins; then what the model list says; then the pool-alias allowlists. */
    fun toolSupport(learned: Tri, id: String, models: List<RhModel> = Catalog.models): Tri {
        if (learned != Tri.Unknown) return learned
        val m = models.firstOrNull { it.id == id } ?: return Tri.Unknown
        m.tools?.let { return if (it) Tri.Yes else Tri.No }
        if (m.alias && m.pool) return if (id in noTools) Tri.No else if (id in agentPools) Tri.Yes else Tri.Unknown
        return Tri.Unknown
    }

    /** Pure form of [tools] for the model list: unknown counts as capable, so nothing is hidden on thin evidence. */
    fun mayTool(m: RhModel): Boolean = when {
        m.modality != "text" -> false
        m.tools != null -> m.tools
        m.alias && m.pool -> m.id !in noTools
        else -> true
    }

    /** Not known is not a no: the photo is sent, and a refusal is remembered. */
    fun vision(id: String, list: SavedList? = Catalog.lists.value[Catalog.chat.value]): Tri {
        val m = list?.models?.firstOrNull { it.id == id }
        if (m != null && m.alias && m.pool) return if (id == "vision" || id == "ocr") Tri.Yes else Tri.Unknown
        return list?.photos(id) ?: Tri.Unknown
    }

    private fun has(id: String) = Catalog.models.any { it.id == id && it.modality == "text" }
    private fun slow(id: String) = Regex("opus|research|long|1m|pro|reason").containsMatchIn(id)

    /** A chat as it is when [model] answers its next turn. Another model starts with a cold prefill, so it gets its own session. */
    fun follow(c: Conversation, model: String) = if (c.model == model) c else c.copy(model = model, epoch = if (c.model.isBlank()) c.epoch else c.epoch + 1)

    /** Said under the chat model when photos go to another one, and why. */
    fun photos(s: Settings): String? = pick(Action.Vision, s).takeIf { it.model != s.chatModel }?.let { "Photos go to ${it.model}, ${it.reason}." }

    /** [asked] is a model that a feature names for this call. Blank is the one in Settings. */
    fun pick(a: Action, s: Settings, asked: String = ""): Pick {
        val main = asked.ifBlank { s.chatModel }
        return when (a) {
            Action.Main -> Pick(main, "your chat model")
            Action.Harder -> Pick(main, "one step up")
            Action.Vision ->
                if (vision(main) != Tri.No) Pick(main, "can read images")
                else if (has("vision")) Pick("vision", "because $main cannot read images")
                else Pick(main, "no vision model available")
            Action.Live ->
                if (slow(main) && has("fast")) Pick("fast", "voice needs quick answers")
                else Pick(main, "your chat model")
            Action.Background -> Pick(Catalog.small(main), "small model for housekeeping", "background")
            Action.Scheduled -> if (has("background")) Pick("background", "unattended run", "batch") else Pick(main, "unattended run", "batch")
        }
    }
}
