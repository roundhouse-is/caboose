package app.caboose.folders

import app.caboose.mail.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

/** A trip's receipt offers come from the decision model alone, and one moved out never comes back. */
class FolderExpensesTest {
    private val zone = ZoneId.of("Europe/Lisbon")
    private val own = "mara@example.test"
    private fun ms(s: String) = java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli()

    private fun full(uid: Long, from: String, name: String, subject: String, date: String, messageId: String, text: String) =
        Full(Header(uid, from, name, subject, ms(date), messageId), own, Parsed(emptyMap(), text, emptyList(), emptyList()))

    private class Backend(private val owner: String, val items: List<Full>) : MailBackend {
        override val own = owner
        override fun list(folder: String, criteria: String, limit: Int): List<Full> {
            val w = Regex("\"([^\"]*)\"").find(criteria)?.groupValues?.get(1).orEmpty()
            return items.filter { f ->
                w.isEmpty() || (f.header.subject + "\n" + f.parsed.text + "\n" + f.header.from).contains(w, ignoreCase = true)
            }.take(limit)
        }
        override fun get(folder: String, uid: Long): Full? = items.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    private suspend fun tripFolder(dao: FakeFolders): Long {
        val id = dao.insert(Folder(name = "Trip to Lyon", state = Folder.KEPT, createdAt = ms("2026-12-01T09:00:00+00:00"), checkedAt = ms("2026-12-17T08:00:00+00:00"), seenAt = ms("2026-12-17T08:00:00+00:00"), said = Folder.NONE))
        // Two plans make a trip from 12 to 16 December in Lyon.
        dao.insertEntries(listOf(
            FolderEntry(id = 1, folderId = id, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train to Lyon", value = "2026-12-12T09:00",
                quote = "Train to Lyon", at = ms("2026-12-01T09:00:00+00:00"),
                plan = Leg(type = Leg.TRAIN, number = "TGV 1", from = Spot("Paris", "PAR"), to = Spot("Lyon", "LYS"), end = "2026-12-12T13:00").text),
            FolderEntry(id = 2, folderId = id, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train home", value = "2026-12-16T18:00",
                quote = "Train home", at = ms("2026-12-01T09:00:00+00:00"),
                plan = Leg(type = Leg.TRAIN, number = "TGV 2", from = Spot("Lyon", "LYS"), to = Spot("Paris", "PAR"), end = "2026-12-16T22:00").text),
        ))
        return id
    }

    private fun work(dao: FakeFolders, box: Backend, decision: suspend (String, JsonObject) -> Boolean?) = FolderWork(
        dao = dao,
        accounts = { listOf(Linked("1", own, MailStore(MapKv()), null) { box }) },
        model = { FolderModel(8_000) { _, _ -> "{}" } },
        clock = { ms("2026-12-17T12:00:00+00:00") },
        zone = zone, language = "English",
        receipt = decision,
    )

    @Test fun aHotelMailFromAnotherCityIsNotOffered() = runBlocking {
        val hotel = full(1, "desk@seeblick.example", "Hotel Seeblick", "Your stay in Zurich", "2026-12-14T18:00:00+00:00",
            "<seeblick@hotel.example>", "Your stay in Zurich, 13 to 14 December. Total 240.00 EUR.")
        val dao = FakeFolders(); val id = tripFolder(dao)
        val asked = ArrayList<String>()
        work(dao, Backend(own, listOf(hotel))) { _, state -> asked += state["mail"]!!.jsonObject["subject"]!!.jsonPrimitive.content; false }.look(id)
        // The decision model is asked about every mail of the trip's days; words do not pick receipts.
        assertEquals(listOf("Your stay in Zurich"), asked)
        assertTrue(FolderTold.of(dao.one(id)!!).receipts.isEmpty())
    }

    @Test fun noDecisionModelNoOffer() = runBlocking {
        val taxi = full(1, "receipts@taxis.example", "Taxis Lyon", "Your ride receipt", "2026-12-14T21:15:00+00:00",
            "<taxi@rides.example>", "Thank you for riding with Taxis Lyon on 14 December 2026. Total paid: 14.20 EUR.")
        val dao = FakeFolders(); val id = tripFolder(dao)
        work(dao, Backend(own, listOf(taxi))) { _, _ -> null }.look(id)
        assertTrue(FolderTold.of(dao.one(id)!!).receipts.isEmpty())
    }

    @Test fun movedOutReceiptNeverComesBack() = runBlocking {
        val taxi = full(1, "receipts@taxis.example", "Taxis Lyon", "Your ride receipt", "2026-12-14T21:15:00+00:00",
            "<taxi@rides.example>", "Thank you for riding with Taxis Lyon on 14 December 2026. Total paid: 14.20 EUR.")
        val dao = FakeFolders(); val id = tripFolder(dao); val other = dao.insert(Folder(name = "Car service", state = Folder.KEPT, createdAt = 2000, checkedAt = 2000))
        val mailRow = FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<taxi@rides.example>", sender = taxi.header.from,
            senderName = taxi.header.fromName, subject = taxi.header.subject, at = taxi.header.dateMs, text = taxi.parsed.text,
            place = FolderMail.IN, fits = "yes", readAt = taxi.header.dateMs, byPerson = true)
        val mailId = dao.insertMail(mailRow)
        val w = work(dao, Backend(own, listOf(taxi))) { _, _ -> true }
        assertNotNull(w.move(id, listOf(mailId), emptyList(), other))
        val told = FolderTold.of(dao.one(id)!!)
        assertTrue("the moved receipt key joins notReceipts", "<taxi@rides.example>" in told.notReceipts)
        // Even when the mail is found again, it is not offered anymore.
        dao.dropMails(listOf(mailId))
        w.look(id)
        assertTrue(FolderTold.of(dao.one(id)!!).receipts.isEmpty())
    }
}
