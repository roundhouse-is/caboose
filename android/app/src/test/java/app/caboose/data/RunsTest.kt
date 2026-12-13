package app.caboose.data

import app.caboose.ui.runLine
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneOffset

class RunsTest {
    private fun auto(id: Long, lastRun: Long = 0, status: String = "ok", result: String = "fine") =
        Automation(id, "Brief $id", "p", "daily", 7, 30, lastRun = lastRun, lastStatus = status, lastResult = result)
    private fun doc(autos: List<Automation>, runs: List<AutomationRun> = emptyList(), chats: List<String> = emptyList()) = BackupDoc(
        createdAt = 1, conversations = chats.map { Conversation(it, "t", 1, 1) }, messages = emptyList(), memories = emptyList(), automations = autos, servers = emptyList(),
        chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "",
        toolOn = emptyMap(), toolPerm = emptyMap(), runs = runs,
    )
    private fun trip(d: BackupDoc) = BackupFiles.open(BackupFiles.pack(d, BackupCodec.headerOf(d, 0, 0, true, false), emptyList(), null), null).doc

    @Test fun runsTravelInABackup() {
        val r = listOf(AutomationRun(4, 1, 100, "ok", "done", "auto-1-100"), AutomationRun(5, 1, 200, "fault", "No connection"))
        assertEquals(r, RunHistory.restored(trip(doc(listOf(auto(1, 200)), r))))
    }

    @Test fun aBackupFromBeforeRunsWereKeptRestoresEachLastRun() {
        // The document as an older version wrote it: no "runs" at all.
        val json = kotlinx.serialization.json.Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val d = doc(listOf(auto(1, 100), auto(2), auto(3, 300, "fault", "No connection")), chats = listOf("auto-1-100"))
        val old = json.encodeToString(BackupDoc.serializer(), d).replace(",\"runs\":[]", "")
        assertFalse("runs" in old)
        val back = RunHistory.restored(json.decodeFromString(BackupDoc.serializer(), old))
        assertEquals(listOf(AutomationRun(0, 1, 100, "ok", "fine", "auto-1-100"), AutomationRun(0, 3, 300, "fault", "No connection")), back)
    }

    @Test fun aRestoreKeepsTheNewestTwentyAndNothingWithoutASchedule() {
        val r = (1..25L).map { AutomationRun(it, 1, it * 10, "ok", "r$it") } + AutomationRun(99, 7, 5, "ok", "of a schedule that is not in the file")
        val back = RunHistory.restored(doc(listOf(auto(1)), r))
        assertEquals((6..25L).toList(), back.map { it.id })
    }

    @Test fun aRunSaysWhenAndHowItEnded() {
        val at = 1_765_524_600_000 // 2025-12-12 07:30 UTC
        assertEquals("Fri 12 Dec 07:30 · done", runLine(AutomationRun(1, 1, at, "ok", ""), ZoneOffset.UTC))
        assertEquals("Fri 12 Dec 07:30 · failed", runLine(AutomationRun(1, 1, at, "fault", ""), ZoneOffset.UTC))
    }
}
