package app.caboose.calendar

import app.caboose.MockWebServer
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest

/** A calendar server with the events of one calendar at /cal/. It keeps to the ETag: a write that names an old one is refused. */
class DavServer(/** Whether it says the new ETag after a write, which it does not have to. */ var tells: Boolean = true) {
    val web = MockWebServer()
    val events = LinkedHashMap<String, String>()
    private val tags = HashMap<String, Int>()
    /** Every write, as "PUT /cal/a.ics" with the ETag it names. */
    val writes = ArrayList<Pair<String, String?>>()
    /** Called before each write, to change something in between. */
    var before: () -> Unit = {}
    /** The next write comes through, and its answer is lost on the way. */
    var lose = false
    /** The code that refuses every write after the first [good]. */
    var good = Int.MAX_VALUE
    /** Those get no answer at all, as without a connection. */
    var away = false

    val calendar get() = RemoteCalendar("work", "Work", web.url("/cal/").toString(), account = "me@example.test")

    fun set(path: String, ics: String) { events[path] = ics; tags[path] = (tags[path] ?: 0) + 1 }
    fun tag(path: String) = "\"${path.hashCode()}-${tags[path]}\""

    init {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty(); val body = request.body.readUtf8()
                when (request.method) {
                    "REPORT" -> {
                        val uid = Regex("<c:text-match[^>]*>([^<]*)<").find(body)?.groupValues?.get(1)
                        val found = events.filter { uid == null || Ical.uidOf(it.value) == uid }
                        return MockResponse().setResponseCode(207).setBody("<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\">" + found.entries.joinToString("") { (p, i) ->
                            "<d:response><d:href>$p</d:href><d:propstat><d:prop><d:getetag>${tag(p).replace("\"", "&quot;")}</d:getetag><c:calendar-data>${i.replace("&", "&amp;").replace("<", "&lt;")}</c:calendar-data></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" } + "</d:multistatus>")
                    }
                    "PUT", "DELETE" -> {
                        before(); val match = request.getHeader("If-Match"); writes += "${request.method} $path" to match
                        if (writes.size > good) return if (away) MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST) else MockResponse().setResponseCode(503)
                        if (match != null && (path !in events || match != tag(path)) || request.getHeader("If-None-Match") == "*" && path in events) return MockResponse().setResponseCode(412)
                        if (request.method == "DELETE") { events.remove(path); return MockResponse().setResponseCode(204) }
                        set(path, body)
                        if (lose) { lose = false; return MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST) }
                        return MockResponse().setResponseCode(204).apply { if (tells) setHeader("ETag", tag(path)) }
                    }
                }
                return MockResponse().setResponseCode(404)
            }
        }
        web.start()
    }
}
