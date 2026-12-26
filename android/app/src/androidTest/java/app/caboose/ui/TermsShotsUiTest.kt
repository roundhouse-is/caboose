package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.TripBuild
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderWhole
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Shots of the flight terms summary, All terms, the source sheet and the games-console chat answer, light and dark, normal and largest. */
class TermsShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private var vmStore: ViewModelStore? = null

    @Before fun clean() = runBlocking {
        // Two days before the invented flight. Once it is over, its card shows no lines.
        TripBuild.todayOverride = LocalDate.of(2026, 12, 19)
        FolderDesk.dao(ctx).clear()
        AppDb.get(ctx).dao().let { d -> d.clearMessages(); d.clearConversations() }
    }

    @After fun tidy() {
        TripBuild.todayOverride = null
        inst.runOnMainSync { vmStore?.clear(); vmStore = null }
        runBlocking {
            FolderDesk.dao(ctx).clear()
            AppDb.get(ctx).dao().let { d -> d.clearMessages(); d.clearConversations() }
            Prefs.get(ctx).update { it.copy(servers = emptyList(), theme = "") }
        }
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun has(s: String) = page.onAllNodes(hasText(s, substring = true, ignoreCase = true).or(hasContentDescription(s, substring = true, ignoreCase = true))).fetchSemanticsNodes().isNotEmpty()

    private fun folder(theme: String, scale: Float, tag: String) {
        val id = runBlocking { TripBuild.apply(ctx, "terms", theme) }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(10_000) { has("What your ticket allows") }
        page.onAllNodes(hasText("What your ticket allows", substring = true, ignoreCase = true))[0].performScrollTo()
        shot("terms-android-flight-summary-$tag")
        val all = page.onAllNodesWithText("All terms (", substring = true)
        all[0].performScrollTo()
        if (scale > 1.5f) shot("terms-android-flight-summary-$tag-end")
        all[0].performClick()
        page.waitUntil(5_000) { has("Key terms") || has("More terms") }
        shot("terms-android-all-terms-$tag")
        if (scale > 1.5f) {
            page.onAllNodes(hasText("Sources checked", substring = true, ignoreCase = true))[0].performScrollTo()
            shot("terms-android-all-terms-$tag-end")
        }
        val close = page.onAllNodes(hasContentDescription("Close", substring = false))
        if (close.fetchSemanticsNodes().isNotEmpty()) {
            close[close.fetchSemanticsNodes().size - 1].performScrollTo()
            close[close.fetchSemanticsNodes().size - 1].performClick()
        } else page.onAllNodesWithText("All terms (", substring = true)[0].performClick()
        page.waitUntil(5_000) { has("What your ticket allows") && !has("Key terms") }
        val bag = page.onAllNodes(hasText("Checked bag", substring = true))
        bag[0].performScrollTo()
        bag[0].performClick()
        page.waitUntil(5_000) { has("In the paper") }
        shot("terms-android-source-sheet-$tag")
        if (scale > 1.5f) {
            page.onAllNodesWithText("Close", substring = false)[0].performScrollTo()
            shot("terms-android-source-sheet-$tag-end")
        }
    }

    private fun chat(theme: String, scale: Float, tag: String) {
        runBlocking {
            TripBuild.apply(ctx, "terms_chat", theme)
            Prefs.get(ctx).update { it.copy(servers = emptyList(), jobs = emptyMap(), connectedLine = false, theme = theme, chatSeen = emptyMap(), chatUsed = emptyMap()) }
        }
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle {
            val store = ViewModelStore().also { vmStore = it }
            vmApp = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppVm::class.java]
            vmChat = ViewModelProvider(store, object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
            })[ChatVm::class.java]
        }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) }
                    }
                }
            }
        }
        page.runOnIdle { vmChat.open("seed-terms") }
        page.waitUntil(10_000) { has("I did not find any rule") }
        shot("terms-android-chat-answer-$tag")
        if (scale > 1.5f) {
            val offer = page.onAllNodes(hasText("Want me to read it", substring = true, ignoreCase = true))
            if (offer.fetchSemanticsNodes().isNotEmpty()) {
                offer[offer.fetchSemanticsNodes().size - 1].performScrollTo()
                shot("terms-android-chat-answer-$tag-end")
            }
        }
    }

    @Test fun flightLightNormal() = folder("light", 1f, "light-normal")
    @Test fun flightDarkNormal() = folder("dark", 1f, "dark-normal")
    @Test fun flightLightLargest() = folder("light", 2f, "light-largest")
    @Test fun flightDarkLargest() = folder("dark", 2f, "dark-largest")
    @Test fun chatLightNormal() = chat("light", 1f, "light-normal")
    @Test fun chatDarkNormal() = chat("dark", 1f, "dark-normal")
    @Test fun chatLightLargest() = chat("light", 2f, "light-largest")
    @Test fun chatDarkLargest() = chat("dark", 2f, "dark-largest")
}
