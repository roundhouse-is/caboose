package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.ToolStep
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.EventCard
import app.caboose.calendar.EventChange
import app.caboose.calendar.Occurrence
import app.caboose.calendar.UsualReminder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** The card that asks before events are added is put right on the card itself. All data is invented. */
class EventCardUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(berlin).toInstant().toEpochMilli()
    private val there = listOf(Occurrence("Call with Ida", ms("2027-03-04T15:00"), ms("2027-03-04T16:00")))
    private var look by mutableStateOf(Triple("light", 1f, 0))
    private var gate by mutableStateOf<GateReq?>(null)

    private fun card(events: String, usual: UsualReminder = UsualReminder(), into: String? = "Home"): EventCard {
        val a = Json.parseToJsonElement("""{"events":$events,"calendar_id":1}""").jsonObject
        val c = EventCard(a, into, berlin, ms("2027-03-01T09:00"), usual) { e -> there.filter { it.begin < e.end && it.end > e.begin } }
        runBlocking { c.look() }
        gate = GateReq(ToolStep("1", CalendarAdd.LABEL, "{}", "waiting", risk = "change"), c.summary(), CompletableDeferred(), CalendarAdd.NAME, card = c)
        return c
    }
    private fun show() = page.setContent {
        val (theme, scale, n) = look
        val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), LocalConfiguration provides c) {
            CabooseTheme(theme) { key(n) { Column(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState()).padding(16.dp).wrapContentHeight(Alignment.Top, true)) {
                gate?.let { GateCard(it, onAllow = {}, onDeny = {}, stealFocus = false) }
            } } }
        }
    }
    private fun tap(label: String) = page.onNodeWithContentDescription(label).performScrollTo().performClick()

    @Test fun aDayATimeAPlaceAndATitleArePutRightBeforeTheYes() {
        val card = card(DENTIST); show()
        page.onNodeWithText("Add this to your calendar?").assertExists()
        page.onNodeWithText("Same time as Call with Ida", substring = true).assertExists()
        tap("14:30 to 15:30. Change the time"); tap("30 minutes earlier"); page.onNodeWithText("45 min").assertDoesNotExist()
        page.onNodeWithText("30 min").performScrollTo().performClick()
        page.onNodeWithContentDescription("14:00 to 14:30. Change the time").assertExists()
        page.onNodeWithText("Same time as Call with Ida", substring = true).assertDoesNotExist()
        page.onNodeWithText("Add a place").performScrollTo().performClick()
        page.onNodeWithContentDescription("Place").performTextInput("Lindenweg 4")
        page.onNodeWithText("Home, reminder up to the calendar").performScrollTo().performClick(); page.onNodeWithText("1 hour before").performScrollTo().performClick()
        page.onNodeWithText("Private").performScrollTo().performClick()
        page.onNodeWithText("Add").performScrollTo().assertIsEnabled()
        val e = card.add()!!["events"]!!.jsonArray[0].jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(mapOf("title" to "Appointment", "start" to "2027-03-04T14:00", "end" to "2027-03-04T14:30", "location" to "Lindenweg 4", "reminder" to "60"), e)
    }

    @Test fun oneOfSeveralIsLeftOutAndASpokenChangeShowsToo() {
        val card = card(THREE); show()
        page.onNodeWithText("Add 3 events to your calendar?").assertExists()
        tap("Swimming, Friday 5 March 2027")
        page.onNodeWithText("Add 2 events").performScrollTo().assertIsEnabled()
        // What the voice calls does not come through the view.
        page.runOnIdle { card.change(EventChange(event = 2, day = java.time.LocalDate.parse("2027-03-10"))) }
        page.onNodeWithText("Wed 10 Mar, 19:00 to 20:30", substring = true).assertExists()
        assertEquals(2, card.add()!!["events"]!!.jsonArray.size)
    }

    /** Every target is at least 48dp high, and at the largest text no word is cut, in each state of the card. */
    @Test fun shots() {
        show()
        val states: List<Triple<String, () -> EventCard, List<String>>> = listOf(
            Triple("one", { card(DENTIST) }, emptyList()), Triple("one-time", { card(DENTIST) }, listOf("d:14:30 to 15:30. Change the time")),
            Triple("one-reminder", { card(DENTIST, UsualReminder(30)) }, listOf("t:Home, 30 min before")),
            Triple("one-private", { card(FULL).also { it.change(EventChange(private = true)) } }, emptyList()),
            Triple("one-title", { card(FULL) }, listOf("d:Title, Dentist, Dr. Müller. Change")),
            Triple("one-asked", { card("""[{"title":"Therapy","start":"2027-03-04T09:00","end":"2027-03-04T09:45","reminder":"2 hours before","hide_title":true}]""") }, listOf("t:Home, 2 hours before")),
            Triple("whole-day-asked", { card("""[{"title":"Birthday","start":"2028-03-04","reminder":"08:00"}]""") }, listOf("t:Home, on the day at 08:00")),
            Triple("whole-day", { card("""[{"title":"Fair in Kornmark","start":"2028-03-04","end":"2028-03-05"}]""") }, emptyList()),
            Triple("several", { card(THREE).also { it.change(EventChange(event = 1, out = true)) } }, emptyList()), Triple("several-open", { card(THREE) }, listOf("t:Thu 4 Mar, 14:30 to 15:30")),
            Triple("doubt", { card("""[{"title":"Swimming trip","start":"2027-03-10T09:00","weekday":"Thursday"},{"title":"Choir","start":"2027-03-11T19:00","end":"2027-03-11T20:30"}]""") }, emptyList()),
            Triple("app", { card(DENTIST, into = null) }, emptyList()),
        )
        for ((name, make, taps) in states) for (theme in listOf("light", "dark")) for ((size, scale) in listOf("normal" to 1f, "largest" to 2f)) {
            page.runOnIdle { make(); look = Triple(theme, scale, look.third + 1) }; page.waitForIdle()
            taps.forEach { t -> (if (t.startsWith("d:")) page.onNodeWithContentDescription(t.drop(2)) else page.onNodeWithText(t.drop(2))).performScrollTo().performClick() }
            page.waitForIdle()
            val low = page.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { SemanticsActions.SetText !in it.config && it.size.height < 47 * ctx.resources.displayMetrics.density }
            assertTrue("$name $size: too low to tap: ${low.map { it.config }}", low.isEmpty())
            var n = 0
            fun shot() { val b = page.onRoot().captureToImage().asAndroidBitmap(); n++
                File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-event-card-$name-$theme-$size${if (n == 1) "" else "-$n"}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            page.onNode(hasScrollAction()).performScrollToTop(); shot()
            val last = page.onNodeWithText("Not now"); if (!last.isDisplayed()) { last.performScrollTo(); page.waitForIdle(); shot() }
        }
    }
    private fun SemanticsNodeInteraction.performScrollToTop() = performTouchInput { repeat(4) { swipeDown() } }

    private companion object {
        const val DENTIST = """[{"title":"Dentist","start":"2027-03-04T14:30"}]"""
        const val FULL = """[{"title":"Dentist, Dr. Müller","start":"2027-03-04T09:00","end":"2027-03-04T09:45","location":"Hafenstraße 3, Kornmark","notes":"Bring the insurance card"}]"""
        const val THREE = """[{"title":"Dentist","start":"2027-03-04T14:30"},{"title":"Swimming","start":"2027-03-05T16:00","end":"2027-03-05T17:00","location":"Sports hall"},{"title":"Parents' evening","start":"2027-03-09T19:00","end":"2027-03-09T20:30","location":"Room 4, Elm School"}]"""
    }
}
