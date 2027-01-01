package app.caboose.agent

import android.content.Context
import androidx.room.withTransaction
import app.caboose.data.*
import app.caboose.documents.Reports
import app.caboose.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Legacy query parser kept for `research.json` contract compatibility. */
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
        if (list.isEmpty()) return if (q.isBlank()) emptyList() else listOf(q)
        return if (list.size >= MIN || list.any { it.equals(q, true) }) list else if (q.isBlank()) list else (list + q).take(max)
    }
}

/** Numbering and helper formatting kept for `research.json` contract compatibility. */
object Citations {
    data class Src(val n: Int, val url: String, val title: String, val note: String)

    fun key(url: String): String = FoundLinks.key(url)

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

data class DeepProgress(
    val stage: String,
    val lines: List<ResearchLineState> = emptyList(),
    val checkedClaims: Int = 0,
    val disagreements: Int = 0,
)

class Report(
    val text: String,
    val sources: List<Citations.Src>,
    val partial: Boolean,
    val refused: String = "",
    val light: LightResult = LightResult(false, emptyList()),
    val checkedClaims: Int = 0,
    val unfoundedClaims: Int = 0,
    val disagreements: Int = 0,
    val deepModel: Boolean = false,
    val lines: List<ResearchLineState> = emptyList(),
    val docId: Long = 0,
    val failReason: String = "",
    /** The addresses of all pages that were opened, also of those that gave nothing. */
    val opened: List<String> = emptyList(),
)

object Research {
    const val PLANNED = "Nothing was searched yet. The chat now shows a plan to the user, who can change it and has to start it. The report comes later, in the chat. Tell the user in one short sentence, and do not answer the question."
    private const val STORED = "The report is kept as the document \"%s\", which the user sees as a card under your answer. Give the main result in two or three sentences and do not write the report again.\n\n"

    fun waits(steps: List<ToolStep>, tool: String): String? =
        PLANNED.takeIf { tool in setOf("research", "delegate") && steps.any { it.name == "research" && it.result.isNotEmpty() && PLANNED.startsWith(it.result) } }

    fun plans(action: Action, passing: Boolean) = action == Action.Main && !passing

    // Fixed static system prompts: no clocks or volatile data ever enter the prefix (Invariant 1).
    private const val PLAN_SYSTEM = "Plan a web research job with parallel lines and diverse perspectives. Reply with JSON only: " +
        "{\"perspectives\":[2 to 4 viewpoints],\"lines\":[{\"question\":\"sub-question\",\"avenues\":[{\"kind\":\"official|independent|people|press|aggregator\",\"label\":\"short label\",\"query\":\"search query\"}]}],\"expected\":\"one sentence\"}. " +
        "Resolve \"this\", \"they\" and \"here\" from any page the user gave. Every search query names the subject (name, town, trade, or product and maker) and stands on its own."

    private const val EXTRACT_SYSTEM = "Read the page text and extract atomic claims that help answer the question. " +
        "Every claim MUST include an exact verbatim quote copied from the page text, a claim kind (fact, marketing, or opinion), and an event date if stated. " +
        "Reply with JSON only: {\"source_kind\":\"official|independent|people|press|aggregator\",\"page_date\":\"...\",\"claims\":[{\"claim\":\"...\",\"quote\":\"...\",\"kind\":\"fact|marketing|opinion\",\"date\":\"...\",\"subject\":\"...\",\"about\":\"...\",\"value\":\"...\"}]}. " +
        "If nothing is relevant, reply {\"source_kind\":\"press\",\"page_date\":\"\",\"claims\":[]}."

    private const val OTHER_SIDE_SYSTEM = "Write 1 to 3 short web search queries to look for the other side: complaints, conditions, exceptions, problems, or contradicting evidence against the claims so far. " +
        "Reply with JSON only: {\"queries\":[\"...\"],\"contradictions\":[{\"claim_id\":\"C1\",\"counter_id\":\"C2\",\"point\":\"...\"}]}"

    private const val DEEP_MODEL_SYSTEM = "Research the question thoroughly. Return JSON only with the cited claims and exact quotes from the pages you read: " +
        "{\"claims\":[{\"claim\":\"...\",\"quote\":\"exact quote from page\",\"url\":\"https://...\",\"title\":\"...\",\"source_kind\":\"official|independent|people|press|aggregator\",\"date\":\"...\"}]}"

    fun write(language: String) = writeSystem(language)

    fun writeSystem(language: String) = "Write a grounded research report using ONLY the facts from the sources read below. " +
        "Never use any fact or number not listed below. Cite each item's id like [C1] in every sentence. " +
        "Write for the reader in plain words: refer to the sources read, never to lists or ids. " +
        "Reply with JSON only: {\"title\":\"under 70 chars, no ellipsis\",\"confidence\":\"clear|partly|open\",\"verdict\":\"1 to 3 sentences with [C1] citations\"," +
        "\"sections\":[{\"heading\":\"sub-question\",\"answer\":\"short answer first then detail with [C1]\"}],\"table\":{\"title\":\"...\",\"cols\":[\"Option\",\"Attr1\",\"Attr2\"],\"rows\":[[\"Name\",\"val1\",\"val2\"]]}}. " +
        PersonLanguage.chat(language)

    private const val OTHER = "other"
    const val TIME_UP = "The time was up."

    private const val SUPPORT_QUESTION = "Does this passage directly support this claim?"

    private fun host(u: String) = ResearchGround.hostOf(u)

    /** One short word to [model] says whether the key is refused. No answer in time says nothing. */
    suspend fun refusesKey(rh: Rh, model: String) = withTimeoutOrNull(8_000) { rh.probe(model) } == Rh.Probe.Refused

    /** What only loses something of its own when it fails. A stop, and a server that is away, end the whole start. */
    private suspend fun <T> orNull(block: suspend () -> T): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (e: ServerGone) { throw e } catch (_: Exception) { null }
    private fun countLabel(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

    suspend fun execute(
        s: Settings,
        question: String,
        chatModel: String = "",
        depth: ResearchDepth = ResearchDepth.Normal,
        b: ResearchBudget = depth.budget(),
        progress: suspend (DeepProgress) -> Unit = {},
        plannedLines: List<PlanLine>? = null,
        planFallbackInit: Boolean = false,
        search: suspend (String) -> List<Builtins.Hit> = WebSearch::hits,
        fetch: suspend (String) -> Web.Page = { PageReading.read(it).facts() },
        told: () -> List<String> = { emptyList() },
        decide: (suspend (String, String) -> SupportVerdict)? = null,
        givenAddresses: List<String>? = null,
        kept: ResearchKept? = null,
        keep: suspend (ResearchKept) -> Unit = {},
        away: suspend () -> Boolean = { false },
        finish: String = "",
        ephemeral: Boolean = false,
        proxyUrl: String = "",
    ): Report = coroutineScope {
        // Only the time at work counts, also when the work was cut in between.
        val t0 = System.currentTimeMillis() - (kept?.spentMs ?: 0)
        val tally = Tally(b.tokens).apply { add(kept?.tokens ?: 0) }
        val resolved = if (chatModel.isNotBlank()) Use(s.of(ModelJob.Chat), chatModel) else Jobs.research(s)
        val model = resolved.model.ifBlank { s.chatModel }
        val server = resolved.server
        val serverRh = Rh(server, s.label(server), ephemeral = ephemeral, proxyUrl = proxyUrl)
        val deepModel = Catalog.lists.value[server.id]?.models?.firstOrNull { it.id == model }?.searches == true
        val id = java.lang.Long.toString(System.nanoTime(), 36)
        val session = "research-$id"
        val q = ResearchPrep.cutWithoutSplit(question.trim(), 500)
        val today = LocalDate.now()
        val given = ResearchPrep.readGiven(question, read = fetch, given = givenAddresses)
        val givenPages = given.pages
        val givenPageKeys = given.entries.flatMap { ResearchPrep.pageAddresses(it.page) }.map { Citations.key(it) }.toSet()
        val givenPrivateKeys = given.entries.filter { ResearchPrep.isPrivatePage(it.page) }
            .flatMap { ResearchPrep.pageAddresses(it.page) }.map { Citations.key(it) }.toSet()
        val givenTitle = ResearchPrep.publicPageTitle(givenPages)
        val publicFailedHosts = ResearchPrep.failedPublicHosts(given.failed)
        val publicGivenHosts = (given.entries.map { it.url } + given.failed).map { ResearchPrep.publicHost(it) }.filter { it.isNotBlank() }.distinct()
        val wikiSubject = ResearchPrep.subjectQuery(question, givenTitle, publicGivenHosts)
        val safeQuestion = ResearchPrep.withoutAddresses(question).replace(Regex("\\s+"), " ").trim()
        val canPlan = safeQuestion.isNotBlank() || ResearchPrep.shareablePages(givenPages).isNotEmpty()
        fun searchQuery(raw: String): String = ResearchPrep.withoutAddresses(raw).replace(Regex("\\s+"), " ").trim()
        // Shared byte-stable front for every reading call of this run.
        val askedPrefix = ResearchPrep.dated("Question: $q", today) + "\n\n"
        val home = HomeStart.program(server, model) != null
        val concurrency = if (home) 1 else b.concurrency

        /** Pages that somebody has begun with, and those that are done. */
        val seenUrls = ConcurrentHashMap.newKeySet<String>().apply { addAll(kept?.seen.orEmpty()) }
        val doneUrls = LinkedHashSet(kept?.seen.orEmpty())
        val sourceLock = Mutex()
        val sourceList = CopyOnWriteArrayList(kept?.sources.orEmpty())
        val claimsList = CopyOnWriteArrayList(kept?.claims.orEmpty())
        val disagreementsList = CopyOnWriteArrayList<Disagreement>()
        val problems = ConcurrentHashMap(kept?.problems.orEmpty())
        val refused = AtomicReference<String?>(kept?.refused)
        val pagesReadCount = AtomicInteger(kept?.pages ?: 0)
        var pagesDone = pagesReadCount.get()
        val openedCount = AtomicInteger(kept?.opened ?: 0)
        val foundPages = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply { addAll(kept?.seen.orEmpty()) }
        val searchUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply { addAll(kept?.searchUrls.orEmpty()) }
        val readFailed = java.util.concurrent.atomic.AtomicBoolean(kept?.readFailed == true)
        val extractOk = AtomicInteger(kept?.extractOk ?: 0)
        val givenFailedHosts = given.failed.map { host(it) }.distinct()
        val extractedCount = AtomicInteger(kept?.extracted ?: 0)
        val unfoundedCount = AtomicInteger(kept?.unfounded ?: 0)
        val checkedSupport = AtomicInteger(kept?.checked ?: 0)
        val unsureSupport = AtomicInteger(kept?.unsure ?: 0)
        val claimSeq = AtomicInteger(claimsList.maxOfOrNull { it.id.drop(1).toIntOrNull() ?: 0 } ?: 0)
        val sawWiki = java.util.concurrent.atomic.AtomicBoolean(kept?.wiki == true)
        val sawWeb = java.util.concurrent.atomic.AtomicBoolean(kept?.web == true)
        val lineMap = ConcurrentHashMap<Int, ResearchLineState>()
        val hitsOf = ConcurrentHashMap(kept?.hits.orEmpty())
        val said = ConcurrentHashMap(kept?.said.orEmpty())
        var planned: List<PlanLine> = kept?.plan.orEmpty()
        var planFallback = kept?.planFallback ?: planFallbackInit

        /** Writes down how far it is. Only under [sourceLock]. */
        suspend fun note() = keep(ResearchKept(
            plan = planned, planFallback = planFallback, lines = planned.indices.mapNotNull { lineMap[it] }, spentMs = System.currentTimeMillis() - t0, tokens = tally.spent,
            pages = pagesDone, seen = doneUrls.toList(), sources = sourceList.toList(), claims = claimsList.toList(), problems = problems.toMap(), refused = refused.get(),
            opened = openedCount.get(), extractOk = extractOk.get(), extracted = extractedCount.get(), unfounded = unfoundedCount.get(), checked = checkedSupport.get(), unsure = unsureSupport.get(),
            readFailed = readFailed.get(), wiki = sawWiki.get(), web = sawWeb.get(), searchUrls = searchUrls.toList(), hits = hitsOf.toMap(), said = said.toMap(),
        ))
        /** The page is done, whatever came of it. Only under [sourceLock], and under the same one as what came of it, so that nothing is kept without its page. */
        suspend fun done(vararg urls: String) { pagesDone++; urls.filter { it.isNotBlank() }.forEach { doneUrls += Citations.key(it) }; note() }
        suspend fun pageDone(vararg urls: String) = sourceLock.withLock { done(*urls) }

        /** The server took the key in this research. When it refuses the key later, the key was changed, and that is no fault of a page. */
        val keyTaken = AtomicBoolean(extractOk.get() > 0)
        suspend fun ask(system: String, user: String, intent: String, maxOut: Int): String = try {
            serverRh.ask(model, system, user, session, intent, maxOut, tally).also { keyTaken.set(true) }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { throw if (keyTaken.get() && e is RhException && e.code == 401) ServerGone(refused = true) else if (away()) ServerGone() else e }

        /** What the model said once for the whole research, not asked for again after a cut. */
        suspend fun askOnce(what: String, system: String, user: String, maxOut: Int, intent: String = "background", failed: () -> Unit = {}): String =
            said[what] ?: (orNull { ask(system, user, intent, maxOut) } ?: "".also { failed() }).also { said[what] = it; sourceLock.withLock { note() } }

        /** A search is made once, because some cost money. */
        suspend fun find(query: String): List<Builtins.Hit> = hitsOf[query]?.map { it.hit } ?: try {
            search(query).also { l -> hitsOf[query] = l.map(::KeptHit); sourceLock.withLock { note() } }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { throw if (away()) ServerGone() else e }

        suspend fun open(url: String): Web.Page = try { fetch(url) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw if (away()) ServerGone() else e }

        fun source(url: String, title: String, kind: SourceKind, date: String, status: String): Int {
            val existing = sourceList.indexOfFirst { Citations.key(it.url) == Citations.key(url) }
            return if (existing >= 0) {
                val cur = sourceList[existing]
                if (status == SourceRecord.USED && cur.status != SourceRecord.USED) {
                    sourceList[existing] = cur.copy(status = SourceRecord.USED, date = cur.date.ifBlank { date })
                }
                cur.n
            } else {
                val n = sourceList.size + 1
                sourceList += SourceRecord(n, url, title.ifBlank { host(url) }, host(url), kind, date, status)
                n
            }
        }
        suspend fun addSource(url: String, title: String, kind: SourceKind, date: String, status: String): Int = sourceLock.withLock { source(url, title, kind, date, status) }

        /** [unheard] is set when no answer came. */
        suspend fun checkSupport(claim: String, passage: String, unheard: AtomicBoolean): SupportVerdict {
            if (decide != null) return decide(claim, passage)
            val state = buildJsonObject {
                put("claim", claim.take(400))
                put("passage", passage.take(1_000))
            }
            val scored = Decide.of(s).score(SUPPORT_QUESTION, state, 5_000, "background")
            when (scored) {
                is Scored.Of -> {
                    val p = scored.p() ?: return SupportVerdict.Unsure
                    return when {
                        p >= 0.65 -> SupportVerdict.Yes
                        p <= 0.35 -> SupportVerdict.No
                        else -> SupportVerdict.Unsure
                    }
                }
                Scored.Silent -> { unheard.set(true); return SupportVerdict.Unsure }
                Scored.Missing, Scored.Unread -> {
                    val w = Decide(server, null).word(model, SUPPORT_QUESTION, "Claim: $claim\n\nPassage:\n$passage", 8_000, session, "background")
                    return when (w) {
                        Word.Yes -> SupportVerdict.Yes
                        Word.No -> SupportVerdict.No
                        null -> { unheard.set(true); SupportVerdict.Unsure }
                        else -> SupportVerdict.Unsure
                    }
                }
            }
        }

        /** Reads the page for claims and checks each one. All that comes of it is kept at once, so a page that is cut is read anew and counts once. */
        suspend fun extractAndGround(
            lineId: String,
            url: String,
            hitTitle: String,
            page: Web.Page,
            defaultKind: SourceKind,
        ): Pair<Int, Int> {
            val at = page.url.ifBlank { url }
            val name = page.title.ifBlank { hitTitle }
            if (!Web.hasWords(page.text)) {
                addSource(at, name, defaultKind, "", SourceRecord.FAILED)
                pageDone(url, page.url)
                return 0 to 0
            }
            val userBody = askedPrefix + WebText.wrap("web_fetch", "Page: ${page.title}\n\n${page.text.take(b.pageChars)}")
            val raw = orNull { ask(EXTRACT_SYSTEM, userBody, "background", 900) }
            openedCount.incrementAndGet()
            if (raw == null) {
                readFailed.set(true)
                pageDone(url, page.url)
                return 0 to 0
            }
            extractOk.incrementAndGet()
            val parsed = ResearchClaims.parse(raw, defaultKind)
            var unfounded = 0
            val unheard = AtomicBoolean()
            val found = parsed.claims.mapNotNull { ec ->
                if (!ResearchGround.quoteFound(page.text, ec.quote)) { unfounded++; return@mapNotNull null }
                ec to checkSupport(ec.claim, ResearchGround.passageAround(page.text, ec.quote), unheard)
            }
            val unsure = found.count { it.second == SupportVerdict.Unsure }
            // A check that got no answer counts as unsure, and a server that went away or refuses the key gives none.
            if (unsure > 0) { if (away()) throw ServerGone(); if (unheard.get() && refusesKey(serverRh, model)) throw ServerGone(refused = true) }
            var kept = 0
            var views = 0
            sourceLock.withLock {
                extractedCount.addAndGet(parsed.claims.size); unfoundedCount.addAndGet(unfounded)
                checkedSupport.addAndGet(found.size); unsureSupport.addAndGet(unsure)
                val n = source(at, name, parsed.sourceKind, parsed.pageDate, if (found.any { it.second == SupportVerdict.Yes }) SourceRecord.USED else SourceRecord.READ)
                for ((ec, verdict) in found) {
                    if (verdict == SupportVerdict.No) continue
                    val state = when {
                        verdict == SupportVerdict.Unsure -> ClaimState.NotConfirmed
                        ec.kind == ClaimKind.Opinion || parsed.sourceKind == SourceKind.People -> ClaimState.View
                        ec.kind == ClaimKind.Marketing -> ClaimState.Marketing
                        else -> ClaimState.Solid
                    }
                    claimsList += GroundedClaim(
                        id = "C${claimSeq.incrementAndGet()}",
                        lineId = lineId,
                        sourceN = n,
                        host = host(at),
                        sourceKind = parsed.sourceKind,
                        sourceDate = parsed.pageDate,
                        text = ec.claim,
                        quote = ec.quote,
                        kind = ec.kind,
                        eventDate = ec.date,
                        state = state,
                        subject = ec.subject,
                        about = ec.about,
                        value = ec.value,
                    )
                    if (verdict == SupportVerdict.Yes) { kept++; if (state == ClaimState.View) views++ }
                }
                done(url, page.url)
            }
            return kept to views
        }

        suspend fun readGivenPages() {
            for (entry in given.entries) {
                if (pagesReadCount.get() >= b.maxSources) break
                val addr = entry.url
                val page = entry.page
                if (!seenUrls.add(Citations.key(addr))) continue
                if (page.url.isNotBlank()) seenUrls.add(Citations.key(page.url))
                pagesReadCount.incrementAndGet()
                foundPages += Citations.key(addr)
                extractAndGround("L1", addr, page.title, page, SourceKind.Official)
            }
        }

        /** Why the sub-questions were not searched to their end. Blank when they were. */
        var cut = finish
        if (deepModel && finish.isEmpty()) {
            planned = listOf(PlanLine(q))
            lineMap[0] = ResearchLineState("L1", q, status = ResearchLineState.WORKING, detail = "Researching on the server", stopKey = "$session-0")
            progress(DeepProgress("Researching on the server", listOf(lineMap[0]!!)))
            val inTime = withTimeoutOrNull(t0 + b.timeMs - b.writeReserveMs - System.currentTimeMillis()) {
                readGivenPages()
                val raw = askOnce("deep", DEEP_MODEL_SYSTEM, "${ResearchPrep.dated(q, today)}\nDepth: ${depth.label}.", 2_048, "interactive") { readFailed.set(true) }
                val from = raw.indexOf('{'); val to = raw.lastIndexOf('}')
                val arr = if (from >= 0 && to >= from) runCatching {
                    Json.parseToJsonElement(raw.substring(from, to + 1)).jsonObject["claims"] as? JsonArray
                }.getOrNull() else null
                val items = arr?.mapNotNull { it as? JsonObject }.orEmpty()
                for (item in items) {
                    if (pagesReadCount.get() >= b.maxSources || tally.exceeded) break
                    val url = (item["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    val claim = (item["claim"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    val quote = (item["quote"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    val title = (item["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    val kind = SourceKind.of((item["source_kind"] as? JsonPrimitive)?.contentOrNull) ?: SourceKind.Press
                    val date = (item["date"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (url.isBlank() || claim.isBlank() || quote.isBlank()) continue
                    extractedCount.incrementAndGet()
                    val page = try {
                        foundPages += Citations.key(url)
                        pagesReadCount.incrementAndGet()
                        open(url)
                    } catch (e: CancellationException) { throw e } catch (e: ServerGone) { throw e } catch (_: Exception) {
                        addSource(url, title, kind, date, SourceRecord.FAILED)
                        unfoundedCount.incrementAndGet()
                        continue
                    }
                    if (!Web.hasWords(page.text)) {
                        addSource(url, title, kind, date, SourceRecord.FAILED)
                        continue
                    }
                    openedCount.incrementAndGet()
                    if (!ResearchGround.quoteFound(page.text, quote)) {
                        addSource(url, page.title.ifBlank { title }, kind, date, SourceRecord.READ)
                        unfoundedCount.incrementAndGet()
                        continue
                    }
                    checkedSupport.incrementAndGet()
                    val unheard = AtomicBoolean()
                    val verdict = checkSupport(claim, ResearchGround.passageAround(page.text, quote), unheard)
                    if (unheard.get() && refusesKey(serverRh, model)) throw ServerGone(refused = true)
                    when (verdict) {
                        SupportVerdict.No -> continue
                        SupportVerdict.Unsure -> {
                            unsureSupport.incrementAndGet()
                            addSource(url, page.title.ifBlank { title }, kind, date, SourceRecord.READ)
                        }
                        SupportVerdict.Yes -> {
                            val n = addSource(url, page.title.ifBlank { title }, kind, date, SourceRecord.USED)
                            claimsList += GroundedClaim(
                                id = "C${claimSeq.incrementAndGet()}",
                                lineId = "L1",
                                sourceN = n,
                                host = host(url),
                                sourceKind = kind,
                                sourceDate = date,
                                text = claim,
                                quote = quote,
                                kind = ClaimKind.Fact,
                                eventDate = date,
                                state = ClaimState.Solid,
                            )
                        }
                    }
                }
                lineMap[0] = lineMap[0]!!.copy(
                    status = if (claimsList.isNotEmpty()) ResearchLineState.DONE else ResearchLineState.SPENT,
                    detail = if (claimsList.isNotEmpty()) "${countLabel(claimsList.size, "claim checked", "claims checked")}, ${countLabel(sourceList.count { it.status == SourceRecord.USED }, "source", "sources")}" else "Nothing confirmed on cited pages",
                    claims = claimsList.size,
                    sources = sourceList.count { it.status == SourceRecord.USED },
                )
                true
            }
            if (inTime == null) { cut = TIME_UP; problems[999] = "Stopped when the time was up." }
        } else {
            if (kept == null) progress(DeepProgress("Planning the search"))
            planned = if (kept != null && kept.plan.isNotEmpty()) {
                kept.plan
            } else if (!plannedLines.isNullOrEmpty()) {
                plannedLines.take(b.maxQueries)
            } else if (!canPlan) {
                emptyList()
            } else {
                val rawPlan = orNull { ask(PLAN_SYSTEM, ResearchPrep.planPrompt(question, givenPages, "", today, failedHosts = publicFailedHosts), "background", 500) }.orEmpty()
                val draft = ResearchPrep.parseDeepDraft(rawPlan, question, b.maxQueries, pageTitle = givenTitle)
                planFallback = draft.fallback
                draft.lines
            }

            planned.forEachIndexed { i, line ->
                lineMap[i] = kept?.lines?.getOrNull(i)?.takeIf { it.ended } ?: ResearchLineState(
                    id = "L${i + 1}",
                    question = line.question,
                    avenues = line.avenues,
                    status = ResearchLineState.WAITING,
                    detail = "Waiting",
                    stopKey = "$session-$i",
                )
            }
            fun snapshot(stage: String) = DeepProgress(
                stage = stage,
                lines = planned.indices.map { lineMap[it]!! },
                checkedClaims = claimsList.count { it.state != ClaimState.NotConfirmed && it.state != ClaimState.Unfounded },
                disagreements = disagreementsList.size,
            )
            if (planned.isNotEmpty()) progress(snapshot("Searching"))

            val gate = Semaphore(concurrency)
            val wikiSearched = ConcurrentHashMap.newKeySet<Boolean>()
            val inTime = if (cut.isNotEmpty()) true else withTimeoutOrNull(t0 + b.timeMs - b.writeReserveMs - System.currentTimeMillis()) {
                readGivenPages()
                planned.mapIndexed { i, line ->
                    async {
                        if (lineMap[i]!!.ended) return@async
                        val lineId = "L${i + 1}"
                        val stopKey = "$session-$i"
                        val res = ResearchLines.stoppable(stopKey) {
                            gate.withPermit {
                                ensureActive()
                                val avenues = line.avenues.ifEmpty { ResearchPrep.defaultAvenues(line.question) }.take(b.avenuesPerLine)
                                var lineKept = claimsList.count { it.lineId == lineId && it.state != ClaimState.NotConfirmed && it.state != ClaimState.Unfounded }
                                var lineViews = claimsList.count { it.lineId == lineId && it.state == ClaimState.View }
                                var anyWiki = false
                                for ((aIdx, av) in avenues.withIndex()) {
                                    if (tally.exceeded || pagesReadCount.get() >= b.maxSources) break
                                    val usableNow = claimsList.filter { it.lineId == lineId && it.state != ClaimState.NotConfirmed }
                                    if (usableNow.size >= 2 && usableNow.map { it.host }.distinct().size >= 2) break
                                    val avLabel = av.label.ifBlank { ResearchPrep.avenueLabel(av.kind) }
                                    lineMap[i] = lineMap[i]!!.copy(status = ResearchLineState.WORKING, detail = "Searching: $avLabel")
                                    progress(snapshot("Searching"))
                                    val query = searchQuery(av.query)
                                    val hits = if (query.isEmpty()) emptyList() else try {
                                        find(query)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: ServerGone) {
                                        throw e
                                    } catch (e: Exception) {
                                        if (e is SearchRefused) refused.set(e.message)
                                        problems[i * 10 + aIdx] = "Search failed for \"${query.take(60)}\"."
                                        emptyList()
                                    }
                                    hits.forEach { if (it.url.isNotBlank()) searchUrls += Citations.key(it.url) }
                                    if (hits.any { it.wikipediaOnly }) { anyWiki = true; sawWiki.set(true) }
                                    if (hits.any { !it.wikipediaOnly }) sawWeb.set(true)
                                    val extra = if (anyWiki && wikiSearched.add(true) && wikiSubject.isNotEmpty() && query != wikiSubject) {
                                        orNull { find(wikiSubject) }.orEmpty().also { ex -> if (ex.any { !it.wikipediaOnly }) sawWeb.set(true); ex.forEach { if (it.url.isNotBlank()) searchUrls += Citations.key(it.url) } }
                                    } else emptyList()
                                    val candidates = (hits + extra).filter { it.url.isNotBlank() }
                                    val defaultKind = SourceKind.of(av.kind) ?: SourceKind.Press
                                    for (hit in candidates) {
                                        if (tally.exceeded || pagesReadCount.get() >= b.maxSources) break
                                        val usable = claimsList.filter { it.lineId == lineId && it.state != ClaimState.NotConfirmed }
                                        if (usable.size >= 2 && usable.map { it.host }.distinct().size >= 2) break
                                        if (!seenUrls.add(Citations.key(hit.url))) continue
                                        foundPages += Citations.key(hit.url)
                                        lineMap[i] = lineMap[i]!!.copy(status = ResearchLineState.WORKING, detail = "Reading ${host(hit.url)}")
                                        progress(snapshot("Reading"))
                                        val page = try {
                                            pagesReadCount.incrementAndGet()
                                            open(hit.url)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: ServerGone) {
                                            throw e
                                        } catch (e: Exception) {
                                            addSource(hit.url, hit.title, defaultKind, "", SourceRecord.FAILED)
                                            pageDone(hit.url)
                                            val nextLabel = avenues.getOrNull(aIdx + 1)?.label?.ifBlank { ResearchPrep.avenueLabel(avenues[aIdx + 1].kind) }
                                            lineMap[i] = lineMap[i]!!.copy(detail = "Could not read ${host(hit.url)}." + if (nextLabel != null) " Trying $nextLabel" else " Trying next")
                                            progress(snapshot("Reading"))
                                            continue
                                        }
                                        val (kept, views) = extractAndGround(lineId, hit.url, hit.title, page, defaultKind)
                                        lineKept += kept
                                        lineViews += views
                                        if (kept == 0) {
                                            val nextLabel = avenues.getOrNull(aIdx + 1)?.label?.ifBlank { ResearchPrep.avenueLabel(avenues[aIdx + 1].kind) } ?: "another source"
                                            lineMap[i] = lineMap[i]!!.copy(detail = "Nothing on ${shorten(line.question, 24)} at ${host(hit.url)}. Trying $nextLabel")
                                        } else {
                                            val srcCount = claimsList.filter { it.lineId == lineId && it.state != ClaimState.NotConfirmed }.map { it.sourceN }.distinct().size
                                            lineMap[i] = lineMap[i]!!.copy(claims = lineKept, sources = srcCount, views = lineViews)
                                        }
                                        progress(snapshot("Reading"))
                                    }
                                }
                                if (depth == ResearchDepth.Deep && lineKept == 0 && !tally.exceeded && pagesReadCount.get() < b.maxSources) {
                                    val followQuery = searchQuery("${line.question} ${safeQuestion.take(50)}")
                                    val followHits = if (followQuery.isEmpty()) emptyList() else orNull { find(followQuery) }.orEmpty()
                                    followHits.forEach { if (it.url.isNotBlank()) searchUrls += Citations.key(it.url) }
                                    for (hit in followHits) {
                                        if (tally.exceeded || pagesReadCount.get() >= b.maxSources || !seenUrls.add(Citations.key(hit.url))) continue
                                        foundPages += Citations.key(hit.url)
                                        pagesReadCount.incrementAndGet()
                                        val page = orNull { open(hit.url) } ?: run { pageDone(hit.url); null } ?: continue
                                        val (kept, views) = extractAndGround(lineId, hit.url, hit.title, page, SourceKind.Independent)
                                        lineKept += kept; lineViews += views
                                        if (lineKept > 0) break
                                    }
                                }
                                val srcCount = claimsList.filter { it.lineId == lineId && it.state != ClaimState.NotConfirmed }.map { it.sourceN }.distinct().size
                                lineMap[i] = if (lineKept > 0) {
                                    val summary = if (lineViews == lineKept) "${countLabel(lineViews, "view", "views")}, ${countLabel(srcCount, "source", "sources")}"
                                        else "${countLabel(lineKept, "claim checked", "claims checked")}, ${countLabel(srcCount, "source", "sources")}"
                                    lineMap[i]!!.copy(status = ResearchLineState.DONE, detail = summary, claims = lineKept, sources = srcCount, views = lineViews)
                                } else {
                                    lineMap[i]!!.copy(status = ResearchLineState.SPENT, detail = "Nothing found. This stays open in the report", claims = 0, sources = 0, views = 0)
                                }
                                sourceLock.withLock { note() }
                                progress(snapshot("Reading"))
                            }
                        }
                        if (res == null) {
                            lineMap[i] = lineMap[i]!!.copy(status = ResearchLineState.STOPPED, detail = "Stopped by you")
                            sourceLock.withLock { note() }
                            progress(snapshot("Reading"))
                        }
                    }
                }.awaitAll()
                true
            }
            if (inTime == null) { cut = TIME_UP; problems[999] = "Stopped when the time was up." }
            if (sawWiki.get()) problems[-1] = if (sawWeb.get()) WebSearch.SOME_WIKIPEDIA else WebSearch.WIKIPEDIA_ONLY

            // Other-side pass against the load-bearing claims
            val usableBeforeOtherAll = claimsList.filter { it.lineId != "other" && it.state != ClaimState.NotConfirmed && it.state != ClaimState.Unfounded }
            val privateSourceNs = sourceList.filter { Citations.key(it.url) in givenPrivateKeys }.map { it.n }.toSet()
            val usableBeforeOther = if (privateSourceNs.isEmpty()) usableBeforeOtherAll else usableBeforeOtherAll.filter { it.sourceN !in privateSourceNs }
            if (finish.isEmpty() && usableBeforeOther.isNotEmpty() && (said.containsKey(OTHER) || !tally.exceeded && pagesReadCount.get() < b.maxSources)) {
                progress(snapshot("Check and write: looking for the other side"))
                val maxCounter = when (depth) { ResearchDepth.Quick -> 1; ResearchDepth.Normal -> 2; ResearchDepth.Deep -> 3 }
                val claimBlock = usableBeforeOther.take(10).joinToString("\n") { "[${it.id}] (${it.sourceKind.key}) ${it.text}" }
                val queryPrefix = if (ResearchPrep.addresses(question).isEmpty()) askedPrefix else ResearchPrep.dated("Question: $safeQuestion", today) + "\n\n"
                val rawOther = askOnce(OTHER, OTHER_SIDE_SYSTEM, "${queryPrefix}Scope: ${depth.otherSideScope}\n\nClaims so far:\n$claimBlock", 400)
                val fallbackQ = safeQuestion
                val counterQueries = ResearchPlan.parse(rawOther, fallbackQ, maxCounter).filter { !it.equals(q, true) && !it.equals(fallbackQ, true) }.take(maxCounter)
                for (cq in counterQueries) {
                    if (tally.exceeded || pagesReadCount.get() >= b.maxSources) break
                    val query = searchQuery(cq)
                    if (query.isEmpty()) continue
                    val hits = orNull { find(query) }.orEmpty()
                    hits.forEach { if (it.url.isNotBlank()) searchUrls += Citations.key(it.url) }
                    for (hit in hits.take(2)) {
                        if (tally.exceeded || pagesReadCount.get() >= b.maxSources || !seenUrls.add(Citations.key(hit.url))) continue
                        foundPages += Citations.key(hit.url)
                        pagesReadCount.incrementAndGet()
                        val page = orNull { open(hit.url) } ?: run { pageDone(hit.url); null } ?: continue
                        extractAndGround("other", hit.url, hit.title, page, SourceKind.Independent)
                    }
                }
                val from = rawOther.indexOf('{'); val to = rawOther.lastIndexOf('}')
                val otherObj = if (from >= 0 && to >= from) runCatching { Json.parseToJsonElement(rawOther.substring(from, to + 1)).jsonObject }.getOrNull() else null
                (otherObj?.get("contradictions") as? JsonArray)?.forEach { el ->
                    val o = el as? JsonObject ?: return@forEach
                    val cid = (o["claim_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val oid = (o["counter_id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val pt = (o["point"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val a = claimsList.firstOrNull { it.id == cid }
                    val bClaim = claimsList.firstOrNull { it.id == oid }
                    if (a != null && bClaim != null && a.sourceN != bClaim.sourceN) {
                        disagreementsList += Disagreement(pt.ifBlank { a.text }, a.copy(state = ClaimState.Contested), bClaim.copy(state = ClaimState.Contested))
                    }
                }
                val otherClaims = claimsList.filter { it.lineId == "other" && it.state != ClaimState.NotConfirmed }
                if (disagreementsList.isEmpty() && otherClaims.isNotEmpty()) {
                    val askContra = "Do any of these new claims contradict or qualify an earlier claim? Reply JSON: {\"contradictions\":[{\"claim_id\":\"C1\",\"counter_id\":\"C2\",\"point\":\"...\"}]}"
                    val input = "Earlier:\n" + usableBeforeOther.take(8).joinToString("\n") { "[${it.id}] ${it.text}" } +
                        "\n\nNew:\n" + otherClaims.take(6).joinToString("\n") { "[${it.id}] ${it.text}" }
                    val cRaw = askOnce("contra", askContra, input, 300)
                    val cf = cRaw.indexOf('{'); val ct = cRaw.lastIndexOf('}')
                    if (cf >= 0 && ct >= cf) {
                        val arr = runCatching { Json.parseToJsonElement(cRaw.substring(cf, ct + 1)).jsonObject["contradictions"] as? JsonArray }.getOrNull()
                        arr?.forEach { el ->
                            val o = el as? JsonObject ?: return@forEach
                            val a = claimsList.firstOrNull { it.id == (o["claim_id"] as? JsonPrimitive)?.contentOrNull }
                            val bClaim = claimsList.firstOrNull { it.id == (o["counter_id"] as? JsonPrimitive)?.contentOrNull }
                            val pt = (o["point"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                            if (a != null && bClaim != null) disagreementsList += Disagreement(pt.ifBlank { a.text }, a.copy(state = ClaimState.Contested), bClaim.copy(state = ClaimState.Contested))
                        }
                    }
                }
            }
        }

        val usableClaims = claimsList.filter { it.state != ClaimState.NotConfirmed && it.state != ClaimState.Unfounded }
        val allOrigins = ResearchGround.independentOrigins(usableClaims.map { OriginClaim(it.host, it.quote) })
        val answeredLines = planned.indices.count { i ->
            val lid = "L${i + 1}"
            usableClaims.any { it.lineId == lid }
        }
        val givenSourceNs = sourceList.filter { Citations.key(it.url) in givenPageKeys }.map { it.n }.toSet()
        val givenOwn = allOrigins == 1 && usableClaims.isNotEmpty() && usableClaims.all { it.sourceN in givenSourceNs }
        val light = ResearchLight.evaluate(
            LightSummary(
                verdictOrigins = allOrigins,
                answeredLines = answeredLines,
                totalLines = planned.size,
                extractedClaims = extractedCount.get(),
                unfoundedClaims = unfoundedCount.get(),
                planFallback = planFallback,
                checkedSupport = checkedSupport.get(),
                unsureSupport = unsureSupport.get(),
                givenOwn = givenOwn,
            )
        )

        val unknowns = mutableListOf<ReportUnknown>()
        for (note in told() + problems.entries.sortedBy { it.key }.map { it.value }.distinct()) {
            unknowns += ReportUnknown("Search note", note)
        }
        sourceList.filter { it.status == SourceRecord.READ }.groupBy { it.host }.forEach { (h, g) ->
            if (g.size >= 2) unknowns += ReportUnknown("Read, nothing relevant", "${g.size} pages from $h had nothing relevant.")
        }
        if (usableClaims.isNotEmpty() && givenFailedHosts.isNotEmpty()) {
            unknowns += ReportUnknown("Given page", "Caboose could not open ${givenFailedHosts.joinToString(" and ")}.")
        }
        // A sub-question that was cut says so, also when something was found for it.
        if (cut.isNotEmpty()) planned.indices.filter { lineMap[it]?.ended == false }.forEach { i ->
            val begun = lineMap[i]!!.status == ResearchLineState.WORKING || claimsList.any { it.lineId == "L${i + 1}" }
            unknowns += ReportUnknown(planned[i].question, if (begun) "Only part of this was searched. $cut" else "This was not searched. $cut")
            lineMap[i] = lineMap[i]!!.copy(status = ResearchLineState.STOPPED, detail = if (begun) "Searched in part" else "Not searched", claims = usableClaims.count { it.lineId == "L${i + 1}" })
        }
        planned.forEachIndexed { i, line ->
            val lid = "L${i + 1}"
            if (usableClaims.none { it.lineId == lid } && unknowns.none { it.label == line.question }) {
                val st = lineMap[i]
                val why = when {
                    st?.status == ResearchLineState.STOPPED -> "Stopped by you."
                    claimsList.any { it.lineId == lid && it.state == ClaimState.NotConfirmed } -> "What was found could not be confirmed."
                    else -> "No page read answered this sub-question."
                }
                unknowns += ReportUnknown(line.question, why)
            }
        }

        val linesFinal = planned.indices.map { lineMap[it]!! }
        progress(DeepProgress("Writing the report", linesFinal, usableClaims.size, disagreementsList.size))

        val claimMap = usableClaims.associateBy { it.id }
        val reportText: String
        if (usableClaims.isEmpty()) {
            reportText = ResearchReport.assemble(
                ReportAssembly(
                    question = q,
                    proposedTitle = "",
                    depth = depth,
                    pagesRead = pagesReadCount.get(),
                    minutes = ((System.currentTimeMillis() - t0) / 60_000L).toInt().coerceAtLeast(1),
                    date = today,
                    light = light,
                    confidence = "open",
                    verdict = "No source read answered this question.",
                    sections = emptyList(),
                    table = null,
                    claims = emptyList(),
                    disagreements = emptyList(),
                    unknowns = unknowns,
                    sources = sourceList.toList(),
                    extractedCount = extractedCount.get(),
                    unfoundedCount = unfoundedCount.get(),
                    notConfirmedCount = unsureSupport.get(),
                    modelName = model,
                )
            )
        } else {
            val claimsForWriter = usableClaims.joinToString("\n") { c ->
                val tag = if (c.state == ClaimState.Marketing) "marketing" else c.sourceKind.key
                "[${c.id}] (${c.lineId}, $tag${if (c.eventDate.isNotBlank()) ", ${c.eventDate}" else ""}) ${c.text} | Quote: \"${c.quote}\""
            }
            val writerInput = buildString {
                append(askedPrefix)
                append("Sub-questions:\n")
                planned.forEachIndexed { i, l -> append("L${i + 1}: ").append(l.question).append('\n') }
                append("\nFacts from the sources read (use ONLY these):\n").append(WebText.wrap("web_fetch", claimsForWriter))
                if (disagreementsList.isNotEmpty()) {
                    append("\n\nDisagreements:\n")
                    disagreementsList.forEach { append("- ${it.sideA.id} vs ${it.sideB.id}: ${it.point}\n") }
                }
            }
            val maxOut = Budget.forCtx(Catalog.find(model)?.ctx ?: 0).maxOut ?: 2_048
            val left = b.timeMs - (System.currentTimeMillis() - t0)
            // A research that is given up is put together without the model.
            val writtenRaw = if (finish.isNotEmpty()) "" else orNull {
                withTimeoutOrNull(maxOf(left, 30_000L)) { ask(writeSystem(PersonLanguage.name(s)), writerInput, "interactive", maxOut) }
            }.orEmpty()

            val wf = writtenRaw.indexOf('{'); val wt = writtenRaw.lastIndexOf('}')
            val wObj = if (wf >= 0 && wt >= wf) runCatching { Json.parseToJsonElement(writtenRaw.substring(wf, wt + 1)).jsonObject }.getOrNull() else null
            val proposedTitle = (wObj?.get("title") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val confidence = (wObj?.get("confidence") as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank {
                if (allOrigins >= 2 && unknowns.isEmpty() && disagreementsList.isEmpty()) "clear"
                else if (usableClaims.isNotEmpty()) "partly" else "open"
            }
            val rawVerdict = (wObj?.get("verdict") as? JsonPrimitive)?.contentOrNull.orEmpty()
            val checkedVerdict = ResearchReport.checkSentences(rawVerdict, claimMap).ifBlank {
                usableClaims.take(2).joinToString(" ") { c ->
                    val body = if (c.state == ClaimState.Marketing) "${c.text.trimEnd('.')} (says ${c.host})." else c.text
                    "$body [${c.sourceN}]"
                }
            }
            val rawSections = (wObj?.get("sections") as? JsonArray)?.mapNotNull { el ->
                val so = el as? JsonObject ?: return@mapNotNull null
                val h = (so["heading"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val ans = ResearchReport.checkSentences((so["answer"] as? JsonPrimitive)?.contentOrNull.orEmpty(), claimMap)
                if (h.isNotBlank() && ans.isNotBlank()) ReportSection(h, ans) else null
            }.orEmpty()
            val sections = rawSections.ifEmpty {
                planned.mapIndexedNotNull { i, l ->
                    val lc = usableClaims.filter { it.lineId == "L${i + 1}" }
                    if (lc.isEmpty()) null else ReportSection(l.question, lc.joinToString(" ") { "${it.text} [${it.sourceN}]" })
                }
            }
            val tableObj = wObj?.get("table") as? JsonObject
            val parsedTable = tableObj?.let { to ->
                val tt = (to["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val cols = (to["cols"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                val rows = (to["rows"] as? JsonArray)?.mapNotNull { r -> (r as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } }.orEmpty()
                ReportTable(tt, cols, rows)
            }

            reportText = ResearchReport.assemble(
                ReportAssembly(
                    question = q,
                    proposedTitle = proposedTitle,
                    depth = depth,
                    pagesRead = pagesReadCount.get(),
                    minutes = ((System.currentTimeMillis() - t0) / 60_000L).toInt().coerceAtLeast(1),
                    date = today,
                    light = light,
                    confidence = confidence,
                    verdict = checkedVerdict,
                    sections = sections,
                    table = parsedTable,
                    claims = usableClaims,
                    disagreements = disagreementsList.toList(),
                    unknowns = unknowns,
                    sources = sourceList.toList(),
                    extractedCount = extractedCount.get(),
                    unfoundedCount = unfoundedCount.get(),
                    notConfirmedCount = unsureSupport.get(),
                    modelName = model,
                )
            )
        }

        val usedSources = sourceList.filter { it.status == SourceRecord.USED }.map { Citations.Src(it.n, it.url, it.title, "") }
        val opened = openedCount.get()
        val failReason: String = when {
            usableClaims.isNotEmpty() -> ""
            refused.get().orEmpty().isNotBlank() -> refused.get().orEmpty()
            deepModel && readFailed.get() -> "The server stopped answering while the pages were read."
            finish.isNotEmpty() -> finish
            opened == 0 -> when {
                givenFailedHosts.isNotEmpty() && searchUrls.isEmpty() -> "Caboose could not open ${givenFailedHosts.joinToString(" and ")}, and the search found no other pages about it."
                searchUrls.isEmpty() -> "The search found no pages for this question."
                else -> "Found ${foundPages.size} ${if (foundPages.size == 1) "page" else "pages"}, but none could be opened."
            }
            readFailed.get() && extractOk.get() == 0 -> "The server stopped answering while the pages were read."
            extractedCount.get() == 0 -> if (opened == 1) "Read 1 page. None of it answered the question." else "Read $opened pages. None of them answered the question."
            else -> if (opened == 1) "Read 1 page, but nothing in it could be confirmed." else "Read $opened pages, but nothing in them could be confirmed."
        }
        Report(
            // A page that did not open counts only when a search or the person gave it. The writer's own addresses never do.
            text = AnswerLinks.of(reportText) { FoundLinks.Known(sourceList.filter { it.status != SourceRecord.FAILED || Citations.key(it.url).let { k -> k in searchUrls || k in givenPageKeys } }.map { FoundLinks.Found(it.url, FoundLinks.From.PAGE) } + FoundLinks.said(question, FoundLinks.From.PERSON) + givenAddresses.orEmpty().map { FoundLinks.Found(it, FoundLinks.From.PERSON) }) },
            sources = usedSources,
            partial = light.isLight || unknowns.isNotEmpty() || problems.isNotEmpty() || told().isNotEmpty(),
            refused = refused.get().orEmpty(),
            light = light,
            checkedClaims = usableClaims.size,
            unfoundedClaims = unfoundedCount.get(),
            disagreements = disagreementsList.size,
            deepModel = deepModel,
            lines = linesFinal,
            failReason = failReason,
            opened = sourceList.filter { it.status != SourceRecord.FAILED }.map { it.url },
        )
    }

    /** Entry point for the UI: runs, stores the report as a document of [convId] with its first paragraph in the chat, and returns it. */
    suspend fun run(
        ctx: Context,
        convId: String,
        question: String,
        model: String = "",
        depth: ResearchDepth = ResearchDepth.Normal,
        lines: List<PlanLine>? = null,
        planFallback: Boolean = false,
        given: List<String>? = null,
        kept: ResearchKept? = null,
        keep: suspend (ResearchKept) -> Unit = {},
        away: suspend () -> Boolean = { false },
        finish: String = "",
        /** Written together with the report, so that one that is there is never made a second time. */
        stored: suspend (Report) -> Unit = {},
        progress: suspend (DeepProgress) -> Unit = {},
    ): Report {
        val prefs = Prefs.get(ctx)
        val s = prefs.value
        val by = Searching.of(s, { rests, last -> prefs.update { it.copy(searchRests = rests, searchLast = last) } })
        val t0 = System.currentTimeMillis() - (kept?.spentMs ?: 0)
        val used = Jobs.research(s)
        val r = execute(
            s = s,
            question = question,
            chatModel = model,
            depth = depth,
            b = depth.budget(HomeStart.program(used.server, used.model) != null),
            progress = progress,
            plannedLines = lines,
            planFallbackInit = planFallback,
            search = by::hits,
            told = by::notes,
            givenAddresses = given,
            kept = kept,
            keep = keep,
            away = away,
            finish = finish,
        )
        val mins = ((System.currentTimeMillis() - t0) / 60_000L).toInt().coerceAtLeast(1)
        if (finish.isEmpty()) prefs.update { it.recordResearchMinutes(depth, used.server, model.ifBlank { used.model }, mins) }
        fun done(doc: Long) = Report(
            text = r.text,
            sources = r.sources,
            partial = r.partial,
            refused = r.refused,
            light = r.light,
            checkedClaims = r.checkedClaims,
            unfoundedClaims = r.unfoundedClaims,
            disagreements = r.disagreements,
            deepModel = r.deepModel,
            lines = r.lines,
            docId = doc,
            failReason = r.failReason,
            opened = r.opened,
        )
        var storedId = 0L
        if (r.checkedClaims > 0) AppDb.get(ctx).let { db ->
            db.withTransaction {
                val now = System.currentTimeMillis()
                db.dao().insert(Message(conversationId = convId, role = "assistant", content = Reports.lead(r.text), createdAt = now, model = model.ifBlank { used.model }))
                val card = Reports.store(db.documents(), convId, r.text, now)
                storedId = card.doc
                db.dao().insert(card.row(convId, now))
                stored(done(storedId))
            }
        }
        return done(storedId)
    }

    /** The `research` tool: the report goes back to the model, which answers from it, and is stored as a document of the chat. */
    suspend fun tool(question: String, env: ToolEnv): String {
        if (question.isBlank()) throw RhException("Give a question to research.")
        if (env.tempSwitches != null && (!env.tempSwitches.researchAndTools || !env.tempSwitches.webSearch || env.tempSwitches.localOnly)) {
            return "Error: Research is off for this temporary chat."
        }
        if (env.plans && !env.prefs.value.autoMode && ToolLevels.of(env.prefs.value, env.tools.first { it.name == Wish.Report.tool }) == "ask") {
            env.show(AgentEvent.Plan(question))
            return PLANNED
        }
        val ephemeral = env.temporary
        val proxyUrl = if (ephemeral) env.prefs.value.tempProxyUrl else ""
        val allowReaders = env.tempSwitches?.readerFallbacks ?: true
        val activeRedactor = if (env.tempSwitches?.redact == true) env.redactor else null
        val by = Searching.of(env.prefs.value, { rests, last -> env.prefs.update { it.copy(searchRests = rests, searchLast = last) } }, ephemeral = ephemeral, proxyUrl = proxyUrl)
        val r = execute(
            s = env.prefs.value,
            question = question,
            chatModel = env.model,
            depth = ResearchDepth.Normal,
            b = ResearchDepth.Normal.budget(),
            progress = { p -> env.progress(p.stage) },
            search = { q -> by.hits(activeRedactor?.redactSearchQuery(q, enabled = true) ?: q) },
            fetch = { url -> PageReading.read(url, allowReaderFallbacks = allowReaders, ephemeral = ephemeral, proxyUrl = proxyUrl).facts() },
            told = by::notes,
            ephemeral = ephemeral,
            proxyUrl = proxyUrl,
        )
        env.step { it.copy(finds = r.opened.map { url -> FoundLinks.Found(url, FoundLinks.From.PAGE) }) }
        if (env.chat.isEmpty() || r.checkedClaims == 0) return r.text
        val card = Reports.store(env.db.documents(), env.chat.removeSuffix(".think"), r.text, System.currentTimeMillis())
        env.show(AgentEvent.Doc(card))
        return STORED.format(card.name) + r.text
    }
}
