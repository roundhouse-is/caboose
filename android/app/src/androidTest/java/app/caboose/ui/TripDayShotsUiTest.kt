package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The page of the three-stop trip before it, on a hop day and after it, with the gaps that are open. All data is invented. */
class TripDayShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null }
    @After fun tidy(): Unit = runBlocking { folders.clear(); FolderDesk.start.value = null; ctx.getSharedPreferences("folder_watch", android.content.Context.MODE_PRIVATE).edit().putBoolean("asked", false).commit() }

    /// Three stays and a train between two of them, the first day being [first].
    private fun seed(first: LocalDate, seen: List<String> = listOf("Selvhaven", "Kornmark", "Tindvik")) = runBlocking {
        ctx.getSharedPreferences("folder_watch", android.content.Context.MODE_PRIVATE).edit().putBoolean("asked", true).commit()
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
        app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
        val now = System.currentTimeMillis()
        fun at(d: LocalDate) = d.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val stated = TripData(listOf(TripStated("Selvhaven", source = TripStated.LINE)), seen = seen)
        id = folders.insert(Folder(name = "Norland trip", given = "Selvhaven trip December 2026", state = Folder.KEPT, kind = Folder.TRIP, trip = stated.text, createdAt = now - 86_400_000L, checkedAt = now, seenAt = now, said = Folder.NONE))
        suspend fun mail(uid: Long, name: String, subject: String, text: String) = folders.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = uid, messageId = "<seed-$uid@trip.example>", sender = "booking@stays.example",
            senderName = name, subject = subject, at = at(first.minusDays(20)), text = text, fits = "yes", place = FolderMail.IN, readAt = at(first.minusDays(20))))
        suspend fun stay(uid: Long, name: String, town: String, a: LocalDate, b: LocalDate): FolderEntry {
            val m = mail(uid, name, "Your stay at $name", "$name, $town. Check-in ${day(a)}, check-out ${day(b)}.")
            return FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = m, kind = Leg.KIND, words = name, value = "$a", quote = "$name, $town. Check-in ${day(a)}, check-out ${day(b)}.", at = at(first.minusDays(20)),
                plan = Leg(type = Leg.STAY, name = name, from = Spot(name, address = "Strandgata $uid, 880$uid $town, Norland", zone = "Europe/Oslo"), end = "$b").text)
        }
        val rail = mail(11, "Norland Rail", "Your train to Kornmark", "Train R 41 Selvhaven to Kornmark on ${day(first.plusDays(3))} at 11:04.")
        folders.insertEntries(listOf(
            stay(1, "Hotel Brygga", "Selvhaven", first, first.plusDays(3)),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = rail, kind = Leg.KIND, words = "Train to Kornmark", value = "${first.plusDays(3)}T11:04", quote = "Train R 41 Selvhaven to Kornmark on ${day(first.plusDays(3))} at 11:04.", at = at(first.minusDays(20)),
                plan = Leg(type = Leg.TRAIN, number = "R 41", from = Spot("Selvhaven", zone = "Europe/Oslo"), to = Spot("Kornmark", zone = "Europe/Oslo"), end = "${first.plusDays(3)}T13:20").text),
            stay(2, "Pension Lind", "Kornmark", first.plusDays(3), first.plusDays(5)),
            stay(3, "Tindvik Fjordhotell", "Tindvik", first.plusDays(5), first.plusDays(7)),
        ))
    }

    private fun day(d: LocalDate) = "${d.dayOfMonth} " + d.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The words stand in a node's text, or in its description when the card is read as one. */
    private fun has(s: String) = page.onAllNodes(hasText(s, substring = true, ignoreCase = true).or(hasContentDescription(s, substring = true, ignoreCase = true))).fetchSemanticsNodes().isNotEmpty()

    private fun capture(phase: String, first: LocalDate, wants: List<String>, scroll: String, theme: String, scale: Float, tag: String, seen: List<String> = listOf("Selvhaven", "Kornmark", "Tindvik")) {
        seed(first, seen)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(5_000) { has(wants[0]) }
        shot("page-$phase-$tag")
        wants.forEach { check(has(it)) { "missing: $it" } }
        page.onAllNodesWithText(scroll, substring = true)[0].performScrollTo()
        if (phase == "after") { page.onNodeWithText(scroll).performClick(); page.waitUntil(5_000) { has("Nothing planned") } }
        shot("page-$phase-days-$tag")
        page.onAllNodesWithText("Papers", substring = true, ignoreCase = true)[0].performScrollTo()
        shot("page-$phase-papers-$tag")
        page.onAllNodesWithText("Reminders", substring = true)[0].performScrollTo()
        val note = page.onAllNodesWithText("Notices are off", substring = true)
        if (note.fetchSemanticsNodes().isNotEmpty()) note[0].performScrollTo()
        shot("page-$phase-end-$tag")
    }

    private fun added(theme: String, scale: Float, tag: String) {
        seed(today.plusDays(4), listOf("Selvhaven"))
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(5_000) { has("Undo Kornmark") }
        shot("page-added-$tag")
        page.onAllNodesWithText("Undo Tindvik", substring = true)[0].performScrollTo()
        shot("page-added-undo-$tag")
    }

    private val today = LocalDate.now()
    private fun before(theme: String, scale: Float, tag: String) = capture("before", today.plusDays(4), listOf("Not booked yet", "Starts in 4 days", "No way from Kornmark to Tindvik yet", "Nothing planned"), "Nothing planned", theme, scale, tag)
    private fun during(theme: String, scale: Float, tag: String) = capture("during", today.minusDays(3), listOf("Show the other", "Day 4 of 8", "Selvhaven to Kornmark today"), "Show the other", theme, scale, tag)
    private fun after(theme: String, scale: Float, tag: String) = capture("after", today.minusDays(10), listOf("Show the days", "This trip is over"), "Show the days", theme, scale, tag)

    @Test fun beforeLightNormal() = before("light", 1f, "light-normal")
    @Test fun beforeDarkNormal() = before("dark", 1f, "dark-normal")
    @Test fun beforeLightLargest() = before("light", 2f, "light-largest")
    @Test fun beforeDarkLargest() = before("dark", 2f, "dark-largest")
    @Test fun duringLightNormal() = during("light", 1f, "light-normal")
    @Test fun duringDarkNormal() = during("dark", 1f, "dark-normal")
    @Test fun duringLightLargest() = during("light", 2f, "light-largest")
    @Test fun duringDarkLargest() = during("dark", 2f, "dark-largest")
    @Test fun afterLightNormal() = after("light", 1f, "light-normal")
    @Test fun afterDarkNormal() = after("dark", 1f, "dark-normal")
    @Test fun afterLightLargest() = after("light", 2f, "light-largest")
    @Test fun afterDarkLargest() = after("dark", 2f, "dark-largest")
    @Test fun addedLightNormal() = added("light", 1f, "light-normal")
    @Test fun addedDarkNormal() = added("dark", 1f, "dark-normal")
    @Test fun addedLightLargest() = added("light", 2f, "light-largest")
    @Test fun addedDarkLargest() = added("dark", 2f, "dark-largest")
}
