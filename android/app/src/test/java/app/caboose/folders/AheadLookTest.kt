package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The folder is looked through once for what a booking of the next two days lacks, and nobody is asked what a mail answers. */
class AheadLookTest {
    private val zone = ZoneId.of("Europe/Berlin"); private val day = LocalDate.parse("2026-03-17"); private val dao = FakeFolders(); private var asked = 0
    private var now = LocalDateTime.parse("2026-03-16T09:00").atZone(zone).toInstant().toEpochMilli(); private var answer: () -> String = { "{\"found\":[]}" }
    private val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> asked++; answer() } }, { now }, zone, "English")

    private fun mail(id: Long, text: String) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id, sender = "post@trip.example", senderName = "Gasthof Lind", subject = "Your table",
        at = Instant.parse("2026-02-03T09:00:00Z").toEpochMilli() + id, text = text, place = FolderMail.IN, readAt = 1)
    private val table = FolderEntry(folderId = 1, kind = Leg.KIND, words = "Table for two", value = "$day", quote = "Your table for two on 17 March 2026 is booked.", sourceId = 1, at = 1, plan = Leg(type = Leg.TABLE, name = "Gasthof Lind", booking = "GL-4471").text)
    @Before fun up() = runBlocking {
        dao.insert(Folder(id = 1, name = "March", state = Folder.KEPT, kind = Folder.TRIP, createdAt = 1, checkedAt = 1, said = Folder.NONE)); dao.insertEntries(listOf(table))
        dao.insertMails(listOf(mail(1, "Your table for two on 17 March 2026 is booked.\nWe expect you at 19:00.\n2 Mill Lane, telephone +49 30 5550 1234."))); Unit
    }
    private suspend fun evening() = Ahead.eveningOf(Ahead.of(FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone), zone, looked = FolderTold.of(dao.one(1)!!).looked), day, zone)!!
    private fun gives(vararg f: List<String>) { answer = { f.joinToString(",", "{\"found\":[", "]}") { "{\"mail\":\"${it[0]}\",\"field\":\"${it[1]}\",\"value\":\"${it[2]}\",\"quote\":\"${it[3]}\"}" } } }

    @Test fun aMailThatHasTheTimeIsReadAndNobodyIsAsked() = runBlocking {
        gives(listOf("1", "time", "19:00", "We expect you at 19:00."), listOf("1", "address", "2 Mill Lane", "2 Mill Lane, telephone +49 30 5550 1234."), listOf("1", "phone", "+49 30 5550 1234", "2 Mill Lane, telephone +49 30 5550 1234."))
        assertNull("not looked through yet", evening().ask); work.lookAhead(1)
        evening().let { assertEquals("Tomorrow 19:00: Table at Gasthof Lind", it.title); assertNull(it.ask); assertEquals("+49 30 5550 1234", it.of[0].card.phone); assertEquals("2 Mill Lane", it.of[0].card.address) }
        work.lookAhead(1); assertEquals("nothing is missing any more", 1, asked)
    }

    @Test fun nothingFoundAsksThePersonAndOnlyANewMailIsReadAgain() = runBlocking {
        work.lookAhead(1); work.lookAhead(1); assertEquals(1, asked); assertEquals(AheadAsk.WHEN, evening().ask!!.words)
        dao.insertMails(listOf(mail(2, "Table GL-4471 on 17 March 2026: please come at 20:30."))); assertNull("a new mail may say it", evening().ask)
        gives(listOf("2", "time", "20:30", "Table GL-4471 on 17 March 2026: please come at 20:30."))
        work.lookAhead(1); assertEquals(2, asked); assertEquals("Tomorrow 20:30: Table at Gasthof Lind", evening().title)
        assertEquals("the time stands with its mail", 2L, FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).planEntries.first { it.value.contains("20:30") }.sourceId)
    }

    @Test fun whatDoesNotStandInTheMailIsNotKept() = runBlocking {
        gives(listOf("1", "time", "18:00", "We expect you at 19:00."), listOf("1", "time", "20:00", "We expect you at 20:00."), listOf("1", "phone", "+49 30 1111 1111", "2 Mill Lane, telephone +49 30 5550 1234."))
        work.lookAhead(1); assertEquals("$day", dao.entriesOnce(1).single().value); assertTrue(evening().of[0].card.phone.isEmpty()); assertEquals(AheadAsk.WHEN, evening().ask!!.words)
    }

    @Test fun aServerThatIsAwayAsksNothingAndIsTriedAgain() = runBlocking {
        answer = { throw IOException("away") }; work.lookAhead(1); assertNull(evening().ask); assertTrue(FolderTold.of(dao.one(1)!!).looked.isEmpty())
        gives(listOf("1", "time", "19:00", "We expect you at 19:00.")); work.lookAhead(1); assertEquals("Tomorrow 19:00: Table at Gasthof Lind", evening().title)
    }

    @Test fun theCheckInOfARoomIsKept() = runBlocking {
        dao.updateEntries(listOf(dao.entriesOnce(1).single().copy(words = "Room", quote = "Your room", plan = Leg(type = Leg.STAY, name = "Haus Brandt").text)))
        dao.updateMails(listOf(dao.mailsOnce(1).single().copy(text = "Haus Brandt\nYour room from 17 March 2026 to 19 March 2026.\nCheck-in from 15:00, check-out until 11:00.")))
        gives(listOf("1", "time", "15:00", "Check-in from 15:00, check-out until 11:00.")); work.lookAhead(1)
        assertEquals("Tomorrow from 15:00: check in", evening().title)
    }

    /** Both apps read ahead-look.json. */
    @Test fun thePersonsOwnNumberAndOpeningHoursAreNotKept() {
        for (c in Json.parseToJsonElement(javaClass.getResource("/ahead-look.json")!!.readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }) {
            fun s(k: String) = c[k]!!.jsonPrimitive.content
            assertEquals("${s("field")} ${s("value")} in: ${s("text")}", s("kept") == "true", AheadLook.fits(s("field"), s("value"), s("quote"), s("text")))
        }
    }

    @Test fun whatIsMoreThanTwoDaysAwayWaits() = runBlocking { now -= 3 * 86_400_000L; work.lookAhead(1); assertEquals(0, asked) }
}
