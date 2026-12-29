package app.caboose.ui

import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.TripData
import app.caboose.folders.TripFrame
import app.caboose.folders.TripStated
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs

/** Change the trip: each day is a button that says it, peer pairs keep their order, and Remove asks first. All data is invented. */
class TripFrameSheetUiTest {
    @get:Rule val rule = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val today = LocalDate.of(2026, 12, 20)
    private val data = TripData(listOf(TripStated("Selvhaven", "2026-12-23", "2026-12-26", TripStated.MINE)))
    private val frame = TripFrame.of(data, emptyList(), "Selvhaven trip December 2026", emptyList(), today)

    @After fun restoreFont() {
        setFontScale(1f)
    }

    private fun setFontScale(scale: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $scale")).use { it.readBytes() }
        rule.waitUntil(10_000) { abs(ctx.resources.configuration.fontScale - scale) < 0.05f }
    }

    private fun bounds(spoken: String): Rect =
        rule.onNode(hasContentDescription(spoken), useUnmergedTree = false).fetchSemanticsNode().boundsInRoot

    private fun assertBefore(firstSpoken: String, secondSpoken: String) {
        // Scroll to the second button so both sit inside the scroll viewport above the pinned footer.
        rule.onNode(hasContentDescription(secondSpoken), useUnmergedTree = false).performScrollTo()
        val first = bounds(firstSpoken)
        val second = bounds(secondSpoken)
        assertTrue("Expected '$firstSpoken' to have layout bounds ($first)", !first.isEmpty)
        assertTrue("Expected '$secondSpoken' to have layout bounds ($second)", !second.isEmpty)
        val sameRow = abs(first.center.y - second.center.y) < minOf(first.height, second.height) / 2f
        if (sameRow) {
            assertTrue("Expected '$firstSpoken' left of '$secondSpoken' ($first vs $second)", first.left < second.left)
        } else {
            assertTrue("Expected '$firstSpoken' above '$secondSpoken' ($first vs $second)", first.top < second.top)
        }
    }

    private fun assertPeerPairOrders() {
        assertBefore("Day you arrive in Selvhaven", "Day you leave Selvhaven")
        assertBefore("Day you arrive at the new stop", "Day you leave the new stop")
        assertBefore("First day of the trip", "Last day of the trip")
    }

    @Test fun removeAsksFirstAndKeepItKeeps() {
        var saved: TripData? = null
        rule.setContent { CabooseTheme("light") { TripFrameSheet(frame, data, today, onClose = {}, onSave = { saved = it }) } }
        rule.onNodeWithText("Remove").performClick()
        rule.onNodeWithText("Remove Selvhaven?").assertExists()
        rule.onNodeWithText("Keep it").performClick()
        assertEquals(0, rule.onAllNodesWithText("Remove Selvhaven?").fetchSemanticsNodes().size)
        rule.onNodeWithText("Save").performClick()
        assertEquals(listOf("Selvhaven"), saved!!.stops.map { it.place })
    }

    @Test fun peerButtonPairsKeepOrderAtNormalText() {
        setFontScale(1f)
        rule.setContent { CabooseTheme("light") { TripFrameSheet(frame, data, today, onClose = {}, onSave = {}) } }
        assertPeerPairOrders()
    }

    @Test fun peerButtonPairsKeepOrderAtLargestText() {
        setFontScale(2f)
        rule.setContent { CabooseTheme("light") { TripFrameSheet(frame, data, today, onClose = {}, onSave = {}) } }
        assertPeerPairOrders()
        val save = rule.onNodeWithText("Save").fetchSemanticsNode().boundsInRoot
        val cancel = rule.onNodeWithText("Cancel").fetchSemanticsNode().boundsInRoot
        assertTrue("Expected Save above Cancel at largest text ($save vs $cancel)", save.top < cancel.top)
    }

    @Test fun defaultButtonPairStillStacksLastOnTop() {
        setFontScale(1f)
        rule.setContent {
            CabooseTheme("light") {
                Box(Modifier.width(180.dp)) {
                    ButtonPair {
                        OutlineButton("Cancel") {}
                        PrimaryButton("Save changes") {}
                    }
                }
            }
        }
        val cancel = rule.onNodeWithText("Cancel").fetchSemanticsNode().boundsInRoot
        val save = rule.onNodeWithText("Save changes").fetchSemanticsNode().boundsInRoot
        assertTrue("Expected Save changes above Cancel when stacked ($save vs $cancel)", save.top < cancel.top)
    }

    @Test fun keepOrderButtonPairStacksFirstOnTop() {
        setFontScale(1f)
        rule.setContent {
            CabooseTheme("light") {
                Box(Modifier.width(180.dp)) {
                    ButtonPair(keepOrder = true) {
                        OutlineButton("Set arrival") {}
                        OutlineButton("Set leave") {}
                    }
                }
            }
        }
        val arrive = rule.onNodeWithText("Set arrival").fetchSemanticsNode().boundsInRoot
        val leave = rule.onNodeWithText("Set leave").fetchSemanticsNode().boundsInRoot
        assertTrue("Expected Set arrival above Set leave when stacked ($arrive vs $leave)", arrive.top < leave.top)
    }
}
