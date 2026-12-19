package app.caboose.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import app.caboose.audio.AudioStore
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File

/** Debug builds only: invented page-reading states for screenshots (`seed_pages`). */
object PagesBuild {
    private const val CHART = "https://example.com/blog/lumen-3/chart.png"

    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {
        val now = System.currentTimeMillis()
        runBlocking(Dispatchers.IO) {
            val prefs = Prefs.get(ctx)
            prefs.update { s -> s.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse")), onboarded = true, theme = theme ?: "light") }
            val dao = AppDb.get(ctx).dao()
            val id = "seed-pages-$mode"
            dao.deleteMessages(id); dao.deleteConversation(id)
            when (mode) {
                "readout" -> {
                    dao.upsert(Conversation(id, "Lumen 3 news", now - 60_000L, now))
                    dao.insert(Message(conversationId = id, role = "user", content = "Read this to me example.com/blog/lumen-3", createdAt = now - 50_000L))
                    dao.insert(Message(conversationId = id, role = "assistant", content = "Playing it now.", createdAt = now - 45_000L))
                    val dir = File(ctx.cacheDir, "audio").apply { mkdirs() }
                    val wav = File(dir, "seed_pages_readout.wav")
                    wav.writeBytes(AudioStore.wav(ByteArray(8000 * 2 * 100), 8000))
                    val made = ReadOut.note(ReadOut.Source.Page("https://example.com/blog/lumen-3"), "2 charts described by your server")
                    dao.insert(Message(conversationId = id, role = "assistant", content = "Lumen 3 is here", createdAt = now - 40_000L, kind = "audio", mediaPath = wav.path, made = made))
                }
                // A scanned file of Library with its PDF kept, read by the server: it shows who read it and offers Read it again.
                "library" -> {
                    dao.upsert(Conversation(id, "Flat lease", now - 60_000L, now))
                    val dir = File(ctx.filesDir, "media").apply { mkdirs() }
                    val doc = "doc-seedlibrary.txt"
                    val pdf = android.graphics.pdf.PdfDocument()
                    repeat(2) { n -> val pg = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(300, 400, n + 1).create()); pg.canvas.drawText("Lease page ${n + 1}", 40f, 60f, Paint().apply { textSize = 18f }); pdf.finishPage(pg) }
                    File(dir, doc.removeSuffix(".txt") + ".pdf").outputStream().use { pdf.writeTo(it) }; pdf.close()
                    val words = listOf("Lease of flat 3\nThe rent is due monthly.\nKitchen 12 m2", "Notice period three months.\nSigned Erika Beispiel")
                    File(dir, doc).writeText(app.caboose.docs.DocText("page", words, 2, scan = listOf(0, 1), by = "server").encode())
                    val body = words.mapIndexed { i, w -> "[page ${i + 1}]\n$w" }.joinToString("\n")
                    dao.insert(Message(conversationId = id, role = "user", content = "Is the notice period fair?${app.caboose.docs.DocMessage.MARK}Lease.pdf | application/pdf | $doc]\n" + app.caboose.docs.DocMessage.wrap("Lease.pdf", app.caboose.docs.DocText("page", words, 2), body), createdAt = now - 50_000L))
                    dao.insert(Message(conversationId = id, role = "assistant", content = "Three months is common for a flat lease.", createdAt = now - 40_000L))
                }
                "chart" -> {
                    dao.upsert(Conversation(id, "Lumen 3 news", now - 60_000L, now))
                    dao.insert(Message(conversationId = id, role = "user", content = "Is it really better than the others? example.com/blog/lumen-3", createdAt = now - 50_000L))
                    val text = "On the one test the page charts, yes: Lumen 3 scores 61 on TaskBench, ahead of Orbit 2 at 54. The text itself gives no numbers; they come from the chart.\n\n" +
                        "![TaskBench, higher is better]($CHART)\n\nThe page does not say how the test was run, so treat it as the maker's own claim."
                    dao.insert(Message(conversationId = id, role = "assistant", content = text, createdAt = now - 40_000L))
                    PageReading.keepPicture(KeptPicture(CHART, "example.com", "chart",
                        "A chart shows Lumen 3 ahead of four other open models on TaskBench, 61 to 54.",
                        "Bars compare Lumen 3 and four other open models on TaskBench. Lumen 3 scores 61, the next best 54.", chart(), now))
                }
                else -> {
                    dao.upsert(Conversation(id, "Solar in 2026", now - 60_000L, now))
                    dao.insert(Message(conversationId = id, role = "user", content = "What does this say about rooftop solar? example.com/energy/solar-2026", createdAt = now - 50_000L))
                    val text = "Rooftop systems grew fastest in homes with a battery, the page says.\n\nThe page has 3 charts that I cannot see, since no model on your server looks at pictures. Their captions say: \"Installed rooftop solar by year\" and \"Share of homes with a battery\"."
                    dao.insert(Message(conversationId = id, role = "assistant", content = text, createdAt = now - 40_000L))
                }
            }
            chat.open(id)
        }
    }

    private fun chart(): ByteArray {
        val w = 1000; val h = 600
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(246, 243, 234))
        val ink = Paint().apply { color = Color.rgb(20, 20, 18); isAntiAlias = true }
        val soft = Paint().apply { color = Color.rgb(85, 85, 76); textSize = 30f; isAntiAlias = true }
        val bold = Paint().apply { color = Color.rgb(20, 20, 18); textSize = 36f; typeface = Typeface.DEFAULT_BOLD; isAntiAlias = true }
        c.drawText("TaskBench, higher is better", 50f, 70f, bold)
        val rows = listOf("Lumen 3" to 61, "Orbit 2" to 54, "Fennel L" to 49, "Quill 8" to 41, "Kite 4" to 37)
        val bar = Paint().apply { isAntiAlias = true }
        rows.forEachIndexed { i, (name, score) ->
            val y = 140f + i * 85f
            c.drawText(name, 50f, y + 24f, soft)
            bar.color = if (i == 0) Color.rgb(192, 42, 20) else Color.rgb(120, 118, 104)
            c.drawRect(280f, y, 280f + score * 9f, y + 36f, bar)
            c.drawText("$score", 280f + score * 9f + 18f, y + 28f, bold)
        }
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }
}
