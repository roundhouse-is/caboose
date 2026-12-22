package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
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
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Shots of a folder's Work, Show all, the sheet of a question, a change and the closed line: light and dark in one launch per text size. */
class FolderWorkShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private var store: ViewModelStore? = null
    private val shown = mutableStateOf(0L to "")
    private val theme = mutableStateOf("light")

    @After fun tidy() {
        WorkBuild.stop()
        inst.runOnMainSync { store?.clear(); store = null }
        runBlocking {
            FolderDesk.dao(ctx).clear()
            AppDb.get(ctx).dao().let { d -> d.clearMessages(); d.clearConversations() }
            Prefs.get(ctx).update { it.copy(servers = emptyList(), theme = "", chatSeen = emptyMap()) }
        }
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun has(s: String) = page.onAllNodes(hasText(s, substring = true, ignoreCase = true).or(hasContentDescription(s, substring = true, ignoreCase = true))).fetchSemanticsNodes().isNotEmpty()
    private fun wait(s: String) = page.waitUntil(10_000) { has(s) }

    private fun launch(scale: Float) {
        lateinit var appVm: AppVm; lateinit var exchange: ChatVm
        page.runOnIdle {
            val s = ViewModelStore().also { store = it }
            appVm = ViewModelProvider(s, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppVm::class.java]
            exchange = ViewModelProvider(s, object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
            })[ChatVm::class.java]
        }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme.value) { key(shown.value, theme.value) { FolderPage(shown.value.first, shown.value.second, exchange, appVm) {} } }
            }
        }
    }

    private fun seed(mode: String) { val s = WorkBuild.apply(ctx, mode, theme.value); page.runOnIdle { shown.value = s } }

    private fun all(scale: Float, size: String) {
        launch(scale)
        for (t in listOf("light", "dark")) {
            page.runOnIdle { theme.value = t }
            val tag = "$t-$size"
            seed("new"); wait("Tell Pension Lind when you arrive"); shot("work-android-new-folder-$tag")
            page.onNodeWithContentDescription("Message").performClick(); wait("New question"); shot("work-android-sheet-new-$tag")
            page.onNodeWithContentDescription("Close this question").performClick(); page.waitUntil(10_000) { !has("New question") }
            seed("busy"); wait("Needs you · 1"); shot("work-android-page-$tag")
            page.onAllNodesWithText("Work", ignoreCase = true)[0].performScrollTo(); shot("work-android-page-work-$tag")
            page.onNode(hasContentDescription("Show all", substring = true)).performScrollTo(); shot("work-android-page-work-end-$tag")
            page.onNode(hasContentDescription("Cheaper room for the second night", substring = true).and(hasClickAction())).performScrollTo(); shot("work-android-working-row-$tag")
            page.onNode(hasContentDescription("Cheaper room for the second night", substring = true).and(hasClickAction())).performClick(); wait("Close this question"); shot("work-android-sheet-working-$tag")
            page.onNodeWithContentDescription("Close this question").performClick(); page.waitUntil(10_000) { !has("Close this question") }
            seed("all"); wait("This week"); shot("work-android-show-all-$tag")
            page.onNodeWithContentDescription("Search the questions of this folder").performTextInput("glacier"); wait("No question has these words."); shot("work-android-show-all-none-$tag")
            seed("failed"); wait("Try again"); shot("work-android-failed-$tag")
            seed("sheet"); wait("Close this question"); page.waitUntil(10_000) { has("Changed in the folder") }
            page.onNode(hasText("Changed in the folder")).performScrollTo(); shot("work-android-sheet-change-$tag")
            seed("pasted"); wait("Close this question"); page.waitUntil(10_000) { has("Noted 4 things in the folder") }
            page.onNode(hasText("Noted 4 things in the folder")).performScrollTo().performClick()
            wait("IT training")
            page.onNode(hasText("IT training", substring = true)).performScrollTo(); shot("work-android-sheet-pasted-$tag")
            seed("sheet"); wait("Close this question")
            page.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("coach 3", substring = true)); shot("work-android-sheet-new-line-$tag")
            seed("closed"); wait("Close this question")
            page.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("A message goes on with it.", substring = true)); shot("work-android-sheet-closed-$tag")
            seed("none"); wait("Tell Pension Lind when you arrive"); shot("work-android-no-server-$tag")
        }
    }

    @Test fun normal() = all(1f, "normal")
    @Test fun largest() = all(2f, "largest")

    /** The card of the pasted plan noted on both days, with Undo, light and dark, normal and largest text. */
    private fun pasted(scale: Float, size: String) {
        launch(scale)
        for (t in listOf("light", "dark")) {
            page.runOnIdle { theme.value = t }
            val tag = "$t-$size"
            seed("pasted"); wait("Close this question"); page.waitUntil(10_000) { has("Noted 4 things in the folder") }
            page.onNode(hasText("Noted 4 things in the folder")).performScrollTo().performClick()
            wait("IT training")
            page.onNode(hasText("IT training", substring = true)).performScrollTo()
            shot("pasted-android-$tag")
        }
    }
    @Test fun pastedNormal() = pasted(1f, "normal")
    @Test fun pastedLargest() = pasted(2f, "largest")
}
