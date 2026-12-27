package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.folders.TicketCancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** A mail that cancels the return trip of an invented rail order: the question with the tickets as answers, and the ticket that is marked, with why and Undo. */
class CancelledTicketShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext

    @Before fun clean() = runBlocking { FolderDesk.dao(ctx).clear() }

    @After fun tidy() = runBlocking {
        FolderDesk.dao(ctx).clear()
        Prefs.get(ctx).update { it.copy(servers = emptyList(), theme = "") }
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun has(s: String) = page.onAllNodes(hasText(s, substring = true, ignoreCase = true).or(hasContentDescription(s, substring = true, ignoreCase = true))).fetchSemanticsNodes().isNotEmpty()

    private fun page(mode: String, theme: String, scale: Float): Long {
        val id = runBlocking { TripBuild.apply(ctx, mode, theme) }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        return id
    }
    private fun question(theme: String, scale: Float, tag: String) {
        page(TripBuild.CANCEL_ASK, theme, scale)
        page.waitUntil(10_000) { has(TicketCancel.WHICH) }
        page.onNode(hasText(TicketCancel.NONE_OF_THESE)).performScrollTo()
        shot("cancel-ask-android-$tag")
        page.onNode(hasText("Mail from Nordbahn, 5 Jan", substring = true)).performScrollTo()
        shot("cancel-ask-top-android-$tag")
        assertFalse("no ticket is marked", has("Cancelled in:"))
    }
    private fun marked(theme: String, scale: Float, tag: String) {
        page(TripBuild.CANCELLED, theme, scale)
        page.waitUntil(10_000) { has("Cancelled in: Mail from Nordbahn, 5 Jan") }
        // The way there is next, and the way back that is cancelled does not come after it.
        shot("cancelled-next-android-$tag")
        assertFalse("the cancelled train comes after the next one", has("After that"))
        page.onNode(hasContentDescription("is not cancelled", substring = true)).performScrollTo()
        shot("cancelled-android-$tag")
        for ((name, way) in listOf("stands" to "Ammerfeld Hbf to Nordhafen Hbf, Tue\u00A09\u00A0Feb", "goes" to "Nordhafen Hbf to Ammerfeld Hbf, Sun\u00A014\u00A0Feb")) {
            page.onAllNodes(hasText(way))[0].performScrollTo()
            shot("ticket-$name-android-$tag")
        }
        assertFalse("nothing is asked", has(TicketCancel.WHICH))
    }

    @Test fun questionLight() = question("light", 1f, "light")
    @Test fun questionDark() = question("dark", 1f, "dark")
    @Test fun questionLargest() = question("light", 2f, "largest")
    @Test fun questionDarkLargest() = question("dark", 2f, "dark-largest")
    @Test fun markedDarkLargest() = marked("dark", 2f, "dark-largest")
    @Test fun markedLight() = marked("light", 1f, "light")
    @Test fun markedDark() = marked("dark", 1f, "dark")
    @Test fun markedLargest() = marked("light", 2f, "largest")

    /** A tap on the reason opens the mail that cancels. */
    @Test fun theReasonOpensItsMail() {
        page(TripBuild.CANCELLED, "light", 1f)
        page.waitUntil(10_000) { has("Cancelled in: Mail from Nordbahn, 5 Jan") }
        page.onNode(hasText("Cancelled in: Mail from Nordbahn, 5 Jan", substring = true)).performScrollTo().performClick()
        page.waitUntil(10_000) { has("You get your money back in 14 days") }
    }

    /** The person picks a ticket, takes it back on the ticket, and is asked again. */
    @Test fun anAnswerMarksTheTicketAndUndoAsksAgain() {
        page(TripBuild.CANCEL_ASK, "light", 1f)
        page.waitUntil(10_000) { has(TicketCancel.WHICH) }
        page.onNode(hasContentDescription("It cancels: Nordhafen Hbf to Ammerfeld Hbf", substring = true)).performScrollTo().performClick()
        page.waitUntil(10_000) { has("You said so for: Mail from Nordbahn, 5 Jan") && !has(TicketCancel.WHICH) }
        // The message lies over the end of the page, and over the ticket there.
        page.waitUntil(20_000) { !has("Marked as cancelled") }
        page.onNode(hasContentDescription("is not cancelled", substring = true)).performScrollTo().performClick()
        page.waitUntil(10_000) { has(TicketCancel.WHICH) && !has("You said so for:") }
    }
}
