package app.caboose.ui

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.ToolStep
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** What a screen reader gets from the parts that every page is made of. */
class SpokenUiTest {
    @get:Rule val page = createComposeRule()
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test fun titlesCanBeJumpedTo() {
        page.setContent { CabooseTheme("light") { Column { ScreenBar("Library"); Section("Today"); Display("Versions", 28); Markdown("## Trains\n\nTwo.") } } }
        listOf("LIBRARY", "TODAY", "VERSIONS", "Trains").forEach { page.onNodeWithText(it).assert(heading) }
    }

    @Test fun onlyAChoiceSaysWhetherItIsChosen() {
        page.setContent { CabooseTheme("light") { Column { Chip("Ask this", null) {}; Chip("By name", false) {} } } }
        page.onNodeWithText("Ask this").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        page.onNodeWithText("By name").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }

    @Test fun aRowOfATableIsOneStop() {
        page.setContent { CabooseTheme("light") { Markdown("| Train | Price |\n|---|---|\n| 14:10 | 38 euros |") } }
        page.onNodeWithContentDescription("14:10, Price: 38 euros").assertExists()
    }

    @Test fun wordsWithALinkAreAStop() {
        page.setContent { CabooseTheme("light") { Markdown("See [the timetable](https://example.com) now.") } }
        fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? = n?.let { if (it.text?.toString() == "See the timetable now.") it else (0 until it.childCount).firstNotNullOfOrNull { i -> find(it.getChild(i)) } }
        val reader = InstrumentationRegistry.getInstrumentation().uiAutomation
        page.waitUntil(10_000) { find(reader.rootInActiveWindow) != null }
        assertTrue(find(reader.rootInActiveWindow)!!.isScreenReaderFocusable)
    }

    /** Its lamp goes up and down all the time. A card that tells of that is spoken again with every frame, over everything else. */
    @Test fun aCardThatWaitsIsSpokenOnce() {
        val said = AtomicInteger()
        val reader = InstrumentationRegistry.getInstrumentation().uiAutomation
        page.mainClock.autoAdvance = false
        page.setContent { CabooseTheme("light") { GateCard(GateReq(ToolStep("1", "timer_set", "", risk = "phone", status = "waiting"), "Start a timer", CompletableDeferred()), {}, {}) } }
        page.mainClock.advanceTimeBy(2_000); Thread.sleep(1_500)
        reader.setOnAccessibilityEventListener { if (it.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) said.incrementAndGet() }
        repeat(60) { page.mainClock.advanceTimeByFrame(); Thread.sleep(20) }
        Thread.sleep(500); reader.setOnAccessibilityEventListener(null)
        assertTrue("it told of ${said.get()} changes", said.get() <= 2)
        page.onAllNodesWithText("Not now").assertCountEquals(1)
    }
}
