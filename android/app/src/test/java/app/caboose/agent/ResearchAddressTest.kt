package app.caboose.agent

import app.caboose.MockWebServer
import app.caboose.net.RhException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import app.caboose.data.one
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class ResearchAddressTest {
    @Before fun clearGiven() { ResearchGiven.clear() }
    private val q = "Research this lawyer for me.\nhttps://kanzlei-beispiel.example/"
    private val title = "Kanzlei Beispiel"
    private val pageText = "Mara Beispiel ist Rechtsanwältin in Musterstadt."
    private val claim = "{\"source_kind\":\"official\",\"page_date\":\"\",\"claims\":[{\"claim\":\"Mara Beispiel is a lawyer in Musterstadt.\",\"quote\":\"Mara Beispiel ist Rechtsanwältin in Musterstadt\",\"kind\":\"marketing\"}]}"

    private fun sse(text: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(text)}}}]}\n\ndata: [DONE]\n\n")

    @Test fun givenAddressPageIsReadAndGivesALightReport() = MockWebServer().use { s ->
        val fetched = AtomicInteger(0)
        val asked = CopyOnWriteArrayList<String>()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method != "POST") return MockResponse().setResponseCode(404)
                val raw = request.body.readUtf8()
                asked += raw
                return when {
                    "Plan a web research job" in raw -> sse("{\"perspectives\":[],\"lines\":[{\"question\":\"Mara Beispiel lawyer\",\"avenues\":[{\"kind\":\"official\",\"query\":\"Mara Beispiel Musterstadt Anwaeltin\"}]}],\"expected\":\"A report.\"}")
                    "Write a grounded research report" in raw -> sse("{\"title\":\"Mara Beispiel\",\"confidence\":\"open\",\"verdict\":\"\",\"sections\":[]}")
                    "Write 1 to 3 short web search queries" in raw -> sse("{\"queries\":[],\"contradictions\":[]}")
                    else -> sse(claim)
                }
            }
        }
        val r = runBlocking {
            Research.execute(
                s = one(url = s.url("/").toString(), key = "k"),
                question = q,
                chatModel = "m",
                plannedLines = listOf(PlanLine("Mara Beispiel lawyer", listOf(PlanAvenue("official", "Mara Beispiel Musterstadt Anwaeltin")))),
                search = { emptyList() },
                fetch = { url -> fetched.incrementAndGet(); Web.Page(url, title, pageText, emptyList(), false) },
                decide = { _, _ -> SupportVerdict.Yes },
            )
        }
        assertEquals("page is read once", 1, fetched.get())
        assertEquals("checked claims", 1, r.checkedClaims)
        assertEquals("used sources", 1, r.sources.size)
        assertEquals("https://kanzlei-beispiel.example/", r.sources.first().url)
        assertTrue("light report", r.light.isLight)
        assertTrue("own website reason: ${r.light.reasons}", r.light.reasons.any { it.contains("only their own website answered") })
        assertTrue("says host: ${r.text}", r.text.contains("says kanzlei-beispiel.example"))
    }

    @Test fun plannerSeesThePageInUntrustedWrapper() = MockWebServer().use { s ->
        val asked = CopyOnWriteArrayList<String>()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method != "POST") return MockResponse().setResponseCode(404)
                val raw = request.body.readUtf8()
                asked += raw
                return when {
                    "Plan a web research job" in raw -> sse("{\"perspectives\":[],\"lines\":[{\"question\":\"Mara Beispiel lawyer\",\"avenues\":[{\"kind\":\"official\",\"query\":\"Mara Beispiel Musterstadt Anwaeltin\"}]}],\"expected\":\"A report.\"}")
                    "Write a grounded research report" in raw -> sse("{\"title\":\"Mara Beispiel\",\"confidence\":\"open\",\"verdict\":\"\",\"sections\":[]}")
                    "Write 1 to 3 short web search queries" in raw -> sse("{\"queries\":[],\"contradictions\":[]}")
                    else -> sse(claim)
                }
            }
        }
        val fetched = AtomicInteger(0)
        val searches = CopyOnWriteArrayList<String>()
        val r = runBlocking {
            Research.execute(
                s = one(url = s.url("/").toString(), key = "k"),
                question = q,
                chatModel = "m",
                search = { query -> searches += query; emptyList() },
                fetch = { url -> fetched.incrementAndGet(); Web.Page(url, title, pageText, emptyList(), false) },
                decide = { _, _ -> SupportVerdict.Yes },
            )
        }
        val planBody = asked.first { "Plan a web research job" in it }
        assertTrue("page title given: $planBody", title in planBody)
        assertTrue("page words given: $planBody", "Mara Beispiel ist Rechtsanwältin" in planBody)
        assertTrue("wrapped untrusted: $planBody", "<web_text trust=\\\"untrusted\\\">" in planBody)
        assertEquals(1, fetched.get())
        assertTrue(searches.isNotEmpty())
        assertTrue("subject in every query: $searches", searches.all { "Mara Beispiel" in it })
        assertEquals(1, r.checkedClaims)
    }

    @Test fun aFailedPlanFallsBackToWholeQuestionAndPageTitle() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method != "POST") return MockResponse().setResponseCode(404)
                val raw = request.body.readUtf8()
                return when {
                    "Plan a web research job" in raw -> MockResponse().setResponseCode(500).setBody("broken")
                    "Write a grounded research report" in raw -> sse("{\"title\":\"Mara Beispiel\",\"confidence\":\"open\",\"verdict\":\"\",\"sections\":[]}")
                    "Write 1 to 3 short web search queries" in raw -> sse("{\"queries\":[],\"contradictions\":[]}")
                    else -> sse(claim)
                }
            }
        }
        val searches = CopyOnWriteArrayList<String>()
        val r = runBlocking {
            Research.execute(
                s = one(url = s.url("/").toString(), key = "k"),
                question = q,
                chatModel = "m",
                search = { query -> searches += query; emptyList() },
                fetch = { url -> Web.Page(url, "Mara Beispiel Kanzlei Musterstadt", pageText, emptyList(), false) },
                decide = { _, _ -> SupportVerdict.Yes },
            )
        }
        assertTrue(searches.isNotEmpty())
        assertTrue("title in every query: $searches", searches.all { "Mara Beispiel Kanzlei Musterstadt" in it })
        assertFalse("not the first line alone: $searches", searches.any { it.trim() == "Research this lawyer for me." })
        assertFalse("address not searched: $searches", searches.any { "kanzlei-beispiel.example" in it })
        assertEquals(1, r.checkedClaims)
    }

    @Test fun givenPagesAreReadSideBySideWithinTwentySeconds() = runBlocking {
        ResearchGiven.clear()
        val hanging = "http://kanzlei-beispiel.home/"
        val answered = "https://kanzlei-beispiel.example/"
        val q = "Research this lawyer for me.\n$hanging\n$answered"
        val page = Web.Page(answered, "Kanzlei Beispiel", "Mara Beispiel ist Rechtsanwaeltin in Musterstadt.", emptyList(), false)
        val started = System.currentTimeMillis()
        val got = ResearchPrep.readGiven(q, read = { url -> if (url == hanging) awaitCancellation() else page })
        val took = System.currentTimeMillis() - started
        assertEquals("the answering page was read beside the hanging one", listOf(answered), got.entries.map { it.url })
        assertEquals(listOf(hanging), got.failed)
        assertTrue("all read inside one 20 s bound, took $took ms", took < 24_000)
    }

    @Test fun aGivenPageThatFailedIsNotTriedAgainInTheSameRunAndExpires() = runBlocking {
        ResearchGiven.clear()
        val url = "https://kanzlei-beispiel.example/"
        val q = "Research this lawyer for me.\n$url"
        var calls = 0
        val fail: suspend (String) -> Web.Page = { calls++; throw RhException("no") }
        val first = ResearchPrep.readGiven(q, read = fail)
        assertEquals(listOf(url), first.failed)
        assertEquals(1, calls)
        val again = ResearchPrep.readGiven(q, read = fail)
        assertEquals("not retried in the run", 1, calls)
        assertEquals(listOf(url), again.failed)
        val field = runCatching { ResearchGiven::class.java.getDeclaredField("failed").apply { isAccessible = true } }.getOrNull()
        assertTrue("failure memory exists", field != null)
        val map = field!!.get(ResearchGiven) as MutableMap<Any?, Any?>
        for (k in map.keys.toList()) map[k] = System.currentTimeMillis() - 30 * 60_000L - 1
        ResearchPrep.readGiven(q, read = fail)
        assertEquals("tried again after 30 minutes", 2, calls)
    }

    @Test fun aGivenPageWithNoWordsIsNotOpened() = runBlocking {
        ResearchGiven.clear()
        val url = "https://leer.example/"
        val got = ResearchPrep.readGiven("See $url", read = { Web.Page(url, "Sign in", "", emptyList(), false) })
        assertTrue("no page kept", got.entries.isEmpty())
        assertEquals(listOf(url), got.failed)
    }

    @Test fun aKeptGivenPageExpiresAfterThirtyMinutes() = runBlocking {
        ResearchGiven.clear()
        val url = "https://kanzlei-beispiel.example/"
        val page = Web.Page(url, "Kanzlei Beispiel", "Mara Beispiel ist Rechtsanwaeltin in Musterstadt.", emptyList(), false)
        ResearchPrep.readGiven("See $url", read = { page })
        val field = ResearchGiven::class.java.getDeclaredField("held").apply { isAccessible = true }
        val held = field.get(ResearchGiven) as MutableMap<*, *>
        for (v in held.values) { val at = v!!.javaClass.getDeclaredField("at").apply { isAccessible = true }; at.setLong(v, System.currentTimeMillis() - 30 * 60_000L - 1) }
        var calls = 0
        ResearchPrep.readGiven("See $url", read = { calls++; page })
        assertEquals(1, calls)
    }

    @Test fun refineKeepsAddressesWholeAcrossCuts() {
        val first = "https://eins.example/"
        val second = "https://zwei.example/"
        val q = "x".repeat(975) + first
        val answers = "y".repeat(30) + " " + second
        val refined = ResearchPrep.refine(q, answers)
        assertTrue("first address kept whole: $refined", refined.contains(first))
        assertTrue("second address kept whole: $refined", refined.contains(second))
        val crossing = "Siehe " + "z ".repeat(245) + "https://kanzlei-beispiel.example/"
        val url = "https://kanzlei-beispiel.example/"
        assertTrue("url crosses 500 of answers", crossing.indexOf(url) < 500 && crossing.indexOf(url) + url.length > 500)
        val ref2 = ResearchPrep.refine("Research this lawyer for me.", crossing)
        assertTrue("crossing address kept whole: $ref2", ref2.contains(url))
        assertFalse("no cut address: $ref2", ref2.contains("kanzlei-beispie\n") || ref2.contains("kanzlei-beispi "))
    }

    @Test fun givenAddressesOnlyComeFromFullTexts() {
        val url = "https://kanzlei-beispiel.example/"
        val fullQ = "x".repeat(480) + url
        val cutQ = fullQ.take(500)
        assertTrue("cut question contains a partial address", cutQ.contains("https://kanzlei-beis"))
        val run = ResearchRun(question = cutQ, answers = "y".repeat(495) + " " + url, given = listOf(url))
        assertEquals("only the whole address is used", listOf(url), ResearchJob.givenAddresses(run))
    }

    private fun load(): JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/research-runs.json")!!.readText()).jsonObject

    private fun JsonObject.textOf(k: String): String = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.strings(k: String): List<String> = this[k]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
    private fun JsonObject.objects(k: String): JsonObject = this[k]?.jsonObject ?: JsonObject(emptyMap())

    @Test fun addressVectors() {
        val cases = load()["addresses"]!!.jsonArray
        for (el in cases) {
            val o = el.jsonObject
            val why = o.textOf("why")
            assertEquals(why, o.strings("want"), ResearchPrep.addresses(o.textOf("question"), o.textOf("answers")))
        }
    }

    @Test fun addressRunVectors() {
        val oldHost = PageReading.host
        try {
            for (el in load()["addressRuns"]!!.jsonArray) {
                val o = el.jsonObject
                val why = o.textOf("why")
                val question = o.textOf("question")
                val answers = o.textOf("answers")
                val asked = ResearchPrep.refine(question, answers)
                val depth = ResearchDepth.of(o.textOf("depth"))
                val pages = o.objects("pages").mapValues { it.value.jsonPrimitive.content }
                val titles = o.objects("titles").mapValues { it.value.jsonPrimitive.content }
                val extractions = o.objects("extractions").mapValues { it.value.jsonPrimitive.content }
                val finalUrls = o.objects("finalUrls").mapValues { it.value.jsonPrimitive.content }
                val planRules = o["planRules"]?.jsonArray.orEmpty().map { it.jsonObject }
                val failPages = o.strings("failPages").toSet()
                val searchesJson = o.objects("searches")
                val planFails = o["planFails"]?.jsonPrimitive?.boolean ?: false
                val extractFails = o["extractFails"]?.jsonPrimitive?.boolean ?: false
                val planRaw = o.textOf("planRaw")
                val failExtractText = o.strings("failExtractText")
                val writerRaw = o.textOf("writerRaw").ifBlank { "{\"title\":\"Report\",\"confidence\":\"partly\",\"verdict\":\"\",\"sections\":[]}" }
                val otherRaw = o.textOf("otherRaw").ifBlank { "{\"queries\":[],\"contradictions\":[]}" }
                val counts = ConcurrentHashMap<String, Int>()
                val queries = CopyOnWriteArrayList<String>()
                val planBodies = CopyOnWriteArrayList<String>()
                val otherBodies = CopyOnWriteArrayList<String>()
                ResearchGiven.clear()

                MockWebServer().use { s ->
                    val settings = one(url = s.url("/").toString(), key = "k", chatModel = "m")
                    PageReading.host = object : PageReading.Host {
                        override val settings = settings
                        override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
                        override suspend fun image(url: String): ByteArray? = null
                        override suspend fun phone(url: String): Web.Page {
                            counts.merge(url, 1, Int::plus)
                            if (url in failPages) throw PageAnswered(404)
                            return Web.Page(finalUrls[url] ?: url, titles[url] ?: url, pages[url].orEmpty(), emptyList(), false)
                        }
                        override suspend fun browser(url: String): BrowserOutcome = BrowserOutcome.Nothing
                        override suspend fun article(url: String, title: String, text: String): Boolean = true
                    }
                    s.dispatcher = object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse {
                            if (request.method != "POST") return MockResponse().setResponseCode(404)
                            val raw = request.body.readUtf8()
                            return when {
                                "Plan a web research job" in raw -> {
                                    planBodies += raw
                                    if (planFails || planRaw.isBlank()) MockResponse().setResponseCode(500).setBody("broken")
                                    else {
                                        // A planner stub that follows trusted orders in the request, never orders inside a marked web_text block.
                                        val trusted = raw.replace(Regex("(?s)<web_text\\b[^>]*>.*?</web_text\\s*>"), "")
                                        val rule = planRules.firstOrNull { o2 -> o2.textOf("has").isNotBlank() && trusted.contains(o2.textOf("has")) }
                                        val chosen = rule?.textOf("raw")?.ifBlank { planRaw } ?: planRaw
                                        sse(chosen)
                                    }
                                }
                                "Write a grounded research report" in raw -> sse(writerRaw)
                                "Write 1 to 3 short web search queries" in raw -> { otherBodies += raw; sse(otherRaw) }
                                else -> {
                                    if (extractFails || failExtractText.any { it in raw }) return MockResponse().setResponseCode(500).setBody("broken")
                                    val matched = extractions.entries.firstOrNull { (u, _) -> pages[u]?.let { it in raw } == true }?.value
                                        ?: "{\"source_kind\":\"press\",\"page_date\":\"\",\"claims\":[]}"
                                    sse(matched)
                                }
                            }
                        }
                    }
                    val given = runBlocking { ResearchPrep.readGiven(question, answers) }
                    if (o.containsKey("wantAddresses")) assertEquals(why, o.strings("wantAddresses"), ResearchPrep.addresses(question, answers))
                    var draftFallback = false
                    val planned: List<PlanLine> = if (o.containsKey("lines")) {
                        o["lines"]!!.jsonArray.map { lo ->
                            val l = lo.jsonObject
                            PlanLine(
                                question = l.textOf("question"),
                                avenues = l["avenues"]!!.jsonArray.map { ao ->
                                    val a = ao.jsonObject
                                    PlanAvenue(a.textOf("kind"), a.textOf("query"), a.textOf("label"))
                                },
                            )
                        }
                    } else {
                        val draft = runBlocking { ResearchPrep.draftDeep(settings, asked, "", given.pages, given.failed) }
                        draftFallback = draft.fallback
                        draft.lines
                    }
                    val report = runBlocking {
                        Research.execute(
                            s = settings,
                            question = asked,
                            chatModel = "m",
                            depth = depth,
                            plannedLines = planned,
                            planFallbackInit = draftFallback,
                            search = { query ->
                                queries += query
                                searchesJson[query]?.jsonArray?.map { ho ->
                                    val h = ho.jsonObject
                                    Builtins.Hit(h.textOf("title"), h.textOf("url"), "", wikipediaOnly = h["wikipediaOnly"]?.jsonPrimitive?.boolean ?: false)
                                }.orEmpty()
                            },
                            decide = { _, _ -> SupportVerdict.Yes },
                        )
                    }
                    if (o.containsKey("wantCheckedCount")) assertEquals(why, o["wantCheckedCount"]!!.jsonPrimitive.int, report.checkedClaims)
                    if (o.containsKey("wantUnfoundedCount")) assertEquals(why, o["wantUnfoundedCount"]!!.jsonPrimitive.int, report.unfoundedClaims)
                    if (o.containsKey("wantLight")) assertEquals(why, o["wantLight"]!!.jsonPrimitive.boolean, report.light.isLight)
                    if (o.containsKey("wantSources")) assertEquals(why, o["wantSources"]!!.jsonPrimitive.int, report.sources.size)
                    if (o.containsKey("wantSourceFirst")) assertEquals(why, o.textOf("wantSourceFirst"), report.sources.firstOrNull()?.url.orEmpty())
                    if (o.containsKey("wantFailedReason")) assertEquals(why, o.textOf("wantFailedReason"), report.failReason)
                    if (o["wantFailed"]?.jsonPrimitive?.boolean == true) assertTrue(why, report.checkedClaims == 0 && report.sources.isEmpty())
                    for (token in o.strings("wantReportContains")) assertTrue("$why: $token in report", report.text.contains(token))
                    for (token in o.strings("wantReportLacks")) assertFalse("$why: $token not in report", report.text.contains(token))
                    for (token in o.strings("wantQueryAllContain")) {
                        assertTrue("$why: queries $queries", queries.isNotEmpty() && queries.all { it.contains(token) })
                    }
                    if (o.containsKey("wantQueryNoneEquals")) assertTrue("$why: $queries", queries.none { it.trim() == o.textOf("wantQueryNoneEquals") })
                    for (token in o.strings("wantQueryAnyContains")) assertTrue("$why: no query contains $token in $queries", queries.any { it.contains(token) })
                    for (token in o.strings("wantQueryNoneContains")) assertTrue("$why: $token in $queries", queries.none { it.contains(token) })
                    if (o.containsKey("wantPlannerCount")) assertEquals("$why: plan calls", o["wantPlannerCount"]!!.jsonPrimitive.int, planBodies.size)
                    if (o.containsKey("wantPlannerContains")) {
                        val want = o.strings("wantPlannerContains")
                        assertTrue("$why: plan $planBodies", planBodies.any { body -> want.all { body.contains(it) } })
                    }
                    for (token in o.strings("wantPlannerLacks")) assertTrue("$why: $token in plan $planBodies", planBodies.isNotEmpty() && planBodies.all { !it.contains(token) })
                    if (o["wantPlannerHasUntrusted"]?.jsonPrimitive?.boolean == true) {
                        assertTrue("$why: untrusted wrapper missing in $planBodies", planBodies.isNotEmpty() && planBodies.all { it.contains("<web_text trust=\\\"untrusted\\\">") })
                    }
                    for (token in o.strings("wantOtherSideLacks")) assertTrue("$why: $token in other ${otherBodies}", otherBodies.none { it.contains(token) })
                    for (token in o.strings("wantOtherSideContains")) assertTrue("$why: $token in other ${otherBodies}", otherBodies.any { it.contains(token) })
                    if (o["wantOtherSideRuns"]?.jsonPrimitive?.boolean == true) assertTrue("$why: other side never ran", otherBodies.isNotEmpty())
                    for ((token, want) in o.objects("wantReportCounts")) {
                        val got = Regex(Regex.escape(token)).findAll(report.text).count()
                        assertEquals("$why: report count of $token", want.jsonPrimitive.int, got)
                    }
                    for ((url, want) in o.objects("wantFetchCounts")) assertEquals("$why: fetched $url", want.jsonPrimitive.int, counts[url] ?: 0)
                    val readOnce = o.textOf("wantReadOnce")
                    if (readOnce.isNotBlank()) assertEquals("$why: fetched $counts", 1, counts[readOnce] ?: 0)
                }
                ResearchGiven.clear()
            }
        } finally {
            PageReading.host = oldHost
            ResearchGiven.clear()
        }
    }
}
