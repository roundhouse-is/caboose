package app.caboose.folders

import app.caboose.MockWebServer
import app.caboose.agent.Builtins
import app.caboose.agent.SearchWhere
import app.caboose.data.Memory
import app.caboose.data.ModelJob
import app.caboose.net.Decide
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Collections

/** 3-step merchant resolution, PII-free web query guard, delicate lock, and MockWebServer verification. */
class MerchantLookupTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val doc = json.parseToJsonElement(javaClass.classLoader!!.getResource("merchant-lookup.json")!!.readText()).jsonObject
    private val today = LocalDate.parse("2026-12-30")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    @Test fun `webQuery strips amounts, IBANs, invoice ids, emails, and urls`() {
        for (o in doc.getValue("unsafeQueries").jsonArray.map { it.jsonObject }) {
            val cleaned = MerchantLookup.webQuery(o.str("raw"))
            assertEquals(o.str("raw"), o.str("expectSafe"), cleaned)
            if (cleaned.isNotEmpty()) assertTrue(cleaned, MerchantLookup.isSafeWebQuery(cleaned))
        }
        assertFalse(MerchantLookup.isSafeWebQuery("Korsak 170.00"))
        assertFalse(MerchantLookup.isSafeWebQuery("Korsak DE89370400440532013000"))
        assertFalse(MerchantLookup.isSafeWebQuery("billing@korsak.example"))
    }

    @Test fun `local sources stop before web lookup`() = runBlocking {
        var webCalls = 0
        val stubJudge: suspend (String, List<String>) -> MerchantLookup.JudgeResult? = { _, texts ->
            val joined = texts.joinToString(" ").lowercase()
            when {
                "cloud hosting" in joined || "domain renewal" in joined -> MerchantLookup.JudgeResult(BillCategories.SOFTWARE_CLOUD, 0.85)
                "landlord rent" in joined -> MerchantLookup.JudgeResult(BillCategories.POWER_RENT, 0.85)
                else -> null
            }
        }
        for (o in doc.getValue("localCases").jsonArray.map { it.jsonObject }) {
            val c = BillCases.case(1, FolderBill.Info(o.str("payee"), "29.00", "EUR", section = BillSections.SUBSCRIPTIONS), null, today)
            val evidence = MerchantLookup.LocalEvidence(
                memories = listOfNotNull(o.str("memory").ifEmpty { null }),
                orderTexts = listOfNotNull(o.str("order").ifEmpty { null }),
                peopleTexts = listOfNotNull(o.str("person").ifEmpty { null }),
            )
            val got = MerchantLookup.resolve(
                target = c,
                overrides = emptyMap(),
                cache = emptyMap(),
                local = evidence,
                autoLookupEnabled = true,
                countryCode = "DE",
                search = { _, _ -> webCalls++; emptyList() },
                judgeLocal = stubJudge,
            )
            assertTrue(o.str("id"), got is MerchantLookup.Outcome.Found)
            val found = got as MerchantLookup.Outcome.Found
            assertEquals(o.str("id"), o.str("expectCategory"), found.key)
            assertEquals(o.str("id"), o.str("expectSource"), found.source)
            assertFalse(found.usedWeb)
        }
        assertEquals("local matches must never hit the web", 0, webCalls)
    }

    @Test fun `default judge never guesses from word lists when no decision model answers`() = runBlocking {
        val target = BillCases.case(1, FolderBill.Info("Korsak Systems", "29.00", "EUR", section = BillSections.SUBSCRIPTIONS), null, today)
        val got = MerchantLookup.resolve(
            target = target,
            overrides = emptyMap(),
            cache = emptyMap(),
            local = MerchantLookup.LocalEvidence(memories = listOf("Korsak Systems cloud hosting and domains")),
            autoLookupEnabled = true,
            countryCode = "DE",
            search = { _, _ -> listOf(Builtins.Hit("Korsak Systems", "https://korsak.example", "Cloud hosting software")) },
        )
        assertEquals(MerchantLookup.Outcome.Unsure, got)
    }

    @Test fun `delicate and medical merchants never leave the phone even on manual tap`() = runBlocking {
        var webCalls = 0
        val medical = BillCases.case(1, FolderBill.Info("Praxis Dr. Muster", "84.00", "EUR", section = BillSections.MEDICAL), null, today)
        val doctor = BillCases.case(2, FolderBill.Info("Dr. Muster", "84.00", "EUR", section = BillSections.ONE_OFF), null, today)
        val physio = BillCases.case(3, FolderBill.Info("Physiotherapie Nord", "65.00", "EUR", section = BillSections.ONE_OFF), null, today)
        val delicate = BillCases.case(4, FolderBill.Info("St. Anna Church", "20.00", "EUR", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(delicate = true)), null, today)
        for (c in listOf(medical, doctor, physio, delicate)) {
            val got = MerchantLookup.resolve(
                target = c,
                overrides = emptyMap(),
                cache = emptyMap(),
                local = MerchantLookup.LocalEvidence(),
                autoLookupEnabled = true,
                userTapped = true,
                countryCode = "DE",
                search = { _, _ -> webCalls++; emptyList() },
                judgeWeb = { _, _ -> MerchantLookup.JudgeResult(BillCategories.ONE_OFF, 0.99) },
            )
            assertEquals(c.name, MerchantLookup.Outcome.DelicateBlocked, got)
        }
        assertEquals(0, webCalls)
    }

    @Test fun `web lookup uses real Decide model, sends only bare merchant name and country, and caches`() = runBlocking {
        val seenPaths = Collections.synchronizedList(mutableListOf<String>())
        val http = OkHttpClient()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    seenPaths += path
                    val body = if (path == ModelJob.Decisions.path) {
                        """{"answers":{"answer":{"probabilities":{"software_cloud":0.86,"phone_internet":0.05,"none":0.09}}}}"""
                    } else {
                        """{"ok":true}"""
                    }
                    return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
                }
            }
            val decide = Decide(server.url("/").toString().trimEnd('/'), "", "decide-test")
            val target = BillCases.case(
                1,
                FolderBill.Info(
                    payee = "Korsak Systems",
                    amount = "170.00",
                    currency = "EUR",
                    account = "DE89370400440532013000",
                    number = "INV-2026-99",
                    billedTo = "Birkenallee 18",
                    section = BillSections.SUBSCRIPTIONS,
                ),
                null,
                today,
            )
            val got = MerchantLookup.resolve(
                target = target,
                overrides = emptyMap(),
                cache = emptyMap(),
                local = MerchantLookup.LocalEvidence(),
                autoLookupEnabled = true,
                countryCode = "DE",
                search = { q, w ->
                    val encoded = URLEncoder.encode(q, "UTF-8")
                    http.newCall(Request.Builder().url(server.url("/search?q=$encoded&cc=${w.country}")).build()).execute().use { }
                    listOf(Builtins.Hit("Korsak Systems", "https://korsak.example", "Cloud hosting and software platform", service = "mock"))
                },
                judgeLocal = { m, t -> MerchantLookup.judgeWithModel(decide, m, t) },
                judgeWeb = { m, s -> MerchantLookup.judgeWithModel(decide, m, s) },
            )
            assertTrue(got is MerchantLookup.Outcome.Found)
            val found = got as MerchantLookup.Outcome.Found
            assertEquals(BillCategories.SOFTWARE_CLOUD, found.key)
            assertEquals(BillCategories.SRC_WEB, found.source)
            assertTrue(found.usedWeb)
            val searchPaths = seenPaths.filter { it.startsWith("/search?") }
            assertEquals(1, searchPaths.size)
            val path = searchPaths.single()
            assertTrue(path.contains("q=Korsak+Systems"))
            assertTrue(path.contains("cc=DE"))
            assertFalse(path.contains("170"))
            assertFalse(path.contains("DE89"))
            assertFalse(path.contains("INV-2026-99"))
            assertFalse(path.contains("Birkenallee"))

            val cache = mapOf("korsaksystems" to BillCategories.CachedCategory(found.key, found.source, found.confidence, 1L))
            val second = BillCases.case(2, FolderBill.Info("Korsak Systems Ltd.", "170.00", "EUR", section = BillSections.SUBSCRIPTIONS), null, today)
            val cachedOutcome = MerchantLookup.resolve(
                target = second,
                overrides = emptyMap(),
                cache = cache,
                local = MerchantLookup.LocalEvidence(),
                autoLookupEnabled = true,
                countryCode = "DE",
                search = { _, _ -> seenPaths += "/search?unexpected"; emptyList() },
            )
            assertEquals(found, cachedOutcome)
            assertEquals("cache hit must not re-query", 1, seenPaths.count { it.startsWith("/search?") })
            assertEquals("decide endpoint must be called once", 1, seenPaths.count { it == ModelJob.Decisions.path })
        }
    }

    @Test fun `negative cache runs local sources first and webSearchEnabled false blocks web`() = runBlocking {
        var webCalls = 0
        val target = BillCases.case(1, FolderBill.Info("Korsak Systems", "29.00", "EUR", section = BillSections.SUBSCRIPTIONS), null, today)
        val negative = mapOf("korsaksystems" to BillCategories.CachedCategory(BillCategories.UNCATEGORISED, BillCategories.SRC_NONE, 0.0, 1L))
        val localHit = MerchantLookup.resolve(
            target = target,
            overrides = emptyMap(),
            cache = negative,
            local = MerchantLookup.LocalEvidence(orderTexts = listOf("Korsak Systems cloud plan")),
            autoLookupEnabled = true,
            search = { _, _ -> webCalls++; emptyList() },
            judgeLocal = { _, _ -> MerchantLookup.JudgeResult(BillCategories.SOFTWARE_CLOUD, 0.8) },
        )
        assertEquals(MerchantLookup.Outcome.Found(BillCategories.SOFTWARE_CLOUD, BillCategories.SRC_ORDERS, 0.8, usedWeb = false), localHit)
        assertEquals(0, webCalls)

        val blocked = MerchantLookup.resolve(
            target = target,
            overrides = emptyMap(),
            cache = emptyMap(),
            local = MerchantLookup.LocalEvidence(),
            autoLookupEnabled = true,
            webSearchEnabled = false,
            search = { _, _ -> webCalls++; emptyList() },
            judgeWeb = { _, _ -> MerchantLookup.JudgeResult(BillCategories.SOFTWARE_CLOUD, 0.9) },
        )
        assertEquals(MerchantLookup.Outcome.Unsure, blocked)
        assertEquals(0, webCalls)
    }

    @Test fun `localMemories respects aboutOff and never flags and mentionsMerchant uses token boundaries`() {
        val memories = listOf(
            Memory(text = "Korsak Systems cloud", createdAt = 1L, never = false),
            Memory(text = "Secret never memory", createdAt = 2L, never = true),
        )
        assertEquals(emptyList<String>(), MerchantLookup.localMemories(memories, aboutOff = true))
        assertEquals(listOf("Korsak Systems cloud"), MerchantLookup.localMemories(memories, aboutOff = false))

        assertTrue(MerchantLookup.mentionsMerchant("I use Korsak Systems for hosting", "Korsak Systems Ltd."))
        assertFalse(MerchantLookup.mentionsMerchant("Mykorsaksystems invoice", "Korsak Systems"))
        assertFalse(MerchantLookup.mentionsMerchant("Surnameyardage shop", "Nameyard"))
        assertFalse(MerchantLookup.mentionsMerchant("Main street mail", "AI"))
    }

    @Test fun `offline or low confidence web lookup stays Uncategorised`() = runBlocking {
        val target = BillCases.case(1, FolderBill.Info("Mystery Co", "12.00", "EUR", section = BillSections.SUBSCRIPTIONS), null, today)
        val offline = MerchantLookup.resolve(
            target = target,
            overrides = emptyMap(),
            cache = emptyMap(),
            local = MerchantLookup.LocalEvidence(),
            autoLookupEnabled = true,
            search = { _, _ -> throw java.io.IOException("offline") },
        )
        assertEquals(MerchantLookup.Outcome.OfflineOrRefused, offline)

        val low = MerchantLookup.resolve(
            target = target,
            overrides = emptyMap(),
            cache = emptyMap(),
            local = MerchantLookup.LocalEvidence(),
            autoLookupEnabled = true,
            search = { _, _ -> listOf(Builtins.Hit("Mystery Co", "https://mystery.example", "Software")) },
            judgeWeb = { _, _ -> MerchantLookup.JudgeResult(BillCategories.SOFTWARE_CLOUD, 0.65) },
        )
        assertEquals(MerchantLookup.Outcome.Unsure, low)
    }
}
