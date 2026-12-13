package app.caboose.ui

import app.caboose.docs.DocText
import app.caboose.docs.Reading
import app.caboose.turns.Turn
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class FileDeskTest {
    private val desk = FileDesk()
    private val file = listOf(Attachment.Doc("lease.pdf", DocText.ofLines("short")))
    private fun read(home: Turn, name: String = "lease.pdf", job: Job = Job()) = desk.add(home, Reading(name)) { job }
    /** What the chat does when a file is read while [open] is on the screen. */
    private fun ready(id: Long, open: Turn) { val home = desk.done(id)!!; if (!FileDesk.same(home, open)) desk.keep(home, file) }

    @Test fun aFileStaysWithTheChatItWasAddedTo() {
        val a = Turn(chat = "a"); val b = Turn(chat = "b"); val id = read(a)
        desk.page(id, Reading("lease.pdf", 3, 14))
        assertEquals(3, desk.line(a)?.page); assertNull("another chat waits for nothing", desk.line(b))
        ready(id, open = b)
        assertTrue(desk.take(b).isEmpty())
        // Opened again, a saved chat has a new turn.
        val again = Turn(chat = "a")
        assertNull(desk.line(again)); assertEquals(file, desk.take(again)); assertTrue("only once", desk.take(again).isEmpty())
    }

    @Test fun aChatThatHasNotBegunIsFoundAgain() {
        val id = read(Turn()); ready(id, open = Turn(chat = "b"))
        assertTrue(desk.take(Turn(chat = "b")).isEmpty()); assertTrue("a temporary chat is another one", desk.take(Turn(temporary = true)).isEmpty())
        assertEquals(file, desk.take(Turn()))
    }

    @Test fun aTemporaryChatTakesItsFilesWithIt() {
        val t = Turn(temporary = true); ready(read(t), open = Turn())
        assertTrue(desk.take(Turn()).isEmpty()); assertTrue(desk.take(Turn(temporary = true)).isEmpty()); assertTrue(desk.take(t).isEmpty())
    }

    @Test fun aChatThatBecomesTemporaryKeepsWhatItWasReading() {
        val was = Turn(); val now = Turn(temporary = true); val id = read(was)
        desk.move(was, now)
        assertNotNull(desk.line(now)); assertNull(desk.line(Turn())); assertSame(now, desk.done(id))
    }

    @Test fun stopEndsOnlyTheReadingOfThisChat() {
        val a = Turn(chat = "a"); val b = Turn(chat = "b"); val ja = Job(); val jb = Job()
        val ia = read(a, "a.pdf", ja); val ib = read(b, "b.pdf", jb)
        desk.stop(a)
        assertTrue(ja.isCancelled); assertFalse(jb.isCancelled); assertNull(desk.done(ia)); assertEquals("b.pdf", desk.line(b)?.name); assertSame(b, desk.done(ib))
    }
}
