package app.caboose.data

import app.caboose.folders.Folder
import app.caboose.folders.FolderCopy
import org.junit.Assert.assertEquals
import org.junit.Test

/** A health folder keeps its kind across a backup, locked as a folder's backup is. */
class HealthBackupTest {
    private fun doc(f: FolderCopy) = BackupDoc(
        createdAt = 1_700_000_000_000,
        conversations = emptyList(), messages = emptyList(), memories = emptyList(), automations = emptyList(), servers = emptyList(),
        chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "",
        toolOn = emptyMap(), toolPerm = emptyMap(), folders = f,
    )

    @Test fun healthKindSurvivesABackupAndAnOldFolderReadsAsBlank() {
        val f = Folder(id = 4, name = "Your health", state = Folder.KEPT, createdAt = 1_700_000_000_000, checkedAt = 1_700_000_000_000, kind = Folder.HEALTH)
        val d = doc(FolderCopy(listOf(f), emptyList(), emptyList()))
        val bytes = BackupFiles.pack(d, BackupCodec.headerOf(d, 0, 0, false, true), emptyList(), "a good passphrase")
        val o = BackupFiles.open(bytes, "a good passphrase").doc
        assertEquals(Folder.HEALTH, o.folders!!.folders.single().kind)
        val old = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(Folder.serializer(), """{"id":1,"name":"Old","createdAt":2}""")
        assertEquals("", old.kind)
    }
}
