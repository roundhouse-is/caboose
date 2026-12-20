package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.mail.MailHub
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Screenshots of a trip folder with one hand-added paper and no mailbox, and with a failing mailbox. All data is invented. */
class NoMailFolderShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking {
        folders.clear()
        FolderDesk.start.value = null
        FolderDesk.busy.value = emptyMap()
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }

    @After fun tidy(): Unit = runBlocking {
        folders.clear()
        FolderDesk.start.value = null
        FolderDesk.busy.value = emptyMap()
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }

    private fun seed(mode: String, theme: String) = runBlocking {
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
        app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
        id = app.caboose.agent.TripBuild.apply(ctx, mode, theme)
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun count(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().size

    private fun capture(mode: String, state: String, theme: String, scale: Float, tag: String) {
        seed(mode, theme)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        val marker = if (state == "nomail") "Connect mail" else "Try again"
        page.waitUntil(8_000) { count(marker) > 0 }
        assertEquals(0, count("No mail yet"))
        assertEquals(0, count("No mails yet"))
        val bookingNodes = page.onAllNodesWithText("Booking number QK4P2M").fetchSemanticsNodes()
        val orderNodes = page.onAllNodesWithText("Order number 914-5521873306(2)").fetchSemanticsNodes()
        assertEquals(1, bookingNodes.size)
        assertEquals(1, orderNodes.size)
        val a = bookingNodes[0].boundsInRoot
        val b = orderNodes[0].boundsInRoot
        assertTrue("chips must not touch: $a vs $b", a.bottom < b.top || b.bottom < a.top || a.right < b.left || b.right < a.left)
        if (state == "nomail") {
            assertEquals(0, count("Mail is not connected"))
            assertEquals(0, count("Mail checked"))
            assertEquals(0, count("Look now"))
            assertEquals(0, count("Try again"))
            shot("android-$state-$tag-top")
            if (scale > 1f) {
                page.onNodeWithText("1 paper.").performScrollTo()
                shot("android-$state-$tag-mid")
            }
            page.onNodeWithText("Connect mail").performScrollTo()
            shot("android-$state-$tag-bottom")
        } else {
            assertEquals(1, count("Your mailbox could not be reached. New mails may be missing here."))
            shot("android-$state-$tag-top")
            if (scale > 1f) {
                page.onNodeWithText("1 paper.").performScrollTo()
                shot("android-$state-$tag-mid")
            }
            page.onNodeWithText("Look now").performScrollTo()
            shot("android-$state-$tag-bottom")
        }
    }

    @Test fun noMailLightNormal() = capture(app.caboose.agent.TripBuild.NOMAIL, "nomail", "light", 1f, "light-normal")
    @Test fun noMailDarkNormal() = capture(app.caboose.agent.TripBuild.NOMAIL, "nomail", "dark", 1f, "dark-normal")
    @Test fun noMailLightLargest() = capture(app.caboose.agent.TripBuild.NOMAIL, "nomail", "light", 2f, "light-largest")
    @Test fun noMailDarkLargest() = capture(app.caboose.agent.TripBuild.NOMAIL, "nomail", "dark", 2f, "dark-largest")
    @Test fun failMailLightNormal() = capture(app.caboose.agent.TripBuild.FAILMAIL, "failmail", "light", 1f, "light-normal")
    @Test fun failMailDarkNormal() = capture(app.caboose.agent.TripBuild.FAILMAIL, "failmail", "dark", 1f, "dark-normal")
    @Test fun failMailLightLargest() = capture(app.caboose.agent.TripBuild.FAILMAIL, "failmail", "light", 2f, "light-largest")
    @Test fun failMailDarkLargest() = capture(app.caboose.agent.TripBuild.FAILMAIL, "failmail", "dark", 2f, "dark-largest")
}
