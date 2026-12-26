package app.caboose.place

import android.content.Context
import app.caboose.agent.MemTools
import app.caboose.data.Prefs
import app.caboose.folders.HealthChats
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.util.Locale

/**
 * The town the phone is in, for the end of each message, so that an answer fits where the person is. Only from a position the phone already
 * has, when it may be read: nothing is asked, no satellite is turned on and an answer never waits for it. The town and the country, no
 * street and no coordinates. Whoever needs more reads the position with the tool.
 */
object TownNow {
    /** Older than this the person may be in another town. */
    const val AGE_MS = 3_600_000L
    /** A position that is less exact than this does not say which town it is. */
    const val WITHIN_M = 10_000f
    /** As long as the phone moved less than this, the town is the one that was looked up. */
    const val MOVED_M = 3_000.0
    /** A message goes without the town after this. The lookup goes on, for the next one. */
    private const val WAIT_MS = 300L

    /** The country is empty when the lookup has none. */
    data class Town(val name: String, val country: String)
    private data class Kept(val at: Spot, val tongue: Locale, val town: Town)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var kept: Kept? = null
    private var looking: Pair<Spot, Deferred<Town?>>? = null
    /** The lookup, which a test puts its own in place of. */
    internal var look: suspend (Context, Spot) -> Town? = { c, s -> Position.townAt(c, s) }
    internal var fix: (Context) -> Fix? = { c -> Position.last(c, LocationAccess.precise(c)) }

    /** Empty when it may not be told, is not known, or is not known yet. A chat on a folder about health does not say it. */
    suspend fun line(ctx: Context, chat: String?): String {
        // Whoever set the tool to ask first, or switched it off, did not say yes to this either.
        if (!LocationAccess.has(ctx) || !Prefs.get(ctx).value.run { toolOn[PlaceTools.READ] != false && (toolPerm[PlaceTools.READ] ?: "auto") == "auto" } || !Position.on(ctx)) return ""
        if (HealthChats.healthFolder(ctx, chat) != null) return ""
        val at = fix(ctx)?.takeIf { it.ageMs <= AGE_MS && it.within <= WITHIN_M } ?: return ""
        return words(town(ctx, at.spot) ?: return "", at.ageMs)
    }

    // ---- the town is not a fact about the person ----

    private val told = Regex("The phone is in or near (.{1,130}?) \\((?:just now|\\d+ \\w+ ago)\\)\\.")
    private val keeps = mapOf("memory_save" to "text", MemTools.SAVE to "content")
    /** What these found is about the town because the model gave it to them. */
    private val here = setOf("weather", "web_search", "web_fetch", "maps_open")

    /**
     * What is wrong with a fact the model wants to keep about the person, or null. Models made "loves living in Selvhaven" of "I love it here":
     * a town or country that only the end of a message named, and no word of the person and nothing that was read, is not kept. [msgs]: what
     * the model was sent.
     */
    fun slip(tool: String, args: JsonObject, msgs: List<JsonElement>): String? {
        val fact = (args[keeps[tool] ?: return null] as? JsonPrimitive)?.contentOrNull ?: return null
        val names = HashMap<String, String>(); val places = LinkedHashSet<String>(); val said = StringBuilder()
        for (m in msgs.filterIsInstance<JsonObject>()) {
            (m["tool_calls"] as? JsonArray)?.forEach { c -> runCatching { names[c.jsonObject["id"]!!.jsonPrimitive.content] = c.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content } }
            val role = (m["role"] as? JsonPrimitive)?.contentOrNull; val text = when (val c = m["content"]) {
                is JsonPrimitive -> c.contentOrNull.orEmpty()
                is JsonArray -> c.joinToString("\n") { p -> ((p as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty() }
                else -> ""
            }
            if (role == "assistant" || names[(m["tool_call_id"] as? JsonPrimitive)?.contentOrNull] in here) continue
            if (role == "user") told.findAll(text).forEach { places += it.groupValues[1].split(", ") }
            said.append(told.replace(text, "")).append('\n')
        }
        fun names(place: String, text: CharSequence) = Regex("(?<!\\p{L})" + Regex.escape(place) + "(?!\\p{L})", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val slip = places.firstOrNull { it.isNotBlank() && names(it, fact) && !names(it, said) } ?: return null
        return "$slip is only where the phone is now, and the user did not name it. Save the fact without it."
    }

    internal fun words(t: Town, ageMs: Long): String {
        val place = listOf(t.name, t.country).filter { it.isNotBlank() }.distinct().joinToString(", ")
        return "The phone is in or near $place (${PlaceText.age(ageMs)})."
    }

    private suspend fun town(ctx: Context, s: Spot): Town? {
        val tongue = Locale.getDefault()
        kept?.takeIf { it.tongue == tongue && PlaceText.distance(it.at, s) < MOVED_M }?.let { return it.town }
        val work = synchronized(this) {
            looking?.takeIf { (at, w) -> w.isActive && PlaceText.distance(at, s) < MOVED_M }?.second
                ?: scope.async { runCatching { look(ctx, s) }.getOrNull()?.also { kept = Kept(s, tongue, it) } }.also { looking = s to it }
        }
        return withTimeoutOrNull(WAIT_MS) { work.await() }
    }

    internal fun forget() = synchronized(this) { kept = null; looking = null }
}
