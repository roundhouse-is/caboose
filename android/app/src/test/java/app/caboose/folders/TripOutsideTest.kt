package app.caboose.folders

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

/** A paper or mail with a booking outside the trip's frame waits under Not sure about, and a paper is named by its title. */
class TripOutsideTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private var now = ms("2026-12-20T12:00:00+01:00")
    private fun ms(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private fun day(s: String) = s.takeIf { it.isNotEmpty() }?.let { java.time.LocalDate.parse(it) }

    private val ticketText = "Train ticket, Hamburg to Munich. Train ICE 512 on 2 December 2026 at 09:00 from Hamburg to Munich."
    private val quote = "Train ICE 512 on 2 December 2026 at 09:00 from Hamburg to Munich."

    private fun model(title: String?) = FolderModel(8_000) { system, _ ->
        if (!system.startsWith("You read mails")) return@FolderModel "{}"
        val entry = buildJsonObject {
            put("mail", "1"); put("kind", "plan"); put("type", "train"); put("number", "ICE 512")
            put("start", "2026-12-02T09:00"); put("until", "2026-12-02T13:00")
            put("from", "Hamburg"); put("to", "Munich"); put("quote", quote)
            put("words", "Train to Munich")
        }
        val raw = buildJsonObject {
            put("entries", buildJsonArray { add(entry) })
            if (title != null) put("titles", buildJsonArray { add(buildJsonObject { put("mail", "1"); put("title", title) }) })
        }
        raw.toString()
    }

    private suspend fun folder(dao: FakeFolders, line: String = "Dresden trip"): Long {
        val data = TripData(listOf(TripStated("Dresden", source = TripStated.MINE)), from = "2027-01-09", to = "2027-01-11")
        return dao.insert(Folder(name = line, state = Folder.KEPT, kind = Folder.TRIP, trip = data.text, createdAt = now, checkedAt = now, said = Folder.NONE))
    }

    private fun work(dao: FakeFolders, title: String? = "Train ticket, Hamburg to Munich") =
        FolderWork(dao, { emptyList() }, { model(title) }, { now }, zone, "English")

    @Test fun aPaperBookingOutsideTheFrameWaitsUnderNotSureAbout() = kotlinx.coroutines.runBlocking {
        val dao = FakeFolders(); val id = folder(dao)
        val at = ms("2026-12-12T10:00:00+01:00")
        val p = FolderPapers.added(id, FolderMail.SHARED, "Pass_5190_2026.pdf", at, ticketText)
        dao.insertMail(p)
        work(dao).read(id)
        val m = dao.mailsOnce(id).single()
        assertEquals(FolderMail.WAITS, m.place)
        assertEquals(FolderFit.OTHER + "Another trip to Munich, 2 Dec?", m.why)
        assertEquals("Train ticket, Hamburg to Munich", m.title)
        val s = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        assertTrue("not drawn as a plan", s.plans.isEmpty() && s.papers.isEmpty())
        assertNull(FolderTrip.of(s, zone, least = 1))
    }

    @Test fun aMailBookingOutsideTheFrameWaitsUnderNotSureAbout() = kotlinx.coroutines.runBlocking {
        val dao = FakeFolders(); val id = folder(dao)
        val m = FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<ticket@rail.example>", sender = "tickets@rail.example", senderName = "Rail",
            subject = "Your train ticket", at = ms("2026-11-18T09:00:00+01:00"), text = ticketText, fits = "yes", place = FolderMail.IN)
        dao.insertMail(m)
        work(dao).read(id)
        val got = dao.mailsOnce(id).single()
        assertEquals(FolderMail.WAITS, got.place)
        assertEquals(FolderFit.OTHER + "Another trip to Munich, 2 Dec?", got.why)
        assertTrue(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).plans.isEmpty())
    }

    @Test fun aBookingJustInsideTheMarginStays() = kotlinx.coroutines.runBlocking {
        val dao = FakeFolders(); val id = folder(dao)
        val at = ms("2026-12-12T10:00:00+01:00")
        val p = FolderPapers.added(id, FolderMail.SHARED, "Pass_5191_2026.pdf", at, "Train ticket. Train ICE 513 on 6 January 2027 at 09:00 from Hamburg to Munich.")
        dao.insertMail(p)
        val w = FolderWork(dao, { emptyList() }, {
            FolderModel(8_000) { system, _ ->
                if (!system.startsWith("You read mails")) return@FolderModel "{}"
                val e = buildJsonObject {
                    put("mail", "1"); put("kind", "plan"); put("type", "train"); put("number", "ICE 513")
                    put("start", "2027-01-06T09:00"); put("until", "2027-01-06T13:00")
                    put("from", "Hamburg"); put("to", "Munich"); put("quote", "Train ICE 513 on 6 January 2027 at 09:00 from Hamburg to Munich.")
                    put("words", "Train to Munich")
                }
                buildJsonObject { put("entries", buildJsonArray { add(e) }) }.toString()
            }
        }, { now }, zone, "English")
        w.read(id)
        val got = dao.mailsOnce(id).single()
        assertEquals(FolderMail.IN, got.place)
        assertEquals("", got.why)
        assertTrue(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).plans.isNotEmpty())
    }

    @Test fun aPaperIsNamedByItsTitleOrTheDayItWasAdded() {
        val at = ms("2026-12-12T10:00:00+01:00")
        val leg = Leg(type = Leg.STAY, name = "Hotel Kieselhof", from = Spot("Hotel Kieselhof", address = "Kieselgasse 12, 01067 Dresden"), end = "2027-01-11T11:00")
        fun from(p: FolderMail): String {
            val e = FolderEntry(id = 1, folderId = 1, kind = Leg.KIND, words = "Hotel Kieselhof", value = "2027-01-09T15:00", quote = "", sourceId = p.id, at = at, plan = leg.text)
            val t = FolderTrip.of(FolderState(listOf(p), listOf(e), zone), zone, least = 1)!!
            return t.from(t.stops.single())
        }
        val raw = FolderPapers.added(1, FolderMail.SHARED, "Pass_5190_2026.pdf", at).copy(id = 5, place = FolderMail.IN)
        assertEquals("From the paper \"Train ticket, Hamburg to Munich\".", from(raw.copy(title = "Train ticket, Hamburg to Munich")))
        assertEquals("From a paper you added on 12 Dec.", from(raw))
        assertEquals("From a paper you added on 12 Dec.", from(raw.copy(title = "Pass_5190_2026.pdf")))
    }

    @Test fun anOlderBackupMailWithoutTitleStillDecodes() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val old = """{"folders":[{"id":1,"name":"Dresden trip","state":"kept","createdAt":10,"checkedAt":10}],"mails":[{"id":1,"folderId":1,"account":"1","box":"all","uid":7,"sender":"a@b.example","subject":"Pass_5190_2026.pdf","at":10,"text":"Ticket","place":"in","paper":"shared"}],"entries":[]}"""
        val older = json.decodeFromString<FolderCopy>(old).mails.single()
        assertEquals("", older.title)
        assertNull(FolderPapers.title(older))

        val copy = FolderCopy(emptyList(), listOf(older.copy(title = "Train ticket, Hamburg to Munich")), emptyList())
        val back = json.decodeFromString<FolderCopy>(json.encodeToString(copy)).mails.single()
        assertEquals("Train ticket, Hamburg to Munich", back.title)
        assertEquals("Train ticket, Hamburg to Munich", FolderPapers.title(back))
    }
}
