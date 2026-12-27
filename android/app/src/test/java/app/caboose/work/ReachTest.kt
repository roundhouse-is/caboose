package app.caboose.work

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReachTest {
    @Test fun aBlockedNetworkThatOpensIsWaitedFor() = runBlocking {
        var n = 0
        assertTrue(Reach.until(10, 5) { ++n == 4 }); assertEquals(4, n)
    }
    @Test fun aNetworkThatStaysShutIsGivenUpAfterTheLastTry() = runBlocking {
        var n = 0
        assertFalse(Reach.until(5, 1) { n++; false }); assertEquals(5, n)
    }
    @Test fun aScheduledRunIsTriedAgainBeforeItFails() {
        assertEquals(Reach.Start.GO, Reach.start(true, 0, false))
        assertEquals(Reach.Start.LATER, Reach.start(false, 0, false))
        assertEquals(Reach.Start.LATER, Reach.start(false, Reach.TRIES - 1, false))
        assertEquals(Reach.Start.GIVE_UP, Reach.start(false, Reach.TRIES, false))
    }
    @Test fun onlyWhatMayPassIsTriedAgain() {
        for (e in listOf(java.net.UnknownHostException(), app.caboose.net.Unreachable(null), app.caboose.net.CutOff("x"), app.caboose.net.RhException("x", 503), app.caboose.net.RhException("x", 429))) assertTrue("$e", Reach.passes(e))
        for (e in listOf(app.caboose.net.RhException("x", 401), app.caboose.net.RhException("x", 404), app.caboose.net.RhException("x"), IllegalStateException(),
            app.caboose.net.ServiceFault(app.caboose.net.ServiceFault.Why.Credit, "s", "x", 429, ""))) assertFalse("$e", Reach.passes(e))
    }
    @Test fun runNowAnswersAtOnce() = assertEquals(Reach.Start.GIVE_UP, Reach.start(false, 0, true))
}
