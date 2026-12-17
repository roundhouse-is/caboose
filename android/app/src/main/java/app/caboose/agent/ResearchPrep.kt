package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.net.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the plan card shows before anything is searched. */
data class PlanDraft(val subs: List<String>, val sources: List<String>, val expected: String)

@Serializable
data class PlanAvenue(val kind: String, val query: String, val label: String = "")

@Serializable
data class PlanLine(val question: String, val avenues: List<PlanAvenue> = emptyList())

data class DeepPlanDraft(
    val lines: List<PlanLine>,
    val perspectives: List<String>,
    val expected: String,
    val forYou: String = "",
    val fallback: Boolean = false,
)

/**
 * The steps before a research run: decide whether the question needs clarifying, then draft the plan the user
 * approves. Both are short calls on the side and nothing here searches or fetches. Model output is untrusted:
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
    private const val DEEP_DRAFT = "Plan a web research job with parallel lines and diverse perspectives. Reply with JSON only: " +
        "{\"perspectives\":[2 to 4 viewpoints to check],\"lines\":[{\"question\":\"sub-question\",\"avenues\":[{\"kind\":\"official|independent|people|press|aggregator\",\"label\":\"short source kind label\",\"query\":\"short search query\"}]}]," +
        "\"expected\":\"one sentence on what the report will contain\"}"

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
        val sources = (o?.get("sources") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.let { s -> shorten(s, 90) } }
            ?.filter { it.isNotBlank() && '\n' !in it }?.distinct()?.take(4).orEmpty()
        // The planner is asked for "sub_questions"; ResearchPlan reads "queries", so map one onto the other.
        val alt = (o?.get("sub_questions") as? JsonArray)?.let { a -> ResearchPlan.parse("{\"queries\":$a}", question) }
        val expected = (o?.get("expected") as? JsonPrimitive)?.takeIf { it.isString }?.content?.replace(Regex("\\s+"), " ")?.trim()?.let { shorten(it, 300) }?.takeIf { it.isNotBlank() }
        return PlanDraft(alt ?: subs, sources, expected ?: DEFAULT_EXPECTED)
    }

    fun parseDeepDraft(raw: String, question: String, maxLines: Int = 8, forYou: String = ""): DeepPlanDraft {
        val q = question.trim().replace(Regex("\\s+"), " ").take(300)
        val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
        val o = if (from < 0 || to < from) null else runCatching { Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject }.getOrNull()
        val perspectives = (o?.get("perspectives") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.takeIf { s -> s.isNotEmpty() } }?.distinct()?.take(4).orEmpty()
        val expected = (o?.get("expected") as? JsonPrimitive)?.takeIf { it.isString }?.content?.replace(Regex("\\s+"), " ")?.trim()?.let { shorten(it, 300) }?.takeIf { it.isNotBlank() } ?: DEFAULT_EXPECTED
        val parsedLines = (o?.get("lines") as? JsonArray)?.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val lq = ((obj["question"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "").replace(Regex("\\s+"), " ").trim().take(200)
            if (lq.length < 3) return@mapNotNull null
            val avenues = (obj["avenues"] as? JsonArray)?.mapNotNull { av ->
                val aObj = av as? JsonObject ?: return@mapNotNull null
                val kind = SourceKind.of((aObj["kind"] as? JsonPrimitive)?.contentOrNull)?.key ?: "official"
                val aq = ((aObj["query"] as? JsonPrimitive)?.contentOrNull ?: "").replace(Regex("\\s+"), " ").trim().take(200)
                val label = ((aObj["label"] as? JsonPrimitive)?.contentOrNull ?: "").trim().take(60).ifBlank { avenueLabel(kind) }
                if (aq.length < 3) null else PlanAvenue(kind, aq, label)
            }.orEmpty().ifEmpty { defaultAvenues(lq) }
            PlanLine(lq, avenues.take(4))
        }.orEmpty().distinctBy { it.question.lowercase() }.take(maxLines)
        if (parsedLines.isNotEmpty()) return DeepPlanDraft(parsedLines, perspectives, expected, forYou, fallback = false)
        val flat = (o?.get("sub_questions") as? JsonArray)?.let { a -> ResearchPlan.parse("{\"queries\":$a}", question, maxLines) }
            ?: (o?.get("queries") as? JsonArray)?.let { a -> ResearchPlan.parse("{\"queries\":$a}", question, maxLines) }
        if (!flat.isNullOrEmpty() && !(flat.size == 1 && flat[0].equals(q, ignoreCase = true))) {
            return DeepPlanDraft(flat.map { PlanLine(it, defaultAvenues(it)) }, perspectives, expected, forYou, fallback = false)
        }
        return DeepPlanDraft(listOf(PlanLine(q, defaultAvenues(q))), perspectives, expected, forYou, fallback = true)
    }

    fun defaultAvenues(subQuestion: String): List<PlanAvenue> = listOf(
        PlanAvenue(SourceKind.Official.key, subQuestion, "official pages"),
        PlanAvenue(SourceKind.Independent.key, "$subQuestion comparison test", "independent tests"),
        PlanAvenue(SourceKind.People.key, "$subQuestion experience problems", "people's experience"),
    )

    fun avenueLabel(kind: String): String = when (kind) {
        SourceKind.Official.key -> "official pages"
        SourceKind.Independent.key -> "independent tests"
        SourceKind.People.key -> "people's experience"
        SourceKind.Aggregator.key -> "comparison sites"
        else -> "press reports"
    }

    /** The question with the user's answers appended, as the engine and the plan see it. */
    fun refine(question: String, answers: String): String =
        if (answers.isBlank()) question.trim() else (question.trim() + "\nDetails from the user: " + answers.replace(Regex("\\s+"), " ").trim().take(500)).take(1_000)

    private const val VAGUE = "Is this research question too vague or underspecified to search well without asking the user for more detail?"

    /**
     * Up to three clarifying questions, or none when the question is clear. The decision API makes the cheap first check; where
     * there is none, the model decides in the same call that writes the questions. No answer goes straight to the plan.
     */
    suspend fun clarify(question: String, score: suspend () -> Scored, ask: suspend (String) -> String): List<String> {
        val vague = when (val r = score()) {
            is Scored.Of -> (r.p() ?: 1.0) >= AMBIGUOUS_AT
            Scored.Missing -> true
            Scored.Silent -> false
        }
        return if (vague) parseQuestions(ask(question)) else emptyList()
    }

    /** Without the date a model plans for the year it was trained in. */
    fun dated(question: String, on: LocalDate): String = question + "\n\nToday is " + on.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)) + "."

    suspend fun clarify(s: Settings, question: String, chatModel: String = ""): List<String> {
        val use = Jobs.research(s)
        val model = chatModel.ifBlank { use.model }
        val sv = if (chatModel.isBlank()) use.server else s.of(app.caboose.data.ModelJob.Chat)
        val state = buildJsonObject { put("question", question.take(500)) }
        return clarify(question, { Decide.of(s).score(VAGUE, state, 5_000, "interactive") }) { q ->
            Rh(sv).ask(model, CLARIFY, dated(q, LocalDate.now()), "research-prep", "interactive", 250, Tally(4_000))
        }
    }

    suspend fun draft(s: Settings, question: String, chatModel: String): PlanDraft {
        val use = Jobs.research(s)
        val model = chatModel.ifBlank { use.model }
        val sv = if (chatModel.isBlank()) use.server else s.of(app.caboose.data.ModelJob.Chat)
        val raw = runCatching { Rh(sv).ask(model, DRAFT, dated(question, LocalDate.now()), "research-prep", "interactive", 400, Tally(4_000)) }.getOrDefault("")
        return parseDraft(raw, question.lineSequence().first().trim())
    }

    suspend fun draftDeep(s: Settings, question: String, memoryNote: String = ""): DeepPlanDraft {
        val use = Jobs.research(s)
        val prompt = buildString {
            append(question.trim())
            if (memoryNote.isNotBlank()) append("\n\nUser context (for planning only, never a claim source): ").append(memoryNote.take(300))
        }
        val raw = runCatching {
            Rh(use.server).ask(use.model, DEEP_DRAFT, dated(prompt, LocalDate.now()), "research-prep", "interactive", 700, Tally(4_000))
        }.getOrDefault("")
        return parseDeepDraft(raw, question.lineSequence().first().trim(), ResearchDepth.Deep.maxLines, forYou = memoryNote.take(120))
    }
}
