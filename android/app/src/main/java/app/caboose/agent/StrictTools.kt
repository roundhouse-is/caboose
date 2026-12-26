package app.caboose.agent

import app.caboose.net.ChatEvent
import app.caboose.net.RhException
import app.caboose.net.RhModel
import app.caboose.net.ToolCall
import kotlinx.serialization.json.*

/**
 * Tools in strict mode: the server holds each call to the schema of its tool, so a call is well formed by construction. Strict mode takes
 * only a part of JSON Schema: every object closed, every property required, an optional one as nullable. A function whose schema cannot be
 * put that way, such as an object with free keys, goes without it.
 */
object StrictTools {
    /** The keywords that strict mode takes. Others, such as `default` or `minLength`, are left out, and the tool checks what it is given. */
    private val kept = setOf(
        "type", "description", "properties", "required", "additionalProperties", "items", "enum", "const", "anyOf", "\$ref", "\$defs", "definitions",
        "pattern", "format", "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum", "multipleOf", "minItems", "maxItems",
    )

    private val made = object : LinkedHashMap<JsonArray, JsonArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<JsonArray, JsonArray>) = size > 8
    }

    /** The tool block in strict mode. Made once for each block, so the same tools give the same bytes in every turn. */
    fun of(spec: JsonArray): JsonArray = synchronized(made) { made.getOrPut(spec) { JsonArray(spec.map(::tool)) } }

    private fun tool(t: JsonElement): JsonElement {
        val o = t as? JsonObject ?: return t
        val f = o["function"] as? JsonObject ?: return t
        val p = f["parameters"] as? JsonObject ?: JsonObject(mapOf("type" to JsonPrimitive("object"), "properties" to JsonObject(emptyMap())))
        val strict = runCatching { schema(p, root = true) }.getOrNull()?.takeIf { it["type"] == JsonPrimitive("object") } ?: return t
        return JsonObject(o + ("function" to JsonObject(f + ("parameters" to strict) + ("strict" to JsonPrimitive(true)))))
    }

    /** [s] as strict mode takes it. Throws where it cannot be. At the [root], an object without properties is a tool that takes none. */
    internal fun schema(s: JsonObject, root: Boolean = false): JsonObject {
        if (listOf("oneOf", "allOf", "not", "patternProperties").any { it in s }) error("not in strict mode")
        val out = LinkedHashMap<String, JsonElement>()
        for ((k, v) in s) if (k in kept) out[k] = v
        (s["items"] as? JsonObject)?.let { out["items"] = schema(it) }
        (s["anyOf"] as? JsonArray)?.let { a -> out["anyOf"] = JsonArray(a.map { schema(it as JsonObject) }) }
        for (d in listOf("\$defs", "definitions")) (s[d] as? JsonObject)?.let { defs -> out[d] = JsonObject(defs.mapValues { schema(it.value as JsonObject) }) }
        if (types(s).contains("object") || "properties" in s) {
            // An object with keys of its own choosing has no schema that closes it.
            if ("properties" !in s && !root) error("open object")
            if (s["additionalProperties"].let { it != null && it != JsonPrimitive(false) }) error("open object")
            val props = s["properties"] as? JsonObject ?: JsonObject(emptyMap())
            val required = (s["required"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty().toSet()
            out["properties"] = JsonObject(props.mapValues { (k, v) -> schema(v as JsonObject).let { if (k in required) it else nullable(it) } })
            out["required"] = JsonArray(props.keys.map(::JsonPrimitive))
            out["additionalProperties"] = JsonPrimitive(false)
        }
        return JsonObject(out)
    }

    private fun types(s: JsonObject): List<String> = when (val t = s["type"]) {
        is JsonPrimitive -> listOfNotNull(t.contentOrNull)
        is JsonArray -> t.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        else -> emptyList()
    }

    /** The same schema that also takes null, which is how strict mode says that a property may be left out. */
    private fun nullable(s: JsonObject): JsonObject {
        val t = types(s)
        if ("null" in t) return s
        if (t.isEmpty() || "\$ref" in s || "const" in s) return JsonObject(mapOf("anyOf" to JsonArray(listOf(s, JsonObject(mapOf("type" to JsonPrimitive("null"))))))
            .let { if (s["description"] != null) JsonObject(it + ("description" to s["description"]!!)) else it })
        val out = LinkedHashMap<String, JsonElement>(s)
        out["type"] = JsonArray((t + "null").map(::JsonPrimitive))
        (s["enum"] as? JsonArray)?.let { if (JsonNull !in it) out["enum"] = JsonArray(it + JsonNull) }
        return JsonObject(out)
    }

    /** The arguments of a strict call without the nulls that stand for what the model left out. */
    fun unnull(c: ToolCall): ToolCall {
        val o = runCatching { Json.parseToJsonElement(c.args.ifBlank { "{}" }) as? JsonObject }.getOrNull() ?: return c
        return c.copy(args = drop(o).toString())
    }

    private val places = setOf("to", "from", "place")

    /** Some models write the word null for a place they leave out, and the address lookup finds Van-der-Nüll-Gasse in Vienna for it. */
    fun placed(c: ToolCall): ToolCall {
        val o = runCatching { Json.parseToJsonElement(c.args) as? JsonObject }.getOrNull() ?: return c
        val kept = o.filterNot { (k, v) -> k in places && v is JsonPrimitive && v.content == "null" }
        return if (kept.size == o.size) c else c.copy(args = JsonObject(kept).toString())
    }

    private fun drop(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.filterValues { it !is JsonNull }.mapValues { drop(it.value) })
        is JsonArray -> JsonArray(e.map(::drop))
        else -> e
    }

    /** A refusal that names strict mode. */
    fun refused(e: RhException): Boolean = (e.code == 400 || e.code == 422) && (e.said + " " + e.message).contains("strict", ignoreCase = true)

    /** Strict mode only on facts: this phone saw it taken or refused, else the list states that the model holds to a schema. */
    fun on(learned: Tri, m: RhModel?): Boolean = if (learned != Tri.Unknown) learned == Tri.Yes else m?.strict == true
}

/**
 * Sends one request in strict mode where [on] says so. When the server refuses the word, the request goes once more without it and the
 * phone remembers, see [learn]. [known] is what was learned before, so a yes is written only once.
 */
class StrictWire(on: Boolean, private var known: Tri, private val learn: (Boolean) -> Unit) {
    var on = on; private set

    /** The block that goes out for [spec]. */
    fun block(spec: JsonArray?): JsonArray? = if (on && spec != null && spec.isNotEmpty()) StrictTools.of(spec) else spec

    suspend fun send(spec: JsonArray?, onEvent: suspend (ChatEvent) -> Unit, go: suspend (JsonArray?, suspend (ChatEvent) -> Unit) -> Unit) {
        val strict = block(spec)
        if (strict === spec) return go(spec, onEvent)
        var heard = false
        try {
            go(strict) { ev -> heard = true; onEvent(if (ev is ChatEvent.Calls) ChatEvent.Calls(ev.calls.map(StrictTools::unnull)) else ev) }
        } catch (e: RhException) {
            if (heard || !StrictTools.refused(e)) throw e
            on = false; known = Tri.No; learn(false)
            return go(spec, onEvent)
        }
        if (known != Tri.Yes) { known = Tri.Yes; learn(true) }
    }
}
