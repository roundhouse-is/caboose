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

    @Test fun aNameSearchReadsOnePageOfEachShopAndNoMoreThanTen() = runBlocking {
        val hits = (listOf("shop1") + (1..14).map { "shop$it" }).mapIndexed { i, h -> app.caboose.agent.Builtins.Hit("Tern", "https://$h.example/p$i", "") }
        val reads = java.util.Collections.synchronizedList(ArrayList<String>())
        ShopNameSearch.run("Tern", hits, read = { u -> reads += u; ShopWatchDraft.ReadResult.Fail("noanswer") }, score = { 0.9 })
        assertEquals((1..10).map { "https://shop$it.example/p${if (it == 1) 0 else it}" }.toSet(), reads.toSet())
        assertEquals(10, reads.size)
    }

    @Test fun aPageTurnedAwayIsReadInTheBrowser() = runBlocking {
        // An address that no plain read reaches.
        val url = "http://127.0.0.1:1/p/tern"
        val watch = watch(url); val store = FakeStore()
        val seen = ShopCheck.rendered(store, watch, 5_000L, { null }) { html() }
        assertEquals("", seen.fault)
        assertEquals(listOf(ShopPrice.BROWSER), store.prices.map { it.source })
        assertEquals(ShopWatch.ANSWERED, ShopCheck.rendered(store, watch, 6_000L, { null }) { null }.fault)
        val sold = ShopCheck.rendered(store, watch, 7_000L, { PageRead.Result(gone = true) }) { "<p>This listing was deleted</p>" }
        assertEquals(ShopWatch.GONE, sold.fault)
        assertEquals(7_000L, sold.faultSince)
        assertEquals("one price only", 1, store.prices.size)
    }

    @Test fun aCheckOfAPageThatIsGoneSaysSo() = runBlocking {
        val store = FakeStore()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404)) // robots
            server.enqueue(MockResponse().setResponseCode(410))
            assertEquals(ShopWatch.GONE, ShopCheck.check(store, watch(server.url("/p/tern").toString()), 1_000_000L).fault)
        }
    }

    @Test fun eachEndOfAddAWatchHasItsWordsAndItsNextStep() {
        assertEquals(Next.AGAIN, WatchFaults.next(false, "search"))
        assertEquals(Next.LINK, WatchFaults.next(false, "noprice"))
        assertEquals(Next.OPEN, WatchFaults.next(true, "noanswer"))
        assertEquals(Next.NONE, WatchFaults.next(true, ShopWatch.GONE))
        fun p(c: Long) = PriceRead.Price(c, "EUR", -1, -1)
        assertTrue(WatchFaults.found(listOf(p(9900), p(10900)), "Tern").replace("\u00A0", " ").startsWith("Caboose found 2 shops with a price for Tern, from 99 € to 109 €."))
        assertTrue(WatchFaults.found(listOf(p(9900)), "Tern").startsWith("Caboose found 1 shop with a price for Tern."))
        assertTrue("Tick" in WatchFaults.found(emptyList(), "Tern"))
    }
}
