package app.caboose.agent

import app.caboose.data.ModelServer
import app.caboose.net.HomeProgram
import app.caboose.net.HomeReader
import app.caboose.net.Rh
import app.caboose.net.RhException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A program on one's own computer loads a model when it is needed, and only then decides how long a chat may be. So the model a message is
 * about to use is loaded first, and the turn is planned with the window it got.
 *
 * Lemonade gives a model the largest window that fits, unless somebody chose one. LM Studio takes a window only with a load that never
 * ends. Both are left alone. Ollama starts with 4,096 on most computers, so Caboose asks it for more where it has measured that it fits.
 */
object HomeStart {
    const val STARTING = "Your computer is starting the model. This can take a minute."

    /** Before a turn. [say] hears what is being waited for. [waits]: a person waits for the answer, so nothing is measured. A server of any other kind is not asked anything. */
    suspend fun before(sv: ModelServer, rh: Rh, model: String, waits: Boolean = true, say: suspend (String) -> Unit) {
        val p = program(sv, model) ?: return
        val key = "${sv.url} $model"
        // In the middle of a load the model may be there with a window that it will not keep.
        val loading = synchronized(loads) { loads[key]?.job?.isActive == true }
        // Null: it did not say. The message itself will find out what is wrong.
        var now = if (loading) emptyMap() else rh.running(p) ?: return
        if (model !in now) {
            say(STARTING)
            shared(key, waits) { hurry ->
                val others = rh.running(p).orEmpty()
                if (model !in others) { if (p == HomeProgram.Ollama) ollama(sv, rh, model, others.isEmpty(), hurry) else rh.start(p, model) }
            }
            now = rh.running(p) ?: return
            say("Thinking")
        }
        Catalog.running(sv.id, now)
    }

    const val READING = "Reading your chat"

    /**
     * Runs [ask], and meanwhile says what [line] knows about the message, or that the computer at home is still reading after a few
     * seconds. [messages] is all of the request: the first short message of a chat is not a chat to read. None of the programs tells how far it is.
     */
    suspend fun reading(home: Boolean, messages: List<JsonElement>, say: suspend (String) -> Unit, waitMs: Long = READS_MS, line: suspend () -> String? = { null }, ask: suspend (heard: suspend () -> Unit) -> Unit) {
        val long = home && (messages.any { (it as? JsonObject)?.get("role") == ANSWER } || messages.drop(1).sumOf { it.toString().length } >= LONG)
        coroutineScope {
            var said = false
            var known: String? = null
            val told = launch { known = line(); known?.let { if (!said) say(it) } }
            val slow = launch { if (long) { delay(waitMs); said = true; say(READING) } }
            try { ask { if (slow.isActive) slow.cancelAndJoin(); if (said) { said = false; say(known ?: "Thinking") } } } finally { told.cancel(); slow.cancel() }
        }
    }
    /** A quiet this long is worth telling of: the computer at home is still reading the chat. */
    private const val READS_MS = 4_000L
    private const val LONG = 4_000
    private val ANSWER = JsonPrimitive("assistant")

    /** The program on somebody's own computer that runs [model] there. Null for any other server, and for a model that Ollama only passes on to a service. */
    fun program(sv: ModelServer, model: String, lists: Map<String, SavedList> = Catalog.lists.value): HomeProgram? =
        lists[sv.id]?.takeIf { it.url == sv.url }?.takeIf { l -> l.models.none { it.id == model && it.local == false } }?.program

    private class Loading { lateinit var job: Deferred<Unit>; var waiting = 0; @Volatile var hurry = false }
    private val loads = HashMap<String, Loading>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** One load for everybody who waits for the same model. Ollama gives up a load when the one who asked goes away, so it goes on until nobody waits any more. */
    private suspend fun shared(key: String, waits: Boolean, load: suspend (hurry: () -> Boolean) -> Unit) {
        val l = synchronized(loads) {
            val l = loads[key]?.takeIf { it.job.isActive } ?: Loading().also { n -> n.hurry = waits; n.job = scope.async { load { n.hurry } }; loads[key] = n }
            if (waits) l.hurry = true
            l.waiting++; l
        }
        try { l.job.await() } finally {
            if (synchronized(loads) { --l.waiting } == 0 && l.job.isActive) scope.launch { delay(GRACE_MS); synchronized(loads) { if (l.waiting == 0) l.job.cancel() } }
        }
    }
    /** From leaving the warm-up to the message that takes the load over. */
    private const val GRACE_MS = 3_000L

    /**
     * Loads [model] in Ollama with as much room as is useful and fits. Ollama takes any number, also one that brings the computer down, and
     * where graphics and system memory are one it still says that all is well. So a larger window is never tried to see what happens: one
     * small step is taken, what the model really grew by is read, and the rest is worked out from that. It holds whatever else its owner
     * has set, such as answers side by side. When somebody [hurry]s, what is loaded by then is good enough, and the next warm-up goes on.
     */
    private suspend fun ollama(sv: ModelServer, rh: Rh, model: String, alone: Boolean, hurry: () -> Boolean) {
        val p = HomeProgram.Ollama
        // More room for this model could push out one that somebody else is using.
        if (!alone) return rh.start(p, model)
        fun keep(ctx: Int, bytes: Long = 0) = Catalog.room(sv.id, model, ctx, bytes)
        val known = Catalog.lists.value[sv.id]?.room?.get(model)?.takeIf { System.currentTimeMillis() < it.until }
        if (known != null && known.ctx > 0) {
            val now = larger(rh, model, known.ctx)
            // Somebody changed a setting since, and the same window takes more.
            if (now == null || now > known.bytes + known.bytes / 10) { keep(0); rh.start(p, model) }
            return
        }
        rh.start(p, model)
        if (known != null) return
        // Any other window than the smallest one it chooses by itself was set by somebody.
        val first = if (rh.running(p)?.get(model) == LEAST) rh.weight(model) else null
        val shape = first?.let { rh.shape(model) }
        if (first == null || shape == null || !mayStep(shape)) return keep(0)
        if (hurry()) return
        val second = larger(rh, model, STEP)
        val each = second?.let { grown(shape, it - first) }
        if (second == null || each == null) { keep(0); return rh.start(p, model) }
        val more = room(each, shape.longest)
        if (more == 0) return keep(STEP, second)
        if (hurry()) return
        val third = larger(rh, model, more)
        if (third != null && third - first <= MOST_BYTES) return keep(more, third)
        keep(STEP, second); rh.start(p, model, STEP)
    }

    /** The bytes [model] takes with [ctx], or null when Ollama refuses or a part of the model had to leave the graphics card. */
    private suspend fun larger(rh: Rh, model: String, ctx: Int): Long? =
        try { rh.start(HomeProgram.Ollama, model, ctx); rh.weight(model) } catch (e: RhException) { if (e.code in setOf(401, 403)) throw e; null }

    /** Whether the small step is safe, also if the owner of the computer lets several answers run side by side and each takes a window. */
    fun mayStep(s: HomeReader.Shape) = s.longest >= STEP && s.perToken <= MOST_BYTES / SIDE_BY_SIDE / (STEP - LEAST)

    /** The bytes that each token really takes, from what the model [grew] by in the small step. Null when that cannot be: then `size` was not measured. */
    fun grown(s: HomeReader.Shape, grew: Long): Long? = ceilDiv(grew, STEP - LEAST).takeIf { grew > 0 && it >= s.perToken / LEAST_SHARE }

    /** The window to ask for after the small step, or 0 for none. */
    fun room(perToken: Long, longest: Int): Int = SIZES.map { minOf(it, longest) }.firstOrNull { it > STEP && perToken <= MOST_BYTES / (it - LEAST) } ?: 0

    private fun ceilDiv(a: Long, b: Int) = (a + b - 1) / b
    private const val LEAST = 4_096
    private const val STEP = 8_192
    private val SIZES = listOf(32_768, 16_384)
    private const val SIDE_BY_SIDE = 4
    /** Some models keep whole windows for a part of their layers only, and a window can be kept in a shorter form. Both together come to about this. */
    private const val LEAST_SHARE = 16
    /** The most that a window may add, measured. */
    private const val MOST_BYTES = 4L shl 30
}
