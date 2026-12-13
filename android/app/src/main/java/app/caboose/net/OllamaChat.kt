package app.caboose.net

import kotlinx.serialization.json.*

/**
 * Ollama's own chat path, in the shapes of the one that every other server has.
 *
 * `/v1/chat/completions` takes no window there. It loads a model that has a larger one again, with the small one, and drops the start of a
 * chat that is too long without a word. `/api/chat` keeps the window it is told and refuses instead.
 */
object OllamaChat {
    const val PATH = "/api/chat"

    /** [ctx] is the window the model has now, so that asking changes nothing. 0 when that is not known. */
    fun body(model: String, messages: JsonArray, tools: JsonArray?, ctx: Int, maxTokens: Int?): JsonObject = buildJsonObject {
        put("model", model); put("stream", true); put("truncate", false)
        val names = HashMap<String, String>()
        putJsonArray("messages") { messages.forEach { m -> (m as? JsonObject)?.let { add(message(it, names)) } } }
        if (!tools.isNullOrEmpty()) put("tools", tools)
        if (ctx > 0 || maxTokens != null) putJsonObject("options") { if (ctx > 0) put("num_ctx", ctx); if (maxTokens != null) put("num_predict", maxTokens) }
    }

    private fun message(m: JsonObject, names: MutableMap<String, String>) = buildJsonObject {
        put("role", m["role"] ?: JsonPrimitive("user"))
        val parts = (m["content"] as? JsonArray)?.mapNotNull { it as? JsonObject }
        put("content", parts?.mapNotNull { it.word("text") }?.joinToString("\n") ?: m.word("content").orEmpty())
        parts?.mapNotNull { (it["image_url"] as? JsonObject)?.word("url")?.substringAfter(";base64,", "")?.ifEmpty { null } }?.takeIf { it.isNotEmpty() }
            ?.let { pics -> putJsonArray("images") { pics.forEach { add(it) } } }
        (m["tool_calls"] as? JsonArray)?.let { calls ->
            putJsonArray("tool_calls") {
                calls.mapNotNull { it as? JsonObject }.forEach { c ->
                    val f = c["function"] as? JsonObject; val name = f?.word("name").orEmpty(); val id = c.word("id").orEmpty()
                    names[id] = name
                    addJsonObject { put("id", id); putJsonObject("function") { put("name", name); put("arguments", read(f?.word("arguments").orEmpty()) ?: JsonObject(emptyMap())) } }
                }
            }
        }
        m.word("tool_call_id")?.let { id -> put("tool_call_id", id); names[id]?.let { put("tool_name", it) } }
    }

    /** One line of its answer as the piece of an answer that other servers send. [calls] is how many tool calls came before it. */
    fun chunk(line: String, calls: Int): JsonObject? {
        val o = read(line) ?: return null
        if ("error" in o) return o
        val m = o["message"] as? JsonObject
        val done = (o["done"] as? JsonPrimitive)?.booleanOrNull == true
        return buildJsonObject {
            o["model"]?.let { put("model", it) }
            putJsonArray("choices") {
                addJsonObject {
                    putJsonObject("delta") {
                        m?.word("content")?.let { put("content", it) }; m?.word("thinking")?.let { put("reasoning", it) }
                        (m?.get("tool_calls") as? JsonArray)?.let { l ->
                            putJsonArray("tool_calls") {
                                l.mapNotNull { it as? JsonObject }.forEachIndexed { i, c ->
                                    val f = c["function"] as? JsonObject
                                    addJsonObject { put("index", calls + i); put("id", c.word("id").orEmpty()); putJsonObject("function") { put("name", f?.word("name").orEmpty()); put("arguments", (f?.get("arguments") ?: JsonObject(emptyMap())).toString()) } }
                                }
                            }
                        }
                    }
                    if (done) put("finish_reason", o.word("done_reason") ?: "stop")
                }
            }
            if (done) putJsonObject("usage") {
                put("prompt_tokens", o.num("prompt_eval_count")); put("completion_tokens", o.num("eval_count"))
                if ("prompt_eval_cached_count" in o) putJsonObject("prompt_tokens_details") { put("cached_tokens", o.num("prompt_eval_cached_count")) }
            }
        }
    }

    private fun read(s: String) = runCatching { Json.parseToJsonElement(s) }.getOrNull() as? JsonObject
    private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: 0
}
