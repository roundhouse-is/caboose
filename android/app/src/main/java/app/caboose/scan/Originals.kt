package app.caboose.scan

import android.content.Context
import java.io.File

/** Keeps a file as it came while a chat may still ask for the bill or the letter in it: a message holds only a smaller picture and the words. */
object Originals {
    const val FOLDER = "bills"
    private const val DAY = 86_400_000L
    private fun folder(ctx: Context, temp: File?) = (temp ?: ctx.cacheDir).resolve(FOLDER)
    fun put(ctx: Context, temp: File?, name: String, f: File) { runCatching { app.caboose.vision.ImageMeta.stripFileTo(f, folder(ctx, temp).apply { mkdirs() }.resolve(name)) }; if (temp == null) sweep(ctx.cacheDir, System.currentTimeMillis()) }
    fun of(ctx: Context, temp: File?, name: String): File? = folder(ctx, temp).resolve(name).takeIf { it.isFile }
    fun sweep(cache: File, now: Long) { cache.resolve(FOLDER).listFiles()?.forEach { if (now - it.lastModified() > DAY) it.delete() } }
}
