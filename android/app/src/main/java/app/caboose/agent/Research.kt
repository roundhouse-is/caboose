package app.caboose.agent

import android.content.Context
import androidx.room.withTransaction
import app.caboose.data.*
import app.caboose.documents.Reports
import app.caboose.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** The planner's queries. The model's JSON is untrusted: anything that does not check out falls back to the user's question. */
object ResearchPlan {
    const val MIN = 3
    const val MAX = 6

    fun parse(raw: String, question: String, max: Int = MAX): List<String> {
        val q = question.trim().take(300)
        val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
        val json = if (from < 0 || to < from) "" else raw.substring(from, to + 1)
        val list = runCatching { Json.parseToJsonElement(json).jsonObject["queries"] as? JsonArray }.getOrNull()
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim() }
            ?.filter { it.length in 3..200 && '\n' !in it }
            ?.distinctBy { it.lowercase() }
            ?.take(max).orEmpty()
        if (list.isEmpty()) return listOf(q)
        // Too few queries is padded with the question itself, which is always a sound search.
        return if (list.size >= MIN || list.any { it.equals(q, true) }) list else (list + q).take(max)
    }
}

/** Numbering and the final shape of a report. Pure, so the structure is the same every time. */
object Citations {
    data class Src(val n: Int, val url: String, val title: String, val note: String)

    fun key(url: String): String {
        val u = url.toHttpUrlOrNull() ?: return url.trim().lowercase()
        val q = u.queryParameterNames.filter { !it.startsWith("utm_") }.sorted()
            .joinToString("&") { n -> u.queryParameterValues(n).joinToString("&") { "$n=$it" } }
        return u.host + u.encodedPath.trimEnd('/') + if (q.isEmpty()) "" else "?$q"
    }

    /** One number per distinct page, in the order given, starting at 1. */
    fun number(found: List<Triple<String, String, String>>): List<Src> {
        val seen = HashSet<String>()
        val out = mutableListOf<Src>()
        for ((url, title, note) in found) if (seen.add(key(url))) out += Src(out.size + 1, url, title.ifBlank { url }, note)
        return out
    }

    /** A marker the writer made up, like [9] with 4 sources, is removed rather than shown. */
    fun clean(text: String, count: Int): String =
        Regex("\\s?\\[(\\d{1,3})]").replace(text) { m -> if (m.groupValues[1].toInt() in 1..count) m.value else "" }

    /** The title as a link, with the site behind it. Brackets would end the link early. */
    private fun link(s: Src): String {
        val host = runCatching { java.net.URI(s.url).host }.getOrNull()?.removePrefix("www.").orEmpty()
        val title = s.title.replace('[', '(').replace(']', ')').replace(Regex("[\\s*`]+"), " ").trim()
        if (title == s.url || title.isBlank()) return s.url
        return "[" + shorten(title, 100) + "](" + s.url.replace("(", "%28").replace(")", "%29") + ")" + if (host.isBlank()) "" else ", $host"
    }

    fun assemble(question: String, body: String, sources: List<Src>, notes: List<String>): String = buildString {
        append("# ").append(question.trim().replace(Regex("\\s+"), " ").take(120)).append("\n\n")
        append(clean(body, sources.size).trim()).append("\n\n")
        append("## Sources\n")
        if (sources.isEmpty()) append("None.\n") else sources.forEach { append(it.n).append(". ").append(link(it)).append('\n') }
        if (notes.isNotEmpty()) { append("\n## Notes\n"); notes.forEach { append("- ").append(it).append('\n') } }
    }.trimEnd()
}

class Report(val text: String, val sources: List<Citations.Src>, val partial: Boolean, val refused: String = "")

object Research {
    const val PLANNED = "Nothing was searched yet. The chat now shows a plan to the user, who can change it and has to start it. The report comes later, in the chat. Tell the user in one short sentence, and do not answer the question."
    private const val STORED = "The report is kept as the document \"%s\", which the user sees as a card under your answer. Give the main result in two or three sentences and do not write the report again.\n\n"
    /** What more research or a split gets while a plan waits for the person: the same words again. One plan is enough, and parts would do its work. */
    fun waits(steps: List<ToolStep>, tool: String): String? = PLANNED.takeIf { tool in setOf("research", "delegate") && steps.any { it.name == "research" && it.result.isNotEmpty() && PLANNED.startsWith(it.result) } }
    /** Whether the chat shows a plan before research starts: a saved chat with a person in front of it. */
    fun plans(action: Action, passing: Boolean) = action == Action.Main && !passing

    private const val PLAN = "Write 3 to 6 short web search queries that together answer the user's question from different angles. " +
        "Reply with JSON only, no prose: {\"queries\":[\"...\"]}"
    private const val NOTE = "Read the page text and write notes that help answer the question: key facts, numbers, dates and claims, as short bullet points. " +
        "Use only the text. If it has nothing relevant, reply exactly: none"
    fun write(language: String) = "Write a short, plain report that answers the question using only the numbered notes. " +
        "Put the source number in square brackets after each claim, like [2]. Do not invent sources, numbers or facts. " +
        "Say what is uncertain or missing. No preamble and no list of sources. " + PersonLanguage.chat(language)

    private fun host(u: String) = u.toHttpUrlOrNull()?.host ?: "a source"

    /** The engine, with search and fetch injectable. Cancellable, bounded in time and tokens, and a failed source never fails the run. */
    suspend fun execute(
        s: Settings, question: String, chatModel: String, b: ResearchBudget = ResearchBudget(),
        progress: suspend (String) -> Unit = {},
        /** The approved plan's queries. When given, the planning call is skipped. */
        planned: List<String>? = null,
        search: suspend (String) -> List<Builtins.Hit> = WebSearch::hits,
        fetch: suspend (String) -> Web.Page = Web::page,
        /** What the search has to tell, asked at the end. */
        told: () -> List<String> = { emptyList() },
    ): Report = coroutineScope {
        val t0 = System.currentTimeMillis()
        val rh = Rh(s)
        val tally = Tally(b.tokens)
        val main = chatModel.ifBlank { s.chatModel }
        val pick = Router.pick(Action.Background, s, main)
        val small = pick.model
        val id = java.lang.Long.toString(System.nanoTime(), 36)
        val session = "research-$id"
        val q = question.trim().take(500)
        val today = LocalDate.now()
        val asked = ResearchPrep.dated("Question: $q", today)
        val problems = ConcurrentHashMap<Int, String>()
        val empty = java.util.concurrent.ConcurrentLinkedQueue<String>()
        var timedOut = false
        val refused = java.util.concurrent.atomic.AtomicReference<String?>()

        progress("Planning the search")
        val queries = if (!planned.isNullOrEmpty()) planned.map { it.trim().take(200) }.filter { it.length >= 3 }.distinct().take(b.maxQueries).ifEmpty { listOf(q) } else try {
            ResearchPlan.parse(rh.ask(small, PLAN, ResearchPrep.dated(q, today), session, pick.intent, 300, tally), q)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { listOf(q) }

        val gathered = ConcurrentHashMap<Int, Triple<String, String, String>>()
        val gate = Semaphore(b.concurrency)
        val finished = withTimeoutOrNull(b.timeMs - b.writeReserveMs) {
            progress("Searching the web, ${queries.size} questions")
            val planned = queries.mapIndexed { i, query ->
                async { gate.withPermit { try { search(query) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (e is SearchRefused) refused.set(e.message); problems[i] = "Search failed for \"${query.take(60)}\"."; emptyList() } } }
            }.awaitAll()
            val wikipedia = planned.any { l -> l.any { it.wikipediaOnly } }
            // Wikipedia looks for pages, not for angles on a question, so the question itself finds its best pages.
            val own = if (wikipedia && q !in queries) try { search(q) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } else emptyList()
            val hits = listOf(own) + planned
            if (wikipedia) problems[-1] = if (hits.any { l -> l.any { !it.wikipediaOnly } }) WebSearch.SOME_WIKIPEDIA else WebSearch.WIKIPEDIA_ONLY
            val picked = hits.flatMap { it.take(b.perQuery) }.filter { it.url.isNotBlank() }.distinctBy { Citations.key(it.url) }.take(b.maxSources)
            val read = java.util.concurrent.atomic.AtomicInteger(0)
            picked.mapIndexed { i, hit ->
                async {
                    gate.withPermit {
                        try {
                            val page = fetch(hit.url)
                            if (tally.exceeded) { problems[100 + i] = "Skipped ${host(hit.url)}: enough was read."; return@withPermit }
                            val body = "$asked\n\n" + WebText.wrap("web_fetch", "Page: ${page.title}\n\n${page.text.take(b.pageChars)}")
                            val note = rh.ask(small, NOTE, body, session, pick.intent, b.noteWords * 3, tally).trim()
                            if (note.isNotEmpty() && !note.equals("none", true)) gathered[i] = Triple(page.url, page.title.ifBlank { hit.title }, note)
                            else empty += host(hit.url)
                        } catch (e: CancellationException) { throw e } catch (e: Exception) {
                            problems[100 + i] = "Could not read ${host(hit.url)}: ${e.told("it did not answer").take(80)}"
                        }
                        progress("${read.incrementAndGet()} of ${picked.size} sources read")
                    }
                }
            }.awaitAll()
            true
        }
        if (finished == null) timedOut = true

        val sources = Citations.number(gathered.entries.sortedBy { it.key }.map { it.value })
        val notes = problems.entries.sortedBy { it.key }.map { it.value }.distinct().toMutableList()
        notes.addAll(0, told())
        empty.groupingBy { it }.eachCount().forEach { (h, n) -> notes += if (n == 1) "A page from $h had nothing relevant." else "$n pages from $h had nothing relevant." }
        if (timedOut) notes += "Stopped when the time was up. The sources read by then are used."
        if (tally.exceeded) notes += "Stopped because enough was read."
        if (queries.size == 1 && queries[0] == q) notes += "Searched with your question as written."

        val body = if (sources.isEmpty()) "No usable sources were found, so there is nothing to report." else {
            progress("Writing the report")
            val left = b.timeMs - (System.currentTimeMillis() - t0)
            val input = "$asked\n\nNotes:\n" + WebText.wrap("web_fetch", sources.joinToString("\n\n") { "[${it.n}] ${it.title.take(100)} (${host(it.url)})\n${it.note}" })
            val maxOut = Budget.forCtx(Catalog.find(main)?.ctx ?: 0).maxOut ?: 2_048
            var why = "ran out of time"
            val written = try { withTimeoutOrNull(maxOf(left, 30_000L)) { rh.ask(main, write(PersonLanguage.name(s)), input, session, "interactive", maxOut, tally).also { why = "gave no text" } } }
                catch (e: CancellationException) { throw e } catch (e: Exception) { why = "did not work"; null }
            written?.takeIf { it.isNotBlank() }
                ?: run { notes += "The writing step $why, so these are the notes it would have used."; sources.joinToString("\n\n") { "[${it.n}] ${it.note}" } }
        }
        Report(Citations.assemble(q, body, sources, notes), sources, partial = notes.isNotEmpty() || sources.isEmpty(), refused = refused.get().orEmpty())
    }

    /** Entry point for the UI: runs, stores the report as a document of [convId] with its first paragraph in the chat, and returns it. Without a source there is no report, and nothing is stored. */
    suspend fun run(ctx: Context, convId: String, question: String, model: String = "", queries: List<String>? = null, progress: suspend (String) -> Unit = {}): Report {
        val s = Prefs.get(ctx).value
        val by = Searching.of(s)
        val r = execute(s, question, model, ResearchBudget(), progress, queries, search = by::hits, told = by::notes)
        if (r.sources.isNotEmpty()) AppDb.get(ctx).let { db -> db.withTransaction {
            val now = System.currentTimeMillis()
            db.dao().insert(Message(conversationId = convId, role = "assistant", content = Reports.lead(r.text), createdAt = now, model = model.ifBlank { s.chatModel }))
            db.dao().insert(Reports.store(db.documents(), convId, r.text, now).row(convId, now))
        } }
        return r
    }

    /** The `research` tool: the report goes back to the model, which answers from it, and is stored as a document of the chat. */
    suspend fun tool(question: String, env: ToolEnv): String {
        if (question.isBlank()) throw RhException("Give a question to research.")
        // The plan is the approval, so it is left out where none is needed.
        if (env.plans && !env.prefs.value.autoMode && ToolLevels.of(env.prefs.value, env.tools.first { it.name == Wish.Report.tool }) == "ask") { env.show(AgentEvent.Plan(question)); return PLANNED }
        val by = Searching.of(env.prefs.value)
        val r = execute(env.prefs.value, question, env.model, ResearchBudget(), env.progress, search = by::hits, told = by::notes)
        if (env.chat.isEmpty() || r.sources.isEmpty()) return r.text
        val card = Reports.store(env.db.documents(), env.chat.removeSuffix(".think"), r.text, System.currentTimeMillis())
        env.show(AgentEvent.Doc(card))
        return STORED.format(card.name) + r.text
    }
}
