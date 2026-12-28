package app.caboose.mail

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*

/**
 * The reservations that a mail holds as data for programs, in the words of schema.org: as JSON-LD or as microdata. They are kept as they came.
 * What they mean is read in [app.caboose.folders.Bookings].
 */
object MailData {
    private const val MOST = 40
    private const val MAX = 60_000
    private const val DEEP = 12

    @OptIn(ExperimentalSerializationApi::class)
    private val lenient = Json { isLenient = true; allowTrailingComma = true; allowComments = true }
    private val script = Regex("<script\\b[^>]*application/ld\\+json[^>]*>(.*?)</script\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** A JSON list of reservations, or blank when [html] has none. */
    fun of(html: String): String {
        if (!html.contains("schema.org", true)) return ""
        val got = script.findAll(html).mapNotNull { m -> m.groupValues[1].trim().removePrefix("<!--").removeSuffix("-->").removePrefix("//<![CDATA[").removeSuffix("//]]>").let { s -> read(s) ?: read(MailText.decodeEntities(s)) } }.toList() + items(html)
        val out = ArrayList<JsonObject>(); var size = 0
        for (o in got.flatMap { reservations(it, 0) }) { size += o.toString().length; if (out.size == MOST || size > MAX) break; if (o !in out) out += o }
        return if (out.isEmpty()) "" else JsonArray(out).toString()
    }
    private const val EVENT = "CalendarFile"
    /** [data] with the calendar file [ics] of the mail, when that is an invitation, an answer or a cancellation, see [app.caboose.calendar.Ical.core]. */
    fun with(data: String, ics: String): String {
        val core = runCatching { app.caboose.calendar.Ical.core(ics) }.getOrDefault(""); if (core.isEmpty() || core.length > MAX) return data
        val had = (read(data.ifEmpty { "[]" }) as? JsonArray).orEmpty()
        return JsonArray(had + buildJsonObject { put("@type", EVENT); put("ics", core) }).toString()
    }
    /** The calendar file in [data], or null. */
    fun calendar(data: String): String? = if (EVENT !in data) null else (read(data) as? JsonArray)?.firstNotNullOfOrNull { o -> (o as? JsonObject)?.takeIf { type(it) == EVENT }?.let { (it["ics"] as? JsonPrimitive)?.contentOrNull } }
    private fun read(s: String) = runCatching { lenient.parseToJsonElement(s) }.getOrNull()

    /** The short name of a type or a value, without the address before it. */
    fun name(e: JsonElement?): String = ((if (e is JsonArray) e.firstOrNull() else e) as? JsonPrimitive)?.contentOrNull.orEmpty().substringAfterLast('/').substringAfterLast('#')
    fun type(o: JsonObject) = name(o["@type"] ?: o["type"])

    private fun reservations(e: JsonElement, depth: Int): List<JsonObject> = when {
        depth > DEEP -> emptyList()
        e is JsonArray -> e.flatMap { reservations(it, depth + 1) }
        e is JsonObject -> if (type(e).let { it.endsWith("Reservation") && it.length > 11 }) listOf(e) else e.values.flatMap { reservations(it, depth + 1) }
        else -> emptyList()
    }

    // ---- microdata ----

    private val tag = Regex("<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>|([^<]+)|<")
    private val comment = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val void = setOf("br", "img", "hr", "input", "meta", "link", "area", "base", "col", "embed", "source", "wbr")
    private val attr = Regex("([a-zA-Z-]+)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+)))?")

    private class Item(val props: LinkedHashMap<String, JsonElement> = LinkedHashMap()) {
        fun add(k: String, v: JsonElement) { props[k] = props[k]?.let { old -> if (old is JsonArray) JsonArray(old + v) else JsonArray(listOf(old, v)) } ?: v }
    }
    private class Open(val name: String, val item: Item?, val prop: String, val words: StringBuilder?)

    private fun items(html: String): List<JsonElement> {
        if (!html.contains("itemtype", true)) return emptyList()
        val tops = ArrayList<JsonElement>(); val stack = ArrayList<Open>()
        fun owner() = stack.lastOrNull { it.item != null }?.item
        fun put(prop: String, v: JsonElement) { val o = owner(); if (o == null) tops += v else if (prop.isNotEmpty()) prop.split(' ').filter(String::isNotEmpty).forEach { o.add(it, v) } }
        fun close(x: Open) {
            if (x.item != null) put(x.prop, JsonObject(x.item.props)) else if (x.words != null) put(x.prop, JsonPrimitive(x.words.toString().replace(Regex("\\s+"), " ").trim()))
        }
        for (m in tag.findAll(comment.replace(html, ""))) {
            m.groups[4]?.let { t -> val s = MailText.decodeEntities(t.value); stack.forEach { it.words?.append(s) } }
            val name = m.groups[2]?.value?.lowercase() ?: continue
            if (m.groupValues[1] == "/") {
                val i = stack.indexOfLast { it.name == name }
                if (i >= 0) while (stack.size > i) close(stack.removeAt(stack.lastIndex))
                continue
            }
            val a = attr.findAll(m.groupValues[3]).associate { x -> x.groupValues[1].lowercase() to MailText.decodeEntities(x.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()) }
            val prop = a["itemprop"].orEmpty()
            val item = if ("itemscope" in a) Item().also { it.props["@type"] = JsonPrimitive(a["itemtype"].orEmpty()) } else null
            val value = if (item == null && prop.isNotEmpty()) a["content"] ?: a["datetime"] ?: (if (name == "link" || name == "a" || name == "img") a["href"] ?: a["src"] else null) else null
            if (value != null) put(prop, JsonPrimitive(value.trim()))
            val open = Open(name, item, prop, if (item == null && prop.isNotEmpty() && value == null) StringBuilder() else null)
            if (name in void) { if (item != null) close(open) } else if (stack.size < 200) stack += open
        }
        while (stack.isNotEmpty()) close(stack.removeAt(stack.lastIndex))
        return tops
    }
}
