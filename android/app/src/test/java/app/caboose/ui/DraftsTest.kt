package app.caboose.ui

import app.caboose.docs.DocText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DraftsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir by lazy { File(tmp.root, "drafts") }
    /** As after a restart: nothing is known but what is on the disk. */
    private fun fresh() = Drafts(dir) { null }
    private fun Drafts.keep(chat: String?, d: Draft) = runBlocking { put(chat, d)?.join() }
    private val lease = Attachment.Doc("lease.pdf", DocText(DocText.PAGE, listOf("Rent 420", "Signed"), 14))

    @Test fun eachChatHasItsOwnAfterARestart() {
        fresh().run { keep(null, Draft("half a letter")); keep("a", Draft("a red train", "Image")); keep("b", Draft(files = listOf(lease))) }
        val d = fresh()
        assertEquals(Draft("half a letter"), d.of(null)); assertEquals(Draft("a red train", "Image"), d.of("a")); assertTrue(d.of("c").empty)
        val doc = d.of("b").files.single() as Attachment.Doc
        assertEquals("lease.pdf", doc.name); assertEquals(lease.id, doc.id); assertEquals(lease.text.pages, doc.text.pages); assertEquals(14, doc.text.total)
    }

    @Test fun aLongPasteAndTheFileOfAScanStayToo() {
        val file = tmp.newFile("p.pdf").apply { writeText("%PDF") }; val words = "One line\n".repeat(80)
        fresh().keep("a", Draft("why?", files = listOf(Paste.card(words, emptyList()), Attachment.Doc("scan.pdf", DocText(DocText.PAGE, listOf("", "Signed"), scan = listOf(1)), pdf = file))))
        file.delete()
        val (card, scan) = fresh().of("a").files.map { it as Attachment.Doc }
        assertEquals("One line", card.name); assertTrue(card.text.pasted); assertEquals(words.trim(), Paste.text(card.text))
        assertEquals(listOf(1), scan.text.unread); assertEquals(listOf(1), scan.text.scan); assertEquals("%PDF", scan.pdf!!.readText())
        fresh().keep("a", Draft()); assertFalse(File(dir, "a").exists())
    }

    @Test fun nothingStaysOnceItIsSentOrEmptied() {
        val d = fresh(); d.keep("a", Draft("with a file", files = listOf(lease))); d.keep("a", Draft("without it"))
        assertEquals(listOf("draft.json"), File(dir, "a").list()!!.toList())
        d.keep("a", Draft("  ")); assertFalse(File(dir, "a").exists()); assertTrue(fresh().of("a").empty)
    }

    @Test fun aChatThatIsGoneTakesItsDraftAlong() = runBlocking {
        fresh().run { keep(null, Draft("new")); keep("a", Draft("a")); keep("b", Draft("b")) }
        Drafts.sweep(dir) { it == "a" }.join()
        assertEquals(setOf("new", "a"), dir.list()!!.toSet())
    }
}
