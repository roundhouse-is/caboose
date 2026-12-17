package app.caboose.agent

import app.caboose.data.one
import app.caboose.documents.DocCharts
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies the shared cross-platform deep-research JSON test vectors. */
class DeepResearchVectorsTest {
    private fun load(name: String): JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/$name")!!.readText()).jsonObject

    private fun sse(text: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(text)}}}]}\n\ndata: [DONE]\n\n")

    @Test fun depthVectors() {
        val v = load("research-depth.json")
        for (el in v["defaults"]!!.jsonArray) {
            val o = el.jsonObject
            assertEquals(o["want"]!!.jsonPrimitive.content, ResearchDepth.defaultFor(o["lines"]!!.jsonPrimitive.int).key)
        }
        for (el in v["depths"]!!.jsonArray) {
            val o = el.jsonObject
            val d = ResearchDepth.of(o["key"]!!.jsonPrimitive.content)
            assertEquals(o["label"]!!.jsonPrimitive.content, d.label)
            assertEquals(o["maxLines"]!!.jsonPrimitive.int, d.maxLines)
            assertEquals(o["avenuesPerLine"]!!.jsonPrimitive.int, d.avenuesPerLine)
            assertEquals(o["maxPages"]!!.jsonPrimitive.int, d.maxPages)
            assertEquals(o["shownMinutes"]!!.jsonPrimitive.int, d.shownMinutes)
            assertEquals(o["hardStopMinutes"]!!.jsonPrimitive.int, d.hardStopMinutes)
            assertEquals(o["maxTokens"]!!.jsonPrimitive.int, d.maxTokens)
            assertEquals(o["shown"]!!.jsonPrimitive.content, ResearchJob.estimate(d, emptyList(), price = null).first)
        }
    }

    @Test fun groundVectors() {
        val v = load("research-ground.json")
        for (el in v["quotes"]!!.jsonArray) {
            val o = el.jsonObject
            val why = o["why"]!!.jsonPrimitive.content
            val page = o["page"]!!.jsonPrimitive.content
            val quote = o["quote"]!!.jsonPrimitive.content
            val want = o["want"]!!.jsonPrimitive.boolean
            assertEquals(why, want, ResearchGround.quoteFound(page, quote))
        }
        for (el in v["origins"]!!.jsonArray) {
            val o = el.jsonObject
            val why = o["why"]!!.jsonPrimitive.content
            val claims = o["claims"]!!.jsonArray.map {
                val c = it.jsonObject
                OriginClaim(c["host"]!!.jsonPrimitive.content, c["quote"]!!.jsonPrimitive.content)
            }
            assertEquals(why, o["want"]!!.jsonPrimitive.int, ResearchGround.independentOrigins(claims))
        }
    }

    @Test fun claimExtractionVectors() {
        val v = load("research-claims.json")
        for (el in v["cases"]!!.jsonArray) {
            val o = el.jsonObject
            val why = o["why"]!!.jsonPrimitive.content
            val parsed = ResearchClaims.parse(
                o["raw"]!!.jsonPrimitive.content,
                SourceKind.of(o["defaultKind"]!!.jsonPrimitive.content)!!,
            )
            assertEquals(why, o["wantKind"]!!.jsonPrimitive.content, parsed.sourceKind.key)
            assertEquals(why, o["wantDate"]!!.jsonPrimitive.content, parsed.pageDate)
            val want = o["want"]!!.jsonArray
            assertEquals(why, want.size, parsed.claims.size)
            want.forEachIndexed { idx, item ->
                val w = item.jsonObject
                val got = parsed.claims[idx]
                assertEquals(why, w["claim"]!!.jsonPrimitive.content, got.claim)
                assertEquals(why, w["quote"]!!.jsonPrimitive.content, got.quote)
                assertEquals(why, w["kind"]!!.jsonPrimitive.content, got.kind.key)
                assertEquals(why, w["date"]!!.jsonPrimitive.content, got.date)
            }
        }
    }

    @Test fun lightVectors() {
        val v = load("research-light.json")
        for (el in v["cases"]!!.jsonArray) {
            val o = el.jsonObject
            val why = o["why"]!!.jsonPrimitive.content
            val res = ResearchLight.evaluate(
                LightSummary(
                    verdictOrigins = o["verdictOrigins"]!!.jsonPrimitive.int,
                    answeredLines = o["answeredLines"]!!.jsonPrimitive.int,
                    totalLines = o["totalLines"]!!.jsonPrimitive.int,
                    extractedClaims = o["extractedClaims"]!!.jsonPrimitive.int,
                    unfoundedClaims = o["unfoundedClaims"]!!.jsonPrimitive.int,
                    planFallback = o["planFallback"]!!.jsonPrimitive.boolean,
                    checkedSupport = o["checkedSupport"]!!.jsonPrimitive.int,
                    unsureSupport = o["unsureSupport"]!!.jsonPrimitive.int,
                )
            )
            assertEquals(why, o["wantLight"]!!.jsonPrimitive.boolean, res.isLight)
        }
    }

    @Test fun reportVectors() {
        val v = load("research-report.json")
        for (el in v["titles"]!!.jsonArray) {
            val o = el.jsonObject
            assertEquals(
                o["why"]!!.jsonPrimitive.content,
                o["want"]!!.jsonPrimitive.content,
                ResearchReport.title(o["proposed"]!!.jsonPrimitive.contentOrNull, o["question"]!!.jsonPrimitive.content),
            )
        }
        for (el in v["tables"]!!.jsonArray) {
            val o = el.jsonObject
            val cols = o["cols"]!!.jsonArray.map { it.jsonPrimitive.content }
            val rows = o["rows"]!!.jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }
            val got = ResearchReport.tableIfValid(ReportTable("Comparison", cols, rows))
            val wantTable = o["wantTable"]!!.jsonPrimitive.boolean
            if (!wantTable) assertNull(o["why"]!!.jsonPrimitive.content, got)
            else {
                assertNotNull(o["why"]!!.jsonPrimitive.content, got)
                val wantRows = o["wantRows"]!!.jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }
                assertEquals(wantRows, got!!.rows)
            }
        }
        for (el in v["charts"]!!.jsonArray) {
            val o = el.jsonObject
            val cols = o["cols"]!!.jsonArray.map { it.jsonPrimitive.content }
            val rows = o["rows"]!!.jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }
            val json = ResearchReport.chartFromTable(ReportTable("Fees", cols, rows))
            if (!o["wantChart"]!!.jsonPrimitive.boolean) {
                assertNull(o["why"]!!.jsonPrimitive.content, json)
            } else {
                assertNotNull(o["why"]!!.jsonPrimitive.content, json)
                val chart = DocCharts.of("chart", json!!)
                assertNotNull(chart)
                assertEquals(o["wantUnit"]!!.jsonPrimitive.content, chart!!.unit)
                assertEquals(o["wantValues"]!!.jsonArray.map { it.jsonPrimitive.double }, chart.series.first().y)
            }
        }
        for (el in v["sentenceChecks"]!!.jsonArray) {
            val o = el.jsonObject
            val claims = o["claims"]!!.jsonArray.associate { c ->
                val co = c.jsonObject
                val id = co["id"]!!.jsonPrimitive.content
                id to GroundedClaim(
                    id = id,
                    lineId = "L1",
                    sourceN = co["sourceN"]!!.jsonPrimitive.int,
                    host = "example.com",
                    sourceKind = SourceKind.Official,
                    sourceDate = "",
                    text = co["text"]!!.jsonPrimitive.content,
                    quote = co["quote"]!!.jsonPrimitive.content,
                    kind = ClaimKind.Fact,
                )
            }
            assertEquals(
                o["why"]!!.jsonPrimitive.content,
                o["want"]!!.jsonPrimitive.content,
                ResearchReport.checkSentences(o["text"]!!.jsonPrimitive.content, claims),
            )
        }
    }

    @Test fun endToEndRunVectors() {
        val v = load("research-runs.json")
        for (el in v["cases"]!!.jsonArray) {
            val o = el.jsonObject
            val why = o["why"]!!.jsonPrimitive.content
            val question = o["question"]!!.jsonPrimitive.content
            val depth = ResearchDepth.of(o["depth"]!!.jsonPrimitive.content)
            val lines = o["lines"]!!.jsonArray.map { lo ->
                val lineObj = lo.jsonObject
                PlanLine(
                    question = lineObj["question"]!!.jsonPrimitive.content,
                    avenues = lineObj["avenues"]!!.jsonArray.map { ao ->
                        val aObj = ao.jsonObject
                        PlanAvenue(aObj["kind"]!!.jsonPrimitive.content, aObj["query"]!!.jsonPrimitive.content)
                    },
                )
            }
            val searches = o["searches"]!!.jsonObject.mapValues { (_, arr) ->
                arr.jsonArray.map { ho ->
                    val h = ho.jsonObject
                    Builtins.Hit(h["title"]!!.jsonPrimitive.content, h["url"]!!.jsonPrimitive.content, "")
                }
            }
            val pages = o["pages"]!!.jsonObject.mapValues { (_, p) -> p.jsonPrimitive.content }
            val extractions = o["extractions"]!!.jsonObject.mapValues { (_, e) -> e.jsonPrimitive.content }

            MockWebServer().use { s ->
                s.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        if (request.method != "POST") return MockResponse().setResponseCode(404)
                        val body = request.body.readUtf8()
                        if ("Write a grounded research report" in body) {
                            return sse("{\"title\":\"Comparison report\",\"confidence\":\"clear\",\"verdict\":\"Verified summary [C1].\",\"sections\":[]}")
                        }
                        if ("Write 1 to 3 short web search queries" in body) {
                            return sse("{\"queries\":[]}")
                        }
                        val matched = extractions.entries.firstOrNull { (u, _) -> pages[u]?.let { it in body } == true }?.value
                            ?: "{\"source_kind\":\"press\",\"claims\":[]}"
                        return sse(matched)
                    }
                }
                var latestProgress: DeepProgress? = null
                val report = runBlocking {
                    Research.execute(
                        s = one(url = s.url("/").toString(), key = "k"),
                        question = question,
                        chatModel = "m",
                        depth = depth,
                        plannedLines = lines,
                        progress = { latestProgress = it },
                        search = { q -> searches[q].orEmpty() },
                        fetch = { url -> Web.Page(url, url, pages[url].orEmpty(), emptyList(), false) },
                        decide = { _, _ -> SupportVerdict.Yes },
                    )
                }
                assertEquals(why, o["wantCheckedCount"]!!.jsonPrimitive.int, report.checkedClaims)
                assertEquals(why, o["wantUnfoundedCount"]!!.jsonPrimitive.int, report.unfoundedClaims)
                assertEquals(why, o["wantLight"]!!.jsonPrimitive.boolean, report.light.isLight)
                val finalLines = latestProgress?.lines.orEmpty()
                val answered = finalLines.count { it.status == ResearchLineState.DONE }
                val unknown = finalLines.count { it.status != ResearchLineState.DONE }
                assertEquals(why, o["wantAnsweredLines"]!!.jsonPrimitive.int, answered)
                assertEquals(why, o["wantUnknownLines"]!!.jsonPrimitive.int, unknown)
            }
        }
    }
}
