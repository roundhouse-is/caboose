package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import java.io.File

/** What Settings, About says about the line to a computer, and the page with its packages. With `-e shots` it also takes pictures, at the text size of the phone. */
@OptIn(ExperimentalTestApi::class)
class LineLicencesUiTest {
    @get:Rule val page = createComposeRule()
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    private fun keep(name: String, picture: Bitmap) {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val size = if (ctx.resources.configuration.fontScale > 1.5f) "largest" else "normal"
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name-$size.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The whole screen, because the page with the packages is a window of its own. */
    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        keep(name, InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
    }

    private fun walk(theme: String) {
        page.setContent { CabooseTheme(theme) { Column(Modifier.fillMaxSize().background(C.bg).padding(16.dp)) { LineCredits() } } }
        page.onNodeWithText("This version does not use it yet.", substring = true).assertIsDisplayed()
        if (shots) keep("licences-about-$theme", page.onRoot().captureToImage().asAndroidBitmap())
        page.onNodeWithText(LineLicences.TITLE).performClick()
        page.waitUntilAtLeastOneExists(hasText("made of these packages", substring = true), 30_000)
        shot("licences-top-$theme")
        page.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("tendril-core", substring = true))
        page.onNodeWithText("tendril-core", substring = true).assertIsDisplayed()
        shot("licences-tendril-$theme")
        page.onNodeWithContentDescription("Back").performClick()
        page.onNodeWithText(LineLicences.TITLE).assertIsDisplayed()
    }

    @Test fun light() = walk("light")
    @Test fun dark() = walk("dark")
}
