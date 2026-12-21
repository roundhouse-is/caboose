package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.browser.BrowserPanelHost
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.shop.PriceRead
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopWatchHost
import app.caboose.shop.WatchDraft
import app.caboose.shop.WatchPick
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of how Add a watch ends: no search answered, no shop found, a page that cannot be read, and the shops found. */
class WatchFindShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val server = MockWebServer()
    private val before = Prefs.get(ctx).value
    @Volatile private var answers = false

    @Before fun up() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = if (answers) MockResponse().setHeader("Content-Type", "application/json").setBody("""{"results":[]}""") else MockResponse().setResponseCode(500)
        }
        server.start()
        Prefs.get(ctx).update { it.copy(searchBy = "searxng", searchLogins = mapOf("searxng" to SearchLogin(server.url("/").toString())), searchFreeFallback = false) }
    }

    @After fun down() {
        ShopDesk.watchSheet.value = null
        fontScale(1f)
        Prefs.get(ctx).update { before }
        server.shutdown()
    }

    /** [on]: a text of the window to take, when the browser stands over the sheet. */
    private fun shot(name: String, on: String? = null) {
        page.waitForIdle()
        val b = page.onNode(if (on == null) isDialog() else isDialog() and hasAnyDescendant(hasText(on))).captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun await(text: String) = page.waitUntil(10_000) { page.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** The sheet is a window of its own, which takes the text size of the phone and not that of the content around it. */
    private fun fontScale(to: Float) {
        inst.uiAutomation.executeShellCommand("settings put system font_scale $to").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        page.waitUntil(10_000) { ctx.resources.configuration.fontScale == to }
    }

    private fun capture(theme: String, scale: Float, tag: String) {
        fontScale(scale)
        page.setContent { CabooseTheme(theme) { ShopWatchHost(); BrowserPanelHost() } }
        ShopDesk.watchSheet.value = ShopDesk.WatchSheet(0, link = "Tern SO-DIMM 2x48 GB")
        await("Find it"); page.onNodeWithText("Find it").performClick()
        await("The web search does not answer"); shot("refused-$tag")
        answers = true
        page.onNodeWithText("Try again").performClick()
        await("found no shop"); shot("nothing-$tag")
        page.onNodeWithText("Add a link").performClick()
        await("Link or product name")
        // An address on the phone itself is never opened, so this page cannot be read without any network.
        ShopDesk.watchSheet.value = ShopDesk.WatchSheet(0, link = "http://127.0.0.1:1/listing")
        await("Read the page"); page.onNodeWithText("Read the page").performClick()
        await("could not read this page"); shot("unread-$tag")
        page.onNodeWithText("Open the page").performClick()
        await("Do what the page asks, then go back."); shot("opened-$tag", on = "Back to the watch")
        page.onNodeWithText("in the chat", substring = true).assertDoesNotExist()
        page.onNodeWithText("Steps", ignoreCase = true).assertDoesNotExist()
        // Coming back reads the page again by itself, so the same end offers the page once more.
        page.onNodeWithText("Back to the watch").performClick()
        await("could not read this page"); await("Open the page")

        fun pick(host: String, cents: Long, delivery: Long, doubt: Boolean = false, stock: String = "") = WatchPick(host, "https://$host/ram", "Tern SO-DIMM 96 GB", PriceRead.Price(cents, "EUR", delivery, -1, availability = stock), ticked = !doubt, doubt = doubt)
        val picks = listOf(pick("pixelmarkt.example", 18990, 490), pick("bytehaus.example", 19990, 0), pick("datamax.example", 21900, -1, stock = "OutOfStock"), pick("halden.example", 17900, -1, doubt = true))
        ShopDesk.watchSheet.value = ShopDesk.WatchSheet(0, draft = WatchDraft(picks[0].url, picks[0].host, "Tern SO-DIMM 2x48 GB", picks[0].price, -1, picks = picks, name = "Tern SO-DIMM 2x48 GB"))
        await("Caboose found 3 shops"); shot("found-$tag")
    }

    @Test fun lightNormal() = capture("light", 1f, "light-normal")
    @Test fun darkLargest() = capture("dark", 2f, "dark-largest")
}
