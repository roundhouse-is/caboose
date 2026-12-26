package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.RhModel
import app.caboose.skills.SkillContent
import app.caboose.skills.SkillRuntime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Settings, Skills opens the list of saved skills, and the switches are one row away. */
class SkillsWayInTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @Before fun seed() = runBlocking {
        val dao = AppDb.get(app).skills()
        dao.skillsOnce().forEach { dao.delete(it.id) }
        SkillRuntime.repo(ctx).create(SkillContent("trip-packing", "Make a packing list for a trip from the weather and the days away.", "1. Ask where and when.\n2. Check the weather.\n3. List what to pack."), "LOCAL", "CREATE", "", 1)
        Catalog.forget(ModelServer.FIRST)
        val server = ModelServer(ModelServer.FIRST, "http://10.0.2.2:18099/", "Roundhouse")
        Catalog.put(ModelServer.FIRST, SavedList(models = listOf(RhModel("small-9b", "text", "Small 9b", alias = false, tools = true)), state = ListState.Full), keep = false)
        Prefs.get(app).update { it.copy(servers = listOf(server), theme = "light").choose(ModelJob.Chat, "small-9b") }
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model")
    }

    @After fun tidy() = runBlocking {
        val dao = AppDb.get(app).skills()
        dao.skillsOnce().forEach { dao.delete(it.id) }
        AppDb.get(app).dao().clearServers()
        Catalog.forget(ModelServer.FIRST)
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun open(theme: String, scale: Float, tag: String) {
        Prefs.get(app).update { it.copy(theme = theme) }
        lateinit var vmApp: AppVm
        page.runOnIdle { vmApp = AppVm(app).withPage() }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Box(Modifier.fillMaxSize()) {
                        val cfg = LocalConfiguration.current
                        SettingsPanes(Win(cfg.screenWidthDp, cfg.screenHeightDp, scale), vmApp, start = "More", onBack = {}, onServer = {})
                    }
                }
            }
        }
        page.runOnIdle { GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model") }
        page.waitUntil(5_000) { page.onAllNodesWithText("Skills").fetchSemanticsNodes().isNotEmpty() }
        page.onAllNodesWithText("Skills")[0].performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("trip-packing").fetchSemanticsNodes().isNotEmpty() }
        shot("skills-list-$tag")
        page.onNodeWithText("Skill settings").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Use skills").fetchSemanticsNodes().isNotEmpty() }
        shot("skills-settings-$tag")
    }

    @Test fun lightNormal() = open("light", 1f, "light-normal")
    @Test fun darkNormal() = open("dark", 1f, "dark-normal")
    @Test fun lightLargest() = open("light", 2f, "light-largest")
    @Test fun darkLargest() = open("dark", 2f, "dark-largest")
}
