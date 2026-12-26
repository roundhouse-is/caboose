package app.caboose.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.UiShow
import app.caboose.actions.ActionBoard
import app.caboose.data.AppDb
import app.caboose.data.Message
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Tables of an answer: a list where the text is long, its taps, the way to a table and back, and pictures with `-e shots 1`. Invented data. */
class TablesUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private var theme by mutableStateOf("light")
    private var said by mutableStateOf("")
    private var written by mutableStateOf(false)

    @After fun tidy() = fontScale(1f)
    private fun fontScale(value: Float) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $value")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }
    private fun draw() = page.setContent { CabooseTheme(theme) { Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { AnswerMark(); Column(Modifier.weight(1f)) { androidx.compose.runtime.key(said) { if (written) Markdown(said, written = true) else AnswerText(said) {} } } }
    } } }
    private fun row(start: String) = page.onNode(SemanticsMatcher("row $start") { n -> n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(start) } })

    @Test fun aLongTableIsAListAndCanBeATable() {
        said = HOTELS; draw()
        row("Harbour House. A night: 89 €. Walk to the ferry: 4 min. Good to know: Breakfast from 6:30").assertHasClickAction().performClick()
        // The whole address comes first.
        page.onNodeWithText("https://example.com/harbour").assertExists(); page.onNodeWithText("Cancel").performClick()
        page.onNodeWithText("Show as a table").performClick()
        page.onNodeWithText("Walk to the ferry", substring = true, useUnmergedTree = true).assertExists()
        page.onNodeWithText("Show as a list").performClick()
        row("The Lantern. A night: 104 €").assertHasClickAction()
    }

    @Test fun aCodeInARowThatOpensKeepsItsOwnTap() {
        val app = ctx.applicationContext as android.app.Application
        runBlocking {
            ChipSeed.seed(app)
            AppDb.get(app).dao().insert(Message(conversationId = ChipSeed.CHAT, role = "assistant", createdAt = System.currentTimeMillis(), content = "Your room.\n\n| Hotel | A night | Good to know |\n|---|---|---|\n| [Harbour House](https://example.com/harbour) | 89 € | Breakfast from 6:30, so you can eat before the first ferry leaves, and the door opens with `KQ7R2M` |"))
        }
        try {
            lateinit var vmApp: AppVm; lateinit var vmChat: ChatVm
            page.runOnIdle { vmApp = AppVm(app); vmChat = ChatVm(app, SavedStateHandle()) }
            page.setContent { CabooseTheme("light") { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
            page.runOnIdle { vmChat.open(ChipSeed.CHAT) }
            page.waitUntil(10_000) { page.onAllNodes(hasText("KQ7R2M", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            val words = page.onNode(hasText("KQ7R2M", substring = true), useUnmergedTree = true)
            words.performTouchInput { click(ChipSeed.at(words, "KQ7R2M")) }
            var clip: String? = null
            page.waitUntil(5_000) { inst.runOnMainSync { clip = ctx.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString() }; clip == "KQ7R2M" }
            page.onNodeWithText("https://example.com/harbour").assertDoesNotExist()
            // Beside the code the row opens.
            words.performTouchInput { click(ChipSeed.at(words, "Breakfast")) }
            page.waitUntil(5_000) { page.onAllNodesWithText("https://example.com/harbour").fetchSemanticsNodes().isNotEmpty() }
        } finally { runBlocking { ChipSeed.clear(app) } }
    }

    @Test fun largeTextHasNoWayToATable() {
        fontScale(2f); said = HOTELS; draw()
        row("Harbour House. A night: 89 €").assertExists(); page.onNodeWithText("Show as a table").assertDoesNotExist()
    }

    @Test fun whileItIsWrittenThereIsNoHalfRowAndNoWayToATable() {
        written = true; said = HOTELS.substringBeforeLast(" the key"); draw()
        row("The Lantern. A night: 104 €").assertExists(); page.onAllNodes(hasContentDescription("Pier Rooms", substring = true)).assertCountEquals(0)
        page.onNodeWithText("Show as a table").assertDoesNotExist()
    }

    @Test fun aRankIsNoTitleAndATitleHoldsForTheRowsBelowIt() {
        said = PICTURES.getValue("rank"); draw()
        row("1. Voltwerk. Data: 10 GB. Price: from 9,99 €").assertHasClickAction(); page.onNodeWithText("1  Voltwerk", useUnmergedTree = true).assertExists()
        page.runOnIdle { said = PICTURES.getValue("above") }
        row("Saturday. From: 13:00").assertExists(); page.onAllNodesWithText("Saturday", useUnmergedTree = true).assertCountEquals(2)
    }

    @Test fun aLongListOpensAndACardFollowsTheSameRule() {
        said = PICTURES.getValue("long"); draw()
        page.onAllNodes(hasContentDescription("Pier 4", substring = true)).assertCountEquals(0)
        page.onNodeWithText("Show all 10 rows").performScrollTo().performClick()
        row("Pier 4. Time: 17:15").assertExists()
    }

    @Test fun aCardShowsAllOfALongCell() {
        val c = UiShow.Table("Hotels", "", listOf("Hotel", "A night", "Area", "Good to know"), listOf(listOf(UiShow.Cell("Harbour House", false), UiShow.Cell("89", true), UiShow.Cell("Old harbour", false), UiShow.Cell("Breakfast from 6:30, so you can eat before the ship leaves", false)), listOf(UiShow.Cell("Pier Rooms", false), UiShow.Cell("76", true), UiShow.Cell("", false), UiShow.Cell("", false))), "Two of them.", 0)
        page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().padding(16.dp)) { CardFrame(c, emptyList()) { TableBody(c.cols, c.rows, c.caption) } } } }
        for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("card-$t-normal") }
        row("Harbour House. A night: 89. Area: Old harbour. Good to know: Breakfast from 6:30, so you can eat before the ship leaves").assertExists()
        assertEquals("nothing says a column without a value", 1, page.onAllNodes(hasContentDescription("Pier Rooms. A night: 76")).fetchSemanticsNodes().size)
        page.onNodeWithText("Show as a table").assertExists()
    }

    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        // Drawn anew for the picture: a picture of the whole screen can be a frame behind.
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun pictures(size: String) {
        assumeTrue(shots); draw()
        for (t in listOf("light", "dark")) for ((name, words) in PICTURES) {
            page.runOnIdle { theme = t; said = words }
            shot("$name-$t-$size")
            if (size == "normal" && name in setOf("many", "6")) { page.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)).fetchSemanticsNodes().firstOrNull()?.let { n -> page.runOnIdle { n.config[SemanticsActions.ScrollBy].action!!(260f, 0f) }; shot("$name-aside-$t-$size") } }
            if (size == "normal" && name == "4") { page.onNodeWithText("Show as a table").performScrollTo().performClick(); shot("4-table-$t-$size") }
        }
    }
    @Test fun picturesNormal() = pictures("normal")
    @Test fun picturesLargest() { assumeTrue(shots); fontScale(2f); pictures("largest") }

    private companion object {
        const val HOTELS = "| Hotel | A night | Walk to the ferry | Good to know |\n|---|---|---|---|\n| **[Harbour House](https://example.com/harbour)** | 89 € | 4 min | Breakfast from 6:30, so you can eat before the first ferry |\n| [The Lantern](https://example.com/lantern) | 104 € | 9 min | Quiet rooms at the back, the front looks on the tram |\n| [Pier Rooms](https://example.com/pier) | 76 € | 15 min | No lift, and after 20:00 the key is in a box |"
        val PICTURES = mapOf(
            "rank" to "Voltwerk has it now.\n\n| # | Shop | Data | Price | Good to know |\n|---|---|---|---|---|\n| 1 | **[Voltwerk](https://example.com/v)** | 10 GB | from 9,99 € | Ends by itself after a month, nothing to cancel |\n| 2 | Kornhaus | 40 GB | - | Opens in January, so the price is not known yet |\n| 3 | Marktfeld | n/a | 19,99 € | The contract runs for two years from the first day |",
            "above" to "Two days, four things.\n\n| Day | From | What is on |\n|---|---|---|\n| Saturday | 9:00 | Market at the harbour, with bread, cheese and fish from the boats, and a band that plays at the gate |\n|  | 13:00 | Concert in the old hall, the doors open an hour before |\n| Sunday | 10:00 | A walk along the coast with a guide, take good shoes |\n|  | 15:00 | Cake in the garden behind the library |",
            "2" to "The library is open on Saturday.\n\n| Day | Open |\n|---|---|\n| Monday to Friday | 9:00 to 18:30 |\n| Saturday | 10:00 to 14:00 |\n| Sunday | Closed |",
            "3" to "Kornhaus is the cheapest. Marktfeld has it today for €36 more.\n\n| Shop | Price | Delivery |\n|---|---:|---|\n| [Voltwerk](https://example.com/v) | €749 | Tomorrow |\n| [Kornhaus](https://example.com/k) | €729 | Wed 30 Dec |\n| [Marktfeld](https://example.com/m) | €765 | Today |\n| [Boltbox](https://example.com/b) | €739 | 2 to 3 days |",
            "4" to "For the first ferry I would take Harbour House.\n\n| Hotel | A night | Walk to the ferry | Good to know |\n|---|---|---|---|\n| **[Harbour House](https://example.com/harbour)** | 89 € | 4 min | Breakfast from 6:30, so you can eat before the first ferry |\n| [The Lantern](https://example.com/lantern) | 104 € | 9 min | Quiet rooms at the back, the front looks on the tram |\n| [Pier Rooms](https://example.com/pier) | 76 € | 15 min | No lift, and after 20:00 the key is in a box |",
            "6" to "The 8:12 needs no change.\n\n| Leaves | Arrives | Train | Changes | Platform | Price |\n|---|---|---|---|---|---|\n| 8:12 | 10:40 | IC 412 | 0 | 3 | 38.90 € |\n| 8:42 | 11:25 | RE 7 | 1 | 7 | 24.00 € |\n| 9:12 | 11:40 | IC 414 | 0 | 3 | 1.038,90 € |",
            "many" to "Heating makes the difference. The rest changes little.\n\n| Use | Jan | Feb | Mar | Apr | May | Jun | Jul | Aug | Sep | Oct |\n|---|---|---|---|---|---|---|---|---|---|---|\n| Heating | 412 | 371 | 298 | 164 | 61 | 0 | 0 | 0 | 48 | 170 |\n| Hot water | 96 | 88 | 94 | 90 | 87 | 82 | 80 | 81 | 85 | 91 |\n| Cooking | 31 | 28 | 33 | 30 | 29 | 27 | 26 | 28 | 30 | 31 |",
            "text" to "Three words in the contract matter.\n\n| Term | What it means | What to do |\n|---|---|---|\n| Deposit | Money that you get back when you hand in the keys at the end | Ask for a receipt, reference `KQ7R2M` |\n| Notice | How long before you leave you have to say so |  |\n| Running costs | Water, heating and the cleaning of the stairs, see [the list](https://example.com/a) or [the law](https://example.com/b) | Compare them with last year |",
            "edge" to "Five stops, all on foot.\n\n| Stop | Time | What is there |\n|---|---|---|\n| Kornmark | 8:15 | The harbour with its fish market and two places for breakfast |\n| Linden Hall | 9:15 | A choir sings here at noon, free of charge |\n| Mill Lane | 10:15 | Old mills along the water, the third one can be visited |\n| Tarn Lighthouse | 11:15 | A steep path, take good shoes and something to drink |\n| North Path | 12:15 | Benches with a view over the whole bay |",
            "long" to "Ten stops, all on foot.\n\n| Stop | Time | What is there |\n|---|---|---|\n| Kornmark | 8:15 | The harbour with its fish market, a small park, a playground and two good places for breakfast |\n| Linden Hall | 9:15 | A choir sings here at noon, free of charge |\n| Mill Lane | 10:15 | Old mills along the water, the third one can be visited |\n| Tarn Lighthouse | 11:15 | A steep path, take good shoes and something to drink |\n| North Path | 12:15 | Benches with a view over the whole bay |\n| Ostrelde | 13:15 | A bakery that closes early in winter |\n| Harrowmere | 14:15 | Change here for the bus back to the harbour |\n| Tindvik | 15:15 | A small museum about ships and the people on them |\n| Ammerfeld | 16:15 | The last stop, with a warm waiting room |\n| Pier 4 | 17:15 | The ferry home, tickets on board |",
        )
    }
}
