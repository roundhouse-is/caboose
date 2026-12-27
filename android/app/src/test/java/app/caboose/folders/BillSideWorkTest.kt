package app.caboose.folders

import app.caboose.mail.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** An invoice that the person sent, through the folder: asked about once, kept apart, remembered, and taken back. */
class BillSideWorkTest {
    private val zone = ZoneOffset.UTC; private val now = Instant.parse("2026-12-20T12:00:00Z").toEpochMilli(); private val today = LocalDate.of(2026, 12, 20); private val day = 86_400_000L
    private val own = "lena@harbour.example"; private val dao = FakeFolders(); private val asked = ArrayList<String>()
    /** What the server answers to the question about one paper, by a word that stands in the question. */
    private val answers = LinkedHashMap<String, String>()
    private val mails = ArrayList<Full>()
    /** What the decision model says of the section of a bill. */
    private var sections: Map<String, Double>? = null
    /** What the decision model says of the words that a paper is called paid by. */
    private var proves: (String) -> Boolean = { "charged" in it }

    private inner class Box : MailBackend {
        override val own = this@BillSideWorkTest.own
        override fun list(folder: String, criteria: String, limit: Int): List<Full> = mails.take(limit)
        override fun get(folder: String, uid: Long): Full? = mails.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun mark(): String = ""
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }
    private val work = FolderWork(dao, { listOf(Linked("g1", own, MailStore(MapKv()).also { it.update { p -> p.copy(read = true) } }, null) { Box() }) },
        { FolderModel(100_000) { system, user -> assertEquals(BillSide.READING, system); asked += user; answers.entries.last { it.key in user }.value } }, clock = { now }, zone = zone, section = { sections }, proven = { _, words -> proves(words) })

    /** A mail with one paper whose bill the reading kept. */
    private suspend fun bill(id: Long, n: Int, info: FolderBill.Info, to: String, from: String = "studio@beispiel-studio.example", text: String = "Invoice BS-$n Total 23575.00 EUR", step: FolderEntry.() -> FolderEntry = { this }): Long {
        mails += Full(Header(uid = n.toLong(), from = from, fromName = "Beispiel Studio", subject = "Invoice", dateMs = now - 10 * day + n, messageId = "<m$n@x.example>"), to, Parsed(mapOf("cc" to own), "attached", emptyList(), emptyList()))
        val mail = dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = n.toLong(), messageId = "<m$n@x.example>", sender = from, senderName = "Beispiel Studio", subject = "Invoice", at = now - 10 * day + n, text = "attached", place = FolderMail.IN, readAt = now, foundAt = now - 10 * day))
        val paper = dao.insertMail(FolderMail(folderId = id, account = "", box = FolderPapers.BOX, uid = 9, sender = from, senderName = "Beispiel Studio", subject = "invoice.pdf", at = now - 10 * day + n, text = text, place = FolderMail.IN, readAt = now, paper = FolderMail.ATTACHED, part = mail, filesAt = now))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info), due = info.due, quote = "Total", source = FolderEntry.MAIL, sourceId = paper, at = now - 10 * day + n, plan = FolderBill.write(info)).step()))
        return dao.entriesOnce(id).maxOf { it.id }
    }
    private val info = FolderBill.Info(payee = "Beispiel Studio OU", billedTo = "Muster GmbH", amount = "23575.00", currency = "EUR", due = "2026-12-25", account = "EE382200221020145685", number = "BS-1", paper = BillPaper.PAY, marked = true)
    private fun state(id: Long) = runBlocking { FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone) }
    private fun cases(id: Long) = BillCases.of(state(id), zone, today)
    private fun unsure() = """{"name":"none","owner":"payer","money":"open"}"""

    @Test fun `it is asked about once, and the next one of that company asks nothing`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = unsure()
        val first = bill(id, 1, info, "accounts@muster.example"); work.sideBills(id, emptySet())
        val c = cases(id).single(); assertEquals("Did you send this invoice?", BillsPage.need(c)); assertTrue(BillsPage.ways(c).isEmpty()); assertTrue(BillsPage.next(cases(id)).isEmpty())
        assertTrue(state(id).openSteps.isEmpty()); assertTrue(state(id).askedBills.isEmpty())
        val month = BillTotals.month(cases(id), today); assertTrue(month.due.isEmpty()); assertEquals("1 bill that needs a look is not counted.", BillsPage.notCounted(cases(id)))
        assertTrue("to: accounts@muster.example\ncopy to: $own" in asked.single())

        val old = work.sentBill(id, first, sent = true)
        assertTrue(cases(id).isEmpty()); assertTrue(state(id).stepCards.isEmpty()); assertEquals(listOf("Muster GmbH" to "23,575.00 EUR"), BillsPage.sent(state(id), zone, today).map { it.name to it.amount })
        bill(id, 2, info.copy(number = "BS-2"), "accounts@muster.example"); work.sideBills(id, emptySet()); work.joinBills(id)
        assertTrue(cases(id).isEmpty()); assertEquals(2, BillsPage.sent(state(id), zone, today).size)
        // With another account it may be somebody else.
        bill(id, 3, info.copy(number = "BS-3", account = "DE89370400440532013000"), "accounts@muster.example"); work.sideBills(id, emptySet())
        assertEquals("Did you send this invoice?", BillsPage.need(cases(id).single()))
        work.undo(id, entries = old); assertEquals(2, cases(id).size)
    }

    @Test fun `a no makes it a bill again, answers the others that wait, and is not asked again`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = unsure()
        val first = bill(id, 1, info, "accounts@muster.example"); bill(id, 2, info.copy(number = "BS-2", due = "2027-01-25"), "accounts@muster.example"); work.sideBills(id, emptySet())
        assertEquals(2, BillsPage.needs(cases(id)).size)
        work.sentBill(id, first, sent = false)
        assertEquals(listOf("To pay", "To pay"), cases(id).map { it.state }); assertEquals(2, state(id).openSteps.size)
        bill(id, 3, info.copy(number = "BS-3", account = "DE89370400440532013000", due = "2027-02-25"), "accounts@muster.example"); work.sideBills(id, emptySet())
        assertTrue(BillsPage.needs(cases(id)).isEmpty()); assertEquals(3, cases(id).size)
    }

    @Test fun `the way back from the invoices that the person sent`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val e = bill(id, 1, info, own)
        work.sentBill(id, e, sent = true); val sent = BillsPage.sent(state(id), zone, today).single()
        work.sentBill(id, sent.id, sent = false)
        assertEquals("To pay" to true, cases(id).single().let { it.state to it.open }); assertTrue(BillsPage.sent(state(id), zone, today).isEmpty())
        work.sideBills(id, emptySet()); assertTrue(asked.isEmpty())
    }

    @Test fun `bills of an earlier version are looked at once, a few at a time, and none that the person spoke of`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = """{"name":"billed_to","owner":"payer","money":"open"}"""
        val mine = info.copy(payee = "Stromwerk", billedTo = "Lena Beispiel")
        for (n in 1..7) bill(id, n, mine.copy(number = "BS-$n", due = "2027-0$n-25"), own)
        bill(id, 8, mine.copy(number = "BS-8", due = "2027-08-25", typed = listOf(FolderBill.DAY)), own); bill(id, 9, mine.copy(number = "BS-9", due = "2027-09-25", owed = true), own)
        val before = cases(id).map { it.state to it.amount }
        work.sideBills(id, emptySet()); assertEquals(5, asked.size); work.sideBills(id, emptySet()); assertEquals(7, asked.size); work.sideBills(id, emptySet()); assertEquals(7, asked.size)
        assertEquals(before, cases(id).map { it.state to it.amount }); assertTrue(BillsPage.needs(cases(id)).isEmpty())
    }

    @Test fun `a receipt without its fields is filled, and an invoice that its mail says was charged is paid`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val text = "Lantern Cloud Ltd\nReceipt number 7\n€170.00 paid on December 17, 2026"
        bill(id, 1, FolderBill.Info(paper = BillPaper.RECEIPT), own, text = text); answers["Receipt number 7"] = """{"payee":"Lantern Cloud Ltd","amount":"€170.00","money":"taken","day":"2026-12-17"}"""
        bill(id, 2, info.copy(payee = "Seeblick"), own, text = "Invoice BS-2, charged to your card"); answers["Invoice BS-2"] = """{"name":"billed_to","owner":"payer","money":"taken","says":"charged to your card"}"""
        work.sideBills(id, emptySet())
        assertEquals(setOf(listOf("Lantern Cloud Ltd", "170.00 EUR", "Paid 17 Dec, by mail"), listOf("Seeblick", "23,575.00 EUR", "Paid, by mail")), cases(id).map { listOf(it.name, it.amount, it.state) }.toSet())
        assertTrue(state(id).openSteps.isEmpty())
    }

    private suspend fun unproven(money: String, why: String, says: String, sure: Boolean) {
        val id = work.bills(boxes = setOf("g1")); if (!sure) proves = { false }
        bill(id, 1, info.copy(billedTo = "Lena Beispiel", amount = "1.00"), own, text = "Invoice BS-1, $says"); answers["Invoice BS-1"] = """{"name":"billed_to","owner":"payer","money":"$money","says":"$says"}"""
        work.sideBills(id, emptySet()); val c = cases(id).single()
        assertEquals("$money $says", listOf("There may be nothing to pay", why, true), listOf(BillsPage.need(c), BillsPage.checkWhy(c.info), c.open)); assertTrue(BillsPage.ways(c).isEmpty())
    }
    @Test fun `words that do not say that it was paid close no bill, and neither do those that nobody could judge`() = runBlocking {
        for ((money, why) in listOf("taken" to "This may be paid already.", "will_be_taken" to "This may be taken from your account by itself.")) for ((says, sure) in listOf("Total 1.00 EUR" to true, "charged to your card" to false)) BillSideWorkTest().unproven(money, why, says, sure)
    }

    @Test fun `an old bill in doubt is asked about, and has to be paid once the person says so`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = """{"name":"billed_to","owner":"payer","money":"taken","says":"Total 23575.00 EUR"}"""
        val e = bill(id, 1, info.copy(billedTo = "Lena Beispiel", due = "2026-10-01"), own); work.sideBills(id, emptySet())
        var c = cases(id).single(); assertEquals("There may be nothing to pay", BillsPage.need(c)); assertTrue(BillsPage.ways(c).isEmpty()); assertTrue(BillsPage.old(cases(id)).isEmpty())
        work.fillBill(id, e, owed = true); c = cases(id).single(); assertFalse(c.unknown); assertNull(BillsPage.need(c)); assertTrue(BillsPage.ways(c).isNotEmpty())
    }

    @Test fun `a collector who writes about an invoice of the person is no company of theirs`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = unsure()
        val e = bill(id, 1, info.copy(looked = true), "accounts@muster.example")
        bill(id, 2, info.copy(payee = "Nordwest Inkasso", account = "DE89370400440532013000", kind = BillJoin.COLLECTOR, names = "BS-1", number = "77", join = BillJoin.SAME, into = e, rule = 1, looked = true), own)
        work.sentBill(id, e, sent = true); assertEquals(2, BillsPage.sent(state(id), zone, today).size)
        assertEquals(setOf(BillSections.payeeKey("Beispiel Studio OU")), BillSide.known(dao.entriesOnce(id)).issuers.keys)
        // Taken back, both are bills again.
        work.sentBill(id, e, sent = false); assertTrue(BillsPage.sent(state(id), zone, today).isEmpty())
    }

    @Test fun `without an answer of the server a bill waits as it is`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); bill(id, 1, info, "accounts@muster.example")
        val offline = FolderWork(dao, { emptyList() }, { FolderModel(100_000) { _, _ -> throw java.io.IOException("offline") } }, clock = { now }, zone = zone)
        offline.sideBills(id, emptySet()); assertEquals("To pay", cases(id).single().state); assertFalse(cases(id).single().info.looked)
    }

    @Test fun `a step to pay out of the mail of a sent invoice is no step`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val e = bill(id, 1, info, own); val mail = dao.mailsOnce(id).first { !it.isPaper }
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = "pay", who = "person", words = "Pay the attached invoice", quote = "attached", source = FolderEntry.MAIL, sourceId = mail.id, at = mail.at)))
        assertEquals(2, state(id).openSteps.size); work.sentBill(id, e, sent = true); assertTrue(state(id).openSteps.isEmpty())
    }

    @Test fun `a club that the person pays for bills them, and the bill stays one to pay`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = unsure()
        val shop = bill(id, 1, info.copy(payee = "Bootsladen Nord", billedTo = "Ruderverein Musterstadt"), "kasse@ruderverein.example"); work.sideBills(id, emptySet())
        work.sentBill(id, shop, sent = false)
        for ((n, who) in listOf("Lena Beispiel", "Familie Beispiel").withIndex()) bill(id, n + 2, info.copy(payee = "Ruderverein Musterstadt", billedTo = who, account = "", amount = "120.00", number = "RV-$n", link = "https://ruderverein.example/zahlen"), own, from = "kasse@ruderverein.example")
        work.sideBills(id, emptySet())
        assertTrue(BillsPage.sent(state(id), zone, today).isEmpty()); assertTrue(BillsPage.needs(cases(id)).isEmpty())
        assertEquals(listOf(true, true), cases(id).filter { it.name == "Ruderverein Musterstadt" }.map { it.open && BillsPage.ways(it).first() == BillsPage.Way.PAGE })
    }

    @Test fun `a no takes back what counted as sent by the earlier yes alone`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = unsure()
        val first = bill(id, 1, info, "accounts@muster.example"); work.sideBills(id, emptySet()); work.sentBill(id, first, sent = true)
        bill(id, 2, info.copy(number = "BS-2"), "accounts@muster.example"); bill(id, 3, info.copy(number = "BS-3", billedTo = "Kundin AG"), "post@kundin.example"); work.sideBills(id, emptySet())
        assertEquals(3, BillsPage.sent(state(id), zone, today).size)
        work.sentBill(id, first, sent = false)
        assertTrue(BillsPage.sent(state(id), zone, today).isEmpty()); assertEquals(3, cases(id).count { it.open })
    }

    @Test fun `a credit note that is also asked about keeps its doubt after a no`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = """{"name":"none","owner":"payer","money":"back","says":"Total 23575.00 EUR"}"""
        val e = bill(id, 1, info, "accounts@muster.example"); work.sideBills(id, emptySet()); assertEquals("Did you send this invoice?", BillsPage.need(cases(id).single()))
        work.sentBill(id, e, sent = false)
        val c = cases(id).single(); assertEquals("There may be nothing to pay", BillsPage.need(c)); assertTrue(BillsPage.asks(c)); assertEquals("This may be a credit note.", BillsPage.checkWhy(c.info))
    }

    @Test fun `an invoice read as paid that is open is asked about, and both answers hold`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = """{"name":"billed_to","owner":"payer","money":"open"}"""
        val e = bill(id, 1, info.copy(billedTo = "Lena Beispiel", paper = BillPaper.PAID, account = "", due = ""), own, text = "Invoice BS-1 Total 23575.00 EUR\nIBAN EE38 2200 2210 2014 5685"); work.sideBills(id, emptySet())
        var c = cases(id).single(); assertEquals("There may be nothing to pay", BillsPage.need(c)); assertEquals("This may be paid already.", BillsPage.checkWhy(c.info)); assertEquals("EE382200221020145685", c.info.account)
        val done = work.oldPaid(id, setOf(e)); c = cases(id).single(); assertFalse(c.open); assertNull(BillsPage.need(c))
        work.unpaid(id, c, dao.entriesOnce(id).first { it.id == done.single() }); c = cases(id).single(); assertTrue(c.open); assertFalse(c.info.check)
        work.sideBills(id, emptySet()); assertTrue(cases(id).single().open)
    }

    /** What the person can say of a bill, by its name. [e] is the bill, and [other] a second one that may be the same. */
    private val said: Map<String, suspend (id: Long, e: Long, other: Long) -> Unit> = linkedMapOf(
        "paid" to { id, e, _ -> assertNotNull(FolderCare(work).done(id, e)) },
        "not paid after all" to { id, e, _ -> val d = FolderCare(work).done(id, e)!!; work.unpaid(id, cases(id).first { it.id == e }, dao.entriesOnce(id).first { it.id == d }) },
        "same bill" to { id, _, o -> assertTrue(work.joinBill(id, o, same = true).isNotEmpty()) },
        "other bill" to { id, _, o -> assertTrue(work.joinBill(id, o, same = false).isNotEmpty()) },
        "not a bill" to { id, e, _ -> assertTrue(work.takeOut(id, e).isNotEmpty()) },
        "account" to { id, e, _ -> assertNotNull(work.fillBill(id, e, account = "DE89370400440532013000")) },
        "has to be paid" to { id, e, _ -> assertNotNull(work.fillBill(id, e, owed = true)) },
        "taken by itself" to { id, e, _ -> assertNotNull(work.fillBill(id, e, taken = true)) },
        "sum" to { id, e, _ -> assertNotNull(work.fillBill(id, e, amount = "12.00", currency = "EUR")) },
        "day" to { id, e, _ -> assertNotNull(work.fillBill(id, e, day = LocalDate.of(2027, 1, 3))) },
        "no day" to { id, e, _ -> assertNotNull(work.fillBill(id, e, noDay = true)) },
        "has to pay it" to { id, e, _ -> assertTrue(work.sentBill(id, e, sent = false).isNotEmpty()) },
        "sent it" to { id, e, _ -> assertTrue(work.sentBill(id, e, sent = true).isNotEmpty()) },
    )
    private suspend fun looked(word: String, answer: String, old: Boolean) {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = """{"name":"none","owner":"payer","money":"$answer","says":"Total 23575.00 EUR","payer_account":"${info.account}"}"""
        val credit = word == "has to be paid"; val bill = info.copy(billedTo = "Lena Beispiel", marked = !old)
        val e = bill(id, 1, bill.copy(check = credit, why = if (credit) "credit" else "", noPay = if (credit) "credit" else ""), own, text = "Invoice BS-1\nIBAN ${info.account}\nTotal 23575.00 EUR" + if (credit) "\nCredit note" else "")
        // The answer about the pair is what is tested, so the first of them was looked at.
        val pair = word.endsWith("bill") && word != "not a bill"
        val o = if (pair) bill(id, 2, bill.copy(join = BillJoin.ASK, ask = e, rule = 2, account = "DE89370400440532013000"), own, text = "Invoice BS-1\nTotal 23575.00 EUR") else 0L
        if (pair) dao.updateEntries(dao.entriesOnce(id).filter { it.id == e }.map { it.copy(plan = FolderBill.write(FolderBill.of(it)!!.copy(looked = true))) })
        said.getValue(word)(id, e, o)
        // What 0.19.0 and 0.20.0 kept of it.
        if (old) dao.updateEntries(dao.entriesOnce(id).mapNotNull { x -> FolderBill.of(x)?.let { i -> x.copy(plan = FolderBill.write(i.copy(looked = pair && x.id == e, marked = false, owed = false))) } })
        fun seen() = cases(id).map { c -> listOf(c.id, c.state, c.open, c.info.amount, c.info.due, c.info.account, c.compare?.other, c.papers.map { it.step to it.label }, BillsPage.need(c)) } to BillsPage.sent(state(id), zone, today)
        val before = seen(); work.sideBills(id, emptySet()); val name = "$word, $answer, ${if (old) "old" else "new"}"
        // Nothing was kept of that one: it only may not be called paid.
        if (old && word == "not paid after all") assertTrue(name, cases(id).single().let { it.open && it.paidProof == null }) else assertEquals(name, before, seen())
    }
    @Test fun `no answer of the person is changed by the second look, also on the bills of an earlier version`() = runBlocking {
        for (word in said.keys) for (answer in listOf("taken", "will_be_taken", "back", "open")) for (old in listOf(false, true)) if (!old || word !in setOf("has to pay it", "sent it")) BillSideWorkTest().looked(word, answer, old)
    }

    @Test fun `a word of the person counts for the older papers of the bill too`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = """{"name":"none","owner":"payer","money":"taken","says":"Total 23575.00 EUR"}"""
        val mine = info.copy(billedTo = "Lena Beispiel"); val e = bill(id, 1, mine, own); bill(id, 2, mine.copy(kind = BillJoin.REMINDER, join = BillJoin.SAME, into = e, rule = 1, owed = true, looked = true), own)
        work.sideBills(id, emptySet()); assertTrue(cases(id).single().open)
    }

    @Test fun `a medical paper that the person sent stays under the lock and names nobody`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice BS-"] = unsure(); sections = mapOf("medical" to 0.9)
        val practice = info.copy(payee = "Praxis Beispiel", billedTo = "Ann Muster", section = "medical", how = BillSections.MODEL)
        val first = bill(id, 1, practice, "ann@muster.example"); work.sideBills(id, emptySet())
        fun under() = BillCases.medical(state(id), emptyList(), zone, today)
        val before = under().keys; assertEquals(2, before.size)
        work.sentBill(id, first, sent = true); assertEquals(before, under().keys)
        // The next one counts as sent by itself, before its section is known.
        bill(id, 2, practice.copy(number = "BS-2", section = "", how = ""), "ann@muster.example"); work.sideBills(id, emptySet()); work.sectionBills(id)
        assertTrue(cases(id).isEmpty()); assertEquals(4, under().size)
        val names = listOf("Praxis", "Ann", "Muster"); val sent = BillsPage.sent(state(id), zone, today); assertEquals(2, sent.size)
        assertTrue(under().values.none { v -> names.any { it in v } }); assertTrue(state(id).timeline.filter { BillSide.of(it) != null }.none { e -> names.any { it in e.words } })
        assertTrue(sent.all { it.hidden(under().keys) && names.none { n -> n in it.shut.name + it.shut.line } && !it.hidden(emptySet()) })
        // Taken back, it is a medical bill as before.
        work.sentBill(id, first, sent = false); assertTrue(under().keys.containsAll(before))
    }

    @Test fun `what may be a medical bill stays under the lock once it was sent`() = runBlocking {
        val id = work.bills(boxes = setOf("g1"))
        val a = bill(id, 1, info.copy(section = "medical", how = BillSections.MODEL, looked = true), own); val b = bill(id, 2, info.copy(section = BillSections.ONE_OFF, how = BillSections.MODEL, join = BillJoin.ASK, ask = a, rule = 2, looked = true), own)
        bill(id, 3, info.copy(payee = "Gable Roofing", number = "9", section = BillSections.ONE_OFF, how = BillSections.MODEL, looked = true), own)
        fun under() = BillCases.medical(state(id), emptyList(), zone, today).keys
        val before = under(); assertEquals(4, before.size)
        work.sentBill(id, b, sent = true); assertEquals(before, under())
    }

    // What the person said of one bill of a company counts for its others, see BillVendor. The rules are in bills-vendor.json.

    private val power = FolderBill.Info(payee = "Riverside Energy", amount = "84.00", currency = "EUR", section = "subscriptions", how = "model", paper = BillPaper.PAY, looked = true, marked = true)
    private suspend fun next(id: Long, n: Int, info: FolderBill.Info = power, text: String = "Riverside Energy\nInvoice R-$n\nTotal ${info.amount} EUR") = bill(id, n, info.copy(number = info.number.ifEmpty { "R-$n" }), own, text = text).also { work.joinBills(id) }
    private fun needs(id: Long) = cases(id).associate { it.id to BillsPage.need(it) }
    private suspend fun snapshot(id: Long) = dao.entriesOnce(id).sortedBy { it.id }

    @Test fun `no day to pay by counts for the bills that wait and for new ones, and Undo gives all of them back`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1); val b = next(id, 2); val other = next(id, 3, power.copy(payee = "Quill Books")); val before = snapshot(id)
        val old = work.fillBill(id, a, noDay = true)!!; assertEquals(1, work.others(id, a)?.size)
        val c = next(id, 4); assertEquals(mapOf(a to null, b to null, other to "The day to pay by could not be read", c to null), needs(id)); assertEquals(2, work.others(id, a)?.size)
        // One that names a day keeps it.
        val d = next(id, 5, power.copy(due = "2027-01-15")); assertEquals("2027-01-15" to "", dao.entriesOnce(id).first { it.id == d }.let { it.due to FolderBill.of(it)!!.follows })
        work.undo(id, entries = listOf(old)); assertEquals(before, snapshot(id).filter { it.id in before.map { x -> x.id } }); assertEquals(3, needs(id).count { it.value == "The day to pay by could not be read" } - 1)
    }

    @Test fun `no day to pay by counts for a bill with another account, whose warning stays`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(account = "DE89370400440532013000")); val b = next(id, 2, power.copy(account = "FR1420041010050500013M02606"))
        fun warns() = cases(id).associate { it.id to it.newAccount }
        val before = warns(); work.fillBill(id, a, noDay = true)
        assertEquals(mapOf(a to null, b to null), needs(id)); assertEquals(before, warns()); assertEquals(listOf("84.00 EUR (R-2)"), work.others(id, a))
    }

    @Test fun `an offer of a direct debit is not followed as one that is taken`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); proves = { "will be" in it }; val open = power.copy(due = "2027-01-15", looked = false)
        answers["Invoice R-1"] = """{"name":"billed_to","owner":"payer","money":"will_be_taken","says":"by direct debit"}"""; answers["Invoice R-2"] = """{"name":"billed_to","owner":"payer","money":"will_be_taken","says":"set up a direct debit"}"""
        val a = next(id, 1, open); val b = next(id, 2, open, "Riverside Energy\nInvoice R-2\nTotal 84.00 EUR\nYou can set up a direct debit if you like."); work.sideBills(id, emptySet())
        work.fillBill(id, a, taken = true); assertEquals(listOf(b), cases(id).filter { it.open }.map { it.id })
    }

    @Test fun `an answer is taken back where it was given and on a bill that follows, and that has Undo`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1); val b = next(id, 2); val before = snapshot(id); work.fillBill(id, a, noDay = true); val said = snapshot(id)
        var old = work.takeBack(id, b); assertEquals(mapOf(a to null, b to "The day to pay by could not be read"), needs(id)); assertNull(work.others(id, a)); val c = next(id, 3); assertEquals("The day to pay by could not be read", needs(id)[c])
        work.undo(id, entries = old); assertEquals(said, snapshot(id).filter { it.id != c }); assertNull(needs(id)[c])
        old = work.takeBack(id, a); assertEquals(setOf("The day to pay by could not be read"), needs(id).values.toSet()); assertEquals(before.map { FolderBill.of(it)!!.noDay }, snapshot(id).filter { it.id != c }.map { FolderBill.of(it)!!.noDay })
        work.undo(id, entries = old); assertEquals(said, snapshot(id).filter { it.id != c })
    }

    @Test fun `what is taken by itself counts for the next one when its paper says so too, and never for a new account`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice R-"] = """{"name":"billed_to","owner":"payer","money":"will_be_taken","says":"by direct debit"}"""; proves = { false }
        val open = power.copy(due = "2027-01-15", account = "DE89370400440532013000", looked = false); val a = next(id, 1, open); val b = next(id, 2, open.copy(due = "2027-02-15")); val c = next(id, 3, open.copy(due = "2027-03-15", account = "FR1420041010050500013M02606")); work.sideBills(id, emptySet())
        assertEquals(setOf("There may be nothing to pay"), needs(id).values.toSet())
        work.fillBill(id, a, taken = true)
        assertEquals(setOf(c), cases(id).filter { it.open }.map { it.id }.toSet()); assertEquals(BillPaper.DEBIT, cases(id).first { it.id == b }.info.paper); assertEquals("There may be nothing to pay", needs(id)[c])
        // The look at a bill that follows is not asked for again, and says nothing new.
        val n = asked.size; work.sideBills(id, emptySet()); assertEquals(n, asked.size); assertEquals(BillVendor.TAKEN, FolderBill.of(dao.entriesOnce(id).first { it.id == b })!!.follows)
        // A failed charge or a reminder of it is a paper of its own, and asks.
        val r = next(id, 4, open.copy(number = "R-2", kind = BillJoin.REMINDER, due = "2027-02-28", looked = true)); assertTrue(cases(id).any { it.open && r in it.papers.map { p -> p.step } })
    }

    @Test fun `that one bill is paid closes no other bill of the company, whatever the look said of it`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice R-"] = """{"name":"billed_to","owner":"payer","money":"taken","says":"Total"}"""; proves = { false }
        val open = power.copy(due = "2027-01-15", looked = false); val a = next(id, 1, open); val b = next(id, 2, open.copy(amount = "91.20", due = "2027-02-15")); work.sideBills(id, emptySet()); val before = snapshot(id)
        val done = work.oldPaid(id, setOf(a)); assertNull(work.others(id, a)); assertEquals(listOf(b), cases(id).filter { it.open }.map { it.id }); assertEquals("There may be nothing to pay", needs(id)[b])
        val c = next(id, 3, open.copy(due = "2027-03-15")); work.sideBills(id, emptySet()); assertTrue(cases(id).first { it.id == c }.open)
        work.untell(id, done); assertEquals(before, snapshot(id).filter { it.id != c }); assertEquals(3, needs(id).values.count { it == "There may be nothing to pay" })
    }

    @Test fun `a payment of an if or for an earlier bill, or beside an open balance, closes no bill, also when the decision model believes it`() = runBlocking {
        for ((says, more) in listOf("you have already paid" to "If you have already paid, please ignore this letter.", "last payment was received" to "Your last payment was received.", "Payment received" to "Payment received\nOutstanding balance 84.00 EUR", "Amount paid" to "Amount paid 0.00 EUR"))
            BillSideWorkTest().against(says, more)
    }
    private suspend fun against(says: String, more: String) {
        val id = work.bills(boxes = setOf("g1")); answers["Invoice R-"] = """{"name":"billed_to","owner":"payer","money":"taken","says":"$says"}"""; proves = { true }
        next(id, 1, power.copy(due = "2027-01-15", looked = false), "Riverside Energy\nInvoice R-1\nTotal 84.00 EUR\n$more"); work.sideBills(id, emptySet())
        val c = cases(id).single(); assertTrue(says, c.open); assertEquals(says, "There may be nothing to pay", BillsPage.need(c))
    }

    @Test fun `nothing to pay takes the next one of the same kind out too, never a medical one, and an answer survives a backup`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); answers["R-"] = """{"name":"billed_to","owner":"payer","money":"back","says":"credit"}"""
        val note = power.copy(due = "2027-01-15", paperWord = "Credit note", looked = false); val a = next(id, 1, note); val b = next(id, 2, note); work.sideBills(id, emptySet()); val before = snapshot(id)
        val old = work.fillBill(id, a, nothing = true)!!; assertTrue(cases(id).isEmpty()); assertEquals(1, work.others(id, a)?.size)
        val plans = dao.entriesOnce(id).map { FolderBill.of(it)!! }; assertEquals(plans, plans.map { FolderBill.of(FolderEntry(folderId = 1, kind = "step", label = FolderBill.PAY, words = "", quote = "", source = "", at = 0, plan = FolderBill.write(it))) })
        work.undo(id, entries = listOf(old)); assertEquals(before, snapshot(id)); assertEquals(setOf(a, b), needs(id).keys)
        work.moveBill(id, b, "medical"); work.fillBill(id, a, nothing = true); assertEquals(setOf(b), needs(id).keys)
    }

    @Test fun `a bill that was taken out hides no other bill of that day, and the same one in another mail stays out`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(due = "2027-01-15", number = "RE-20270")); val b = next(id, 2, power.copy(payee = "Quill Books", amount = "12.00", due = "2027-01-15"))
        val c = next(id, 3, power.copy(due = "2027-01-15", number = "RE-20270", join = BillJoin.NEW)); val r = next(id, 4, power.copy(due = "2027-01-15", number = "RE-20270", kind = BillJoin.REMINDER, join = BillJoin.NEW))
        work.takeOut(id, a); assertEquals(setOf(b, r), needs(id).keys); assertEquals(a, dao.entriesOnce(id).first { it.id == c }.replacedBy)
    }

    @Test fun `a bill that an old version called paid stays paid when its currency is typed`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(payee = "", currency = "")); val words = dao.entriesOnce(id).first { it.id == a }.words
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(words), quote = "Done", source = FolderEntry.SAID, sourceId = -9, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = BillMail.writePaid(BillMail.PaidProof(day = "2026-12-11")))))
        assertFalse(cases(id).single().open); val before = snapshot(id); val old = work.fillBill(id, a, currency = "eur")!!
        cases(id).single().let { assertFalse(it.open); assertEquals("84.00 EUR", it.amount) }; work.undo(id, entries = listOf(old)); assertEquals(before, snapshot(id))
    }

    private fun sums(id: Long) = BillTotals.month(cases(id), today).settled.map(BillTotals::text)
    /** What an app that starts again finds: the same steps and mails, read by a folder of its own. */
    private suspend fun again(id: Long) { work.sideBills(id, emptySet()); work.joinBills(id); work.settled(id) }

    @Test fun `not a bill takes a paid bill that names nobody out of the bills and the sums for good, and it can come back`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val big = FolderBill.Info(amount = "48250.00", currency = "EUR", paper = BillPaper.PAID, paid = "2026-12-11", looked = true, marked = true)
        val other = next(id, 1, power.copy(amount = "84.00", paper = BillPaper.PAID, paid = "2026-12-02")); val a = next(id, 2, big.copy(number = "Z-1"))
        assertEquals(listOf("48,334.00 EUR"), sums(id)); val before = snapshot(id)
        val old = work.notBill(id, a); assertEquals(listOf(other), cases(id).map { it.id }); assertEquals(listOf("84.00 EUR"), sums(id)); assertNull(work.others(id, a))
        val row = BillsPage.noBill(state(id)).single(); assertEquals("48,250.00 EUR. Not a bill, as you said.", state(id).nothing[row.id]!!.let { BillVendor.none(FolderBill.of(it)!!) })
        again(id); val twin = next(id, 3, big.copy(number = "Z-1")); again(id)
        assertEquals(listOf(other), cases(id).map { it.id }); assertEquals(listOf("84.00 EUR"), sums(id)); assertEquals(2, BillsPage.noBill(state(id)).size)
        assertEquals("the mails and papers stay", 6, dao.mailsOnce(id).count { it.place == FolderMail.IN })
        work.undo(id, entries = old); assertEquals(before, snapshot(id).filter { it.id != twin }); assertEquals("the two are one bill", listOf("48,334.00 EUR"), sums(id)); assertTrue(a in cases(id).flatMap { c -> c.papers.map { it.step } })
        val c = cases(id).first { c -> c.papers.any { it.step == a } }.id; work.notBill(id, c); assertEquals(listOf(other), cases(id).map { it.id })
        work.takeBack(id, c); assertEquals(listOf("48,334.00 EUR"), sums(id)); assertEquals(0, BillsPage.noBill(state(id)).size)
    }

    @Test fun `an open bill that is none asks for nothing, its reminder asks, and one marked paid keeps the word for the way back`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(due = "2027-01-15", number = "R-1")); FolderCare(work).done(id, a); assertFalse(cases(id).single().open); work.notBill(id, a); assertTrue(cases(id).isEmpty()); assertTrue(state(id).openSteps.isEmpty()); assertEquals(1, BillsPage.noBill(state(id)).size)
        val r = next(id, 2, power.copy(due = "2027-01-15", number = "R-1", kind = BillJoin.REMINDER)); assertEquals(listOf(r), cases(id).filter { it.open }.map { it.id })
        work.takeBack(id, a); assertTrue(cases(id).any { c -> c.papers.any { it.step == a } })
    }

    @Test fun `a typed name stays through the next reading and is taken back with undo or by typing the one of the paper`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(payee = "", due = "2027-01-15", number = "R-1")); assertEquals("A bill", cases(id).single().name); val before = snapshot(id)
        val old = work.nameBill(id, a, " Harbour Print "); assertEquals("Harbour Print", cases(id).single().name); assertEquals("", cases(id).single().info.payee); assertNull(BillsPage.need(cases(id).single()))
        again(id); assertEquals("Harbour Print", cases(id).single().name); work.undo(id, entries = old); assertEquals(before, snapshot(id))
        val b = next(id, 2, power.copy(due = "2027-02-15", number = "R-2")); work.nameBill(id, b, "Power"); assertEquals("Power", cases(id).first { it.id == b }.name); assertEquals("Riverside Energy", cases(id).first { it.id == b }.info.payee)
        work.nameBill(id, b, "Riverside Energy"); assertEquals("", cases(id).first { it.id == b }.info.named)
    }

    @Test fun `one company in two ways of writing and paid on one day is asked about, and either answer ends it`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val print = power.copy(payee = "Harbour Print Ltd.", amount = "96.00")
        val a = next(id, 1, print.copy(paper = BillPaper.PAID, paid = "2026-12-20", number = "")); val b = next(id, 2, print.copy(payee = "Harbour Print Limited", number = "", due = "2026-12-24")); FolderCare(work).done(id, b)
        dao.updateEntries(dao.entriesOnce(id).map { e -> FolderBill.of(e)?.let { e.copy(plan = FolderBill.write(it.copy(number = ""))) } ?: e })
        val c = cases(id).first { it.compare != null }; assertFalse(c.open); assertEquals("May be the same bill as another one", BillsPage.need(c)); assertEquals("it counts once until then", listOf("96.00 EUR"), sums(id)); val before = snapshot(id)
        val old = work.joinBill(id, c.compare!!.step, true, c.compare!!.there.step); assertEquals(1, cases(id).size); assertEquals(listOf("96.00 EUR"), sums(id)); again(id); assertEquals(1, cases(id).size)
        work.undo(id, entries = old); assertEquals(before, snapshot(id)); assertEquals(setOf(a, b), cases(id).map { it.id }.toSet())
        work.joinBill(id, c.compare!!.step, false, c.compare!!.there.step); again(id); assertEquals(2, cases(id).size); assertTrue(cases(id).all { it.compare == null }); assertEquals(listOf("192.00 EUR"), sums(id))
    }

    @Test fun `a paid bill that the person sent themselves goes to the invoices they sent, and comes back paid`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(paper = BillPaper.PAID, paid = "2026-12-02"))
        work.sentBill(id, a, sent = true); assertTrue(cases(id).isEmpty()); assertEquals(1, BillsPage.sent(state(id), zone, today).size)
        work.sentBill(id, a, sent = false); assertFalse(cases(id).single().open); assertNull(BillsPage.need(cases(id).single()))
    }

    /** The word of an old version that the bill of step [a] is paid: it names no step and finds its bill by the words. */
    private suspend fun oldWord(id: Long, a: Long, on: String = "2026-12-11") { val words = dao.entriesOnce(id).first { it.id == a }.words
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(words), quote = "Done", source = FolderEntry.SAID, sourceId = -9, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = BillMail.writePaid(BillMail.PaidProof(day = on))))) }

    @Test fun `a bill that an old version called paid is still paid after a name, not a bill and the way back`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(payee = "", amount = "1199000.00")); oldWord(id, a); assertFalse(cases(id).single().open)
        work.nameBill(id, a, "Harbour Print"); assertFalse("named", cases(id).single().open)
        work.notBill(id, a); assertTrue(cases(id).isEmpty()); work.takeBack(id, a)
        assertFalse("taken back", cases(id).single().open); assertEquals("Harbour Print", cases(id).single().name)
    }

    @Test fun `not a bill leaves the other bill that stood beside it`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(due = "2027-01-15", number = "R-1", join = BillJoin.NEW)); val b = next(id, 2, power.copy(due = "2027-01-15", number = "R-1", join = BillJoin.NEW))
        assertEquals(setOf(a, b), cases(id).map { it.id }.toSet()); val before = snapshot(id); val old = work.notBill(id, b)
        assertEquals(listOf(a), cases(id).map { it.id }); again(id); assertEquals(listOf(a), cases(id).map { it.id }); work.undo(id, entries = old); assertEquals(before, snapshot(id))
    }

    @Test fun `a medical bill that is none stays under the lock`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); val a = next(id, 1, power.copy(payee = "Fennel Dental", section = BillSections.MEDICAL, due = "2027-01-15"))
        val under = BillCases.medical(state(id), emptyList(), zone, today); assertTrue(under.isNotEmpty())
        work.notBill(id, a); assertEquals(under, BillCases.medical(state(id), emptyList(), zone, today))
    }

    private suspend fun receiptAndBill(receiptFirst: Boolean) {
        val id = work.bills(boxes = setOf("g1")); val print = power.copy(payee = "Harbour Print Ltd.", amount = "96.00", join = BillJoin.NEW); val n = if (receiptFirst) 1 else 2
        suspend fun paper() = next(id, n, print.copy(paper = BillPaper.RECEIPT, paid = "2026-12-20"))
        suspend fun asks() = next(id, 3 - n, print.copy(payee = "Harbour Print Limited", due = "2026-12-24"))
        val b = if (receiptFirst) { paper(); asks() } else asks().also { paper() }
        dao.updateEntries(dao.entriesOnce(id).map { e -> FolderBill.of(e)?.let { e.copy(plan = FolderBill.write(it.copy(number = ""))) } ?: e }); FolderCare(work).done(id, b)
        assertEquals(cases(id).map { listOf(it.name, it.open, it.paid, it.settledByPaper, it.info.join) }.toString(), 1, cases(id).count { it.compare != null }); assertEquals(listOf("96.00 EUR"), sums(id))
    }
    @Test fun `a receipt and then a bill that the person called paid are asked about`() = runBlocking { receiptAndBill(true) }
    @Test fun `a bill that the person called paid and then a receipt are asked about`() = runBlocking { receiptAndBill(false) }

    /** The page of an update: everything was read and settled by an older version, and no mail is read anew. */
    @Test fun `a page of an older version names its bills, and not a bill holds through a look, a second mail, a restart and a backup`() = runBlocking {
        val id = work.bills(boxes = setOf("g1")); fun old(who: String, sum: String, number: String) = FolderBill.Info(payee = who, amount = sum, currency = "EUR", number = number, looked = true, marked = true)
        suspend fun put(n: Int, i: FolderBill.Info) = bill(id, n, i, own, text = "Total ${i.amount}")
        val huge = put(1, old("", "1199000.00", "").copy(paper = BillPaper.PAID, paid = "2026-12-11")); val late = put(2, old("Nordlicht Strom", "61.00", "N-1").copy(due = "2026-09-01"))
        val open = put(3, old("Birch Water", "40.00", "W-1").copy(due = "2027-01-10")); val unknown = put(4, old("Birch Water", "40.00", "W-2").copy(due = "2026-08-10")); val hand = put(5, old("Birch Water", "40.00", "W-3").copy(due = "2026-11-10"))
        put(6, old("Harbour Print Ltd.", "96.00", "").copy(paper = BillPaper.PAID, paid = "2026-12-20")); val print = put(7, old("Harbour Print Limited", "96.00", "").copy(due = "2026-12-24")); val coin = put(8, old("Quill Books", "12.00", "Q-1").copy(currency = "", paper = BillPaper.PAID, paid = "2026-12-05"))
        oldWord(id, hand); oldWord(id, print, "2026-12-20"); val l = cases(id).associateBy { it.id }
        assertEquals("A bill", l.getValue(huge).name); assertEquals("Nordlicht Strom", l.getValue(late).name); assertEquals(setOf(late, unknown), l.values.filter { it.unknown }.map { it.id }.toSet())
        assertEquals(listOf(true, true, false), listOf(open, unknown, hand).map { l.getValue(it).open }); assertEquals(1, l.values.count { it.compare?.rule == BillJoin.TWICE })
        assertTrue(sums(id).toString(), "1,199,136.00 EUR" in sums(id)); assertEquals("", l.getValue(coin).info.currency)
        for (b in listOf(huge, unknown)) work.notBill(id, b)
        fun gone(at: String, l: List<BillCase>) { assertEquals(at, emptyList<Long>(), l.map { it.id }.filter { it == huge || it == unknown }); assertTrue(at, l.map { it.id }.containsAll(listOf(open, hand, late, coin)))
            assertTrue(at, BillTotals.month(l, today).settled.map(BillTotals::text).none { "1,199" in it }) }
        gone("at once", cases(id)); again(id); gone("next look", cases(id))
        val copy = put(9, old("", "1199000.00", "").copy(paper = BillPaper.PAID, paid = "2026-12-11")); again(id); gone("second mail", cases(id)); assertTrue(cases(id).none { c -> c.papers.any { it.step == copy } })
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }; val back = json.decodeFromString<FolderCopy>(json.encodeToString(FolderCopy.serializer(), FolderCopy(listOf(dao.one(id)!!), dao.mailsOnce(id), dao.entriesOnce(id))))
        gone("restored", BillCases.of(FolderState(back.mails, back.entries, zone), zone, today))
        work.nameBill(id, open, "Water at home"); again(id); assertEquals("Water at home", cases(id).first { it.id == open }.name); assertEquals("Birch Water", cases(id).first { it.id == hand }.name)
    }
}
