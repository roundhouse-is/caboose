package app.caboose.folders

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The folder worker starts a pass when the network comes back, and only for a folder that waited for it. */
class FolderWorkerTest {
    @Test fun networkBackStartsAPass() {
        val failed = ReadRetry.TryState(ReadCause.NO_INTERNET, failures = 2, lastFailedAt = 1_000)
        assertFalse("no timed try without a network", ReadRetry.due(failed, now = 1_000_000_000, opening = true))
        assertTrue("the network starts it at once", ReadRetry.due(failed, now = 1_000_000_000, opening = true, networkBack = true))
        assertTrue(FolderWorker.startsOnNetworkBack(ReadCause.NO_INTERNET, connected = true))
        assertFalse(FolderWorker.startsOnNetworkBack(ReadCause.NO_INTERNET, connected = false))
        assertFalse(FolderWorker.startsOnNetworkBack(ReadCause.SLOW, connected = true))
    }
}
