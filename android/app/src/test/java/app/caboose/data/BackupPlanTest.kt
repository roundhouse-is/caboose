package app.caboose.data

import org.junit.Assert.*
import org.junit.Test

class BackupPlanTest {
    private val box = object : SecretBox {
        override fun seal(plain: String) = if (plain.isEmpty()) "" else "k:$plain"
        override fun open(stored: String) = stored.removePrefix("k:")
    }
    private val placed = Settings(backupUri = "content://x", backupPass = "correct horse")
    private fun loaded(vararg disk: Pair<String, Any?>) = Prefs(FakePrefs(mapOf(*disk)), box).value

    @Test fun somebodyWhoNeverChoseGetsWeeklyOnceThereIsAPlace() {
        assertFalse(BackupPlan.runs(loaded())); assertEquals("", loaded().backupFreq)
        assertTrue(BackupPlan.runs(placed)); assertEquals("weekly", BackupPlan.every(placed)); assertTrue(placed.backupWifiOnly)
        assertEquals("Every week, on Wi-Fi and while the phone is charging.", BackupPlan.line(placed))
    }

    @Test fun aChoiceOfAnEarlierVersionStays() {
        listOf("daily", "weekly", "monthly").forEach { assertEquals(it, loaded("backupFreq" to it).backupFreq) }
        // "off" was written for everybody. It can only have been a choice where there was a place.
        listOf("backupUri" to "content://x", "backupDrive" to true, "lastBackup" to 5L).forEach { assertEquals("$it", "off", loaded("backupFreq" to "off", it).backupFreq) }
        assertEquals("", loaded("backupFreq" to "off").backupFreq)
    }

    @Test fun whatWasChosenIsKeptWhenThePlaceChanges() {
        val sp = FakePrefs(mapOf("backupFreq" to "off")); val p = Prefs(sp, box)
        p.update { it.copy(backupUri = "content://x") }; assertEquals("never chosen", "weekly", BackupPlan.every(Prefs(sp, box).value))
        p.update { it.copy(backupFreq = "off") }; p.update { it.copy(backupUri = "") }
        assertEquals("off", Prefs(sp, box).value.backupFreq)
        p.update { it.copy(backupDrive = true) }; assertFalse(BackupPlan.runs(Prefs(sp, box).value))
    }

    @Test fun aLockedBackupWithoutItsKeyIsNeverWrittenInTheClear() {
        val bare = placed.copy(backupPass = "")
        assertFalse(BackupPlan.runs(bare)); assertTrue("passphrase" in BackupPlan.trouble(bare)!!)
        assertThrows(BackupFault::class.java) { Backup.requireKey(bare.backupEncrypt, bare.backupPass) }
        assertThrows(BackupFault::class.java) { Backup.requireKey(true, null) }
        // It worked before and the key is lost: it is tried, fails and says so.
        assertTrue(BackupPlan.runs(bare.copy(lastBackup = 1)))
        assertTrue("no lock was asked for", BackupPlan.runs(bare.copy(backupEncrypt = false)))
    }

    @Test fun aFaultIsToldUntilABackupWorksOrNoneIsWanted() {
        assertNull(BackupPlan.trouble(placed))
        val bad = placed.copy(backupFailedAt = 1_796_000_000_000, backupFault = "The backup folder is not available.")
        assertEquals("Backups have failed since ${BackupPlan.day(bad.backupFailedAt)}. The backup folder is not available.", BackupPlan.trouble(bad))
        assertNull(BackupPlan.trouble(bad.copy(backupFreq = "off")))
    }

    @Test fun onlyTheOldBackupsOfThisPhoneGo() {
        val mine = listOf("caboose-1.cbk", "caboose-2.cbk", "caboose-3.cbk", "caboose-4.cbk")
        assertEquals(listOf("caboose-1.cbk"), BackupPlan.old(mine + "caboose-0.cbk" + "holiday.jpg", mine, 3))
    }
}
