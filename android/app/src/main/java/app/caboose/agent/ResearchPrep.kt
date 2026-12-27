package app.caboose.agent

import app.caboose.data.Settings
import app.caboose.net.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Pages the person gave as addresses, kept in memory for the next run. */
object ResearchGiven {
    private const val KEEP_MS = 30 * 60_000L
    private class Held(val page: Web.Page, val at: Long)
    private val held = ConcurrentHashMap<String, Held>()
    private val failed = ConcurrentHashMap<String, Long>()
    private fun now() = System.currentTimeMillis()

    fun recall(url: String): Web.Page? {
        val key = Citations.key(url)
        val h = held[key] ?: return null
        if (now() - h.at >= KEEP_MS) { held.remove(key, h); return null }
        return h.page
    }

    fun failed(url: String): Boolean {
        val key = Citations.key(url)
        val at = failed[key] ?: return false
        if (now() - at >= KEEP_MS) { failed.remove(key, at); return false }
        return true
    }

    fun markFailed(url: String) {
        val now = now()
        failed[Citations.key(url)] = now
        if (failed.size > 24) failed.entries.removeIf { now - it.value >= KEEP_MS }
    }

    fun keep(url: String, page: Web.Page) {
        val now = now()
        listOf(url, page.url).filter { it.isNotBlank() }.map { Citations.key(it) }.distinct().forEach { held[it] = Held(page, now) }
        failed.remove(Citations.key(url))
        if (held.size > 12) held.entries.removeIf { now - it.value.at >= KEEP_MS }
    }

    fun clear() { held.clear(); failed.clear() }

    /** A new preparation or a rerun by the person tries failed pages again. */
    fun forgetFailures() { failed.clear() }
}

data class GivenPage(val url: String, val page: Web.Page)
data class GivenPages(val entries: List<GivenPage>, val failed: List<String>) {
    val pages: List<Web.Page> get() = entries.map { it.page }
}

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
        "\"expected\":\"one sentence on what the report will contain\"}. " +
        "Resolve \"this\", \"they\" and \"here\" from any page the user gave. Every search query names the subject (name, town, trade, or product and maker) and stands on its own."
    const val GIVEN_WAIT_MS = 20_000L

    /** Up to three addresses the person gave in the question or their answers, before any cut. */
    fun addresses(question: String, answers: String = ""): List<String> =
        PageReading.addresses(if (answers.isBlank()) question else "$question\n$answers")

    /** The text with every web address removed, also one joined to quotes, markdown or a colon. */
    fun withoutAddresses(text: String): String = PageReading.withoutAddresses(text)

    fun cutWithoutSplit(text: String, limit: Int): String = PageReading.cutWithoutSplit(text, limit)

    /** The public host of a given address, empty when it is private or carries a long token. */
    fun publicHost(url: String): String {
        if (!PageReading.isPublic(url) || PageReading.hasLongToken(url)) return ""
        val u = url.toHttpUrlOrNull() ?: return ""
        return u.host.lowercase().removePrefix("www.")
    }

    fun failedPublicHosts(failed: List<String>): List<String> =
        failed.map { publicHost(it) }.filter { it.isNotBlank() }.distinct()

    /** The fallback query when it cannot be planned: the whole question without the address, plus the page title. */
    fun fallbackQuery(question: String, pageTitle: String = ""): String {
        val asked = withoutAddresses(question).replace(Regex("\\s+"), " ").trim()
        val page = pageTitle.trim().replace(Regex("\\s+"), " ")
        val combined = when {
            asked.isEmpty() -> page
            page.isEmpty() -> asked
            asked.equals(page, true) -> asked
            else -> "$asked $page"
        }
        return combined.trim().take(300)
    }

    /** The subject-bearing fallback query for Wikipedia: page title, else public host, else the question. */
    fun subjectQuery(question: String, pageTitle: String = "", publicHosts: List<String> = emptyList()): String =
        fallbackQuery(question, pageTitle.trim().ifBlank { publicHosts.firstOrNull().orEmpty() })

    /** Every address this page was reached through, from the address given to the last redirect. */
    fun pageAddresses(page: Web.Page): List<String> =
        (listOf(page.url) + page.via).filter { it.isNotBlank() }.distinct()

    /** A page whose given address or any redirect address is not public, or carries a long token. */
    fun isPrivatePage(page: Web.Page): Boolean =
        pageAddresses(page).any { !PageReading.isPublic(it) || PageReading.hasLongToken(it) }

    /** The given pages whose words may go to the planner and the other-side step. */
    fun shareablePages(pages: List<Web.Page>): List<Web.Page> = pages.filter { !isPrivatePage(it) && it.text.isNotBlank() }

    private fun pageBlocks(pages: List<Web.Page>): String =
        shareablePages(pages).joinToString("\n\n") { WebText.wrap("web_fetch", "Page: ${it.title}\n\n${it.text.take(3000)}") }

    /** Reads the addresses the person gave before the vague check and the plan, at most 20 s for all together. */
    suspend fun readGiven(
        question: String,
        answers: String = "",
        read: suspend (String) -> Web.Page = { PageReading.read(it).facts() },
        given: List<String>? = null,
    ): GivenPages {
        val addresses = (given ?: addresses(question, answers)).distinctBy { Citations.key(it) }.take(3)
        if (addresses.isEmpty()) return GivenPages(emptyList(), emptyList())
        val deadline = System.currentTimeMillis() + GIVEN_WAIT_MS
        val results = coroutineScope {
            addresses.map { a ->
                async {
                    val cached = ResearchGiven.recall(a)
                    if (cached != null) return@async Triple(a, cached, false)
                    if (ResearchGiven.failed(a)) return@async Triple(a, null, false)
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0) { ResearchGiven.markFailed(a); return@async Triple(a, null, false) }
                    val fetched = try {
                        withTimeoutOrNull(left) { read(a) }
                    } catch (e: CancellationException) { throw e
                    } catch (_: Exception) { null }
                    if (fetched != null && Web.hasWords(fetched.text)) {
                        val page = fetched.copy(via = (listOf(a) + fetched.via + listOf(fetched.url)).filter { it.isNotBlank() }.distinct())
                        ResearchGiven.keep(a, page)
                        Triple(a, page, false)
                    } else {
                        ResearchGiven.markFailed(a)
                        Triple(a, null, false)
                    }
                }
            }.awaitAll()
        }
        val pages = mutableListOf<GivenPage>()
        val failed = mutableListOf<String>()
        for ((a, page, _) in results) {
            if (page != null) pages += GivenPage(a, page) else failed += a
        }
        return GivenPages(pages, failed)
    }

    /** The planner's user text: the question without the address, the date, then each given page at the tail, wrapped. */
    fun planPrompt(question: String, pages: List<Web.Page> = emptyList(), memoryNote: String = "", today: LocalDate, failedHosts: List<String> = emptyList()): String {
        val shown = shareablePages(pages)
        val base = withoutAddresses(question).trim().ifBlank { shown.firstOrNull()?.title.orEmpty().trim() }
        val hosts = failedHosts.filter { it.isNotBlank() }.distinct()
        val head = buildString {
            append(base)
            if (hosts.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append("The address given could not be opened: ").append(hosts.joinToString(" and ")).append('.')
            }
            if (memoryNote.isNotBlank()) append("\n\nUser context (for planning only, never a claim source): ").append(memoryNote.take(300))
        }
        val blocks = pageBlocks(shown)
        return dated(head, today) + if (blocks.isBlank()) "" else "\n\n$blocks"
    }

    /** The first given page title the planner may see, for the fallback query. */
    fun publicPageTitle(pages: List<Web.Page>): String = shareablePages(pages).firstOrNull()?.title.orEmpty()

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

    fun parseDeepDraft(raw: String, question: String, maxLines: Int = 8, forYou: String = "", pageTitle: String = ""): DeepPlanDraft {
        val q = question.trim().replace(Regex("\\s+"), " ").take(300)
        val safeQuestion = withoutAddresses(question)
        val fallback = fallbackQuery(question, pageTitle)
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
        val flatArray = (o?.get("sub_questions") as? JsonArray)?.takeIf { it.isNotEmpty() }
            ?: (o?.get("queries") as? JsonArray)?.takeIf { it.isNotEmpty() }
        val flat = flatArray?.let { a -> ResearchPlan.parse("{\"queries\":$a}", safeQuestion, maxLines) }.orEmpty()
        if (flat.isNotEmpty() && !(flat.size == 1 && (flat[0].equals(q, ignoreCase = true) || flat[0].equals(safeQuestion, ignoreCase = true)))) {
            return DeepPlanDraft(flat.map { PlanLine(it, defaultAvenues(it)) }, perspectives, expected, forYou, fallback = false)
        }
        return DeepPlanDraft(listOf(PlanLine(fallback, defaultAvenues(fallback))), perspectives, expected, forYou, fallback = true)
    }

    fun defaultAvenues(subQuestion: String): List<PlanAvenue> {
        if (subQuestion.isBlank()) return emptyList()
        return listOf(
            PlanAvenue(SourceKind.Official.key, subQuestion, "official pages"),
            PlanAvenue(SourceKind.Independent.key, "$subQuestion comparison test", "independent tests"),
            PlanAvenue(SourceKind.People.key, "$subQuestion experience problems", "people's experience"),
        )
    }

    fun avenueLabel(kind: String): String = when (kind) {
        SourceKind.Official.key -> "official pages"
        SourceKind.Independent.key -> "independent tests"
        SourceKind.People.key -> "people's experience"
        SourceKind.Aggregator.key -> "comparison sites"
        else -> "press reports"
    }

    /** The question with the user's answers appended, as the engine and the plan see it. Addresses survive the cuts whole. */
    fun refine(question: String, answers: String): String {
        val q = question.trim()
        val a = answers.replace(Regex("\\s+"), " ").trim()
        if (a.isBlank()) return q
        val addrs = addresses(question, answers)
        val base = (q + "\nDetails from the user: " + cutWithoutSplit(a, 500)).trim()
        var missing = addrs.filter { it !in base }
        if (base.length <= 1_000 && missing.isEmpty()) return base
        var head = base
        repeat(addrs.size + 3) {
            val tail = if (missing.isEmpty()) "" else "\n" + missing.joinToString(" ")
            val room = (1_000 - tail.length).coerceAtLeast(0)
            head = cutWithoutSplit(base, room).trimEnd()
            val still = addrs.filter { it !in head }
            if (still.isEmpty()) return head
            if (still.size == missing.size && still.all { it in missing }) return head + "\n" + still.joinToString(" ")
            missing = still
        }
        val tail = if (missing.isEmpty()) "" else "\n" + missing.joinToString(" ")
        val room = (1_000 - tail.length).coerceAtLeast(0)
        return cutWithoutSplit(base, room).trimEnd() + tail
    }

    private const val VAGUE = "Is this research question too vague or underspecified to search well without asking the user for more detail?"

    /**
     * Up to three clarifying questions, or none when the question is clear. The decision API makes the cheap first check; where
     * there is none, the model decides in the same call that writes the questions. No answer goes straight to the plan.
     */
    suspend fun clarify(question: String, score: suspend () -> Scored, ask: suspend (String) -> String): List<String> {
        val vague = when (val r = score()) {
            is Scored.Of -> (r.p() ?: 1.0) >= AMBIGUOUS_AT
            Scored.Missing, Scored.Unread -> true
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

    suspend fun draftDeep(s: Settings, question: String, memoryNote: String = "", pages: List<Web.Page> = emptyList(), failed: List<String> = emptyList()): DeepPlanDraft {
        val canPlan = withoutAddresses(question).isNotBlank() || shareablePages(pages).isNotEmpty()
        if (!canPlan) return DeepPlanDraft(emptyList(), emptyList(), DEFAULT_EXPECTED, forYou = memoryNote.take(120), fallback = true)
        val use = Jobs.research(s)
        val prompt = planPrompt(question, pages, memoryNote, LocalDate.now(), failedHosts = failedPublicHosts(failed))
        val raw = runCatching {
            Rh(use.server).ask(use.model, DEEP_DRAFT, prompt, "research-prep", "interactive", 700, Tally(4_000))
        }.getOrDefault("")
        return parseDeepDraft(raw, question, ResearchDepth.Deep.maxLines, forYou = memoryNote.take(120), pageTitle = publicPageTitle(pages))
    }
}
