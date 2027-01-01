package app.caboose.shop

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.AgentEvent
import app.caboose.agent.SearchSource
import app.caboose.agent.ToolRegistry
import app.caboose.agent.ToolStep
import app.caboose.cards.FactCard
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.data.Settings
import app.caboose.notforme.NotForMe
import app.caboose.notforme.NotForMeTool
import app.caboose.notforme.NotSuggestedStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The links the assistant passes to the shop tool, against what the chat really found. All shops are invented and none is asked. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ShopToolLinksTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val dao get() = AppDb.get(app).dao()
    private lateinit var before: Settings
    private val chat = "shop-links"
    private val alma = "https://teehaus-nord.example/alma"; private val fjord = "https://kanneundkrug.example/fjord"; private val madeUp = "https://findall.example/search?q=teapot"

    @Before fun up() = runBlocking {
        TestKeyStore.install(); if (!androidx.work.WorkManager.isInitialized()) androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()); before = Prefs.get(app).value
        // No web search is set up, so a watch by name ends at once.
        Prefs.get(app).update { it.copy(searchBy = "searxng", searchLogins = emptyMap()) }
        dao.upsert(Conversation(id = chat, title = "Gifts", createdAt = 1, updatedAt = 1))
        dao.insert(Message(conversationId = chat, role = "assistant", content = "Two teapots.", createdAt = 2, toolJson = SavedSteps.encode(listOf(search(alma))))); Unit
    }
    @After fun down() = runBlocking { Prefs.get(app).update { before }; dao.deleteConversation(chat); AppDb.get(app).folders().clear(); AppDb.get(app).shop().clearPages() }

    private fun search(url: String) = ToolStep("s", "web.search", status = "done", result = "1. A shop", sources = listOf(SearchSource("A shop", url)))
    private suspend fun run(args: JsonObject, now: List<ToolStep> = emptyList(), of: String = chat): Pair<String, List<AgentEvent>> {
        val shown = mutableListOf<AgentEvent>()
        return ShopTool.run(args, ToolRegistry(app).env(chat = of, before = now) { shown += it }) to shown
    }
    private fun ideas(vararg links: String) = buildJsonObject {
        put("action", "ideas"); put("for", "Mia")
        putJsonArray("ideas") { links.forEach { l -> addJsonObject { put("idea", "Teapot"); put("price", "30 EUR"); if (l.isNotEmpty()) put("link", l) } } }
    }

    /** One from an earlier answer, one from this turn, two that nothing gave, and an idea without any. */
    @Test fun anIdeaKeepsOnlyALinkThatTheChatFound() = runBlocking {
        val (said, shown) = run(ideas(alma, fjord, madeUp, "https://teehaus-nord.example/none", ""), listOf(search(fjord)))
        assertEquals(listOf(alma, fjord, "", "", ""), (shown.single() as AgentEvent.ShopIdeas).note.ideas.map { it.link })
        assertTrue(said, "2 links were left out" in said)
        assertFalse("left out" in run(ideas(alma, "")).first)
    }

    @Test fun nothingFoundMeansNoLink() = runBlocking {
        val (said, shown) = run(ideas(alma), of = "another-chat"); assertEquals("", (shown.single() as AgentEvent.ShopIdeas).note.ideas.single().link); assertTrue(said, "1 link was left out" in said)
    }

    @Test fun aMadeUpListingIsNotRead() = runBlocking {
        val said = run(buildJsonObject { put("action", "check"); put("link", "https://teehaus-nord.example/none") }).first; assertTrue(said, said.startsWith("Nothing was checked"))
    }

    @Test fun aPlaceKeepsOnlyASiteThatTheChatKnows() = runBlocking {
        for ((site, kept) in listOf("www.teehaus-nord.example" to "teehaus-nord.example", "https://guess.example/" to "")) {
            NotForMeTool.run(buildJsonObject { put("name", "Shop $site"); put("site", site) }, ToolRegistry(app).env(chat = chat) {})
            val p = NotSuggestedStore.list(app).first { it.name == "Shop $site" }
            assertEquals(kept, NotForMe.host(p.host)); NotSuggestedStore.remove(app, p)
        }
    }

    /** A page that nothing gave is never read: the watch goes by the name, and without one nothing starts. */
    @Test fun aWatchOnAMadeUpPageGoesByTheName() = runBlocking {
        var step = ToolStep("w", ShopTool.NAME)
        val said = ShopTool.run(buildJsonObject { put("action", "watch"); put("link", madeUp); put("name", "Teapot Alma"); put("mark", "35 EUR") }, ToolRegistry(app).env(step = { step = it(step) }, chat = chat) {})
        val card = step.card!!; val w = AppDb.get(app).shop().priceWatch(card.ref.toLong())!!
        assertEquals(listOf("Teapot Alma", "Teapot Alma", "", 3500L), listOf(w.name, w.words, w.link, w.targetCents))
        assertEquals(FactCard.WATCH to w.createdAt, card.kind to card.at); assertEquals(true, step.acted); assertTrue(said, said.startsWith("The watch \"Teapot Alma\" has started. Web search is off"))
        PriceWatches.undo(app, w.id); val before = AppDb.get(app).shop().priceWatches().size
        assertTrue(run(buildJsonObject { put("action", "watch"); put("link", madeUp) }).first.startsWith("Nothing is watched"))
        assertTrue(run(buildJsonObject { put("action", "watch") }).first.startsWith("Nothing is watched")); assertEquals(before, AppDb.get(app).shop().priceWatches().size)
    }

    @Test fun emptyIdeasHelpsPickInsteadOfInterrogating() = runBlocking {
        val (said, shown) = run(buildJsonObject { put("action", "ideas"); put("for", "Mia") })
        assertTrue(shown.isEmpty())
        assertFalse(said, "Ask the user what the person likes." in said)
        assertTrue(said, "offer one simple pick" in said)
        assertTrue(said, "at most one short question" in said)
        assertTrue(said, "Never invent a price, colour or like" in said)
    }

    @Test fun ideasToolForbidsInventedPricesOrTraits() {
        val desc = ShopTool.def.description
        assertFalse(desc, "each with a price range" in desc)
        assertTrue(desc, "optional price" in desc)
        assertTrue(desc, "Never invent a price, colour or like that neither the user nor Caboose knows." in desc)
        val priceDesc = ShopTool.schema["properties"]!!.jsonObject["ideas"]!!.jsonObject["items"]!!.jsonObject["properties"]!!.jsonObject["price"]!!.jsonObject["description"]!!.jsonPrimitive.content
        assertTrue(priceDesc, priceDesc.startsWith("Optional:"))
        assertFalse(priceDesc, "30 to 50" in priceDesc)
    }
}
