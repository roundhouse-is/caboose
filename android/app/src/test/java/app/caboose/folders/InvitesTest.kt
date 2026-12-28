package app.caboose.folders

import app.caboose.mail.MailData
import app.caboose.mail.Mime
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

/** The day of an event out of its calendar mail, with the cases that both apps share. */
class InvitesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/invites.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private val zone = ZoneId.of(doc.s("zone")); private val sent = OffsetDateTime.parse(doc.s("sent")).toInstant().toEpochMilli()
    private fun mail(id: Long, subject: String, data: String = "", at: Long = sent) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id, sender = "tom@post.example", subject = subject, at = at, text = "You have been invited.", data = data, place = FolderMail.IN, readAt = at)
    /** The mail as it comes, with its calendar file as a part or as an attachment. */
    private fun raw(c: JsonObject): ByteArray = ("Subject: x\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=b\r\n\r\n--b\r\nContent-Type: text/plain\r\n\r\nYou have been invited.\r\n" + c.s("ics").let { ics ->
        if (ics.isEmpty()) "" else if (c.s("part") == "attachment") "--b\r\nContent-Type: application/ics; name=invite.ics\r\nContent-Disposition: attachment; filename=invite.ics\r\n\r\n$ics\r\n" else "--b\r\nContent-Type: text/calendar; charset=UTF-8; method=REQUEST\r\n\r\n$ics\r\n" } + "--b--\r\n").toByteArray()

    @Test fun `the event of a calendar mail`() {
        for (c in doc.getValue("cases").jsonArray.map { it.jsonObject }) {
            val want = c["event"] as? JsonObject; val got = Invites.of(mail(1, c.s("subject"), Mime.parse(raw(c)).data), if ("zone" in c) ZoneId.of(c.s("zone")) else zone)
            assertEquals(c.s("say"), want?.let { listOf(it.s("title"), it.s("start"), it.s("last"), it.s("off").ifEmpty { "false" }) }, got?.let { listOf(it.title, it.start, it.last, "${it.off}") })
        }
    }

    @Test fun `the file is kept beside the bookings and is none itself`() {
        val ics = doc.getValue("cases").jsonArray.map { it.jsonObject }.first { it.s("ics").isNotEmpty() }.s("ics"); val data = MailData.with("[{\"@type\":\"FlightReservation\"}]", ics)
        assertEquals(2, Json.parseToJsonElement(data).jsonArray.size); assertTrue("DTSTART" in MailData.calendar(data)!!); assertFalse("the long words stay out", "board game" in data)
        assertTrue(Bookings.of(MailData.with("", ics), "").isEmpty()); assertNull(MailData.calendar("[]"))
    }

    private fun read(l: JsonArray) = l.map { it.jsonObject }.mapIndexed { i, e -> FolderEntry(id = i + 1L, folderId = 1, kind = e.s("kind"), label = e.s("label"), words = e.s("words"), value = e.s("value"), doubt = e.s("doubt"), quote = e.s("quote").ifEmpty { "x" }, sourceId = 1, at = sent) }
    private fun told(e: FolderEntry) = "${e.words} ${e.value}".trim()
    private fun strings(o: JsonObject, k: String) = o.getValue(k).jsonArray.map { it.jsonPrimitive.content }

    /** Red while one word in common with the title, or a day within the event, was enough to take an entry out. */
    @Test fun `only what says the event once more goes`() {
        for (c in doc.getValue("beside").jsonArray.map { it.jsonObject }) {
            val m = mail(1, c.s("subject")); val old = read(c.getValue("read").jsonArray); val now = strings(c, "now")
            assertEquals(c.s("say"), now, Invites.join(m, old, zone).map(::told))
            val (add, drop) = Invites.late(listOf(m), old, zone)
            assertEquals("${c.s("say")}, stored before", now.sorted(), (add + old.filter { it.id !in drop }).map(::told).sorted())
        }
    }

    /** Red while a mail about one date of a series spoke for all of them. */
    @Test fun `one date of a series speaks for itself`() {
        val s = doc.getValue("series").jsonObject; val a = mail(1, "Invitation: Choir", MailData.with("", s.s("first")))
        for (c in s.getValue("then").jsonArray.map { it.jsonObject }) assertEquals(c.s("say"), strings(c, "now"), settled(a, mail(2, "Choir", MailData.with("", c.s("ics")), at = sent + 1000)).timeline.filter { it.current }.map(::told).sorted())
    }

    /** Red while the day on which any mail came was taken for that of the visit. */
    @Test fun `the day of the mail is none of the visit`() {
        val c = doc.getValue("sentences").jsonObject; val m = mail(1, c.s("subject")); val l = Invites.join(m, read(c.getValue("read").jsonArray), zone).mapIndexed { i, e -> e.copy(id = i + 1L) }
        val s = FolderState(listOf(m), l, zone, java.time.LocalDate.parse("2027-01-13"))
        for (x in strings(c, "wrong")) assertNull(x, s.taken(x)); for (x in strings(c, "right")) assertEquals(x, s.taken(x))
        assertFalse("11 January" in s.facts("Visit of Tom", java.time.LocalDate.parse("2027-01-13")))
    }

    private fun settled(vararg m: FolderMail) = FolderState(m.toList(), FolderState.settle(m.flatMap { Invites.join(it, emptyList(), zone) }.mapIndexed { i, e -> e.copy(id = i + 1L) }, m.toList(), zone), zone, java.time.LocalDate.parse("2027-01-13"))
    private val first = mail(1, "Invitation: Picking up Tom @ Tue 9 Feb 2027 9pm - 10pm (CET)")

    @Test fun `a changed event takes the place of the old one, and a cancelled one leaves none`() {
        val moved = settled(first, mail(2, "Updated invitation: Picking up Tom @ Wed 10 Feb 2027 8pm - 9pm (CET)", at = sent + 1000))
        assertEquals(listOf("2027-02-10T20:00"), moved.timeline.filter { it.current }.map { it.value })
        val off = settled(first, mail(2, "Cancelled event: Picking up Tom @ Tue 9 Feb 2027 9pm - 10pm (CET)", at = sent + 1000))
        assertEquals(listOf("Cancelled: Picking up Tom"), off.timeline.filter { it.current }.map { it.words }); assertFalse(off.own(), "9 February" in off.own())
    }
    @Test fun `another event beside it stays`() {
        val s = settled(first, mail(2, "Invitation: Dinner @ Wed 10 Feb 2027 8pm - 9pm (CET)", at = sent + 1000))
        assertEquals(2, s.timeline.count { it.current })
    }
}
