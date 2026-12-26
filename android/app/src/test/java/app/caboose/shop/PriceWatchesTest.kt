package app.caboose.shop

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.agent.Builtins
import app.caboose.agent.SearchRefused
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.folders.Folder
import app.caboose.net.Decide
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Collections

/** A watch from its start to a drop. All shops are invented and none is asked: the pages and the search are given. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PriceWatchesTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db get() = AppDb.get(app)
    private val dao get() = db.shop()
    private val server = MockWebServer()
    private lateinit var before: Settings
    private var folder = 0L
    private val asked: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
    /** How sure the model is, by the one key of the state that tells the questions apart. Null: it does not answer. */
    @Volatile private var wide: Double? = 0.1
    @Volatile private var one: Double? = 0.9

    @Before fun up() = runBlocking {
        TestKeyStore.install(); Decide.memory = Decide.InMemory(); clear()
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        before = Prefs.get(app).value
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/v1/systemone") return MockResponse().setResponseCode(404)
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject; asked += body
                val p = (if (WatchRules.WIDE_QUESTION.take(30) in body.toString()) wide else one) ?: return MockResponse().setResponseCode(500)
                return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"answers":{"answer":{"noul":$p}}}""")
            }
        }
        server.start(); val base = server.url("/").toString().trimEnd('/')
        Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, base, "Test", key = "k")), jobs = mapOf(ModelJob.Decisions to JobPick(ModelServer.FIRST, "decision")),
            searchBy = "searxng", searchLogins = mapOf("searxng" to SearchLogin("$base/")), searchFreeFallback = false, shopSearchDay = "", shopNoticeDay = "") }
        folder = db.folders().insert(Folder(name = "Your shopping", state = Folder.KEPT, createdAt = 1)); dao.putPage(ShopPage(folderId = folder, role = ShopPage.SHOPPING))
    }
    @After fun down() = runBlocking { Prefs.get(app).update { before }; Decide.memory = Decide.InMemory(); PriceWatches.live.value = emptyMap(); clear(); server.shutdown() }
    private suspend fun clear() { db.folders().clear(); dao.clearPages(); dao.clearGifts(); dao.clearPriceWatches(); dao.clearWatches(); dao.clearPrices(); dao.clearDeals() }

    private fun hit(host: String, name: String, cents: Long, delivery: Long = 0, doubt: Boolean = false, note: String = "", currency: String = "EUR") = ShopNameSearch.Pick(host, "https://$host/p", name, PriceRead.Price(cents, currency, delivery, -1, name), doubt = doubt || note.isNotEmpty(), note = note)
    private val searched = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private fun net(vararg found: ShopNameSearch.Pick, closed: Set<String> = emptySet(), refused: Boolean = false) = PriceWatches.Net(
        open = { url -> opened += url; if ("noprice" in url) ShopWatchDraft.ReadResult.Fail(ShopWatch.NOPRICE) else ShopWatchDraft.ReadResult.Ok(ShopWatchDraft.ReadPage(url, ShopWatchDraft.hostOf(url), "Teapot Alma", PriceRead.Price(3690, "EUR", 0, -1, "Teapot Alma"))) },
        find = { words, _ -> searched += words; if (refused) ShopNameSearch.Outcome.Refused else if (found.isEmpty()) ShopNameSearch.Outcome.Nothing(8) else ShopNameSearch.Outcome.Found(ShopNameSearch.Draft(words, found.filter { !it.doubt }, found.filter { it.doubt }, 9)) },
        closed = { it in closed })
    private suspend fun row(words: String = "Orrin T3 headphones, black", link: String = "", target: Long = -1, currency: String = "EUR") = dao.insertPriceWatch(PriceWatch(folderId = folder, name = words, words = if (link.isEmpty()) words else "", link = link,
        targetCents = target, targetCurrency = currency, kind = if (link.isEmpty()) "" else WatchRules.ONE, createdAt = System.currentTimeMillis(), more = link.isEmpty(), fault = WatchRules.STOPPED))
    private suspend fun w(id: Long) = dao.priceWatch(id)!!
    private suspend fun on(id: Long) = dao.pagesOf(id).filter { it.state == ShopWatch.ON }
    private suspend fun run(id: Long, net: PriceWatches.Net, words: String? = null, anyway: Boolean = false) = PriceWatches.run(app, id, words, anyway, net)
    private fun day(n: Long) = LocalDate.now().plusDays(n).toString()

    @Test fun aLookWatchesTheCheapestOfEachShopAndKeepsTheDoubtful() = runBlocking {
        val id = row()
        run(id, net(hit("bytehaus.example", "Orrin T3", 9250, 490), hit("pixelmarkt.example", "Orrin T3 ‮black", 8990), hit("pixelmarkt.example", "Orrin T3", 9900), hit("copperlane.example", "Case for T3", 990, doubt = true)))
        assertEquals(listOf("bytehaus.example", "pixelmarkt.example"), on(id).map { it.host }.sorted()); assertEquals(8990L, dao.pricesOnce(on(id).first { it.host == "pixelmarkt.example" }.id).single().cents)
        val s = PriceWatches.state(app, id)!!
        assertEquals("pixelmarkt.example" to 1, s.best!!.host to s.doubts.size); assertEquals(WatchRules.ONE, w(id).kind); assertEquals("" to 9, w(id).fault to w(id).read); assertEquals(day(7), w(id).nextDay)
        assertTrue(WatchRules.shows(2, 1, false, "", true, false) == s.shows(false, true))
        // The question if it is one product goes to the decision model with only the words.
        assertEquals(buildJsonObject { put("words", "Orrin T3 headphones, black") }, asked.last().getValue("state"))
    }

    @Test fun onlyWideWordsAreAskedAboutAndWatchAnywayLooks() = runBlocking {
        wide = 0.9; val id = row("Something for the kitchen"); run(id, net(hit("a.example", "Pan", 2000)))
        assertEquals(WatchRules.BROAD, w(id).fault); assertTrue(searched.isEmpty())
        run(id, net(hit("a.example", "Pan", 2000)), anyway = true); assertEquals(1, on(id).size); assertEquals("", w(id).fault)
        // Without an answer it just looks.
        wide = null; val two = row("Anything"); run(two, net()); assertEquals(WatchRules.NOTHING, w(two).fault)
    }

    @Test fun nothingFoundASilentSearchAndNoSearchAreThreeThings() = runBlocking {
        val id = row(); run(id, net()); assertEquals(listOf(WatchRules.NOTHING, 8, day(1)), listOf(w(id).fault, w(id).read, w(id).nextDay))
        run(id, net()); assertEquals("then once a week", day(7), w(id).nextDay)
        run(id, net(refused = true)); assertEquals(WatchRules.SILENT to day(1), w(id).fault to w(id).nextDay)
        Prefs.get(app).update { it.copy(searchLogins = emptyMap()) }; searched.clear(); run(id, net(hit("a.example", "T3", 100)))
        assertEquals(WatchRules.OFF, w(id).fault); assertTrue(searched.isEmpty())
        Prefs.get(app).update { it.copy(searchLogins = before.searchLogins + ("searxng" to SearchLogin(server.url("/").toString()))) }
        run(id, net(hit("a.example", "T3", 100)), words = "Orrin T3 Café Straße 東京 🎧"); assertEquals("Orrin T3 Café Straße 東京 🎧" to 1, w(id).words to on(id).size); assertEquals("the name stays", "Orrin T3 headphones, black", w(id).name)
    }

    /** One page, named after itself. It looks for no other shops until the person asks, and a page without a price is said and not guessed. */
    @Test fun aLinkIsReadAndNothingIsSearched() = runBlocking {
        val id = row("Teehaus", link = "https://teehaus.example/alma"); run(id, net(hit("b.example", "Alma", 1)))
        assertEquals("Teapot Alma" to listOf("https://teehaus.example/alma"), w(id).name to on(id).map { it.url }); assertTrue(searched.isEmpty())
        val bad = row("Shop", link = "https://shop.example/noprice"); run(bad, net()); assertEquals(ShopWatch.NOPRICE, w(bad).fault)
        assertEquals(WatchRules.Shows.LINK, PriceWatches.state(app, bad)!!.shows(false, true)); assertTrue(dao.pagesOf(bad).isEmpty())
    }

    @Test fun aSecondLookAddsNewShopsOnlyAndNeverWhatWasTakenOut() = runBlocking {
        val id = row(); run(id, net(hit("a.example", "T3", 9000), hit("b.example", "T3", 9100)))
        PriceWatches.takeOut(app, on(id).first { it.host == "b.example" })
        run(id, net(hit("a.example", "T3", 8000), hit("b.example", "T3", 7000), hit("c.example", "T3", 9200)))
        assertEquals(listOf("a.example", "c.example"), on(id).map { it.host }); assertEquals("a known page keeps its price", 9000L, dao.pricesOnce(on(id).first().id).single().cents)
        assertEquals(listOf(true, false), on(id).map { it.foundAt == 0L })
        val gone = on(id).last(); PriceWatches.takeOut(app, gone)(); assertEquals(2, on(id).size)
    }

    @Test fun undoLeavesNothingAndStopCanBeTakenBack() = runBlocking {
        val id = row(); run(id, net(hit("a.example", "T3", 9000))); val back = PriceWatches.stop(app, id)
        assertEquals(ShopWatch.STOPPED, w(id).state); assertTrue(dao.watched().isEmpty()); back(); assertEquals(1, dao.watched().size)
        PriceWatches.undo(app, id); assertNull(dao.priceWatch(id)); assertTrue(dao.allWatchesOnce().isEmpty())
        // A look that ends after the Undo writes nothing back.
        run(id, net(hit("a.example", "T3", 9000))); assertTrue(dao.priceWatches().isEmpty() && dao.allWatchesOnce().isEmpty())
    }

    @Test fun addOneTakesALinkOrANameAndSaysWhyNot() = runBlocking {
        val id = row(); run(id, net(hit("a.example", "T3", 9000)))
        assertEquals("", PriceWatches.addOwn(app, id, "https://b.example/t3", net())); assertEquals(2, on(id).size)
        assertEquals("That page is already watched here.", PriceWatches.addOwn(app, id, "https://b.example/t3", net()))
        assertEquals(WatchFaults.link(ShopWatch.NOPRICE), PriceWatches.addOwn(app, id, "https://b.example/noprice", net()))
        assertEquals("", PriceWatches.addOwn(app, id, "T3 grey", net(hit("c.example", "T3 grey", 8000)))); assertEquals(3, on(id).size)
        assertEquals("No new shop with a price found for T3 blue.", PriceWatches.addOwn(app, id, "T3 blue", net()))
        assertEquals(WatchFaults.REFUSED, PriceWatches.addOwn(app, id, "T3 blue", net(refused = true)))
        for (i in 4..10) PriceWatches.addOwn(app, id, "https://s$i.example/t3", net())
        assertEquals(WatchFaults.FULL, PriceWatches.addOwn(app, id, "https://last.example/t3", net())); assertEquals(WatchRules.MOST, on(id).size)
    }

    /** What the page does not state waits for the person, and its row says so after they took it too. */
    @Test fun aSizeNobodyCheckedDoesNotStartByItself() = runBlocking {
        val id = row("Halden Air 44"); run(id, net(hit("a.example", "Halden Air", 9000, note = "Size not checked")))
        val s = PriceWatches.state(app, id)!!; assertTrue(on(id).isEmpty()); assertEquals(WatchRules.Shows.DOUBT, s.shows(false, true)); assertEquals("Size not checked", s.doubts.single().note)
        assertTrue(PriceWatches.keep(app, s.doubts.single())); assertEquals("Size not checked", on(id).single().note)
        // The same for one that the person looks for by its name.
        assertEquals(WatchFaults.UNSURE, PriceWatches.addOwn(app, id, "Halden Air 45", net(hit("b.example", "Halden Air", 9000, note = "Size not checked"))))
        assertEquals(1 to 1, PriceWatches.state(app, id)!!.let { it.on.size to it.doubts.size })
    }

    /** A price in dollars is reached in dollars only, and the page says when no shop has them. */
    @Test fun aPriceInDollarsIsNotComparedWithEuros() = runBlocking {
        val id = row(target = 15000, currency = "USD"); run(id, net(hit("a.example", "T3", 16000)))
        dao.clearPrices(); dao.insertPrice(ShopPrice(watchId = on(id).single().id, at = System.currentTimeMillis() - 86_400_000L, cents = 16000, deliveryCents = 0))
        checked(id, "a.example" to 14000); ShopCheckRunner.judge(app, w(id)); assertTrue(dao.openDealsOnce().isEmpty())
        assertEquals(listOf("EUR"), PriceWatches.state(app, id)!!.apart)
        PriceWatches.addOwn(app, id, "T3 US", net(hit("b.example", "T3", 15900, currency = "USD")))
        val s = PriceWatches.state(app, id)!!; assertEquals("the shop in dollars leads", "b.example", s.best!!.host); assertTrue(s.apart.isEmpty())
    }

    /** One search a day over all watches, and only for one whose turn it is. */
    @Test fun oneSearchADayForOneWatch() = runBlocking {
        val a = row("Orrin T3"); val b = row("Tern NV2"); for (id in listOf(a, b)) run(id, net()); dao.updatePriceWatch(w(a).copy(nextDay = day(0))); dao.updatePriceWatch(w(b).copy(nextDay = day(-1)))
        val asked = mutableListOf<String>(); val search: suspend (String) -> List<Builtins.Hit> = { asked += it; throw SearchRefused() }
        PriceWatches.more(app, search); PriceWatches.more(app, search)
        assertEquals(1, asked.size); assertTrue(asked.single(), asked.single().startsWith("Tern NV2")); assertEquals(WatchRules.SILENT to day(1), w(b).fault to w(b).nextDay)
        Prefs.get(app).update { it.copy(shopSearchDay = day(-1)) }; PriceWatches.more(app, search); assertTrue(asked.last().startsWith("Orrin T3"))
        // Not while the watches are paused.
        Prefs.get(app).update { it.copy(shopSearchDay = "") }; dao.setPaused(folder, true); dao.updatePriceWatch(w(a).copy(nextDay = day(0))); PriceWatches.more(app, search); assertEquals(2, asked.size)
    }

    private suspend fun checked(id: Long, vararg cents: Pair<String, Long>) { val now = System.currentTimeMillis(); for ((host, c) in cents) dao.insertPrice(ShopPrice(watchId = on(id).first { it.host == host }.id, at = now, cents = c, deliveryCents = 0)) }

    /** 5 percent under its lowest price is told once, with the item's price in Your turn and the notice, and opening the watch takes it off. */
    @Test fun aDropIsToldOnceAndLookedAtOnce() = runBlocking {
        one = 0.1; val id = row("Glass teapot with a warmer"); run(id, net(hit("a.example", "Teapot Alma", 3950), hit("b.example", "Teapot Fjord", 6200)))
        assertEquals(WatchRules.EACH, w(id).kind)
        dao.clearPrices()
        val then = System.currentTimeMillis() - 8 * 86_400_000L
        for (p in on(id)) dao.insertPrice(ShopPrice(watchId = p.id, at = then, cents = if (p.host == "a.example") 3950 else 6200, deliveryCents = 0))
        checked(id, "a.example" to 3800, "b.example" to 6200); ShopCheckRunner.judge(app, w(id)); assertTrue("4 percent is no news", dao.openDealsOnce().isEmpty())
        checked(id, "a.example" to 3150, "b.example" to 5700); ShopCheckRunner.judge(app, w(id)); ShopCheckRunner.judge(app, w(id))
        val told = PriceWatches.told(app, dao.openDealsOnce()); assertEquals(1, told.size); assertEquals(2, told.values.single().size)
        val big = WatchRules.biggest(told.values.single()) { it.second }!!.second; assertEquals("Cheaper: Teapot Alma, 31.50 €", WatchRules.turnTitle(big).replace('\u00A0', ' '))
        PriceWatches.looked(app, id); assertTrue(dao.openDealsOnce().isEmpty())
    }

    @Test fun aPriceOfThePersonIsTheOnlyMarkOnceItIsSet() = runBlocking {
        val id = row(target = 9000); run(id, net(hit("a.example", "T3", 9900)))
        dao.clearPrices(); dao.insertPrice(ShopPrice(watchId = on(id).single().id, at = System.currentTimeMillis() - 86_400_000L, cents = 9900, deliveryCents = 0))
        checked(id, "a.example" to 9100); ShopCheckRunner.judge(app, w(id)); assertTrue(dao.openDealsOnce().isEmpty())
        checked(id, "a.example" to 8990); ShopCheckRunner.judge(app, w(id)); assertEquals(ShopDeal.MARK, dao.openDealsOnce().single().verdict)
        assertEquals("other words of the person", "Orrin T3 headphones, black: 89.90 €", WatchRules.notice(PriceWatches.told(app, dao.openDealsOnce()).values.flatten().map { it.second }).first.replace('\u00A0', ' '))
    }

    private suspend fun visit(p: ShopWatch, cents: Long, condition: String) = ShopCheck.rendered(DbShopStore(dao), p, System.currentTimeMillis(), { null }) {
        """<script type="application/ld+json">{"@type":"Product","name":"T3","offers":{"@type":"Offer","price":"${cents / 100}","priceCurrency":"EUR","itemCondition":"https://schema.org/$condition"}}</script>"""
    }

    /** A page that sells a used one today gives no price, so it is no drop, unless the person asked for a used one. */
    @Test fun aUsedOneIsNoDropOfANewOne() = runBlocking {
        val id = row(target = 9000); run(id, net(hit("a.example", "T3", 10000), hit("b.example", "T3", 10000).copy(used = true)))
        assertEquals(listOf("a.example" to 0, "b.example" to 1), on(id).map { it.host to it.takesUsed }.sortedBy { it.first })
        dao.clearPrices()
        for (p in on(id)) { dao.insertPrice(ShopPrice(watchId = p.id, at = System.currentTimeMillis() - 86_400_000L, cents = 10000)); visit(p, 8000, "UsedCondition") }
        val (a, b) = on(id).sortedBy { it.host }
        assertEquals(ShopWatch.USED to 1, a.fault to dao.pricesOnce(a.id).size); assertEquals("" to 2, b.fault to dao.pricesOnce(b.id).size)
        ShopCheckRunner.judge(app, w(id)); assertEquals(b.id, dao.openDealsOnce().single().watchId)
        assertEquals("a new one counts again", "" to 2, visit(a, 9500, "NewCondition").fault to dao.pricesOnce(a.id).size)
    }

    /** Nobody knows of a page from an earlier release if it sold a used one: its next check tells, and then it stays so. */
    @Test fun aPageFromBeforeLearnsWhatItSells() = runBlocking {
        val id = row(); run(id, net(hit("a.example", "T3", 10000), hit("b.example", "T3", 10000)))
        for (p in on(id)) dao.updateWatch(p.copy(takesUsed = -1))
        for (p in on(id)) visit(p, 9000, if (p.host == "a.example") "NewCondition" else "UsedCondition")
        assertEquals(listOf(0, 1), on(id).sortedBy { it.host }.map { it.takesUsed })
    }

    /** In a backup from an earlier release a model may have read a day as the price of delivery. The same sum with its true delivery is no drop. */
    @Test fun aBackupFromBeforeForgetsWhatAModelReadAsDelivery() = runBlocking {
        val then = System.currentTimeMillis() - 86_400_000L
        val page = ShopWatch(id = 7, folderId = folder, url = "https://a.example/p", host = "a.example", title = "T3", markCents = 5000, createdAt = then - 9 * 86_400_000L, etag = "e")
        dao.replace(ShopCopy(watches = listOf(page), prices = listOf(ShopPrice(id = 1, watchId = 7, at = then - 8 * 86_400_000L, cents = 4399, deliveryCents = 3000, source = ShopPrice.MODEL), ShopPrice(id = 2, watchId = 7, at = then, cents = 4399, deliveryCents = 3000, source = ShopPrice.SAME))), setOf(folder))
        assertEquals(listOf(-1L, -1L), dao.pricesOnce(7).map { it.deliveryCents }); assertEquals("", dao.watch(7)!!.etag)
        for (target in listOf(5000L, -1L)) for (delivery in listOf(499L, 0L)) {
            dao.changePriceWatch(7) { it.copy(targetCents = target) }
            dao.insertPrice(ShopPrice(watchId = 7, at = System.currentTimeMillis(), cents = 4399, deliveryCents = delivery)); ShopCheckRunner.judge(app, w(7))
            assertTrue("$target $delivery", dao.openDealsOnce().isEmpty())
        }
    }

    @Test fun aDropNamesThePageWhenItSellsSomethingElse() = runBlocking {
        val id = row("Halden GSR 12V-15", target = 9000); run(id, net(hit("a.example", "Halden GSR 12V-15 drill set, 39 pieces", 9900)))
        dao.clearPrices(); dao.insertPrice(ShopPrice(watchId = on(id).single().id, at = System.currentTimeMillis() - 86_400_000L, cents = 9900, deliveryCents = 0))
        checked(id, "a.example" to 8990); ShopCheckRunner.judge(app, w(id))
        assertEquals("Halden GSR 12V-15 drill set, 39 pieces", PriceWatches.told(app, dao.openDealsOnce()).values.flatten().single().second.page)
    }

    /** A stop at the moment when something else of the watch is written stays a stop. */
    @Test fun aStopIsNotWrittenOver() = runBlocking {
        val id = row("Teapot")
        val stopped = java.util.concurrent.CountDownLatch(1); var stop: Thread? = null
        db.shop().changePriceWatch(id) { w ->
            stop = kotlin.concurrent.thread { runBlocking { db.shop().setPriceWatchState(id, ShopWatch.STOPPED) }; stopped.countDown() }
            // Without the transaction the stop is done here, and what follows would undo it.
            stopped.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            w.copy(kind = WatchRules.EACH)
        }
        stop?.join()
        assertEquals(ShopWatch.STOPPED to WatchRules.EACH, db.shop().priceWatch(id)!!.let { it.state to it.kind })
    }
}
