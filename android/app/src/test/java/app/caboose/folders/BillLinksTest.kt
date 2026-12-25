package app.caboose.folders

import app.caboose.bills.BillRead
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the person said of the bill of a mail with several papers, and the links between bills in a backup and when two folders become one (bills-ways.json, which both apps are held to). */
class BillLinksTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()
    private val today = LocalDate.of(2026, 12, 22)
    private val json = Json { ignoreUnknownKeys = true }
    private val data = json.parseToJsonElement(File("src/test/resources/bills-ways.json").readText()).jsonObject
    private fun list(k: String) = data.getValue(k).jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun work(dao: FakeFolders, same: suspend (String, String) -> Boolean? = { _, _ -> null }) =
        FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> """{"entries":[]}""" } }, clock = { now }, zone = zone, same = same)
    private suspend fun cases(dao: FakeFolders, id: Long) = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today)

    @Test fun `what the person said of the bill of a mail goes to its paper only when that is the one bill of the mail`() = runBlocking {
        val texts = data.getValue("papers").jsonObject
        for (c in list("parts")) {
            val name = c.s("name"); val dao = FakeFolders(); val w = work(dao); val id = w.bills(boxes = setOf("g1")); val rows = hashMapOf<Long, String>(); var uid = 0L
            suspend fun put(key: String, part: Long = 0) = dao.insertMail(FolderMail(folderId = id, account = if (part == 0L) "g1" else "", box = if (part == 0L) "all" else FolderPapers.BOX, uid = ++uid, messageId = if (part == 0L) "<m@energy.example>" else "",
                sender = "billing@energy.example", senderName = "Riverside Energy", subject = if (part == 0L) "Two bills" else "$key.pdf", at = now - 2_000 + uid, text = texts.s(key), place = FolderMail.IN, paper = if (part == 0L) "" else FolderMail.ATTACHED, part = part, filesAt = if (part == 0L) 0 else now)).also { rows[it] = key }
            val mail = put(c.s("mail").ifEmpty { "mail" }); w.read(id); val step = cases(dao, id).single().id
            if (c.s("typed") == "true") w.fillBill(id, step, amount = "152.00", currency = "EUR")
            if (c.s("paid") == "true") {
                if (c.s("how") == BillMail.HOW_STATEMENT) assertEquals(name, 1, w.applyStatementMatches(id, listOf(BillStatement.Match(step, "Riverside Energy", "84.00", "2026-12-20", "", "Riverside Energy 84.00"))).size)
                else assertNotNull(name, FolderCare(w).done(id, step))
            }
            c.getValue("batches").jsonArray.forEachIndexed { n, batch ->
                batch.jsonArray.forEach { put(it.jsonPrimitive.content, mail) }
                w.read(id)
                val got = cases(dao, id).map { x -> listOf(rows[x.papers.single().mail], x.info.amount, x.info.typed.toString(), "${x.open}", "${x.info.check}", "${x.asked != null}") }.sortedBy { it[0] }
                assertEquals("$name, $n", c.getValue("want").jsonArray[n].jsonArray.map { it.jsonObject }.map { x -> listOf(x.s("paper"), x.s("amount"), x.getValue("typed").jsonArray.map { it.jsonPrimitive.content }.toString(), x.s("open"), "false", "${x.s("asked") == "true"}") }, got)
                if (c.s("how") == BillMail.HOW_STATEMENT) for (x in cases(dao, id)) assertEquals(name, if (x.open) "Your statement says the bill of this mail is paid" else "Paid 20 Dec, in your statement", BillsPage.line(x))
                if (n == 0 && c.s("first").isNotEmpty()) cases(dao, id).single().id.let { w.fillBill(id, it, amount = c.s("first"), currency = "EUR"); FolderCare(w).done(id, it) }
            }
        }
    }

    private fun info(o: JsonObject) = json.decodeFromJsonElement(FolderBill.Info.serializer(), o)
    @Test fun `the bill of a mail is found among those of its papers`() {
        for (c in list("ones")) assertEquals(c.s("name"), c.getValue("at").jsonPrimitive.intOrNull, FolderBill.one(json.decodeFromJsonElement(FolderBill.Of.serializer(), c.getValue("of")), c.getValue("bills").jsonArray.map { info(it.jsonObject) }, c.s("paid") == "true"))
        for (c in list("twins")) { val a = info(c.getValue("a").jsonObject); val b = info(c.getValue("b").jsonObject); assertEquals(c.s("name"), c.s("same") == "true", FolderBill.twins(a, b)); assertEquals(c.s("name"), c.s("same") == "true", FolderBill.twins(b, a)) }
        val a = FolderBill.Info(payee = "A", amount = "1.00", due = "2026-12-30"); val whole = FolderBill.filled(a.copy(check = true), a.copy(due = "", account = "DE1", codes = listOf("c")))
        assertEquals(a.copy(account = "DE1", codes = listOf("c")), whole)
    }

    /** Your bills with a mail of 150.00 that the person said is paid, and its papers of 84.00 and 66.00. */
    private suspend fun asked(dao: FakeFolders, medical: Boolean = false): Triple<FolderWork, Long, Long> {
        val texts = data.getValue("papers").jsonObject; val w = work(dao); val id = w.bills(boxes = setOf("g1"))
        val mail = dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, messageId = "<m@energy.example>", sender = "billing@energy.example", senderName = "Riverside Energy", subject = "Two bills", at = now - 2_000, text = texts.s("mail"), place = FolderMail.IN))
        w.read(id); val step = cases(dao, id).single().id
        if (medical) w.moveBill(id, step, "medical")
        assertNotNull(FolderCare(w).done(id, step))
        for ((n, k) in listOf("a", "b").withIndex()) dao.insertMail(FolderMail(folderId = id, account = "", box = FolderPapers.BOX, uid = 2L + n, sender = "billing@energy.example", senderName = "Riverside Energy", subject = "$k.pdf", at = now - 1_000 + n, text = texts.s(k), place = FolderMail.IN, paper = FolderMail.ATTACHED, part = mail, filesAt = now))
        w.read(id)
        return Triple(w, id, mail)
    }

    @Test fun `a payment of a mail with two bills is asked about, counts in no sum, and each answer and its Undo hold`() = runBlocking {
        val dao = FakeFolders(); val (w, id) = asked(dao); val l = cases(dao, id); fun by(sum: String, x: List<BillCase>) = x.single { it.info.amount == sum }
        assertEquals(l.map { it.id }.toSet(), BillsPage.needs(l).map { it.id }.toSet()); assertTrue(BillsPage.next(l).isEmpty() && BillsPage.old(l).isEmpty() && l.none(BillsPage::asks))
        assertEquals("84.00 EUR. You said you paid the bill of this mail", BillsPage.look(by("84.00", l)))
        assertEquals("2 bills that need a look are not counted.", BillsPage.notCounted(l)); val m = BillTotals.month(l, today)
        assertEquals(listOf(0, 0, 2, 0), listOf(m.due.size, m.settled.size, m.waiting.size, m.unknown.size)); assertTrue(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).openSteps.isEmpty())
        val a = by("84.00", l).id; val b = by("66.00", l).id
        val done = w.oldPaid(id, setOf(a)); var x = cases(dao, id)
        assertFalse(by("84.00", x).open); assertEquals("Paid 22 Dec, you said", by("84.00", x).state); assertNotNull(by("66.00", x).asked); assertEquals(8_400L, BillTotals.month(x, today).settled.single().cents)
        w.untell(id, done); assertNotNull(by("84.00", cases(dao, id)).asked)
        val old = w.notPaidYet(id, b)!!; x = cases(dao, id); assertNull(by("66.00", x).asked); assertEquals(listOf(b), BillsPage.next(x).map { it.id }); assertNotNull(by("84.00", x).asked)
        w.undo(id, entries = listOf(old)); assertNotNull(by("66.00", cases(dao, id)).asked)
        // The first word itself is taken back, so there is nothing to ask.
        w.takeOut(id, dao.entriesOnce(id).single { BillMail.paidOf(it) != null }.id); assertTrue(cases(dao, id).all { it.open && it.asked == null })
    }

    @Test fun `an answer holds when one more paper of the mail is read, which is asked about itself`() = runBlocking {
        val dao = FakeFolders(); val (w, id, mail) = asked(dao); val l = cases(dao, id).associateBy { it.info.amount }
        w.oldPaid(id, setOf(l.getValue("84.00").id)); w.notPaidYet(id, l.getValue("66.00").id)
        dao.insertMail(FolderMail(folderId = id, account = "", box = FolderPapers.BOX, uid = 9, sender = "billing@energy.example", senderName = "Riverside Energy", subject = "c.pdf", at = now, text = data.getValue("papers").jsonObject.s("c"), place = FolderMail.IN, paper = FolderMail.ATTACHED, part = mail, filesAt = now))
        w.read(id); val x = cases(dao, id).associateBy { it.info.amount }
        assertEquals(listOf(false, true, true), listOf("84.00", "66.00", "152.00").map { x.getValue(it).open }); assertEquals(listOf(false, false, true), listOf("84.00", "66.00", "152.00").map { x.getValue(it).asked != null })
    }

    @Test fun `the question comes along in a backup and when two folders become one, and its bills stay under the lock`() = runBlocking {
        val dao = FakeFolders(); val (_, id, mail) = asked(dao, medical = true); val l = cases(dao, id); assertEquals(setOf("medical"), l.map { it.section }.toSet())
        val under = BillCases.medical(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), emptyList(), zone, today); assertTrue(under.keys.containsAll(l.map { it.papers.single().mail } + mail))
        for (c in l) assertFalse(BillsPage.spoken(c, today, true), "reatment" in BillsPage.spoken(c, today, true))
        val other = FakeFolders(); FolderWork.replace(other, dao.copy()); assertEquals(2, cases(other, other.allEntries().first().folderId).count { it.asked != null })
        dao.insert(folder(77, "Mine")); dao.insertMails(listOf(mail(900, 77, "gym"))); dao.insertEntries(listOf(step(901, 77, 900, FolderBill.Info(payee = "Harbour Gym", amount = "29.00", currency = "EUR", due = "2026-12-28"))))
        assertNotNull(work(dao).join(77, id)); val x = cases(dao, 77); assertEquals(3, x.size); assertEquals(setOf("84.00", "66.00"), x.filter { it.asked != null }.map { it.info.amount }.toSet())
    }

    @Test fun `a bill in question is asked about until the answer, and never called unpaid`() {
        for (c in list("questions")) {
            val name = c.s("name"); fun at(d: String, h: Int = 9) = LocalDate.parse(d).atTime(h, 0).atZone(zone)
            val bills = c.getValue("bills").jsonArray.map { it.jsonObject }; val ids = bills.indices.map { it + 1L }
            val mails = bills.mapIndexed { n, b -> mail(n + 1L, 1, "m$n").copy(at = at(b.s("at")).toInstant().toEpochMilli(), foundAt = at("2026-12-21").toInstant().toEpochMilli(), readAt = at("2026-12-21").toInstant().toEpochMilli()) }
            fun done(id: Long, d: String, p: BillMail.PaidProof) = at(d, 12).toInstant().toEpochMilli().let { t -> FolderEntry(id = id, folderId = 1, kind = "event", label = FolderEntry.DONE, words = "Paid", quote = "Done", source = FolderEntry.SAID, sourceId = -t, at = t, fix = FolderEntry.MINE, fixedAt = t, plan = BillMail.writePaid(p)) }
            val steps = bills.mapIndexed { n, b -> step(n + 1L, 1, n + 1L, info(b.getValue("info").jsonObject)).copy(at = mails[n].at) }
            val word = c.s("word").ifEmpty { null }?.let { d -> done(90, d, BillMail.PaidProof(step = BillMail.GONE, of = FolderBill.Of(amount = "150.00", currency = "EUR"), asks = ids.filter { n -> bills[n.toInt() - 1].s("asks") == "true" })) }
            val own = (c["paid"] as? JsonArray)?.let { l -> done(91, l[1].jsonPrimitive.content, BillMail.PaidProof(step = l[0].jsonPrimitive.long)) }
            val s = FolderState(mails, steps + listOfNotNull(word, own), zone); val x = BillCases.of(s, zone, today).minBy { it.id }
            assertEquals(name, listOf(c.s("asked"), c.s("again")), listOf("${x.asked != null}", x.again))
            if (c.getValue("state") !is JsonNull) assertEquals(name, c.s("state"), x.state)
            assertFalse("$name: one question at most", x.unknown && x.again.isNotEmpty()); assertEquals(name, x.again.isNotEmpty(), x.earlier != null)
            fun said(seen: Long, d: String) = FolderRemind(s, FolderTold(), seen, at(d)).let { r -> r.due.filter { it.kind != Nudge.Kind.Silence }.let { l -> l.forEach { n -> assertEquals(name, x.asked != null, n.question); if (n.question && n == l.minBy { it.entry!!.id }) assertEquals(name, x.id, FolderSpot.billOf(FolderSpot.of(n))) }; r.lines(l).joinToString(". ") } }
            if (c.getValue("came") !is JsonNull) assertEquals(name, c.s("came"), said(0, "2026-12-22"))
            for (d in c.getValue("days").jsonArray.map { it.jsonArray }) assertEquals("$name, ${d[0]}", d[1].jsonPrimitive.content, said(Long.MAX_VALUE, d[0].jsonPrimitive.content))
            assertTrue("$name: nothing calls it open", x.asked == null || s.openSteps.isEmpty())
        }
        assertEquals(listOf("Later", "Close folder"), FolderWatch.noticeActions(Nudge.Kind.Turn, "step", canMove = true, question = true).map { it.first })
    }

    @Test fun `Not paid after all of a reminder ends the question for its bill alone, and Undo brings it back`() = runBlocking {
        val dao = FakeFolders(); val (w, id) = asked(dao); fun by(l: List<BillCase>, sum: String) = l.single { x -> x.papers.any { it.info.amount == sum } }
        val a = by(cases(dao, id), "84.00"); val m = dao.insertMail(mail(0, id, "again").copy(at = now + 1_000))
        dao.insertEntries(listOf(step(0, id, m, a.info.copy(amount = "89.00", kind = BillJoin.REMINDER, join = BillJoin.SAME, into = a.id, rule = 2, typed = emptyList(), held = null)).copy(at = now + 1_000)))
        suspend fun check(open: Boolean) { val c = by(cases(dao, id), "84.00"); assertTrue(c.open && !c.unknown); assertEquals(open, c.again.isEmpty()); assertNotNull(by(cases(dao, id), "66.00").asked) }
        check(false)
        var old = w.unpaid(id, by(cases(dao, id), "84.00"), by(cases(dao, id), "84.00").earlier!!); check(true); w.undo(id, entries = old); check(false)
        // The same when the person answered before the reminder: both words are out of the way for this bill.
        w.untell(id, emptyList()); dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = "Paid", quote = "Done", source = FolderEntry.SAID, sourceId = -now, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = BillMail.writePaid(BillMail.PaidProof(step = a.id)))))
        check(false); old = w.unpaid(id, by(cases(dao, id), "84.00"), by(cases(dao, id), "84.00").earlier!!); check(true); w.undo(id, entries = old); check(false)
    }

    @Test fun `a bill that is not paid yet stays so when one more paper of the mail comes`() = runBlocking {
        val dao = FakeFolders(); val (w, id, mail) = asked(dao); val a = cases(dao, id).single { it.info.amount == "84.00" }.id; assertNotNull(w.notPaidYet(id, a))
        dao.insertMail(FolderMail(folderId = id, account = "", box = FolderPapers.BOX, uid = 9, sender = "billing@energy.example", senderName = "Riverside Energy", subject = "c.pdf", at = now, text = data.getValue("papers").jsonObject.s("c"), place = FolderMail.IN, paper = FolderMail.ATTACHED, part = mail, filesAt = now))
        w.read(id); assertEquals(mapOf("84.00" to (true to false), "66.00" to (true to true), "152.00" to (true to true)), cases(dao, id).associate { it.info.amount to (it.open to (it.asked != null)) })
    }

    @Test fun `words that say there may be nothing to pay are the same on both phones`() {
        for (c in list("noPay")) assertEquals(c.s("text"), c.s("kind"), BillRead.noPay(c.s("text")))
        fun i(kind: String) = FolderBill.Info(payee = "A", amount = "1.00", paper = BillPaper.PAY, check = true, noPay = kind)
        assertEquals("This may be a credit note.", BillsPage.checkWhy(i("credit"))); assertEquals("This may be taken from your account by itself.", BillsPage.checkWhy(i("collected")))
        assertEquals("Caboose read two different totals, so look at the paper.", BillsPage.checkWhy(i(""))); assertEquals("", BillsPage.noPay(i("")))
    }

    @Test fun `the paper that may be a credit note says so also after the sum was typed`() = runBlocking {
        val dao = FakeFolders(); val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> """{"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Credit note","quote":"Credit note"},{"mail":"1","kind":"bill","label":"payee","value":"Riverside Energy","quote":"Riverside Energy"},{"mail":"1","kind":"bill","label":"amount","value":"20.00 EUR","quote":"Total 20.00 EUR"}]}""" } }, clock = { now }, zone = zone)
        val id = w.bills(boxes = setOf("g1"))
        dao.insertMail(FolderMail(folderId = id, account = "g1", box = "all", uid = 1, messageId = "<c@energy.example>", sender = "billing@energy.example", senderName = "Riverside Energy", subject = "Bill", at = now - 1_000, text = "Riverside Energy\nCredit note\nTotal 20.00 EUR\nDue 2026-12-30\nIBAN: DE89 3704 0044 0532 0130 00", place = FolderMail.IN))
        w.read(id); val c = cases(dao, id).single()
        assertTrue(c.info.check); assertEquals("This may be a credit note.", BillsPage.checkWhy(c.info))
        w.fillBill(id, c.id, amount = "21.00", currency = "EUR"); val after = cases(dao, id).single()
        assertFalse(after.info.check); assertEquals("This may be a credit note.", BillsPage.noPay(after.info))
    }

    @Test fun `a restored backup keeps the links between bills, and one from before drops those that are wrong`() = runBlocking {
        for (c in list("backups")) {
            val dao = FakeFolders(); FolderWork.replace(dao, json.decodeFromJsonElement(FolderCopy.serializer(), c.getValue("copy"))); val by = dao.allEntries().associateBy { it.id }
            for (l in c.getValue("links").jsonArray.map { it.jsonObject }) FolderBill.of(by.getValue(l.s("id").toLong()))!!.let { i -> assertEquals("${c.s("name")} ${l.s("id")}", listOf(l.s("join"), l.s("into"), l.s("ask")), listOf(i.join, "${i.into}", "${i.ask}")) }
            for ((k, m) in c.getValue("mails").jsonObject) assertEquals("${c.s("name")} $k", m.jsonPrimitive.long, BillMail.paidOf(by.getValue(k.toLong()))!!.mail)
            assertTrue("a new backup of it says that its links are right", dao.copy().links)
        }
    }

    private fun step(id: Long, folder: Long, mail: Long, i: FolderBill.Info) = FolderEntry(id = id, folderId = folder, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = mail, at = now - 100_000 + id, plan = FolderBill.write(i))
    private fun mail(id: Long, folder: Long, key: String) = FolderMail(id = id, folderId = folder, account = "1", box = "all", uid = id, messageId = "<$key@energy.example>", sender = "billing@energy.example", senderName = "Riverside Energy", subject = "Bill", at = now - 100_000 + id, text = "Bill", place = FolderMail.IN, fits = "yes", readAt = now, byPerson = true)
    private fun folder(id: Long, name: String) = Folder(id = id, name = name, state = Folder.KEPT, createdAt = 1_000 + id, checkedAt = 1_000, said = Folder.NONE)

    @Test fun `the links between bills and the mail of a payment come along when two folders become one`() = runBlocking {
        val dao = FakeFolders(); dao.insert(folder(1, "Mine")); dao.insert(folder(2, "Other"))
        val gym = FolderBill.Info(payee = "Harbour Gym", amount = "29.00", currency = "EUR", due = "2026-12-28"); val energy = FolderBill.Info(payee = "Riverside Energy", amount = "84.00", currency = "EUR", due = "2026-12-30", number = "R-1")
        dao.insertMails(listOf(mail(20, 1, "gym"), mail(30, 2, "bill"), mail(31, 2, "reminder"), mail(32, 2, "maybe")))
        dao.insertEntries(listOf(step(20, 1, 20, gym), step(50, 2, 30, energy), step(51, 2, 31, energy.copy(kind = BillJoin.REMINDER, due = "2027-01-05", join = BillJoin.SAME, into = 50, rule = 2)),
            step(52, 2, 32, energy.copy(amount = "90.00", number = "", kind = BillJoin.REMINDER, join = BillJoin.ASK, ask = 50, rule = 4)), step(53, 2, 32, energy.copy(amount = "91.00", number = "", kind = BillJoin.REMINDER, join = BillJoin.SAME, into = 777, rule = 2)),
            FolderEntry(id = 60, folderId = 2, kind = "event", label = FolderEntry.DONE, words = "Paid", quote = "Bill", source = FolderEntry.MAIL, sourceId = 31, at = now, plan = BillMail.writePaid(BillMail.PaidProof(how = BillMail.HOW_MAIL, who = "Riverside Energy", mail = 31, step = 50)))))
        assertNotNull(work(dao).join(1, 2))
        val mails = dao.mailsOnce(1).associateBy { it.messageId }; val all = dao.entriesOnce(1); fun of(key: String, sum: String) = all.single { it.sourceId == mails.getValue("<$key@energy.example>").id && FolderBill.of(it)?.amount == sum }
        val bill = of("bill", "84.00"); val reminder = FolderBill.of(of("reminder", "84.00"))!!; val maybe = FolderBill.of(of("maybe", "90.00"))!!; val lost = FolderBill.of(of("maybe", "91.00"))!!
        assertNotEquals(50L, bill.id); assertEquals(bill.id, reminder.into); assertEquals(bill.id, maybe.ask); assertEquals(listOf("", 0L, 0L, 0), listOf(lost.join, lost.into, lost.ask, lost.rule))
        val paid = BillMail.paidOf(all.single { it.label == FolderEntry.DONE })!!; assertEquals(bill.id, paid.step); assertEquals(mails.getValue("<reminder@energy.example>").id, paid.mail)
        val c = cases(dao, 1).single { x -> x.papers.any { it.step == bill.id } }; assertEquals(2, c.papers.size); assertTrue("and the bill of the gym stays open", cases(dao, 1).single { it.info.payee == "Harbour Gym" }.open)
    }

    @Test fun `a word that a bill is paid goes to the one that stays when its twin takes its place`() = runBlocking {
        val dao = FakeFolders(); dao.insert(folder(1, "Mine")); dao.insert(folder(2, "Other")); val i = FolderBill.Info(payee = "Riverside Energy", amount = "84.00", currency = "EUR", due = "2026-12-30", number = "R-1")
        dao.insertMails(listOf(mail(20, 1, "bill"), mail(30, 2, "again"), mail(31, 2, "reminder")))
        dao.insertEntries(listOf(step(20, 1, 20, i), step(50, 2, 30, i), step(51, 2, 31, i.copy(kind = BillJoin.REMINDER, amount = "85.00", join = BillJoin.SAME, into = 50, rule = 2)),
            FolderEntry(id = 60, folderId = 2, kind = "event", label = FolderEntry.DONE, words = FolderState.did(FolderBill.pay(i)), quote = "Done", source = FolderEntry.SAID, sourceId = -9, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = BillMail.writePaid(BillMail.PaidProof(step = 50)))))
        assertNotNull(work(dao) { a, b -> a == b }.join(1, 2))
        val all = dao.entriesOnce(1); val gone = all.single { it.replacedBy != null && FolderBill.of(it) != null }; val stays = all.single { it.id == gone.replacedBy }
        assertEquals(stays.id, BillMail.paidOf(all.single { it.label == FolderEntry.DONE })!!.step); assertEquals(stays.id, FolderBill.of(all.single { FolderBill.of(it)?.kind == BillJoin.REMINDER })!!.into)
    }
}
