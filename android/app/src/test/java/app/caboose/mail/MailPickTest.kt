package app.caboose.mail

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The rules of the page to pick mails, with the cases that the iPhone reads too. */
class MailPickTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-pick.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.text("zone")); private val now = ms(doc.text("now"))
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.yes(k: String) = this[k]?.jsonPrimitive?.boolean == true
    private fun JsonElement.texts() = jsonArray.map { it.jsonPrimitive.content }
    private fun list(k: String) = doc.getValue(k).jsonArray
    private fun time(span: String, days: List<String>) = PickTime(PickSpan.valueOf(span), days.getOrNull(0)?.let(LocalDate::parse), days.getOrNull(1)?.let(LocalDate::parse))
    private fun JsonObject.time() = time(text("span"), this["days"]?.texts().orEmpty())

    @Test fun `each time reaches from its start to its end`() = list("ranges").map { it.jsonObject }.forEach { c ->
        val r = MailPick.range(c.time(), c["now"]?.let { ms(it.jsonPrimitive.content) } ?: now, zone)
        assertEquals("$c", c["from"]?.let { ms(it.jsonPrimitive.content) }, r?.first)
        if (r != null) assertEquals("$c", c["before"]?.let { ms(it.jsonPrimitive.content) - 1 } ?: Long.MAX_VALUE, r.last)
    }
    @Test fun `a mailbox is asked for what was typed`() = list("criteria").map { it.jsonObject }.forEach { c ->
        assertEquals(c.text("name"), c.text("want"), MailPick.criteria(c.text("typed"), c.text("address"), MailPick.range(c.time(), now, zone), zone, c.yes("inside"), c.yes("plain")))
    }
    @Test fun `each word is in the name, the address or the subject`() = list("fits").map { it.jsonArray }.forEach { c ->
        val (n, a, s) = c[1].texts(); assertEquals("$c", c[2].jsonPrimitive.boolean, MailPick.fits(c[0].jsonPrimitive.content, n, a, s))
    }
    @Test fun `senders come while typing, each once`() {
        val o = doc.getValue("senders").jsonObject; val all = o.getValue("all").jsonArray.map { val (n, a) = it.texts(); MailPick.Sender(n, a) }
        o.getValue("cases").jsonArray.map { it.jsonArray }.forEach { c -> assertEquals("$c", c[1].texts(), MailPick.senders(c[0].jsonPrimitive.content, all).map { it.address }) }
    }
    @Test fun `words of the page`() {
        list("at").forEach { val (t, want) = it.texts(); assertEquals(want, MailPick.at(ms(t), now, zone)) }
        list("lines").map { it.jsonArray }.forEach { c -> assertEquals(c[2].jsonPrimitive.content, MailPick.line(time(c[0].jsonPrimitive.content, c[1].texts()))) }
        val w = doc.getValue("words").jsonObject
        fun each(k: String, f: (Int) -> String) = w.getValue(k).jsonArray.map { it.jsonArray }.forEach { assertEquals(it[1].jsonPrimitive.content, f(it[0].jsonPrimitive.int)) }
        each("button", MailPick::button); each("added", MailPick::added); each("files", MailPick::fileCount); each("show", MailPick::show); each("full", MailPick::full)
        list("reach").map { it.jsonArray }.forEach { c -> assertEquals(c[2].jsonPrimitive.content, MailPick.reach(c[0].texts(), c[1].jsonPrimitive.int)) }
        list("shown").map { it.jsonArray }.forEach { c -> assertEquals(c[1].jsonPrimitive.content, MailPick.from(c[0].texts())) }
    }
    @Test fun `nothing found says what there is instead`() {
        list("none").map { it.jsonObject }.forEach { c ->
            val t = c.time()
            assertEquals("$c", c.text("title"), MailPick.none(t, c.yes("asked")))
            assertEquals("$c", c.text("line"), MailPick.more(t, c["next"]?.let { PickSpan.valueOf(it.jsonPrimitive.content) }, c.getValue("count").jsonPrimitive.int, c.yes("inside"), c.yes("asked")))
        }
        list("wider").map { it.jsonArray }.forEach { c -> assertEquals(c[1].texts(), MailPick.wider(time(c[0].jsonPrimitive.content, emptyList())).map { it.name }) }
    }
    @Test fun `numbers that follow each other go as one`() = list("sets").map { it.jsonArray }.forEach { c -> assertEquals(c[1].jsonPrimitive.content, ImapClient.set(c[0].jsonArray.map { it.jsonPrimitive.long })) }

    /** Its server keeps to the grammar, so a search it cannot read fails here. */
    @Test fun `a server that keeps to the rules understands every word`() {
        for (w in WORDS) {
            val imap = StrictImap(mapOf(1L to "Subject $w here", 2L to "nothing"))
            val c = ImapClient(imap.wire()).also { it.greeting(); it.login("me@example.test", "x") }
            c.examine("INBOX")
            assertEquals(w, listOf(1L), c.search(MailPick.criteria(w, "", MailPick.range(PickTime(), now, zone), zone)))
        }
    }
    @Test fun `heads come with their files and never with the text`() {
        val head = "From: Harbour Ferries <tickets@harbour.example>\r\nSubject: Your crossing\r\n\r\n"
        val w = ScriptedWire("* OK hi\r\n* 1 FETCH (UID 7 FLAGS () INTERNALDATE \"23-Dec-2026 10:00:00 +0000\" BODYSTRUCTURE ((\"TEXT\" \"PLAIN\" NIL NIL NIL \"7BIT\" 5 1)(\"APPLICATION\" \"PDF\" (\"NAME\" {10}\r\nTicket.pdf) NIL NIL \"BASE64\" 4000 NIL (\"ATTACHMENT\" (\"FILENAME\" {10}\r\nTicket.pdf)) NIL) \"MIXED\") BODY[HEADER.FIELDS (FROM)] {${head.length}}\r\n$head)\r\nA1 OK done\r\n")
        val c = ImapClient(w); c.greeting(); val (f, files) = c.heads(listOf(7)).single()
        assertEquals(7L, f.uid); assertEquals(head, String(f.data)); assertEquals(listOf("Ticket.pdf"), files.map { it.name })
        assertFalse(w.text, "BODY.PEEK[]" in w.text)
    }

    @Test fun `the card in Your bills says what came of the mails`() = doc.getValue("added").jsonArray.map { it.jsonArray }.forEach { c -> val n = c[0].jsonArray.map { it.jsonPrimitive.int }
        val none = List(n[2]) { app.caboose.folders.FolderMail(account = "", box = "", uid = 0, sender = "", subject = "", at = 0, text = "") }
        assertEquals(c[1].jsonPrimitive.content, app.caboose.folders.BillsPage.Added(n[0], List(n[1]) { it.toLong() }, none).title) }
}
