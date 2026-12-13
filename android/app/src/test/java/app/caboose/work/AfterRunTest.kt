package app.caboose.work

import app.caboose.data.Automation
import org.junit.Assert.*
import org.junit.Test

/** What a run may change on its schedule. */
class AfterRunTest {
    private val daily = Automation(id = 1, name = "Brief", prompt = "News", kind = "daily", hour = 7, minute = 0)
    private val once = daily.copy(kind = "once", onceAt = 5_000)

    @Test fun anEditMadeWhileItRanStays() {
        val edited = daily.copy(name = "Evening brief", prompt = "Weather", hour = 19, enabled = false)
        assertEquals(edited.copy(lastRun = 9, lastStatus = "ok", lastResult = "Done"), afterRun(edited, daily, true, 9, "ok", "Done"))
    }

    @Test fun aOneOffEndsWhenItsTimeCame() = assertFalse(afterRun(once, once, true, 9, "ok", "").enabled)

    @Test fun runNowLeavesAComingOneOffOn() = assertTrue(afterRun(once, once, false, 9, "ok", "").enabled)

    @Test fun aOneOffMovedOrMadeRepeatingWhileItRanStaysOn() {
        assertTrue(afterRun(once.copy(onceAt = 8_000), once, true, 9, "ok", "").enabled)
        assertTrue(afterRun(daily, once, true, 9, "ok", "").enabled)
    }
}
