package app.caboose.ui

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.AboutMe
import app.caboose.agent.buildTail
import app.caboose.bills.BillRow
import app.caboose.data.*
import app.caboose.folders.*
import app.caboose.agent.TripBuild
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

/**
 * What is taken out of About me can be brought back on every way in: the message with Undo is on the screen when the sheet has gone, above
 * the keyboard and the box of a chat. The same as `AboutMeUndoUITests` of the iPhone app. All data is invented.
 */
class AboutMeUndoUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val db get() = AppDb.get(ctx); private val now = System.currentTimeMillis()
    private val online = PackSky.online; private val fact = "Eats no meat"; private var scale = 1f

    @Before fun begin() { clear(); Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true, aboutOff = false, memOn = false) } }
    @After fun end() { font(1f); clear(); PackSky.online = online; TripBuild.todayOverride = null; Prefs.get(ctx).update { it.copy(servers = emptyList()) } }
    private fun clear() = runBlocking { db.dao().let { it.clearMessages(); it.clearConversations(); it.clearMemories() }; db.bills().clear(); db.folders().clear() }

    private fun font(v: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }
    /** Light in normal text and dark in the largest are looked at. */
    private fun show(v: Float, content: @Composable () -> Unit) {
        scale = v; font(v); page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(if (v == 1f) "light" else "dark") { Box(Modifier.fillMaxSize().background(C.bg)) { content() } } }
    }
    private fun shot(name: String) {
        page.waitForIdle(); inst.uiAutomation.waitForIdle(300, 5_000)
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-undo-$name-${if (scale == 1f) "light-normal" else "dark-largest"}.png").outputStream().use { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun keep(text: String = fact, topic: String = "food", id: Long = 0) = runBlocking { db.dao().insert(Memory(id = id, text = text, source = "you", createdAt = now, topic = topic)) }
    private fun kept() = runBlocking { db.dao().memoriesOnce() }
    private fun has(m: SemanticsMatcher) = page.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()
    private fun row(text: String) = hasText(text, substring = true) and hasClickAction()
    private fun press(m: SemanticsMatcher) {
        page.waitUntil(m.description, 10_000) { has(m) }
        page.onAllNodes(m).onFirst().let { n -> runCatching { n.performScrollTo() }; n.performClick() }
    }
    private fun takeOut(text: String) { press(row(text)); press(hasText("Take it out") and hasClickAction()); page.waitUntil("the sheet goes", 10_000) { !has(hasText("Take it out")) } }
    private fun offered(name: String, over: SemanticsMatcher? = null) {
        page.waitUntil("Undo after $name", 5_000) { has(hasText("Undo")) }; shot(name)
        val undo = page.onNodeWithText("Undo"); undo.assertIsDisplayed()
        val end = undo.getUnclippedBoundsInRoot().bottom; val root = page.onAllNodes(isRoot()).onFirst().getUnclippedBoundsInRoot().bottom
        val keys = page.runOnUiThread { ViewCompat.getRootWindowInsets(page.activity.window.decorView)?.getInsets(WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0 }
        assertTrue("Undo is under the keyboard or the bar of the system", end <= root - with(page.density) { keys.toDp() } + 1.dp)
        over?.let { assertTrue("Undo lies on the box", end <= page.onAllNodes(it).onFirst().getUnclippedBoundsInRoot().top + 1.dp) }
    }
    private fun back(was: List<Memory>) { page.onNodeWithText("Undo").performClick(); page.waitUntil("it is back", 5_000) { kept() == was } }

    // ---- the ways in ----

    private fun page(v: Float) { keep(); val was = kept(); show(v) { AboutMePage(onBack = {}, onBackup = {}) }; takeOut(fact); offered("page"); back(was) }
    @Test fun onThePage() = page(1f)
    @Test fun onThePageInTheLargestText() = page(2f)

    private fun topic(v: Float) {
        repeat(6) { keep("Eats no kind of fish, number ${it + 1}") }; val was = kept(); show(v) { AboutMePage(onBack = {}, onBackup = {}) }
        press(hasContentDescription("Show all", substring = true)); takeOut("number 1"); offered("topic"); back(was)
    }
    @Test fun inATopic() = topic(1f)
    @Test fun inATopicInTheLargestText() = topic(2f)

    private fun search(v: Float) {
        keep(); val was = kept(); val chats = ChatVm(app, SavedStateHandle()).withPage()
        show(v) { ChatsScreen(chats, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) }
        page.onNode(hasSetTextAction()).performClick().performTextInput("meat"); takeOut(fact); offered("search"); back(was)
    }
    @Test fun inTheSearch() = search(1f)
    @Test fun inTheSearchInTheLargestText() = search(2f)

    /** A chat that had the one thing in its start and with its question. */
    private fun chat() = runBlocking {
        keep(); db.dao().upsert(Conversation("undo-1", "Dinner on Friday", now, now, sys = "- $fact"))
        val q = db.dao().insert(Message(conversationId = "undo-1", role = "user", content = "What can I cook on Friday?", createdAt = now))
        db.dao().insert(Message(conversationId = "undo-1", role = "assistant", content = "A lentil stew with carrots.", createdAt = now + 1))
        db.turns().put(TurnLog(q, "undo-1", buildTail("What can I cook?", "", kept().map { AboutMe.atEnd(AboutMe.words(it)) }, java.time.ZonedDateTime.now(), ranked = true, most = 9)))
    }
    private fun wentAlong(v: Float) {
        chat(); val was = kept(); val vm = AppVm(app).withPage(); val chats = ChatVm(app, SavedStateHandle()).withPage(); chats.open("undo-1")
        show(v) { ChatScreen(chats, vm, onLibrary = {}, onTalk = {}) }
        press(row("From About me")); takeOut(fact); offered("chat", hasContentDescription("Message")); back(was)
    }
    @Test fun inAChat() = wentAlong(1f)
    @Test fun inAChatInTheLargestText() = wentAlong(2f)

    private fun details(v: Float) {
        chat(); val was = kept(); val chats = ChatVm(app, SavedStateHandle()).withPage(); chats.open("undo-1")
        show(v) { ThreadWithPanel(Win(400, 800, 1f), chats, remember { PanelState(sheet = true, tab = PanelLogic.MEMORY) }) {} }
        takeOut(fact); offered("details"); back(was)
    }
    @Test fun inTheDetailsOfAChat() = details(1f)
    @Test fun inTheDetailsOfAChatInTheLargestText() = details(2f)

    private fun packing(v: Float) {
        PackSky.online = { false }; TripBuild.todayOverride = LocalDate.parse("2027-04-10"); keep("Charger", AboutMe.PACK, 7); val was = kept()
        val trip = runBlocking { db.folders().insert(Folder(name = "Spring in Nordmark", given = "Spring in Nordmark", state = Folder.KEPT, kind = Folder.TRIP, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE,
            trip = TripData(listOf(TripStated("Selvhaven", source = TripStated.LINE)), from = "2027-04-12", to = "2027-04-19", seen = listOf("Selvhaven"), closed = true).text)) }
        show(v) { FolderPage(trip) {} }
        press(row("Packing list")); press(hasContentDescription("More for Charger")); press(row("Change in About me"))
        press(hasText("Take it out") and hasClickAction()); page.waitUntil(10_000) { !has(hasText("When is it on the list?")) }; offered("packing"); back(was)
    }
    @Test fun onThePackingList() = packing(1f)
    @Test fun onThePackingListInTheLargestText() = packing(2f)

    private fun bill(name: String, account: String, days: Int) = runBlocking { db.bills().insert(BillRow(payee = name, account = account, amount = "84.30", currency = "EUR", reference = "", due = "2026-12-28", at = now - days * 86_400_000L, chat = "undo-1")) }
    private fun bills() = runBlocking { db.bills().allOnce() }
    private fun payees() { bill("Musterstrom", "DE71110220330123456789", 1); bill("Musterstrom", "DE71110220330123456789", 31); bill("Stadtwerke Südhang", "DE89370400440532013000", 12) }
    private fun payee(v: Float) {
        payees(); val was = bills(); show(v) { AboutMePage(onBack = {}, onBackup = {}) }; press(row("Payees from your bills")); page.waitUntil(10_000) { has(hasText("Musterstrom", substring = true)) }
        assertFalse("one tap is enough to lose a payee", has(hasContentDescription("Forget", substring = true)))
        press(row("Musterstrom")); page.waitUntil(10_000) { has(hasText("Take it out")) }; shot("payee-sheet"); press(hasText("Take it out") and hasClickAction())
        page.waitUntil(10_000) { bills().size == 1 }; offered("payee")
        // What came since stays.
        bill("Wasserwerk", "DE02120300000000202051", 0); page.onNodeWithText("Undo").performClick(); page.waitUntil(5_000) { bills().size == 4 }; assertEquals(was, bills().filter { it.payee != "Wasserwerk" })
    }
    @Test fun aPayee() = payee(1f)
    @Test fun aPayeeInTheLargestText() = payee(2f)

    // ---- how it goes ----

    /** Turning the phone builds the page anew. The message and its Undo are there again, and leaving the page still ends it. */
    @Test fun itOutlivesATurnOfThePhone() {
        keep(); keep("Likes the window seat", "travel"); val was = kept(); var on by mutableStateOf(true)
        fun put() = page.activityRule.scenario.onActivity { it.setContent { CabooseTheme("light") { if (on) AboutMePage(onBack = {}, onBackup = {}) } } }
        put(); takeOut(fact); page.waitUntil(5_000) { has(hasText("Undo")) }
        page.activityRule.scenario.recreate(); put()
        page.waitUntil("Undo after the turn", 5_000) { has(hasText("Undo")) }; back(was)
        takeOut(fact); page.waitUntil(5_000) { has(hasText("Undo")) }
        page.runOnUiThread { on = false }; page.waitUntil(5_000) { !has(hasText("Undo")) }; page.runOnUiThread { on = true }
        page.waitUntil(5_000) { has(row("window seat")) }; page.waitForIdle(); assertFalse("it came back with the page", has(hasText("Undo"))); assertEquals(1, kept().size)
    }

    /** On About me the message stays past its ten seconds, until the person leaves the page, and the last row can be scrolled free of it. */
    @Test fun itStaysUntilThePageIsLeft() {
        payees(); repeat(9) { keep("Eats no kind of fish, number ${it + 1}", listOf("food", "travel", "home")[it % 3]) }
        show(1f) { AboutMePage(onBack = {}, onBackup = {}) }; takeOut("number 1"); page.waitUntil(5_000) { has(hasText("Undo")) }
        page.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Stored on this", substring = true)); page.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        assertTrue("the last row is under the message", page.onNodeWithText("Not backed up yet", substring = true).getUnclippedBoundsInRoot().bottom <= page.onNodeWithText("Undo").getUnclippedBoundsInRoot().top)
        // The time of an offer runs on the clock of the test.
        page.mainClock.advanceTimeBy(70_000); page.waitForIdle(); assertTrue("it went by itself", has(hasText("Undo")))
        press(row("Payees from your bills")); page.waitUntil(5_000) { !has(hasText("Undo")) }; assertEquals(8, kept().size)
        takeOut("Musterstrom"); takeOut("Stadtwerke"); page.waitUntil(5_000) { has(hasText("Undo")) }; page.onNodeWithText("Undo").performClick()
        page.waitUntil(5_000) { bills().size == 1 }; assertEquals("Undo is for the last one", "Stadtwerke Südhang", bills().single().payee)
    }
}
