package app.caboose.speech

import app.caboose.net.Told
import app.caboose.net.await
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Why the phone cannot listen, in words for a person. Trying the same again would not help. */
class EarFault(message: String) : IOException(message), Told

class EarFile(val name: String, val size: Long, val sha256: String)

/** Parakeet TDT 0.6B v3 by NVIDIA, CC BY 4.0, in the int8 files of sherpa-onnx. The address has a fixed version, and a file with another sum is thrown away. */
object EarModel {
    const val BASE = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/47ae16ffe8296c615b38407145d645adf5f9e8c0/"
    const val ENCODER = "encoder.int8.onnx"
    const val DECODER = "decoder.int8.onnx"
    const val JOINER = "joiner.int8.onnx"
    const val TOKENS = "tokens.txt"
    val files = listOf(
        EarFile(TOKENS, 93_939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        EarFile(JOINER, 6_355_277, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
        EarFile(DECODER, 11_845_274, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
        EarFile(ENCODER, 653_312_901, "269c3819b33395c9a85b68afa6378d76cb52ccb2f38cb9e657285c23e0a1ebe8"),
    )
    val bytes = files.sumOf { it.size }
}

fun megabytes(n: Long) = "${(n + 500_000) / 1_000_000} MB"

/** The files of a model in [dir]: fetched from [base], checked against their sums and only then given their names. [free] is the room on the phone. */
class EarFiles(private val dir: File, private val base: String, private val files: List<EarFile>, client: OkHttpClient, private val free: () -> Long) {
    private val client = client.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
    val bytes = files.sumOf { it.size }
    private fun File.whole(f: EarFile) = isFile && length() == f.size
    private fun part(f: EarFile) = File(dir, "${f.name}.part")

    fun here() = files.all { File(dir, it.name).whole(it) }
    fun have() = files.sumOf { f -> if (File(dir, f.name).whole(f)) f.size else part(f).length().coerceAtMost(f.size) }
    fun delete() { dir.deleteRecursively() }

    /** Goes on where the last try stopped. An [EarFault] is for the person, any other fault may pass by itself. */
    suspend fun load(progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val room = free()
        if (room < bytes - have() + SPARE) throw EarFault("Listening needs ${megabytes(bytes - have() + SPARE)} of free space. This phone has ${megabytes(room)}. Free up space, then try again.")
        dir.mkdirs()
        for (f in files) {
            val done = File(dir, f.name)
            if (done.whole(f)) continue
            val part = part(f)
            if (part.length() > f.size) part.delete()
            if (part.length() < f.size) fetch(f, part, progress)
            if (part.length() != f.size || sum(part) != f.sha256) { part.delete(); throw EarFault(CHANGED) }
            if (!part.renameTo(done)) throw EarFault("The download could not be saved. Free up space, then try again.")
            progress(have())
        }
    }

    private suspend fun fetch(f: EarFile, part: File, progress: (Long) -> Unit) {
        val from = part.length()
        val ask = Request.Builder().url(base + f.name).apply { if (from > 0) header("Range", "bytes=$from-") }.build()
        client.newCall(ask).await().use { r ->
            if (r.code == 416) part.delete()
            if (!r.isSuccessful) throw IOException("${r.code}")
            val on = r.code == 206
            val before = have() - if (on) 0 else from
            var n = if (on) from else 0L; val start = n; var told = 0L
            FileOutputStream(part, on).use { out ->
                val buf = ByteArray(64 * 1024)
                val body = r.body.byteStream()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val k = body.read(buf); if (k < 0) break
                    n += k
                    if (n > f.size) break
                    out.write(buf, 0, k)
                    if (n - told >= STEP) { told = n; progress(before + n - start) }
                }
            }
            // One byte more than pinned is another file, whatever the rest says.
            if (n > f.size) part.delete()
        }
    }

    private suspend fun sum(f: File): String {
        val md = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(256 * 1024)
        f.inputStream().use { i -> while (true) { currentCoroutineContext().ensureActive(); val k = i.read(buf); if (k < 0) break; md.update(buf, 0, k) } }
        return hex(md.digest())
    }

    companion object {
        const val CHANGED = "The download is not the file Caboose expects, so it was deleted. Try again."
        private const val SPARE = 300_000_000L
        private const val STEP = 2_000_000L
        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    }
}
