package app.caboose.surfaces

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
        assertTrue(b.await(id, d, 1_000))
    }

    @Test fun notNowSkipsIt() = runBlocking {
        val b = ApprovalBook()
        val (id, d) = b.open()
        b.resolve(id, false)
        assertFalse(b.await(id, d, 1_000))
    }

    @Test fun silenceIsNo() = runBlocking {
        val b = ApprovalBook()
        val (id, d) = b.open()
        assertFalse(b.await(id, d, 20))
        assertFalse("a late tap finds nothing waiting", b.resolve(id, true))
    }

    @Test fun eachRequestHasItsOwnId() {
        val b = ApprovalBook()
        val (a, _) = b.open(); val (c, _) = b.open()
        assertEquals(false, a == c)
        assertFalse(b.resolve(99, true))
    }
}
