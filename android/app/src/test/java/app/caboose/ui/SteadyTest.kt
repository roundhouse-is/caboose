package app.caboose.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A line that comes over a chat moves no button of it. Red while the thread began below the line. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SteadyTest {
    @get:Rule val rule = createComposeRule()
    private var line by mutableIntStateOf(0)
    private var steady = Steady()

    private fun show(rows: Int, first: Int = 0) {
        line = first; val list = LazyListState()
        rule.setContent {
            Column(Modifier.size(200.dp, 400.dp)) {
                Column(steady.lines()) { if (line > 0) Box(Modifier.fillMaxWidth().height(line.dp)) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(Modifier.fillMaxSize().then(steady.thread()).testTag("thread"), state = list) { items(rows) { Box(Modifier.fillMaxWidth().height(100.dp).testTag("row $it")) } }
                }
            }
        }
        rule.waitForIdle()
    }
    private fun top(row: Int) = rule.onNodeWithTag("row $row").getUnclippedBoundsInRoot().top.value.toInt()
    private fun line(high: Int) { line = high; rule.waitForIdle() }
    private fun pull(dp: Float) { rule.onNodeWithTag("thread").performTouchInput { val slop = viewConfiguration.touchSlop; down(Offset(50f, 150f)); moveBy(Offset(0f, slop)); moveBy(Offset(0f, dp.dp.toPx())); advanceEventTime(500); moveBy(Offset.Zero); up() }; rule.waitForIdle() }

    @Test fun aShortChatStaysAndAPullShowsItsTop() {
        show(2); line(60); assertEquals(100, top(1))
        line(80); assertEquals("a line that grows", 100, top(1)); line(60); assertEquals(100, top(1))
        pull(30f); assertEquals(130, top(1)); pull(200f); assertEquals("no further than below the line", 160, top(1))
        line(0); assertEquals(100, top(1))
    }
    @Test fun aLongChatStaysToo() { show(12); line(60); assertEquals(0, top(0)); assertEquals(300, top(3)); line(0); assertEquals(300, top(3)) }
    /** The first message was out of reach for TalkBack while a line covered it. */
    @Test fun nothingIsCoveredForTalkBack() { steady = Steady(covers = false); show(2); line(60); assertEquals(60, top(0)); line(0); assertEquals(0, top(0)) }
    /** The start page of an empty chat stands in the middle, and moved by half of the line. */
    @Test fun thePageInTheMiddleStaysToo() {
        rule.setContent {
            Column(Modifier.size(200.dp, 400.dp)) {
                Column(steady.lines()) { if (line > 0) Box(Modifier.fillMaxWidth().height(line.dp)) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Column(Modifier.fillMaxSize().then(steady.thread()).verticalScroll(rememberScrollState()).testTag("thread"), verticalArrangement = Arrangement.Center) { Box(Modifier.fillMaxWidth().height(100.dp).testTag("row 0")) }
                }
            }
        }
        rule.waitForIdle(); assertEquals(150, top(0)); line(60); assertEquals(150, top(0)); line(0); assertEquals(150, top(0))
    }
    @Test fun aLineThatWasThereFirstCoversNothing() { show(2, first = 60); assertEquals(60, top(0)); line(100); assertEquals(60, top(0)); steady.free(); rule.waitForIdle(); assertEquals(100, top(0)) }
}
