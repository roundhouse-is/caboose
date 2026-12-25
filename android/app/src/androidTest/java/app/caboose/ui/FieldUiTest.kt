package app.caboose.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A text field while the person changes the text size of the phone: it has one line at the usual sizes and several at the largest. */
class FieldUiTest {
    @get:Rule val page = createComposeRule()
    private var scale by mutableStateOf(1f)
    private var typed by mutableStateOf("Müller, Straße 5")

    @Composable private fun Sized(scale: Float) {
        val config = Configuration(LocalConfiguration.current).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), LocalConfiguration provides config) {
            CabooseTheme("light") { Field(typed, "Address") { typed = it } }
        }
    }
    private fun field() = page.onNode(hasSetTextAction())
    private fun check(size: Float) {
        field().assertIsFocused(); field().assertTextContains(typed)
        assertEquals("the cursor at $size", TextRange(6), field().fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.TextSelectionRange])
    }

    /** Android starts the page anew for another text size, with what it saved. */
    @Test fun theWordsAndTheCursorStayWhenThePageStartsAnew() {
        val saved = StateRestorationTester(page)
        // No state: the page that is there never sees the new size.
        var next = 1f
        saved.setContent { Sized(next) }
        field().performClick(); field().performTextInputSelection(TextRange(6))
        for (size in listOf(2f, 1f)) { page.runOnIdle { next = size }; saved.emulateSavedInstanceStateRestore(); check(size) }
        field().performTextInput("in"); assertEquals("Müllerin, Straße 5", typed)
    }

    @Test fun theWordsAndTheCursorStayWhileItLives() {
        page.setContent { Sized(scale) }
        field().performClick(); field().performTextInputSelection(TextRange(6))
        for (size in listOf(2f, 1f)) { page.runOnIdle { scale = size }; page.waitForIdle(); check(size) }
    }
}
