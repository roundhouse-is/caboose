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

/** Shots of the sheet of a question while its answer is written and when it is done, with the steps open: normal text in light, the largest in dark. */
class FolderStepsShotsTest {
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

    private fun one(scale: Float, t: String, size: String) {
        launch(scale)
        page.runOnIdle { theme.value = t }
        val tag = "$t-$size"
        // Done first: the stand-in answer of "going" stays until the next test.
        seed("steps"); wait("Added your train ticket"); shot("steps-android-done-$tag")
        page.onNode(hasText("4 steps", substring = true)).performClick()
        page.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("I will add it to the folder.", substring = true)); shot("steps-android-done-open-$tag")
        seed("going"); wait("Keeps going if you close this."); shot("steps-android-going-$tag")
        // While it is written the steps stand open.
        page.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Let me read the whole message.", substring = true)); shot("steps-android-going-end-$tag")
    }

    @Test fun normal() = one(1f, "light", "normal")
    @Test fun largest() = one(2f, "dark", "largest")
}
