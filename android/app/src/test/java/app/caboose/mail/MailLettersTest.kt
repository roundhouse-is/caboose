package app.caboose.mail

import androidx.test.core.app.ApplicationProvider
import app.caboose.folders.FolderModel
import app.caboose.folders.FolderWork
import app.caboose.folders.Folder
import app.caboose.data.AppDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Letters outside ASCII on their way to a mail server that keeps to the rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MailLettersTest {
    private val acct = MailAccount(address = "me@example.test", imapHost = "imap.example.test", smtpHost = "smtp.example.test", secret = "app-password", provider = "Gmail")
    private val server = StrictImap((listOf("Hello") + WORDS.map { "Bei $it" } + "He said \"SINCE 2020 it is c:\\temp\"").mapIndexed { i, s -> i + 1L to s }.toMap())
    private fun core(id: String = "1", s: StrictImap = server) = MailCore(MailAuthStore(MapKv(), PlainBox()), MailStore(MapKv()), MailSecrets(), id, connect = s::client).also { it.connect(acct.copy(address = "box$id@example.test")) }
    private fun find(c: MailCore, criteria: String) = MailHub.backend(c).list("inbox", criteria, 20).map { it.header.uid }.sorted()

    @Test fun eachWordFindsItsMail() {
        val c = core()
        WORDS.forEachIndexed { i, w ->
            assertEquals(w, listOf(i + 2L), find(c, ImapSearch.build(text = w, after = "2026-12-01")))
            assertEquals("CHARSET UTF-8 TEXT <$w> SINCE 01-Dec-2026", server.searches.last())
        }
        assertEquals("one letter in two parts", listOf(2L), find(c, ImapSearch.build(text = "Mu\u0308ller")))
        assertEquals(listOf(2L, 3L), find(c, ImapSearch.any(listOf("Müller", "Café"), "2026-12-01")))
        val all = WORDS.map { ImapSearch.build(text = it, after = "2026-12-01") } + ImapSearch.build(text = "Hello", after = "2026-12-01")
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), find(c, ImapSearch.orCriteria(all)))
        assertEquals("a number of a mail with other letters", emptyList<Long>(), find(c, ImapSearch.byId("<ü@x.example>")))
    }

    @Test fun aQuoteABackslashAndALineBreakStayWords() {
        val c = core()
        val odd = listOf("\"SINCE 2020", "c:\\temp\"", "said \"SINCE 2020 it is")
        for (w in odd) assertEquals(w, listOf(7L), find(c, ImapSearch.build(text = w)))
        assertEquals("the days are taken out of the terms, not out of the words", listOf(2L, 7L), find(c, ImapSearch.orCriteria(odd.map { ImapSearch.build(text = it, after = "2026-12-01") } + ImapSearch.build(text = "Müller", after = "2026-12-01"))))
        assertEquals("nothing is added", emptyList<Long>(), find(c, ImapSearch.build(text = "x\" ALL\r\nA9 LOGOUT")))
        assertEquals(emptyList<Long>(), find(c, ImapSearch.build(text = "ü\" ALL\r\nA9 LOGOUT")))
    }

    @Test fun aNameAndAPasswordWithLettersGetIn() {
        ImapClient(server.wire()).also { it.greeting() }.login("jörg@example.test", "geheim ü\"\\")
        assertEquals("jörg@example.test" to "geheim ü\"\\", server.login)
    }

    @Test fun aFolderIsOpenedByTheNameTheServerKnows() {
        fun opened(line: String): String { server.folders = listOf("* LIST (\\HasNoChildren) \"/\" \"INBOX\"", line); server.client(acct).let { it.examine(it.special("\\All", "INBOX")) }; return server.opened.last() }
        assertEquals("Entw&APw-rfe", opened("* LIST (\\All) \"/\" \"Entw&APw-rfe\""))
        assertEquals("a server that sends the letters as they are", "Entw&APw-rfe", opened("* LIST (\\All) \"/\" \"" + String("Entwürfe".toByteArray(), Charsets.ISO_8859_1) + "\""))
        assertEquals("a \"b\" \\c", opened("* LIST (\\All) \"/\" \"a \\\"b\\\" \\\\c\""))
        assertEquals("R&-D &ZeVnLIqe-", ImapLine.folder("R&D 日本語")); assertEquals("&2D3c5g-", ImapLine.folder("📦"))
        assertEquals("Gelesen", ImapClient(ScriptedWire("* LIST (\\All) \"/\" {7}\r\nGelesen\r\nA1 OK done\r\n")).special("\\All", "INBOX"))
    }

    @Test fun aServerThatDoesNotKnowTheLettersSaysSo() {
        val c = core(); server.utf8 = false
        val e = assertThrows(MailException::class.java) { find(c, ImapSearch.build(text = "Müller")) }
        assertEquals(Fault.NoSearch, e.fault); assertEquals("This mailbox cannot search for words with letters such as ü or é.", e.message)
        assertTrue("never without the charset", server.searches.none { "<" in it && "CHARSET" !in it })
        MailWatch.fail(ApplicationProvider.getApplicationContext(), c, e, 5); assertEquals(MailState.Connected, c.state()); assertTrue(c.ready())
        for (no in listOf("BAD Could not parse command", "NO nein", "NO [CANNOT] x")) {
            server.no["SEARCH"] = no
            assertEquals(no, "The mail search did not work.", assertThrows(MailException::class.java) { find(c, ImapSearch.build(text = "Müller")) }.message)
        }
        server.no["SEARCH"] = "NO [LIMIT] slow"; assertEquals(Fault.Slow, assertThrows(MailException::class.java) { find(c, "ALL") }.fault)
        assertEquals(0, c.store.value.refusals)
    }

    /** The report of the owner: a folder whose name has an accent. From the folder to its mails. */
    @Test fun aFolderIsLookedForByItsNameWithAnAccent(): Unit = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build(); val dao = db.folders()
        val other = StrictImap(); val boxes = listOf(core("1"), core("2", other)); val now = 1_797_000_000_000L
        val work = FolderWork(dao, { boxes.map(MailHub::linked) }, { FolderModel(5_000) { _, _ -> error("not asked") } }, clock = { now })
        val id = dao.insert(Folder(name = "Café", state = Folder.KEPT, createdAt = now - 86_400_000L))
        assertEquals(emptyList<String>(), work.look(id)); assertTrue(server.searches.last().startsWith("CHARSET UTF-8 TEXT <Café> SINCE")); assertEquals(now, dao.one(id)!!.checkedAt)
        other.utf8 = false
        assertEquals(listOf("box2@example.test: This mailbox cannot search for words with letters such as ü or é."), work.look(id))
        db.close()
    }
}
