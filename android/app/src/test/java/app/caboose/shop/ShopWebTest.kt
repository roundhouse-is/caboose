package app.caboose.shop

import app.caboose.MockWebServer
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.jsonObject

class ShopWebTest {
    private class FakeStore : ShopStore {
        val robots = HashMap<String, ShopRobots>()
        val watches = HashMap<Long, ShopWatch>()
        val prices = ArrayList<ShopPrice>()
        val dealList = ArrayList<ShopDeal>()
        override suspend fun robots(host: String): ShopRobots? = robots[host]
        override suspend fun putRobots(r: ShopRobots) { robots[r.host] = r }
        override suspend fun prices(watchId: Long): List<ShopPrice> = prices.filter { it.watchId == watchId }
        override suspend fun addPrice(p: ShopPrice): Long { prices += p; return p.id.takeIf { it > 0 } ?: (prices.size.toLong()) }
        override suspend fun updateWatch(w: ShopWatch) { watches[w.id] = w }
        override suspend fun deals(watchId: Long): List<ShopDeal> = dealList.filter { it.watchId == watchId }
        override suspend fun addDeal(d: ShopDeal): Long { dealList += d; return dealList.size.toLong() }
        override suspend fun markDealsGone(watchId: Long, cents: Long) { dealList.filter { it.watchId == watchId && it.cents < cents && !it.gone }.forEach { dealList[dealList.indexOf(it)] = it.copy(gone = true) } }
    }

    private fun html() = """<script type="application/ld+json">{"@type":"Product","name":"Tern NV2 2 TB","offers":{"@type":"Offer","price":"104.90","priceCurrency":"EUR"}}</script>"""

    private fun watch(url: String) = ShopWatch(id = 1, folderId = 1, url = url, host = java.net.URI(url).host, title = "Tern NV2 2 TB", createdAt = 1000, checkedAt = 0)

    @Test fun aSecondCheckSendsIfNoneMatchAnd304AddsSameRowWithoutReading() = runBlocking {
        val store = FakeStore()
        MockWebServer().use { server ->
            val url = server.url("/p/tern").toString()
            store.watches[1] = watch(url)
            server.enqueue(MockResponse().setResponseCode(404)) // robots
            server.enqueue(MockResponse().setResponseCode(200).setHeader("ETag", "\"v1\"").setHeader("Content-Type", "text/html").setBody(html()))
            val first = ShopCheck.check(store, store.watches.getValue(1), 1_000_000L)
            assertEquals("\"v1\"", first.etag)
            assertEquals(listOf(ShopPrice.PAGE), store.prices.map { it.source })
            server.takeRequest(); server.takeRequest()

            server.enqueue(MockResponse().setResponseCode(304))
            ShopCheck.check(store, first, 2_000_000L)
            val second = server.takeRequest()
            assertEquals("/p/tern", second.path)
            assertEquals("\"v1\"", second.getHeader("If-None-Match"))
            assertEquals(listOf(ShopPrice.PAGE, ShopPrice.SAME), store.prices.map { it.source })
            assertEquals(2, store.prices.size)
            assertEquals(store.prices[0].cents, store.prices[1].cents)
        }
    }

    @Test fun robotsIsFetchedOnceADayPerHost() = runBlocking {
        val store = FakeStore()
        MockWebServer().use { server ->
            val url = server.url("/p/tern").toString()
            store.watches[1] = watch(url)
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody(html()))
            val first = ShopCheck.check(store, store.watches.getValue(1), 1_000_000L)
            server.takeRequest(); server.takeRequest()
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody(html()))
            ShopCheck.check(store, first, 2_000_000L)
            val third = server.takeRequest()
            assertEquals("/p/tern", third.path)
            assertNull(server.takeRequest(100, java.util.concurrent.TimeUnit.MILLISECONDS))
        }
    }

    @Test fun a503RobotsMeansNotNow() = runBlocking {
        val store = FakeStore()
        MockWebServer().use { server ->
            val url = server.url("/p/tern").toString()
            store.watches[1] = watch(url)
            server.enqueue(MockResponse().setResponseCode(503))
            val got = ShopCheck.check(store, store.watches.getValue(1), 1_000_000L)
            assertEquals(ShopWatch.ROBOTS, got.fault)
            assertTrue(store.prices.isEmpty())
            assertEquals("/robots.txt", server.takeRequest().path)
            assertNull(server.takeRequest(100, java.util.concurrent.TimeUnit.MILLISECONDS))
        }
    }

    @Test fun a304NeverCallsPageReadAndAModelReadIsKeptOnce() = runBlocking {
        val store = FakeStore()
        MockWebServer().use { server ->
            val url = server.url("/p/tern").toString()
            store.watches[1] = watch(url)
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setResponseCode(200).setHeader("ETag", "\"m1\"").setHeader("Content-Type", "text/html").setBody("<html><body>Tern NV2 2 TB\nPrice: 104.90 EUR</body></html>"))
            var reads = 0
            val first = ShopCheck.check(store, store.watches.getValue(1), 1_000_000L) { text ->
                reads++
                PageRead.accept(text, kotlinx.serialization.json.Json.parseToJsonElement("""{"title":"Tern NV2 2 TB","price":"104.90","currency":"EUR","delivery":"","list":"","stated30":"","stated30words":"","pieces":0,"unit":""}""").jsonObject)
            }
            assertEquals(1, reads)
            assertEquals(listOf(ShopPrice.MODEL), store.prices.map { it.source })
            server.takeRequest(); server.takeRequest()
            server.enqueue(MockResponse().setResponseCode(304))
            val second = ShopCheck.check(store, first, 2_000_000L) { reads++; error("must not read on 304") }
            assertEquals("a 304 never calls PageRead", 1, reads)
            assertEquals(listOf(ShopPrice.MODEL, ShopPrice.SAME), store.prices.map { it.source })
        }
    }

    @Test fun aNameSearchReadsAtMostFivePagesAndNoneOnTheClosedList() = runBlocking {
        val store = FakeStore()
        MockWebServer().use { server ->
            val base = server.url("/").toString().trimEnd('/')
            val page = """<script type="application/ld+json">{"@type":"Product","offers":{"@type":"Offer","price":"99.00","priceCurrency":"EUR"}}</script>"""
            server.enqueue(MockResponse().setResponseCode(404))
            repeat(7) { server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody(page)) }
            val hits = listOf(app.caboose.agent.Builtins.Hit("Tern", "https://www.amazon.de/dp/x", "")) + (1..7).map { app.caboose.agent.Builtins.Hit("Tern NV2 2 TB", "$base/p$it", "") }
            val reads = ArrayList<String>()
            val draft = ShopNameSearch.run("Tern NV2 2 TB", hits, read = { u -> reads += u; ShopWatchDraft.fetchPage(store, u, 1_000_000L) { null } }, score = { 0.9 })
            assertTrue("closed host is never read", reads.none { "amazon" in it })
            assertEquals("at most 5 pages", 5, reads.size)
            val paths = ArrayList<String>()
            while (true) { val r = server.takeRequest(50, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break; paths += r.path.orEmpty() }
            assertEquals(1, paths.count { it == "/robots.txt" })
            assertEquals(5, paths.count { it.startsWith("/p") })
            assertFalse("/p6" in paths)
            assertEquals(1, draft.picks.size)
        }
    }
}
