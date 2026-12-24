package app.caboose.folders

import app.caboose.mail.Full
import app.caboose.mail.Header
import app.caboose.mail.Linked
import app.caboose.mail.MailBackend
import app.caboose.mail.MailFile
import app.caboose.mail.MailStore
import app.caboose.mail.MapKv
import app.caboose.mail.Parsed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Integration tests for Your bills mail reading and shared bank statements using FakeFolders and fake mail/model backends.
 * No real mailbox, network, or fixed wait is used.
 */
class BillMailWorkTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()
    private val today = LocalDate.of(2026, 12, 22)
    private val owner = "lena@mail.example"

    private class FakeBackend(override val own: String, private val mails: List<Full>) : MailBackend {
        override fun list(folder: String, criteria: String, limit: Int): List<Full> = mails.take(limit)
        override fun get(folder: String, uid: Long): Full? = mails.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun mark(): String = ""
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    private fun fakeMail(uid: Long, msgId: String, from: String, fromName: String, subject: String, atMs: Long, text: String, auth: String = ""): Full {
        val h = Header(uid = uid, from = from, fromName = fromName, subject = subject, dateMs = atMs, messageId = msgId)
        val headers = if (auth.isNotEmpty()) mapOf("authentication-results" to auth) else emptyMap()
        return Full(h, owner, Parsed(headers, text, emptyList(), emptyList()))
    }

    private fun linked(id: String, address: String, mails: List<Full>, provider: String = "Gmail"): Linked {
        val s = MailStore(MapKv()).also { it.update { p -> p.copy(read = true) } }
        return Linked(id, address, s, null) { FakeBackend(address, mails) }.also { it.provider = provider }
    }

    @Test fun `lookBills does nothing when no mailbox is turned on`() = runBlocking {
        val dao = FakeFolders()
        val m = fakeMail(1, "<m1@s.example>", "billing@s.example", "Stromwerk Beispiel", "Invoice", now, "84.00 EUR")
        var asked = 0
        val w = FolderWork(dao, { listOf(linked("g1", owner, listOf(m))) }, { error("no model") }, clock = { now }, zone = zone, billMail = { asked++; mapOf("bill" to 0.9) })
        val id = w.bills()
        assertEquals(emptyList<String>(), w.look(id))
        assertEquals(0, asked)
        assertTrue(dao.mailsOnce(id).isEmpty())
    }

    @Test fun `lookBills keeps bill and paid mails and leaves other bare`() = runBlocking {
        val dao = FakeFolders()
        val inv = fakeMail(1, "<inv@stromwerk.example>", "billing@stromwerk.example", "Stromwerk Beispiel", "Invoice R-100", now - 86_400_000, "Amount 84.00 EUR")
        val rcpt = fakeMail(2, "<rcpt@stromwerk.example>", "billing@stromwerk.example", "Stromwerk Beispiel", "Payment received", now, "Received 84.00 EUR")
        val news = fakeMail(3, "<news@shop.example>", "news@shop.example", "Example News", "Weekly tips", now, "Hello")
        val w = FolderWork(
            dao,
            { listOf(linked("g1", owner, listOf(inv, rcpt, news))) },
            { error("no model") },
            clock = { now },
            zone = zone,
            billMail = { f ->
                when (f.subject) {
                    "Invoice R-100" -> mapOf("bill" to 0.9, "paid" to 0.05, "other" to 0.05)
                    "Payment received" -> mapOf("bill" to 0.05, "paid" to 0.9, "other" to 0.05)
                    else -> mapOf("bill" to 0.05, "paid" to 0.05, "other" to 0.9)
                }
            },
        )
        val id = w.bills(boxes = setOf("g1"), since = "2025-12-22")
        assertEquals(emptyList<String>(), w.look(id))
        val all = dao.mailsOnce(id)
        assertEquals(2, all.count { it.place == FolderMail.IN })
        val out = all.single { it.place == FolderMail.OUT }
        assertEquals("", out.subject)
        assertEquals("", out.text)
    }

    @Test fun `read marks bill paid from creditor mail without exposing email`() = runBlocking {
        val dao = FakeFolders()
        val invAt = now - 5 * 86_400_000L
        val rcptAt = now - 86_400_000L
        val invText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        val rcptText = "Thank you for your payment of 84.00 EUR received on 21 Dec 2026 for invoice R-100."
        val w = FolderWork(
            dao,
            { emptyList() },
            {
                FolderModel(4_000) { _, user ->
                    val hasInv = "R-100" in user && "Rechnungsbetrag" in user
                    val hasRcpt = "received on 21 Dec 2026" in user
                    val parts = ArrayList<String>()
                    if (hasInv) parts += """{"mail":"1","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"Rechnung Nr. R-100"}"""
                    if (hasRcpt) {
                        val mId = if (hasInv) "2" else "1"
                        parts += """{"mail":"$mId","kind":"bill","label":"paid","words":"Paid","value":"84.00 EUR","quote":"payment of 84.00 EUR received on 21 Dec 2026"}"""
                        parts += """{"mail":"$mId","kind":"bill","label":"paid_day","words":"Paid day","value":"2026-12-21","quote":"received on 21 Dec 2026"}"""
                        parts += """{"mail":"$mId","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"for invoice R-100."}"""
                    }
                    """{"entries":[${parts.joinToString(",")}]}"""
                }
            },
            clock = { now },
            zone = zone,
        )
        val id = w.bills(boxes = setOf("g1"))
        dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, messageId = "<inv@s.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Invoice R-100", at = invAt, text = invText, place = FolderMail.IN))
        dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 2, messageId = "<rcpt@s.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Payment received", at = rcptAt, text = rcptText, place = FolderMail.IN))
        w.read(id)
        val cases = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today)
        assertEquals(1, cases.size)
        assertFalse(cases[0].open)
        assertEquals("Paid 21 Dec, by mail", cases[0].state)
        assertFalse('@' in cases[0].state)
    }

    @Test fun `a receipt that is its own case does not also settle another case`() = runBlocking {
        val dao = FakeFolders()
        val invAt = now - 5 * 86_400_000L
        val rcptAt = now - 86_400_000L
        val invText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        val rcptText = "Stromwerk Beispiel\nThank you for your payment of 84.00 EUR received on 21 Dec 2026 for invoice Q-7."
        val w = FolderWork(
            dao,
            { emptyList() },
            {
                FolderModel(4_000) { _, user ->
                    val hasInv = "R-100" in user && "Rechnungsbetrag" in user
                    val hasRcpt = "received on 21 Dec 2026" in user
                    val parts = ArrayList<String>()
                    if (hasInv) {
                        parts += """{"mail":"1","kind":"bill","label":"invoice","value":"Rechnung","quote":"Rechnung Nr. R-100"}"""
                        parts += """{"mail":"1","kind":"bill","label":"payee","value":"Stromwerk Beispiel","quote":"Stromwerk Beispiel"}"""
                        parts += """{"mail":"1","kind":"bill","label":"amount","value":"84.00 EUR","quote":"Rechnungsbetrag 84,00 EUR"}"""
                        parts += """{"mail":"1","kind":"bill","label":"due","value":"2026-12-30","quote":"Zahlbar bis 30.12.2026"}"""
                        parts += """{"mail":"1","kind":"bill","label":"account","value":"DE89 3704 0044 0532 0130 00","quote":"IBAN: DE89 3704 0044 0532 0130 00"}"""
                        parts += """{"mail":"1","kind":"bill","label":"number","value":"R-100","quote":"Rechnung Nr. R-100"}"""
                    }
                    if (hasRcpt) {
                        val mId = if (hasInv) "2" else "1"
                        parts += """{"mail":"$mId","kind":"bill","label":"receipt","value":"payment","quote":"Thank you for your payment of 84.00 EUR received on 21 Dec 2026 for invoice Q-7."}"""
                        parts += """{"mail":"$mId","kind":"bill","label":"payee","value":"Stromwerk Beispiel","quote":"Stromwerk Beispiel"}"""
                        parts += """{"mail":"$mId","kind":"bill","label":"amount","value":"84.00 EUR","quote":"payment of 84.00 EUR received on 21 Dec 2026"}"""
                        parts += """{"mail":"$mId","kind":"bill","label":"paid","value":"84.00 EUR","quote":"payment of 84.00 EUR received on 21 Dec 2026"}"""
                        parts += """{"mail":"$mId","kind":"bill","label":"paid_day","value":"2026-12-21","quote":"received on 21 Dec 2026"}"""
                        parts += """{"mail":"$mId","kind":"bill","label":"number","value":"Q-7","quote":"for invoice Q-7."}"""
                    }
                    """{"entries":[${parts.joinToString(",")}]}"""
                }
            },
            clock = { now },
            zone = zone,
        )
        val id = w.bills(boxes = setOf("g1"))
        dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, messageId = "<inv@s.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Invoice R-100", at = invAt, text = invText, place = FolderMail.IN))
        dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 2, messageId = "<rcpt@s.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Payment received", at = rcptAt, text = rcptText, place = FolderMail.IN))
        w.read(id)
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        val cases = BillCases.of(state, zone, today)
        assertEquals(2, cases.size)
        val invoice = cases.first { it.info.number == "R-100" }
        val receipt = cases.first { it.info.paper == BillPaper.RECEIPT }
        assertTrue(invoice.open)
        assertFalse(receipt.open)
        assertEquals("Paid 21 Dec, by mail", receipt.state)
        val month = BillTotals.month(cases, today)
        val line = BillTotals.line(month).orEmpty()
        assertTrue(line, line.contains("84.00 EUR paid"))
        assertFalse(line, line.contains("168.00"))
    }

    @Test fun `reading a mail again beside its attached PDF bill makes no second bill`() = runBlocking {
        val dao = FakeFolders()
        val mailText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        val w = FolderWork(
            dao,
            { emptyList() },
            { FolderModel(4_000) { _, _ -> """{"entries":[{"mail":"1","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"Rechnung Nr. R-100"}]}""" } },
            clock = { now },
            zone = zone,
        )
        val id = w.bills(boxes = setOf("g1"))
        val mailId = dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, messageId = "<inv@s.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Invoice R-100", at = now - 2_000, text = mailText, place = FolderMail.IN))
        w.read(id)
        val pdfPaper = FolderMail(folderId = id, account = "", box = FolderPapers.BOX, uid = 0, sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "invoice-R-100.pdf", at = now - 1_000, text = mailText, place = FolderMail.IN, paper = FolderMail.ATTACHED, part = mailId, file = 1, filesAt = now - 1_000)
        dao.insertMail(pdfPaper)
        w.read(id)
        assertEquals(1, dao.entriesOnce(id).count { FolderBill.of(it) != null && !it.gone })
        w.readAgain(id, mailId)
        w.read(id)
        assertEquals(1, dao.entriesOnce(id).count { FolderBill.of(it) != null && !it.gone })
        assertEquals(1, BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today).size)
    }

    @Test fun `attached PDF bill replaces preliminary mail bill step`() = runBlocking {
        val dao = FakeFolders()
        val mailText = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        val w = FolderWork(
            dao,
            { emptyList() },
            { FolderModel(4_000) { _, _ -> """{"entries":[{"mail":"1","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"Rechnung Nr. R-100"}]}""" } },
            clock = { now },
            zone = zone,
        )
        val id = w.bills(boxes = setOf("g1"))
        val mailId = dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, messageId = "<inv@s.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Invoice R-100", at = now - 2_000, text = mailText, place = FolderMail.IN))
        w.read(id)
        val pdfPaper = FolderMail(folderId = id, account = "", box = FolderPapers.BOX, uid = 0, sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "invoice-R-100.pdf", at = now - 1_000, text = mailText, place = FolderMail.IN, paper = FolderMail.ATTACHED, part = mailId, file = 1, filesAt = now - 1_000)
        val paperId = dao.insertMail(pdfPaper)
        w.read(id)
        val cases = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today)
        assertEquals(1, cases.size)
        assertEquals(paperId, cases[0].papers.single().mail)
    }

    @Test fun `what the person said of the bill in a mail stays when its PDF is read after that`() = runBlocking {
        val dao = FakeFolders(); val text = "Stromwerk Beispiel\nRechnung Nr. R-100\nRechnungsbetrag 84,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        val w = FolderWork(dao, { emptyList() }, { FolderModel(4_000) { _, _ -> """{"entries":[{"mail":"1","kind":"bill","label":"number","words":"Invoice number","value":"R-100","quote":"Rechnung Nr. R-100"}]}""" } }, clock = { now }, zone = zone)
        val id = w.bills(boxes = setOf("g1"))
        val mail = dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, messageId = "<inv@s.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Invoice R-100", at = now - 2_000, text = text, place = FolderMail.IN))
        w.read(id); val step = dao.entriesOnce(id).single { FolderBill.of(it) != null }.id
        w.fillBill(id, step, amount = "86.50", currency = "EUR"); val done = FolderCare(w).done(id, step)!!
        val paper = dao.insertMail(FolderMail(folderId = id, account = "", box = FolderPapers.BOX, uid = 0, sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "invoice-R-100.pdf", at = now - 1_000, text = text, place = FolderMail.IN, paper = FolderMail.ATTACHED, part = mail, file = 1, filesAt = now - 1_000))
        w.read(id)
        val c = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today).single()
        assertEquals(paper, c.papers.single().mail); assertEquals("86.50 EUR", c.amount); assertEquals(listOf(FolderBill.AMOUNT), c.info.typed); assertFalse(c.info.check)
        assertFalse("it stays paid", c.open); w.untell(id, listOf(done))
        assertTrue("and Undo opens it", BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today).single().open)
    }

    @Test fun `checkStatement matches open bill and never stores statement`() = runBlocking {
        val dao = FakeFolders()
        val stmt = "Account statement December 2026\n21.12.2026 SEPA Stromwerk Beispiel Ref KD 40021-7 -84,00 EUR"
        val w = FolderWork(
            dao,
            { emptyList() },
            { FolderModel(4_000) { _, _ -> """{"payments":[{"day":"2026-12-21","amount":"84.00 EUR","payee":"Stromwerk Beispiel","reference":"KD 40021-7","quote":"21.12.2026 SEPA Stromwerk Beispiel Ref KD 40021-7 -84,00 EUR"}]}""" } },
            clock = { now },
            zone = zone,
        )
        val id = w.bills()
        val info = FolderBill.Info(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR", due = "2026-12-30", reference = "KD 40021-7")
        val paperId = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", now - 86_400_000, "Bill").copy(readAt = now - 86_400_000))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info), due = info.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = paperId, at = now - 86_400_000, plan = FolderBill.write(info))))

        val otherInfo = FolderBill.Info(payee = "Kraftraum Studio", amount = "29.00", currency = "EUR", due = "2026-12-31", reference = "M-2211")
        val otherPaper = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan 2", now - 2 * 86_400_000, "Other bill").copy(readAt = now - 2 * 86_400_000))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(otherInfo), due = otherInfo.due, quote = "Other bill", source = FolderEntry.MAIL, sourceId = otherPaper, at = now - 2 * 86_400_000, plan = FolderBill.write(otherInfo))))

        val res = w.checkStatement(id, stmt)
        assertFalse(res.serverError)
        assertEquals(1, res.matches.size)
        assertEquals(2, dao.mailsOnce(id).size)
        assertTrue(dao.allFiles().isEmpty())

        val ids = w.applyStatementMatches(id, res.matches)
        assertEquals(1, ids.size)
        val cases = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today).associateBy { it.name }
        assertFalse(cases.getValue("Stromwerk Beispiel").open)
        assertEquals("Paid 21 Dec, in your statement", cases.getValue("Stromwerk Beispiel").state)
        assertTrue(cases.getValue("Kraftraum Studio").open)
    }

    @Test fun `later unrelated mail after due date does not close bill and failed bill mail is excluded`() = runBlocking {
        val dao = FakeFolders()
        val id = w(dao).bills(boxes = setOf("g1"))
        val invText = "Stromwerk Beispiel\nRechnung Nr. R-200\nRechnungsbetrag 84,00 EUR\nZahlbar bis 10.12.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        val forgedText = "Forged Beispiel\nRechnung Nr. R-999\nRechnungsbetrag 999,00 EUR\nZahlbar bis 30.12.2026\nIBAN: DE71 1102 2033 0123 4567 89"
        dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, messageId = "<inv2@s.example>", sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Invoice R-200", at = now - 20 * 86_400_000L, text = invText, place = FolderMail.IN))
        dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 2, messageId = "<news2@s.example>", sender = "news@other.example", senderName = "Other Example", subject = "Update", at = now - 86_400_000L, text = "Hello there", place = FolderMail.IN))
        dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 3, messageId = "<bad@s.example>", sender = "bad@forged.example", senderName = "Forged Beispiel", subject = "Invoice R-999", at = now - 2 * 86_400_000L, text = forgedText, place = FolderMail.IN, failed = true))
        w(dao).read(id)
        val cases = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today)
        assertEquals(1, cases.size)
        assertTrue(cases[0].open)
        assertEquals("Late, 12 days", cases[0].state)
    }

    private fun w(dao: FakeFolders) = FolderWork(dao, { emptyList() }, { FolderModel(4_000) { _, _ -> """{"entries":[]}""" } }, clock = { now }, zone = zone)

    @Test fun `reading a mail again drops its entries and asks for it once more, but not one still being read`() = runBlocking {
        val dao = FakeFolders()
        val w = w(dao)
        val id = w.bills()
        val done = dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, sender = "billing@stromwerk.example", subject = "Statement",
            at = now - 86_400_000, text = "Your statement", place = FolderMail.IN, readAt = now - 86_400_000))
        val reading = dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 2, sender = "billing@stromwerk.example", subject = "Invoice",
            at = now - 2 * 86_400_000, text = "Invoice", place = FolderMail.IN, readAt = 0, why = FolderMail.READING))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", words = "Something of the statement", quote = "Your statement", source = FolderEntry.MAIL, sourceId = done, at = now - 86_400_000)))

        w.readAgain(id, done)
        assertEquals(0L, dao.mailsOnce(id).first { it.id == done }.readAt)
        assertTrue(dao.entriesOnce(id).none { it.sourceId == done })

        w.readAgain(id, reading)
        assertEquals(FolderMail.READING, dao.mailsOnce(id).first { it.id == reading }.why)
    }

    @Test fun `checkStatement reports serverError without fallback`() = runBlocking {
        val dao = FakeFolders()
        val w = FolderWork(dao, { emptyList() }, { error("server down") }, clock = { now }, zone = zone)
        val id = w.bills()
        val res = w.checkStatement(id, "21.12.2026 SEPA Stromwerk Beispiel Ref KD 40021-7 -84,00 EUR")
        assertTrue(res.serverError)
        assertTrue(res.matches.isEmpty())
    }
}
