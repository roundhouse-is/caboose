package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.net.*
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** What the plan card shows before anything is searched. */
data class PlanDraft(val subs: List<String>, val sources: List<String>, val expected: String)

/**
 * The steps before a research run: decide whether the question needs clarifying, then draft the plan the user
 * approves. Both are short calls on a small model and nothing here searches or fetches. Model output is untrusted:
 * every parser falls back to something safe.
 */
object ResearchPrep {
    const val MAX_QUESTIONS = 3
    /** A decision model scoring the question at or above this is asked to name what is missing. */
    const val AMBIGUOUS_AT = 0.6
    const val DEFAULT_EXPECTED = "A short report with numbered sources."

    private const val CLARIFY = "Decide whether this research question is too vague to research well. If it is clear enough, reply {\"questions\":[]}. " +
        "Otherwise ask at most 3 tight questions that would change what is searched, each under 120 characters. Reply with JSON only: {\"questions\":[\"...\"]}"
    private const val DRAFT = "Plan a web research job. Reply with JSON only: {\"sub_questions\":[3 to 6 short search queries from different angles]," +
        "\"sources\":[up to 4 kinds of source to try, like official docs or news],\"expected\":\"one sentence on what the report will contain\"}"

    fun parseQuestions(raw: String): List<String> {
        val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
        if (from < 0 || to < from) return emptyList()
        val arr = runCatching { Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject["questions"] as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.replace(Regex("\\s+"), " ")?.trim() }
            .filter { it.length in 5..160 }.distinctBy { it.lowercase() }.take(MAX_QUESTIONS)
    }

    fun parseDraft(raw: String, question: String): PlanDraft {
        val subs = ResearchPlan.parse(raw, question)
        val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
        val o = if (from < 0 || to < from) null else runCatching { Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject }.getOrNull()
        val sources = (o?.get("sources") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.take(60) }
            ?.filter { it.isNotBlank() && '\n' !in it }?.distinct()?.take(4).orEmpty()
        // The planner is asked for "sub_questions"; ResearchPlan reads "queries", so map one onto the other.
        val alt = (o?.get("sub_questions") as? JsonArray)?.let { a -> ResearchPlan.parse("{\"queries\":$a}", question) }
        val expected = (o?.get("expected") as? JsonPrimitive)?.takeIf { it.isString }?.content?.replace(Regex("\\s+"), " ")?.trim()?.take(200)?.takeIf { it.isNotBlank() }
        return PlanDraft(alt ?: subs, sources, expected ?: DEFAULT_EXPECTED)
    }

    /** The question with the user's answers appended, as the engine and the plan see it. */
    fun refine(question: String, answers: String): String =
        if (answers.isBlank()) question.trim() else (question.trim() + "\nDetails from the user: " + answers.replace(Regex("\\s+"), " ").trim().take(500)).take(1_000)

    /** Does a decision model score the question as ambiguous? Null when it could not say. */
    suspend fun score(s: Settings, model: String, question: String): Double? = runCatching {
        val body = buildJsonObject {
            put("model", model)
            put("state", buildJsonObject { put("question", question.take(500)) })
            put("questions", buildJsonObject { put("ambiguous", buildJsonObject {
                put("type", "noul"); put("instructions", "Is this research question too vague or underspecified to search well without asking the user for more detail?")
            }) })
        }
        val rq = Request.Builder().url(s.url.trimEnd('/') + "/v1/systemone").header("Authorization", "Bearer ${s.key}").header("x-roundhouse-intent", "interactive")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        Http.client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build().newCall(rq).await().use { r ->
            if (!r.isSuccessful) return@runCatching null
            ((Json.parseToJsonElement(r.body!!.string()).jsonObject["answers"]?.jsonObject?.get("ambiguous") as? JsonObject)?.get("noul") as? JsonPrimitive)?.doubleOrNull
        }
    }.getOrNull()

    /**
     * Up to three clarifying questions, or none when the question is clear. A decision model, when the gateway has
     * one, makes the cheap first check; otherwise the small model decides in the same call that writes the questions.
     */
    suspend fun clarify(
        question: String, decision: String?,
        score: suspend () -> Double? = { null },
        ask: suspend (String) -> String,
    ): List<String> {
        if (decision != null) { val p = score(); if (p != null && p < AMBIGUOUS_AT) return emptyList() }
        return parseQuestions(ask(question))
    }

    suspend fun clarify(s: Settings, question: String, models: List<RhModel>, chatModel: String): List<String> {
        val pick = Router.pick(Action.Background, s, chatModel.ifBlank { s.chatModel })
        val dm = Sensor.model(models)
        return clarify(question, dm, { score(s, dm!!, question) }) { q -> Rh(s).ask(pick.model, CLARIFY, q, "research-prep", pick.intent, 250, Tally(4_000)) }
    }

    suspend fun draft(s: Settings, question: String, chatModel: String): PlanDraft {
        val pick = Router.pick(Action.Background, s, chatModel.ifBlank { s.chatModel })
        val raw = runCatching { Rh(s).ask(pick.model, DRAFT, question, "research-prep", pick.intent, 400, Tally(4_000)) }.getOrDefault("")
        return parseDraft(raw, question.lineSequence().first().trim())
    }
}
