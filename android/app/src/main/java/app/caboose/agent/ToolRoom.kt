package app.caboose.agent

import android.content.Context
import kotlinx.serialization.json.*

/**
 * What a chat template adds to a request with tools, beyond the app's estimate. Some templates wrap the tools in instructions of their
 * own, which weighs most where the window is smallest. It is learned for each server and model from the prompt tokens the server
 * counted, and until then a margin on the estimate stands in for it. See docs/design/small-windows.md.
 */
object ToolRoom {
    const val TTL_MS = 7L * 86_400_000

    /**
     * What stands in before the first answer. A short block was measured up to 38% low, a block of all built-in tools 2% high or low, so
     * a third of a short block and a sixteenth of a long one.
     */
    fun margin(block: Int, allBuiltIn: Boolean) = if (allBuiltIn) block / 16 else block / 3

    /** The margin for the block a chat starts with: the base set and [MoreTools]. */
    fun margin(all: List<ToolDef>, b: Budget): Int = margin(ToolShape.of(all, b).let { it.base + it.more }, b.allBuiltIn)

    /** The larger of what was known and what this answer showed: a short chat shows the most, since the estimate errs high on long text. */
    fun learn(prev: Int?, real: Int, est: Int) = maxOf(prev ?: 0, real - est, 0)

    /** The reserve is bounded by the margin on the block, so one odd request cannot shut out every tool for a week. */
    fun limit(reserve: Int, block: Int, allBuiltIn: Boolean) = minOf(reserve.coerceAtLeast(0), margin(block, allBuiltIn))

    /** The estimate of a request as it is sent, made the same way as the estimate that decides compaction. */
    fun requestEst(msgs: List<JsonElement>, tools: JsonArray?): Int = msgs.sumOf { m ->
        val o = m as? JsonObject ?: return@sumOf 0
        val content = when (val c = o["content"]) {
            is JsonPrimitive -> estTokens(c.contentOrNull.orEmpty())
            is JsonArray -> c.sumOf { p -> val po = p as? JsonObject; if (po?.get("type")?.jsonPrimitive?.contentOrNull == "text") estTokens(po["text"]!!.jsonPrimitive.content) else IMAGE_TOKENS }
            else -> 0
        }
        content + (o["tool_calls"]?.let { estTokens(it.toString()) } ?: 0) + 4
    } + (tools?.let { estTokens(it.toString()) } ?: 0)

    /** The estimate to learn from, or -1 for a request that says nothing about the tools: none, or a photo, whose real count is not known. */
    fun counted(msgs: List<JsonElement>, tools: JsonArray?): Int =
        if (tools == null || msgs.any { m -> ((m as? JsonObject)?.get("content") as? JsonArray)?.any { (it as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull != "text" } == true }) -1 else requestEst(msgs, tools)

    fun read(raw: String?, now: Long): Int? {
        raw ?: return null
        val (v, until) = raw.split('|').let { it[0].toIntOrNull() to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
        return if (now > until) null else v
    }
    fun write(v: Int, now: Long) = "$v|${now + TTL_MS}"

    private fun sp(ctx: Context) = ctx.getSharedPreferences("learned", Context.MODE_PRIVATE)
    private fun k(url: String, model: String) = "over:${url.trimEnd('/')}:$model"

    /** Null while no answer of this model was counted. */
    fun learned(ctx: Context, url: String, model: String): Int? = read(sp(ctx).getString(k(url, model), null), System.currentTimeMillis())
    fun record(ctx: Context, url: String, model: String, real: Int, est: Int) {
        val v = learn(learned(ctx, url, model), real, est)
        sp(ctx).edit().putString(k(url, model), write(v, System.currentTimeMillis())).apply()
    }
}

/**
 * The block a chat starts with, from the window and what is on offer, never from what was learned, so it keeps its bytes. [base] and
 * [more] are their estimated tokens. The base is cut from the end of its list until the largest tool [MoreTools] names fits beside it
 * with the margin. Where every built-in tool is in the base, those of the phone go first. [MoreTools] names its groups only when the names do not fit, and is left out where no tool could be added.
 */
class ToolShape(val tools: List<ToolDef>, val spec: JsonObject?, val base: Int, val more: Int, val listed: List<ToolDef>, private val named: Boolean = true) {
    /** This shape in a chat where the tools [away] gave way, see [ToolKit]. [MoreTools] names them, so that they can be asked for again. */
    fun without(away: Set<String>, all: List<ToolDef>, b: Budget): ToolShape {
        val gone = tools.filter { it.name in away }
        if (gone.isEmpty() || spec == null) return this
        val left = tools - gone.toSet(); val rest = all.filter { t -> listed.any { it.name == t.name } || gone.any { it.name == t.name } }
        val more = MoreTools.render(rest, b, named)
        return ToolShape(left, more, cost(left, b.tier), estTokens(more.toString()), rest, named)
    }

    companion object {
        /** Tools a small base set keeps whatever the window. */
        private val always = setOf("web_search", "memory_save")

        fun of(all: List<ToolDef>, b: Budget): ToolShape {
            if (b.emptyBase) return ToolShape(emptyList(), null, 0, 0, emptyList())
            val room = b.toolTokens
            val first = baseTools(all, b)
            if (b.allBuiltIn && b.ctx >= 128_000) {
                // Small connected services join the base within their share; drop them, never the built-in tools, when the block is full.
                var base = first
                while (true) {
                    fitted(all, b, base, room)?.let { return it }
                    val last = base.lastOrNull { !builtIn(it) } ?: break
                    base = base.filter { it.group != last.group }
                }
                return ToolShape(base, null, cost(base, b.tier), 0, emptyList())
            }
            if (b.allBuiltIn) {
                // The folders, the connected services and the way to ask for more come before the tools of the phone, which can be asked for then.
                var base = first
                while (true) {
                    fitted(all, b, base, room)?.takeIf { reaches(all, b, it, room) }?.let { return it }
                    val drop = base.lastOrNull { it.group == "Phone" } ?: base.lastOrNull { it.name !in always && !inCore(it, b.tier) } ?: break
                    base = base - drop
                }
                return fitted(all, b, first, room) ?: ToolShape(first, null, cost(first, b.tier), 0, emptyList())
            }
            var base = first
            while (true) {
                fitted(all, b, base, room)?.let { return it }
                val drop = base.lastOrNull { it.name !in always } ?: break
                base = base - drop
            }
            // No tool can be added beside the smallest base: the base alone, without a way to ask for more.
            base = first
            while (base.isNotEmpty() && cost(base, b.tier).let { it + ToolRoom.margin(it, false) } > room) base = base.dropLast(1)
            return ToolShape(base, null, cost(base, b.tier), 0, emptyList())
        }

        /** Beside [s] there is room for the folders, and then for any other tool that is not in it, at most a quarter of the block. */
        private fun reaches(all: List<ToolDef>, b: Budget, s: ToolShape, room: Int): Boolean {
            val (folder, rest) = all.filter { t -> s.tools.none { it.name == t.name } }.partition { it.name == app.caboose.folders.FolderTool.NAME }
            val most = rest.maxOfOrNull { toolCost(it, b.tier) } ?: 0
            return s.spec == null || toolCost(folder, b.tier) + minOf(most, room / 4) <= room - s.base - s.more - ToolRoom.margin(s.base + s.more, true)
        }

        /** [base] with a [MoreTools] that lists what fits beside it, or null when not even the largest of its own tools would. */
        private fun fitted(all: List<ToolDef>, b: Budget, base: List<ToolDef>, room: Int): ToolShape? {
            val rest = all.filter { t -> base.none { it.name == t.name } }
            val baseCost = cost(base, b.tier)
            // Nothing is left to ask for.
            if (rest.isEmpty()) {
                val fits = baseCost + ToolRoom.margin(baseCost, b.allBuiltIn) <= room
                return if (fits || (b.allBuiltIn && b.ctx < 128_000)) ToolShape(base, null, baseCost, 0, emptyList()) else null
            }
            for (named in listOf(true, false)) {
                val upper = MoreTools.render(rest, b, named)
                val moreCost = estTokens(upper.toString())
                val margin = ToolRoom.margin(baseCost + moreCost, b.allBuiltIn)
                val left = room - baseCost - moreCost - margin
                val listed = rest.filter { toolCost(it, b.tier) <= left }
                if (listed.isEmpty()) continue
                // A window under 128k has to carry any of the app's own tools, mail too; a larger one carries them in the base.
                if ((!b.allBuiltIn || b.ctx < 128_000) && !rest.filter { !connectedService(it) }.all { it in listed }) continue
                val spec = MoreTools.render(listed, b, named)
                return ToolShape(base, spec, baseCost, estTokens(spec.toString()), listed, named)
            }
            return null
        }

        private fun cost(l: List<ToolDef>, tier: Tier) = if (l.isEmpty()) 0 else estTokens(ToolRegistry.render(l, tier).toString())
    }
}

internal fun toolCost(t: ToolDef, tier: Tier) = toolCost(listOf(t), tier)

internal fun toolCost(l: List<ToolDef>, tier: Tier) = if (l.isEmpty()) 0 else estTokens(ToolRegistry.render(l, tier).toString())
