package app.caboose.agent

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.net.parseModels
import app.caboose.scan.PictureLook
import app.caboose.scan.Reader
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File

/** Debug builds only: invented folder pictures for the picture look tests and screenshots (`seed_picture`). Returns the folder and the paper to open. */
object PictureBuild {
    private val modes = setOf("thing", "unsure", "paper", "relooked", "add", "add_see")
    private const val SEEING = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}]}"""

    fun read(intent: Intent): Pair<String, String?>? =
        intent.getStringExtra("seed_picture")?.trim()?.lowercase()?.takeIf { it in modes }
            ?.let { it to intent.getStringExtra("seed_picture_theme")?.trim()?.lowercase() }

    private fun jpeg(paper: Boolean): ByteArray {
        val b = Bitmap.createBitmap(720, 540, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(176, 132, 88))
        val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(82, 56, 36) }
        if (paper) {
            c.drawRect(110f, 50f, 610f, 490f, dark)
            c.drawRect(100f, 40f, 600f, 480f, Paint().apply { color = Color.rgb(247, 244, 234) })
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(38, 38, 44); textSize = 26f; typeface = Typeface.SANS_SERIF }
            c.drawText("Dear customer,", 140f, 110f, ink)
            c.drawText("Your claim KL-4471902 is open.", 140f, 160f, ink)
            c.drawText("An assessor will call this week.", 140f, 210f, ink)
        } else {
            // A wooden table with a chair that has a broken leg.
            c.drawRect(0f, 330f, 720f, 540f, Paint().apply { color = Color.rgb(148, 105, 66) })
            val wood = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(112, 76, 48) }
            c.drawRect(260f, 180f, 400f, 208f, wood)
            c.drawRect(260f, 180f, 278f, 400f, wood)
            c.drawRect(382f, 180f, 400f, 400f, wood)
            c.drawRect(252f, 330f, 408f, 356f, wood)
            c.drawLine(270f, 356f, 240f, 440f, wood)
            c.drawLine(392f, 356f, 420f, 436f, wood)
            c.drawLine(360f, 360f, 340f, 380f, Paint().apply { color = Color.rgb(60, 40, 26); strokeWidth = 6f })
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    fun apply(ctx: Context, mode: String, theme: String?): Pair<Long, Long> = runBlocking(Dispatchers.IO) {
        val prefs = Prefs.get(ctx)
        prefs.update { st ->
            val servers = if (st.servers.isEmpty()) listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")) else st.servers
            val jobs = if (mode == "add_see") st.jobs + (ModelJob.Chat to JobPick("", "chat-a")) else st.jobs
            st.copy(servers = servers, jobs = jobs, onboarded = true, theme = theme ?: st.theme)
        }
        if (mode == "add_see") {
            val sv = prefs.value.of(ModelJob.Chat)
            Catalog.put(sv.id, SavedList(parseModels(SEEING), url = sv.url, at = System.currentTimeMillis()), keep = false)
            // A picture that was read before found nothing at the invented address, and a server that is away reads none.
            GatewayLink.set(sv.id, Link.Ok)
        } else Catalog.forget(ModelServer.FIRST)
        val fdao = AppDb.get(ctx).folders()
        fdao.allOnce().forEach { fdao.drop(it.id) }
        FolderFiles.dir(ctx).listFiles()?.forEach(File::delete)
        val now = System.currentTimeMillis()
        val folderId = fdao.insert(Folder(name = "Repair", state = Folder.KEPT, createdAt = now - 60_000, checkedAt = now, seenAt = now, said = Folder.NONE))
        if (mode == "add" || mode == "add_see") return@runBlocking folderId to 0L
        val parentId = fdao.insertMail(FolderMail(folderId = folderId, account = "1", box = "INBOX", uid = 1, messageId = "<photo@example>",
            sender = "office@kestrel-laptops.example", senderName = "Kestrel Laptops",
            subject = if (mode == "paper") "Letter from Harbour Insurance" else "Photo of the chair",
            at = now - 3_600_000, text = "See the photo.", place = FolderMail.IN, readAt = now - 3_600_000, filesAt = now - 3_600_000))
        val parent = fdao.mailsOnce(folderId).first { it.id == parentId }
        val bytes = jpeg(mode == "paper")
        val fileId = fdao.insertFile(FolderFile(folderId = folderId, mailId = parentId, name = "IMG_4471.jpg", mime = "image/jpeg", size = bytes.size.toLong()))
        val file = FolderFile(id = fileId, folderId = folderId, mailId = parentId, name = "IMG_4471.jpg", mime = "image/jpeg", size = bytes.size.toLong())
        FolderFiles.file(ctx, file).also { it.parentFile?.mkdirs(); it.writeBytes(bytes) }
        var paper = FolderPapers.of(parent, "IMG_4471.jpg", fileId, "", now - 3_600_000)
            .copy(filesAt = now, readAt = now, reader = Reader.SERVER)
        when (mode) {
            "thing" -> paper = paper.copy(photoKind = PictureLook.THING, shows = "A chair with a broken leg on a wooden table.", lookedAt = now, readAt = now)
            "unsure" -> paper = paper.copy(photoKind = PictureLook.UNSURE, shows = "A blurry photo of a receipt or a label.", lookedAt = now, readAt = now)
            "relooked" -> paper = paper.copy(photoKind = PictureLook.THING, shows = "A chair with a broken leg on a wooden table.", text = "re. m. > Al", lookedAt = now, photoBy = PictureLook.BY_OLD, readAt = now)
            "paper" -> paper = paper.copy(photoKind = PictureLook.PAPER, title = "Claim letter from Harbour Insurance",
                text = "Dear customer,\nYour claim KL-4471902 is open.\nAn assessor will call this week.")
            else -> {}
        }
        val paperId = fdao.insertMail(paper)
        if (mode == "relooked") fdao.insertEntries(listOf(app.caboose.folders.FolderEntry(folderId = folderId, kind = "event", words = "A chair with a broken leg.", quote = "re. m. > Al", sourceId = paperId, at = now)))
        folderId to paperId
    }
}
