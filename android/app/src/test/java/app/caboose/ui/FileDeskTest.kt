package app.caboose.ui

import app.caboose.docs.Reading
import app.caboose.turns.Turn
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class FileDeskTest {
    private val desk = FileDesk()
    private fun read(home: Turn, name: String = "lease.pdf", job: Job = Job()) = desk.add(home, Reading(name)) { job }

    @Test fun aFileStaysWithTheChatItWasAddedTo() {
        val a = Turn(chat = "a"); val b = Turn(chat = "b"); val id = read(a)
        desk.page(id, Reading("lease.pdf", 3, 14))
        assertEquals(3, desk.line(a)?.page); assertNull("another chat waits for nothing", desk.line(b))
        // Opened again, a saved chat has a new turn.
        assertNotNull(desk.line(Turn(chat = "a"))); assertSame(a, desk.done(id)); assertNull(desk.line(a))
    }

    @Test fun filesThatWaitKeepTheirPlaceInTheMessage() {
        val a = Turn(chat = "a"); val first = read(a, "scan.pdf"); read(a); read(Turn(chat = "b"))
        assertEquals(2, desk.waiting(a)); assertEquals(1, desk.others(first))
        desk.done(first); assertEquals(0, desk.others(first)); assertEquals(1, desk.waiting(a))
    }

    @Test fun aChatThatHasNotBegunIsFoundAgain() {
        read(Turn())
        assertNull(desk.line(Turn(chat = "b"))); assertNull("a temporary chat is another one", desk.line(Turn(temporary = true))); assertNotNull(desk.line(Turn()))
    }

    @Test fun aTemporaryChatTakesItsFilesWithIt() {
        val t = Turn(temporary = true); read(t)
        assertNull(desk.line(Turn())); assertNull(desk.line(Turn(temporary = true))); assertNotNull(desk.line(t))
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
