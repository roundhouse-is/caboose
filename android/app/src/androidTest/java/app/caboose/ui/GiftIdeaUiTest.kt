package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.folders.Folder
import app.caboose.shop.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** The own page of a gift idea, from its row in Your shopping, and pictures of each state with the argument `shots`. Invented people and shops, and a web search of the test's own. */
class GiftIdeaUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val db = AppDb.get(ctx)
    private val server = MockWebServer()
    private val before = Prefs.get(ctx).value
    private var folder = 0L

    @Before fun up() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setHeader("Content-Type", "application/json").setBody("""{"results":[]}""")
        }
        server.start(); search(true)
        runBlocking { folder = db.folders().insert(Folder(name = "Your shopping", state = Folder.KEPT, createdAt = 1)); db.shop().putPage(ShopPage(folderId = folder, role = ShopPage.SHOPPING)) }
    }
    @After fun down() {
        GiftDesk.giftOpen.value = null; GiftLooks.live.value = emptyMap(); fontScale(1f)
        runBlocking { db.folders().drop(folder) }
        Prefs.get(ctx).update { before }; server.shutdown()
    }
    private fun search(on: Boolean) = Prefs.get(ctx).update { it.copy(servers = emptyList(), jobs = emptyMap(), searchBy = "searxng", searchFreeFallback = false,
        searchLogins = if (on) mapOf("searxng" to SearchLogin(server.url("/").toString())) else emptyMap()) }
    private fun fontScale(to: Float) {
        inst.uiAutomation.executeShellCommand("settings put system font_scale $to").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        page.waitUntil(10_000) { ctx.resources.configuration.fontScale == to }
    }

    private val now = LocalDate.now().atTime(14, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val day = 86_400_000L
    private fun p(name: String, host: String, cents: Long, delivery: Long, doubt: Boolean = false, at: Long = now) = GiftProduct(name, host, "https://$host/p", cents, delivery, at = at, doubt = doubt)
    private val alma = p("Teapot Alma 1.2 l, glass, with a warmer", "teehausnord.example", 3690, 0)
    private val fjord = p("Teapot Fjord with a warmer", "kanneundkrug.example", 3950, 490)
    private val lumi = p("Glass teapot Lumi 1.5 l and warmer", "millstreet.example", 4800, -1)
    private val doubts = listOf(p("Tea warmer without a pot, steel", "copperlane.example", 1990, 390, true), p("Teapot Alma 0.6 l", "teapoint.example", 2450, 0, true))
    private val all = GiftLook("glass teapot with a warmer", now, listOf(alma, fjord, lumi) + doubts, 9, now)

    private fun idea(look: GiftLook?, idea: String = "Glass teapot with a warmer", link: String = "", state: String = ShopGift.IDEA, price: String = "30 to 70 EUR") = runBlocking {
        db.shop().insertGift(ShopGift(folderId = folder, occasion = ShopGift.BIRTHDAY, title = "Mia's birthday", day = "2027-01-16", eventKey = "cal1:mia", person = "", idea = idea, price = price, link = link, state = state, createdAt = System.currentTimeMillis(), look = look?.encode().orEmpty()))
    }
    private fun gift(id: Long) = runBlocking { db.shop().gift(id)!! }

    private fun content(theme: String = "light") = page.setContent {
        CabooseTheme(theme) {
            val gifts by remember { db.shop().giftsFlow(folder) }.collectAsState(emptyList()); val snack = remember { SnackbarHostState() }
            Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { ShopGiftsPart(folder, false, gifts, snack) }
                PassingMessage(snack, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
            }
            GiftPageHost()
        }
    }
    /** The words of a section are drawn in capitals. */
    private fun await(text: String) = page.waitUntil(text, 10_000) { page.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    private fun gone(text: String) = page.waitUntil(10_000) { page.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isEmpty() }

    /** A tap on the row, all prices watched with Undo, and bought with the choice of the product. */
    @Test fun theRowOpensThePageAndTheWatchAndBoughtGoBack() {
        val id = idea(all); content()
        await("From 36.90"); page.onNodeWithText("Glass teapot with a warmer").performClick()
        await("Cheapest first"); page.onNodeWithText("This one").assertDoesNotExist()
        page.onNodeWithText("Watch these prices").performClick(); await("Watching 3 items"); await("Stop watching")
        page.onNodeWithText("Undo").performClick(); gone("Stop watching"); assertEquals(0L, gift(id).watchId)
        page.onNodeWithText("Watch these prices").performClick(); await("Stop watching")
        page.onNodeWithText("Bought it").performClick(); await("Which one did you buy?")
        page.onAllNodesWithText("Teapot Fjord with a warmer").onLast().performClick()
        await("Its prices are no longer watched."); await("You bought"); page.onNodeWithText("Open the shop").assertDoesNotExist()
        page.onNodeWithText("Undo").performClick(); await("Stop watching"); assertEquals(ShopGift.IDEA, gift(id).state)
    }

    /** The first tap looks by itself, and the words of a second look can be changed while the idea keeps its name. */
    @Test fun theFirstTapLooksAndOtherWordsCanBeTried() {
        val id = idea(null); content()
        await("About 30 to 70 EUR"); page.onNodeWithText("Glass teapot with a warmer").performClick()
        await("No shop with a price found"); assertEquals(2, server.requestCount)
        page.onNode(hasSetTextAction()).performTextReplacement("Teekanne für Café"); page.onNodeWithText("Look again").performClick()
        page.waitUntil(10_000) { server.requestCount == 4 && GiftLook.of(gift(id).look).words == "Teekanne für Café" }
        assertEquals("Glass teapot with a warmer", gift(id).idea)
    }

    /** A row of the last release that was bought and never opened: Not bought makes an idea of it, and the page looks for the first time. */
    @Test fun notBoughtLooksWhenNobodyLookedYet() {
        val id = idea(null, state = ShopGift.BOUGHT); content()
        await("Bought"); page.onNodeWithText("Glass teapot with a warmer").performClick(); await("Not bought"); assertEquals(0, server.requestCount)
        page.onNodeWithText("Not bought").performClick(); await("No shop with a price found"); assertEquals(2, server.requestCount); assertEquals(ShopGift.IDEA, gift(id).state)
    }

    private fun shot(name: String, long: Boolean = false) {
        fun take(n: String) {
            page.waitForIdle(); inst.uiAutomation.waitForIdle(300, 5_000)
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$n.png").outputStream().use { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        take(name)
        if (!long) return
        val inPage = hasScrollAction() and hasAnyAncestor(isDialog())
        val list = page.onAllNodes(if (page.onAllNodes(inPage).fetchSemanticsNodes().isNotEmpty()) inPage else hasScrollAction()).onFirst()
        val range = list.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
        var i = 0
        while (range.value() < range.maxValue()) { list.performTouchInput { swipeUp(bottom * 0.9f, bottom * 0.2f, 600) }; page.waitForIdle(); take("$name-${'b' + i++}") }
    }

    private fun pictures(theme: String, scale: Float, tag: String) {
        assumeTrue(shots); fontScale(scale); content(theme)
        val old = now - 5 * day; val oldDay = GiftPage.day(old, "")
        val big = scale > 1f
        var n = 10
        fun state(name: String, id: Long, text: String, live: GiftLooks.Live? = null, then: () -> Unit = {}) {
            if (live != null) GiftLooks.live.value = mapOf(id to live)
            GiftDesk.giftOpen.value = id; await(text); shot("${++n}-$name-$tag", big); then()
            GiftDesk.giftOpen.value = null; GiftLooks.live.value = emptyMap(); page.waitForIdle()
        }
        // The rows of the list first.
        idea(null, "Linen apron", price = "45 EUR"); val w = idea(all.copy(found = listOf(p("Bread knife Olive", "millstreet.example", 4400, -1))), "Bread knife with an olive wood handle"); runBlocking { GiftLooks.watch(ctx, w) }
        idea(null, "Merino hiking socks", state = ShopGift.BOUGHT); idea(null, "Harbour Lanterns board game", state = ShopGift.GIVEN); idea(null, "Star map of her birthday", price = "")
        idea(GiftLook("cape", old, listOf(p("Rain cape", "birchlane.example", 4800, 0, at = old)), 4, old), "Rain cape for the bike")
        val found = idea(all)
        await("Watching 1 item"); shot("10-list-$tag", big)

        state("looking", idea(null), "5 of 9", GiftLooks.Live("glass teapot with a warmer", 5, 9))
        state("looking-again", found, "5 of 9", GiftLooks.Live("glass teapot blue", 5, 9))
        state("found", found, "Cheapest first") {
            page.onAllNodesWithContentDescription("More for Teapot Fjord with a warmer").onLast().performScrollTo().performClick(); await("Bought this one"); shot("${++n}-menu-product-$tag"); page.onNodeWithText("Bought this one").performClick(); await("Undo"); page.onNodeWithText("Undo").performClick(); await("Look again")
            page.onAllNodesWithContentDescription("More for Glass teapot with a warmer").onLast().performClick(); await("Take it out"); shot("${++n}-menu-page-$tag"); page.onAllNodesWithText("Given").onLast().performClick(); await("Undo"); page.onNodeWithText("Undo").performClick(); await("Look again")
            page.onNodeWithText("Look again").performScrollTo().performClick(); await("Only these words go"); shot("${++n}-again-sheet-$tag"); page.onNodeWithText("Cancel").performClick(); gone("Only these words go")
            page.onNodeWithText("Bought it").performScrollTo().performClick(); await("Something else"); shot("${++n}-which-one-$tag"); page.onNodeWithText("Something else").performScrollTo().performClick()
            await("Marked bought"); shot("${++n}-bought-other-$tag"); page.onNodeWithText("Undo").performClick(); await("Look again")
        }
        state("only-in-doubt", idea(all.copy(found = doubts)), "Not sure these fit")
        val link = "https://millstreet.example/p"
        state("kept", idea(all.copy(found = listOf(alma, fjord), kept = lumi), link = link), "The page you kept")
        state("kept-unread", idea(all.copy(found = listOf(alma, fjord), keptFault = ShopWatch.NOPRICE, byHand = true), link = link), "The page you kept")
        val watched = idea(all); runBlocking { GiftLooks.watch(ctx, watched) }
        state("watched", watched, "Stop watching")
        state("bought", idea(all.copy(bought = fjord, boughtAt = now), state = ShopGift.BOUGHT), "You bought")
        state("given", idea(all.copy(bought = fjord, boughtAt = now), state = ShopGift.GIVEN), "Not given")
        state("broad", idea(GiftLook("something for the garden", tried = now, fault = GiftLook.BROAD), "Something for the garden"), "Many things would fit")
        state("nothing", idea(GiftLook("glass teapot with a warmer", tried = now, read = 8, fault = GiftLook.NOTHING)), "No shop with a price")
        state("silent", idea(GiftLook("glass teapot with a warmer", tried = now, fault = GiftLook.SILENT)), "does not answer")
        state("cut-short", idea(GiftLook("glass teapot with a warmer", tried = now, fault = GiftLook.STOPPED)), "cut short")
        state("second-look-failed", idea(all.copy(at = old, tried = now, fault = GiftLook.SILENT, found = all.found.map { it.copy(at = old) })), oldDay)
        search(false)
        state("search-off", idea(null), "Web search is off") { page.onNodeWithText("Add a link").performScrollTo().performClick(); await("Link of the shop page"); shot("${++n}-add-link-$tag"); page.onNodeWithText("Cancel").performClick(); gone("Link of the shop page") }
        state("search-off-kept", idea(GiftLook("glass teapot", now, tried = now, kept = lumi), link = link), "The page you kept")
        search(true)
        state("kept-older", idea(all.copy(found = listOf(alma, fjord), kept = lumi.copy(at = old)), link = link), "Price from")
    }
    @Test fun picturesLight() = pictures("light", 1f, "light-normal")
    @Test fun picturesDark() = pictures("dark", 2f, "dark-largest")
}
