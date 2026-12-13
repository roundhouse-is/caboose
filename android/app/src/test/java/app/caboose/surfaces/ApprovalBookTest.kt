package app.caboose.surfaces

import app.caboose.agent.Answer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalBookTest {
    @Test fun allowOnceResumesTheRun() = runBlocking {
        val b = ApprovalBook()
        val (id, d) = b.open()
        assertTrue(b.resolve(id, true))
        assertEquals(Answer.Yes, b.await(id, d, 1_000))
    }

    @Test fun notNowSkipsIt() = runBlocking {
        val b = ApprovalBook()
        val (id, d) = b.open()
        b.resolve(id, false)
        assertEquals(Answer.No, b.await(id, d, 1_000))
    }

    @Test fun silenceIsNeitherYesNorNo() = runBlocking {
        val b = ApprovalBook()
        val (id, d) = b.open()
        assertEquals(Answer.Late, b.await(id, d, 20))
        assertFalse("a late tap finds nothing waiting", b.resolve(id, true))
    }

    @Test fun onlyARefusalIsCalledOne() {
        assertEquals("You said no.", Answer.No.line)
        listOf(Answer.Late, Answer.Unseen, Answer.CannotAsk).forEach {
            assertFalse(it.line.contains("You said")); assertFalse(it.told.contains("declined")); assertTrue(it.told.contains("did not refuse"))
        }
    }

    @Test fun eachRequestHasItsOwnId() {
        val b = ApprovalBook()
        val (a, _) = b.open(); val (c, _) = b.open()
        assertEquals(false, a == c)
        assertFalse(b.resolve(99, true))
    }

    @Test fun theNotificationLeadsWithWhatWouldHappen() {
        assertEquals("Read page on Notes" to listOf("Needs your OK", "Id: 4"), Approvals.lines("Read page on Notes\nId: 4"))
        assertEquals("Set an alarm for 7:30" to listOf("Needs your OK"), Approvals.lines("Set an alarm for 7:30"))
    }
}
