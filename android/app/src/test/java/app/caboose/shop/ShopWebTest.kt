package app.caboose.shop

import app.caboose.MockWebServer
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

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
}
