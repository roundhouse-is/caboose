package app.caboose.ui

import android.graphics.Bitmap
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of Settings, its pages and More, light and dark, normal and largest text. */
class Slice17ShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @Before fun seed() = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearServers() }
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
        val server = ModelServer(ModelServer.FIRST, "http://10.0.2.2:18099/", "Roundhouse")
        val models = listOf(RhModel("small-9b", "text", "Small 9b", alias = false, tools = true), RhModel("voice-2", "speech", "Voice 2", alias = false, tools = false))
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full), keep = false)
        Prefs.get(app).update { it.copy(servers = listOf(server), autoMode = false, toolPerm = mapOf("calendar_read" to "ask"), instructions = "", theme = "light").choose(ModelJob.Chat, "small-9b").choose(ModelJob.Tts, "voice-2") }
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
    }

    @After fun tidy() = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearServers() }
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        Prefs.get(app).update { it.copy(theme = theme) }
        lateinit var vmApp: AppVm
        page.runOnIdle { vmApp = AppVm(app).withPage() }
        val screen = mutableStateOf("")
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    key(screen.value) {
                        Box(Modifier.fillMaxSize()) {
                            val cfg = LocalConfiguration.current
                            SettingsPanes(Win(cfg.screenWidthDp, cfg.screenHeightDp, scale), vmApp, start = screen.value, onBack = {}, onServer = {})
                        }
                    }
                }
            }
        }
        page.runOnIdle { GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models") }
        page.waitUntil(5_000) { page.onAllNodesWithText("What Caboose may do").fetchSemanticsNodes().isNotEmpty() }
        shot("settings-$tag")
        page.runOnIdle { screen.value = "Connections" }
        page.waitUntil(5_000) { page.onAllNodesWithText("Other services", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("connections-$tag")
        page.runOnIdle { screen.value = "What Caboose may do" }
        page.waitUntil(5_000) { page.onAllNodesWithText("Auto mode", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("may-do-$tag")
        page.runOnIdle { Prefs.get(app).update { it.copy(autoMode = true) }; screen.value = "" ; screen.value = "What Caboose may do" }
        page.waitUntil(5_000) { page.onAllNodesWithText("Auto mode", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("may-do-auto-$tag")
        page.runOnIdle { Prefs.get(app).update { it.copy(autoMode = false) } }
        page.runOnIdle { screen.value = "More" }
        page.waitUntil(5_000) { page.onAllNodesWithText("Skills").fetchSemanticsNodes().isNotEmpty() }
        shot("more-$tag")
        page.runOnIdle { screen.value = "Models" }
        page.waitUntil(5_000) { page.onAllNodesWithText("Models", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() && page.onAllNodesWithText("Server", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("server-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
