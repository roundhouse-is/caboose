package app.caboose.mail

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** How the page to pick mails asks the mailboxes, with servers that are slow, away or closed. */
class MailPickerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val day = 86_400_000L; private val now = 1_798_273_800_000L
    private val system = Faults.online
    @After fun end() { Faults.online = system; scope.cancel() }

    /** A mailbox that knows days and words as a server does: whole days, and with [wholeWords] no part of a word. */
    private inner class Box(val mails: List<Full>, val inbox: Boolean = false, val wholeWords: Boolean = false) : MailBackend by FakeBackend(mails) {
        val asked = ArrayList<String>(); val read = ArrayList<Long>()
        @Volatile var fault: Fault? = null; @Volatile var hold: CountDownLatch? = null; var closed = 0; var opened = 0
        private fun gate() { hold?.await(20, TimeUnit.SECONDS); fault?.let { throw MailException(it, "no") } }
        override fun found(criteria: String, dates: Boolean): MailsFound {
            gate(); synchronized(asked) { asked += criteria }
            val words = Regex("(?:FROM|SUBJECT|TEXT) \"([^\"]*)\"").findAll(criteria).map { it.groupValues[1] }.toSet()
            return MailsFound(mails.filter { m -> val all = "${m.header.fromName} ${m.header.from} ${m.header.subject}".lowercase()
                words.isEmpty() || words.any { if (wholeWords) it in all.split(' ') else it in all } }.map { it.header.uid to it.header.dateMs }.sortedByDescending { it.first }, inbox)
        }
        override fun heads(uids: List<Long>): List<Full> { gate(); return mails.filter { it.header.uid in uids } }
        override fun get(folder: String, uid: Long): Full? { gate(); read += uid; return mails.firstOrNull { it.header.uid == uid } }
        override fun keepOpen(): MailBackend = also { opened++ }
        override fun close() { closed++ }
    }
    private fun mail(uid: Long, who: String, subject: String, ago: Long) = hdr(Header(uid, "$who@example.test", who, subject, now - ago))
    private fun link(id: String, b: MailBackend, trouble: String? = null) = Linked(id, "$id@example.test", MailStore(MapKv()), trouble) { b }
    private fun picker(vararg l: Linked, purpose: PickFor = PickFor.FOLDER, slow: Long = 60_000) = MailPicker(l.toList(), purpose, ZoneId.of("UTC"), { now }, slow, scope = scope)
    private fun MailPicker.wait(f: (PickState) -> Boolean): PickState = runBlocking { withTimeout(10_000) { state.first(f) } }
    private fun PickState.subjects() = rows.map { it.subject }

    @Test fun `the newest mails of all mailboxes stand in one list and only those of the last days`() {
        val p = picker(link("1", Box(listOf(mail(1, "tejo", "Old", 8 * day), mail(2, "tejo", "Room", 2 * day)))), link("2", Box(listOf(mail(1, "ferry", "Ticket", day), mail(2, "ferry", "Now", 0)))))
        p.look()
        val s = p.wait { !it.open }
        assertEquals(listOf("Now", "Ticket", "Room"), s.subjects()); assertEquals(3, s.total)
    }
    /** The Inbox and the folder of all mail have numbers of their own. [knows] is whether the server finds a mail by its id. */
    @Test fun `a mail that was found opens with its number in all mail`() {
        fun one(uid: Long, subject: String, id: String) = hdr(Header(uid, "ferry@example.test", "ferry", subject, now, messageId = id))
        fun box(knows: Boolean): MailBackend { val all = listOf(one(3, "Other", "<b@x>"), one(9, "Ticket", "<a@x>")); return object : MailBackend by FakeBackend(all) {
            override fun get(folder: String, uid: Long) = if (folder == "all") all.firstOrNull { it.header.uid == uid } else one(1, "Ticket", "<a@x>").takeIf { uid == 1L }
            override fun list(folder: String, criteria: String, limit: Int) = if (knows) all.filter { it.header.messageId in criteria } else all.take(limit)
        } }
        assertEquals(9L to "Ticket", MailFound.open("1-i1", listOf(link("1", box(true))))!!.let { it.header.uid to it.subject })
        assertEquals("another mail never takes its place", "Ticket", MailFound.open("1-i1", listOf(link("1", box(false))))!!.subject)
        assertEquals(9L, MailFound.open("1-a9", listOf(link("1", box(true))))!!.header.uid); assertNull(MailFound.open("1-i2", listOf(link("1", box(true)))))
    }
    @Test fun `a slow mailbox holds up nobody and its mails come later`() {
        val slow = Box(listOf(mail(1, "late", "Late", 1))).also { it.hold = CountDownLatch(1) }
        val p = picker(link("1", slow), link("2", Box(listOf(mail(1, "ferry", "Ticket", day)))), slow = 1)
        p.look()
        val s = p.wait { it.boxes["1"] == PickBox.SLOW && it.boxes["2"] == PickBox.DONE }
        assertEquals(listOf("Ticket"), s.subjects())
        slow.hold!!.countDown()
        assertEquals(listOf("Late", "Ticket"), p.wait { !it.open }.subjects())
    }
    @Test fun `trying again asks only that mailbox, on a new connection, and keeps the choice`() {
        Faults.online = { false }
        val bad = Box(listOf(mail(1, "late", "Late", 1))).also { it.fault = Fault.Offline }; val good = Box(listOf(mail(1, "ferry", "Ticket", day)))
        val p = picker(link("1", bad), link("2", good)); p.look()
        val s = p.wait { !it.open }; assertEquals(PickBox.OFFLINE, s.boxes["1"]); p.tick(s.rows[0])
        bad.fault = null; val before = good.asked.size; p.again("1")
        val t = p.wait { it.boxes["1"] == PickBox.DONE }
        assertEquals(listOf("Late", "Ticket"), t.subjects()); assertEquals(listOf("Ticket"), t.picked.map { it.subject }); assertEquals(before, good.asked.size); assertEquals(2, bad.opened)
    }
    /** Red while a mailbox that did not answer was shown as "No connection" on a phone that has a network. */
    @Test fun `a mailbox that does not answer on a phone with a network did not answer`() {
        Faults.online = { true }
        val silent = Box(emptyList()).also { it.fault = Fault.Offline }; val p = picker(link("1", silent)); p.look()
        assertEquals(PickBox.DOWN, p.wait { !it.open }.boxes["1"])
    }
    @Test fun `a mailbox that needs its sign-in is not asked and says so`() {
        val shut = Box(emptyList()); val p = picker(link("1", shut, MailRoute.NEEDS_SIGN_IN)); p.look()
        assertEquals(PickBox.SIGN_IN, p.wait { !it.open }.boxes["1"]); assertEquals(0, shut.opened)
    }
    @Test fun `nothing found counts the nearest time that has it`() {
        val p = picker(link("1", Box(listOf(mail(1, "ferry", "Harbour", 20 * day), mail(2, "ferry", "Harbour", 300 * day))))); p.find("harbour")
        assertEquals(PickMore(PickSpan.MONTH, 1), p.wait { it.more != null }.more)
        p.find("nobody"); assertEquals(PickMore(null, 0), p.wait { it.typed == "nobody" && it.more != null }.more)
    }
    @Test fun `a mailbox that fails while looking further back is shown and can be asked again`() {
        // The first question finds nothing, and the wider one gets no answer.
        Faults.online = { false }
        val b = Box(listOf(mail(1, "ferry", "Ticket", 20 * day))); var fails = true
        val p = picker(link("1", object : MailBackend by b {
            override fun keepOpen(): MailBackend = this
            override fun found(criteria: String, dates: Boolean): MailsFound { if (fails && b.asked.isNotEmpty()) throw MailException(Fault.Offline, "no"); return b.found(criteria, dates) }
        })); p.look()
        assertEquals(PickBox.OFFLINE, p.wait { it.boxes["1"] == PickBox.OFFLINE }.boxes["1"])
        fails = false; p.again("1"); assertEquals(PickMore(PickSpan.MONTH, 1), p.wait { it.more != null }.more)
    }
    @Test fun `what is ticked stays through a search and a time`() {
        val p = picker(link("1", Box(listOf(mail(1, "ferry", "Ticket", day), mail(2, "tejo", "Room", 2 * day))))); p.look()
        val s = p.wait { !it.open }; p.tick(s.rows[0]); p.find("tejo"); p.wait { it.typed == "tejo" && !it.open }.let { p.tick(it.rows[0]) }; p.time(PickTime(PickSpan.DAY))
        assertEquals(listOf("Ticket", "Room"), p.wait { !it.open }.picked.map { it.subject })
    }
    @Test fun `a mail that is read goes in with those that are ticked`() {
        val p = picker(link("1", Box((1L..12L).map { mail(it, "a", "M$it", it) })), purpose = PickFor.CHAT); p.look(); val l = p.wait { !it.open }.rows
        assertFalse(p.others(l[0])); p.tick(l[0]); assertFalse("it alone goes in at once", p.others(l[0]))
        p.tick(l[1]); assertTrue(p.others(l[0]) && p.others(l[2])); assertTrue(p.hold(l[1]) && p.hold(l[2])); assertEquals(l.take(3).map { it.key }, p.state.value.picked.map { it.key })
        l.subList(3, 10).forEach { p.tick(it) }; assertFalse(p.hold(l[11])); assertTrue(p.hold(l[0])); assertEquals(10, p.state.value.picked.size)
    }
    @Test fun `the same mail of two mailboxes is one`() {
        val a = PickRow("1", hdr(Header(4, "a@x.test", "a", "Same", now, messageId = "<s@x>"))); val b = PickRow("2", hdr(Header(9, "a@x.test", "a", "Same", now, messageId = "<s@x>"))); val c = PickRow("2", mail(4, "a", "No id", 0))
        assertEquals(listOf(a, c), MailPick.once(listOf(a to 1, b to 1, c to 1)).map { it.first })
    }
    @Test fun `no more go at once than fit`() {
        val p = picker(link("1", Box((1L..12L).map { mail(it, "a", "M$it", it) })), purpose = PickFor.CHAT); p.look()
        val s = p.wait { !it.open }
        assertEquals(List(10) { true } + List(2) { false }, s.rows.map { p.tick(it) }); assertTrue(p.tick(s.rows[0])); assertTrue(p.tick(s.rows[11]))
    }
    @Test fun `a part of a word finds what is on the phone though the server knows whole words only`() {
        val p = picker(link("1", Box(listOf(mail(1, "ferry", "Harbour crossing", day)), wholeWords = true))); p.look(); p.wait { !it.open }
        p.find("harb"); assertEquals(listOf("Harbour crossing"), p.wait { it.typed == "harb" && !it.open }.subjects())
    }
    @Test fun `the list goes on without a mail twice`() {
        val p = picker(link("1", Box((1L..60L).map { mail(it, "a", "M$it", (60 - it) * 1000) }))); p.look()
        assertEquals(25, p.wait { !it.open }.rows.size); p.next(); assertEquals(50, p.wait { it.rows.size > 25 && !it.loadingMore }.rows.size)
        p.next(); val s = p.wait { it.rows.size > 50 && !it.loadingMore }; assertEquals((60 downTo 1).map { "M$it" }, s.subjects()); assertEquals(60, s.total)
    }
    @Test fun `a mail that cannot be fetched keeps the choice and the others are not fetched again`() {
        val b = Box(listOf(mail(1, "a", "One", 2), mail(2, "a", "Two", 1))); val p = picker(link("1", b)); p.look(); val s = p.wait { !it.open }; s.rows.forEach { p.tick(it) }
        runBlocking { p.read(s.rows[0]) }; b.fault = Fault.Offline
        assertThrows(MailException::class.java) { runBlocking { p.readPicked() } }
        assertEquals(2, p.state.value.picked.size); b.fault = null
        assertEquals(listOf("Two", "One"), runBlocking { p.readPicked() }.map { it.second.header.subject }); assertEquals(listOf(2L, 1L), b.read)
    }
}
