package app.caboose.shop

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.folders.Folder
import app.caboose.net.Decide
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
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
import java.util.Collections

/** Looks in shops for a gift idea, from the kept row to the words that reach the web search and back to the row. All shops are invented and none is asked. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class GiftLooksTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db get() = AppDb.get(app)
    private val server = MockWebServer()
    private lateinit var before: Settings
    private var folder = 0L

    /** The words of each web search, as they left the phone, and the bodies the decision model got. */
    private val searched: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val judged: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
    /** The pages the web search finds. Null: it does not answer. */
    @Volatile private var hits: List<String>? = emptyList()
    /** How sure the model is that the words are wide. Null: it does not answer. */
    @Volatile private var wide: Double? = 0.1

    @Before fun up() = runBlocking {
        TestKeyStore.install(); Decide.memory = Decide.InMemory(); db.folders().clear(); db.shop().clearPages(); db.shop().clearGifts(); clearWatches()
        // A new watch plans the daily check.
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        before = Prefs.get(app).value
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val json = MockResponse().setHeader("Content-Type", "application/json")
                if (request.path == "/v1/systemone") {
                    val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject; judged += body
                    val p = if ("words" in body.getValue("state").jsonObject) wide ?: return MockResponse().setResponseCode(500) else 0.9
                    return json.setBody("""{"answers":{"answer":{"noul":$p}}}""")
                }
                // The words of the person name no size, colour or model.
                if (request.path == "/v1/chat/completions" && "colour_there" in request.body.peek().readUtf8())
                    return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"{}\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
                if ("/search" !in request.path.orEmpty()) return MockResponse().setResponseCode(500)
                searched += request.requestUrl!!.queryParameter("q").orEmpty()
                val found = hits ?: return MockResponse().setResponseCode(500)
                return json.setBody(buildJsonObject { putJsonArray("results") { found.forEach { u -> addJsonObject { put("url", u); put("title", "A shop"); put("content", "teapot") } } } }.toString())
            }
        }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, base, "Test", key = "k")), jobs = mapOf(ModelJob.Decisions to JobPick(ModelServer.FIRST, "decision")),
            searchBy = "searxng", searchLogins = mapOf("searxng" to SearchLogin("$base/")), searchFreeFallback = false) }
        folder = db.folders().insert(Folder(name = "Your shopping", state = Folder.KEPT, createdAt = 1)); db.shop().putPage(ShopPage(folderId = folder, role = ShopPage.SHOPPING))
    }

    @After fun down() = runBlocking {
        Prefs.get(app).update { before }; Decide.memory = Decide.InMemory(); GiftLooks.live.value = emptyMap()
        db.shop().clearGifts(); clearWatches(); db.folders().clear(); db.shop().clearPages(); server.shutdown()
    }

    private suspend fun clearWatches() { db.shop().clearPriceWatches(); db.shop().clearWatches() }
    private suspend fun idea(text: String = "Glass teapot with a warmer", link: String = "", look: GiftLook? = null) = db.shop().insertGift(ShopGift(folderId = folder, occasion = ShopGift.BIRTHDAY, title = "Mia's birthday",
        day = "2027-01-16", eventKey = "cal1:mia", person = "Mia Müller", idea = text, price = "30 to 70 EUR", link = link, createdAt = 5, look = look?.encode().orEmpty()))
    private suspend fun row(id: Long) = db.shop().gift(id)!!
    private suspend fun look(id: Long) = GiftLook.of(row(id).look)
    private fun page(url: String, name: String, cents: Long, delivery: Long = 0) = ShopWatchDraft.ReadResult.Ok(ShopWatchDraft.ReadPage(url, ShopWatchDraft.hostOf(url), name, PriceRead.Price(cents, "", delivery, -1, name)))
    private val alma = "https://teehaus-nord.example/alma"; private val fjord = "https://kanneundkrug.example/fjord"
    private val shops: suspend (String, Boolean) -> ShopWatchDraft.ReadResult = { url, _ ->
        when (url) { alma -> page(url, "Teapot ‮Alma\nwith a warmer", 3690); fjord -> page(url, "Teapot Fjord", 3950, 490); else -> ShopWatchDraft.ReadResult.Fail("noanswer") }
    }
    private fun product(url: String, name: String, cents: Long) = GiftProduct(name, ShopWatchDraft.hostOf(url), url, cents, 0, at = 1)

    /** Two searches for each look: the words, and the words with a shopping verb. Nothing else of the idea leaves the phone. */
    @Test fun onlyTheWordsOfTheIdeaReachTheWebSearch() = runBlocking {
        val id = idea("Mias Teekanne für Müller, Café Straße 東京 🫖")
        GiftLooks.look(app, id, null, true)
        assertEquals("Teekanne für , Café Straße 東京 🫖", look(id).words)
        assertEquals(2, searched.size); assertTrue(searched.any { it == look(id).words }); assertTrue(searched.all { it.startsWith(look(id).words) })
        val all = searched.joinToString() + judged.joinToString()
        for (private in listOf("Mia", "Müller", "birthday", "2027", "16 Jan", "30 to 70")) assertFalse(private, private in all)
        // What the person types into Look again goes as typed, also a name.
        searched.clear(); GiftLooks.look(app, id, " teapot blue for Mia ", false)
        assertEquals("teapot blue for Mia", look(id).words); assertTrue(searched.isNotEmpty() && searched.all { it.startsWith("teapot blue for Mia") })
        assertEquals("the idea keeps its own name", "Mias Teekanne für Müller, Café Straße 東京 🫖", row(id).idea)
    }

    @Test fun theFirstLookFindsShopsAndKeepsThemWithTheIdea() = runBlocking {
        hits = listOf(fjord, alma, "https://gone.example/x"); val id = idea()
        GiftLooks.look(app, id, null, true, shops)
        val l = look(id)
        assertEquals("", l.fault); assertEquals(2, l.read); assertTrue(l.at > 0 && l.tried >= l.at)
        assertEquals("a shop's words are cut to one plain line", listOf("Teapot Alma with a warmer", "Teapot Fjord"), l.found.map { it.name })
        assertEquals(listOf(3690L, 3950L), l.found.map { it.cents }); assertEquals(listOf(0L, 490L), l.found.map { it.delivery })
        assertTrue(GiftPage.row(row(id), null, java.time.LocalDate.now().toString()).line.startsWith("From 36.90"))
        assertEquals("the rest of the idea stays", row(id).copy(look = ""), db.shop().gift(id)!!.copy(look = "")); assertEquals("30 to 70 EUR", row(id).price)
    }

    /** Coming back, a second tap and a restart, which leaves only the row, start no second search. */
    @Test fun theFirstTapLooksOnce() = runBlocking {
        val id = idea()
        listOfNotNull(GiftLooks.open(app, id), GiftLooks.open(app, id)).joinAll()
        assertEquals(2, searched.size); assertTrue(GiftLooks.live.value.isEmpty()); assertEquals(GiftLook.NOTHING, look(id).fault)
        listOfNotNull(GiftLooks.open(app, id)).joinAll(); assertEquals(2, searched.size)
        listOfNotNull(GiftLooks.again(app, id)).joinAll(); assertEquals("only a tap looks again", 4, searched.size)
    }

    /** A look that the phone cut short says so, and does not start again by itself. */
    @Test fun aLookThatWasCutShortSaysSo() = runBlocking {
        hits = listOf(alma); val id = idea(); val reading = CompletableDeferred<Unit>()
        val job = async(Dispatchers.IO) { GiftLooks.look(app, id, null, true) { _, _ -> reading.complete(Unit); CompletableDeferred<ShopWatchDraft.ReadResult>().await() } }
        reading.await(); job.cancel(); job.join()
        assertEquals(GiftPage.Kind.STOPPED, GiftPage.view(row(id), true).kind)
        val n = searched.size; GiftLooks.look(app, id, null, true, shops); assertEquals(n, searched.size)
    }

    @Test fun aWideIdeaIsAskedAboutOnceAndCanStillBeLookedUp() = runBlocking {
        wide = 0.9; hits = listOf(alma); val id = idea("Something for the garden")
        GiftLooks.look(app, id, null, true, shops)
        assertEquals(GiftLook.BROAD, look(id).fault); assertTrue(searched.isEmpty()); assertEquals(1, judged.size)
        assertEquals(GiftPage.BROAD_QUESTION, judged.single().getValue("questions").jsonObject.getValue("answer").jsonObject.getValue("instructions").jsonPrimitive.content)
        assertEquals(buildJsonObject { put("words", "Something for the garden") }, judged.single().getValue("state"))
        GiftLooks.look(app, id, null, false, shops)
        assertEquals("Look in shops anyway does not ask again", 1, judged.count { "words" in it.getValue("state").jsonObject }); assertEquals(1, look(id).found.size)
    }

    @Test fun withoutAModelOrItsAnswerItJustLooks() = runBlocking {
        wide = null; val id = idea("Something for the garden"); GiftLooks.look(app, id, null, true)
        assertEquals(2, searched.size)
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap()) }; Decide.memory = Decide.InMemory()
        val two = idea("Something for the kitchen"); GiftLooks.look(app, two, null, true)
        assertEquals(4, searched.size); assertEquals(1, judged.size)
    }

    @Test fun aSearchThatDoesNotAnswerIsNotNothingFound() = runBlocking {
        hits = null; val id = idea(); GiftLooks.look(app, id, null, true)
        assertEquals(GiftLook.SILENT, look(id).fault)
        hits = listOf("https://gone.example/x"); GiftLooks.look(app, id, null, false, shops); assertEquals(GiftLook.NOTHING, look(id).fault)
    }

    /** The earlier prices stay, with their own day. */
    @Test fun aFailedSecondLookKeepsTheEarlierPrices() = runBlocking {
        val old = GiftLook(words = "teapot", at = 1_000, tried = 1_000, found = listOf(product(alma, "Alma", 3690)), read = 3); val id = idea(look = old)
        for ((h, fault) in listOf(null to GiftLook.SILENT, emptyList<String>() to GiftLook.NOTHING)) {
            hits = h; GiftLooks.look(app, id, "teapot blue", false)
            val l = look(id); assertEquals(old.found to old.at, l.found to l.at); assertEquals(fault, l.fault); assertTrue(l.tried > l.at)
        }
    }

    @Test fun withWebSearchOffOnlyTheKeptLinkIsRead() = runBlocking {
        Prefs.get(app).update { it.copy(searchLogins = emptyMap()) }
        val plain = idea(); GiftLooks.look(app, plain, null, true, shops); assertEquals("it looks once web search is on", GiftLook(), look(plain))
        val kept = idea(link = alma); GiftLooks.look(app, kept, null, true, shops)
        assertEquals(3690L, look(kept).kept?.cents); assertEquals(GiftPage.First.KEPT, GiftPage.view(row(kept), false).firstIs)
        val poor = idea(link = "https://millstreet.example/lumi", look = GiftLook(byHand = true)); GiftLooks.look(app, poor, null, true) { _, _ -> ShopWatchDraft.ReadResult.Fail(ShopWatch.NOPRICE) }
        assertEquals(ShopWatch.NOPRICE, look(poor).keptFault); assertEquals("https://millstreet.example/lumi", GiftPage.view(row(poor), false).first?.url)
        assertTrue(searched.isEmpty())
    }

    /** A link the person kept is exact by itself, so nothing asks whether the words are wide. */
    @Test fun aKeptLinkIsReadNextToTheSearch() = runBlocking {
        wide = 0.9; hits = listOf(fjord); val id = idea("Something for the garden", link = alma); GiftLooks.look(app, id, null, true, shops)
        val v = GiftPage.view(row(id), true)
        assertEquals(alma to listOf(fjord), v.first?.url to v.others.map { it.url })
    }

    /** The search page of an older idea is never opened, and the idea is looked up by its name like one without a link. */
    @Test fun aSearchPageFromTheAssistantIsNotRead() = runBlocking {
        hits = listOf(alma); val read = Collections.synchronizedList(mutableListOf<String>()); val made = "https://findall.example/search?q=teapot"
        val id = idea(link = made, look = GiftLook(byHand = false)); GiftLooks.look(app, id, null, true) { url, s -> read += url; shops(url, s) }
        assertEquals(listOf(alma), read); assertEquals(alma, GiftPage.view(row(id), true).first?.url)
        val own = db.shop().gift(GiftDesk.addByHand(app, "Jonas", "Teapot", "", made))!!; read.clear()
        GiftLooks.look(app, own.id, null, true) { url, s -> read += url; shops(url, s) }
        assertTrue("the person's own is read", made in read); assertEquals(made, GiftPage.view(row(own.id), true).first?.url)
        assertEquals("one kept from the card is not the person's", false, GiftLook.of(row(GiftDesk.addIdea(app, GiftTarget(), "Jonas", "Teapot", "", alma)).look).byHand)
    }

    /** Rows of 0.19.0 have no word of who gave the link. The person's own stays without a price, the assistant's goes by its name. */
    @Test fun ideasFromBeforeAreToldApartOnce() = runBlocking {
        val lumi = "https://millstreet.example/lumi"; val old = GiftLook(tried = 5, keptFault = ShopWatch.NOPRICE)
        val typed = idea(link = lumi, look = old); val carded = idea(link = alma, look = old); val none = idea(look = old)
        val chat = "old-gifts"; db.dao().upsert(Conversation(id = chat, title = "Gifts", createdAt = 1, updatedAt = 1))
        val note = ShopIdeasNote(forWhom = "Mia", ideas = listOf(ShopIdeasNote.Idea(row(carded).idea, "", alma, kept = true, giftId = "$carded")))
        db.dao().insert(Message(conversationId = chat, role = "system", content = note.encode(), createdAt = 2, kind = ShopIdeasNote.KIND))
        GiftDesk.settle(app); db.dao().deleteConversation(chat)
        assertEquals(lumi, GiftPage.view(row(typed), false).first?.url); assertNull(GiftPage.view(row(carded), false).first)
        assertEquals(old.copy(byHand = true), look(typed)); assertEquals(old.copy(byHand = false), look(carded)); assertEquals(old, look(none))
        // The card is gone by now, and what was worked out stays.
        assertTrue(db.shop().giftsUnsettled().isEmpty()); GiftDesk.settle(app); assertEquals(false, look(carded).byHand)
    }

    @Test fun anIdeaTakenOutWhileItLooksDoesNotComeBack() = runBlocking {
        hits = listOf(alma); val id = idea()
        GiftLooks.look(app, id, null, true) { url, s -> GiftLooks.takeOut(app, id); shops(url, s) }
        assertNull(db.shop().gift(id)); assertTrue(db.shop().giftsOnce(folder).isEmpty())
    }

    private suspend fun found(vararg p: GiftProduct, at: Long = 5) = idea(look = GiftLook(words = "teapot", at = at, tried = at, found = p.toList()))
    private suspend fun pages(id: Long) = db.shop().pagesOf(row(id).watchId).filter { it.state == ShopWatch.ON }
    private suspend fun state(watch: Long) = db.shop().priceWatch(watch)!!.state

    /** One tap watches everything that was found, reads nothing again, and gives the pages the day of their price. */
    @Test fun oneTapWatchesAllThatWasFoundAndUndoLeavesNothing() = runBlocking {
        val saturday = System.currentTimeMillis() - 5 * 86_400_000L
        val id = found(product(alma, "Alma", 3690), product(fjord, "Fjord", 3950), product("https://copperlane.example/w", "A warmer", 1990).copy(doubt = true), product("https://millstreet.example/n", "No price", -1), at = saturday); val was = row(id)
        val did = GiftLooks.watch(app, id)!!
        assertEquals("Watching 2 items", did.said); assertTrue(searched.isEmpty())
        assertEquals(listOf(alma, fjord), pages(id).map { it.url }); assertEquals(setOf(saturday), pages(id).map { it.checkedAt }.toSet()); assertEquals(saturday, db.shop().pricesOnce(pages(id).first().id).single().at)
        val w = db.shop().priceWatch(row(id).watchId)!!; assertEquals(listOf("Glass teapot with a warmer", "teapot", true), listOf(w.name, w.words, w.more))
        assertEquals(listOf("A warmer"), GiftLooks.watched(app, row(id))!!.doubts.map { it.title })
        assertNull("a second tap starts no other", GiftLooks.watch(app, id)); assertEquals("Watching 2 items", GiftPage.row(row(id), GiftPage.Watched("", 2), "2026-12-26").line)
        did.undo(); assertEquals(was, row(id)); assertTrue(db.shop().priceWatches().isEmpty() && db.shop().allWatchesOnce().isEmpty())
    }

    /** Watched while Caboose still looks: the same look fills the watch, and no second one starts. */
    @Test fun aWatchStartedDuringTheLookGetsWhatItFinds() = runBlocking {
        hits = listOf(alma, fjord); val id = idea(); val reading = CompletableDeferred<Unit>(); val go = CompletableDeferred<Unit>()
        GiftLooks.live.value = mapOf(id to GiftLooks.Live())
        val job = async(Dispatchers.IO) { GiftLooks.look(app, id, null, true) { url, s -> reading.complete(Unit); go.await(); shops(url, s) } }
        reading.await(); assertEquals("Watching Glass teapot with a warmer", GiftLooks.watch(app, id)!!.said); assertTrue(pages(id).isEmpty())
        go.complete(Unit); job.await()
        assertEquals(setOf(alma, fjord), pages(id).map { it.url }.toSet()); assertEquals("", db.shop().priceWatch(row(id).watchId)!!.fault); assertEquals(2, searched.size)
    }

    @Test fun boughtEndsTheWatchAndUndoBringsBackExactlyWhatWas() = runBlocking {
        val id = found(product(alma, "Alma", 3690)); GiftLooks.watch(app, id); val was = row(id)
        val m = GiftLooks.bought(app, id, product(fjord, "Fjord", 3950))!!
        assertEquals("Marked bought. Its prices are no longer watched.", m.said); assertEquals(ShopGift.BOUGHT, row(id).state); assertEquals("Fjord", look(id).bought?.name); assertNull(GiftLooks.watched(app, row(id)))
        assertEquals(GiftPage.Kind.DONE, GiftPage.view(row(id), true).kind)
        m.undo(); assertEquals(was, row(id)); assertEquals(1, GiftLooks.watched(app, row(id))?.on?.size)
        // Not bought, later: the shops are back, and the watch stays ended until the person starts one.
        GiftLooks.bought(app, id, null); GiftLooks.unmark(app, id)
        assertEquals(ShopGift.IDEA to GiftLook.of(was.look).found, row(id).state to look(id).found); assertNull(GiftLooks.watched(app, row(id)))
    }

    /** Two ideas of an earlier release can hold one watch, and it ends with the last of them. One of the person's own goes on. */
    @Test fun aWatchEndsWithTheLastIdeaThatStartedIt() = runBlocking {
        val a = found(product(alma, "Alma", 3690)); val b = idea("Teapot for the office"); GiftLooks.watch(app, a); val w = row(a).watchId
        db.shop().setGiftWatch(b, w); db.shop().setGiftLook(b, look(b).copy(own = true).encode())
        val m = GiftLooks.bought(app, a, null)!!
        assertEquals("Marked bought. Its prices are still watched.", m.said); assertEquals(ShopWatch.ON, state(w)); assertNull(GiftLooks.watched(app, row(a)))
        val stop = GiftLooks.stopWatching(app, b)!!; assertEquals("Its prices are no longer watched", stop.said); assertEquals(ShopWatch.STOPPED, state(w))
        stop.undo(); assertEquals(ShopWatch.ON, state(w)); assertEquals(w, row(b).watchId)
        db.shop().setGiftLook(b, look(b).copy(own = false).encode())
        val off = GiftLooks.stopWatching(app, b)!!; assertEquals("Taken off this idea. Its prices are still watched.", off.said); assertEquals(ShopWatch.ON, state(w))
        off.undo(); assertEquals(w, row(b).watchId)
    }

    @Test fun takenOutEndsTheWatchOfTheIdeaAndUndoBringsBothBack() = runBlocking {
        val id = found(product(alma, "Alma", 3690)); GiftLooks.watch(app, id); val was = row(id)
        val out = GiftLooks.takeOut(app, id)!!
        assertEquals("Idea taken out. Its prices are no longer watched.", out.said); assertNull(db.shop().gift(id)); assertEquals(ShopWatch.STOPPED, state(was.watchId))
        out.undo(); assertEquals(was, row(id)); assertEquals(1, GiftLooks.watched(app, row(id))?.on?.size)
        assertEquals("Idea taken out", GiftLooks.takeOut(app, idea("Linen apron"))!!.said)
    }

    /** The kept page does not answer on the second look: its earlier price keeps its own day next to the new ones. */
    @Test fun theKeptPriceKeepsItsDayNextToNewOnes() = runBlocking {
        val lumi = "https://millstreet.example/lumi"; val saturday = System.currentTimeMillis() - 5 * 86_400_000L; hits = listOf(alma)
        val id = idea(link = lumi, look = GiftLook(words = "teapot", at = saturday, tried = saturday, kept = product(lumi, "Lumi", 4800).copy(at = saturday)))
        GiftLooks.look(app, id, null, false, shops); val l = look(id); val today = java.time.LocalDate.now().toString()
        assertTrue(l.at > saturday); assertEquals("Price from " + GiftPage.time(saturday, today), GiftPage.ownDay(l.kept!!, l.at, today)); assertEquals("", GiftPage.ownDay(l.found.single(), l.at, today))
        // The other way round: only the kept page answers, and the page says its day.
        val only = idea(link = alma, look = GiftLook(words = "teapot", at = saturday, tried = saturday, kept = product(alma, "Alma", 4800).copy(at = saturday)))
        hits = null; GiftLooks.look(app, only, null, false, shops); assertEquals(look(only).kept?.at, look(only).at)
    }

    @Test fun boughtWithoutAWatchAndGivenAfterIt() = runBlocking {
        val id = idea(); val m = GiftLooks.bought(app, id, null)!!; assertEquals("Marked bought", m.said); assertNull(look(id).bought); assertTrue(look(id).boughtAt > 0)
        m.undo(); assertEquals(ShopGift.IDEA to 0L, row(id).state to look(id).boughtAt)
        GiftLooks.bought(app, id, product(alma, "Alma", 3690)); val bought = row(id)
        val g = GiftLooks.given(app, id)!!; assertEquals(ShopGift.GIVEN to "Alma", row(id).state to look(id).bought?.name)
        g.undo(); assertEquals(bought, row(id))
        GiftLooks.given(app, id); GiftLooks.unmark(app, id); assertEquals("Not given goes back to bought", bought, row(id))
    }
}
