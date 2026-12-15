package app.caboose.ui

import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.ToolStep
import app.caboose.data.Memory
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** What a screen reader gets from the parts that every page is made of. */
class SpokenUiTest {
    @get:Rule val page = createComposeRule()
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private companion object {
        /** Changes go to a screen reader at most every 100 ms of real time, so the frames are spread over real time: a change that comes again would be heard many times. */
        const val FRAME_GAP_MS = 20L
        /** The events that were sent have all come once none came for this long. */
        const val QUIET_MS = 300L
    }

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

    @Test fun aPartOfAnAnswerCanBeAskedAboutWithoutHoldingIt() {
        var part = ""
        page.setContent { CabooseTheme("light") { AnswerText("Two trains go.\n\n- The **16:10** is cheaper") { part = it } } }
        val ask = page.onNode(SemanticsMatcher("has an action") { n -> n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty() && n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { "16:10" in it.text } })
            .fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        assertEquals("Ask about this", ask.label)
        page.runOnIdle { ask.action() }
        assertEquals("The 16:10 is cheaper", part)
    }

    /** Its lamp goes up and down all the time. A card that tells of that is spoken again with every frame, over everything else. */
    @Test fun aCardThatWaitsIsSpokenOnce() {
        val said = AtomicInteger()
        val reader = InstrumentationRegistry.getInstrumentation().uiAutomation
        page.mainClock.autoAdvance = false
        page.setContent { CabooseTheme("light") { GateCard(GateReq(ToolStep("1", "timer_set", "", risk = "phone", status = "waiting"), "Start a timer", CompletableDeferred()), {}, {}) } }
        page.mainClock.advanceTimeBy(2_000); reader.waitForIdle(QUIET_MS, 10_000)
        reader.setOnAccessibilityEventListener { if (it.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) said.incrementAndGet() }
        repeat(60) { page.mainClock.advanceTimeByFrame(); Thread.sleep(FRAME_GAP_MS) }
        reader.waitForIdle(QUIET_MS, 10_000); reader.setOnAccessibilityEventListener(null)
        assertTrue("it told of ${said.get()} changes", said.get() <= 2)
        page.onAllNodesWithText("Not now").assertCountEquals(1)
    }

    @Test fun theButtonsOfAMemoryNameItAndItsDateIsWithItsText() {
        page.setContent { CabooseTheme("light") { MemoryRow(Memory(text = "Likes window seats", source = "you", createdAt = 0), {}, {}, {}) } }
        page.onNodeWithContentDescription("Pin memory: Likes window seats").assertExists()
        page.onNodeWithContentDescription("Forget memory: Likes window seats").assertExists()
        page.onNodeWithText("you added", substring = true).onParent().assert(SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true))
    }

    @Test fun aMemoryIsEditedInAWindow() {
        var kept = ""
        page.setContent { CabooseTheme("light") { MemoryRow(Memory(text = "Likes window seats", source = "you", createdAt = 0), {}, {}) { kept = it } } }
        page.onNodeWithText("Likes window seats").performClick()
        page.onNodeWithContentDescription("What to remember").performTextReplacement(" Likes the aisle ")
        page.onNodeWithText("Save").performClick()
        page.onNodeWithText("Edit memory").assertDoesNotExist()
        assertEquals("Likes the aisle", kept)
    }

    @Test fun workIsToldButNotANumberThatCounts() {
        page.setContent { CabooseTheme("light") { Column { TaskLine("Checking"); TaskLine("Fetching 3%", told = false) } } }
        page.onNodeWithText("Checking").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        page.onNodeWithText("Fetching 3%").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }
}
