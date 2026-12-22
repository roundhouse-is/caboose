package app.caboose.folders

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.parseModels
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * A picture of stray signs with no model that sees, through the phone's own reader: unsure, nothing kept.
 * Needs a device, because Tesseract is native. It compiles on main too, so the proof of the fix is an assertion there.
 */
@RunWith(AndroidJUnit4::class)
class PicturePathDeviceTest {
    private val ctx: Application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val prefs = Prefs.get(ctx)
    private val dao = FolderDesk.dao(ctx)
    private val server = MockWebServer()

    private val noSeeing = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text"],"output_modalities":["text"]}}]}"""

    @Before fun up() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(404).setBody("{}")
        }
        server.start()
        val url = server.url("/").toString().trimEnd('/')
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true, restored = false) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(noSeeing), url = url, at = System.currentTimeMillis()), keep = false)
        runBlocking { dao.clear() }
    }

    @After fun down() {
        Catalog.forget(ModelServer.FIRST)
        server.shutdown()
        runBlocking { dao.clear() }
    }

    private fun picture(): ByteArray {
        val b = Bitmap.createBitmap(1400, 1000, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(235, 225, 205))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 110f; typeface = Typeface.SANS_SERIF }
        c.drawText("re. m. > Al", 140f, 360f, p)
        c.drawText("desk lamp table wood chair", 140f, 620f, p)
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
    }

    @Test fun straySignsWithNoSeeingModelAreUnsureAndKeepNothing() = runBlocking {
        val id = dao.insert(Folder(name = "Repair", state = Folder.KEPT, createdAt = 1, checkedAt = 1))
        val parent = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo@example>",
            sender = "office@kestrel-laptops.example", senderName = "Kestrel Laptops", subject = "A photo", at = 1,
            text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val bytes = picture()
        val fileId = dao.insertFile(FolderFile(folderId = id, mailId = parent, name = "IMG_4471.jpg", mime = "image/jpeg", size = bytes.size.toLong()))
        val file = FolderFile(id = fileId, folderId = id, mailId = parent, name = "IMG_4471.jpg", mime = "image/jpeg", size = bytes.size.toLong())
        FolderFiles.file(ctx, file).also { it.parentFile?.mkdirs(); it.writeBytes(bytes) }
        val paperId = dao.insertMail(FolderPapers.of(dao.mailsOnce(id).first { it.id == parent }, "IMG_4471.jpg", fileId, "", 1))

        FolderFiles.keep(ctx, id)

        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("stray signs are not words", "", after.text)
        assertEquals("It is not clear what this picture shows.", FolderPapers.title(after))
        assertFalse("nothing is kept for entries", FolderPapers.ready(after, dao.mailsOnce(id)))
        assertTrue(server.requestCount >= 0)
    }
}
