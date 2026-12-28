package app.caboose.ui

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.FolderEntry
import app.caboose.folders.Leg
import app.caboose.folders.Spot
import app.caboose.folders.Stop
import org.junit.Assert.assertTrue
import org.junit.Test

/** The question about the calendar as the app draws it, without the clock of a test rule: the line that it looks goes away when the lookup answers at once. Invented data. */
class TripCalendarUiTest {
    private val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
    private var turn by mutableIntStateOf(0)
    private fun words(n: AccessibilityNodeInfo?): List<String> = if (n == null) emptyList() else listOfNotNull(n.text?.toString(), n.contentDescription?.toString()) + (0 until n.childCount).flatMap { words(n.getChild(it)) }

    @Test fun theLineGoesWhenTheLookupAnswersAtOnce() {
        // With the calendar allowed nothing is asked, so the lookup has its answer before the sheet has come up.
        for (p in listOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)) ui.grantRuntimePermission(InstrumentationRegistry.getInstrumentation().targetContext.packageName, p)
        val leg = Leg(type = Leg.TABLE, name = "Casa Lumi", from = Spot("Casa Lumi", address = "Rua do Exemplo 40, 1200-001 Lisbon", zone = "Europe/Lisbon"))
        val stops = listOf(Stop(FolderEntry(id = 1, folderId = 1, kind = Leg.KIND, words = "Casa Lumi", value = "2027-02-12T20:00", quote = "", plan = leg.text), leg, "2027-02-12T20:00"))
        ActivityScenario.launch(ComponentActivity::class.java).use { s ->
            s.onActivity { it.setContent { CabooseTheme("light") { key(turn) { TripCalendar(stops) {} } } } }
            repeat(20) { n ->
                val end = SystemClock.uptimeMillis() + 10_000; var now = emptyList<String>()
                while (SystemClock.uptimeMillis() < end) { now = words(ui.rootInActiveWindow); if ("Not now" in now && now.none { it.startsWith("Looking at") }) break; SystemClock.sleep(30) }
                assertTrue("time ${n + 1}: $now", "Not now" in now && now.none { it.startsWith("Looking at") })
                s.onActivity { turn++ }
            }
        }
    }
}
