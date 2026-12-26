package app.caboose.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.actions.ActionBoard
import app.caboose.actions.ActionGroup
import app.caboose.actions.ActionInput
import app.caboose.actions.ActionKind
import app.caboose.actions.ActionRow
import app.caboose.actions.ActionSection
import app.caboose.actions.DayDesk
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class YourTurnRowTest {
    @get:Rule val rule = createComposeRule()

    /** Red while the dot had the color of the text around the list, which is darker or lighter than the words on both sides. */
    @Test fun theDotBetweenTheDayAndTheSecondPartHasTheColorOfTheSecondPart() {
        val input = ActionInput("a", ActionKind.entries.first { it != ActionKind.APPROVAL }, "Send the meter reading", "folder", "Boiler", 1)
        val row = ActionRow("a", input.kind, ActionGroup.OVERDUE, input.title, "Friday", "From Boiler", overdue = true, button = "Done", menu = emptyList(), input = input)
        val colors = mutableListOf<Color>()
        rule.setContent {
            for (theme in listOf("light", "dark")) CabooseTheme(theme) {
                colors += C.text2
                Column { DaySection(DayDesk.Known(ActionBoard(listOf(ActionSection(row.group, listOf(row.copy(id = theme, note = "From $theme")))), 1, 1)).at(java.time.ZonedDateTime.now()), java.time.ZonedDateTime.now(), emptyList(), Win(400, 800, 1f), BookingActs({}, {}, {}), StepActs()) }
            }
        }
        for ((i, theme) in listOf("light", "dark").withIndex()) {
            val laid = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText("Friday · From $theme", useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
            val text = laid.single().layoutInput.text; val dot = text.text.indexOf('·')
            assertEquals(theme, listOf(colors[i]), text.spanStyles.filter { dot in it.start until it.end }.map { it.item.color })
        }
    }
}
