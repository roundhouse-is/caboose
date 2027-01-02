package app.caboose.net

import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class RhModel(
    val id: String, val modality: String, val name: String, val alias: Boolean,
    /** Usable prompt window in tokens, 0 when the server does not say. */
    val ctx: Int = 0,
    /** Whether it can call tools, null when the list does not say. */
    val tools: Boolean? = null,
    /** Whether it can read images, null when the list does not say. */
    val vision: Boolean? = null,
    /** Whether the server holds its answers to a schema, so tools may go in strict mode. Null when the list does not say. */
    val strict: Boolean? = null,
    /** An image model that only changes a picture it is given and cannot draw from words, null when nothing says so. */
    val needsPicture: Boolean? = null,
    /** How many pictures an image model takes for one change, null when nothing says so. */
    val pictures: Int? = null,
    val local: Boolean? = null,
    val reasoning: Boolean = false,
    /** An alias that fans out to a pool of models; its caps are the gateway's promise, not a fact about one model. */
    val pool: Boolean = false,
    /** The gateway flags it as a decision model (System One wire), not a chat model. */
    val decision: Boolean = false,
    /** An image model that takes a seed, so several takes of one prompt are sure to differ. */
    val seed: Boolean = false,
    /** False when the first message has to wait until the server has loaded it, null when the list does not say. */
    val loaded: Boolean? = null,
    /** The voices of a speech model, when the list names them, or those a server named for a [probed] or [ttsProbed] one, see [speaks]. */
    val voices: List<String> = emptyList(),
    /** The list states that it hears and speaks in one realtime session, see [realtimeOf]. */
    val realtime: Boolean = false,
    /** A probe found that it opens a realtime session, not the list. See [realtime]. */
    val probed: Boolean = false,
    /** The row states `owned_by == "llamacpp"`, whose voices come from `/props?model=`. */
    val llamaCpp: Boolean = false,
    /** A `/props?model=` probe found server-named voices for this model. */
    val ttsProbed: Boolean = false,
    /** The list states audio among its input or output modalities. */
    val audio: Boolean = false,
    /** Its stated job is reading text from pictures: the id or a label names "ocr", and the list says it takes images. */
    val ocr: Boolean = false,
    /** The formats it is served in, see [Wire]. Null when the list does not say. */
    val wires: List<String>? = null,
    /** What it costs, when the list says. Caboose never ranks models by it. */
    val price: Price? = null,
    /** The server states that this model searches and reads by itself (a deep-research model). Never guessed from the name. */
    val searches: Boolean = false,
) {
    /** A model that reads text aloud with server-named voices, found by a realtime or `/props` probe. */
    val speaks get() = voices.isNotEmpty() && (probed || ttsProbed)
}

/** Dollars for a million tokens. [output] is null when the list gives only the price of what is read. */
@Serializable
data class Price(val input: Double, val output: Double? = null)

/**
 * The formats in which a server takes a chat. A list in the shape of models.dev names them for each model, OpenCode in `api`, models.dev
 * by the AI SDK package in `provider.npm`. Caboose speaks [CHAT] and [RESPONSES]; a model served only in another one cannot be offered.
 */
object Wire {
    const val CHAT = "chat"
    const val RESPONSES = "responses"
    const val MESSAGES = "messages"
    const val GOOGLE = "google"
    private val NAMES = mapOf("chat-completions" to CHAT, "responses" to RESPONSES, "messages" to MESSAGES, "generate-content" to GOOGLE, "interactions" to GOOGLE)
    private val PACKAGES = mapOf("@ai-sdk/openai-compatible" to CHAT, "@ai-sdk/openai" to RESPONSES, "@ai-sdk/anthropic" to MESSAGES, "@ai-sdk/google" to GOOGLE)
    fun named(key: String) = NAMES[key]
    fun packaged(npm: String) = PACKAGES[npm]
    /** False only when the list says, and says no format that Caboose speaks. */
    fun spoken(wires: List<String>?) = wires == null || CHAT in wires || RESPONSES in wires
    fun onlyResponses(wires: List<String>?) = wires != null && CHAT !in wires && RESPONSES in wires
}

/** Parses a `/v1/models` body. Pure, so the payload shape can be pinned by a fixture. */
fun parseModels(body: String): List<RhModel> = parseList(body)?.models ?: throw RhException("That is not a model list.")

/** A stable fingerprint of the rows a list states, without anything a probe added, so an unchanged list is never probed twice. */
fun listFingerprint(models: List<RhModel>): String {
    val text = models.joinToString("\u001e") { listOf(it.id, it.name, it.modality, it.audio.toString(), it.vision?.toString().orEmpty(), it.tools?.toString().orEmpty(), it.wires?.joinToString(",").orEmpty(), it.llamaCpp.toString()).joinToString("\u001f") }
    val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
    return bytes.joinToString("") { "%02x".format(it) }
}

/** The same, with how much the list says. Null when the body is no model list, as when a web page answers. */
fun parseList(body: String): SavedList? {
    val o = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
    // llama.cpp sends both, and `data` says more there.
    val data = (o?.get("data") ?: o?.get("models")) as? JsonArray ?: return null
    val rows = data.mapNotNull { it as? JsonObject }.map(::ModelRow)
    val live = realtimeOf(rows)
    val models = rows.mapNotNull { r -> r.model()?.let { if (it.id in live) it.copy(realtime = true) else it } }
    if (models.isEmpty() && data.isNotEmpty()) return null
    return SavedList(models, if (models.isNotEmpty() && rows.none { it.kind != null }) ListState.Names else ListState.Full,
        roundhouse = rows.isEmpty() || rows.any { it.roundhouse }, program = HomeProgram.Lemonade.takeIf { rows.any { it.lemonade } },
        source = listFingerprint(models))
}

/**
 * The ids of rows that state a realtime session: Roundhouse's `roundhouse.caps.realtime`, a `voice` alias, an alias whose target is such
 * a row, or a path that ends in `/realtime`. Never a name: a model called `voice` or `realtime` is no fact.
 */
private fun realtimeOf(rows: List<ModelRow>): Set<String> {
    val own = rows.filter { it.realtimeStated }.mapNotNull { it.id }.toSet()
    return rows.filter { r -> r.realtimeStated || r.targetKind == "voice" || r.target.let { t -> t != null && t != r.id && t in own } }.mapNotNull { it.id }.toSet()
}

/** What a service says of the pictures that an image model starts from: whether it cannot do without, and how many it takes, null when it does not say. */
data class TakesPictures(val needs: Boolean, val most: Int? = null)

/**
 * Which image models need a picture to start from and how many they take, by id, from a [Service.pictures] body. The model list of that service only says which
 * ones take a picture. Null when the body is no such list.
 */
fun needPicture(body: String): Map<String, TakesPictures>? {
    val rows = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("data") as? JsonArray ?: return null
    return rows.mapNotNull { it as? JsonObject }.mapNotNull { o ->
        val id = o.text("id"); val takes = o.obj("supported_parameters")
        if (id == null || takes == null) null else id to takes.obj("input_references").let { TakesPictures((it?.int("min") ?: 0) > 0, it?.int("max")) }
    }.toMap()
}

/**
 * One entry of a model list. Every server describes its models in fields of its own, and this is the only place that knows them:
 * where a fact can stand, in order of trust. What no field says stays null. Only a kind that no field states is read from the name, see [NAMED].
 */
private class ModelRow(private val o: JsonObject) {
    private val rhx = o.obj("roundhouse")
    private val arch = o.obj("architecture")
    private val params = o.texts("supported_parameters")
    /** OpenRouter, Poe, Hugging Face and llama.cpp keep these in `architecture`, LocalAI in the row. */
    private val reads = arch?.texts("input_modalities") ?: o.texts("input_modalities") ?: o.obj("modalities")?.texts("input")
    private val writes = arch?.texts("output_modalities") ?: o.texts("output_modalities") ?: o.obj("modalities")?.texts("output")
    /** Mistral and LM Studio: a name and whether it holds. */
    private val flags = o.obj("capabilities")
    /** Ollama, LocalAI and Lemonade: the abilities it has. Where they say that it chats, they also say whether it reads photos. */
    private val words = o.texts("capabilities") ?: o.texts("labels")
    private val complete = words?.any { KINDS[it] == CHAT } == true
    /** models.dev and OpenCode. */
    private val modalities = o.obj("modalities")
    /** The row states audio among its input or output modalities, or Roundhouse's audio caps. */
    val audio get() = (reads.orEmpty() + writes.orEmpty()).any { it == "audio" || it.startsWith("audio/") } ||
        rhx?.obj("caps")?.bool("audio_in") == true || rhx?.obj("caps")?.bool("audio_out") == true
    private val limit = o.obj("limit")
    /** Hugging Face: the same model at several companies. */
    private val hosts = (o["providers"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    val roundhouse get() = rhx != null || o.text("owned_by").orEmpty().startsWith("roundhouse")

    val lemonade get() = o.text("owned_by") == "lemonade"

    val llamaCpp get() = o.text("owned_by") == "llamacpp"

    val id get() = IDS.firstNotNullOfOrNull { o.text(it) }
    val target get() = rhx?.obj("target")?.text("model")
    val targetKind get() = rhx?.obj("target")?.text("kind")
    val realtimeStated get() = rhx?.obj("caps")?.bool("realtime") == true || paths?.any { it.trimEnd('/').endsWith("/realtime") } == true

    /** What the row says the model is for. */
    val kind: String? by lazy {
        val said = listOfNotNull(o.text("type"), o.text("mode")) + words.orEmpty() + flags?.keys.orEmpty().filter { flags?.bool(it) == true }
        val found = kindIn(said) ?: writes?.let { kindIn(it) ?: OTHER }
            // It says whether the model chats, and that was not a yes.
            ?: OTHER.takeIf { flags?.keys.orEmpty().any { KINDS[it] == CHAT } }
        o.text("modality") ?: found?.let { if (reachable(it)) it else OTHER }
    }
    private fun kindIn(said: List<String>) = said.mapNotNull { KINDS[it] }.let { k -> CHAT.takeIf { it in k } ?: DECIDE.takeIf { it in k } ?: k.firstOrNull() }

    /** Poe and OpenRouter name the paths that serve a model. One that is only served in batches cannot do a job here. */
    private val paths = o.texts("supported_endpoints") ?: o.texts("endpoints")
    private fun reachable(kind: String): Boolean {
        val job = ModelJob.entries.firstOrNull { it.kind == kind } ?: return true
        return paths == null || paths.any { it.endsWith(job.path) || it.endsWith(Service.OpenRouter.paths[job.key] ?: job.path) } || job == ModelJob.Chat && paths.isEmpty()
    }

    private val decision get() = if (rhx != null) rhx.obj("caps")?.bool("decision") == true else kind == DECIDE

    private val tools: Boolean? get() = when {
        // What the gateway states about the model comes first.
        rhx?.obj("caps")?.bool("tools") != null -> rhx.obj("caps")?.bool("tools")
        // OpenCode, in the shape of models.dev, and models.dev itself.
        flags?.obj("tools")?.bool("supported") != null -> flags.obj("tools")?.bool("supported")
        o.bool("tool_call") != null -> o.bool("tool_call")
        // Roundhouse lists the same few parameters for every model it reaches in a cloud, so tools missing from them is no answer.
        rhx?.text("runs") == "cloud" && params?.contains("tools") != true -> null
        // A Roundhouse alias that lists only encoding_format says nothing about tools.
        params != null && params.any { it != "encoding_format" } -> "tools" in params
        !o.texts("supported_features").isNullOrEmpty() -> "tools" in o.texts("supported_features")!!
        hosts.isNotEmpty() -> hosts.map { it.bool("supports_tools") }.distinct().singleOrNull()
        flags?.bool("function_calling") != null -> flags.bool("function_calling")
        // LM Studio hands tools to the other models as well, so only the yes counts.
        flags?.bool("trained_for_tool_use") == true -> true
        words != null && ("tools" in words || "tool-calling" in words || "tool_use" in words) -> true
        // Lemonade calls its tool label informational, so one that is missing is no answer.
        complete && o["labels"] == null -> false
        else -> null
    }

    /** Roundhouse states it in its caps, OpenRouter among the parameters. */
    private val strict: Boolean? get() = rhx?.obj("caps")?.bool("structured_output") ?: true.takeIf { params?.contains("structured_outputs") == true }

    private val vision: Boolean? get() = when {
        // models.dev names a kind, OpenCode a type of file.
        reads != null -> reads.any { it == "image" || it.startsWith("image/") }
        // It names what each model reads, so one without has none.
        rhx != null -> false
        flags?.bool("vision") != null -> flags.bool("vision")
        o.text("type") == "vlm" -> true
        complete -> "vision" in words.orEmpty()
        else -> null
    }

    /** The job is named by the row: the id, the name or a label has the word "ocr", and the model takes images. No other name counts. */
    private val ocr: Boolean get() = vision == true && (listOfNotNull(IDS.firstNotNullOfOrNull { o.text(it) }, o.text("name"), o.text("display_name")) + words.orEmpty()).any { OCR.containsMatchIn(it.lowercase()) }

    private val instances = (o["loaded_instances"] as? JsonArray)?.mapNotNull { it as? JsonObject }
    private val loaded: Boolean? get() = (o.obj("status")?.text("value") ?: o.text("state"))?.let { LOADED[it] } ?: instances?.isNotEmpty() ?: o.bool("loaded")

    /** The window in use comes before the largest the model could have. A server that loads models on demand may pick a smaller one, so there the largest says nothing. */
    private val ctx: Int get() = sequenceOf(
        // A pool alias reports its largest member; what every member can take is context_min.
        rhx?.int("context_min"), instances?.firstOrNull()?.obj("config")?.int("context_length"), o.int("loaded_context_length"),
        // Lemonade repeats the largest here until the model is loaded.
        o.int("context_length").takeIf { it != o.int("max_context_window") }, o.int("context_window"), limit?.int("context"), o.int("max_model_len"), o.int("context_size"), o.obj("meta")?.int("n_ctx"),
        hosts.mapNotNull { it.int("context_length") }.minOrNull(), o.int("max_context_length").takeIf { loaded == null }, o.int("max_input_tokens"),
    ).firstOrNull { it != null && it > 0 } ?: 0

    /** LiteLLM says a model has only the Responses format, OpenCode names each format, models.dev the package that speaks to it. */
    private val wires: List<String>? get() =
        if (o.text("mode") == Wire.RESPONSES) listOf(Wire.RESPONSES)
        else (o.obj("api")?.keys?.mapNotNull { Wire.named(it) } ?: o.obj("provider")?.text("npm")?.let { n -> Wire.packaged(n)?.let { listOf(it) } })?.ifEmpty { null }

    /** OpenCode keeps prices by what is read, models.dev has them in the row of the cost. Free is a price too. */
    private val price: Price? get() {
        val cost = o.obj("cost") ?: return null
        val text = cost.obj("text")
        val input = text?.obj("input")?.num("price") ?: cost.num("input") ?: return null
        return Price(input, text?.obj("output")?.num("price") ?: cost.num("output"))
    }

    fun model(): RhModel? {
        val id = IDS.firstNotNullOfOrNull { o.text(it) } ?: return null
        val w = wires
        return RhModel(
            id = id,
            // A decision model that states no kind is not a chat model. One that is also listed as text stays one. A chat model in a format Caboose does not speak can do no job here.
            modality = (o.text("modality") ?: if (decision) DECIDE else kind ?: named(id) ?: CHAT).let { if (it == CHAT && !Wire.spoken(w)) OTHER else it },
            name = o.text("name") ?: o.text("display_name") ?: id,
            alias = o.text("owned_by") == "roundhouse-alias",
            ctx = ctx, tools = tools, vision = vision, strict = strict, loaded = loaded, decision = decision,
            pool = rhx?.obj("target")?.text("kind") == "pool",
            local = rhx?.text("runs")?.let { it == "local" } ?: false.takeIf { "remote_host" in o },
            reasoning = o["reasoning"] != null,
            seed = params?.contains("seed") == true,
            voices = o.texts("supported_voices").orEmpty(),
            llamaCpp = llamaCpp,
            audio = audio, ocr = ocr,
            wires = w, price = price,
            searches = rhx?.obj("caps")?.bool("research") == true || rhx?.obj("caps")?.bool("web_search") == true || flags?.bool("web_search") == true || (o.text("owned_by") == "roundhouse-alias" && id == "research"),
        )
    }

    private companion object {
        val CHAT = ModelJob.Chat.kind
        val DECIDE = ModelJob.Decisions.kind
        const val OTHER = "other"
        val OCR = Regex("(^|[^a-z])ocr([^a-z]|$)")
        /**
         * The last resort for a list that says nothing about kinds: words that stand only in names of models that cannot chat, checked with
         * the names at OpenRouter, whose list does say it. "image" alone is not one, because some models draw and also answer.
         */
        val NAMED = mapOf(
            Regex("(^|[^a-z])(gpt-image|dall-e)") to ModelJob.Images.kind,
            Regex("(^|[^a-z])embed(ding|dings)?([^a-z]|$)") to "embedding",
            Regex("(^|[^a-z])rerank(er)?([^a-z]|$)") to "rerank",
            Regex("(^|[^a-z])tts([^a-z]|$)") to ModelJob.Tts.kind,
            Regex("(^|[^a-z])(whisper|parakeet|transcribe|asr)([^a-z]|$)") to ModelJob.Stt.kind,
        )
        fun named(id: String) = id.lowercase().let { n -> NAMED.entries.firstOrNull { it.key.containsMatchIn(n) }?.value }
        val IDS = listOf("id", "key", "slug", "model")
        val LOADED = mapOf("loaded" to true, "unloaded" to false, "not-loaded" to false)
        /** The words servers have for a kind of model. One with several is for chat when chat is among them. */
        val KINDS = buildMap {
            fun all(kind: String, vararg said: String) = said.forEach { put(it, kind) }
            all(CHAT, "text", "chat", "completion", "completion_chat", "llm", "vlm", "responses")
            all(ModelJob.Images.kind, "image", "image_generation")
            all(ModelJob.Stt.kind, "transcription", "transcript", "audio_transcription")
            all(ModelJob.Tts.kind, "speech", "tts", "audio_speech")
            all(DECIDE, "decision", "decisions", "systemone")
            all("embedding", "embedding", "embeddings")
            all("rerank", "rerank", "reranking")
            all("safety", "moderation", "classification")
        }
    }
}

private fun JsonObject.obj(k: String) = this[k] as? JsonObject
private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.texts(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
