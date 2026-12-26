package app.caboose.ui

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.RhModel
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Layout assertions and shots for What Caboose may do rows across text sizes and themes. */
class ToolRowsShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application

    @Before fun seed() {
        val server = ModelServer(ModelServer.FIRST, "https://roundhouse.invalid", "Roundhouse")
        val models = listOf(
            RhModel("small-9b", "text", "Small 9B", alias = false, tools = true),
            RhModel("speaks", "speech", "Speaks", alias = false),
        )
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full), keep = false)
        Prefs.get(app).update { it.copy(servers = listOf(server), autoMode = false).choose(ModelJob.Chat, "small-9b").choose(ModelJob.Tts, "speaks") }
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "tool-rows-shots").apply { mkdirs() }.resolve("$name.png").outputStream().use {
            b.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun render(theme: String, scale: Float, content: @androidx.compose.runtime.Composable (AppVm) -> Unit) {
        Prefs.get(app).update { it.copy(theme = theme) }
        lateinit var vmApp: AppVm
        page.runOnIdle { vmApp = AppVm(app).withPage() }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Box(Modifier.fillMaxSize()) { content(vmApp) }
                }
            }
        }
        page.runOnIdle { GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models") }
    }

    private fun assertSettingPosition(name: String, setting: String, stacked: Boolean) {
        val row = page.onAllNodes(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText(name))[0]
        val rowBounds = row.fetchSemanticsNode().boundsInRoot
        val nameNode = page.onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes()
            .first { it.boundsInRoot.top >= rowBounds.top - 2f && it.boundsInRoot.bottom <= rowBounds.bottom + 2f }
        val settingNode = page.onAllNodesWithText(setting, useUnmergedTree = true).fetchSemanticsNodes()
            .first { it.boundsInRoot.top >= rowBounds.top - 2f && it.boundsInRoot.bottom <= rowBounds.bottom + 2f }
        val nameBounds = nameNode.boundsInRoot
        val settingBounds = settingNode.boundsInRoot
        val list = mutableListOf<TextLayoutResult>()
        settingNode.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(list)
        val layout = list.first()
        val rightEdge = settingBounds.left + layout.getLineRight(0)
        if (stacked) {
            assertTrue("$setting should sit below $name ($settingBounds vs $nameBounds)", settingBounds.top >= nameBounds.bottom - 2f)
            assertTrue("$setting should align right (rightEdge=$rightEdge, node=${settingBounds.left}..${settingBounds.right})", settingBounds.right - rightEdge < 4f)
        } else {
            assertTrue("$setting should sit right of $name ($settingBounds vs $nameBounds)", settingBounds.left > nameBounds.right - 2f)
        }
    }

    private fun capture(theme: String, scale: Float, tag: String) {
        val screen = mutableStateOf("What Caboose may do")
        render(theme, scale) { vmApp ->
            val cfg = LocalConfiguration.current
            key(screen.value) {
                SettingsPanes(Win(cfg.screenWidthDp, cfg.screenHeightDp, scale), vmApp, start = screen.value, onBack = {}, onServer = {})
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("Auto mode", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("About me and past chats").performScrollTo()
        assertSettingPosition("About me and past chats", "Acts without asking", stacked = Adaptive.bigFont(scale))
        shot("android-may-do-$theme-$tag")

        page.onNodeWithText("Make an audio clip").performScrollTo()
        shot("android-may-do-end-$theme-$tag")

        page.onAllNodes(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText("About me and past chats"))[0].performScrollTo().performClick()
        try {
            page.waitUntil(5_000) { page.onAllNodesWithText("More", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: Throwable) {
            throw AssertionError("More not found after opening About me and past chats:\n" + page.onRoot(useUnmergedTree = true).printToString(), e)
        }
        page.onAllNodes(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText("More", ignoreCase = true))[0].performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodes(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText("Look in past chats")).fetchSemanticsNodes().isNotEmpty() }
        val searchRow = page.onAllNodes(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText("Look in past chats"))[0]
        searchRow.performScrollTo()
        assertSettingPosition("Look in past chats", "Acts without asking", stacked = Adaptive.bigFont(scale))
        shot("android-memory-$theme-$tag")
    }

    @Test fun lightDefault() = capture("light", 1f, "default")
    @Test fun darkDefault() = capture("dark", 1f, "default")
    @Test fun light120() = capture("light", 1.2f, "120")
    @Test fun dark120() = capture("dark", 1.2f, "120")
    @Test fun light130() = capture("light", 1.3f, "130")
    @Test fun dark130() = capture("dark", 1.3f, "130")
    @Test fun lightLargest() = capture("light", 2f, "largest")
    @Test fun darkLargest() = capture("dark", 2f, "largest")
}
