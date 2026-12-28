package app.caboose.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** With animations off the level is a bar, and it lies below the turntable, not across it. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TurntableTest {
    @get:Rule val rule = createComposeRule()

    @Test fun theLevelBarIsBelowTheTurntableAndInItsMiddle() {
        var size: Dp by mutableStateOf(Adaptive.DIAL_DP.dp)
        rule.setContent { Turntable({ 0.06f }, LivePhase.Listening, muted = false, still = true, size = size) }
        for (s in listOf(Adaptive.DIAL_DP, 180, 96)) {
            size = s.dp; rule.waitForIdle()
            val dial = rule.onNodeWithTag("live-dial").getUnclippedBoundsInRoot(); val bar = rule.onNodeWithTag("live-level").getUnclippedBoundsInRoot()
            assertEquals("the turntable at $s", s.toFloat(), (dial.right - dial.left).value, 1f)
            assertTrue("the bar at $s starts at ${bar.top}, the turntable ends at ${dial.bottom}", bar.top >= dial.bottom)
            assertEquals("the middle at $s", ((dial.left + dial.right) / 2).value, ((bar.left + bar.right) / 2).value, 1f)
            assertTrue("the bar at $s is wider than the turntable", bar.right - bar.left <= dial.right - dial.left)
        }
    }
}
