package app.caboose.folders

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderLockTest {
    @Test fun lockedAsksOnOpenAndAgainAfterFiveMinutesAway() {
        assertFalse(FolderLock.required(false, 0, 0, 1_000))
        assertTrue(FolderLock.required(true, 0, 0, 1_000))
        assertFalse("just unlocked", FolderLock.required(true, 1_000, 0, 1_000))
        assertFalse("away four minutes", FolderLock.required(true, 1_000, 2_000, 2_000 + FolderLock.AWAY_MS - 1))
        assertTrue("away five minutes", FolderLock.required(true, 1_000, 2_000, 2_000 + FolderLock.AWAY_MS))
    }
}
