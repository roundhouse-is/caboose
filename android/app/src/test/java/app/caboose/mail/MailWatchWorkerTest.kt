package app.caboose.mail

import androidx.work.ListenableWorker.Result
import app.caboose.work.Reach
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MailWatchWorkerTest {
    @Test fun aPassThatCannotConnectIsMadeAgain() = runTest {
        var n = 0
        assertEquals(Result.success(), MailWatchWorker.after(0) { ++n == 3 }); assertEquals("the network opens a moment later", 3, n)
        assertEquals(Result.retry(), MailWatchWorker.after(0) { false })
        assertEquals("and not for ever", Result.success(), MailWatchWorker.after(Reach.TRIES) { false })
    }
}
