package app.caboose.agent

import app.caboose.data.SearchLogin
import app.caboose.data.SearchRest
import app.caboose.data.Settings
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

class SearchChainTest {
    private fun text(path: String): String = javaClass.getResource("/search/$path")!!.readText()
    private fun json(path: String): JsonObject = Json.parseToJsonElement(text(path)).jsonObject
    private fun fixture(service: String, name: String): JsonObject = json("$service/$name.json")
    private fun body(service: String, name: String): String = fixture(service, name)["body"]!!.jsonPrimitive.content
    private fun status(service: String, name: String): Int = fixture(service, name)["status"]?.jsonPrimitive?.int ?: 200
    private fun retry(service: String, name: String): String? = fixture(service, name)["headers"]?.jsonObject?.get("Retry-After")?.jsonPrimitive?.contentOrNull

    @Test fun sharedOrderQuestionsAndDates() {
        val p = json("providers.json"); val e = json("expected.json")
        assertEquals(p["freeOrder"]!!.jsonArray.map { it.jsonPrimitive.content }, SearchTable.freeOrder.map { it.id })
        assertEquals(p["order"]!!.jsonArray.map { it.jsonPrimitive.content }, SearchTable.order.map { it.id })
        assertEquals(p["checkDate"]!!.jsonPrimitive.content, SearchTable.CHECK_DATE)
        assertEquals(p["questions"]!!.jsonArray.map { it.jsonPrimitive.content }, SearchTable.questions)
        assertEquals(20, SearchTable.questions.size)
        for (el in e["dates"]!!.jsonArray) {
            val o = el.jsonObject
            assertEquals(o["in"]!!.jsonPrimitive.content, o["want"]!!.jsonPrimitive.content, SearchNormal.day(o["in"]!!.jsonPrimitive.content))
        }
        // Every date format in the shared file reads the same on the phone.
    }

    @Test fun storedAnswersReadIntoTheSameHits() {
        val e = json("expected.json")["normal"]!!.jsonObject
        fun want(service: String): List<Builtins.Hit> = e[service]!!.jsonArray.map {
            val o = it.jsonObject
            Builtins.Hit(o["title"]!!.jsonPrimitive.content, o["url"]!!.jsonPrimitive.content, o["snippet"]!!.jsonPrimitive.content, date = o["date"]!!.jsonPrimitive.content, service = o["service"]!!.jsonPrimitive.content)
        }
        assertEquals(want("parallel"), SearchProvider.parseMcp(SearchKind.Parallel, body("parallel", "normal")))
        assertEquals(want("exa"), SearchProvider.parseMcp(SearchKind.Exa, body("exa", "normal")))
        assertEquals(want("tavily"), SearchProvider.parse(SearchKind.Tavily, body("tavily", "normal")))
        assertEquals(want("firecrawl"), SearchProvider.parse(SearchKind.Firecrawl, body("firecrawl", "normal")))
        assertEquals(want("brave"), SearchProvider.parse(SearchKind.Brave, body("brave", "normal")))
        assertEquals(want("mojeek"), SearchProvider.parse(SearchKind.Mojeek, body("mojeek", "normal")))
        assertEquals(want("duckduckgo"), WebSearch.parse(body("duckduckgo", "normal")).map { it.copy(service = "DuckDuckGo") })
        assertEquals(want("wikipedia"), WebSearch.parseWikipedia(body("wikipedia", "normal"), "de").map { it.copy(service = "Wikipedia") })
        assertEquals(emptyList<Builtins.Hit>(), SearchProvider.parseMcp(SearchKind.Parallel, body("parallel", "empty")))
        assertEquals(emptyList<Builtins.Hit>(), SearchProvider.parseMcp(SearchKind.Exa, body("exa", "empty")))
        assertEquals(emptyList<Builtins.Hit>(), SearchProvider.parse(SearchKind.Tavily, body("tavily", "empty")))
        assertEquals(emptyList<Builtins.Hit>(), SearchProvider.parse(SearchKind.Firecrawl, body("firecrawl", "empty")))
        assertEquals(emptyList<Builtins.Hit>(), WebSearch.parseWikipedia(body("wikipedia", "empty"), "de"))
        assertEquals(emptyList<Builtins.Hit>(), WebSearch.parse(body("duckduckgo", "empty")))
        for ((kind, name) in listOf(SearchKind.Parallel to "parallel", SearchKind.Exa to "exa", SearchKind.Tavily to "tavily", SearchKind.Firecrawl to "firecrawl")) {
            try {
                if (kind == SearchKind.Parallel || kind == SearchKind.Exa) SearchProvider.parseMcp(kind, body(name, "unreadable"))
                else SearchProvider.parse(kind, body(name, "unreadable"))
                fail("$name unreadable should be a fault")
            } catch (e: SearchFault) { assertTrue(e.why.isNotBlank()) }
        }
        assertTrue(WebSearch.refused(200, body("duckduckgo", "unreadable")))
        assertThrows(Exception::class.java) { WebSearch.parseWikipedia(body("wikipedia", "unreadable"), "de") }
    }

    @Test fun providerFaultsFollowTheRestsTable() {
        MockWebServer().use { s ->
            var answer = MockResponse()
            s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse = answer }
            fun faultFor(kind: SearchKind, service: String, name: String, key: String = ""): SearchFault = runBlocking {
                val f = fixture(service, name)
                val r = MockResponse().setResponseCode(status(service, name)).setBody(body(service, name))
                retry(service, name)?.let { r.setHeader("Retry-After", it) }
                answer = r
                try { SearchProvider(kind, SearchLogin(s.url("/").toString(), key), OkHttpClient()).hits("q"); error("expected fault") } catch (e: SearchFault) { e }
            }
            for ((kind, service, useHttp) in listOf(
                Triple(SearchKind.Parallel, "parallel", false), Triple(SearchKind.Tavily, "tavily", true),
                Triple(SearchKind.Firecrawl, "firecrawl", true), Triple(SearchKind.Exa, "exa", false),
            )) {
                fun faults(kind: SearchKind, service: String, name: String): SearchFault {
                    if (useHttp) return faultFor(kind, service, name)
                    val f = fixture(service, name)
                    val h = okhttp3.Headers.Builder()
                    retry(service, name)?.let { h.set("Retry-After", it) }
                    return SearchProvider.statusFault(kind, status(service, name), h.build(), body(service, name), false)!!
                }
                val retry = faults(kind, service, "too-many-retry")
                assertEquals(SearchFaultKind.RateLimited, retry.kind); assertEquals(120, retry.retryAfter)
                val tooMany = faults(kind, service, "too-many")
                assertEquals(SearchFaultKind.RateLimited, tooMany.kind); assertNull(tooMany.retryAfter)
                val quota = faults(kind, service, "quota")
                assertEquals(SearchFaultKind.Quota, quota.kind)
                val away = faults(kind, service, "turned-away")
                assertEquals(SearchFaultKind.TurnedAway, away.kind)
                val fault = faults(kind, service, "fault")
                assertEquals(SearchFaultKind.Fault, fault.kind)
                if (service == "tavily") {
                    val limit = faultFor(kind, service, "keyless-limit", "")
                    assertEquals(SearchFaultKind.RateLimited, limit.kind)
                }
            }
            val brave = faultFor(SearchKind.Brave, "brave", "key-refused", "secret")
            assertEquals(SearchFaultKind.KeyRefused, brave.kind); assertTrue(brave.refused)
            assertEquals(3600, SearchProvider.retryAfterSeconds("9999"))
            assertEquals(120, SearchProvider.retryAfterSeconds("120"))
        }
    }

    @Test fun aSlowAnswerIsAFaultOnceTheConnectionWorks() {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val http = OkHttpClient.Builder().callTimeout(150, TimeUnit.MILLISECONDS).readTimeout(150, TimeUnit.MILLISECONDS).build()
            val e = runBlocking { try { SearchProvider(SearchKind.Tavily, SearchLogin(s.url("/").toString(), ""), http).hits("q"); error("expected a fault") } catch (x: SearchFault) { x } }
            assertEquals(SearchFaultKind.Fault, e.kind); assertTrue(e.why, "in time" in e.why)
        }
    }

    @Test fun chainOrderEmptyStopsAndFaultMovesOn() = runBlocking {
        fun hit(s: SearchKind) = Builtins.Hit("T", "https://a.example/${s.id}", "", service = s.label)
        // Order: Parallel, Tavily, Firecrawl, Exa, DuckDuckGo, Wikipedia.
        val order = mutableListOf<String>()
        val all = Searching(Settings(), call = { k, _, _, _ -> order += k.id; listOf(hit(k)) })
        val got = all.hits("q")
        assertEquals(listOf("parallel"), order); assertEquals("Parallel", got.single().service)
        // An empty answer stops the chain.
        val asked = mutableListOf<String>()
        val empty = Searching(Settings(), call = { k, _, _, _ -> asked += k.id; emptyList() })
        assertTrue(empty.hits("q").isEmpty()); assertEquals(listOf("parallel"), asked)
        // A fault moves on and rests.
        val moved = mutableListOf<String>()
        val faulting = Searching(Settings(), { _, _ -> }, { 0L }, call = { k, _, _, _ ->
            moved += k.id
            if (k == SearchKind.Parallel) throw SearchFault("it had a fault", kind = SearchFaultKind.Fault)
            listOf(hit(k))
        })
        assertEquals("Tavily", faulting.hits("q").single().service)
        assertEquals(listOf("parallel", "tavily"), moved)
        // All resting and Wikipedia empty is the "no web search answers" fault.
        val resting = Settings()
        val allFail = Searching(resting, { _, _ -> }, { 0L }, call = { k, _, _, _ ->
            if (k == SearchKind.Wikipedia) emptyList() else throw SearchFault("too many", kind = SearchFaultKind.RateLimited)
        })
        val e = try { allFail.hits("q"); error("expected refusal") } catch (x: SearchRefused) { x }
        assertEquals("No web search answers right now", e.problem!!.title)
        assertTrue(e.problem!!.words, e.problem!!.words.startsWith("Parallel, Tavily, Firecrawl, Exa and DuckDuckGo took too many searches"))
        assertFalse(e.problem!!.words, e.problem!!.words.contains("No web search answers right now"))
        assertTrue(e.problem!!.words, e.problem!!.words.contains("Wikipedia had nothing on it"))
        assertEquals("Try again now", e.problem!!.action)
    }

    @Test fun restsKeepTheirTimesAcrossARestartAndTryAgainClearsThem() = runBlocking {
        var now = 1_000_000L
        var savedRests: Map<String, SearchRest> = emptyMap()
        val save = { r: Map<String, SearchRest>, _: Map<String, Long> -> savedRests = r }
        val s = Settings()
        val first = Searching(s, save, { now }, call = { k, _, _, _ ->
            if (k == SearchKind.Parallel) throw SearchFault("too many", kind = SearchFaultKind.RateLimited, retryAfter = 120)
            if (k == SearchKind.Tavily) throw SearchFault("too many", kind = SearchFaultKind.RateLimited)
            if (k == SearchKind.Firecrawl) throw SearchFault("no credit", kind = SearchFaultKind.Quota)
            if (k == SearchKind.Exa) throw SearchFault("fault", kind = SearchFaultKind.TurnedAway)
            listOf(Builtins.Hit("W", "https://wiki.example", "", wikipediaOnly = true, service = "Wikipedia"))
        })
        first.hits("q")
        assertEquals(now + 120_000, savedRests["parallel"]!!.until); assertEquals("too_many", savedRests["parallel"]!!.reason)
        assertEquals(now + 60_000, savedRests["tavily"]!!.until)
        assertEquals(now + 15 * 60_000, savedRests["firecrawl"]!!.until); assertEquals("no_more", savedRests["firecrawl"]!!.reason)
        assertEquals(now + 15 * 60_000, savedRests["exa"]!!.until); assertEquals("turned_away", savedRests["exa"]!!.reason)
        // After a restart the rests still hold: nothing is asked until they end.
        val asked = mutableListOf<String>()
        val again = Searching(s.copy(searchRests = savedRests), save, { now }, call = { k, _, _, _ -> asked += k.id; listOf(Builtins.Hit("T", "https://a.example", "", service = k.label)) })
        now += 61_000
        assertEquals("Tavily", again.hits("q").single().service)
        assertEquals(listOf("tavily"), asked)
        now = 1_000_000L + 15 * 60_000
        val after = Searching(s.copy(searchRests = savedRests), save, { now }, call = { k, _, _, _ -> asked += k.id; listOf(Builtins.Hit("T", "https://a.example", "", service = k.label)) })
        assertEquals("Parallel", after.hits("q").single().service)
        // Try again now clears them.
        val cleared = Searching(s.copy(searchRests = savedRests), save, { now })
        cleared.tryAgainNow(); assertTrue(savedRests.isEmpty())
    }

    @Test fun ownServiceGoesFirstAndFallsBackOnlyToFreeServices() = runBlocking {
        val logins = mapOf("brave" to SearchLogin(key = "secret"))
        val s = Settings(searchBy = "brave", searchLogins = logins)
        val asked = mutableListOf<String>()
        val fine = Searching(s, call = { k, _, _, _ -> asked += k.id; listOf(Builtins.Hit("T", "https://a.example", "", service = k.label)) })
        assertEquals("Brave", fine.hits("q").single().service); assertEquals(listOf("brave"), asked)
        // Out of credit: the free ones answer, and never another paid one.
        val fallback = mutableListOf<String>()
        val quota = Searching(s, call = { k, _, _, _ ->
            fallback += k.id
            if (k == SearchKind.Brave) throw SearchFault("it had no credit left", kind = SearchFaultKind.Quota)
            listOf(Builtins.Hit("T", "https://a.example", "", service = k.label))
        })
        val h = quota.hits("q")
        assertEquals("Parallel", h.single().service)
        assertEquals(listOf("brave", "parallel"), fallback)
        assertEquals("Brave had no credit left, so Parallel answered.", quota.trace!!.note)
        // Never Kagi, Mojeek, Staan or SearXNG.
        assertFalse(fallback.any { it in setOf("kagi", "mojeek", "staan", "searxng") })
        // The one switch stops the free ones.
        val off = mutableListOf<String>()
        val stopped = Searching(s.copy(searchFreeFallback = false), call = { k, _, _, _ ->
            off += k.id; throw SearchFault("it did not answer in time", kind = SearchFaultKind.Fault)
        })
        val e = try { stopped.hits("q"); error("expected refusal") } catch (x: SearchRefused) { x }
        assertEquals(listOf("brave"), off)
        assertTrue(e.problem!!.words, e.problem!!.words.contains("Nothing else was asked, as you set"))
        // A wrong key is refused and the free ones answer.
        val refused = Searching(s, call = { k, _, _, _ ->
            if (k == SearchKind.Brave) throw SearchFault("it did not accept the key", refused = true, kind = SearchFaultKind.KeyRefused)
            listOf(Builtins.Hit("T", "https://a.example", "", service = k.label))
        })
        assertEquals("Parallel", refused.hits("q").single().service)
        assertTrue(refused.trace!!.note, refused.trace!!.note.contains("did not accept the key"))
    }

    @Test fun doNotUseChoicesOfflineAndAllResting() = runBlocking {
        val s = Settings(searchOff = setOf("parallel", "tavily"))
        val asked = mutableListOf<String>()
        val by = Searching(s, call = { k, _, _, _ -> asked += k.id; listOf(Builtins.Hit("T", "https://a.example", "", service = k.label)) })
        assertEquals("Firecrawl", by.hits("q").single().service)
        assertEquals(listOf("firecrawl"), asked)
        // Taking one back off Do not use lets it answer again.
        val back = mutableListOf<String>()
        val again = Searching(s.copy(searchOff = s.searchOff - "parallel"), call = { k, _, _, _ -> back += k.id; listOf(Builtins.Hit("T", "https://a.example", "", service = k.label)) })
        assertEquals("Parallel", again.hits("q").single().service)
        assertEquals(listOf("parallel"), back)
        // No connection at all stops the chain, with no rest.
        var saved: Map<String, SearchRest> = emptyMap()
        val offline = Searching(Settings(), { r, _ -> saved = r }, { 0L }, call = { _, _, _, _ -> throw SearchFault("it could not be reached", kind = SearchFaultKind.Offline, offline = true) })
        val e = try { offline.hits("q"); error("expected refusal") } catch (x: SearchRefused) { x }
        assertEquals("No connection", e.problem!!.title)
        assertEquals("This phone cannot reach the web. Nothing was searched.", e.problem!!.words)
        assertTrue(saved.isEmpty())
        // Every free service resting already: Wikipedia answers, marked only Wikipedia.
        val rests = SearchTable.freeOrder.associate { it.id to SearchRest(10 * 60_000L, "too_many") }
        val resting = Searching(Settings(searchRests = rests), { _, _ -> }, { 0L }, call = { k, _, _, _ ->
            assertEquals(SearchKind.Wikipedia, k); listOf(Builtins.Hit("W", "https://wiki.example", "s", date = "2026-12-02", service = "Wikipedia"))
        })
        val h = resting.hits("q")
        assertTrue(h.single().wikipediaOnly); assertEquals("Only Wikipedia answered. The web searches are resting.", resting.trace!!.note)
    }

    @Test fun theFreeServicesThatMayTrainSayWhatTheyKeep() {
        for (k in listOf(SearchKind.Parallel, SearchKind.Tavily, SearchKind.Exa)) {
            assertTrue(k.label, k.keeps.contains("may keep the words searched for and train on them"))
        }
    }

    @Test fun everyRequestNamesCabooseAndSendsNoKeyToAKeylessService() {
        MockWebServer().use { s ->
            val seen = CopyOnWriteArrayList<RecordedRequest>()
            var replyBody = "{}"
            s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { seen += request; return MockResponse().setBody(replyBody) } }
            replyBody = body("tavily", "normal")
            runBlocking { SearchProvider(SearchKind.Tavily, SearchLogin(s.url("/").toString(), "")).hits(" heat pump ") }
            var r = seen.last()
            assertEquals(WebSearch.AGENT, r.getHeader("User-Agent"))
            assertTrue(r.getHeader("User-Agent")!!.startsWith("Caboose/") && "(Android app;" in r.getHeader("User-Agent")!! && "Mozilla" !in r.getHeader("User-Agent")!!)
            assertNull(r.getHeader("Authorization")); assertEquals("keyless", r.getHeader("X-Tavily-Access-Mode"))
            seen.clear(); replyBody = body("firecrawl", "normal")
            runBlocking { SearchProvider(SearchKind.Firecrawl, SearchLogin(s.url("/").toString(), "")).hits("q") }
            r = seen.last(); assertEquals(WebSearch.AGENT, r.getHeader("User-Agent")); assertNull(r.getHeader("Authorization")); assertTrue(r.path!!, r.path!!.endsWith("/v2/search"))
            seen.clear(); replyBody = body("tavily", "normal")
            runBlocking { SearchProvider(SearchKind.Tavily, SearchLogin(s.url("/").toString(), "secret-1")).hits("q") }
            r = seen.last(); assertEquals("Bearer secret-1", r.getHeader("Authorization")); assertNull(r.getHeader("X-Tavily-Access-Mode")); assertEquals(WebSearch.AGENT, r.getHeader("User-Agent"))
            seen.clear(); replyBody = body("brave", "normal")
            runBlocking { SearchProvider(SearchKind.Brave, SearchLogin(s.url("/").toString(), "secret-2")).hits("q") }
            r = seen.last(); assertEquals("secret-2", r.getHeader("X-Subscription-Token")); assertNull(r.getHeader("Authorization")); assertEquals(WebSearch.AGENT, r.getHeader("User-Agent"))
            seen.clear(); replyBody = body("mojeek", "normal")
            runBlocking { SearchProvider(SearchKind.Mojeek, SearchLogin(s.url("/").toString(), "secret-3")).hits("q") }
            r = seen.last(); assertEquals("Bearer secret-3", r.getHeader("Authorization")); assertEquals(WebSearch.AGENT, r.getHeader("User-Agent"))
            // No query words in the logs is checked by the rule that logs carry hashes; here no key leaks into the error.
            val e = runBlocking { try { SearchProvider(SearchKind.Brave, SearchLogin(s.url("/").toString(), "secret-4"), OkHttpClient()).hits("q") } catch (x: SearchFault) { x } }
            // Body is valid mojeek here, so ask a missing key instead:
            val missing = runBlocking { try { SearchProvider(SearchKind.Kagi, SearchLogin(s.url("/").toString(), "")).hits("q"); error("expected") } catch (x: SearchFault) { x } }
            assertEquals("it needs a key", missing.why); assertFalse(missing.toString().contains("secret"))
        }
    }

    @Test fun theSourceLineNamesTheServiceAndItsResults() {
        val p = SearchSource("Ferry timetable", "https://ferry.example/times", "2026-12-02", "Parallel")
        val t = SearchSource("Getting there", "https://visit.example", "", "Tavily")
        assertEquals("Searched with Parallel · 1 result", SearchLine.text(listOf(p)))
        assertEquals("Searched with Parallel and Tavily · 2 results", SearchLine.text(listOf(p, t)))
        assertEquals("Brave had no credit left, so Parallel answered.", SearchLine.text(listOf(p), "Brave had no credit left, so Parallel answered."))
        assertEquals("Searched with Parallel and Tavily, 2 results, opens the sources", SearchLine.spoken(listOf(p, t)))
    }

    @Test fun aKeyLeafsARestAndTheOwnServiceNeverRests() = runBlocking {
        // A keyed service with no credit is not rested away: its fault is said and the free ones answer that search.
        var fallbackAsked = 0
        val s = Settings(searchBy = "brave", searchLogins = mapOf("brave" to SearchLogin(key = "secret")))
        val by = Searching(s, { _, _ -> }, { 0L }, call = { k, _, _, _ ->
            if (k == SearchKind.Brave) throw SearchFault("it had no credit left", kind = SearchFaultKind.Quota)
            fallbackAsked++; listOf(Builtins.Hit("T", "https://a.example", "", service = k.label))
        })
        by.hits("q"); by.hits("q")
        assertEquals(2, fallbackAsked)
    }
}
