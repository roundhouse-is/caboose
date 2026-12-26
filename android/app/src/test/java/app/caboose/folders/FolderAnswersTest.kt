package app.caboose.folders

import app.caboose.mail.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** An answer that the person wrote in another mail program, in a folder. The cases of folder-answers.json are read by the iPhone app too. */
class FolderAnswersTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-answers.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private val own = doc.s("own"); private val from = doc.s("from")
    private val offered = Instant.parse(doc.s("offered")); private val answered = Instant.parse(doc.s("answered")); private val now = answered.plusSeconds(86_400)
    private fun entry(c: JsonObject) = buildJsonObject { putJsonArray("entries") { addJsonObject { put("mail", "1"); put("kind", "appointment"); put("words", "Survey of the roof"); put("value", c.s("value")); put("quote", c.s("quote")) } } }.toString()

    @Test fun theOfferSaysWhichDayAnAnswerMeans() {
        val offer = FolderMail(folderId = 1, account = "1", box = "all", uid = 0, subject = "Survey of the roof", text = "", id = 1, messageId = "<o@d.example>", sender = from, at = offered.toEpochMilli(), place = FolderMail.IN)
        val wrong = ArrayList<String>()
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            val a = FolderMail(folderId = 1, account = "1", box = "all", uid = 0, subject = "Survey of the roof", id = 2, messageId = "<a@p.example>", refs = "<o@d.example> <o2@d.example>", sender = own, own = true, at = answered.toEpochMilli(), text = c.s("answer"), place = FolderMail.IN)
            val pieces = FolderRead.batches(listOf(a), 8_000).single(); val more = c["later"]?.let { offer.copy(id = 3, messageId = "<o2@d.example>", at = offered.toEpochMilli() + 3_600_000, text = c.s("later")) }
            val beside = FolderRead.answered(pieces, listOfNotNull(offer.copy(text = c.s("offer")), more, a), 8_000)
            val got = FolderRead.parsed(entry(c), pieces, ZoneOffset.UTC, answered = beside)!!.single()
            if (c["sure"]!!.jsonPrimitive.boolean != got.doubt.isEmpty()) wrong += c.s("about")
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private fun raw(from: String, to: String, id: String, refs: String, at: Instant, text: String) = (listOf("From: $from", "To: $to", "Subject: Survey of the roof", "Date: ${DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.ofInstant(at, ZoneOffset.UTC))}",
        "Message-ID: $id") + (if (refs.isEmpty()) emptyList() else listOf("References: $refs")) + listOf("Content-Type: text/plain; charset=utf-8", "", text)).joinToString("\n").replace("\n", "\r\n")

    /** The mailbox has no folder of all mail, and the answer stands in sent mail alone. */
    @Test fun aFolderGetsTheAnswerAndReadsItWithTheOffer() = runBlocking {
        val c = doc["cases"]!!.jsonArray[0].jsonObject; val dao = FakeFolders(); val asked = ArrayList<String>()
        val imap = StrictImap().apply {
            boxes = mapOf("INBOX" to listOf(raw(from, own, "<o@d.example>", "", offered, c.s("offer"))), "Gesendet" to listOf(raw(own, from, "<x@p.example>", "", answered, "Something else."), raw(own, from, "<a@p.example>", "<o@d.example>", answered, c.s("answer"))))
            folders = listOf("* LIST () \"/\" \"INBOX\"", "* LIST (\\Sent) \"/\" \"Gesendet\"")
        }
        val account = MailAccount(address = own, imapHost = "imap.example", smtpHost = "smtp.example", secret = "pw")
        val box = Linked("1", own, MailStore(MapKv()).also { it.update { p -> p.copy(read = true) } }, null) { ImapBackend(own, { imap.client(account) }) { account } }
        val w = FolderWork(dao, { listOf(box) }, { FolderModel(8_000) { _, user -> asked += user; if ("the 27th suits me" in user) entry(c) else """{"entries":[]}""" } }, clock = { now.toEpochMilli() }, zone = ZoneOffset.UTC)
        val id = dao.insert(Folder(name = "Survey of the roof", state = Folder.KEPT, createdAt = answered.toEpochMilli(), checkedAt = answered.toEpochMilli()))
        w.put(id, "1", imap.client(account).use { it.examine("INBOX"); MailParse.full(it.fetch(listOf(1), "").single()) })
        w.look(id)
        val a = dao.mailsOnce(id).single { it.own }
        assertEquals("<a@p.example>", a.messageId); assertEquals(FolderMail.IN, a.place); assertEquals("a number of the sent folder is none of the inbox", 0L, a.uid)
        w.read(id)
        val e = dao.entriesOnce(id).single { it.kind == "appointment" }
        assertEquals("2026-10-27T10:40", e.value); assertTrue(e.sure); assertEquals(a.id, e.sourceId)
        val one = asked.single { "the 27th suits me" in it }
        assertTrue("the offer is told with the answer", "by=\"person\"" in one && "27 October 2026, 10:40" in one.substringAfter("answers the mails below"))
        // A second look brings nothing twice and does not fetch the answer again.
        imap.said.clear(); w.look(id)
        assertEquals(2, dao.mailsOnce(id).size)
    }
}
