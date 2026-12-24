package app.caboose.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.calendar.CalDav
import app.caboose.calendar.CalendarAsk
import app.caboose.calendar.CalendarHub
import app.caboose.calendar.ProtonLinks
import app.caboose.calendar.RemoteCalendar
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.mail.AccountKind
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The invented calendars of a Fastmail account and a Proton link, shown on the account page, in the calendar list, in a Timetable run and
 * in the Tools list. With `shots` as instrumentation argument, each screen is kept as a picture.
 */
class CalendarUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val calendars = listOf(
        RemoteCalendar("work", "Work", "https://caldav.example.test/calendars/alex/work/", writable = true, account = "alex@example.com"),
        RemoteCalendar("family", "Family", "https://caldav.example.test/calendars/alex/family/", writable = false, account = "alex@example.com"),
    )
    private val eventLine = "Mon 19 Oct 2026:\n- 09:00 to 09:30: Standup, at Room 2 [Work] {id: standup@example.test}"

    @Before fun seed(): Unit = runBlocking<Unit> {
        CalDav()
        val mails = MailHub.accounts(ctx)
        mails.all.toList().forEach { mails.remove(it.id) }
        ProtonLinks.of(ctx).all().forEach { ProtonLinks.of(ctx).remove(it.id) }
        val core = mails.save(
            MailAccount(kind = AccountKind.imap_password, address = "alex@example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "app-password", provider = "Fastmail"),
            target = "", now = System.currentTimeMillis(),
        )
        core.setState(MailState.Connected, System.currentTimeMillis())
        core.store.update { it.copy(caldavCalendars = calendars, calendarState = "found", calendarNote = "") }
        ProtonLinks.of(ctx).add("Family", "https://calendar.proton.me/share/invented-link", System.currentTimeMillis())
    }

    @After fun clean() {
        val mails = MailHub.accounts(ctx)
        mails.all.toList().forEach { mails.remove(it.id) }
        ProtonLinks.of(ctx).all().forEach { ProtonLinks.of(ctx).remove(it.id) }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        val screen = mutableStateOf(0)
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    when (screen.value) {
                        0 -> Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState())) {
                            ScreenBar("Mail") {}
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Text("alex@example.com", style = T.mono, color = C.text)
                                AccountCalendarsSection("1", calendars, "", emptySet()) {}
                            }
                        }
                        1 -> Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState())) {
                            ScreenBar("Calendars") {}
                            Column(Modifier.padding(horizontal = 16.dp)) {
                                val off = remember { mutableStateOf(setOf<String>()) }
                                CalendarChoices(emptySet(), {}, off.value) { off.value = it }
                            }
                        }
                        2 -> Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState())) {
                            val a = Automation(id = 1, name = "What is on today?", prompt = "Tell me what is on my calendar today.", kind = "daily", hour = 7, minute = 30, lastRun = 1_760_850_000_000L, lastStatus = "ok", lastResult = eventLine)
                            val run = AutomationRun(id = 1, automationId = 1, at = a.lastRun, status = "ok", text = eventLine)
                            ScreenBar("Timetable") {}
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { RunFacts(a, listOf("Tue 20 Oct 2026 07:30"), listOf(run)) {} }
                        }
                        else -> Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState())) {
                            ScreenBar("Calendars") {}
                            Column(Modifier.padding(horizontal = 16.dp)) {
                                val off = remember { mutableStateOf(setOf<String>()) }
                                CalendarChoices(emptySet(), {}, off.value) { off.value = it }
                            }
                        }
                    }
                }
            }
        }
        page.waitForIdle(); shot("caldav-account-$tag")
        screen.value = 1; page.waitForIdle(); shot("caldav-list-$tag")
        screen.value = 2; page.waitForIdle(); shot("caldav-timetable-$tag")
        screen.value = 3; page.waitForIdle(); shot("caldav-proton-$tag")
    }

    /** The question before a login goes to another host, about a new place and about stored calendars, and the wait after a yes. */
    private fun question(theme: String, scale: Float, tag: String) {
        val screen = mutableStateOf(0); val said = ArrayList<Pair<String, Boolean>>()
        val fresh = CalendarAsk("calendar.example.org", "alex@example.com", "imap.example.com")
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState())) {
                        ScreenBar("Mail") {}
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            when (screen.value) {
                                0 -> AccountCalendarsSection("1", emptyList(), "", emptySet(), fresh, onAnswer = { a, yes -> said += a.place to yes }) {}
                                1 -> AccountCalendarsSection("1", calendars, "", emptySet(), fresh.copy(place = "caldav.example.test", names = calendars.map { it.name })) {}
                                else -> AccountCalendarsSection("1", emptyList(), "", emptySet(), lookingAt = fresh.place) {}
                            }
                        }
                    }
                }
            }
        }
        page.waitForIdle(); shot("calendar-login-new-$tag")
        page.onNodeWithText("Send your mail password to calendar.example.org?").assertExists()
        page.onNodeWithText("No").performScrollTo().performClick()
        page.onNodeWithText("Send password").performScrollTo().performClick()
        assertEquals(listOf("calendar.example.org" to false, "calendar.example.org" to true), said)
        screen.value = 1; page.waitForIdle(); shot("calendar-login-stored-$tag")
        screen.value = 2; page.waitForIdle(); shot("calendar-login-looking-$tag")
    }

    /** Where a calendar that waits for an answer shows outside its mailbox: the row in Connections and the card of a trip. */
    private fun marks(theme: String, scale: Float, tag: String) {
        val row = app.caboose.connections.ConnRules.mailRow("mail:1", "alex@example.com", MailState.Connected, asks = true)
        val today = java.time.LocalDate.of(2026, 12, 20)
        val data = app.caboose.folders.TripData(stops = listOf(app.caboose.folders.TripStated("Selvhaven", "2026-12-23", "2026-12-26")), calendar = true)
        val frame = app.caboose.folders.TripFrame.of(data, emptyList(), "Selvhaven trip December 2026", emptyList(), today)
        val missed = "Work was not read: Your mail password goes to caldav.example.test only when you say so. Open this mailbox in Connections to answer."
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
                        ConnectionRow(row, onClick = {})
                        TripFrameLine(frame, app.caboose.folders.TripPhase("", "", ""), true, emptyList(), missed = listOf(missed), onUndo = {}, onChange = {}) { _, _ -> }
                    }
                }
            }
        }
        page.waitForIdle(); page.onNodeWithText(missed).performScrollTo(); shot("calendar-login-marks-$tag")
    }

    @Test fun marksLight() = marks("light", 1f, "light")
    @Test fun marksDark() = marks("dark", 1f, "dark")
    @Test fun marksLightLargest() = marks("light", 2f, "light-large")
    @Test fun marksDarkLargest() = marks("dark", 2f, "dark-large")

    @Test fun questionLight() = question("light", 1f, "light")
    @Test fun questionDark() = question("dark", 1f, "dark")
    @Test fun questionLightLargest() = question("light", 2f, "light-large")
    @Test fun questionDarkLargest() = question("dark", 2f, "dark-large")

    @Test fun lightNormal() = tour("light", 1f, "light")
    @Test fun darkNormal() = tour("dark", 1f, "dark")
    @Test fun lightLargest() = tour("light", 2f, "light-large")
    @Test fun darkLargest() = tour("dark", 2f, "dark-large")
}
