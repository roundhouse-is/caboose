package app.caboose.drive

import app.caboose.net.whole
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/** One backup in the Drive. [phone] is the random name of the phone it came from, see [DriveStore.phone]. */
data class DriveBackupFile(val id: String, val name: String, val size: Long, val at: Long, val md5: String = "", val device: String = "", val phone: String = "")

/** A readable paper in the Drive, or the folder of one matter. [mark] says what is in it and only this app sees it. */
data class DrivePaper(val id: String, val name: String, val mark: String)

/** The first pause before a request that the Drive turned away is tried again. It doubles with each try, as Google asks. */
private const val RETRY_MS = 1_000L

/** The Drive REST API, version 3, as far as backups and the papers of folders need it. Every failure is a [DriveException] with a line for the user. */
class DriveApi(http: OkHttpClient, private val hosts: DriveHosts, private val token: suspend (refused: String) -> String, private val pause: suspend (tries: Int) -> Unit = { delay(RETRY_MS shl (it - 1)) }) {
    private val quick = http.newBuilder().readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()
    /** No limit on the whole call: a large file takes as long as it takes. A stalled one still ends. */
    private val long = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()

    private suspend fun <T> send(http: OkHttpClient, req: Request.Builder, read: suspend (Response) -> T): T {
        var used = token("")
        var again = true
        while (true) {
            val (value, refused) = try {
                http.newCall(req.header("Authorization", "Bearer $used").build()).whole { r -> if (r.code == 401 && again) null to true else read(r) to false }
            } catch (e: DriveException) { throw e } catch (e: IOException) {
                if (app.caboose.data.noSpace(e)) throw DriveException(DriveFault.Refused, "This phone has too little free space for the backup.")
                throw DriveException(DriveFault.Offline)
            }
            @Suppress("UNCHECKED_CAST") if (!refused) return value as T
            again = false; used = token(used)
        }
    }

    private fun Response.text(): String = body.string()
    private fun Response.ok(): Response = if (isSuccessful) this else throw DriveErrors.of(code, text())
    private fun Response.json(): JsonObject = ok().let { r -> runCatching { Json.parseToJsonElement(r.text()).jsonObject }.getOrElse { if (it is IOException) throw it; throw DriveException(DriveFault.Refused, "Google Drive sent an answer that Caboose does not understand.") } }
    private fun url(path: String, vararg q: Pair<String, String>): HttpUrl = "${hosts.api}/$path".toHttpUrl().newBuilder().apply { q.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private val jsonType = "application/json; charset=UTF-8".toMediaType()

    /** The address of the account, to show which one it is. */
    suspend fun email(): String = send(quick, Request.Builder().url(url("about", "fields" to "user(emailAddress)"))) { it.json()["user"]?.jsonObject?.str("emailAddress").orEmpty() }

    /** The folder the backups go to, made when it is not there. It is found by a mark and not by name, so the user can rename or move it. */
    suspend fun folder(): String = files(marked("folder")).firstOrNull()?.str("id")
        ?: send(quick, Request.Builder().url(url("files", "fields" to "id")).post(buildJsonObject {
            put("name", FOLDER); put("mimeType", "application/vnd.google-apps.folder"); putJsonObject("appProperties") { put(MARK, "folder") }
        }.toString().toRequestBody(jsonType))) { it.json().str("id") }

    // ---- the papers of folders ----

    /** The folder for the matter [of], which is found by its mark: [known] while it is there, else the one that was made for it, else a new one with a name that no other matter has. */
    suspend fun matter(of: String, name: String, known: String?): String {
        if (known != null && files(marked(MATTER, "matter" to of)).any { it.str("id") == known }) return known
        val all = files(marked(MATTER)); all.firstOrNull { (it["appProperties"] as? JsonObject)?.str("matter") == of }?.let { return it.str("id") }
        val top = files(marked("folders")).firstOrNull()?.str("id") ?: made(PAPERS, null, "folders")
        val names = all.map { it.str("name") }.toSet()
        return made(generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { it !in names }, top, MATTER, "matter" to of)
    }
    private suspend fun made(name: String, parent: String?, kind: String, vararg more: Pair<String, String>): String = send(quick, Request.Builder().url(url("files", "fields" to "id")).post(buildJsonObject {
        put("name", name); put("mimeType", "application/vnd.google-apps.folder"); if (parent != null) putJsonArray("parents") { add(parent) }; putJsonObject("appProperties") { put(MARK, kind); more.forEach { (k, v) -> put(k, v) } }
    }.toString().toRequestBody(jsonType))) { it.json().str("id") }

    /** The papers that were filed for the matter [of]. */
    suspend fun papers(of: String): List<DrivePaper> = files(marked(PAPER, "matter" to of)).map { DrivePaper(it.str("id"), it.str("name"), (it["appProperties"] as? JsonObject)?.str("mark").orEmpty()) }

    /** Files [from] in [folder], or puts it in place of what [onto] holds. */
    suspend fun file(folder: String, of: String, name: String, mime: String, mark: String, from: File, onto: String?): DrivePaper {
        val meta = buildJsonObject { if (onto == null) { put("name", name); put("mimeType", mime); putJsonArray("parents") { add(folder) }; putJsonObject("appProperties") { put(MARK, PAPER); put("matter", of); put("mark", mark) } } }
        val there = upload(session(meta, mime, from.length(), onto), from, true) {}.let { if (it.md5.isEmpty()) get(it.id) else it }
        if (there.md5 != md5(from)) { if (onto == null) runCatching { delete(there.id) }; throw DriveException(DriveFault.Damaged) }
        return DrivePaper(there.id, there.name.ifEmpty { name }, mark)
    }

    private fun marked(kind: String, also: Pair<String, String>) = "appProperties has { key='${also.first}' and value='${also.second}' } and " + marked(kind)
    private fun marked(kind: String) = "appProperties has { key='$MARK' and value='$kind' } and trashed=false"

    /** Every backup this app can see in the Drive, newest first. */
    suspend fun backups(): List<DriveBackupFile> = files(marked("backup")).map(::file).sortedByDescending { it.at }

    private suspend fun files(query: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        var page = ""
        // A page can be short or empty while there are more.
        repeat(20) {
            val u = url("files", "q" to query, "spaces" to "drive", "pageSize" to "100", "fields" to "nextPageToken,files($FIELDS)").newBuilder().apply { if (page.isNotEmpty()) addQueryParameter("pageToken", page) }.build()
            val o = send(quick, Request.Builder().url(u)) { it.json() }
            (o["files"] as? JsonArray)?.forEach { out += it.jsonObject }
            page = o.str("nextPageToken").ifEmpty { return out }
        }
        return out
    }

    private fun file(o: JsonObject): DriveBackupFile {
        val p = o["appProperties"] as? JsonObject ?: JsonObject(emptyMap())
        val made = runCatching { java.time.Instant.parse(o.str("createdTime")).toEpochMilli() }.getOrDefault(0L)
        return DriveBackupFile(o.str("id"), o.str("name"), o.str("size").toLongOrNull() ?: 0, p.str("at").toLongOrNull() ?: made, o.str("md5Checksum"), p.str("device"), p.str("phone"))
    }

    /** The file as Drive has it now. */
    suspend fun get(id: String): DriveBackupFile = send(quick, Request.Builder().url(url("files/$id", "fields" to FIELDS))) { file(it.json()) }

    /** Deletes for good, not to the trash, where it would go on using the user's storage. One that is already gone is fine. */
    suspend fun delete(id: String) = send(quick, Request.Builder().url(url("files/$id")).delete()) { r -> if (r.code != 404) r.ok(); Unit }

    /** Opens a resumable upload and returns its address, which Google keeps for a week. */
    suspend fun begin(folder: String, name: String, size: Long, at: Long, device: String, phone: String): String {
        val meta = buildJsonObject {
            put("name", name); put("mimeType", TYPE); putJsonArray("parents") { add(folder) }
            putJsonObject("appProperties") { put(MARK, "backup"); put("at", at.toString()); put("device", property("device", device)); put("phone", phone) }
        }
        return session(meta, TYPE, size, null)
    }

    /** With [onto] the file of that number gets new content, and keeps its name and place. */
    private suspend fun session(meta: JsonObject, type: String, size: Long, onto: String?): String {
        val u = ("${hosts.upload}/files" + (onto?.let { "/$it" } ?: "")).toHttpUrl().newBuilder().addQueryParameter("uploadType", "resumable").addQueryParameter("fields", FIELDS).build()
        val body = meta.toString().toRequestBody(jsonType)
        val to = send(quick, Request.Builder().url(u).header("X-Upload-Content-Type", type).header("X-Upload-Content-Length", size.toString()).run { if (onto == null) post(body) else patch(body) }) { it.ok().header("Location").orEmpty() }
        if (!hosts.ownsUpload(to)) throw DriveException(DriveFault.Refused, "Google Drive gave no address to upload to.")
        return to
    }

    /**
     * Sends [from] to the upload [session] and returns the finished file. After a dropped connection it asks how much arrived and goes on from
     * there. [known]: nothing was sent yet. [DriveFault.Gone] means that the session is over and the upload has to begin again.
     */
    suspend fun upload(session: String, from: File, known: Boolean, progress: (Long) -> Unit): DriveBackupFile {
        val size = from.length()
        var at = if (known) 0L else UNKNOWN
        var best = 0L
        var misses = 0
        while (true) {
            try {
                val asked = at == UNKNOWN
                val step = if (asked) put(session, size, size, null) else put(session, at, size, slice(from, at, size, progress))
                step.done?.let { progress(size); return it }
                at = step.next; progress(at)
                if (at > best) { best = at; misses = 0 } else if (!asked) retry(++misses, DriveException(DriveFault.Busy))
            } catch (e: DriveException) {
                retry(++misses, e); at = UNKNOWN
            }
        }
    }

    private suspend fun retry(misses: Int, e: DriveException) { if (!e.fault.passing || misses >= TRIES) throw e; pause(misses) }

    private class Step(val done: DriveBackupFile?, val next: Long)

    /** Without a [body] it only asks what arrived. */
    private suspend fun put(session: String, at: Long, size: Long, body: RequestBody?): Step {
        val range = if (body == null) "bytes */$size" else "bytes $at-${size - 1}/$size"
        val b = body ?: ByteArray(0).toRequestBody(null)
        return send(if (body == null) quick else long, Request.Builder().url(session).header("Content-Range", range).put(b)) { r ->
            if (r.code == 308) Step(null, r.header("Range")?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0) else Step(file(r.json()), size)
        }
    }

    private fun slice(f: File, from: Long, to: Long, sent: (Long) -> Unit) = object : RequestBody() {
        override fun contentType() = TYPE.toMediaType()
        override fun contentLength() = to - from
        /** Trying again is decided above, after asking how much arrived. */
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = RandomAccessFile(f, "r").use { r ->
            r.seek(from)
            val buf = ByteArray(1 shl 16)
            var at = from
            while (at < to) {
                val n = r.read(buf, 0, minOf(buf.size.toLong(), to - at).toInt())
                if (n < 0) throw IOException("The file became shorter.")
                sink.write(buf, 0, n); at += n; sent(at)
            }
        }
    }

    /** Fetches [file] into [to], goes on where a dropped connection stopped, and checks the sum Drive keeps for it. */
    suspend fun download(file: DriveBackupFile, to: File, progress: (Long) -> Unit) {
        to.delete()
        var misses = 0
        while (true) {
            val have = to.length()
            if (have > 0 && have == file.size) break
            try {
                val req = Request.Builder().url(url("files/${file.id}", "alt" to "media")).header("Accept-Encoding", "identity").apply { if (have > 0) header("Range", "bytes=$have-") }
                send(long, req) { r ->
                    r.ok()
                    val more = r.code == 206
                    FileOutputStream(to, more).use { out ->
                        val input = r.body.byteStream(); val buf = ByteArray(1 shl 16)
                        var at = if (more) have else 0L
                        while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); at += n; progress(at) }
                    }
                }
                break
            } catch (e: DriveException) {
                if (to.length() > have) misses = 0
                try { retry(++misses, e) } catch (last: DriveException) { to.delete(); throw last }
            }
        }
        if (to.length() != file.size || (file.md5.isNotEmpty() && md5(to) != file.md5)) { to.delete(); throw DriveException(DriveFault.Damaged) }
    }

    companion object {
        const val FOLDER = "Caboose backups"
        /** Holds one folder for each matter. */
        const val PAPERS = "Caboose folders"
        private const val MATTER = "matter"
        private const val PAPER = "paper"
        /** The private mark on the folder and the files. Only this app sees it. */
        const val MARK = "caboose"
        const val TRIES = 5
        private const val UNKNOWN = -1L
        private const val TYPE = "application/octet-stream"
        private const val FIELDS = "id,name,size,createdTime,md5Checksum,appProperties"

        /** Drive takes at most 124 bytes for a name and its value together. */
        fun property(name: String, value: String): String { var v = value.take(100); while ((name + v).toByteArray().size > 124) v = v.dropLast(1); return v }

        fun md5(f: File): String {
            val d = java.security.MessageDigest.getInstance("MD5")
            f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
