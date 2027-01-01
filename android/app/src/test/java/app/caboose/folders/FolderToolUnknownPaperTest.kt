package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** An unmatched paper name falling back to an earlier chat picture uses a neutral label. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FolderToolUnknownPaperTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()

    @After fun clean() = runBlocking {
        FolderDesk.idle()
        FolderDesk.workFor = null
        FolderDesk.dao(ctx).clear()
    }

    @Test fun earlierChatPictureDoesNotTakeUnknownPaperName() = runBlocking {
        val db = AppDb.get(ctx); val fdao = FolderDesk.dao(ctx); val now = 1_799_661_600_000L
        val fid = fdao.insert(Folder(name = "Visit of Tom", state = Folder.KEPT, createdAt = now, checkedAt = now, said = Folder.NONE))
        val chat = "visit-paper-${System.nanoTime()}"
        db.dao().upsert(Conversation(chat, "Tom", now, now, folder = fid))
        val img = File(ctx.filesDir, "media").apply { mkdirs() }.resolve("pass-${System.nanoTime()}.png")
        try {
            img.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 0, 0, 0, 0))
            db.dao().insert(Message(conversationId = chat, role = "user", content = "Tom's pass", kind = "image", mediaPath = img.absolutePath, createdAt = now))
            db.dao().insert(Message(conversationId = chat, role = "user", content = "Put the contract in", createdAt = now + 1))
            FolderDesk.workFor = { FolderWork(fdao, { emptyList() }, { FolderModel(8_000) { _, _ -> """{"entries":[]}""" } }, { now }) }
            val args = buildJsonObject { put("action", "add"); put("name", "Visit of Tom"); put("paper", "the contract") }
            val reply = FolderTool.def.run(args, ToolEnv(ctx, db, Prefs.get(ctx), show = {}, chat = chat))
            assertTrue(reply, reply.contains("Picture from this chat"))
            assertEquals(listOf("Picture from this chat"), fdao.mailsOnce(fid).map { it.subject })
        } finally {
            img.delete()
            db.dao().deleteMessages(chat)
            db.dao().deleteConversation(chat)
        }
    }
}
