package app.caboose.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import app.caboose.computer.ComputerBuild
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** About names the line to a computer only where Your computer is, and so in no release. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AboutLineTest {
    @get:Rule val page = createComposeRule()
    private fun given(door: String) = ComputerBuild.given(ApplicationProvider.getApplicationContext<Context>(), door)
    @After fun off() = given("")

    private fun says(times: Int) {
        page.setContent { CabooseTheme("light") { Column { AboutSection(CapsReport(false, emptyList(), emptyList())) } } }
        assertEquals("the page is there", 1, page.onAllNodesWithText("Privacy policy").fetchSemanticsNodes().size)
        for (words in listOf(LineLicences.WORDS, LineLicences.TITLE)) assertEquals(words, times, page.onAllNodesWithText(words).fetchSemanticsNodes().size)
    }

    @Test fun nothingWithoutAComputer() { given(""); says(0) }
    @Test fun itsPackagesWithOne() { given("line"); says(1) }
}
