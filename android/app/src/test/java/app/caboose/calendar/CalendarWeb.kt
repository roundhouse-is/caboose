package app.caboose.calendar

import okhttp3.Credentials
import okhttp3.Headers.Companion.toHeaders
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.Collections

/** Several invented hosts behind one client, each recorded with the login that reached it. Nothing leaves the test. */
class CalendarWeb(private val user: String, private val password: String) {
    data class Seen(val method: String, val url: String, val login: String?)
    data class Reply(val code: Int, val body: String = "", val headers: Map<String, String> = emptyMap())

    val seen: MutableList<Seen> = Collections.synchronizedList(ArrayList())
    private val hosts = HashMap<String, (Request) -> Reply>()
    val client = CalDav(OkHttpClient.Builder().addInterceptor { chain ->
        val r = chain.request()
        seen += Seen(r.method, r.url.toString(), r.header("Authorization"))
        val a = hosts[place(r)]?.invoke(r) ?: throw java.io.IOException("no such host")
        Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(a.code).message("X").headers(a.headers.toHeaders())
            .body(a.body.toResponseBody((a.headers["Content-Type"] ?: "text/html").toMediaType())).build()
    }.build())

    private fun place(r: Request) = r.url.host + if (r.url.port == 443) "" else ":${r.url.port}"

    /** Who got the login, each place once. */
    val told: Set<String> get() = seen.filter { it.login != null }.map { it.url.substringAfter("://").substringBefore('/') }.toSet()
    fun asked(host: String) = seen.count { it.url.substringAfter("://").substringBefore('/') == host }

    fun site(host: String, code: Int = 404, body: String = "<html><body>Welcome</body></html>") { hosts[host] = { Reply(code, body) } }
    fun moves(host: String, to: String, code: Int = 301) { hosts[host] = { Reply(code, headers = mapOf("Location" to to)) } }
    fun answers(host: String, reply: (Request) -> Reply) { hosts[host] = reply }

    /** A calendar server, [open] when it asks for no login. [home] and [calendar] may name other hosts. [says] is how it tells that it serves calendars when it wants a login. */
    fun calendars(host: String, home: String = "/home/", calendar: String = "/home/work/", name: String = "Work", open: Boolean = false, says: Map<String, String> = mapOf("DAV" to "1, 3, calendar-access"), refusal: String = "") {
        hosts[host] = { r ->
            val path = r.url.encodedPath
            if (!open && r.header("Authorization") != Credentials.basic(user, password, Charsets.UTF_8)) Reply(401, refusal, mapOf("WWW-Authenticate" to "Basic realm=\"calendars\"") + says)
            else when (r.method) {
                "PROPFIND" -> when {
                    path == "/.well-known/caldav" -> xml(prop(path, "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>"))
                    path == "/principal/" -> xml(prop(path, "<c:calendar-home-set><d:href>$home</d:href></c:calendar-home-set>"))
                    else -> xml(prop(calendar, "<d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>$name</d:displayname>"))
                }
                "REPORT" -> xml("")
                "PUT" -> Reply(201)
                "DELETE" -> Reply(204)
                else -> Reply(405)
            }
        }
    }

    private fun prop(href: String, props: String) = "<d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    private fun xml(responses: String) = Reply(207, "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\">$responses</d:multistatus>", mapOf("Content-Type" to "application/xml"))
}
