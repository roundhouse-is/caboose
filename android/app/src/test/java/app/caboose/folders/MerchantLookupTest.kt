package app.caboose.folders

import app.caboose.MockWebServer
import app.caboose.agent.Builtins
import app.caboose.agent.SearchWhere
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
            )
            assertTrue(o.str("id"), got is MerchantLookup.Outcome.Found)
            val found = got as MerchantLookup.Outcome.Found
            assertEquals(o.str("id"), o.str("expectCategory"), found.key)
            assertEquals(o.str("id"), o.str("expectSource"), found.source)
            assertFalse(found.usedWeb)
        }
        assertEquals("local matches must never hit the web", 0, webCalls)
    }

    @Test fun `delicate and medical merchants never leave the phone even on manual tap`() = runBlocking {
        var webCalls = 0
        val medical = BillCases.case(1, FolderBill.Info("Praxis Dr. Muster", "84.00", "EUR", section = BillSections.MEDICAL), null, today)
        val delicate = BillCases.case(2, FolderBill.Info("St. Anna Church", "20.00", "EUR", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(delicate = true)), null, today)
        for (c in listOf(medical, delicate)) {
            val got = MerchantLookup.resolve(
                target = c,
                overrides = emptyMap(),
                cache = emptyMap(),
                local = MerchantLookup.LocalEvidence(),
                autoLookupEnabled = true,
                userTapped = true,
                countryCode = "DE",
                search = { _, _ -> webCalls++; emptyList() },
            )
            assertEquals(MerchantLookup.Outcome.DelicateBlocked, got)
        }
        assertEquals(0, webCalls)
    }

    @Test fun `web lookup sends only bare merchant name and country code to MockWebServer and caches`() = runBlocking {
        val seenPaths = Collections.synchronizedList(mutableListOf<String>())
        val http = OkHttpClient()
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    seenPaths += request.path.orEmpty()
                    return MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("""{"ok":true}""")
                }
            }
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
            )
            assertTrue(got is MerchantLookup.Outcome.Found)
            val found = got as MerchantLookup.Outcome.Found
            assertEquals(BillCategories.SOFTWARE_CLOUD, found.key)
            assertEquals(BillCategories.SRC_WEB, found.source)
            assertTrue(found.usedWeb)
            assertEquals(1, seenPaths.size)
            val path = seenPaths.single()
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
                search = { _, _ -> seenPaths += "unexpected"; emptyList() },
            )
            assertEquals(found, cachedOutcome)
            assertEquals("cache hit must not re-query", 1, seenPaths.size)
        }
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
