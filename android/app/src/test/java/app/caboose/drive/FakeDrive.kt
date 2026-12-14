package app.caboose.drive

import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer

/** Google's token endpoint and the part of Drive that backups use, in memory. Only its own paths count, because other programs on a machine probe new ports. */
class FakeDrive : Dispatcher() {
    class Stored(val id: String, val name: String, val props: JsonObject, var bytes: ByteArray = ByteArray(0), val folder: Boolean = false, val parent: String = "")
    class Session(val meta: JsonObject, val size: Long, val onto: String? = null, var got: ByteArray = ByteArray(0), var done: String? = null)

    val server = MockWebServer().also { it.dispatcher = this; it.start() }
    val base = server.url("").toString().trimEnd('/')
    val hosts = DriveHosts("$base/auth", "$base/token", "$base/drive/v3", "$base/upload/drive/v3")
    val files = linkedMapOf<String, Stored>()
    val sessions = linkedMapOf<String, Session>()
    val log = mutableListOf<String>()
    val forms = mutableListOf<String>()
    private var n = 0

    var token = "t1"
    var refresh: () -> MockResponse = { token = "t${++n + 1}"; json("""{"access_token":"$token","expires_in":3600}""") }
    /** Answers a request before the fake does. */
    var first: (String) -> MockResponse? = { null }
    /** The next upload breaks off after this much arrived. */
    var cutAfter: ByteArray? = null
    private var cutting = false
    var damage = false

    fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    fun error(code: Int, reason: String) = json("""{"error":{"code":$code,"message":"m","errors":[{"domain":"d","reason":"$reason","message":"m"}]}}""", code)
    fun add(name: String, at: Long, phone: String, bytes: ByteArray = ByteArray(3)) = Stored("f${++n}", name, buildJsonObject { put("caboose", "backup"); put("at", "$at"); put("phone", phone) }, bytes).also { files[it.id] = it }
    fun names() = files.values.filter { !it.folder }.map { it.name }

    private fun parent(o: JsonObject) = (o["parents"] as? JsonArray)?.firstOrNull()?.jsonPrimitive?.content.orEmpty()
    private fun md5(b: ByteArray) = java.security.MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
    private fun show(f: Stored) = buildJsonObject {
        put("id", f.id); put("name", f.name); put("appProperties", f.props); put("createdTime", "2026-12-12T10:00:00.000Z")
        if (!f.folder) { put("size", "${f.bytes.size}"); put("md5Checksum", if (damage) "0" else md5(f.bytes)) }
    }

    override fun peek() = if (cutting) MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_DURING_REQUEST_BODY) else super.peek()

    override fun dispatch(request: RecordedRequest): MockResponse = synchronized(this) {
        val url = request.requestUrl!!; val path = url.encodedPath; val body = request.body.readByteArray()
        val range = request.getHeader("Content-Range").orEmpty()
        val call = "${request.method} ${path.removePrefix("/")}" + if (range.isNotEmpty()) " $range" else ""
        if (path !in setOf("/token") && !path.startsWith("/drive/v3") && !path.startsWith("/upload") && !path.startsWith("/session")) return MockResponse().setResponseCode(404)
        log += call
        first(call)?.let { return it }
        if (path == "/token") { forms += String(body); return refresh() }
        if (request.getHeader("Authorization") != "Bearer $token") return error(401, "authError")
        when {
            path == "/drive/v3/about" -> json("""{"user":{"emailAddress":"sam@example.com"}}""")
            path == "/drive/v3/files" && request.method == "GET" -> {
                val want = Regex("key='(\\w+)' and value='(\\w+)'").findAll(url.queryParameter("q")!!).map { it.groupValues[1] to it.groupValues[2] }.toList()
                json(buildJsonObject { putJsonArray("files") { files.values.filter { f -> want.all { (k, v) -> f.props[k]?.jsonPrimitive?.content == v } }.forEach { add(show(it)) } } }.toString())
            }
            path == "/drive/v3/files" -> Json.parseToJsonElement(String(body)).jsonObject.let { o -> Stored("f${++n}", o["name"]!!.jsonPrimitive.content, o["appProperties"]!!.jsonObject, folder = true, parent = parent(o)) }.let { files[it.id] = it; json(show(it).toString()) }
            path.startsWith("/drive/v3/files/") -> {
                val f = files[path.substringAfterLast('/')] ?: return error(404, "notFound")
                if (request.method == "DELETE") { files.remove(f.id); return MockResponse().setResponseCode(204) }
                if (url.queryParameter("alt") != "media") return json(show(f).toString())
                val from = request.getHeader("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
                MockResponse().setResponseCode(if (from == null) 200 else 206).setBody(Buffer().write(f.bytes.copyOfRange(from ?: 0, f.bytes.size)))
            }
            path.startsWith("/upload/drive/v3/files") -> {
                val onto = path.removePrefix("/upload/drive/v3/files").removePrefix("/").ifEmpty { null }; if (onto != null && onto !in files) return error(404, "notFound")
                val id = "s${++n}"
                sessions[id] = Session(Json.parseToJsonElement(String(body)).jsonObject, request.getHeader("X-Upload-Content-Length")!!.toLong(), onto)
                cutting = cutAfter != null
                MockResponse().setHeader("Location", "$base/session/$id")
            }
            else -> {
                val s = sessions[path.substringAfterLast('/')] ?: return error(404, "notFound")
                s.done?.let { return json(show(files[it]!!).toString()) }
                if (range.startsWith("bytes */")) { cutAfter?.let { s.got = it; cutAfter = null; cutting = false } }
                else { check(range == "bytes ${s.got.size}-${s.size - 1}/${s.size}") { range }; s.got += body }
                if (s.got.size.toLong() != s.size) return MockResponse().setResponseCode(308).apply { if (s.got.isNotEmpty()) setHeader("Range", "bytes=0-${s.got.size - 1}") }
                s.onto?.let { o -> val f = files.getValue(o); f.bytes = s.got; s.done = o; return json(show(f).toString()) }
                val f = Stored("f${++n}", s.meta["name"]!!.jsonPrimitive.content, s.meta["appProperties"]!!.jsonObject, s.got, parent = parent(s.meta))
                files[f.id] = f; s.done = f.id
                json(show(f).toString())
            }
        }
    }

    /** A query reaches the server only when no upload is being cut. */
    fun heal() { cutting = false }
}
