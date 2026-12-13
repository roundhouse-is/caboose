package app.caboose.agent

import android.content.Context
import app.caboose.data.Settings
import app.caboose.net.Http
import app.caboose.net.RhModel
import app.caboose.net.await
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** What the sensor decided for one message: P(tools needed at all) and the tools it adds. */
data class Verdict(val needsTools: Double?, val add: List<String>)

/** What the sensor contributed to a chat's tool set so far. */
data class SensorPlan(val extra: Set<String>) {
    companion object { val None = SensorPlan(emptySet()) }
}

/**
 * An optional decision-model check for tool choice, used only when keyword scoring found nothing.
 * Off by default and never part of the prompt: it runs before the tool plan is made, on the newest user
 * message only, and what it adds is remembered per chat and only ever grows, so the tool block keeps the
 * prefix guarantee. Questions follow the System One rules: one property each, a fixed code-side
 * threshold, and an unanswered or low question counts as "no".
 */
object Sensor {
    const val ADD_AT = 0.75
    /** Below this the message is read as plain chat and no tool question is asked. */
    const val NEEDS_AT = 0.3
    const val MAX_CANDIDATES = 12
    private const val MIN_CHARS = 12
    private val preferred = listOf("decision", "decision-small")

    /** The decision model to ask, or null when the gateway has none. Same pick every time. */
    fun model(models: List<RhModel>): String? {
        val d = models.filter { it.decision }
        return preferred.firstOrNull { p -> d.any { it.id == p } } ?: d.minByOrNull { it.id }?.id
    }

    /** Rules found nothing in the message beyond the core set, so keywords cannot say. */
    fun ambiguous(all: List<ToolDef>, userText: String): Boolean =
        userText.trim().length >= MIN_CHARS && ruleHits(all, userText).isEmpty()

    /** Tools worth a question: not already planned, in the registry's fixed order, capped. */
    fun candidates(all: List<ToolDef>, planned: List<ToolDef>): List<ToolDef> =
        all.filter { t -> planned.none { it.name == t.name } }.take(MAX_CANDIDATES)

    fun questions(candidates: List<ToolDef>): JsonObject = buildJsonObject {
        put("needs_tools", buildJsonObject {
            put("type", "noul")
            put("instructions", "Does answering this message require an action or fresh information that only a tool can provide? A greeting, an opinion, a rewrite or general knowledge needs no tool.")
        })
        candidates.forEach { t ->
            put("tool:" + t.name, buildJsonObject {
                put("type", "noul")
                put("instructions", "Is the tool \"${t.name}\" needed to answer this message? The tool: ${t.description.take(160)}")
            })
        }
    }

    /** Reads System One answers. A missing, malformed or low answer is "no": the sensor only ever adds. */
    fun verdict(answers: JsonObject, candidates: List<ToolDef>, room: Int = candidates.size): Verdict {
        fun p(k: String) = ((answers[k] as? JsonObject)?.get("noul") as? JsonPrimitive)?.doubleOrNull
        val needs = p("needs_tools")
        if (needs != null && needs < NEEDS_AT) return Verdict(needs, emptyList())
        return Verdict(needs, candidates.filter { (p("tool:" + it.name) ?: 0.0) >= ADD_AT }.map { it.name }.take(room))
    }

    /** One batched call. Null on any failure or timeout: the sensor never blocks or fails a turn. */
    suspend fun ask(s: Settings, model: String, userText: String, candidates: List<ToolDef>): Verdict? = runCatching {
        val body = buildJsonObject {
            put("model", model)
            put("state", buildJsonObject { put("message", userText.take(1_500)) })
            put("questions", questions(candidates))
        }
        val rq = Request.Builder().url(s.url.trimEnd('/') + "/v1/systemone")
            .header("Authorization", "Bearer ${s.key}").header("x-roundhouse-intent", "interactive")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        Http.client.newBuilder().callTimeout(4, TimeUnit.SECONDS).build().newCall(rq).await().use { r ->
            if (!r.isSuccessful) return@runCatching null
            val root = Json.parseToJsonElement(r.body!!.string()).jsonObject
            verdict(root["answers"]!!.jsonObject, candidates)
        }
    }.getOrNull()

    /** Per chat: which messages were already asked about, and what the sensor added. */
    interface Memo {
        fun extras(conv: String): Set<String>
        fun seen(conv: String, hash: String): Boolean
        fun save(conv: String, hash: String, extras: Set<String>)
    }

    class PrefsMemo(ctx: Context) : Memo {
        private val sp = ctx.getSharedPreferences("sensor", Context.MODE_PRIVATE)
        override fun extras(conv: String) = sp.getString("x:$conv", "").orEmpty().split(',').filter { it.isNotBlank() }.toSet()
        override fun seen(conv: String, hash: String) = hash in sp.getString("s:$conv", "").orEmpty().split(',')
        override fun save(conv: String, hash: String, extras: Set<String>) {
            val seen = (sp.getString("s:$conv", "").orEmpty().split(',').filter { it.isNotBlank() } + hash).takeLast(50)
            sp.edit().putString("x:$conv", extras.joinToString(",")).putString("s:$conv", seen.joinToString(",")).apply()
        }
    }

    /** A hash of the text, so the memo never stores message content. */
    fun hash(text: String) = Integer.toHexString(text.hashCode())

    /**
     * The sensor's standing contribution to this chat's tool set. Asks at most once per user message and
     * only when keywords found nothing; replays and retries of a message reuse what was remembered.
     */
    suspend fun plan(
        memo: Memo, s: Settings, models: List<RhModel>, conv: String,
        all: List<ToolDef>, userTexts: List<String>, b: Budget,
        askFn: suspend (String, String, List<ToolDef>) -> Verdict? = { m, t, c -> ask(s, m, t, c) },
    ): SensorPlan {
        val known = memo.extras(conv)
        val model = model(models) ?: return SensorPlan(known)
        val text = userTexts.lastOrNull().orEmpty()
        val h = hash(text)
        if (memo.seen(conv, h) || !ambiguous(all, text)) return SensorPlan(known)
        // Only free slots are used: a tool added later must never push out one already carried.
        val planned = planTools(all, userTexts, b, known)
        val room = b.maxTools - planned.size
        val cands = candidates(all, planned)
        if (room <= 0 || cands.isEmpty()) return SensorPlan(known)
        val v = askFn(model, text, cands)?.let { it.copy(add = it.add.take(room)) } ?: return SensorPlan(known)
        val next = known + v.add
        memo.save(conv, h, next)
        return SensorPlan(next)
    }
}
