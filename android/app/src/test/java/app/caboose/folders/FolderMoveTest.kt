package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

/** Moving a mail, a conversation, a paper or a said entry to another folder, and its Undo. The same cases on the iPhone. */
class FolderMoveTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 14).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun folder(id: Long, name: String, state: String = Folder.KEPT, told: String = "") =
        Folder(id = id, name = name, state = state, createdAt = 1000L + id, checkedAt = 1000L, said = Folder.NONE, told = told)

    private fun mail(id: Long, folder: Long = 1, from: String = "service@garage-nordlicht.example", subject: String = "Service due for CA-8841",
        messageId: String = "<garage@nordlicht.example>", refs: String = "", at: Long = day) =
        FolderMail(id = id, folderId = folder, account = "1", box = "all", uid = id, messageId = messageId, refs = refs,
            sender = from, senderName = "Garage Nordlicht", subject = subject, at = at, text = "Your car CA-8841 is due for service.",
            place = FolderMail.IN, fits = "yes", readAt = at, filesAt = at)

    private fun work(dao: FakeFolders): FolderWork = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { day }, zone)

    @Test fun movedMailTakesItsEntriesAndPapers() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service"))
        val m = mail(10)
        val paper = FolderMail(id = 11, folderId = 1, account = "1", box = "all", uid = 11, messageId = "<invoice@nordlicht.example>",
            sender = m.sender, senderName = m.senderName, subject = "Invoice 4471.pdf", at = day, text = "Invoice 4471",
            place = FolderMail.IN, fits = "yes", readAt = day, paper = FolderMail.ATTACHED, part = 10, file = 100)
        dao.insertMails(listOf(m, paper))
        dao.insertFile(FolderFile(id = 100, folderId = 1, mailId = 11, name = "Invoice 4471.pdf", mime = FolderFile.PDF, size = 10))
        val corrected = FolderEntry(id = 20, folderId = 1, kind = "money", label = "paid", words = "Garage Nordlicht", value = "120.00 EUR",
            quote = "Total paid: 120.00 EUR.", source = FolderEntry.MAIL, sourceId = 10, at = day, fix = FolderEntry.MINE, fixedAt = 50,
            was = "100.00 EUR", plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2026-12-14", merchant = "Garage Nordlicht")))
        val fromPaper = FolderEntry(id = 21, folderId = 1, kind = "number", label = "invoice", words = "Invoice number", value = "4471",
            quote = "Invoice 4471", source = FolderEntry.MAIL, sourceId = 11, at = day)
        val said = FolderEntry(id = 22, folderId = 1, kind = "event", words = "Called the garage", quote = "I called them",
            source = FolderEntry.SAID, sourceId = 7, at = day, fix = FolderEntry.MINE, fixedAt = day)
        dao.insertEntries(listOf(corrected, fromPaper, said))

        val r = work(dao).move(from = 1, mails = listOf(10L), entries = emptyList(), to = 2)
        assertNotNull(r)
        val oldMail = dao.mailsOnce(1).single { it.id == 10L }
        assertEquals(FolderMail.OUT, oldMail.place); assertTrue(oldMail.byPerson)
        val newMail = dao.mailsOnce(2).single { it.messageId == "<garage@nordlicht.example>" }
        assertNotEquals(10L, newMail.id)
        assertEquals(2L, newMail.folderId); assertEquals(FolderMail.IN, newMail.place); assertTrue(newMail.byPerson); assertEquals(day, newMail.readAt)
        val movedPaper = dao.mailsOnce(2).single { it.id == 11L }
        assertEquals(2L, movedPaper.folderId); assertEquals(newMail.id, movedPaper.part)
        assertEquals(2L, dao.allFiles().single { it.id == 100L }.folderId)
        val movedEntries = dao.entriesOnce(2).associateBy { it.id }
        assertEquals(setOf(20L, 21L), movedEntries.keys)
        assertEquals("100.00 EUR", movedEntries.getValue(20L).was); assertEquals(FolderEntry.MINE, movedEntries.getValue(20L).fix)
        assertTrue(dao.entriesOnce(1).none { it.id in setOf(20L, 21L) })
        assertEquals(1L, dao.entriesOnce(1).single { it.id == 22L }.folderId)
        assertTrue("its sentences are written again", dao.one(1)!!.said.isEmpty() && dao.one(2)!!.said.isEmpty())
    }

    @Test fun aReplyFollowsTheMovedThread() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service"))
        dao.insertMails(listOf(mail(10)))
        assertNotNull(work(dao).move(1, listOf(10L), emptyList(), 2))
        val oldKey = FolderKey.of(dao.mailsOnce(1)); val newKey = FolderKey.of(dao.mailsOnce(2))
        val reply = mail(20, folder = 0, from = "mara@example.test", subject = "Re: Service due for CA-8841",
            messageId = "<reply@post.example>", refs = "<garage@nordlicht.example>").copy(own = true, place = FolderMail.WAITS, fits = "")
        assertEquals(FolderMail.OUT, FolderFit.place(reply, oldKey, listOf(newKey)).first)
        assertEquals(FolderMail.IN, FolderFit.place(reply, newKey, listOf(oldKey)).first)
    }

    @Test fun senderLeavesWithItsLastMail() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service"))
        dao.insertMails(listOf(mail(10)))
        assertNotNull(work(dao).move(1, listOf(10L), emptyList(), 2))
        val oldKey = FolderKey.of(dao.mailsOnce(1)); val newKey = FolderKey.of(dao.mailsOnce(2))
        assertFalse(FolderFit.sender("service@garage-nordlicht.example") in oldKey.senders)
        assertTrue(FolderFit.sender("service@garage-nordlicht.example") in newKey.senders)
        val fresh = mail(21, folder = 0, subject = "Your car is ready", messageId = "<later@nordlicht.example>").copy(place = FolderMail.WAITS, fits = "yes")
        assertEquals(FolderMail.WAITS to FolderFit.SENDER, FolderFit.place(fresh, oldKey, listOf(newKey)))
        assertEquals(FolderMail.IN, FolderFit.place(fresh, newKey, listOf(oldKey)).first)
    }

    @Test fun laterOfAMovedStepMovesToo() = runBlocking {
        val dao = FakeFolders()
        val told = FolderTold.write(FolderTold(moved = mapOf("turn:30:2026-12-20" to "2026-12-21", "turn:99:2026-12-20" to "2026-12-21")))
        dao.insert(folder(1, "Trip to Lyon", told = told)); dao.insert(folder(2, "Car service"))
        val step = FolderEntry(id = 30, folderId = 1, kind = "step", words = "Send the invoice", who = "person", due = "2026-12-20",
            quote = "Please send the invoice by 20 December.", source = FolderEntry.ADDED, sourceId = 0, at = day, fix = FolderEntry.MINE, fixedAt = day)
        dao.insertEntries(listOf(step))
        assertNotNull(work(dao).move(1, emptyList(), listOf(30L), 2))
        val moved = dao.entriesOnce(2).single { it.id == 30L }
        assertEquals(FolderEntry.ADDED, moved.source); assertEquals("2026-12-20", moved.due)
        val newTold = FolderTold.of(dao.one(2)!!); val oldTold = FolderTold.of(dao.one(1)!!)
        assertEquals("2026-12-21", newTold.moved["turn:30:2026-12-20"])
        assertNull(oldTold.moved["turn:30:2026-12-20"])
        assertEquals("2026-12-21", oldTold.moved["turn:99:2026-12-20"])
    }

    @Test fun expenseTotalsFollowTheMove() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service"))
        val expense = FolderEntry(id = 40, folderId = 1, kind = "money", label = "paid", words = "Garage Nordlicht", value = "120.00 EUR",
            quote = "Total paid: 120.00 EUR.", source = FolderEntry.ADDED, sourceId = 0, at = day, fix = FolderEntry.MINE, fixedAt = day,
            plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "2026-12-14", merchant = "Garage Nordlicht")))
        dao.insertEntries(listOf(expense))
        suspend fun totals(folder: Long) = FolderExpenses.totals(FolderExpenses.items(FolderState(dao.mailsOnce(folder), dao.entriesOnce(folder), zone), zone)).associate { it.currency to it.total }
        assertEquals(mapOf("EUR" to BigDecimal("120.00")), totals(1))
        assertNotNull(work(dao).move(1, emptyList(), listOf(40L), 2))
        assertTrue(totals(1).isEmpty())
        assertEquals(mapOf("EUR" to BigDecimal("120.00")), totals(2))
    }

    @Test fun undoPutsBothBack() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service"))
        val m1 = mail(10); val m2 = mail(50, folder = 2, subject = "Car ready", messageId = "<ready@nordlicht.example>")
        val p1 = FolderMail(id = 11, folderId = 1, account = "1", box = "all", uid = 11, messageId = "<inv@nordlicht.example>", sender = m1.sender,
            senderName = m1.senderName, subject = "Invoice.pdf", at = day, text = "Invoice", place = FolderMail.IN, fits = "yes", readAt = day,
            paper = FolderMail.ATTACHED, part = 10, file = 100)
        dao.insertMails(listOf(m1, m2, p1))
        dao.insertFile(FolderFile(id = 100, folderId = 1, mailId = 11, name = "Invoice.pdf", mime = FolderFile.PDF, size = 10))
        val e1 = FolderEntry(id = 20, folderId = 1, kind = "money", label = "paid", words = "Garage", value = "120.00 EUR", quote = "Paid 120.00 EUR.",
            source = FolderEntry.MAIL, sourceId = 10, at = day, fix = FolderEntry.MINE, fixedAt = 50, was = "100.00 EUR")
        val e2 = FolderEntry(id = 22, folderId = 1, kind = "event", words = "Called the garage", quote = "I called them", source = FolderEntry.SAID,
            sourceId = 7, at = day, fix = FolderEntry.MINE, fixedAt = day)
        val e3 = FolderEntry(id = 30, folderId = 2, kind = "step", words = "Book service", quote = "Book the service", source = FolderEntry.ADDED,
            sourceId = 0, at = day, fix = FolderEntry.MINE, fixedAt = day)
        dao.insertEntries(listOf(e1, e2, e3))
        suspend fun snap() = listOf(dao.one(1)!! to listOf(dao.mailsOnce(1).map { it.copy() }, dao.entriesOnce(1).map { it.copy() }, dao.allFiles().filter { it.folderId == 1L }.map { it.copy() }),
            dao.one(2)!! to listOf(dao.mailsOnce(2).map { it.copy() }, dao.entriesOnce(2).map { it.copy() }, dao.allFiles().filter { it.folderId == 2L }.map { it.copy() }))
        val before = snap()
        val w = work(dao)
        val r = w.move(1, listOf(10L), listOf(22L), 2)
        assertNotNull(r)
        w.undoMove(r!!)
        val after = snap()
        for ((i, pair) in before.withIndex()) {
            val (f0, lists0) = pair; val (f1, lists1) = after[i]
            assertEquals(f0, f1)
            assertEquals(lists0[0], lists1[0]); assertEquals(lists0[1], lists1[1]); assertEquals(lists0[2], lists1[2])
        }
    }

    /** The card with Undo stays in the chat, so weeks can lie between the move and the tap. */
    @Test fun undoKeepsWhatCameInSince() = runBlocking {
        for (new in listOf(true, false)) {
            val dao = FakeFolders(); dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service"))
            dao.insertMails(listOf(mail(10), mail(12, subject = "Tickets", messageId = "<tickets@rail.example>")))
            dao.insertEntries(listOf(FolderEntry(id = 20, folderId = 1, kind = "money", words = "Garage", value = "120.00 EUR", quote = "Paid", source = FolderEntry.MAIL, sourceId = 10, at = day)))
            val w = work(dao); val r = (if (new) w.moveNew(1, listOf(10L), name = "Dryer claim") else w.move(1, listOf(10L), emptyList(), 2))!!
            val note = w.addTyped(r.to, FolderEntry(folderId = r.to, kind = "event", words = "Müller called", quote = "", source = FolderEntry.ADDED, at = day + 5))
            dao.insertMails(listOf(mail(30, folder = r.to, subject = "Pick it up at Café Straße", messageId = "<later@nordlicht.example>", at = day + 6).copy(file = 0),
                mail(31, folder = r.to, subject = "Photo", messageId = "", at = day + 7).copy(paper = FolderMail.SHARED, part = 0, file = 300)))
            dao.insertFile(FolderFile(id = 300, folderId = r.to, mailId = 31, name = "photo.jpg", mime = "image/jpeg", size = 10))
            dao.insertEntries(listOf(FolderEntry(id = 40, folderId = r.to, kind = "step", words = "Pick it up", quote = "Pick it up", source = FolderEntry.MAIL, sourceId = 30, at = day + 6)))
            w.undoMove(r); val home = if (new) 1L else 2L
            assertEquals("new $new", setOf("Müller called", "Pick it up") + if (new) setOf("Garage") else emptySet(), dao.entriesOnce(home).map { it.words }.toSet())
            assertEquals(home, dao.entriesOnce(home).single { it.id == note.id }.folderId); assertTrue(dao.mailsOnce(home).map { it.id }.containsAll(listOf(30L, 31L)))
            assertEquals(home, dao.allFiles().single { it.id == 300L }.folderId); assertEquals("the mail that was moved is there once", 1, (dao.mailsOnce(1) + dao.mailsOnce(2)).count { it.messageId == "<garage@nordlicht.example>" })
            assertEquals(FolderMail.IN, dao.mailsOnce(1).single { it.id == 10L }.place); assertEquals(!new, dao.one(2L) != null && r.to == 2L)
        }
    }

    /** What the person decided since the move is theirs, also on what was there before it. */
    @Test fun undoKeepsWhatThePersonChangedSince() = runBlocking {
        for (new in listOf(true, false)) {
            val dao = FakeFolders(); dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service")); dao.insert(folder(3, "Taxes"))
            dao.insertMails(listOf(mail(10), mail(12, subject = "Tickets", messageId = "<tickets@rail.example>").copy(place = FolderMail.WAITS), mail(13, subject = "Advert", messageId = "<advert@rail.example>")))
            fun entry(id: Long, words: String, source: Long = 0) = FolderEntry(id = id, folderId = 1, kind = "money", words = words, value = "120.00 EUR", quote = "Paid", source = if (source > 0) FolderEntry.MAIL else FolderEntry.ADDED, sourceId = source, at = day + id)
            dao.insertEntries(listOf(entry(20, "Garage", 10), entry(21, "Hotel"), entry(22, "Museum"), entry(23, "Tax adviser")))
            val w = work(dao); val r = (if (new) w.moveNew(1, listOf(10L), name = "Dryer claim") else w.move(1, listOf(10L), emptyList(), 2))!!
            dao.updateEntries(dao.allEntries().filter { it.id == 20L }.map { it.copy(value = "95.00 EUR", fix = FolderEntry.MINE, fixedAt = day + 50) })
            dao.updateEntries(dao.allEntries().filter { it.id == 21L }.map { it.copy(value = "88.00 EUR", fix = FolderEntry.MINE, fixedAt = day + 50) })
            w.takeOut(1, 22); w.decide(1, 12, true); w.decide(1, 13, false); assertNotNull(w.move(1, emptyList(), listOf(23L), 3))
            // Read from the moved mail after the move.
            dao.insertEntries(listOf(entry(24, "Deposit").copy(folderId = r.to, source = FolderEntry.MAIL, sourceId = dao.mailsOnce(r.to).single { it.messageId == "<garage@nordlicht.example>" }.id)))
            dao.setGiven(1, "Lyon in May"); dao.setTrip(1, "{\"set\":1}")
            w.undoMove(r); val at = dao.allEntries().associateBy { it.id }; val got = ArrayList<String>()
            if (at[20]?.value != "95.00 EUR") got += "moved entry corrected"
            if (at[21]?.value != "88.00 EUR") got += "other entry corrected"
            if (at[22]?.fix != FolderEntry.GONE) got += "entry taken out"
            if (at[23]?.folderId != 3L) got += "entry moved on"
            if (dao.mailsOnce(1).single { it.id == 12L }.place != FolderMail.IN) got += "mail let in"
            if (dao.mailsOnce(1).single { it.id == 13L }.place != FolderMail.OUT) got += "mail taken out"
            if (at[24]?.let { it.folderId == 1L && it.sourceId == 10L } != true) got += "read since"
            if (dao.one(1)!!.given != "Lyon in May") got += "name"
            if (dao.one(1)!!.trip.isEmpty()) got += "trip"
            assertEquals("new $new", emptyList<String>(), got)
        }
    }

    @Test fun undoBringsBackWhatWentWithADeletedFolder() = runBlocking {
        val dao = FakeFolders(); dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service")); dao.insertMails(listOf(mail(10)))
        dao.insertEntries(listOf(FolderEntry(id = 20, folderId = 1, kind = "money", words = "Garage", value = "120.00 EUR", quote = "Paid", source = FolderEntry.MAIL, sourceId = 10, at = day)))
        val w = work(dao); val r = w.move(1, listOf(10L), emptyList(), 2)!!
        dao.dropEntries(dao.entriesOnce(2).map { it.id }); dao.dropMails(dao.mailsOnce(2).map { it.id }); dao.drop(2); w.undoMove(r)
        assertEquals(FolderMail.IN, dao.mailsOnce(1).single().place); assertEquals(listOf("Garage"), dao.entriesOnce(1).map { it.words }); assertNull(dao.one(2))
    }

    @Test fun someIntoANewFolderTakesTheirName() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Washing machine"))
        val a = mail(10, subject = "Order 30-118, washer", messageId = "<a1@shop.example>").copy(sender = "orders@appliance.example", number = "30-118")
        val b = mail(11, subject = "Re: Delivery slot for 30-207", messageId = "<b1@shop.example>", at = day + 1000).copy(sender = "orders@appliance.example", number = "30-207")
        val c = mail(12, subject = "Order 30-207, dryer", messageId = "<b2@shop.example>", at = day + 2000).copy(sender = "orders@appliance.example", number = "30-207")
        dao.insertMails(listOf(a, b, c))
        val w = work(dao)
        val r = w.moveNew(1, listOf(10L, 11L, 12L), emptyList(), name = null)
        assertNotNull(r)
        val made = dao.allOnce().single { it.name != "Washing machine" }
        assertEquals("Order 30-207, dryer", made.name)
        assertEquals(made.id, r!!.to)
        assertEquals(3, dao.mailsOnce(made.id).count { !it.isPaper && it.place == FolderMail.IN })
        w.undoMove(r)
        assertEquals(1, dao.allOnce().size)
        assertEquals(3, dao.mailsOnce(1).count { !it.isPaper && it.place == FolderMail.IN })
        // A name typed by the person is used as it is.
        val named = w.moveNew(1, listOf(10L, 11L, 12L), emptyList(), name = "Dryer claim")
        assertNotNull(named)
        assertEquals("Dryer claim", named!!.toName)
    }

    @Test fun aHealthPaperStaysBehindTheLock() = runBlocking {
        val dao = FakeFolders()
        dao.insert(Folder(id = 1, name = "Your health", state = Folder.KEPT, createdAt = 1001, checkedAt = 1000, kind = Folder.HEALTH))
        dao.insert(folder(2, "Trip to Lyon"))
        val paper = mail(10).copy(folderId = 1, paper = FolderMail.SHARED, part = 0)
        dao.insertMails(listOf(paper))
        val w = work(dao)
        assertNull("nothing leaves Your health", w.move(1, listOf(10L), emptyList(), 2))
        assertEquals(1L, dao.mailsOnce(1).single().folderId)
        assertNull("a paper into Your health stays there", w.move(2, emptyList(), emptyList(), 1))
    }

    @Test fun unsetMailCheckSaysNotCheckedYet() {
        assertEquals("Mail not checked yet", app.caboose.ui.FolderWords.checked(0L, now = day))
        assertEquals("Mail not checked yet", app.caboose.ui.FolderWords.checked(-100L, now = day))
        assertTrue(app.caboose.ui.FolderWords.checked(day, now = day).startsWith("Mail checked today at "))
    }

    @Test fun emptyFactsAndWaitingPaperGrammar() {
        assertEquals("0 mails.", app.caboose.ui.ManyWords.facts(emptyList(), 0, now = day))
        assertEquals("", app.caboose.ui.ManyWords.facts(emptyList(), 0, now = day, hasMail = false))
        val m = mail(10)
        val t = Conversations.of(listOf(m))
        assertEquals("From Garage Nordlicht \u00B7 1 mail.", app.caboose.ui.ManyWords.facts(t, 0, now = day, omitDate = true))
        assertEquals("No mail yet", app.caboose.ui.FolderWords.standsShort(folder(1, "Dryer claim"), FolderState(emptyList(), emptyList(), zone)))
        assertEquals("1 mail has papers not on this phone yet. Tap Look now while you are online.", app.caboose.ui.PaperWords.waitingLine(1))
        assertEquals("3 mails have papers not on this phone yet. Tap Look now while you are online.", app.caboose.ui.PaperWords.waitingLine(3))
    }

    @Test fun moveTargetWordsHandleOneAndMany() {
        val one = app.caboose.ui.moveTargetFor(listOf(mail(10)))
        assertEquals("Moving: Service due for CA-8841", one.subtitle)
        assertEquals("Moved to Car service", one.movedLine("Car service", false))
        assertEquals("Moved to Your health. It will be locked with Your health.", one.movedLine("Your health", true))
        val many = app.caboose.ui.moveTargetFor(listOf(mail(10), mail(11, messageId = "<b@x>"), mail(12, messageId = "<c@x>")))
        assertEquals("Moving 3 mails", many.subtitle)
        assertEquals("Moved 3 mails to Dryer claim", many.movedLine("Dryer claim", false))
    }
}
