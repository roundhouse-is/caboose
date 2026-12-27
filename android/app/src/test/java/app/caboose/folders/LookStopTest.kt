package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.mail.Full
import app.caboose.mail.Header
import app.caboose.mail.Linked
import app.caboose.mail.MailAccount
import app.caboose.mail.MailBackend
import app.caboose.mail.MailFile
import app.caboose.mail.MailHub
import app.caboose.mail.MailRoute
import app.caboose.net.RhException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** A look that stopped is taken up again by the app, and only what the app cannot help with is asked of the person. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LookStopTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = FolderDesk.dao(ctx)
    private val today = LocalDate.now()
    private var away = false; private var second = ""; private val awayToo = HashSet<String>(); private var searches = 0; private var trouble: String? = null; private var server: Exception? = null

    private inner class Box(private val id: String) : MailBackend {
        override val own = "lena@mail.example"
        override fun list(folder: String, criteria: String, limit: Int): List<Full> { searches++; if (away || id in awayToo) throw java.io.IOException("away"); return emptyList() }
        override fun get(folder: String, uid: Long): Full? = null
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = error("no file")
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) {}
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    @Before fun set(): Unit = runBlocking {
        TestKeyStore.install(); clean()
        MailHub.accounts(ctx).save(MailAccount(address = "lena@mail.example", imapHost = "imap.mail.example", smtpHost = "smtp.mail.example", secret = "x"), "", 1L)
            .also { c -> c.store.update { it.copy(read = true) } }
        MailHub.linkFor = { c -> val gmail = c.id != second; Linked(c.id, if (gmail) "lena@mail.example" else "mara@post.example", c.store, trouble) { Box(c.id) }.also { it.provider = if (gmail) "Gmail" else "Outlook" } }
        FolderDesk.workFor = { FolderWork(FolderDesk.dao(it), { MailHub.linkedAll(it) }, { FolderModel(8_000) { _, _ -> throw server ?: java.io.IOException("away") } }) }
    }
    @After fun clean(): Unit = runBlocking {
        FolderDesk.idle(); FolderDesk.workFor = null; MailHub.linkFor = null; dao.clear()
        MailHub.accounts(ctx).let { a -> a.all.toList().forEach { a.remove(it.id) } }
    }

    private suspend fun folder(said: String = Folder.NONE): Long {
        val at = System.currentTimeMillis() - 5 * DAY
        val id = dao.insert(Folder(name = "Garden fence", state = Folder.KEPT, createdAt = at, checkedAt = at, seenAt = at, said = said))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", who = "them", words = "Send the quote", quote = "We send the quote", source = FolderEntry.ADDED, sourceId = 0, at = at)))
        return id
    }
    private suspend fun stop(id: Long) = FolderTold.of(dao.one(id)!!).stop
    private suspend fun item(id: Long) = app.caboose.ui.folderItemOf(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id), today, boxes = FolderDesk.boxes(ctx))
    private suspend fun row(id: Long) = FolderShelfRules.stands(item(id), today.toString(), short = false)
    private suspend fun faults(vararg id: Long) = FolderShelfRules.faults(id.map { item(it) }, today.toString()).map { it.words }
    private suspend fun rank(id: Long) = FolderShelfRules.rank(item(id), today.toString())
    /** As if the tries had been [days] earlier. */
    private suspend fun age(id: Long, days: Int) { val t = FolderTold.of(dao.one(id)!!); dao.setTold(id, FolderTold.write(t.copy(stop = t.stop!!.copy(first = t.stop!!.first - days * DAY, last = t.stop!!.last - days * DAY, counted = t.stop!!.counted - days * DAY)))) }

    @Test fun aMailboxThatIsAwayIsTriedAgainUntilItAnswers() = runBlocking {
        val id = folder(); away = true
        FolderDesk.look(ctx, id, now = true).join()
        assertEquals("Their turn. Still looking for new mails", row(id)); assertNull("it wants nothing", rank(id))
        val once = searches
        FolderWatch.goOn(ctx); assertEquals("not again within a minute", once, searches)
        age(id, 1); FolderWatch.goOn(ctx); age(id, 1); FolderWatch.goOn(ctx)
        assertEquals(3, stop(id)!!.tries); assertNull("the folder is not lifted", rank(id)); assertEquals(1, faults(id).size)
        assertEquals("Your mailbox has not answered since ${FolderShelfRulesDay.of(today.minusDays(2), today)}. See Connections.", row(id))
        away = false; age(id, 1); FolderWatch.goOn(ctx)
        assertNull(stop(id)); assertEquals("Their turn", row(id))
    }

    @Test fun ofSeveralMailboxesTheOneThatIsAwayIsNamed() = runBlocking {
        second = MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = "imap.post.example", smtpHost = "smtp.post.example", secret = "x"), "", 1L).also { c -> c.store.update { it.copy(read = true) } }.id
        val id = folder(); awayToo += second; val since = FolderShelfRulesDay.of(today.minusDays(2), today)
        FolderDesk.look(ctx, id, now = true).join(); age(id, 1); FolderWatch.goOn(ctx); age(id, 1); FolderWatch.goOn(ctx)
        assertEquals(listOf(second), stop(id)!!.boxes)
        assertEquals("Outlook has not answered since $since. See Connections.", row(id)); assertEquals(listOf("Outlook has not answered since $since."), faults(id))
        MailHub.accounts(ctx).remove(second)
        assertEquals("one that was taken away wants nothing", emptyList<String>(), faults(id))
        awayToo.clear(); age(id, 1); FolderWatch.goOn(ctx); assertNull(stop(id))
    }

    @Test fun aSignInIsAskedForWithoutALookAndTheLookFollowsIt() = runBlocking {
        val id = folder(); trouble = MailRoute.NEEDS_SIGN_IN
        FolderWatch.goOn(ctx)
        assertEquals("Gmail needs you to sign in again.", row(id)); assertNull(rank(id)); assertEquals("nothing is tried", 0, searches)
        assertEquals(listOf("Gmail needs you to sign in again."), faults(id))
        trouble = null; assertEquals("signed in, not looked yet", emptyList<String>(), faults(id)); assertEquals("Their turn. Still looking for new mails", row(id))
        FolderWatch.goOn(ctx)
        assertNull(stop(id)); assertEquals("Their turn", row(id))
    }

    @Test fun aServerThatIsBackIsAskedAtOnceAndARefusedKeyIsSaid() = runBlocking {
        val id = folder(said = "")
        FolderDesk.rest(ctx, id).join()
        assertEquals("Their turn. Still reading", row(id))
        server = RhException("No.", 401); FolderWatch.goOn(ctx, back = true)
        assertEquals("Your server refused the key. See Settings.", row(id)); assertNull(rank(id)); assertEquals(listOf("Your server refused the key."), faults(id))
    }

    @Test fun oneFolderIsTriedForAllThatWaitForTheSame(): Unit = runBlocking {
        var asked = 0; val ids = List(30) { folder(said = "") }
        FolderDesk.workFor = { FolderWork(FolderDesk.dao(it), { MailHub.linkedAll(it) }, { FolderModel(8_000) { _, _ -> asked++; throw server ?: java.io.IOException("away") } }) }
        server = RhException("No.", 401); val old = System.currentTimeMillis() - DAY
        ids.forEach { dao.setTold(it, FolderTold.write(FolderTold(stop = LookStop(LookStop.KEY, "", 1, old, old)))) }
        FolderDesk.rest(ctx, ids[0]).join(); val one = asked; asked = 0; searches = 0; age(ids[0], 2)
        FolderWatch.goOn(ctx)
        assertEquals("a start of the app asks the server for one folder", one, asked); assertEquals(1, searches)
        assertEquals("the others know it", 30, ids.count { stop(it)!!.last > old + DAY / 2 })
        assertEquals(1, faults(*ids.toLongArray()).size)
        asked = 0; FolderWatch.goOn(ctx); assertEquals("not again within a minute", 0, asked)
        // Those that stopped for another reason need the server as well.
        ids.forEachIndexed { i, it -> dao.setTold(it, FolderTold.write(FolderTold(stop = LookStop(if (i == 0) LookStop.KEY else LookStop.MAIL, "", 1, old, old + i)))) }
        asked = 0; FolderWatch.goOn(ctx); assertEquals("a refused key ends the round", one, asked)
        // A mailbox that does not answer costs one search too.
        away = true; ids.forEach { dao.setSaid(it, Folder.NONE); dao.setTold(it, FolderTold.write(FolderTold(stop = LookStop(LookStop.MAIL, "", 1, old, old)))) }
        searches = 0; FolderWatch.goOn(ctx); assertEquals(1, searches)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun aNetworkThatComesAndGoesCostsOneMoreRun() = kotlinx.coroutines.test.runTest {
        val runs = ArrayList<Pair<Long, Boolean>>(); val scope = this
        val once = OnceIn(60_000, { scope.testScheduler.currentTime }) { back -> runs += scope.testScheduler.currentTime to back; kotlinx.coroutines.delay(1_000) }
        repeat(20) { i -> launch { once.ask(back = i == 7) }; kotlinx.coroutines.delay(3_000) }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(0L to false, 60_000L to true), runs)
        once.ask(false); assertEquals(120_000L, runs.last().first)
    }

    private companion object { const val DAY = 86_400_000L }
}

private object FolderShelfRulesDay {
    fun of(d: LocalDate, now: LocalDate): String = d.format(java.time.format.DateTimeFormatter.ofPattern(if (d.year == now.year) "d MMM" else "d MMM yyyy", java.util.Locale.ENGLISH))
}
