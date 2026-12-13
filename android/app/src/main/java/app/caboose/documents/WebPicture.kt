package app.caboose.documents

import android.graphics.Bitmap
import app.caboose.net.Http
import app.caboose.net.RhException
import app.caboose.net.whole
import app.caboose.share.DocFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okio.Buffer
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One picture from the web, when the person asks for it. Its site gets no cookies and is not asked again. */
object WebPicture {
    const val MAX_BYTES = 10_000_000L
    private const val NONE = "There is no picture at this address."

    private val client by lazy { Http.client.newBuilder().callTimeout(30, TimeUnit.SECONDS).build() }

    internal suspend fun fetch(url: HttpUrl, most: Long = MAX_BYTES): ByteArray = try {
        client.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").header("Accept", "image/*").build()).whole { r ->
            if (!r.isSuccessful) throw RhException(NONE)
            val b = Buffer(); val from = r.body!!.source()
            while (from.read(b, 8192) >= 0) if (b.size > most) throw RhException("This picture is too large.")
            b.readByteArray()
        }
    } catch (e: RhException) { throw e } catch (_: IOException) { throw RhException("This address cannot be reached.") }

    /** Loads it and writes a new file into [dir], without whatever else was in the one from the web. Returns the name. */
    suspend fun load(address: String, dir: File, now: Long = System.currentTimeMillis()): String = withContext(Dispatchers.IO) {
        val bytes = fetch(address.toHttpUrlOrNull() ?: throw RhException(NONE))
        dir.mkdirs(); val raw = File.createTempFile("web", null, dir)
        try {
            raw.writeBytes(bytes)
            val b = DocFiles.read(raw.path, 2048) ?: throw RhException(NONE)
            val name = "img_${now}_web." + if (b.hasAlpha()) "png" else "jpg"
            File(dir, name).outputStream().use { b.compress(if (b.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }
            name
        } finally { raw.delete() }
    }

    /** [text] with the loaded file in the place of [address]. */
    fun put(text: String, address: String, name: String) = text.replace(Regex("(!\\[[^\\]]*]\\(\\s*)<?" + Regex.escape(address) + ">?(?=[\\s)])")) { it.groupValues[1] + "picture:" + name }
}
