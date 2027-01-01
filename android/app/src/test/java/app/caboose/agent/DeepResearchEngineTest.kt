package app.caboose.agent

import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.one
import app.caboose.documents.Reports
import app.caboose.net.RhModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class DeepResearchEngineTest {
    private fun sse(text: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(text)}}}]}\n\ndata: [DONE]\n\n")

    @Test fun unfindableQuoteIsDroppedAndCountedUnfounded() {
        MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    return when {
                        "Write a grounded research report" in body -> sse("{\"title\":\"Bank fee\",\"confidence\":\"open\",\"verdict\":\"Nordbank gives 99% bonus [C1].\"}")
                        "Write 1 to 3 short web search queries" in body -> sse("{\"queries\":[]}")
                        else -> sse("{\"source_kind\":\"official\",\"page_date\":\"12 Dec 2026\",\"claims\":[{\"claim\":\"Nordbank gives a 99% bonus.\",\"quote\":\"Nordbank gives a 99% bonus\",\"kind\":\"fact\"}]}")
                    }
                }
            }
            val r = runBlocking {
                Research.execute(
                    s = one(url = s.url("/").toString(), key = "k"),
                    question = "Does Nordbank pay a balance bonus?",
                    chatModel = "m",
                    depth = ResearchDepth.Quick,
                    plannedLines = listOf(PlanLine("Balance bonus terms", listOf(PlanAvenue("official", "nordbank bonus")))),
                    search = { listOf(Builtins.Hit("Nordbank", "https://nordbank.example/terms", "")) },
                    fetch = { Web.Page(it, "Nordbank", "Nordbank standard checking has a 0 EUR base fee.", emptyList(), false) },
                    decide = { _, _ -> SupportVerdict.Yes },
                )
            }
            assertEquals(0, r.checkedClaims)
            assertEquals(1, r.unfoundedClaims)
            assertTrue(r.light.isLight)
            assertFalse("99%" in r.text)
        }
    }

    @Test fun decisionEndpointAndModelFallbackDropUnsupportedAndUnsureClaims() {
        // Part 1: Decision API /v1/systemone returns 0.2 (No) and 0.5 (Unsure).
        MockWebServer().use { s ->
            var decideCall = 0
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/v1/systemone") {
                        val score = if (decideCall++ == 0) 0.2 else 0.5
                        return MockResponse().setHeader("Content-Type", "application/json")
                            .setBody("{\"answers\":{\"answer\":{\"noul\":$score}}}")
                    }
                    val body = request.body.readUtf8()
                    return when {
                        "Write 1 to 3 short web search queries" in body -> sse("{\"queries\":[]}")
                        "Write a grounded research report" in body -> sse("{\"title\":\"Fees\",\"confidence\":\"open\",\"verdict\":\"Done.\"}")
                        else -> sse("{\"source_kind\":\"official\",\"claims\":[{\"claim\":\"Claim A\",\"quote\":\"Nordbank costs 0 EUR per month.\",\"kind\":\"fact\"},{\"claim\":\"Claim B\",\"quote\":\"Card shipping is 4.90 EUR once.\",\"kind\":\"fact\"}]}")
                    }
                }
            }
            val r = runBlocking {
                Research.execute(
                    s = one(url = s.url("/").toString(), key = "k").choose(ModelJob.Decisions, "decide-m", ModelServer.FIRST),
                    question = "What does Nordbank charge?",
                    chatModel = "m",
                    depth = ResearchDepth.Quick,
                    plannedLines = listOf(PlanLine("Nordbank costs", listOf(PlanAvenue("official", "nordbank costs")))),
                    search = { listOf(Builtins.Hit("Nordbank", "https://nordbank.example/costs", "")) },
                    fetch = { Web.Page(it, "Nordbank", "Nordbank costs 0 EUR per month. Card shipping is 4.90 EUR once.", emptyList(), false) },
                    decide = null,
                )
            }
            assertEquals(0, r.checkedClaims)
            assertTrue(r.light.isLight)
        }

        // Part 2: Decision API missing (404) -> fallback model returns "no", "unsure", "yes". Only "yes" survives.
        MockWebServer().use { s ->
            var wordCall = 0
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/v1/systemone") return MockResponse().setResponseCode(404)
                    val body = request.body.readUtf8()
                    return when {
                        "Answer with one word and nothing else: yes, no or unsure." in body -> {
                            val word = when (wordCall++) { 0 -> "no"; 1 -> "unsure"; else -> "yes" }
                            sse(word)
                        }
                        "Write 1 to 3 short web search queries" in body -> sse("{\"queries\":[]}")
                        "Write a grounded research report" in body -> sse("{\"title\":\"Nordbank charges\",\"confidence\":\"partly\",\"verdict\":\"Third verified: card shipping costs 4.90 EUR [C1][C2].\"}")
                        else -> sse("{\"source_kind\":\"official\",\"claims\":[{\"claim\":\"First unsupported\",\"quote\":\"Nordbank costs 0 EUR per month.\",\"kind\":\"fact\"},{\"claim\":\"Second unsure\",\"quote\":\"SEPA instant is available daily.\",\"kind\":\"fact\"},{\"claim\":\"Third verified: card shipping costs 4.90 EUR.\",\"quote\":\"Card shipping is 4.90 EUR once.\",\"kind\":\"fact\"}]}")
                    }
                }
            }
            val r = runBlocking {
                Research.execute(
                    s = one(url = s.url("/").toString(), key = "k").choose(ModelJob.Decisions, "decide-m", ModelServer.FIRST),
                    question = "What does Nordbank charge?",
                    chatModel = "m",
                    depth = ResearchDepth.Quick,
                    plannedLines = listOf(PlanLine("Nordbank costs", listOf(PlanAvenue("official", "nordbank costs")))),
                    search = { listOf(Builtins.Hit("Nordbank", "https://nordbank.example/costs", "")) },
                    fetch = { Web.Page(it, "Nordbank", "Nordbank costs 0 EUR per month. SEPA instant is available daily. Card shipping is 4.90 EUR once.", emptyList(), false) },
                    decide = null,
                )
            }
            assertEquals(1, r.checkedClaims)
            assertTrue("4.90 EUR" in r.text)
            assertFalse("First unsupported" in r.text)
            assertFalse("Second unsure" in r.text)
        }
    }

    @Test fun emptyAndFailedPagesMoveLineOnToNextHitAndAvenue() {
        MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    return when {
                        "Write 1 to 3 short web search queries" in body -> sse("{\"queries\":[]}")
                        "Write a grounded research report" in body -> sse("{\"title\":\"Card terms\",\"confidence\":\"partly\",\"verdict\":\"ATM fee is 2 EUR [C1].\"}")
                        "Nordbank portal landing text" in body -> sse("{\"source_kind\":\"official\",\"claims\":[]}")
                        else -> sse("{\"source_kind\":\"independent\",\"claims\":[{\"claim\":\"ATM fee outside euro is 2 EUR.\",\"quote\":\"ATM fee outside euro is 2 EUR\",\"kind\":\"fact\"}]}")
                    }
                }
            }
            var finalState: List<ResearchLineState> = emptyList()
            val r = runBlocking {
                Research.execute(
                    s = one(url = s.url("/").toString(), key = "k"),
                    question = "What are ATM fees outside euro?",
                    chatModel = "m",
                    depth = ResearchDepth.Normal,
                    plannedLines = listOf(
                        PlanLine(
                            "Abroad ATM charges",
                            listOf(PlanAvenue("official", "nordbank atm portal"), PlanAvenue("independent", "nordbank atm test")),
                        )
                    ),
                    progress = { finalState = it.lines },
                    search = { q ->
                        if ("portal" in q) listOf(
                            Builtins.Hit("Broken", "https://nordbank.example/broken", ""),
                            Builtins.Hit("Empty", "https://nordbank.example/empty", ""),
                        ) else listOf(
                            Builtins.Hit("Test", "https://geldtest.example/atm", "")
                        )
                    },
                    fetch = { url ->
                        when (url) {
                            "https://nordbank.example/broken" -> throw IOException("timeout")
                            "https://nordbank.example/empty" -> Web.Page(url, "Portal", "Nordbank portal landing text", emptyList(), false)
                            else -> Web.Page(url, "Geldtest", "Measured ATM fee outside euro is 2 EUR per cash withdrawal.", emptyList(), false)
                        }
                    },
                    decide = { _, _ -> SupportVerdict.Yes },
                )
            }
            assertEquals(1, r.checkedClaims)
            assertEquals(1, finalState.size)
            assertEquals(ResearchLineState.DONE, finalState.first().status)
            assertEquals(1, finalState.first().claims)
        }
    }

    @Test fun quickChosenOnShortPlansAndNormalOnLongerPlans() {
        assertEquals(ResearchDepth.Quick, ResearchDepth.defaultFor(1))
        assertEquals(ResearchDepth.Quick, ResearchDepth.defaultFor(2))
        assertEquals(ResearchDepth.Normal, ResearchDepth.defaultFor(3))
        val parsedShort = ResearchPrep.parseDeepDraft(
            "{\"perspectives\":[\"Official terms\"],\"lines\":[{\"question\":\"Monthly fee\",\"avenues\":[{\"kind\":\"official\",\"label\":\"terms\",\"query\":\"fee\"}]}],\"expected\":\"Quick fee check\"}",
            "What is the fee?",
        )
        assertEquals(1, parsedShort.lines.size)
        assertEquals(ResearchDepth.Quick, ResearchDepth.defaultFor(parsedShort.lines.size))
    }

    @Test fun deepResearchModelUnverifiedClaimsDroppedAndReportMarkedLight() {
        Catalog.put(
            ModelServer.FIRST,
            SavedList(
                listOf(RhModel("deep-research-v1", "text", "Deep Research", alias = false, searches = true)),
                url = "https://rh.example",
            ),
            keep = false,
        )
        try {
            MockWebServer().use { s ->
                s.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        val body = request.body.readUtf8()
                        return when {
                            "Research the question thoroughly." in body -> sse(
                                "{\"claims\":[" +
                                    "{\"claim\":\"Verified fee is 0 EUR.\",\"quote\":\"Monthly fee is strictly 0 EUR\",\"url\":\"https://nordbank.example/fee\",\"title\":\"Nordbank Fee\",\"source_kind\":\"official\",\"date\":\"12 Dec 2026\"}," +
                                    "{\"claim\":\"Invented cashback is 5%.\",\"quote\":\"Customers receive 5% unlimited cashback\",\"url\":\"https://nordbank.example/fee\",\"title\":\"Nordbank Fee\",\"source_kind\":\"official\",\"date\":\"12 Dec 2026\"}" +
                                    "]}"
                            )
                            "Write a grounded research report" in body -> sse("{\"title\":\"Nordbank check\",\"confidence\":\"partly\",\"verdict\":\"Verified fee is 0 EUR [C1].\"}")
                            else -> sse("{}")
                        }
                    }
                }
                val r = runBlocking {
                    Research.execute(
                        s = one(url = s.url("/").toString(), key = "k"),
                        question = "Does Nordbank charge monthly fees?",
                        chatModel = "deep-research-v1",
                        depth = ResearchDepth.Normal,
                        fetch = { Web.Page(it, "Nordbank Fee", "Monthly fee is strictly 0 EUR for active accounts.", emptyList(), false) },
                        decide = { _, _ -> SupportVerdict.Yes },
                    )
                }
                assertTrue(r.deepModel)
                assertEquals(1, r.checkedClaims)
                assertEquals(1, r.unfoundedClaims)
                assertTrue(r.light.isLight)
                assertFalse("5% unlimited cashback" in r.text)
                assertTrue("Light report:" in r.text)
            }
        } finally {
            Catalog.forget(ModelServer.FIRST)
        }
    }

    /** Research on the server costs the most of all requests. It is cut while a cited page is opened, and is not asked for again. */
    @Test fun aDeepResearchModelIsAskedOnceAlsoAfterACut() {
        Catalog.put(ModelServer.FIRST, SavedList(listOf(RhModel("deep-research-v1", "text", "Deep Research", alias = false, searches = true)), url = "https://rh.example"), keep = false)
        try {
            MockWebServer().use { s ->
                val asked = java.util.concurrent.atomic.AtomicInteger()
                s.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = if ("Research the question thoroughly." in request.body.readUtf8()) {
                        asked.incrementAndGet()
                        sse("""{"claims":[{"claim":"It costs 0 EUR.","quote":"Nordbank costs 0 EUR per month","url":"https://nordbank.example/fee"}]}""")
                    } else sse("""{"title":"Fees","confidence":"clear","verdict":"It costs 0 EUR [C1]."}""")
                }
                var kept: ResearchKept? = null
                suspend fun run(from: ResearchKept?, fetch: suspend (String) -> Web.Page) = Research.execute(
                    s = one(url = s.url("/").toString(), key = "k"), question = "What does Nordbank charge?", chatModel = "deep-research-v1",
                    fetch = fetch, decide = { _, _ -> SupportVerdict.Yes }, kept = from, keep = { kept = it }, away = { true },
                )
                val r = runBlocking {
                    try { run(null) { throw java.io.IOException("cut") }; org.junit.Assert.fail("it goes on without its server") } catch (_: ServerGone) { }
                    run(kept) { Web.Page(it, "Nordbank", "Nordbank costs 0 EUR per month.", emptyList(), false) }
                }
                assertEquals(1 to 1, r.checkedClaims to asked.get())
            }
        } finally { Catalog.forget(ModelServer.FIRST) }
    }

    /**
     * Two pages come to be written down while something else is, so each waits for the other. What is kept in between has the claims of a page
     * only together with the page. Else a cut at that moment reads the page once more, and its claims are there twice.
     */
    @Test fun aPageAndItsClaimsAreKeptTogether() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                val p = Regex("Garden (\\w+) opens at 7 in").find(body)?.groupValues?.get(1)
                return if ("Read the page text" in body) sse("""{"source_kind":"press","claims":[{"claim":"Garden $p opens at 7.","quote":"Garden $p opens at 7 in the morning","kind":"fact"}]}""")
                else if ("Write a grounded research report" in body) sse("""{"title":"Gardens","confidence":"clear","verdict":"They open at 7 [C1]."}""") else sse("""{"queries":[]}""")
            }
        }
        val checking = java.util.concurrent.atomic.AtomicInteger(); val both = CompletableDeferred<Unit>(); val go = CompletableDeferred<Unit>()
        var kept: ResearchKept? = null; var cut = false
        suspend fun run(from: ResearchKept?) = Research.execute(
            s = one(url = s.url("/").toString(), key = "k"), question = "When do gardens open?", chatModel = "m",
            plannedLines = listOf("a", "b", "c").map { PlanLine("When does garden $it open?", listOf(PlanAvenue("press", "garden $it", "papers"))) },
            // The third search is written down while the first two pages are being checked.
            search = { q -> val p = q.last(); if (p == 'c') both.await(); listOf(Builtins.Hit("Garden", "https://$p.example/", "")) },
            fetch = { u -> Web.Page(u, "Garden", "Garden ${u.substringAfter("//").first()} opens at 7 in the morning on every day of the week.", emptyList(), false) },
            decide = { _, _ -> if (checking.incrementAndGet() == 2) both.complete(Unit); go.await(); SupportVerdict.Yes },
            kept = from,
            keep = { k ->
                // Nothing is written down any more after the cut, as when Android ends the app.
                if (!cut || from != null) kept = k
                if (both.isCompleted && go.complete(Unit)) repeat(3) { kotlinx.coroutines.yield() }
                if (from == null && k.claims.map { it.host }.any { h -> k.seen.none { h in it } }) { cut = true; throw ServerGone() }
            },
        )
        val r = runBlocking { try { run(null) } catch (_: ServerGone) { run(kept) } }
        assertEquals("each page counts once", listOf("a.example", "b.example", "c.example"), kept!!.claims.map { it.host }.sorted())
        assertEquals(3, r.checkedClaims); assertFalse("claims were kept without their page", cut)
    }

    @Test fun titleOver70CharsNeverCutAndPromptPrefixByteStable() {
        val longQ = "Which free euro checking account in Germany offers instant SEPA transfers without a monthly income requirement and free physical cards?"
        val longTitleReport = ResearchReport.assemble(
            ReportAssembly(
                question = longQ,
                proposedTitle = "A much too long generated report title that goes well past the seventy character cap...",
                depth = ResearchDepth.Normal,
                pagesRead = 4,
                minutes = 2,
                date = java.time.LocalDate.of(2026, 12, 17),
                light = LightResult(false, emptyList()),
                confidence = "clear",
                verdict = "Nordbank offers 0 EUR checking [1].",
                sections = emptyList(),
                table = null,
                claims = emptyList(),
                disagreements = emptyList(),
                unknowns = emptyList(),
                sources = listOf(SourceRecord(1, "https://nordbank.example", "Nordbank", "nordbank.example", SourceKind.Official, "12 Dec 2026", SourceRecord.USED)),
                extractedCount = 1,
                unfoundedCount = 0,
                notConfirmedCount = 0,
                modelName = "m",
            )
        )
        assertEquals(longQ, ResearchReport.titleOf(longTitleReport))
        assertTrue(Reports.lead(longTitleReport).startsWith("Nordbank offers 0 EUR checking"))

        // Byte-stable prompt prefix across all extraction calls.
        val systemPrompts = CopyOnWriteArrayList<String>()
        val userPrefixes = CopyOnWriteArrayList<String>()
        MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val raw = request.body.readUtf8()
                    val msgs = Json.parseToJsonElement(raw).jsonObject["messages"]!!.jsonArray
                    val sys = msgs[0].jsonObject["content"]!!.jsonPrimitive.content
                    val user = msgs[1].jsonObject["content"]!!.jsonPrimitive.content
                    if ("Read the page text" in sys) {
                        systemPrompts += sys
                        userPrefixes += user.substringBefore("<web_text")
                        return sse("{\"source_kind\":\"official\",\"claims\":[{\"claim\":\"Fee is 0 EUR.\",\"quote\":\"Fee is 0 EUR on page\",\"kind\":\"fact\"}]}")
                    }
                    if ("Write 1 to 3 short web search queries" in sys) return sse("{\"queries\":[]}")
                    return sse("{\"title\":\"Fees\",\"confidence\":\"partly\",\"verdict\":\"Fee is 0 EUR [C1].\"}")
                }
            }
            runBlocking {
                Research.execute(
                    s = one(url = s.url("/").toString(), key = "k"),
                    question = "What are bank fees?",
                    chatModel = "m",
                    depth = ResearchDepth.Quick,
                    plannedLines = listOf(
                        PlanLine("Account A", listOf(PlanAvenue("official", "q1"))),
                        PlanLine("Account B", listOf(PlanAvenue("official", "q2"))),
                    ),
                    search = { q ->
                        if (q == "q1") listOf(Builtins.Hit("A", "https://a.example/1", ""))
                        else listOf(Builtins.Hit("B", "https://b.example/2", ""))
                    },
                    fetch = { Web.Page(it, "Bank", "Fee is 0 EUR on page.", emptyList(), false) },
                    decide = { _, _ -> SupportVerdict.Yes },
                )
            }
            assertEquals(2, systemPrompts.size)
            assertEquals(systemPrompts[0], systemPrompts[1])
            assertEquals(userPrefixes[0], userPrefixes[1])
        }
    }

    @Test fun perLineStopCancelsOnlyTargetedLine() {
        val gate = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    return when {
                        "Write 1 to 3 short web search queries" in body -> sse("{\"queries\":[]}")
                        "Write a grounded research report" in body -> sse("{\"title\":\"Fees\",\"confidence\":\"partly\",\"verdict\":\"Line two finished [C1].\"}")
                        else -> sse("{\"source_kind\":\"official\",\"claims\":[{\"claim\":\"Line two finished cleanly.\",\"quote\":\"Line two finished cleanly\",\"kind\":\"fact\"}]}")
                    }
                }
            }
            var finalLines: List<ResearchLineState> = emptyList()
            runBlocking {
                val job = async {
                    Research.execute(
                        s = one(url = s.url("/").toString(), key = "k"),
                        question = "Bank check",
                        chatModel = "m",
                        depth = ResearchDepth.Quick,
                        plannedLines = listOf(
                            PlanLine("Slow line", listOf(PlanAvenue("official", "slow"))),
                            PlanLine("Fast line", listOf(PlanAvenue("official", "fast"))),
                        ),
                        progress = { p ->
                            finalLines = p.lines
                            p.lines.firstOrNull { it.id == "L1" && it.stopKey.isNotEmpty() }?.let { l1 ->
                                ResearchLines.stop(l1.stopKey)
                                stopped.complete(Unit)
                            }
                        },
                        search = { q ->
                            if (q == "slow") { gate.await(); listOf(Builtins.Hit("S", "https://s.example", "")) }
                            else { stopped.await(); listOf(Builtins.Hit("F", "https://f.example", "")) }
                        },
                        fetch = { Web.Page(it, "Bank", "Line two finished cleanly.", emptyList(), false) },
                        decide = { _, _ -> SupportVerdict.Yes },
                    )
                }
                stopped.await()
                gate.complete(Unit)
                val r = job.await()
                assertEquals(1, r.checkedClaims)
                assertEquals(ResearchLineState.STOPPED, finalLines.first { it.id == "L1" }.status)
                assertEquals(ResearchLineState.DONE, finalLines.first { it.id == "L2" }.status)
            }
        }
    }

    /** The time ends while the second question waits for its page. */
    @Test fun aQuestionThatTheTimeCutSaysSoInTheReport() {
        MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.readUtf8()
                    return when {
                        "Write a grounded research report" in body -> sse("{\"title\":\"Fees\",\"confidence\":\"clear\",\"verdict\":\"It costs 0 EUR [C1].\"}")
                        "Write 1 to 3 short web search queries" in body -> sse("{\"queries\":[]}")
                        else -> sse("{\"source_kind\":\"official\",\"claims\":[{\"claim\":\"It costs 0 EUR.\",\"quote\":\"Nordbank costs 0 EUR per month\",\"kind\":\"fact\"}]}")
                    }
                }
            }
            val r = runBlocking {
                Research.execute(
                    s = one(url = s.url("/").toString(), key = "k"), question = "What does Nordbank charge?", chatModel = "m", depth = ResearchDepth.Quick,
                    b = ResearchBudget(maxQueries = 3, perQuery = 3, avenuesPerLine = 1, maxSources = 9, concurrency = 1, timeMs = 3_000, writeReserveMs = 500, tokens = 80_000),
                    plannedLines = listOf(PlanLine("Monthly fee", listOf(PlanAvenue("official", "fee"))), PlanLine("Card fee", listOf(PlanAvenue("official", "card"))), PlanLine("Cash fee", listOf(PlanAvenue("official", "cash")))),
                    search = { q -> listOf(Builtins.Hit(q, "https://$q.example/", "")) },
                    fetch = { if ("card" in it) kotlinx.coroutines.awaitCancellation(); Web.Page(it, "Nordbank", "Nordbank costs 0 EUR per month.", emptyList(), false) },
                    decide = { _, _ -> SupportVerdict.Yes },
                )
            }
            assertTrue(r.partial)
            assertTrue(r.text, "**Card fee:** Only part of this was searched. ${Research.TIME_UP}" in r.text)
            assertTrue(r.text, "**Cash fee:** This was not searched. ${Research.TIME_UP}" in r.text)
            assertEquals(listOf("done", "stopped", "stopped"), r.lines.map { it.status })
        }
    }

    @Test fun writerPromptAndReportAvoidInternalClaimJargon() {
        val sys = Research.writeSystem("English")
        assertFalse("checked claim" in sys.lowercase())
        assertFalse("provided claim" in sys.lowercase())
        assertTrue("facts from the sources read" in sys.lowercase())

        val writerSys = CopyOnWriteArrayList<String>()
        val writerUser = CopyOnWriteArrayList<String>()
        MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val raw = request.body.readUtf8()
                    val msgs = Json.parseToJsonElement(raw).jsonObject["messages"]!!.jsonArray
                    val msgSys = msgs[0].jsonObject["content"]!!.jsonPrimitive.content
                    val msgUser = msgs[1].jsonObject["content"]!!.jsonPrimitive.content
                    return when {
                        "Write a grounded research report" in msgSys -> {
                            writerSys += msgSys
                            writerUser += msgUser
                            sse("{\"title\":\"Fees\",\"confidence\":\"partly\",\"verdict\":\"Fee is 0 EUR [C1].\"}")
                        }
                        "Write 1 to 3 short web search queries" in msgSys -> sse("{\"queries\":[]}")
                        else -> sse("{\"source_kind\":\"official\",\"claims\":[{\"claim\":\"Fee is 0 EUR.\",\"quote\":\"Fee is 0 EUR on page\",\"kind\":\"fact\"}]}")
                    }
                }
            }
            val r = runBlocking {
                Research.execute(
                    s = one(url = s.url("/").toString(), key = "k"),
                    question = "What are Nordbank fees?",
                    chatModel = "m",
                    depth = ResearchDepth.Quick,
                    plannedLines = listOf(
                        PlanLine("Account fee", listOf(PlanAvenue("official", "q1"))),
                        PlanLine("Card shipping", listOf(PlanAvenue("official", "q2"))),
                    ),
                    search = { q -> if (q == "q1") listOf(Builtins.Hit("A", "https://a.example/1", "")) else emptyList() },
                    fetch = { Web.Page(it, "Bank", "Fee is 0 EUR on page.", emptyList(), false) },
                    decide = { _, _ -> SupportVerdict.Yes },
                )
            }
            assertEquals(1, writerSys.size)
            assertFalse("checked claim" in writerSys[0].lowercase())
            assertFalse("provided claim" in writerSys[0].lowercase())
            assertFalse("checked claim" in writerUser[0].lowercase())
            assertFalse("provided claim" in writerUser[0].lowercase())
            assertTrue("facts from the sources read" in writerUser[0].lowercase())
            assertFalse("checked claim" in r.text.lowercase())
            assertFalse("provided claim" in r.text.lowercase())
            assertFalse("claims found" in r.text.lowercase())
            assertTrue("1 fact found, 1 confirmed" in r.text)
            assertTrue("No page read answered this sub-question." in r.text)

            val empty = runBlocking {
                Research.execute(
                    s = one(url = s.url("/").toString(), key = "k"),
                    question = "What are Nordbank fees?",
                    chatModel = "m",
                    depth = ResearchDepth.Quick,
                    plannedLines = listOf(PlanLine("Account fee", listOf(PlanAvenue("official", "q1")))),
                    search = { emptyList() },
                    fetch = { error("unused") },
                    decide = { _, _ -> SupportVerdict.Yes },
                )
            }
            assertFalse("checked claim" in empty.text.lowercase())
            assertTrue("No source read answered this question." in empty.text)
        }
    }
}
