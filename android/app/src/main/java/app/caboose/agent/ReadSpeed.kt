package app.caboose.agent

import android.content.Context
import app.caboose.net.ChatEvent

/**
 * How long a model takes to read a chat that its server has no longer in its cache. Nothing else says it: not the name of the model, its
 * window or the kind of server. It decides only when a chat is tidied, see [Budget.forCtx].
 */
object ReadSpeed {
    /** One request: [ms] to the first word, with [tokens] to read. [told]: the server said how much it had in its cache, so [tokens] is what it really read. */
    data class Seen(val tokens: Int, val ms: Long, val told: Boolean)

    /** Where a chat is tidied, [usual] when nothing is known. [most] is all the window allows, [least] holds however slow the reading is. */
    fun point(seen: List<Seen>, usual: Int, least: Int, most: Int): Int {
        if (seen.size < ENOUGH) return usual
        // A queue, a model that has to be loaded or long thinking make one answer late. Nothing makes it early, so the quickest counts.
        val quickest = seen.maxOf(::inTime)
        return when {
            quickest < usual -> if (seen.all { it.ms >= SLOW_MS }) maxOf(quickest, minOf(least, usual)) else usual
            else -> maxOf(usual, minOf(most, seen.filter { it.told }.takeIf { it.size >= ENOUGH }?.maxOf(::inTime) ?: usual))
        }
    }

    /** What is read in the longest wait that is all right now and then. */
    private fun inTime(s: Seen) = (s.tokens * WAIT_MS / s.ms.coerceAtLeast(1)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** Null where the request says nothing: a short one is mostly the way there and back. Without a word about the cache a quick answer may have come out of it. */
    fun seen(u: ChatEvent.Usage, ms: Long): Seen? = Seen(u.prompt - u.cached, ms, u.told).takeIf { it.tokens >= LEAST_TOKENS && ms > 0 }

    fun add(seen: List<Seen>, s: Seen) = (seen + s).takeLast(KEEPS)
    fun write(seen: List<Seen>, now: Long) = "${now + ContextWindow.TTL_MS}|" + seen.joinToString(",") { "${it.tokens}:${it.ms}:${if (it.told) 1 else 0}" }
    fun read(raw: String?, now: Long): List<Seen> {
        val (until, all) = raw?.split('|')?.takeIf { it.size == 2 } ?: return emptyList()
        if (now > (until.toLongOrNull() ?: 0)) return emptyList()
        return all.split(',').mapNotNull { e -> e.split(':').takeIf { it.size == 3 }?.let { (t, ms, told) -> Seen(t.toIntOrNull() ?: return@let null, ms.toLongOrNull() ?: return@let null, told == "1") } }
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences("learned", Context.MODE_PRIVATE)
    private fun key(url: String, model: String) = "read:${url.trimEnd('/')}:$model"
    fun of(ctx: Context, url: String, model: String) = read(sp(ctx).getString(key(url, model), null), System.currentTimeMillis())

    /** Runs [ask], a request to [model], and remembers how long it read. [ask] hands on each event as it comes. */
    suspend fun timed(ctx: Context, url: String, model: String, ask: suspend (heard: (ChatEvent) -> Unit) -> Unit) {
        val clock = Clock(); ask(clock::on)
        val s = clock.seen() ?: return
        sp(ctx).edit().putString(key(url, model), write(add(of(ctx, url, model), s), System.currentTimeMillis())).apply()
    }

    class Clock(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
        private val from = now()
        private var first = 0L
        private var usage: ChatEvent.Usage? = null
        fun on(e: ChatEvent) {
            // Some servers say it twice, and only once with the part from the cache.
            if (e is ChatEvent.Usage) { if (usage?.told != true) usage = e } else if (first == 0L && e !is ChatEvent.Done) first = now() - from
        }
        fun seen(): Seen? = usage?.let { seen(it, first) }
    }

    private const val WAIT_MS = 60_000L
    /** Below this nobody is bothered, whatever the rest of the sum says. */
    private const val SLOW_MS = 20_000L
    private const val LEAST_TOKENS = 4_000
    private const val ENOUGH = 2
    private const val KEEPS = 4
}
