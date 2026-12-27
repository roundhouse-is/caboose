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
    private var mails = (0L until 31).map { n ->
        Full(Header(n + 1, "support@kestrel-laptops.example", "Kestrel Laptops", "Your repair, part ${n + 1}", at(n), "<long$n@mail.example>"), own, Parsed(emptyMap(), "News about case KL-4471902.", emptyList(), emptyList()))
    }

    /** Keeps to the days asked for and gives the newest, as each real server does. */
    private inner class Box : MailBackend {
        val asked = ArrayList<Pair<String, Int>>()
        /** Stands in for a server that is too slow for a search without a day. */
        var refusesOld = false
        override val own = this@FolderLongMatterTest.own
        override fun list(folder: String, criteria: String, limit: Int): List<Full> {
            asked += criteria to limit
            if (refusesOld && "SINCE" !in criteria) throw MailException(Fault.Offline, "too slow")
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

    private fun row(id: Long, uid: Long, place: String = FolderMail.IN) = FolderMail(folderId = id, account = "1", box = "all", uid = uid, messageId = "<long${uid - 1}@mail.example>", refs = "", sender = "support@kestrel-laptops.example", senderName = "Kestrel Laptops",
        subject = "Your repair, part $uid", at = at(uid - 1), text = "News about case KL-4471902.", hosts = "", own = false, newsletter = false, failed = false, fits = "yes", number = "KL-4471902", place = place, readAt = at(30))
    /** A folder that an earlier version made: the newest are in, and one of the oldest was put away by the person. */
    private suspend fun before(number: String = "KL-4471902"): Long {
        val id = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = at(30), checkedAt = at(30), seenAt = at(30)))
        dao.insertMails(((12L..31).map { row(id, it) } + row(id, 3, FolderMail.OUT).copy(byPerson = true)).map { it.copy(number = number) })
        return id
    }
    private fun mail(uid: Long, day: Long, text: String) = Full(Header(uid, "support@kestrel-laptops.example", "Kestrel Laptops", "Your repair", at(day), "<more$uid@mail.example>"), own, Parsed(emptyMap(), text, emptyList(), emptyList()))

    @Test fun theFirstSearchGoesBackToTheOldestMail() = runBlocking {
        val id = work.find("Laptop repair", listOf("laptop", "repair"))!!
        assertEquals((1L..31).toList(), inside(id))
        assertTrue("${box.asked}", box.asked.size <= 8 && box.asked.all { it.second <= 200 })
    }

    @Test fun aFolderFromBeforeGetsItsOldestMailsOnce() = runBlocking {
        val id = before()
        assertEquals(emptyList<String>(), work.look(id))
        assertEquals("the person put the third away", (1L..31).filter { it != 3L }, inside(id))
        box.asked.clear(); now += FolderWork.LOOK_MS
        work.look(id)
        assertTrue("later looks keep to the new days: ${box.asked}", box.asked.isNotEmpty() && box.asked.all { "SINCE" in it.first })
    }

    /** What is kept of the look back is no trip: the page draws one for each folder that has something of a trip. */
    @Test fun aLongMatterIsNoTrip() = runBlocking {
        val new = work.find("Laptop repair", listOf("laptop", "repair"))!!
        assertEquals("", dao.one(new)!!.trip)
        val old = before(); work.look(old)
        assertEquals("", dao.one(old)!!.trip)
    }

    /** The search for all mails of any age is the heavy one. When it fails, the folder still gets its new mails, and the server is not asked at each look. */
    @Test fun newMailsComeAlsoWhenTheOldOnesCannot() = runBlocking {
        val id = before(); box.refusesOld = true
        mails = mails + mail(32, 31, "News about case KL-4471902.")
        assertEquals(emptyList<String>(), work.look(id))
        assertEquals((12L..32).toList(), inside(id)); assertEquals(now, dao.one(id)!!.checkedAt)
        fun olds() = box.asked.count { "SINCE" !in it.first }
        assertEquals(1, olds()); now += FolderWork.LOOK_MS; work.look(id); assertEquals("once a day", 1, olds())
        for (day in 32L..40) { now = at(day); work.look(id) }
        assertEquals("on three days", 3, olds())
    }
    @Test fun theOldMailsComeOnAnotherDay() = runBlocking {
        val id = before(); box.refusesOld = true; work.look(id); box.refusesOld = false
        now = at(32); work.look(id)
        assertEquals((1L..31).filter { it != 3L }, inside(id))
    }

    /** Mails of long ago that come only now are no news: no mark at the folder and no notice. A new one is. */
    @Test fun oldMailsAreNoNews() = runBlocking {
        val id = before(); mails = mails + mail(32, 31, "News about case KL-4471902.")
        work.look(id); now += 1_000
        dao.updateMails(dao.mailsOnce(id).filter { it.place == FolderMail.IN && it.readAt == 0L }.map { it.copy(readAt = now) })
        val l = dao.mailsOnce(id)
        assertEquals(listOf(32L), FolderState.fresh(l, at(30)).map { it.uid })
        assertEquals(listOf(32L), FolderState(l, emptyList(), zone).came(at(30)).values.map { it.uid })
        assertEquals(1, FolderState(l, emptyList(), zone).news(at(30)).mails.size)
        val paper = FolderPapers.of(l.first { it.uid == 1L }, "report.pdf", 0, "gone", now).copy(id = 900)
        val said = FolderEntry(id = 1, folderId = id, kind = "event", words = "The laptop came in", quote = "", sourceId = 900, at = paper.at)
        assertTrue("nor is its paper", FolderState(l + paper, listOf(said), zone).news(at(30)).entries.isEmpty())
    }

    /** A server finds a number also inside a longer one, and a short one stands in nearly every mail of a shop. */
    @Test fun aLongLookTakesOnlyWhatNamesTheMatter() = runBlocking {
        val id = before(); mails = mails + mail(40, 2, "Our offers of the week, item KL-44719025.")
        work.look(id)
        assertTrue(dao.mailsOnce(id).none { it.uid == 40L })
        val short = before("2025"); box.asked.clear(); work.look(short)
        assertTrue("${box.asked}", box.asked.isNotEmpty() && box.asked.all { "SINCE" in it.first })
    }

    /** The bookings of a journey that was over long ago do not make a trip of the folder, which would then close by itself. */
    @Test fun anOldJourneyDoesNotCloseTheFolder() = runBlocking {
        val id = before(); work.look(id)
        fun flight(uid: Long, day: String, from: String, to: String) = FolderEntry(folderId = id, kind = Leg.KIND, words = "$from to $to", value = day, quote = "", sourceId = dao.mails.values.first { it.folderId == id && it.uid == uid }.id, at = at(uid - 1), plan = Leg(Leg.FLIGHT, from = Spot(from), to = Spot(to)).text)
        dao.insertEntries(listOf(flight(1, "2026-11-02T09:00", "Kornmark", "Selvhaven"), flight(2, "2026-11-05T09:00", "Selvhaven", "Kornmark")))
        now = at(60); work.trips(dao.keptOnce())
        assertEquals("", dao.one(id)!!.kind)
        assertEquals(emptyList<Long>(), FolderCare(work).closeAfterTrips(dao.keptOnce())); assertEquals(Folder.KEPT, dao.one(id)!!.state)
    }

    /** Above the bound the newest are in, and the page can say so. */
    @Test fun moreThanTheBoundIsKnown() = runBlocking {
        val few = before(); work.look(few); assertFalse(FolderTold.of(dao.one(few)!!).backMore)
        mails = mails + (100L until 330).map { mail(it, 30, "News about case KL-4471902.") }
        val old = before(); work.look(old); assertTrue(FolderTold.of(dao.one(old)!!).backMore)
        val new = FolderLongMatterTest().let { t -> t.mails = mails; t.dao to t.work.find("Laptop repair", listOf("laptop"))!! }
        assertTrue(FolderTold.of(new.first.one(new.second)!!).backMore)
    }
}
