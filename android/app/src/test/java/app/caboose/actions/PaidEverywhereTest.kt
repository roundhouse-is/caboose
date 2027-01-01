package app.caboose.actions

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.bills.Bill
import app.caboose.bills.BillNote
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.folders.BillCases
import app.caboose.folders.BillPaid
import app.caboose.folders.Folder
import app.caboose.folders.FolderBill
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderRemind
import app.caboose.folders.FolderState
import app.caboose.folders.FolderTold
import app.caboose.folders.FolderWatch
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** One bill that is in Your bills and on a card in a chat: paid in one place, it is paid in every place. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PaidEverywhereTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private val db by lazy { AppDb.get(ctx) }
    private val folders by lazy { FolderDesk.dao(ctx) }
    private val today = LocalDate.now(); private val zone = ZoneId.systemDefault()
    private var f = 0L; private var step = 0L; private var paper = 0L; private var card = 0L

    @Before fun up() { if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build()); runBlocking { db.reminders().clear() } }
    /** The other tests read the same database. */
    @After fun tidy() = runBlocking { folders.clear(); db.reminders().allOnce().forEach { Reminders.done(ctx, it.id) }; db.dao().let { it.clearMessages(); it.clearConversations() } }

    private suspend fun bill(amount: String = "84.00", section: String = "one_off", paper: String = "", number: String = "QB 77") {
        val i = FolderBill.Info("Quill Books", amount, "EUR", "$today", reference = number, number = number, section = section, how = "model", paper = paper); val at = System.currentTimeMillis() - 86_400_000
        f = folders.insert(Folder(name = "Your bills", state = Folder.KEPT, kind = Folder.BILLS, createdAt = at, checkedAt = at, seenAt = at))
        this.paper = folders.insertMail(FolderMail(folderId = f, account = "", box = "", uid = 0, sender = "", subject = "Quill Books", at = at, text = "Bill of Quill Books", place = FolderMail.IN, readAt = at, paper = FolderMail.CAMERA))
        step = folders.insertEntries(listOf(FolderEntry(folderId = f, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", sourceId = this@PaidEverywhereTest.paper, at = at, plan = FolderBill.write(i)))).single()
    }
    private suspend fun card(amount: String = "84.00", number: String? = "QB 77", noted: Boolean = false, paidOn: String? = null, reminder: Long = 0, payee: String = "Quill Books") {
        db.dao().upsert(Conversation("paid", "Bill", 1_000, 1_000))
        card = db.dao().insert(BillNote(Bill(payee = payee, amount = amount, currency = "EUR", due = "$today", reference = number), paidOn = paidOn, reminder = reminder, keptIn = if (noted) f else 0, keptPaper = if (noted) paper else 0).row("paid", 1_000, null))
    }
    private suspend fun rows() = ActionsStore.snapshot(ctx, db, gates = emptyList(), mailAccounts = emptyList()).rows
    private suspend fun kinds() = rows().map { it.input.kind }
    /** The notice of today at nine, whatever the clock says while the test runs: before nine a bill is not in it yet. */
    private suspend fun morning(hour: Int = 9) = ActionsStore.morningCandidates(ctx, db, today.atTime(hour, 0).atZone(zone)).map { it.id }
    private suspend fun case() = FolderState(folders.mailsOnce(f), folders.entriesOnce(f), zone).let { BillCases.of(it, zone, today) }.single()
    private suspend fun note() = BillNote.of(db.dao().message(card)!!)!!
    private suspend fun closed() = BillPaid.shelf(ctx).of(note()).closed(note().paidOn)

    @Test fun oneBillHasOneRow() = runBlocking {
        bill(); card(); assertEquals(listOf(ActionKind.FOLDER_STEP), kinds()); assertEquals(1, morning().size)
    }
    /** Seen at night, a bill of today is quiet, and the clock is set for nine, when the notice has it. */
    @Test fun atNightItWaitsForNine() = runBlocking {
        bill(); card(); assertEquals(emptyList<String>(), morning(2))
        val state = FolderState(folders.mailsOnce(f), folders.entriesOnce(f), zone); val nine = today.atTime(9, 0).atZone(zone)
        assertEquals(nine, FolderRemind(state, FolderTold(), 0, today.atTime(2, 0).atZone(zone)).next); assertEquals(1, morning().size)
    }
    @Test fun paidInYourBills() = runBlocking {
        bill(); card(); val done = FolderCare(FolderDesk.work(ctx)).done(f, step)
        assertEquals(emptyList<ActionKind>(), kinds()); assertEquals(emptyList<String>(), morning()); assertEquals(true, closed())
        FolderDesk.work(ctx).untell(f, listOf(done!!)); assertEquals(1, rows().size); assertEquals(1, morning().size); assertEquals(false, closed())
    }
    @Test fun paidOnTheRow() = runBlocking {
        bill(); card(noted = true); val undo = ActionsStore.done(ctx, rows().single(), db); assertNotNull(undo)
        assertEquals(false, case().open); assertEquals(true, closed()); assertEquals(0, rows().size)
        undo!!(); assertEquals(true, case().open); assertEquals(false, closed()); assertEquals(1, rows().size)
    }
    @Test fun paidOnTheCard() = runBlocking {
        bill(); card(); val m = db.dao().message(card)!!
        val undo = app.caboose.bills.BillTold.paid(ctx, db, m, note(), today); assertEquals(false, case().open); assertEquals(0, rows().size); assertEquals(0, morning().size)
        undo(); assertEquals(true, case().open); assertEquals(null, note().paidOn); assertEquals(1, rows().size)
        app.caboose.bills.BillTold.paid(ctx, db, m, note(), today); app.caboose.bills.BillTold.unpaid(ctx, db, db.dao().message(card)!!, note())
        assertEquals(true, case().open); assertEquals(1, rows().size); FolderWatch.refresh(ctx); assertEquals("it is not told again", true, case().open)
    }
    @Test fun notPaidAfterAllInYourBillsOpensTheCard() = runBlocking {
        bill(); card(); app.caboose.bills.BillTold.paid(ctx, db, db.dao().message(card)!!, note(), today); assertEquals(true, closed())
        val c = case(); val w = FolderDesk.work(ctx); w.unpaid(f, c, BillCases.word(FolderState(folders.mailsOnce(f), folders.entriesOnce(f), zone), c)!!)
        assertEquals(false, closed()); assertEquals(1, rows().size)
    }
    /** Not a bill, Undo, paid, Not a bill and Undo: the card follows each, whichever paper it was made of. */
    @Test fun notABillClosesTheCardAndUndoOpensIt() = runBlocking {
        for (noted in listOf(true, false)) {
            bill(); card(noted = noted); val w = FolderDesk.work(ctx); assertEquals(false, closed())
            val old = w.notBill(f, step); assertEquals(true, closed()); assertEquals(0, rows().size); assertEquals(0, morning().size); assertEquals(null, note().paidOn)
            FolderWatch.refresh(ctx); assertEquals("a look changes nothing", true, closed()); w.undo(f, entries = old); assertEquals(false, closed()); assertEquals(1, rows().size)
            val done = FolderCare(w).done(f, step)!!; assertEquals(true, closed()); val paid = w.notBill(f, step); assertEquals(true, closed()); w.undo(f, entries = paid); assertEquals(false, case().open)
            w.untell(f, listOf(done)); assertEquals(false, closed()); assertEquals(1, rows().size); tidy()
        }
    }
    /** The words on the card itself: whichever place says it, the card has the way back. */
    @Test fun theCardSaysNotABillAndTakesItBack() = runBlocking {
        suspend fun put(n: BillNote) { db.dao().update(n.on(db.dao().message(card)!!)); FolderWatch.refresh(ctx) }
        val w = FolderDesk.work(ctx)
        for (noted in listOf(true, false)) {
            bill(); card(noted = noted); put(BillPaid.none(ctx, note())); assertEquals("in Your bills", emptyList<FolderEntry>(), folders.entriesOnce(f).filter { !it.gone }); assertEquals(true, closed()); assertEquals(0, rows().size)
            put(BillPaid.back(ctx, note())); assertEquals(true, case().open); assertEquals(false, closed()); assertEquals(1, rows().size)
            w.sentBill(f, step, sent = true); assertEquals(BillPaid.Why.sent, BillPaid.shelf(ctx).of(note()).gone?.why); assertEquals(0, rows().size)
            put(BillPaid.back(ctx, note())); assertEquals(true, case().open); assertEquals(false, closed()); assertEquals(1, rows().size)
            w.decide(f, paper, false); assertEquals(true, closed()); put(BillPaid.back(ctx, note())); assertEquals(false, closed()); assertEquals(1, rows().size)
            repeat(2) { put(BillPaid.none(ctx, note())) }; assertEquals("a second tap says nothing more", FolderMail.IN, folders.mailsOnce(f).single().place); if (noted) w.decide(f, paper, false)
            put(BillPaid.back(ctx, note())); assertEquals("one Undo is enough", true, case().open); assertEquals(false, closed()); assertEquals(1, rows().size); tidy()
        }
    }
    /** Its paper is not read yet, or its folder is closed: the card alone can say it. */
    @Test fun notABillBeforeItsPaperIsReadAndInAClosedFolder() = runBlocking {
        bill(); card(noted = true); folders.dropEntries(listOf(step)); folders.updateMails(folders.mailsOnce(f).map { it.copy(readAt = 0) }); assertEquals("one row, that of the card", listOf(ActionKind.BILL), kinds())
        var n = BillPaid.none(ctx, note()); db.dao().update(n.on(db.dao().message(card)!!)); assertEquals(FolderMail.OUT, folders.mailsOnce(f).single().place); assertEquals(true, closed()); assertEquals(0, rows().size); assertEquals(0, morning().size)
        n = BillPaid.back(ctx, n); db.dao().update(n.on(db.dao().message(card)!!)); assertEquals(FolderMail.IN, folders.mailsOnce(f).single().place); assertEquals(false, closed()); assertEquals(paper, n.keptPaper)
        n = BillPaid.none(ctx, n); folders.dropMails(listOf(paper)); db.dao().update(n.on(db.dao().message(card)!!)); assertEquals("the page was left", true, closed()); assertEquals(0L, BillPaid.back(ctx, n).keptPaper)
        tidy(); bill(); card(noted = true); FolderDesk.work(ctx).notBill(f, step); folders.setState(f, Folder.CLOSED); assertEquals(true, closed())
        db.dao().update(BillPaid.back(ctx, note()).on(db.dao().message(card)!!)); assertEquals("a closed folder takes nothing back", false, closed()); assertEquals(listOf(ActionKind.BILL), kinds())
    }
    /** A mail brought the file that the person shares too. */
    @Test fun oneFileIsOneBill() = runBlocking {
        val file = java.io.File.createTempFile("bill", ".pdf").apply { writeText("%PDF Quill Books 84.00") }
        suspend fun shared(amount: String) { bill(number = ""); card(amount = amount, number = null); db.dao().update(db.dao().message(card)!!.copy(mediaPath = file.path))
            val row = app.caboose.folders.FolderFile(folderId = f, mailId = paper, name = "Quill", mime = app.caboose.folders.FolderFile.PDF, size = file.length()); val id = folders.insertFile(row); folders.setPaper(paper, id)
            app.caboose.folders.FolderFiles.file(ctx, row.copy(id = id)).also { it.parentFile!!.mkdirs(); file.copyTo(it, true) } }
        shared("84.00"); assertEquals(2, rows().size); FolderWatch.refresh(ctx); assertEquals(paper, note().keptPaper); assertEquals(listOf(ActionKind.FOLDER_STEP), kinds())
        FolderCare(FolderDesk.work(ctx)).done(f, step); assertEquals(true, closed()); tidy()
        shared("35.00"); FolderWatch.refresh(ctx); assertEquals("another payment on the same page", 0L, note().keptPaper); assertEquals(2, rows().size)
    }
    @Test fun aPartIsNotPaid() = runBlocking {
        bill(amount = "134.00"); card(amount = "84.00", noted = true); app.caboose.bills.BillTold.paid(ctx, db, db.dao().message(card)!!, note(), today)
        assertEquals(true, case().open); assertEquals("50.00", case().info.amount); assertEquals(1, rows().size)
        app.caboose.bills.BillTold.unpaid(ctx, db, db.dao().message(card)!!, note()); assertEquals(null, case().rest)
    }
    @Test fun paidOnTheCardBeforeTheBillCame() = runBlocking {
        val day = today.minusDays(3); card(paidOn = "$day"); bill(); FolderWatch.refresh(ctx)
        assertEquals(false, case().open); assertEquals(day, case().paid); assertEquals(0, rows().size)
        val n = folders.entriesOnce(f).size; FolderWatch.refresh(ctx); assertEquals("once", n, folders.entriesOnce(f).size)
    }
    @Test fun anotherBillStays() = runBlocking {
        bill(); card(amount = "85.00"); assertEquals(2, rows().size); FolderCare(FolderDesk.work(ctx)).done(f, step); assertEquals(listOf(ActionKind.BILL), kinds())
    }
    @Test fun itsReminderIsQuietAndComesBack() = runBlocking {
        bill(); val at = today.plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val id = Reminders.add(ctx, PlainReminder(text = "A bill is due", at = at)); card(reminder = id)
        assertEquals(emptySet<Long>(), BillPaid.quiet(db)); val done = FolderCare(FolderDesk.work(ctx)).done(f, step)
        assertEquals(setOf(id), BillPaid.quiet(db)); Reminders.due(ctx, id); assertEquals(0L, db.reminders().one(id)!!.shownAt)
        FolderDesk.work(ctx).untell(f, listOf(done!!)); assertEquals(emptySet<Long>(), BillPaid.quiet(db))
        Reminders.finish(ctx, id); assertEquals("Done is only seen", true, case().open); assertEquals(null, note().paidOn)
    }
    @Test fun iPaidItOnTheNoticePaysAndIsQuietAfterARestart() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        bill(); val past = System.currentTimeMillis() - 60_000; val id = Reminders.add(ctx, PlainReminder(text = "A bill is due", at = past)); val other = Reminders.add(ctx, PlainReminder(text = "Water the plants", at = past)); card(reminder = id)
        Reminders.due(ctx, id); Reminders.due(ctx, other); assertEquals(setOf("I paid it, Later", "Done, Later"), notices())
        app.caboose.bills.BillTold.noticed(ctx, id); assertEquals(false, case().open); assertEquals("$today", note().paidOn); assertEquals(setOf("Done, Later"), notices())
        Reminders.restore(ctx, again = true); assertEquals("a restart", setOf("Done, Later"), notices())
        Reminders.replace(ctx, db.reminders().allOnce().map { it.copy(shownAt = 0) }); assertEquals("a backup", setOf("Done, Later"), notices())
        app.caboose.bills.BillTold.unpaid(ctx, db, db.dao().message(card)!!, note()); Reminders.restore(ctx, again = true); assertEquals(setOf("I paid it, Later", "Done, Later"), notices())
    }
    /** The reminder keeps its plain words for the backup, and its notice says which bill it is. A medical one stays unnamed. */
    @Test fun theReminderOfACardNamesItsBill() = runBlocking {
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        suspend fun said(id: Long): String {
            Reminders.due(ctx, id)
            return ctx.getSystemService(android.app.NotificationManager::class.java).activeNotifications.filter { it.id == id.toInt() }.joinToString { "${it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)}" }
        }
        suspend fun reminder() = Reminders.add(ctx, PlainReminder(text = "A bill is due today", at = System.currentTimeMillis() - 60_000))
        val id = reminder(); card(reminder = id)
        assertEquals("Quill Books, 84.00 EUR, due today", said(id)); assertEquals("A bill is due today", db.reminders().one(id)!!.text)
        val next = reminder(); db.dao().update(note().copy(medical = true, reminder = next).on(db.dao().message(card)!!))
        assertEquals("A bill is due today", said(next))
    }
    private fun notices() = ctx.getSystemService(android.app.NotificationManager::class.java).activeNotifications.mapNotNull { n -> n.notification.actions?.joinToString { it.title } }.toSet()
    @Test fun anotherContractWithoutANumberStays() = runBlocking {
        bill(number = ""); card(number = null); assertEquals(2, rows().size); FolderCare(FolderDesk.work(ctx)).done(f, step)
        assertEquals(listOf(ActionKind.BILL), kinds()); assertEquals(listOf("bill:$card"), morning()); assertEquals(false, closed())
    }
    @Test fun aPaidCardDoesNotPayAnotherContract() = runBlocking {
        card(number = null, paidOn = "$today"); bill(number = ""); FolderWatch.refresh(ctx); assertEquals(true, case().open); assertEquals(listOf(ActionKind.FOLDER_STEP), kinds())
    }
    /** A receipt can be matched to the wrong bill, and a closed Your bills takes nothing back. */
    @Test fun theCardHasTheLastWord() = runBlocking {
        bill(paper = app.caboose.folders.BillPaper.RECEIPT); card(noted = true); assertEquals(true, closed()); assertEquals(0, rows().size); back()
        folders.clear(); bill(); card(noted = true); FolderCare(FolderDesk.work(ctx)).done(f, step); folders.setState(f, Folder.CLOSED); assertEquals(true, closed()); back()
    }
    private suspend fun back() {
        app.caboose.bills.BillTold.unpaid(ctx, db, db.dao().message(card)!!, note()); assertEquals(false, closed()); assertEquals(true, "bill:$card" in rows().map { it.input.id })
        app.caboose.bills.BillTold.paid(ctx, db, db.dao().message(card)!!, note(), today); assertEquals(true, closed()); assertEquals(false, "bill:$card" in rows().map { it.input.id })
    }
    @Test fun notABill() = runBlocking {
        bill(); card(); FolderDesk.work(ctx).decide(f, paper, false); assertEquals(0, rows().size); assertEquals(0, morning().size)
    }
    @Test fun splitBillCardClosesCaseAndShowsShareNoteAndButton() = runBlocking {
        val i = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "$today",
            reference = "LL-204", number = "LL-204", section = "one_off", how = "model",
            totalAmount = "1840.00", ownerShare = "150.00", ownerShareCurrency = "EUR",
            shareStated = true, insurerInvolved = true, insurerName = "ClearGuard Legal",
        )
        val at = System.currentTimeMillis() - 86_400_000
        f = folders.insert(Folder(name = "Your bills", state = Folder.KEPT, kind = Folder.BILLS, createdAt = at, checkedAt = at, seenAt = at))
        paper = folders.insertMail(FolderMail(folderId = f, account = "", box = "", uid = 0, sender = "", subject = "Lantern Law", at = at, text = "Bill", place = FolderMail.IN, readAt = at, paper = FolderMail.CAMERA))
        step = folders.insertEntries(listOf(FolderEntry(folderId = f, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", sourceId = paper, at = at, plan = FolderBill.write(i)))).single()
        val row = rows().single()
        assertEquals("Your part of 1,840.00 EUR. Insurer pays the rest.", row.note)
        assertEquals("I paid 150.00 EUR", row.button)
        card(amount = "150.00", number = "LL-204", noted = true)
        val undo = BillPaid.tell(ctx, note())
        assertNotNull(undo)
        assertEquals(false, case().open)
        assertEquals(0, rows().size)
        undo!!()
        assertEquals(true, case().open)
    }
    @Test fun standaloneSplitBillCardMatchesShareClosesAndQuiets() = runBlocking {
        val i = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR", due = "$today",
            reference = "LL-205", number = "LL-205", section = "one_off", how = "model",
            totalAmount = "1840.00", ownerShare = "150.00", ownerShareCurrency = "EUR",
            shareStated = true, insurerInvolved = true, insurerName = "ClearGuard Legal",
        )
        val at = System.currentTimeMillis() - 86_400_000
        val remindAt = today.plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val remId = Reminders.add(ctx, PlainReminder(text = "A bill is due", at = remindAt))
        f = folders.insert(Folder(name = "Your bills", state = Folder.KEPT, kind = Folder.BILLS, createdAt = at, checkedAt = at, seenAt = at))
        paper = folders.insertMail(FolderMail(folderId = f, account = "", box = "", uid = 0, sender = "", subject = "Lantern Law", at = at, text = "Bill", place = FolderMail.IN, readAt = at, paper = FolderMail.CAMERA))
        step = folders.insertEntries(listOf(FolderEntry(folderId = f, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", sourceId = paper, at = at, plan = FolderBill.write(i)))).single()
        card(amount = "150.00", number = "LL-205", noted = false, reminder = remId, payee = "Lantern Law")
        assertEquals(listOf(ActionKind.FOLDER_STEP), kinds())
        assertEquals(1, morning().size)
        assertEquals(emptySet<Long>(), BillPaid.quiet(db))
        val undo = BillPaid.tell(ctx, note())
        assertNotNull(undo)
        assertEquals(false, case().open)
        assertEquals(true, closed())
        assertEquals(0, rows().size)
        assertEquals(setOf(remId), BillPaid.quiet(db))
        undo!!()
        assertEquals(true, case().open)
        assertEquals(false, closed())
        assertEquals(1, rows().size)
        assertEquals(emptySet<Long>(), BillPaid.quiet(db))
        db.dao().update(note().copy(bill = note().bill.copy(currency = "USD")).on(db.dao().message(card)!!))
        assertEquals(BillPaid.Say.unknown, BillPaid.shelf(ctx).of(note()).say)
    }
    @Test fun unstatedAndMismatchedShareBlockTellAndSuppressFullSumRows() = runBlocking {
        for (i in listOf(
            FolderBill.Info("Lantern Law", "1840.00", "EUR", "$today", reference = "LL-409", number = "LL-409", totalAmount = "1840.00", insurerInvolved = true, shareStated = false),
            FolderBill.Info("Lantern Law", "1840.00", "EUR", "$today", reference = "LL-411", number = "LL-411", totalAmount = "1840.00", ownerShare = "150.00", ownerShareCurrency = "USD", insurerInvolved = true, shareStated = true),
        )) {
            val at = System.currentTimeMillis() - 86_400_000
            val remindAt = today.plusDays(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            val remId = Reminders.add(ctx, PlainReminder(text = "A bill is due", at = remindAt))
            f = folders.insert(Folder(name = "Your bills", state = Folder.KEPT, kind = Folder.BILLS, createdAt = at, checkedAt = at, seenAt = at))
            paper = folders.insertMail(FolderMail(folderId = f, account = "", box = "", uid = 0, sender = "", subject = "Lantern Law", at = at, text = "Bill", place = FolderMail.IN, readAt = at, paper = FolderMail.CAMERA))
            step = folders.insertEntries(listOf(FolderEntry(folderId = f, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", sourceId = paper, at = at, plan = FolderBill.write(i)))).single()
            card(amount = "1840.00", number = i.number, noted = true, reminder = remId)
            assertNull(BillPaid.tell(ctx, note()))
            assertTrue(case().open)
            assertEquals(emptyList<ActionRow>(), rows())
            assertEquals(emptyList<String>(), morning())
            assertEquals(setOf(remId), BillPaid.quiet(db))
            tidy()
        }
    }
}
