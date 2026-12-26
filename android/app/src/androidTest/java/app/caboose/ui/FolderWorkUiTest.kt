package app.caboose.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.WorkBuild
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule

/** Questions asked from a folder page: the box, the sheet, Work, Show all and its search, and what the largest text moves behind Show all. */
class FolderWorkUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private var store: ViewModelStore? = null
    private val shown = mutableStateOf(0L to "")
    private val scale = mutableFloatStateOf(1f)
    private val onPage = mutableStateOf(true)
    private lateinit var exchange: ChatVm

    @After fun tidy() {
        WorkBuild.stop()
        inst.runOnMainSync { store?.clear(); store = null }
        runBlocking {
            FolderDesk.dao(ctx).clear()
            AppDb.get(ctx).dao().let { d -> d.clearMessages(); d.clearConversations() }
            Prefs.get(ctx).update { it.copy(servers = emptyList(), theme = "", chatSeen = emptyMap()) }
        }
    }

    private fun has(s: String) = page.onAllNodes(hasText(s, substring = true, ignoreCase = true).or(hasContentDescription(s, substring = true, ignoreCase = true))).fetchSemanticsNodes().isNotEmpty()
    private fun wait(s: String) = page.waitUntil(10_000) { has(s) }

    private fun open(mode: String) {
        val seeded = WorkBuild.apply(ctx, mode, "light")
        if (store == null) {
            lateinit var appVm: AppVm
            page.runOnIdle {
                val s = ViewModelStore().also { store = it }
                appVm = ViewModelProvider(s, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppVm::class.java]
                exchange = ViewModelProvider(s, object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
                })[ChatVm::class.java]
            }
            shown.value = seeded
            page.setContent {
                val d = LocalDensity.current
                val c = Configuration(LocalConfiguration.current).apply { fontScale = scale.floatValue }
                CompositionLocalProvider(LocalDensity provides Density(d.density, scale.floatValue), LocalConfiguration provides c) {
                    CabooseTheme("light") { if (onPage.value) key(shown.value) { FolderPage(shown.value.first, shown.value.second, exchange, appVm) {} } }
                }
            }
        } else page.runOnIdle { shown.value = seeded }
    }

    @Test fun aNewFolderHasTheBoxAndNoWork() {
        open("new")
        wait("Tell Pension Lind when you arrive")
        assertTrue("the box", has("Message"))
        assertTrue("the box adds too", page.onAllNodes(hasContentDescription("Add")).fetchSemanticsNodes().isEmpty())
        page.onNodeWithText("Add").assertIsDisplayed()
        assertTrue("no Work in a new folder", page.onAllNodesWithText("Work", ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue("Ask about this is gone", !has("Ask about this"))
    }

    @Test fun withoutAServerThereIsNoBoxAndAddStays() {
        open("none")
        wait("Tell Pension Lind when you arrive")
        assertTrue(!has("Message"))
        page.onNodeWithText("Add").assertIsDisplayed()
    }

    @Test fun workShowsWhatNeedsYouTwoRecentAndTheRest() {
        open("busy")
        wait("Needs you · 1")
        page.onAllNodesWithText("Work", ignoreCase = true)[0].performScrollTo()
        assertTrue(has("Late check-in mail to Pension Lind"))
        assertTrue(has("Your server did not answer. Your question is kept."))
        assertTrue("an answer still written", has("Working · 1")); assertTrue(has("Reading 3 of 5 hotel pages")); assertTrue(has("Started "))
        assertTrue(has("Trains back on Monday")); assertTrue(has("Snow on the pass road"))
        assertTrue("only two recent", !has("Packing list"))
        page.onNodeWithContentDescription("9 earlier questions. Show all").performScrollTo().performClick()
        wait("Work · Winter trip to Kornmark")
        assertTrue(has("This week")); assertTrue(has("Earlier"))
        page.onNodeWithContentDescription("Search the questions of this folder").performTextInput("socks")
        wait("Packing list")
        assertTrue("one match", !has("Trains back on Monday"))
        page.onNodeWithContentDescription("Search the questions of this folder").performTextReplacement("glacier")
        wait("No question has these words.")
    }

    @Test fun aRowOpensItsQuestionAndCloseEndsIt() {
        open("busy")
        wait("Trains back on Monday")
        page.onNode(hasContentDescription("Trains back on Monday", substring = true).and(hasClickAction())).scrollOverTheBox(page).performClick()
        wait("Close this question")
        assertTrue("the answer", has("The 10:42 via Ostrelde"))
        page.onNodeWithContentDescription("Close this question").performClick()
        page.waitUntil(10_000) { !has("Close this question") }
        val c = runBlocking { AppDb.get(ctx).dao().exchangesOnce(shown.value.first).first { it.title == "Trains back on Monday" } }
        assertTrue("Close ends the question", c.closedAt > 0)
        assertTrue("it is not a chat of Chats", runBlocking { AppDb.get(ctx).dao().exchangesOnce(0).none { it.id == c.id } })
    }

    @Test fun theBoxOpensANewQuestionThatLeavesNothingWhenNothingWasSaid() {
        open("new")
        wait("Message")
        page.onNodeWithContentDescription("Message").performClick()
        wait("New question")
        page.onNodeWithContentDescription("Close this question").performClick()
        page.waitUntil(10_000) { !has("New question") }
        assertEquals(0, runBlocking { AppDb.get(ctx).dao().exchangesOnce(shown.value.first).size })
        assertTrue(page.onAllNodesWithText("Work", ignoreCase = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun aChangeShowsBeforeAndAfterAndTheNewLine() {
        open("sheet")
        wait("Close this question")
        assertTrue(has("Before: Train back Mon 11 Jan, 10:42 via Ostrelde"))
        assertTrue(has("Now: Train back Mon 11 Jan, 11:42 via Ostrelde"))
        assertTrue("the New line", page.onAllNodesWithText("New", ignoreCase = true).fetchSemanticsNodes().isNotEmpty()); assertTrue(has("The 11:42 has seats left in coach 3."))
        assertTrue("an open question has no closed line", !has("A message goes on with it."))
    }

    @Test fun theAnswerIsTheLastWordsAndTheStepsKeepTheRest() {
        open("steps")
        wait("Added your train ticket")
        assertTrue("the mail by its subject", has("from the mail \"Fwd: Your ticket to Kornmark\""))
        assertTrue("no id on the screen", !has("1-i4471"))
        assertTrue("words before a call are not the answer", !has("I will look in the folder first."))
        assertTrue("done, so nothing keeps going", !has("Keeps going"))
        page.onNodeWithText("4 steps", substring = true).performClick()
        wait("I will look in the folder first.")
        assertTrue("the step is a sentence, and no argument shows", has("Searched the mails of the folder for \"ticket\"") && !has("action:") && !has("words:"))
        assertTrue("a folder by its name", has("I did not find a ticket in the folder. I will now search your mail."))
        assertTrue("no id in the values either", !has("1-i4471"))
        // The stand-in answer of "going" stays until the end of the test, so it comes last.
        open("going")
        wait("Keeps going if you close this.")
    }

    @Test fun aClosedQuestionSaysSoQuietly() {
        open("closed")
        wait("Close this question")
        page.waitUntil(10_000) { has("A message goes on with it.") }
    }

    @Test fun atTheLargestTextRecentGoesBehindShowAll() {
        scale.floatValue = 2f
        open("busy")
        wait("Needs you · 1")
        assertTrue("recent hidden", !has("Snow on the pass road"))
        page.onNodeWithContentDescription("2 recent, 9 earlier. Show all").performScrollTo()
    }

    private fun questions() = runBlocking { AppDb.get(ctx).dao().exchangesOnce(shown.value.first) }
    private fun trains() = questions().first { it.title == "Trains back on Monday" }

    /** The sheet stays open, and 30 minutes pass with nothing from the person: the next message starts a new question. The clock is set, not waited for. */
    @Test fun thirtyQuietMinutesEndTheQuestion() {
        open("sheet")
        wait("Close this question")
        page.waitUntil(10_000) { exchange.messages.value.isNotEmpty() }
        val old = trains().id
        exchange.clock = { System.currentTimeMillis() + 31 * 60_000L }
        page.runOnIdle { exchange.send("And the trains on Tuesday?", emptyList(), "Text") }
        page.waitUntil(10_000) { questions().size == 2 }
        assertTrue("the quiet one is closed", trains().closedAt > 0)
        assertTrue("the new one has the message", questions().any { it.id != old && it.closedAt == 0L })
        assertEquals("the old one is folded above", old, exchange.folded.value)
    }

    /** Within 30 minutes a message goes on with the same question. */
    @Test fun aMessageWithinHalfAnHourGoesOn() {
        open("sheet")
        wait("Close this question")
        page.waitUntil(10_000) { exchange.messages.value.isNotEmpty() }
        exchange.clock = { System.currentTimeMillis() + 29 * 60_000L }
        page.runOnIdle { exchange.send("And the trains on Tuesday?", emptyList(), "Text") }
        page.waitUntil(10_000) { runBlocking { AppDb.get(ctx).dao().conversation(trains().id)!!.updatedAt } > System.currentTimeMillis() - 60_000 }
        assertEquals(1, questions().size)
        assertEquals(0L, trains().closedAt)
    }

    /** Leaving the folder page ends the question open in its sheet. */
    @Test fun leavingThePageEndsTheQuestion() {
        open("sheet")
        wait("Close this question")
        assertEquals(0L, trains().closedAt)
        page.runOnIdle { onPage.value = false }
        page.waitUntil(10_000) { trains().closedAt > 0 }
    }
}
