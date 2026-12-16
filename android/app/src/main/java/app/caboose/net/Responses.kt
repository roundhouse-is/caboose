package app.caboose.net

import kotlinx.serialization.json.*
import java.security.MessageDigest

/**
 * A chat as OpenAI's Responses format wants it, for servers that take nothing else: https://developers.openai.com/siwc/token-sharing-open-source.
 *
 * Every message becomes its items by itself and in its order, and `input` comes last in the body. So what one turn sent is, byte for
 * byte, the beginning of what the next one sends, as [app.caboose.agent.replayMessages] promises for the messages. Fields that this way
 * refuses are not sent, among them any limit for the length of an answer.
 */
object ResponsesBody {
    const val PATH = "/v1/responses"
    /** Tools are only taken in a named group. The name is part of every call that is sent back. */
    const val GROUP = "caboose"
    private const val ABOUT = "What Caboose can do on this phone and with the services the person connected."
    private const val ID_MAX = 64

    /** [grouped]: the tools go in one named group, as ChatGPT wants them. Other servers take them one by one. */
    fun of(model: String, messages: JsonArray, tools: JsonArray?, choice: String = "auto", grouped: Boolean = true): JsonObject = buildJsonObject {
        val all = messages.mapNotNull { it as? JsonObject }
        val first = all.firstOrNull()?.takeIf { it.word("role") == "system" }
        put("model", model)
        first?.let { text(it["content"]) }?.ifBlank { null }?.let { put("instructions", it) }
        if (!tools.isNullOrEmpty()) { put("tools", if (grouped) group(tools) else JsonArray(functions(tools))); put("tool_choice", choice) }
        put("store", false)
        put("stream", true)
        put("input", input(if (first == null) all else all.drop(1), grouped))
    }

    private fun group(tools: JsonArray) = buildJsonArray {
        addJsonObject {
            put("type", "namespace"); put("name", GROUP); put("description", ABOUT)
            put("tools", JsonArray(functions(tools)))
        }
    }

    private fun functions(tools: JsonArray) = tools.mapNotNull { (it as? JsonObject)?.get("function") as? JsonObject }.map { f ->
        buildJsonObject {
            put("type", "function")
            f["name"]?.let { put("name", it) }; f["description"]?.let { put("description", it) }; f["parameters"]?.let { put("parameters", it) }
            // Left out, it would mean that every field has to be filled in.
            put("strict", false)
        }
    }

    private fun input(messages: List<JsonObject>, grouped: Boolean) = buildJsonArray {
        // Some servers count their calls from 0 in every round. Here an id has to be the only one, so a later one gets a number.
        val seen = HashMap<String, Int>(); val now = HashMap<String, String>()
        fun fresh(id: String): String {
            val n = (seen[id] ?: 0) + 1; seen[id] = n
            val full = if (n == 1) id else "${id}_$n"
            return (if (full.length <= ID_MAX) full else "call_" + MessageDigest.getInstance("SHA-256").digest(full.toByteArray()).joinToString("") { "%02x".format(it) }.take(40)).also { now[id] = it }
        }
        messages.forEach { m ->
            when (val role = m.word("role")) {
                "tool" -> addJsonObject { val id = m.word("tool_call_id").orEmpty(); put("type", "function_call_output"); put("call_id", now[id] ?: id); put("output", text(m["content"])) }
                "assistant" -> {
                    text(m["content"]).takeIf { it.isNotBlank() }?.let { t -> addJsonObject { put("role", "assistant"); put("content", t) } }
                    (m["tool_calls"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.forEach { c ->
                        val f = c["function"] as? JsonObject
                        addJsonObject {
                            put("type", "function_call"); put("call_id", fresh(c.word("id").orEmpty())); put("name", f?.word("name").orEmpty())
                            if (grouped) put("namespace", GROUP)
                            put("arguments", f?.word("arguments").orEmpty())
                        }
                    }
                }
                else -> addJsonObject {
                    put("role", if (role == "system") "developer" else role.orEmpty())
                    val parts = m["content"] as? JsonArray
                    if (parts == null) put("content", text(m["content"])) else putJsonArray("content") { parts.mapNotNull { it as? JsonObject }.forEach { p -> part(p)?.let { add(it) } } }
                }
            }
        }
    }

    private fun part(p: JsonObject): JsonObject? = when (p.word("type")) {
        "text" -> buildJsonObject { put("type", "input_text"); put("text", p.word("text").orEmpty()) }
        "image_url" -> (p["image_url"] as? JsonObject)?.word("url")?.let { u -> buildJsonObject { put("type", "input_image"); put("image_url", u) } }
        else -> null
    }
    private fun text(e: JsonElement?): String = when (e) {
        is JsonArray -> e.mapNotNull { (it as? JsonObject)?.word("text") }.joinToString("\n")
        is JsonPrimitive -> e.contentOrNull.orEmpty()
        else -> ""
    }
}

private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.obj(k: String) = this[k] as? JsonObject

/** Reads the stream that answers a [ResponsesBody]. One for each request. */
class ResponsesReader {
    /** How an answer ended. Nothing but [Whole] and [Short] is an answer. */
    sealed interface End {
        data object Whole : End
        /** It is as long as it may get, or was stopped by a filter: [finish] as chat completions name it. */
        data class Short(val finish: String) : End
        data class Failed(val error: JsonObject?, val said: String) : End
        /** It broke off for a [reason] that nobody has described. */
        data class Broken(val reason: String) : End
    }
    var end: End? = null; private set

    private val calls = linkedMapOf<Int, JsonObject>()
    private val names = HashMap<Int, String>()
    private var spoke = false; private var part = ""

    /** [line] is one line of the stream. Calls come only with the end of a whole answer, so no half one is ever carried out. */
    fun take(line: String): List<ChatEvent> {
        if (end != null || !line.startsWith("data:")) return emptyList()
        val o = runCatching { Json.parseToJsonElement(line.removePrefix("data:").trim()) }.getOrNull() as? JsonObject ?: return emptyList()
        val at = o.number("output_index") ?: 0
        return when (o.word("type")) {
            "response.output_text.delta", "response.refusal.delta" -> say(o.word("delta").orEmpty(), "$at/${o.number("content_index") ?: 0}")
            "response.reasoning_summary_text.delta", "response.reasoning_text.delta" -> o.word("delta")?.ifEmpty { null }?.let { listOf(ChatEvent.Reasoning(it)) }.orEmpty()
            "response.output_item.added" -> { o.obj("item")?.takeIf(::call)?.let { names[at] = it.word("name").orEmpty() }; emptyList() }
            "response.function_call_arguments.delta" -> o.word("delta")?.ifEmpty { null }?.let { listOf(ChatEvent.Writing(names.keys.sorted().indexOf(at).coerceAtLeast(0), names[at].orEmpty(), it)) }.orEmpty()
            "response.output_item.done" -> { o.obj("item")?.takeIf(::call)?.let { calls[at] = it }; emptyList() }
            "response.completed" -> finish(o.obj("response"), End.Whole)
            "response.incomplete" -> finish(o.obj("response"), when (val why = o.obj("response")?.obj("incomplete_details")?.word("reason")) { "max_output_tokens" -> End.Short("length"); "content_filter" -> End.Short("content_filter"); else -> End.Broken(why.orEmpty()) })
            "response.failed" -> { val e = o.obj("response")?.obj("error"); end = End.Failed(e, e?.word("message").orEmpty()); emptyList() }
            // Some put the error into a field of its own, others are one themselves.
            "error" -> { val e = o.obj("error") ?: o; end = End.Failed(e, e.word("message").orEmpty()); emptyList() }
            else -> emptyList()
        }
    }

    private fun call(item: JsonObject) = item.word("type") == "function_call"
    private fun say(text: String, where: String): List<ChatEvent> {
        if (text.isEmpty()) return emptyList()
        val gap = if (spoke && part != where) "\n\n" else ""
        spoke = true; part = where
        return listOf(ChatEvent.Delta(gap + text))
    }

    private fun finish(r: JsonObject?, how: End): List<ChatEvent> = buildList {
        end = how
        val out = (r?.get("output") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        if (!spoke) out.forEachIndexed { i, item -> (item["content"] as? JsonArray)?.takeIf { item.word("type") == "message" }?.mapNotNull { it as? JsonObject }?.forEachIndexed { k, p -> addAll(say(p.word("text") ?: p.word("refusal") ?: "", "$i/$k")) } }
        r?.obj("usage")?.let { u ->
            val cached = u.obj("input_tokens_details")?.number("cached_tokens")
            add(ChatEvent.Usage(u.number("input_tokens") ?: 0, cached ?: 0, u.number("output_tokens") ?: 0, told = cached != null))
        }
        if (how is End.Broken) return@buildList
        val wanted = calls.toSortedMap().values.ifEmpty { out.filter(::call) }
        if (how == End.Whole && wanted.isNotEmpty()) add(ChatEvent.Calls(wanted.mapIndexed { i, c -> ToolCall(c.word("call_id")?.ifBlank { null } ?: "call_$i", c.word("name").orEmpty(), c.word("arguments")?.ifBlank { null } ?: "{}") }))
        add(ChatEvent.Done(when { how is End.Short -> how.finish; wanted.isNotEmpty() -> "tool_calls"; else -> "stop" }, r?.word("model")))
    }
}
