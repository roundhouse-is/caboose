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

    @After fun tidy() {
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
            lateinit var appVm: AppVm; lateinit var exchange: ChatVm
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
                    CabooseTheme("light") { key(shown.value) { FolderPage(shown.value.first, shown.value.second, exchange, appVm) {} } }
                }
            }
        } else page.runOnIdle { shown.value = seeded }
    }

    @Test fun aNewFolderHasTheBoxAndNoWork() {
        open("new")
        wait("Tell Pension Lind when you arrive")
        assertTrue("the box", has("Message"))
        assertTrue("Add is the + of the box", page.onAllNodes(hasContentDescription("Add")).fetchSemanticsNodes().isNotEmpty())
        assertTrue("no Work in a new folder", page.onAllNodesWithText("Work", ignoreCase = true).fetchSemanticsNodes().isEmpty())
        assertTrue("Ask about this is gone", !has("Ask about this"))
    }

    @Test fun withoutAServerThereIsNoBoxAndAddStays() {
        open("none")
        wait("Tell Pension Lind when you arrive")
        assertTrue(!has("Message"))
        page.onNodeWithText("Add").assertExists()
    }

    @Test fun workShowsWhatNeedsYouTwoRecentAndTheRest() {
        open("busy")
        wait("Needs you · 1")
        page.onAllNodesWithText("Work", ignoreCase = true)[0].performScrollTo()
        assertTrue(has("Late check-in mail to Pension Lind"))
        assertTrue(has("Your server did not answer. Your question is kept."))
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
        page.onNode(hasContentDescription("Trains back on Monday", substring = true).and(hasClickAction())).performScrollTo().performClick()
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
}
