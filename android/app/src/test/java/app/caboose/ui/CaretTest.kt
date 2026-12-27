package app.caboose.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A field that has something in it already is gone on from its end, not from before it. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class CaretTest {
    @get:Rule val rule = createComposeRule()
    private fun words(label: String) = rule.onNodeWithContentDescription(label).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test fun aSumThatIsFilledInIsGoneOnFromItsEnd() {
        var sum by mutableStateOf("162")
        rule.setContent { CabooseTheme("light") { SumField(sum, { sum = it }, "The total", remember { FocusRequester() }) { Text("EUR", style = it) } } }
        val field = rule.onNodeWithContentDescription("The total")
        field.performTextInput(",5"); assertEquals("162,5", words("The total")); assertEquals("162,5", sum)
        // What is no part of a sum is not taken, and the caret stays behind what is there.
        field.performTextInput("x"); field.performTextInput("0"); assertEquals("162,50", sum)
        field.performTextReplacement("7"); field.performTextInput("8"); assertEquals("78", sum)
    }

    @Test fun anyFieldThatIsFilledInIsGoneOnFromItsEnd() {
        var name by mutableStateOf("Nordhafen")
        rule.setContent { CabooseTheme("light") { Field(name, "Name") { name = it } } }
        rule.onNodeWithContentDescription("Name").performTextInput(" Hbf"); assertEquals("Nordhafen Hbf", name)
    }

    /** As when a tap on an offer fills it in. */
    @Test fun aFieldThatTheAppFillsInLaterToo() {
        var name by mutableStateOf("")
        rule.setContent { CabooseTheme("light") { Field(name, "Name") { name = it } } }
        rule.runOnIdle { name = "Nordhafen" }; rule.waitForIdle()
        rule.onNodeWithContentDescription("Name").performTextInput(" Hbf"); assertEquals("Nordhafen Hbf", name)
    }

    /** As when a tap on an offer takes the place of the few letters that were typed. */
    @Test fun wordsThatTheAppPutsInPlaceOfOthersAreGoneOnFromTheirEnd() {
        var name by mutableStateOf("")
        rule.setContent { CabooseTheme("light") { Field(name, "Name") { name = it } } }
        val field = rule.onNodeWithContentDescription("Name"); field.performTextInput("Nord")
        rule.runOnIdle { name = "Nordhafen" }; rule.waitForIdle()
        field.performTextInput(" Hbf"); assertEquals("Nordhafen Hbf", name)
    }

    /** Where the person taps is where it goes on, also in a key and in a field that takes only some letters. */
    @Test fun aTapInTheMiddleStaysThere() {
        var name by mutableStateOf("Nordhafen"); var key by mutableStateOf("abcd"); var sum by mutableStateOf("162"); var short by mutableStateOf("ab-cd")
        rule.setContent { CabooseTheme("light") { Column {
            Field(name, "Name") { name = it }; Field(key, "Key", secret = true) { key = it }; Field(short, "Short") { short = it.uppercase() }
            SumField(sum, { sum = it }, "The total", remember { FocusRequester() }) { Text("EUR", style = it) }
        } } }
        fun type(label: String, at: Int, vararg words: String) { val f = rule.onNodeWithContentDescription(label); f.performTextInputSelection(TextRange(at)); for (w in words) { f.performTextInput(w); rule.waitForIdle() } }
        type("Name", 4, "-", "X"); assertEquals("Nord-Xhafen", name)
        type("Key", 2, "1", "2"); assertEquals("ab12cd", key)
        type("Short", 2, "x", "y"); assertEquals("ABXY-CD", short)
        type("The total", 1, "x", "0"); assertEquals("1062", sum)
    }

    /** What is marked is written over. */
    @Test fun whatIsMarkedIsWrittenOver() {
        var name by mutableStateOf("Nordhafen")
        rule.setContent { CabooseTheme("light") { Field(name, "Name") { name = it } } }
        val field = rule.onNodeWithContentDescription("Name"); field.performTextInputSelection(TextRange(0, 4))
        field.performTextInput("Süd"); assertEquals("Südhafen", name)
    }
}
