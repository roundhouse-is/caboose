package app.caboose.data

import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What goes when a chat goes, and what must not. */
class ChatFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var media: File
    private val day = 86_400_000L
    @Before fun folder() { media = tmp.newFolder("media") }

    private fun file(name: String, age: Long = 0) = File(media, name).apply { writeText("x"); setLastModified(10 * day - age) }
    private fun msg(conv: String, kind: String = "image", path: String? = null, tiles: String? = null) =
        Message(conversationId = conv, role = "assistant", content = "", createdAt = 1, kind = kind, mediaPath = path, tiles = tiles)

    @Test fun picturesTakesAndClipsAreFilesButTagsAreNot() {
        val takes = Tiles.encode(listOf(Tile(Tile.READY, "/m/a.png"), Tile(Tile.FAILED, why = "no"), Tile(Tile.READY, "/m/b.png")))
        assertEquals(listOf("/m/a.png", "/m/b.png"), ChatFiles.of(msg("c", tiles = takes)))
        assertEquals(listOf("/m/up.jpg"), ChatFiles.of(msg("c", path = "/m/up.jpg")))
        assertEquals(listOf("/a/clip.wav"), ChatFiles.of(msg("c", "audio", "/a/clip.wav")))
        assertTrue(ChatFiles.of(msg("c", "text", "mode:image:2")).isEmpty()); assertTrue(ChatFiles.of(msg("c", "audio", "failed")).isEmpty())
    }

    @Test fun aFileSomethingElseUsesStays() {
        val own = file("own.png"); val shared = file("shared.png"); val library = file("library.pdf"); val waiting = file("waiting.jpg")
        val used = ChatFiles.used(listOf(msg("other", path = shared.path)),
            listOf(QueuedMessage(conversationId = "other", content = "", photos = waiting.path, typedAt = 1)),
            listOf(StoredFile(path = library.path, name = "Plan", mime = "application/pdf", size = 1, createdAt = 1)))
        assertEquals(1, ChatFiles.release(listOf(own, shared, library, waiting).map { it.path }, listOf(media), used))
        assertFalse(own.exists()); assertTrue(shared.exists() && library.exists() && waiting.exists())
    }

    @Test fun aRestoredFileIsKnownByItsNameWhateverTheFolder() {
        val f = file("img_1.png", age = 5 * day)
        assertTrue(ChatFiles.orphans(media, ChatFiles.used(listOf(msg("c", path = "/data/user/10/app/files/media/img_1.png")), emptyList(), emptyList()), 10 * day).isEmpty())
        assertTrue(f.exists())
    }

    @Test fun nothingOutsideTheMediaFoldersIsEverDeleted() {
        val mine = tmp.newFile("photo.jpg")
        assertEquals(0, ChatFiles.release(listOf(mine.path), listOf(media), emptySet())); assertTrue(mine.exists())
    }

    @Test fun onlyOldFilesWithoutARowAreOrphans() {
        file("new.png", age = 1_000); val old = file("old.png", age = 2 * day); file("used.png", age = 2 * day)
        File(media, "sub").mkdir()
        assertEquals(listOf(old), ChatFiles.orphans(media, setOf("used.png"), 10 * day))
    }

    @Test fun aBackupCarriesNothingOfADeletedChat() {
        val (msgs, files) = Backup.carried(listOf(Conversation("c", "Chat", 1, 1)), listOf(msg("c", path = "/m/in.png"), msg("gone", path = "/m/out.png")),
            listOf(StoredFile(path = "/m/kept.pdf", name = "Kept", mime = "", size = 1, createdAt = 1)))
        assertEquals(listOf("c"), msgs.map { it.conversationId }); assertEquals(setOf("in.png", "in.png.read", "kept.pdf", "kept.pdf.read"), files)
    }
}
