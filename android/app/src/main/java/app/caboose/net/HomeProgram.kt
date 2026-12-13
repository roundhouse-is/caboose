package app.caboose.net

import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

/** A program for models on one's own computer that is known by its answers. [label] is its own name. */
enum class HomeProgram(val label: String) { Lemonade("Lemonade"), Ollama("Ollama"), LmStudio("LM Studio") }

/**
 * What these three programs say outside the plain model list: what their models can do, which one is loaded, and with how much room.
 * Nothing here loads a model, except [load], which is only sent with a message.
 */
object HomeReader {
    /** An older Ollama is asked about each model by itself, and about no more than this many. */
    private const val EACH = 30

    /** [get] answers with the body of a page, or null when it is not there. [post] sends a question to one. */
    suspend fun read(list: SavedList, post: suspend (String, JsonObject) -> String? = { _, _ -> null }, get: suspend (String) -> String?): SavedList {
        if (list.program == HomeProgram.Lemonade) return list.running(get(status(HomeProgram.Lemonade))?.let(::loaded))
        // Any other list that says what its models do needs no second page.
        if (list.state != ListState.Names) return list
        if (get("/")?.trim() == "Ollama is running") {
            val tags = get("/api/tags")?.let(::parseList)?.takeIf { it.state == ListState.Full }
                ?: coroutineScope { list.models.take(EACH).map { m -> async { post("/api/show", buildJsonObject { put("model", m.id) })?.let { able(m.id, it) } } }.awaitAll() }
                    .filterNotNull().takeIf { it.isNotEmpty() }?.let { parseList(buildJsonObject { put("data", JsonArray(it)) }.toString()) }
                ?: return list.copy(program = HomeProgram.Ollama)
            return list.filled(tags, HomeProgram.Ollama).running(get(status(HomeProgram.Ollama))?.let(::loaded))
        }
        // The older page has another shape and the same names.
        val detail = get("/api/v1/models")?.takeIf { "\"loaded_instances\"" in it } ?: get("/api/v0/models")?.takeIf { "\"max_context_length\"" in it }
        return detail?.let(::parseList)?.let { list.filled(it, HomeProgram.LmStudio, copies(detail)).running(loaded(detail)) } ?: list
    }

    /** The page of one model as a row of a list. */
    private fun able(id: String, body: String): JsonObject? =
        (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("capabilities")?.let { c -> buildJsonObject { put("id", id); put("capabilities", c) } }

    /** The program behind a server that has no models yet, so that it can be named. */
    suspend fun empty(get: suspend (String) -> String?): HomeProgram? = when {
        get(status(HomeProgram.Lemonade))?.let(::loaded) != null -> HomeProgram.Lemonade
        get("/")?.trim() == "Ollama is running" -> HomeProgram.Ollama
        // It says this, with status 200, for any path it does not have.
        "Unexpected endpoint or method" in get("/").orEmpty() -> HomeProgram.LmStudio
        else -> null
    }

    /** A model that is loaded twice in LM Studio has two rows in the plain list, each with its own name. This is the model behind each. */
    private fun copies(body: String): Map<String, String> = rows(body, "models").flatMap { m -> instances(m).mapNotNull { i -> i.word("id")?.let { it to m.word("key").orEmpty() } } }.toMap()

    /** The page that says what is loaded now. LM Studio has it in its list. */
    fun status(p: HomeProgram) = when (p) { HomeProgram.Lemonade -> "/v1/health"; HomeProgram.Ollama -> "/api/ps"; HomeProgram.LmStudio -> "/api/v1/models" }

    /** The request that loads [model] and does as good as nothing else, as a path and a body. Only Ollama is ever given a window, [ctx]. */
    fun load(p: HomeProgram, model: String, ctx: Int = 0): Pair<String, JsonObject> = when (p) {
        HomeProgram.Lemonade -> "/v1/load" to buildJsonObject { put("model_name", model) }
        HomeProgram.Ollama -> "/api/generate" to buildJsonObject { put("model", model); put("stream", false); if (ctx > 0) putJsonObject("options") { put("num_ctx", ctx) } }
        // What its own load request starts stays in memory for good, beside the next one. What a question starts leaves after an hour.
        HomeProgram.LmStudio -> "/v1/completions" to buildJsonObject { put("model", model); put("prompt", "Hi"); put("max_tokens", 1) }
    }

    /**
     * The bytes [model] takes in Ollama, which counts what the engine has really set aside. Null when it does not say, when a part of the
     * model is not in graphics memory, and when anything else is loaded.
     */
    fun weight(body: String, model: String): Long? = rows(body, "models").singleOrNull()
        ?.takeIf { (it.word("model") ?: it.word("name")) == model && it.long("size") > 0 && it.long("size_vram") >= it.long("size") }?.long("size")

    /** What Ollama says about the shape of a model: the bytes that each token of a window takes at most, and the longest window. Null when it leaves something out. */
    fun shape(body: String): Shape? {
        val i = page(body)?.get("model_info") as? JsonObject ?: return null
        val arch = i.word("general.architecture") ?: return null
        fun n(k: String) = i.long("$arch.$k")
        val heads = n("attention.head_count"); if (heads <= 0) return null
        val each = n("embedding_length") / heads
        val kv = n("attention.head_count_kv").takeIf { it > 0 } ?: heads
        val perToken = n("block_count") * kv * ((n("attention.key_length").takeIf { it > 0 } ?: each) + (n("attention.value_length").takeIf { it > 0 } ?: each)) * HALF_FLOAT
        return Shape(perToken, n("context_length").toInt()).takeIf { perToken > 0 && it.longest > 0 }
    }
    data class Shape(val perToken: Long, val longest: Int)
    private const val HALF_FLOAT = 2

    /** Loaded models and the window each was given, 0 when that is not said. Null when [body] is not such a page. */
    fun loaded(body: String): Map<String, Int>? {
        val o = page(body)
        if (o?.get("all_models_loaded") is JsonArray) return rows(body, "all_models_loaded").mapNotNull { m -> m.word("model_name")?.let { it to m.num("recipe_options", "ctx_size") } }.toMap()
        if (o?.get("models") !is JsonArray) return null
        val models = rows(body, "models")
        if (models.any { "loaded_instances" in it }) return models.flatMap(::instances).mapNotNull { i -> i.word("id")?.let { it to i.num("config", "context_length") } }.toMap()
        return models.mapNotNull { m -> (m.word("model") ?: m.word("name"))?.let { it to m.num("context_length") } }.toMap()
    }

    private fun page(body: String) = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
    private fun rows(body: String, k: String) = (page(body)?.get(k) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    private fun instances(m: JsonObject) = (m["loaded_instances"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull ?: 0
    private fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.num(vararg at: String) = (at.dropLast(1).fold(this as JsonObject?) { o, k -> o?.get(k) as? JsonObject }?.get(at.last()) as? JsonPrimitive)?.intOrNull ?: 0
}

/** This list of names with what [detail] says about the same models, or about the one each is a copy of. */
private fun SavedList.filled(detail: SavedList, by: HomeProgram, copies: Map<String, String> = emptyMap()): SavedList {
    val known = detail.models.associateBy { it.id }
    val all = models.map { m -> (known[m.id] ?: known[copies[m.id]])?.copy(id = m.id) ?: m }
    return copy(models = all, state = if (models.any { it.id in known || it.id in copies }) ListState.Full else state, program = by)
}

/** This list with the models in [now] marked as loaded, and the window each was given. */
fun SavedList.running(now: Map<String, Int>?): SavedList =
    if (now == null) this else copy(models = models.map { m -> now[m.id]?.let { m.copy(loaded = true, ctx = if (it > 0) it else m.ctx) } ?: m.copy(loaded = false) })
