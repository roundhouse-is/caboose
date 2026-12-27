package app.caboose.folders

import app.caboose.mail.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A matter with more mails than one search gives: the folder has all of them, also the oldest. */
class FolderLongMatterTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val own = "owner@example.test"
    private val first = LocalDate.parse("2026-11-01")
    private fun at(day: Long) = first.plusDays(day).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
    /** One mail a day, each with the number of the case, as uid 1 to 31. */
    private val mails = (0L until 31).map { n ->
        Full(Header(n + 1, "support@kestrel-laptops.example", "Kestrel Laptops", "Your repair, part ${n + 1}", at(n), "<long$n@mail.example>"), own, Parsed(emptyMap(), "News about case KL-4471902.", emptyList(), emptyList()))
    }

    /** Keeps to the days asked for and gives the newest, as each real server does. */
    private inner class Box : MailBackend {
        val asked = ArrayList<Pair<String, Int>>()
        override val own = this@FolderLongMatterTest.own
        override fun list(folder: String, criteria: String, limit: Int): List<Full> {
            asked += criteria to limit
            val since = Regex("SINCE (\\S+)").find(criteria)?.let { LocalDate.parse(it.groupValues[1], DateTimeFormatter.ofPattern("d-MMM-yyyy", Locale.ENGLISH)) }
            return mails.filter { m -> since == null || !Instant.ofEpochMilli(m.header.dateMs).atZone(zone).toLocalDate().isBefore(since) }.sortedByDescending { it.header.uid }.take(limit)
        }
        override fun get(folder: String, uid: Long): Full? = mails.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: java.io.File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    private val box = Box(); private val dao = FakeFolders()
    private var now = at(31)
    private val work = FolderWork(dao, { listOf(Linked("1", own, MailStore(MapKv()), null) { box }) }, {
        FolderModel(50_000) { _, _ -> (1..30).joinToString(",", "{\"mails\":[", "]}") { "{\"mail\":\"$it\",\"fits\":\"yes\",\"number\":\"KL-4471902\"}" } }
    }, { now }, zone, "English")
    private suspend fun inside(id: Long) = dao.mailsOnce(id).filter { it.place == FolderMail.IN }.map { it.uid }.sorted()

    @Test fun theFirstSearchGoesBackToTheOldestMail() = runBlocking {
        val id = work.find("Laptop repair", listOf("laptop", "repair"))!!
        assertEquals((1L..31).toList(), inside(id))
        assertTrue("${box.asked}", box.asked.size <= 8 && box.asked.all { it.second <= 200 })
    }

    /** As one that was made before: the newest are in, and one of the oldest was put away by the person. */
    @Test fun aFolderFromBeforeGetsItsOldestMailsOnce() = runBlocking {
        val id = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = at(30), checkedAt = at(30)))
        fun row(uid: Long, place: String) = FolderMail(folderId = id, account = "1", box = "all", uid = uid, messageId = "<long${uid - 1}@mail.example>", refs = "", sender = "support@kestrel-laptops.example", senderName = "Kestrel Laptops",
            subject = "Your repair, part $uid", at = at(uid - 1), text = "News about case KL-4471902.", hosts = "", own = false, newsletter = false, failed = false, fits = "yes", number = "KL-4471902", place = place, readAt = 0)
        dao.insertMails((12L..31).map { row(it, FolderMail.IN) } + row(3, FolderMail.OUT).copy(byPerson = true))
        assertEquals(emptyList<String>(), work.look(id))
        assertEquals("the person put the third away", (1L..31).filter { it != 3L }, inside(id))
        assertTrue(TripData.of(dao.one(id)!!.trip).whole)
        box.asked.clear(); now += FolderWork.LOOK_MS
        work.look(id)
        assertTrue("later looks keep to the new days: ${box.asked}", box.asked.isNotEmpty() && box.asked.all { "SINCE" in it.first })
    }
}
