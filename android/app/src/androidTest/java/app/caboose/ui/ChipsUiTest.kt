package app.caboose.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipboardManager
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** A tap on a chip copies it, holding one opens its sheet, and holding other words still selects them. */
class ChipsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application

    @Before fun seed() = runBlocking { ChipSeed.seed(app) }
    @After fun tidy() = runBlocking { ChipSeed.clear(app) }

    private fun open() {
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent { CabooseTheme("light") { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
        page.runOnIdle { vmChat.open(ChipSeed.CHAT) }
        page.waitUntil(10_000) { page.onAllNodesWithText("Your trip on Fri 8 Jan:").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun clip(): String? {
        var t: String? = null
        inst.runOnMainSync { t = ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString() }
        return t
    }

    /** Words in a window of their own, such as the bar over a selection, which Compose does not see. */
    private fun onScreen(words: String): Boolean {
        val ui = inst.uiAutomation
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        return ui.windows.any { w -> w.root?.findAccessibilityNodeInfosByText(words)?.isNotEmpty() == true }
    }

    @Test fun aTapCopiesAndAHoldOpensTheSheet() {
        open()
        // A screen reader finds both for each chip, beside Ask about this.
        for (label in listOf("Copy IC 2417", "More for IC 2417", "Ask about this", "Copy Pier Street 12, Kessling")) {
            page.waitUntil(5_000) { page.onAllNodes(ChipSeed.action(label)).fetchSemanticsNodes().isNotEmpty() }
        }
        val train = page.onNode(hasText("IC 2417", substring = true), useUnmergedTree = true)
        train.performTouchInput { click(ChipSeed.at(train, "IC 2417")) }
        page.waitUntil(5_000) { clip() == "IC 2417" }

        train.performTouchInput { longClick(ChipSeed.at(train, "IC 2417")) }
        page.waitUntil(5_000) { page.onAllNodesWithText("Select text").fetchSemanticsNodes().isNotEmpty() }
        for (row in listOf("Copy", "Search the web", "Ask about this")) page.onNodeWithText(row).assertExists()
        assertFalse("the words under the finger are not selected as well", onScreen("Select all"))
        page.onNodeWithText("Ask about this").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("About this part", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNode(hasText("IC 2417"), useUnmergedTree = true).assertExists()
    }

    @Test fun holdingOtherWordsStillSelectsThem() {
        open()
        val desk = page.onNode(hasText("Ticket desk", substring = true), useUnmergedTree = true)
        desk.performTouchInput { longClick(ChipSeed.at(desk, "upstairs")) }
        val end = SystemClock.uptimeMillis() + 5_000
        while (!onScreen("Select all") && SystemClock.uptimeMillis() < end) page.waitForIdle()
        assertTrue("today's selection bar", onScreen("Select all"))
        assertTrue(page.onAllNodesWithText("Select text").fetchSemanticsNodes().isEmpty())
    }
}

/** The chat of the tap to copy tests and pictures. All of it is invented, see docs/design/tap-to-copy.md. */
internal object ChipSeed {
    const val CHAT = "chips-trip"
    const val ANSWER = "Your trip on Fri 8 Jan:\n\n" +
        "- Train `IC 2417`, leaves **08:42** from **platform 5** at Velmora Central\n" +
        "- Arrives **11:15** at Kessling Harbour, platform 2\n" +
        "- Ticket desk: counters 14 to 18, upstairs\n" +
        "- Bikes and big bags: car 9\n" +
        "- Booking `KX7-QM4P`\n" +
        "- It comes in as `RE 3310` from Orlen. If that one runs late, so does yours.\n" +
        "- Harbour exit: `Pier Street 12, Kessling`\n\n" +
        "Questions on the day: `+44 20 7946 0958` or `desk@example.org`."

    suspend fun seed(app: android.app.Application) {
        val now = System.currentTimeMillis()
        AppDb.get(app).dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation(CHAT, "Train to Kessling", now - 60_000, now))
            d.insert(Message(conversationId = CHAT, role = "user", content = "Which train do I take tomorrow, and where do I go?", createdAt = now - 50_000))
            d.insert(Message(conversationId = CHAT, role = "assistant", content = ANSWER, createdAt = now - 40_000))
        }
        // No server: nothing probes one, so no banner says it cannot be reached. Web search counts as there until a list says otherwise.
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), onboarded = true, theme = "light", connectedLine = false) }
    }

    suspend fun clear(app: android.app.Application) {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
    }

    /** The note Android 13 and later show of a copy stays a few seconds, over whatever comes next. */
    fun noteGone(inst: android.app.Instrumentation) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (systemNote(inst) && SystemClock.uptimeMillis() < end) SystemClock.sleep(100)
    }

    /** Whether the system shows its note of what was copied. It is a window of the system that no accessibility tree holds. */
    fun systemNote(inst: android.app.Instrumentation): Boolean {
        val p = inst.uiAutomation.executeShellCommand("dumpsys window windows")
        val out = android.os.ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes().toString(Charsets.UTF_8) }
        return out.lineSequence().any { it.contains("Window{") && it.contains("clipboard", ignoreCase = true) }
    }

    fun action(label: String) = SemanticsMatcher("has the action $label") { n -> n.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == label } == true }

    /** The middle of [words] in the text of [node]. */
    fun at(node: SemanticsNodeInteraction, words: String): Offset {
        val got = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(got)
        val l = got.single()
        val start = l.layoutInput.text.text.indexOf(words)
        check(start >= 0) { "$words is not in ${l.layoutInput.text.text}" }
        val a = l.getBoundingBox(start); val b = l.getBoundingBox(start + words.length - 1)
        return if (a.top == b.top) Offset((a.left + b.right) / 2, a.center.y) else a.center
    }
}
