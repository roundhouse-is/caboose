package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.ToolLevels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The three-way choice of a tool group: every word is drawn at its own size and whole, at any text size and width. */
class SegmentedLabelTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "label-size-shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private class Drawn(val text: String, val layout: TextLayoutResult, val left: Float, val top: Float, val right: Float, val bottom: Float)

    private fun drawn(words: List<String>): List<Drawn> = words.map { w ->
        val node = page.onAllNodesWithText(w, ignoreCase = true, useUnmergedTree = true).fetchSemanticsNodes().first()
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        val b = node.boundsInRoot
        Drawn(w, out.first(), b.left, b.top, b.right, b.bottom)
    }

    private fun levelWords() = ToolLevels.levels.map(::levelWord)

    /** What is wrong with the words as drawn, empty when all is well. */
    private fun faults(words: List<String>, widthDp: Int, tag: String): List<String> {
        val all = drawn(words)
        val gutter = 16 * ctx.resources.displayMetrics.density
        // The box has 16 dp of padding on each side: a word that stands in it is outside.
        val edge = widthDp * ctx.resources.displayMetrics.density - gutter
        val sizes = all.map { it.layout.layoutInput.style.fontSize.value }.toSet()
        val out = mutableListOf<String>()
        all.forEach { d ->
            val why = "$tag: '${d.text}'"
            val size = d.layout.layoutInput.style.fontSize.value
            // didOverflowWidth is true for a one-line text that fits, in a flow of choices, so the width it needs is compared with the width it got.
            if (d.layout.isLineEllipsized(0) || d.layout.multiParagraph.maxIntrinsicWidth > d.layout.size.width + 1f) out += "$why is cut off (needs ${d.layout.multiParagraph.maxIntrinsicWidth} px, has ${d.layout.size.width})"
            if (d.layout.lineCount != 1) out += "$why is not on one line"
            if (d.left < gutter - 1f || d.right > edge + 1f) out += "$why leaves its place (${d.right} of $edge px)"
            // The style of the control is 12 sp in small caps, or 14 sp as a choice of its own: never below.
            if (size < 12f) out += "$why is drawn at $size sp, smaller than its style"
        }
        if (sizes.size != 1) out += "$tag: the words are not drawn at one size: $sizes"
        return out
    }

    private fun run(scale: Float, tag: String, words: List<String> = levelWords(), what: String = "level", themes: List<String> = listOf("light", "dark"), widths: List<Int> = listOf(320, 411), content: @androidx.compose.runtime.Composable () -> Unit = { LevelPicker("auto", 3) {} }) {
        var theme by mutableStateOf("light")
        var width by mutableStateOf(320)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                key(theme, width) {
                    CabooseTheme(theme) {
                        Box(Modifier.width(width.dp).background(C.bg).padding(16.dp)) { Column { content() } }
                    }
                }
            }
        }
        val bad = mutableListOf<String>()
        for (w in widths) for (t in themes) {
            theme = t; width = w
            page.waitForIdle()
            shot("android-$what-$t-${w}dp-$tag")
            bad += faults(words, w, "$what $tag $t ${w}dp")
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun normal() = run(1f, "100")
    @Test fun medium() = run(1.2f, "120")
    @Test fun large() = run(1.3f, "130")
    @Test fun beyondLarge() = run(1.5f, "150")
    @Test fun largest() = run(2f, "largest")

    // The other places that use the control, with the words they give it.
    private val others = mapOf(
        "look" to listOf("System", "Dark", "Light"),
        "backup" to listOf("Off", "Daily", "Weekly", "Monthly"),
        "where" to listOf("Folder", "Google Drive"),
        "key" to listOf("Passphrase", "Generated key"),
        "ports" to listOf("TLS 465", "STARTTLS 587"),
        "days" to listOf("7 days", "30 days", "90 days"),
        "via" to listOf("SMS", "WhatsApp"),
        "share" to listOf("This answer", "Whole chat"),
        "money" to listOf("EUR", "USD", "CHF", "GBP"),
        "turn" to listOf("Yours", "Theirs"),
        "repeat" to listOf("Daily", "Weekdays", "Weekly", "Once"),
        "weekday" to listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
        "speed" to SpeechSpeed.all.map { it.first },
        "panel" to PanelLogic.tabs,
        "screens" to listOf("Ask first", "Allowed", "Off"),
    )

    private fun runOthers(scale: Float, tag: String) {
        var which by mutableStateOf("look")
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                key(which) { CabooseTheme("light") { Box(Modifier.width(320.dp).background(C.bg).padding(16.dp)) { Column { Segmented(others.getValue(which), others.getValue(which).first()) {} } } } }
            }
        }
        val bad = mutableListOf<String>()
        for (k in others.keys) {
            which = k
            page.waitForIdle()
            shot("android-other-$k-$tag")
            bad += faults(others.getValue(k), 320, "$k $tag")
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun othersNormal() = runOthers(1f, "100")
    @Test fun othersLarge() = runOthers(1.3f, "130")
    @Test fun othersLargest() = runOthers(2f, "largest")

    /** Both shapes: a tap picks the choice, it is the one selected, and TalkBack hears a tab. */
    @Test fun bothShapesPickAndAnnounce() {
        val shapes = listOf(listOf("Off", "Daily"), listOf("Acts without asking", "Asks first", "Off"))
        var which by mutableStateOf(0)
        var picked by mutableStateOf("")
        var sel by mutableStateOf("")
        page.setContent {
            CabooseTheme("light") {
                key(which) {
                    Box(Modifier.width(320.dp).background(C.bg).padding(16.dp)) { Column { Segmented(shapes[which], sel) { picked = it; sel = it } } }
                }
            }
        }
        for (i in shapes.indices) {
            which = i; picked = ""; sel = shapes[i].first()
            page.waitForIdle()
            val words = shapes[i]
            val last = words.last()
            val tab = androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText(last, ignoreCase = true)
            page.onNode(tab).assert(androidx.compose.ui.test.SemanticsMatcher("is a Tab") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.Tab })
            page.onNode(tab).performClick()
            assertEquals("shape $i: the tap picks the choice", last, picked)
            page.onNode(tab).assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, true))
            page.onNode(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText(words.first(), ignoreCase = true)).assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Selected, false))
            assertTrue("shape $i is a selectable group", page.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("group") { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.SelectableGroup) != null }).fetchSemanticsNodes().isNotEmpty())
        }
    }
}
