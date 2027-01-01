package app.caboose.share

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** A file that left the chat: where it is, and the name it got there. */
data class Kept(val uri: Uri, val name: String, val mime: String)

internal object ShareFiles {
    const val PDF = "application/pdf"
    const val MARKDOWN = "text/markdown"
    const val PNG = "image/png"
    /** Characters that go to another app as words. Android passes about a megabyte between two apps, so a longer text goes as a file. */
    const val WORDS = 100_000
    internal const val FOLDER = "share"
    /** What the person reads where they tapped, when no app on the phone takes what they handed over. */
    const val NO_APP = "No app on this phone can do that."
    /** What the person reads when they open a file that is not there any more. */
    const val GONE = "This file is no longer on this phone."
    private const val HOUR = 3_600_000L

    /** Files on their way to another app. A temporary chat has its own place, [temp], which goes with it and is not made again after it closed. */
    fun folder(ctx: Context, temp: File?): File = (temp ?: File(ctx.cacheDir, FOLDER)).apply { mkdir() }.also { if (temp == null) sweep(ctx.cacheDir, System.currentTimeMillis()) }

    /** The app that got a file may still read it, so it stays for an hour. */
    fun sweep(cache: File, now: Long) { File(cache, FOLDER).listFiles()?.forEach { if (now - it.lastModified() > HOUR) it.delete() } }

    /** At each start nothing an earlier run shared is kept. */
    fun clear(cache: File) {
        listOf(FOLDER, "out").forEach { name -> File(cache, name).listFiles()?.filter { it.isFile }?.forEach { it.delete() } }
    }
    fun clearOnStart(ctx: Context) = clear(ctx.cacheDir)

    /** A file handed to the share sheet goes when the sheet returns. */
    fun discard(file: File) { file.delete() }

    fun ext(mime: String) = when (mime) { PDF -> "pdf"; MARKDOWN -> "md"; PNG -> "png"; "text/csv" -> "csv"; "text/html" -> "html"; else -> "txt" }

    /** Writes a new file in Downloads. Android adds a number when the name is taken. Nothing is left there when [write] fails. */
    fun download(ctx: Context, name: String, mime: String, write: (OutputStream) -> Unit): Kept {
        val cr = ctx.contentResolver
        val cv = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, "$name.${ext(mime)}"); put(MediaStore.Downloads.MIME_TYPE, mime); put(MediaStore.Downloads.IS_PENDING, 1) }
        val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IOException("no place")
        try {
            (cr.openOutputStream(uri) ?: throw IOException("no stream")).use(write)
            cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) { runCatching { cr.delete(uri, null, null) }; throw e }
        val got = runCatching { cr.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
        return Kept(uri, got ?: "$name.${ext(mime)}", mime)
    }

    /** Writes a file only to hand it on. Nothing of it stays when [write] fails. */
    fun pass(ctx: Context, dir: File, name: String, mime: String, write: (OutputStream) -> Unit): Kept {
        val f = File(dir, "$name.${ext(mime)}")
        try { f.outputStream().use(write) } catch (e: Throwable) { f.delete(); throw e }
        return Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f), f.name, mime)
    }

    /** Copies [from] to hand it on under [name]. Nothing of it stays when the copy fails. */
    fun copy(ctx: Context, dir: File, name: String, mime: String, from: File): Kept {
        val f = File(dir, name)
        try { from.copyTo(f, overwrite = true) } catch (e: Throwable) { f.delete(); throw e }
        return Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f), f.name, mime)
    }

    /** Copies [from] with image or PDF metadata removed, leaving [from] untouched. Updates `.heic`/`.heif` name and MIME when re-encoded. */
    fun copyStripped(ctx: Context, dir: File, name: String, mime: String, from: File): Kept {
        val target = File(dir, name)
        var extra: File? = null
        try {
            app.caboose.vision.ImageMeta.stripFileTo(from, target)
            val detected = app.caboose.vision.ImageMeta.mimeOf(target)
            val renamed = if (detected != null) app.caboose.vision.ImageMeta.outputName(name, detected) else name
            val out = if (renamed != name) {
                val next = File(dir, renamed)
                extra = next
                if (next.exists()) next.delete()
                if (target.renameTo(next)) next else { target.copyTo(next, overwrite = true); target.delete(); next }
            } else target
            val outMime = if (detected != null && (renamed != name || mime.equals("image/heic", true) || mime.equals("image/heif", true))) detected else mime
            return Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", out), out.name, outMime)
        } catch (e: Throwable) {
            target.delete()
            extra?.delete()
            throw e
        }
    }

    fun words(text: String, subject: String): Intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, subject)

    fun send(ctx: Context, k: Kept): Intent = Intent(Intent.ACTION_SEND).setType(k.mime).putExtra(Intent.EXTRA_STREAM, k.uri).putExtra(Intent.EXTRA_SUBJECT, k.name)
        .apply { clipData = ClipData.newUri(ctx.contentResolver, k.name, k.uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Few apps say that they read Markdown, and every one that reads text can. */
    fun view(k: Kept): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(k.uri, if (k.mime == MARKDOWN) "text/plain" else k.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    /** False when no app can do it, or the app refused it. A context that is no activity gets the flag that it needs. */
    fun start(ctx: Context, i: Intent, choose: Boolean): Boolean = try {
        val go = if (choose) Intent.createChooser(i, null) else i
        var c = ctx; while (c is ContextWrapper && c !is Activity) c = c.baseContext
        if (c !is Activity) go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(go); true
    } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

    /** As [start], and when no app takes it the person reads [NO_APP] by [say], which is a short note on the screen unless the place has a line of its own. */
    fun startOrSay(ctx: Context, i: Intent, choose: Boolean, say: (String) -> Unit = { tell(ctx, it) }): Boolean =
        start(ctx, i, choose).also { if (!it) say(NO_APP) }

    /** The short note of this file: a line on the screen for a place that has none of its own. */
    fun tell(ctx: Context, line: String) = android.widget.Toast.makeText(ctx, line, android.widget.Toast.LENGTH_LONG).show()

    /** What came of handing a file on. [why] is what the person reads, empty when it went. */
    enum class Sent(val why: String) {
        DONE(""),
        NO_APP(ShareFiles.NO_APP),
        NO_FILE("Could not make the file to share."),
        NO_PICTURE("The payment picture could not be made."),
    }

    /**
     * Hands on the file that [make] writes: DONE when an app took it, NO_APP when none can, NO_FILE when it could not be
     * made or addressed. [make] runs away from the main thread, and [give] starts what got the file, for an app that is
     * opened straight instead of a sheet.
     */
    suspend fun hand(ctx: Context, choose: Boolean = true, give: ((Kept) -> Boolean)? = null, make: suspend () -> Kept): Sent {
        val k = try { withContext(Dispatchers.IO) { make() } } catch (e: CancellationException) { throw e } catch (_: Exception) { return Sent.NO_FILE }
        return withContext(Dispatchers.Main) { if (give?.invoke(k) ?: start(ctx, send(ctx, k), choose)) Sent.DONE else Sent.NO_APP }
    }
}
