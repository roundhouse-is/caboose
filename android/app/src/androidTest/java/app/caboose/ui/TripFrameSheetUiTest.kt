package app.caboose.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.caboose.folders.TripData
import app.caboose.folders.TripFrame
import app.caboose.folders.TripStated
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

/** Change the trip: each day is a button that says it, and Remove asks first. All data is invented. */
class TripFrameSheetUiTest {
    @get:Rule val rule = createComposeRule()
    private val today = LocalDate.of(2026, 12, 20)
    private val data = TripData(listOf(TripStated("Selvhaven", "2026-12-23", "2026-12-26", TripStated.MINE)))
    private val frame = TripFrame.of(data, emptyList(), "Selvhaven trip December 2026", emptyList(), today)

    @Test fun theDaysSayThemselves() {
        rule.setContent { CabooseTheme("light") { TripFrameSheet(frame, data, today, onClose = {}, onSave = {}) } }
        rule.onNodeWithText("Arrive Wed 23 Dec").assertExists()
        rule.onNodeWithText("Leave Sat 26 Dec").assertExists()
        rule.onNodeWithText("Set arrival").assertExists()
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
}
