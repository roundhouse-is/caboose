package app.caboose.folders

import app.caboose.bills.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A bill to pay is kept with every way there is to pay it, an account or not (bills-ways.json, which both apps are held to), from the mail to its case. */
class BillWaysTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()
    private val data = Json.parseToJsonElement(File("src/test/resources/bills-ways.json").readText()).jsonObject
    private val today = LocalDate.parse(data.s("today"))
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = (this[k] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }

    /** The model's answer for the mail 1, made of what [c] says it said. */
    private fun answer(c: JsonObject) = buildJsonObject { putJsonArray("entries") { c["said"]!!.jsonObject.forEach { (label, v) ->
        addJsonObject { put("mail", "1"); put("kind", "bill"); put("label", label); put("value", v.jsonPrimitive.content); put("quote", c["quotes"]!!.jsonObject.s(label)) }
    } } }.toString()
    private fun work(dao: FakeFolders, answer: () -> String) = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> answer() } }, clock = { now }, zone = zone)
    private fun mail(id: Long, uid: Long, text: String) = FolderMail(folderId = id, account = "g1", box = "all", uid = uid, messageId = "<$uid@tel.example>", sender = data.s("sender"), senderName = "Billing", subject = "December",
        at = now - 86_400_000, foundAt = now, text = text, place = FolderMail.IN)
    private suspend fun cases(dao: FakeFolders, id: Long) = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today)

    @Test fun `each bill is kept with its ways to pay and with what is missing`() = runBlocking {
        for (c in data["cases"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name"); val dao = FakeFolders(); val w = work(dao) { answer(c) }; val id = w.bills()
            dao.insertMail(mail(id, 1, c.s("text")).copy(codes = if ("codes" in c) FolderBill.keepCodes(c.l("codes")) else ""))
            w.read(id)
            val got = cases(dao, id); val want = c["want"] as? JsonObject
            if (want == null) { assertEquals(name, 0, got.size); assertEquals(name, BillMail.NO_BILL, BillMail.mailLine(dao.mailsOnce(id).single(), dao.entriesOnce(id), today, dao.mailsOnce(id))); continue }
            val i = got.single().info
            assertTrue(name, got.single().open)
            assertEquals(name, listOf("payee", "amount", "currency", "due", "account").map { want.s(it) }, listOf(i.payee, i.amount, i.currency, i.due, i.account))
            assertEquals(name, want.l("ways"), i.ways); assertEquals(name, want.l("missing"), i.missing)
            if ("check" in want) assertEquals(name, want.s("check") == "true", i.check)
            assertEquals(name, want.s("line"), got.single().noAccount)
        }
    }

    @Test fun `a paper that is put in after its pay-by day is a late bill, and what is paid or in another folder is not, in whatever order the papers come`() = runBlocking {
        val wrong = ArrayList<String>()
        for (c in data["late"]!!.jsonArray.map { it.jsonObject }) {
            val want = c["want"]!!.jsonObject; val dao = FakeFolders(); var says = ""; var time = now - 60_000
            val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> says } }, clock = { time }, zone = zone)
            val id = if (c.s("other") == "true") dao.insert(Folder(name = "Papers", state = Folder.KEPT, createdAt = now)) else w.bills()
            c["papers"]!!.jsonArray.map { it.jsonObject }.forEachIndexed { n, p ->
                says = answer(p); dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Paper $n", time, p.s("text"))); w.read(id); time += 1_000
                if (p.s("then") == "paid") { assertNotNull(c.s("name"), FolderCare(w).done(id, cases(dao, id).last { it.open }.id)); time += 1_000 }
            }
            val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, today); val l = cases(dao, id)
            val remind = FolderRemind(state, FolderTold(), now, java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone))
            fun line(states: List<String>, lines: List<String>, turn: Int, due: List<Long>, notices: List<String>) = "$states, page $lines, Your turn $turn, the month $due, notices $notices"
            val expected = line(want.l("states"), want.l("lines"), want.s("turn").toInt(), listOfNotNull(BillTotals.cents(want.s("due"))), want.l("notices"))
            val got = line(l.map { it.state }, if ("lines" in want) l.map(BillsPage::line) else emptyList(), state.openSteps.size, BillTotals.month(l, today).due.map { it.cents }, remind.lines(remind.due))
            if (expected != got) wrong += "${c.s("name")}\n  want $expected\n  got  $got"
        }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    @Test fun `a late paper that an earlier version turned away is a bill after it is read again`() = runBlocking {
        val c = data["late"]!!.jsonArray[1].jsonObject["papers"]!!.jsonArray[0].jsonObject; val dao = FakeFolders(); val w = work(dao) { answer(c) }; val id = w.bills()
        // The flag of the one reading after the update is spent, so nothing happens by itself.
        dao.setTold(id, FolderTold.write(FolderTold(billsAgain = true)))
        val m = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Paper", now - 60_000, c.s("text")).copy(readAt = now - 50_000))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", words = "Pay Riverside Energy, 84.00 EUR", quote = "Pay by 17 November 2026", source = FolderEntry.MAIL, sourceId = m, at = now - 60_000)))
        w.read(id); assertEquals(0, cases(dao, id).size)
        assertEquals(BillMail.NO_BILL, BillMail.mailLine(dao.mailsOnce(id).single(), dao.entriesOnce(id), today, dao.mailsOnce(id)))
        w.readAgain(id, m); w.read(id)
        assertEquals("Late, 35 days", cases(dao, id).single().state); assertTrue(dao.entriesOnce(id).none { it.kind == "event" })
    }

    /** Four bills of an earlier version, which has no kind on them, and a gift. */
    private suspend fun old(dao: FakeFolders, id: Long, change: (Int, FolderEntry) -> FolderEntry = { _, e -> e }) = (1..5).forEach { n ->
        val gift = n == 5; val m = dao.insertMail(mail(id, n.toLong(), if (gift) "Blumen Ahorn\nTotal 40.00 EUR" else "Tonwelle GmbH\nTonwelle Premium, 1 Monat\nGesamtbetrag 9,99 EUR, Rechnung $n").copy(readAt = now))
        val i = FolderBill.Info(if (gift) "Blumen Ahorn" else "Tonwelle", "9.99", "EUR", section = if (gift) BillSections.ONE_OFF else BillSections.SUBSCRIPTIONS, how = "model", paper = BillPaper.DEBIT, paid = "2026-0$n-03", join = BillJoin.NEW, sub = BillSubs.Data(what = "songs"))
        dao.insertEntries(listOf(change(n, FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), quote = "x", source = FolderEntry.MAIL, sourceId = m, at = now, plan = FolderBill.write(i)))))
    }
    private suspend fun subs(dao: FakeFolders, id: Long) = dao.entriesOnce(id).mapNotNull(FolderBill::of).map { it.sub }

    @Test fun `the newest two bills of each provider are read again once for what they are for, and quietly`() = runBlocking {
        val dao = FakeFolders(); val asked = ArrayList<String>(); var fails = 0
        val said = """{"entries":[{"mail":"1","kind":"bill","label":"pay","words":"Pay","value":"9,99 EUR","quote":"Tonwelle Premium, 1 Monat","delicate":"no","kind_of":"music"},{"mail":"1","kind":"subscription","value":"Premium","quote":"Tonwelle Premium, 1 Monat","provider":"Tonwelle GmbH","what":"music streaming","billing":"month"}]}"""
        val w = FolderWork(dao, { emptyList() }, { if (fails > 0) { fails--; throw app.caboose.net.RhException("away") }; FolderModel(8_000) { system, q -> if (BillSubs.READING in system) asked += q; said } }, clock = { now }, zone = zone)
        val id = w.bills(); dao.setTold(id, FolderTold.write(FolderTold(billsAgain = true)))
        old(dao, id) { n, e -> if (n == 3) e.copy(fix = FolderEntry.MINE) else e }; val before = dao.entriesOnce(id)
        fails = 1; w.read(id); assertEquals("the server was away, and nothing is said of it", before to 1, dao.entriesOnce(id) to FolderTold.of(dao.one(id)!!).kinds)
        w.read(id); assertEquals(listOf("Rechnung 4", "Rechnung 3").toSet(), asked.map { Regex("Rechnung \\d").find(it)!!.value }.toSet())
        assertEquals(listOf("", "", "music", "music", ""), subs(dao, id).map { it.kind }); assertEquals("what was there stays, and what the person corrected has only the kind", listOf("", "", "", "Tonwelle GmbH", ""), subs(dao, id).map { it.provider })
        assertEquals(List(5) { "songs" }, subs(dao, id).map { it.what }); assertEquals("only the bills changed", before.map { it.copy(plan = "") }, dao.entriesOnce(id).map { it.copy(plan = "") })
        w.read(id); assertEquals("once", 2, asked.size)
    }

    @Test fun `without an answer the bills are asked about three times and then no more`() = runBlocking {
        val dao = FakeFolders(); var tries = 0; val w = FolderWork(dao, { emptyList() }, { tries++; throw app.caboose.net.RhException("away") }, clock = { now }, zone = zone)
        val id = w.bills(); dao.setTold(id, FolderTold.write(FolderTold(billsAgain = true))); old(dao, id); repeat(5) { w.read(id) }; assertEquals(3, tries)
    }

    /** What version 0.18.1 and 0.19.0 kept of the paper [p] that came after its day: the reading as any other folder still keeps it. */
    private suspend fun turnedAway(p: JsonObject): Pair<FolderMail, List<FolderEntry>> {
        val dao = FakeFolders(); val id = dao.insert(Folder(name = "Papers", state = Folder.KEPT, createdAt = now)); dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Paper", now - 60_000, p.s("text")))
        work(dao) { answer(p) }.read(id); return dao.mailsOnce(id).single() to dao.entriesOnce(id)
    }

    @Test fun `a late paper that an earlier version turned away is a bill again, and no paper is sent`() = runBlocking {
        val wrong = ArrayList<String>()
        for (c in data["late"]!!.jsonArray.map { it.jsonObject }.filter { it["papers"]!!.jsonArray.size == 1 && it.s("other") != "true" && "due" in it["papers"]!!.jsonArray.single().jsonObject["said"]!!.jsonObject }) for (mark in listOf(false, true)) for (start in listOf(false, true)) {
            val (paper, kept) = turnedAway(c["papers"]!!.jsonArray.single().jsonObject); assertTrue(c.s("name"), kept.none { it.kind == "step" } && kept.any { it.kind == "event" && it.plan.isNotEmpty() })
            val dao = FakeFolders(); var sent = 0; val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { system, _ -> if (BillPaper.READING in system) sent++; """{"entries":[]}""" } }, clock = { now }, zone = zone); val id = w.bills()
            // 0.19.0 set the mark of its own second reading, 0.18.1 did not know it.
            if (mark) dao.setTold(id, FolderTold.write(FolderTold(billsAgain = true)))
            val m = dao.insertMail(paper.copy(id = 0, folderId = id)); dao.insertEntries(kept.map { it.copy(id = 0, folderId = id, sourceId = m) })
            // Without a mailbox nothing is read when the folder is opened, so the start of the app brings it back.
            if (start) w.recheckBills() else w.read(id)
            val want = c["want"]!!.jsonObject.l("states"); val got = cases(dao, id).map { it.state }
            if (want != got) wrong += "${c.s("name")}, mark $mark, at the start $start: want $want, got $got"
            if (sent != 0 && (mark || want.isNotEmpty())) wrong += "${c.s("name")}, mark $mark, at the start $start: sent $sent times"
            w.read(id); if (cases(dao, id).map { it.state } != want) wrong += "${c.s("name")}: not the same after a reading"
            val once = dao.entriesOnce(id); w.read(id); if (once != dao.entriesOnce(id)) wrong += "${c.s("name")}: changed again"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `a medical bill that comes back at the start of the app has its section, so its paper is under the lock`() = runBlocking {
        val (paper, kept) = turnedAway(data["late"]!!.jsonArray[1].jsonObject["papers"]!!.jsonArray[0].jsonObject); val dao = FakeFolders(); var asked = 0
        val w = FolderWork(dao, { emptyList() }, { error("no paper is sent") }, clock = { now }, zone = zone, section = { asked++; mapOf("medical" to 0.9) }); val id = w.bills()
        val m = dao.insertMail(paper.copy(id = 0, folderId = id)); dao.insertEntries(kept.map { it.copy(id = 0, folderId = id, sourceId = m) })
        w.recheckBills()
        assertEquals(listOf("medical"), cases(dao, id).map { it.section })
        assertEquals(setOf(m), BillCases.medical(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), emptyList(), zone, today).keys)
        w.recheckBills(); assertEquals("asked once", 1, asked)
    }

    @Test fun `what the person touched stays history, and a bill that is listed does not come twice`() = runBlocking {
        val p = data["late"]!!.jsonArray[1].jsonObject["papers"]!!.jsonArray[0].jsonObject; val (paper, kept) = turnedAway(p)
        suspend fun after(change: (FolderEntry) -> FolderEntry = { it }, listed: FolderBill.Info? = null): List<BillCase> {
            val dao = FakeFolders(); val w = work(dao) { """{"entries":[]}""" }; val id = w.bills(); dao.setTold(id, FolderTold.write(FolderTold(billsAgain = true)))
            if (listed != null) { val n = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Again", now - 30_000, "x").copy(readAt = now)); dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(listed), due = listed.due, quote = "x", source = FolderEntry.MAIL, sourceId = n, at = now - 30_000, plan = FolderBill.write(listed)))) }
            val m = dao.insertMail(paper.copy(id = 0, folderId = id)); dao.insertEntries(kept.map { change(it.copy(id = 0, folderId = id, sourceId = m)) }); w.read(id); return cases(dao, id)
        }
        assertEquals(1, after().size)
        assertEquals(0, after({ if (it.kind == "event") it.copy(fix = FolderEntry.GONE, fixedAt = now) else it }).size)
        assertEquals(0, after({ if (it.kind == "event") it.copy(words = "Mine", fix = FolderEntry.MINE, fixedAt = now) else it }).size)
        assertEquals(0, after({ it.copy(confirmed = true) }).size)
        val bill = FolderBill.Info("Riverside Energy", "84.00", "EUR", "2026-11-17", number = "R-1", paper = BillPaper.PAY, join = BillJoin.NEW)
        assertEquals("the same number", 1, after(listed = bill).size)
        assertEquals("the same number on a receipt", listOf(false), after(listed = bill.copy(paper = BillPaper.RECEIPT, due = "", paid = "2026-11-10")).map { it.open })
        assertEquals("the same sum and day", 1, after(listed = bill.copy(number = "")).size)
        assertEquals("the same number, another sum", listOf(null, 1), after(listed = bill.copy(amount = "80.00")).map { it.compare?.rule })
        assertEquals("a receipt without a number", listOf("Paid? Not known" to 7, "Paid 10 Nov, by mail" to null), after(listed = bill.copy(number = "", paper = BillPaper.RECEIPT, kind = BillPaper.RECEIPT, due = "", paid = "2026-11-10")).map { it.state to it.compare?.rule })
        assertEquals("another number", 2, after(listed = bill.copy(number = "R-2")).size)
        assertEquals("another day", 2, after(listed = bill.copy(number = "", due = "2026-10-17")).size)
    }

    @Test fun `what stays history is not looked at again, and a paper that was added twice is one bill at once`() = runBlocking {
        val p = data["late"]!!.jsonArray[1].jsonObject["papers"]!!.jsonArray[0].jsonObject; val (paper, kept) = turnedAway(p)
        suspend fun FakeFolders.put(id: Long, at: Long, change: (FolderEntry) -> FolderEntry = { it }) { val m = insertMail(paper.copy(id = 0, folderId = id, at = at)); insertEntries(kept.map { change(it.copy(id = 0, folderId = id, sourceId = m, at = at)) }) }
        val dao = FakeFolders(); val w = work(dao) { """{"entries":[]}""" }; val id = w.bills()
        dao.put(id, now - 60_000); dao.put(id, now - 50_000); dao.put(id, now - 40_000) { if (it.kind == "number") it.copy(words = "Mine", fix = FolderEntry.MINE) else it }
        assertEquals(listOf(id), dao.turnedAway()); w.recheckBills()
        assertEquals(listOf("Late, 35 days" to 2), cases(dao, id).map { it.state to it.papers.size }); assertEquals(emptyList<Long>(), dao.turnedAway())
        val once = dao.entriesOnce(id); w.recheckBills(); assertEquals(once, dao.entriesOnce(id))
    }

    @Test fun `Not paid after all takes the word off a copy too, and Undo brings both back`() = runBlocking {
        val p = data["late"]!!.jsonArray[1].jsonObject["papers"]!!.jsonArray[0].jsonObject; val dao = FakeFolders(); var time = now - 60_000
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> answer(p) } }, clock = { time }, zone = zone); val id = w.bills()
        repeat(2) { dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Paper $it", time, p.s("text"))); w.read(id); time += 1_000 }
        // An earlier version let the person mark both, the copy too.
        val steps = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, today).bills.map { it.first }; assertEquals(2, steps.size)
        dao.insertEntries(steps.map { FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(it.words), quote = "Done", source = FolderEntry.SAID, sourceId = -time, at = time, fix = FolderEntry.MINE, fixedAt = time, plan = BillMail.writePaid(BillMail.PaidProof(step = it.id))) })
        val c = cases(dao, id).single(); assertFalse(c.open)
        val old = w.unpaid(id, c, FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, today).let { s -> s.paidBy(s.bills.first { it.first.id == c.id }.first)!! })
        assertEquals("Late, 35 days", cases(dao, id).single().state); w.undo(id, entries = old); assertFalse(cases(dao, id).single().open)
    }

    @Test fun `the account that the person took is not asked about again, and the warning is about it`() {
        for (c in data["chosen"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name"); val i = info(c["info"]!!.jsonObject); val want = c["want"]!!.jsonObject
            val seen = c.l("seen").map { BillRow(payee = i.payee, account = it, amount = "", currency = "", reference = "", due = "", paidOn = "", at = 1, chat = "") }
            val read = BillNote(BillRead.read(listOf(c.s("text")), c.l("codes").map { Found(1, it) }, today)).knownFrom(seen); val card = read.with(BillsPage.said(i), seen)
            assertEquals(name, listOf(want.s("account"), want.s("asks"), want.s("before"), want.s("amount")), listOf(card.bill.account.orEmpty(), card.bill.differs.joinToString(",") { it.field }, card.before.orEmpty(), card.bill.amount.orEmpty()))
            assertEquals("$name, nothing is paid by itself", null, card.paidOn)
            c["differs"]?.jsonObject?.let { w -> val d = card.bill.differs.first(); assertEquals(name, listOf(w.s("code"), w.s("print")), listOf(d.code, d.print))
                for ((print, account) in listOf(false to d.code, true to d.print)) card.pick(d, print).let { assertEquals("$name, print $print", listOf(account, "0"), listOf(it.bill.account, "${it.bill.differs.size}")) } }
            for (code in listOfNotNull(PaymentPicture.code(card.bill).takeIf { card.bill.differs.isEmpty() }, card.bill.raw.takeIf { card.bill.differs.isEmpty() })) assertEquals("$name, to the bank app", want.s("account"), BillCode.read(code)!!.account)
        }
    }

    @Test fun `what is copied or shown as a code says what the payment card says of the account`() {
        for (c in data["warns"]!!.jsonArray.map { it.jsonObject }) {
            val i = info(c["info"]!!.jsonObject); val seen = c.l("seen").map { BillRow(payee = i.payee, account = it, amount = "", currency = "", reference = "", due = "", paidOn = "", at = 1, chat = "") }
            val other = c["other"]?.jsonObject?.let { BillJoin.Other(it.s("account"), it.s("first") == "true") }
            assertEquals(c.s("name"), c.s("warn"), BillsPage.warn(BillCases.case(1, i, null, today).copy(otherAccount = other), seen))
        }
    }

    private fun info(o: JsonObject) = Json { ignoreUnknownKeys = true }.decodeFromJsonElement(FolderBill.Info.serializer(), o)

    @Test fun `the sum that the person typed is on the page, on the payment card and in what goes to the bank app`() {
        for (c in data["typed"]!!.jsonArray.map { it.jsonObject }) {
            val name = c.s("name"); val i = info(c["info"]!!.jsonObject); val sum = c.s("sum")
            val page = BillCases.case(1, i, null, today); assertEquals(name, "$sum ${i.currency}", page.amount)
            assertEquals("$name, ways", c.l("ways"), BillsPage.ways(page).map { it.name })
            assertEquals("$name, copy", sum, BillsPage.details(i).amount)
            assertEquals("$name, code", (c["code"] as JsonPrimitive).contentOrNull, BillsPage.code(i)?.let { it.amount.orEmpty() })
            BillsPage.code(i)?.let { b -> assertTrue(name, BillCode.read(PaymentPicture.code(b)!!)!!.amount.let { it == null || it == sum }) }
            val read = BillNote(BillRead.read(listOf(c.s("text")), c.l("codes").map { Found(1, it) }, today)); val own = BillsPage.own(i); val want = (c["card"] as JsonPrimitive).contentOrNull
            if (want == null) { assertNull("$name, the card reads the paper", own); continue }
            val card = read.yours(own!!)
            assertEquals("$name, card", listOf(want, i.currency), listOf(card.bill.amount, card.bill.currency)); assertEquals("$name, card", Bill.PAY, card.bill.kind)
            assertEquals("$name, whose sum", "You typed it", BillSay.mark(card.bill.marks.amount, "amount" in card.typed, card.matched, card.bill.scheme, "amount")); assertTrue(name, card.bill.differs.none { it.field == "amount" })
            for (code in listOfNotNull(PaymentPicture.code(card.bill), card.bill.raw, card.bill.link)) assertTrue("$name, to the bank app", BillCode.read(code)!!.amount.let { it == null || it == sum })
            BankApps.link(card.bill)?.let { assertTrue("$name, link", "amount=${sum.replace(".", "%2C")}&" in it) }
        }
    }

    @Test fun `what the person said of the bill in a mail holds for the bill of its paper`() {
        for (c in data["carried"]!!.jsonArray.map { it.jsonObject }) assertEquals(c.s("name"), info(c["want"]!!.jsonObject), FolderBill.carried(info(c["new"]!!.jsonObject), info(c["old"]!!.jsonObject)))
    }

    @Test fun `a mail that gave no bill before the update is read once more, and what the person took out is not`() = runBlocking {
        val c = data["cases"]!!.jsonArray[1].jsonObject; val dao = FakeFolders(); var asked = 0
        // Only a reading of mails counts, not the sentence on top.
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { system, _ -> if (BillPaper.READING in system) asked++; answer(c) } }, clock = { now }, zone = zone); val id = w.bills()
        val old = dao.insertMail(mail(id, 1, c.s("text")).copy(readAt = now - 1_000))
        val out = dao.insertMail(mail(id, 2, c.s("text")).copy(readAt = now - 1_000))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "money", words = "A sum", quote = "Amount due USD 12.50", source = FolderEntry.MAIL, sourceId = out, at = now, fix = FolderEntry.GONE, fixedAt = now)))
        w.read(id)
        assertEquals(1, asked); assertEquals(old, cases(dao, id).single().papers.single().mail)
        w.read(id); assertEquals("only once", 1, asked)
    }

    @Test fun `without the server the mails wait for their second reading and it is not used up`() = runBlocking {
        val c = data["cases"]!!.jsonArray[1].jsonObject; val dao = FakeFolders(); var away = true
        val w = work(dao) { if (away) error("server down") else answer(c) }; val id = w.bills()
        dao.insertMail(mail(id, 1, c.s("text")).copy(readAt = now - 1_000))
        runCatching { w.read(id) }; assertEquals(0, cases(dao, id).size); away = false
        w.read(id); assertEquals(1, cases(dao, id).size)
    }

    /** Your bills with a bill of March that was found today. */
    private suspend fun one(kind: String, change: (FolderMail) -> FolderMail = { it }): Pair<FakeFolders, Long> {
        val text = "Stromwerk Beispiel\nRechnung Nr. R-1\nRechnungsbetrag 84,00 EUR\nZahlbar bis 10.03.2026\nIBAN: DE89 3704 0044 0532 0130 00"
        val dao = FakeFolders(); val w = work(dao) { """{"entries":[]}""" }; val id = w.bills()
        val m = dao.insertMail(change(mail(id, 1, text).copy(at = Instant.parse("2026-03-01T12:00:00Z").toEpochMilli(), readAt = now)))
        val i = FolderBill.Info(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR", due = "2026-03-10", kind = kind)
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "R-1", source = FolderEntry.MAIL, sourceId = m, at = dao.mailsOnce(id).single().at, plan = FolderBill.write(i))))
        return dao to id
    }

    @Test fun `a bill of which nobody knows whether it is paid is nobody's turn, counts in no sum, and the model and the export are told so`() = runBlocking {
        val (dao, id) = one(""); val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        assertEquals(1, state.stepCards.size); assertEquals(emptyList<FolderEntry>(), state.openSteps); assertNull(state.next)
        assertFalse(state.own(Instant.ofEpochMilli(now)), "Your turn" in state.own(Instant.ofEpochMilli(now)))
        val m = BillTotals.month(cases(dao, id), today)
        assertEquals(emptyList<BillTotals.Money>(), m.due); assertEquals(1, m.unknown.size); assertEquals("December: 1 old bill may be paid already, so it is not in this total.", BillTotals.line(m))
        val page = FolderAsk.page(FolderWhole(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id), zone), 8_000)
        assertFalse(page, "Whose turn" in page); assertTrue(page, "nobody knows whether it is paid" in page)
        val book = FolderBook("Your bills", "", state, setOf(FolderBook.Part.Dates, FolderBook.Part.Timeline), emptySet(), Instant.ofEpochMilli(now), zone).pieces().toString()
        assertFalse(book, "to do" in book || "To do" in book); assertTrue(book, "not known if paid" in book)
        // A reminder says that it is not paid.
        val (dao2, id2) = one(BillJoin.REMINDER); val late = FolderState(dao2.mailsOnce(id2), dao2.entriesOnce(id2), zone)
        assertEquals(1, late.openSteps.size); assertEquals(8_400L, BillTotals.month(cases(dao2, id2), today).due.single().cents)
    }

    @Test fun `an old paper that the person puts in is late and not unknown`() = runBlocking {
        val (dao, id) = one("") { it.copy(paper = FolderMail.CAMERA, byPerson = true) }; val c = cases(dao, id).single()
        assertFalse(c.unknown); assertEquals("Late, 287 days", c.state)
        val (dao2, id2) = one("") { it.copy(paper = FolderMail.ATTACHED, part = 77) }
        dao2.insertMail(mail(id2, 2, "").copy(id = 77)); assertTrue(cases(dao2, id2).single().unknown)
    }

    @Test fun `a bill found long past its day is not called late, gives no notice, and one with a reminder does`() = runBlocking {
        val (dao, id) = one(""); val c = cases(dao, id).single()
        assertEquals("Paid? Not known", c.state); assertTrue(c.unknown); assertTrue(c.open); assertEquals(Lamp.none, c.lamp); assertTrue(BillCases.next(listOf(c), 3).isEmpty())
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        assertTrue(FolderRemind(state, FolderTold(), 0, java.time.ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)).due.isEmpty())
        val (dao2, id2) = one(BillJoin.REMINDER); assertFalse(cases(dao2, id2).single().unknown)
    }

    @Test fun `a bill of which nobody knows whether it is paid can be marked paid, and Undo takes it back`() = runBlocking {
        val (dao, id) = one(""); val w = work(dao) { """{"entries":[]}""" }; val step = cases(dao, id).single().id
        val done = FolderCare(w).done(id, step)
        assertNotNull("nothing was kept", done); assertFalse(cases(dao, id).single().open)
        assertNull("it is paid already", FolderCare(w).done(id, step))
        w.untell(id, listOf(done!!)); assertTrue(cases(dao, id).single().unknown)
    }

    @Test fun `a bill that the person says is not paid yet is open with its day, and Undo takes it back`() = runBlocking {
        val (dao, id) = one(""); val w = work(dao) { """{"entries":[]}""" }; val step = cases(dao, id).single().id
        val old = w.notPaidYet(id, step); assertNotNull("nothing was kept", old)
        val c = cases(dao, id); assertEquals("Late, 287 days", c.single().state); assertFalse(c.single().unknown)
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        assertEquals(listOf(step), state.openSteps.map { it.id }); assertTrue(state.next!!.yours); assertTrue("Your turn" in state.own(Instant.ofEpochMilli(now)))
        val m = BillTotals.month(c, today); assertEquals(8_400L, m.due.single().cents); assertEquals(0, m.unknown.size)
        assertNull("it is open already", w.notPaidYet(id, step))
        w.undo(id, entries = listOf(old!!)); assertTrue(cases(dao, id).single().unknown); assertEquals(emptyList<BillTotals.Money>(), BillTotals.month(cases(dao, id), today).due)
    }
}
