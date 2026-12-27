package app.caboose.ui

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.agent.TripBuild
import app.caboose.calendar.MomentCard
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.place.Transitous
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** When to leave, on the card of the next booking: from an answer, from the estimate, without a start, and the question. The page stands at 10:00 of its day. All data is invented. */
class LeaveShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx); private val zone = ZoneId.systemDefault(); private var day = LocalDate.now().plusDays(1); private val now get() = day.atTime(10, 0).atZone(zone)
    private val service = LeaveDesk.service; private val lookup = LeaveDesk.lookup

    @Before fun up() { clean(); LeaveDesk.service = { null }; LeaveDesk.lookup = { _, _ -> null }; TripBuild.todayOverride = day; ctx.getSharedPreferences("folder_watch", Context.MODE_PRIVATE).edit().putBoolean("asked", true).commit() }
    @After fun down() { clean(); LeaveDesk.service = service; LeaveDesk.lookup = lookup; TripBuild.todayOverride = null; ctx.getSharedPreferences("folder_watch", Context.MODE_PRIVATE).edit().putBoolean("asked", false).commit() }
    private fun clean() = runBlocking { dao.clear(); LeaveDesk.here = null; for (f in listOf("leave", "leave_asked", AheadWatch.TAG)) ctx.getSharedPreferences(f, Context.MODE_PRIVATE).edit().clear().commit(); Prefs.get(ctx).update { it.copy(lockOn = false) } }

    private val desk = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", phone = "+49 30 5550 7788", lat = 54.32, lon = 10.14)
    private suspend fun folder(name: String, kind: String): Pair<Long, Long> {
        val ms = System.currentTimeMillis() - 864_000_000L; val f = dao.insert(Folder(name = name, given = name, state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = kind))
        return f to dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 1, messageId = "<m$f@trip.example>", sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms, text = "Your booking KC-7719.", place = FolderMail.IN, readAt = ms))
    }
    private fun trip(stay: Boolean, place: String = ""): Long = runBlocking {
        val (f, m) = folder("Selvhaven in March", Folder.TRIP); fun plan(w: String, v: String, l: Leg) = FolderEntry(folderId = f, kind = Leg.KIND, words = w, value = v, quote = w, source = FolderEntry.MAIL, sourceId = m, at = 1, plan = l.text)
        dao.insertEntries(listOfNotNull(plan("Rental car", "${day}T11:30", Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = desk.copy(zone = place), end = "${day.plusDays(4)}T17:00")),
            if (stay) plan("Hotel", "${day.minusDays(1)}T15:00", Leg(type = Leg.STAY, name = "Hotel Brygga", from = Spot("Hotel Brygga", address = "1 Quay Lane, Selvhaven", lat = 54.336, lon = 10.14), end = "${day.plusDays(2)}T11:00")) else null)); f
    }
    private fun card(f: Long): MomentCard.Card = runBlocking { val s = FolderState(dao.mailsOnce(f), dao.entriesOnce(f), zone); MomentCard.of(FolderTrip.of(s, zone, 1)!!, AgreementTerms.of(s.given, s.mails, zone), now.toInstant(), day)!! }

    private fun has(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().isNotEmpty()
    private var theme by mutableStateOf("light"); private var scale by mutableFloatStateOf(1f)
    /** Nobody allowed the location here. Another class may have, and Android ends the process of the tests when that is taken back. */
    private class Unplaced(base: Context) : ContextWrapper(base) {
        override fun checkPermission(permission: String, pid: Int, uid: Int) =
            if (permission == Manifest.permission.ACCESS_FINE_LOCATION || permission == Manifest.permission.ACCESS_COARSE_LOCATION) PackageManager.PERMISSION_DENIED else super.checkPermission(permission, pid, uid)
    }
    private fun open(f: Long) = page.setContent {
        val screen = LocalContext.current; val unplaced = remember(screen) { Unplaced(screen) }; val d = LocalDensity.current; val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
        CompositionLocalProvider(LocalContext provides unplaced, LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(f) {} } }
    }
    private fun shots(name: String, at: String) {
        for ((look, size, tag) in listOf(Triple("light", 1f, "light-normal"), Triple("dark", 1f, "dark-normal"), Triple("light", 2f, "light-largest"), Triple("dark", 2f, "dark-largest"))) {
            page.runOnIdle { theme = look; scale = size }; page.waitUntil(15_000) { has(at) }; page.onAllNodesWithText(at, substring = true)[0].performScrollTo(); page.waitForIdle()
            val b = page.onRoot().captureToImage().asAndroidBitmap()
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name-$tag.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun fromAnAnswer() {
        val f = trip(stay = true); val m = MockWebServer(); m.start(); val base = m.url("/").toString()
        fun utc(h: Int, min: Int) = day.atTime(h, min).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toInstant().toString()
        m.enqueue(MockResponse().setBody("""{"direct":[],"itineraries":[{"duration":1440,"startTime":"${utc(10, 53)}","endTime":"${utc(11, 17)}","legs":[]}]}""")); LeaveDesk.service = { Transitous(base) }
        assertTrue(runBlocking { LeaveDesk.ask(ctx, card(f), now, tap = false) }); assertEquals(1, m.requestCount); m.close(); LeaveDesk.service = { null }
        open(f); shots("leave-answer", "Leave by 10:53")
        assertTrue(has("24 min by public transport from Hotel Brygga") && has("Transitous") && has("OpenStreetMap")); assertFalse(has("bout 2"))
    }
    /** The last bus goes more than four hours before. Nothing is said of leaving, and another way can be chosen. */
    @Test fun noGoodConnection() {
        val f = trip(stay = true); val m = MockWebServer(); m.start(); val base = m.url("/").toString()
        fun utc(h: Int, min: Int) = day.atTime(h, min).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toInstant().toString()
        m.enqueue(MockResponse().setBody("""{"direct":[],"itineraries":[{"duration":1440,"startTime":"${utc(6, 0)}","endTime":"${utc(6, 24)}","legs":[]}]}""")); LeaveDesk.service = { Transitous(base) }
        assertTrue(runBlocking { LeaveDesk.ask(ctx, card(f), now, tap = false) }); m.close(); LeaveDesk.service = { null }
        open(f); shots("leave-stuck", "No good connection by public transport"); assertFalse(has("Leave by") || has("Allow location")); assertTrue(has("Transitous"))
        page.runOnIdle { theme = "light"; scale = 1f }; page.onNodeWithText("No good connection by public transport").performScrollTo().performClick(); page.waitUntil(5_000) { has("On foot") }
        page.onNodeWithText("On foot").performClick(); page.waitUntil(10_000) { has("on foot from Hotel Brygga") && has("Leave by") }
    }
    @Test fun fromTheEstimate() {
        val f = trip(stay = true); open(f); shots("leave-about", "Leave by 11:00"); assertTrue(has("About 20 min by public transport from Hotel Brygga")); assertFalse("nobody was asked, so nobody is named", has("Transitous")); assertFalse("a start is known, so nothing is asked", has("Allow location"))
        page.runOnIdle { theme = "light"; scale = 1f }; page.onNodeWithText("About 20 min by public transport from Hotel Brygga").performScrollTo().performClick(); page.waitUntil(5_000) { has("On foot") }; assertFalse("nobody drives to the car", has("By car"))
        page.waitForIdle(); val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot(); File(ctx.getExternalFilesDir(null), "shots").resolve("android-leave-ways-light-normal.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        page.onNodeWithText("On foot").performClick(); page.waitUntil(10_000) { has("on foot from Hotel Brygga") }
    }
    /** The clocks of the place are not those of the phone, so the place is named. */
    @Test fun inAnotherZone() { open(trip(stay = true, place = "Atlantic/Azores")); shots("leave-zone", "Leave by 11:00 Azores time") }
    @Test fun theQuestionAndThenNoStart() {
        val f = trip(stay = false); open(f); shots("leave-question", "Tell you when to leave?"); assertFalse(has("Leave by"))
        page.onNodeWithText("Not now").performScrollTo().performClick(); page.waitUntil(5_000) { !has("Tell you when to leave?") }; shots("leave-nostart", "11:30"); assertFalse("Not now is final", has("Tell you when to leave?")); page.onNodeWithContentDescription("Directions to Kestrel Cars, 4 Harbour Road, 7410 Selvhaven").assertExists()
    }
    /** The page shows a visit from 18:00 of the evening before, by the clock of the phone. */
    @Test fun aVisit() {
        val evening = java.time.LocalTime.now().hour >= 18; if (!evening) { day = LocalDate.now(); TripBuild.todayOverride = day }
        trip(stay = true); val f = runBlocking { val (f, m) = folder("Your health", Folder.HEALTH); dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "appointment", words = "Blood test with Dr. Linde", value = "${day}T${if (evening) "10:50" else "23:30"}", quote = "x", source = FolderEntry.MAIL, sourceId = m, at = 1, place = """{"at":"Praxis Linde","address":"7 Elm Street, Selvhaven","lat":54.325,"lon":10.16}"""))); f }
        open(f); shots("leave-visit", "Leave by ${if (evening) "10:20" else "23:10"}"); assertTrue("in the evening the car is picked up", has(if (evening) "About 20 min by public transport from Hotel Brygga" else "About 10 min by car from Hotel Brygga"))
    }
}
