package app.caboose.calendar

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.TempChat
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import app.caboose.folders.Leg
import app.caboose.folders.Spot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** The cases in lookup.json, which the iPhone app reads too. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class DayLookupTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/lookup.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    private fun entry(e: JsonObject) = DayLookup.Entry(e.s("folder"), e.s("kind"), e.s("words"), e.s("value"), e.s("end"), e.s("shown"), e.b("unconfirmed"))
    private fun calendar(e: JsonObject) = when (e.s("state")) {
        "unread" -> DayLookup.CalendarState.Unread(e.s("why"))
        "no_match" -> DayLookup.CalendarState.NoMatch(e.s("not_read"))
        else -> DayLookup.CalendarState.Empty(e.s("not_read"))
    }
    private fun folders(c: JsonObject): DayLookup.Folders = c["folders"]?.jsonObject?.let {
        if (it.s("state") == "skipped") DayLookup.Folders.Skipped(it.s("why")) else DayLookup.Folders.Read(c.l("entries").map(::entry))
    } ?: DayLookup.Folders.Read(c.l("entries").map(::entry))
    private fun mail(e: JsonObject) = when (e.s("state")) {
        "found" -> DayLookup.Mail.Found(e.s("text"))
        "not_searched" -> DayLookup.Mail.NotSearched(e.s("why"))
        "partial" -> DayLookup.Mail.EmptyPartial(e.s("searched"), e.s("missed"))
        else -> DayLookup.Mail.Empty
    }

    @Test fun eachCaseIsTheSameWordsOnBothPhones() {
        val cases = doc.l("cases")
        assertTrue(cases.size >= 8)
        for (c in cases) {
            val first = LocalDate.parse(c.s("from")); val last = LocalDate.parse(c.s("to"))
            val got = DayLookup.text(c.s("span"), calendar(c["calendar"]!!.jsonObject), folders(c), first, last, c.s("words"), mail(c["mail"]!!.jsonObject))
            assertEquals(c.s("id"), c.all("lines").joinToString("\n"), got)
        }
    }

    @Test fun foldersGiveOnlyTheirDatedEntriesForTheDays() = runBlocking {
        val ctx: Application = ApplicationProvider.getApplicationContext()
        val db = TempChat.memoryDb(ctx)
        try {
            val dao = db.folders()
            val f = dao.insert(Folder(name = "Norland trip", kind = Folder.TRIP, state = Folder.KEPT, createdAt = 1, checkedAt = 2, said = Folder.NONE))
            val day = "2026-12-13"
            dao.insertEntries(listOf(
                FolderEntry(folderId = f, kind = Leg.KIND, words = "Train to Kornmark", value = "${day}T10:30", quote = "Train", at = 1,
                    plan = Leg(type = Leg.TRAIN, number = "R 41", from = Spot("Selvhaven"), to = Spot("Kornmark"), end = "${day}T12:10").text),
                FolderEntry(folderId = f, kind = "expect", words = "Desk fan", value = "2026-12-12", due = "2026-12-15", quote = "Fan", at = 2),
                FolderEntry(folderId = f, kind = "appointment", words = "Dentist", value = "${day}T09:00", quote = "Dentist", at = 3),
                FolderEntry(folderId = f, kind = "appointment", words = "Unconfirmed", value = "${day}T11:00", quote = "Unconfirmed", at = 4, doubt = FolderEntry.NEW),
                FolderEntry(folderId = f, kind = "event", words = "Booked the train", value = "${day}T08:00", quote = "Booked", at = 5),
                FolderEntry(folderId = f, kind = "step", who = "person", words = "Pack", value = "", due = day, quote = "Pack", at = 6),
            ))
            val got = DayLookup.entries(db, ZoneOffset.UTC)
            assertEquals(listOf("Dentist", "Desk fan", "Train R 41 to Kornmark", "Unconfirmed"), got.map { it.words }.sorted())
            assertTrue(got.first { it.words == "Train R 41 to Kornmark" }.shown.contains("10:30"))
            assertTrue(got.first { it.words == "Desk fan" }.shown.contains("2026") || got.first { it.words == "Desk fan" }.shown.contains("December"))
            assertTrue("shown names the range end", got.first { it.words == "Desk fan" }.shown.contains("15"))
            assertTrue("unconfirmed is marked", got.first { it.words == "Unconfirmed" }.unconfirmed)
            assertTrue(DayLookup.anyDated(db, ZoneOffset.UTC))
        } finally { db.close() }
    }

    @Test fun aTimeRangeKeepsOnlyEntriesInsideIt() {
        val e = DayLookup.Entry("Clinic", "appointment", "Dentist", "2026-12-13T09:00", "2026-12-13T09:00", "Sun 13 Dec 2026 at 09:00")
        val night = DayLookup.Entry("Trip", "plan", "Train", "2026-12-13T16:00", "2026-12-13T17:30", "Sun 13 Dec 2026 at 16:00")
        val entries = listOf(e, night)
        val from = LocalDateTime.parse("2026-12-13T15:00")
        val to = LocalDateTime.parse("2026-12-13T18:00")
        val got = DayLookup.text("Sun 13 Dec 2026 15:00 to 18:00", DayLookup.CalendarState.Empty(), DayLookup.Folders.Read(entries),
            LocalDate.parse("2026-12-13"), LocalDate.parse("2026-12-13"), "train", DayLookup.Mail.Empty, from, to)
        assertTrue(got, got.contains("Train") && !got.contains("Dentist"))
    }

    @Test fun aDayThatIsLongOverIsSaidToBeSo() {
        fun of(day: String) = LocalDate.parse(day).let { DayLookup.text("that day", DayLookup.CalendarState.Empty(), DayLookup.Folders.Read(emptyList()), it, it, "dentist", DayLookup.Mail.NotSearched("No mail account is connected."), today = LocalDate.parse("2026-12-26")) }
        assertTrue(of("2026-01-07").endsWith("\nThat time is long over, today is 2026-12-26. Unless the user named that year, look at the same days of 2027 before you answer."))
        assertTrue("long over" !in of("2026-12-20") && "long over" !in of("2027-01-07"))
    }
}
