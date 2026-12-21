package app.caboose.agent

import android.content.Context
import app.caboose.data.Conversation
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.RhModel

/** Second is one more answer from a model that was asked for by name: it never pins a model, compacts the chat or shares its session. */
enum class Action { Main, Second, Vision, Live, Background, Scheduled }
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
    private fun k(url: String, model: String, what: String = "tools") = "$what:${url.trimEnd('/')}:$model"

    fun tools(ctx: Context, url: String, model: String): Tri =
        LearnedRule.read(sp(ctx).getString(k(url, model), null), System.currentTimeMillis())

    fun record(ctx: Context, url: String, model: String, yes: Boolean) {
        sp(ctx).edit().putString(k(url, model), LearnedRule.write(yes, System.currentTimeMillis())).apply()
    }

    /** Whether the server took tools in strict mode for this model, see [StrictTools]. */
    fun strict(ctx: Context, url: String, model: String): Tri =
        LearnedRule.read(sp(ctx).getString(k(url, model, "strict"), null), System.currentTimeMillis())

    fun recordStrict(ctx: Context, url: String, model: String, yes: Boolean) {
        sp(ctx).edit().putString(k(url, model, "strict"), LearnedRule.write(yes, System.currentTimeMillis())).apply()
    }

    /** Turns in which a model without tools wrote a call that could not be run, see [ToolProtocol]. Kept for as long as a no. */
    fun protocolFails(ctx: Context, url: String, model: String): Int =
        ToolProtocol.fails(sp(ctx).getString(k(url, model, "protocol"), null), System.currentTimeMillis())

    fun recordProtocol(ctx: Context, url: String, model: String, worked: Boolean) {
        val e = sp(ctx).edit()
        if (worked) e.remove(k(url, model, "protocol"))
        else e.putString(k(url, model, "protocol"), ToolProtocol.failed(protocolFails(ctx, url, model), System.currentTimeMillis()))
        e.apply()
    }
}

/**
 * Chooses a model per action from what the person set and what the server states. Rules only, no model call. A name, a size, a price or a
 * window never says how good or how quick a model is. Turns run on the chat model in Settings, and only a feature may ask for another one.
 */
object Router {
    /** What the aliases of a Roundhouse are for. Looked at only for an alias whose entry does not say whether it takes tools, and a request that showed it counts first. */
    private val agentPools = setOf("auto", "chat", "fast", "haiku", "sonnet", "opus", "coder", "long", "1m", "research", "task", "background", "bonsai", "inkling", "ainow")
    internal val noTools = setOf("embed", "extract", "vision", "ocr", "savant")

    fun tools(ctx: Context, s: Settings, id: String): Tri {
        val list = Catalog.lists.value[s.of(ModelJob.Chat).id]
        val measured = list?.check(id)?.takeIf { it.toolsKnown }?.let { if (it.tools == ModelCheck.YES) Tri.Yes else Tri.No }
        return toolSupport(Learned.tools(ctx, s.url, id), id, list?.models.orEmpty(), measured)
    }

    /** No tools at all: a measured no, or none through the interface and the model failed to write calls in words, see [ToolProtocol]. */
    fun toolsOff(ctx: Context, s: Settings, id: String): Boolean {
        val list = Catalog.lists.value[s.of(ModelJob.Chat).id]
        list?.check(id)?.takeIf { it.toolsKnown }?.let { return !it.toolsWork }
        return tools(ctx, s, id) == Tri.No && Learned.protocolFails(ctx, s.url, id) >= ToolProtocol.GIVE_UP
    }

    /** Whether a model whose native tools are no may get the tools in words. A measured no does not get them. */
    fun wordsAllowed(list: SavedList?, id: String): Boolean = list?.check(id)?.takeIf { it.toolsKnown }?.let { it.tools == ModelCheck.TEXT } ?: true

    /** A real request wins; then a measured check; then what the model list says; then the pool-alias allowlists. */
    fun toolSupport(learned: Tri, id: String, models: List<RhModel> = Catalog.models, measured: Tri? = null): Tri {
        if (learned != Tri.Unknown) return learned
        if (measured != null) return measured
        val m = models.firstOrNull { it.id == id } ?: return Tri.Unknown
        m.tools?.let { return if (it) Tri.Yes else Tri.No }
        if (m.alias && m.pool) return if (id in noTools) Tri.No else if (id in agentPools) Tri.Yes else Tri.Unknown
        return Tri.Unknown
    }

    /** Pure form of [tools] for the model list: a measurement wins; unknown counts as capable, so nothing is hidden on thin evidence. */
    fun mayTool(m: RhModel, list: SavedList? = null): Boolean {
        if (m.modality != "text") return false
        list?.check(m.id)?.takeIf { it.toolsKnown }?.let { return it.toolsWork }
        return when {
            m.tools != null -> m.tools
            m.alias && m.pool -> m.id !in noTools
            else -> true
        }
    }

    /** Not known is not a no: the photo is sent, and a refusal is remembered. A measurement wins over the list's claim. */
    fun vision(id: String, list: SavedList? = Catalog.lists.value[Catalog.chat.value]): Tri {
        list?.check(id)?.takeIf { it.photoKnown }?.let { return it.vision }
        val m = list?.models?.firstOrNull { it.id == id }
        // The server lists a pool as seeing when one member sees, and sends a picture only to such a member. A refusal still beats the list.
        if (m != null && m.alias && m.pool && m.vision != true) return if (id == "vision" || id == "ocr") Tri.Yes else Tri.Unknown
        return list?.photos(id) ?: Tri.Unknown
    }

    /** A chat as it is when [model] answers its next turn. Another model starts with a cold prefill, so it gets its own session. */
    fun follow(c: Conversation, model: String) = if (c.model == model) c else c.copy(model = model, epoch = if (c.model.isBlank()) c.epoch else c.epoch + 1)

    /** Said under the chat model when photos go to another one, and why. */
    fun photos(s: Settings): String? = pick(Action.Vision, s).takeIf { it.model != s.chatModel }?.let { "Photos go to ${it.model}, ${it.reason}." }

    /** The model that looks at one picture and says what is on it. A pool alias that states image input is kept; one whose vision is unknown or no gives way to the model made for it. */
    fun looker(s: Settings, chatModel: String): String {
        val own = pick(Action.Vision, s, chatModel).model
        return if (vision(own) != Tri.Yes && Catalog.find("vision")?.modality == "text") "vision" else own
    }

    /** [asked] is a model that a feature names for this call. Blank is the one in Settings. */
    fun pick(a: Action, s: Settings, asked: String = ""): Pick {
        val main = asked.ifBlank { s.chatModel }
        return when (a) {
            Action.Main -> Pick(main, "your chat model")
            Action.Second -> Pick(main, "a second opinion")
            Action.Vision ->
                if (vision(main) != Tri.No) Pick(main, "can read images")
                else if (Catalog.role("vision") != null) Pick("vision", "because $main cannot read images")
                else Pick(main, "no vision model available")
            Action.Live -> Pick(main, "your chat model")
            Action.Background -> Pick(Catalog.helper() ?: main, "a short job on the side", "background")
            Action.Scheduled -> Pick(Catalog.role("background") ?: main, "unattended run", "batch")
        }
    }
}
