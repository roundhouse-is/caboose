package app.caboose.agent

import app.caboose.docs.PdfWords
import app.caboose.net.Http
import app.caboose.net.RhException
import app.caboose.net.whole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okio.Buffer
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** web_fetch takes any http or https address, including the home network, localhost and the tailnet: the phone is the user's own. */
object Ssrf {
    fun check(raw: String): HttpUrl {
        val url = raw.trim().toHttpUrlOrNull() ?: throw RhException("Only http and https web addresses can be fetched.")
        if (url.scheme != "http" && url.scheme != "https") throw RhException("Only http and https web addresses can be fetched.")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw RhException("An address with a login in it is not read. Leave the login out.")
        return url
    }
}

/** HTML to readable text: title, body text with light structure, and a short list of links. */
object HtmlText {
    data class Link(val label: String, val url: String)
    /** [more]: the links after the first few and those of the menus, which are no part of [text]. */
    data class Doc(val title: String, val text: String, val links: List<Link>, val more: List<Link> = emptyList())

    private val drop = Regex("(?is)<(script|style|noscript|svg|template|iframe|canvas)\\b[^>]*>.*?</\\1\\s*>")
    private val comments = Regex("(?s)<!--.*?-->")
    /** A site puts whole texts in there, markup included, and the first > of those would end the tag. */
    private val data = Regex("(?i)\\sdata-[\\w-]+=(\"[^\"]*\"|'[^']*')")
    private fun bare(html: String) = data.replace(comments.replace(drop.replace(html, " "), " "), "")
    private val chrome = Regex("(?is)<(nav|header|footer|aside|form)\\b[^>]*>.*?</\\1\\s*>")
    private val title = Regex("(?is)<title\\b[^>]*>(.*?)</title\\s*>")
    private val anchor = Regex("(?is)<a\\b[^>]*?\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))[^>]*>(.*?)</a\\s*>")
    private val block = Regex("(?i)</?(p|div|section|article|main|ul|ol|table|tr|blockquote|pre|figure|figcaption|h[1-6]|dl|dt|dd|details|summary)\\b[^>]*>|<br\\s*/?>|<hr\\s*/?>")
    private val heading = Regex("(?i)<h([1-6])\\b[^>]*>")
    private val li = Regex("(?i)<li\\b[^>]*>")
    private val cell = Regex("(?i)</t[dh]\\s*>")
    private val tag = Regex("(?s)<[^>]*>")
    private val named = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "-", "mdash" to "-", "hellip" to "...", "rsquo" to "'", "lsquo" to "'", "ldquo" to "\"", "rdquo" to "\"", "copy" to "(c)", "middot" to "-", "bull" to "-")

    fun decode(s: String): String = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").replace(s) { m ->
        val g = m.groupValues[1]
        when {
            g.startsWith("#x") -> g.drop(2).toIntOrNull(16)?.let { cp(it) }
            g.startsWith("#") -> g.drop(1).toIntOrNull()?.let { cp(it) }
            else -> named[g.lowercase()]
        } ?: m.value
    }

    private fun cp(c: Int) = if (c in 1..0x10ffff && c !in 0xd800..0xdfff) String(Character.toChars(c)) else ""

    private fun inner(h: String, name: String): String? {
        val r = Regex("(?is)<$name\\b[^>]*>(.*?)</$name\\s*>").find(h) ?: return null
        return r.groupValues[1]
    }

    private fun plain(h: String): String {
        val withBreaks = h
            .replace(heading) { "\n\n" + "#".repeat(minOf(it.groupValues[1].toInt(), 3)) + " " }
            .replace(li, "\n- ")
            .replace(cell, " | ")
            .replace(block, "\n")
        val lines = decode(tag.replace(withBreaks, "")).split('\n').map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }
        val out = StringBuilder()
        var blank = 0
        for (l in lines) {
            if (l.isEmpty() || l == "-" || l == "|") { blank++; continue }
            if (out.isNotEmpty()) out.append(if (blank > 0) "\n\n" else "\n")
            blank = 0
            out.append(l.trimEnd('|', ' '))
        }
        return out.toString()
    }

    /** A whole file as text: title first, nothing taken for the decoration of a web page. */
    fun file(html: String): String {
        val t = title.find(html)?.let { decode(tag.replace(it.groupValues[1], "")).replace(Regex("\\s+"), " ").trim() }.orEmpty()
        val cleaned = bare(html)
        return (if (t.isEmpty()) "" else "# $t\n\n") + plain(inner(cleaned, "body") ?: title.replace(cleaned, " "))
    }

    private const val MORE = 400

    fun convert(html: String, base: String = "", maxLinks: Int = 8): Doc {
        val titleText = title.find(html)?.let { decode(tag.replace(it.groupValues[1], "")).replace(Regex("\\s+"), " ").trim() }.orEmpty()
        val cleaned = bare(html)
        val body = inner(cleaned, "body") ?: cleaned
        // Prefer the page's own main region; drop navigation chrome unless that leaves almost nothing.
        val region = (inner(body, "main") ?: inner(body, "article"))?.takeIf { plain(it).length >= 200 }
            ?: chrome.replace(body, " ").takeIf { plain(it).length >= 200 }
            ?: body
        val baseUrl = base.toHttpUrlOrNull()
        val seen = linkedSetOf<String>()
        val links = mutableListOf<Link>()
        val more = mutableListOf<Link>()
        for (m in anchor.findAll(region) + anchor.findAll(body)) {
            if (more.size >= MORE) break
            val href = decode((m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] })).trim()
            val label = decode(tag.replace(m.groupValues[4], "")).replace(Regex("\\s+"), " ").trim()
            if (href.isEmpty() || href.startsWith("#") || label.length < 2) continue
            val abs = (baseUrl?.resolve(href) ?: href.toHttpUrlOrNull())?.takeIf { it.scheme == "http" || it.scheme == "https" } ?: continue
            val u = abs.newBuilder().fragment(null).build().toString()
            if (seen.add(u)) (if (links.size < maxLinks) links else more) += Link(label.take(80), u)
        }
        return Doc(titleText, plain(region), links, more)
    }
}

/** [status] is not the code of the exception, which speaks of the server. [page] is what the site shows in place of the page, where it is worth a look. */
class PageAnswered(val status: Int, val page: Web.Page? = null) : RhException("The page answered $status.")

/** A site that sends on and on, often because it waits for its cookie. */
class PageLoops : RhException("Too many redirects.")

/** One page, as text. Redirects are followed by hand, up to a small cap. See [WebPages] for the tool. */
object Web {
    /** The markup of a long article is many times its text. */
    const val MAX_BYTES = 3_000_000L
    const val MAX_REDIRECTS = 5
    private const val MAX_PDF = 12_000_000L
    private val gone = setOf(404, 410)
    private const val UA = "Mozilla/5.0 (Android 15; Mobile) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36"

    data class Page(val url: String, val title: String, val text: String, val links: List<HtmlText.Link>, val cut: Boolean,
        /** Little more than a password field. Read from the markup, so it holds in every language. */
        val signIn: Boolean = false,
        val more: List<HtmlText.Link> = emptyList()) { val every get() = links + more }
    private val password = Regex("(?i)<input\\b[^>]*\\btype\\s*=\\s*[\"']?password\\b")
    /** A longer text is a page of its own with a sign-in beside it. */
    private const val SIGN_IN_CHARS = 1_500

    private val client by lazy {
        Http.client.newBuilder().followRedirects(false).followSslRedirects(false)
            .callTimeout(25, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }

    suspend fun page(start: String): Page {
        var url = withContext(Dispatchers.IO) { Ssrf.check(start) }
        var hops = 0
        while (true) {
            val rq = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "text/html,text/plain;q=0.9,*/*;q=0.5").get().build()
            client.newCall(rq).whole { r ->
                if (r.code in setOf(301, 302, 303, 307, 308)) {
                    val loc = r.header("Location") ?: throw RhException("The page redirected nowhere.")
                    if (++hops > MAX_REDIRECTS) throw PageLoops()
                    val next = url.resolve(loc) ?: throw RhException("The page redirected to a bad address.")
                    url = withContext(Dispatchers.IO) { Ssrf.check(next.toString()) }
                    return@whole null
                }
                val body = r.body ?: throw RhException("The page was empty.")
                val type = body.contentType()
                val sub = ((type?.type ?: "text") + "/" + (type?.subtype ?: "plain")).lowercase()
                val isHtml = sub.contains("html")
                if (!r.isSuccessful && !(isHtml && r.code in gone)) throw PageAnswered(r.code)
                if (sub == "application/pdf" && PdfWords.able) return@whole Page(url.toString(), "", pdf(body.source()), emptyList(), false)
                if (!isHtml && !sub.startsWith("text/") && !sub.contains("json") && !sub.contains("xml")) throw RhException("That is not a text page ($sub).")
                val (bytes, cut) = withContext(Dispatchers.IO) { readCapped(body.source()) }
                val raw = String(bytes, type?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
                val doc = if (isHtml) HtmlText.convert(raw, url.toString()) else HtmlText.Doc("", (if (sub.contains("json")) Forecast.read(raw) else null) ?: raw.trim(), emptyList())
                Page(url.toString(), doc.title, doc.text, doc.links, cut, signIn = isHtml && doc.text.length < SIGN_IN_CHARS && password.containsMatchIn(raw), more = doc.more)
                    .also { if (!r.isSuccessful) throw PageAnswered(r.code, it) }
            }?.let { return it }
        }
    }

    /** Timetables, price lists and forms of offices. The reader of Android wants a file. */
    private suspend fun pdf(src: okio.BufferedSource): String = withContext(Dispatchers.IO) {
        val (bytes, cut) = readCapped(src, MAX_PDF)
        if (cut) throw RhException("That PDF is too large to read here.")
        val f = java.io.File.createTempFile("page", ".pdf")
        val d = try { f.writeBytes(bytes); android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfWords.read(fd) { _, _ -> } } }
            catch (e: SecurityException) { throw RhException("That PDF is locked with a password.") } catch (e: java.io.IOException) { throw RhException("That PDF could not be read.") } finally { f.delete() }
        d.pages.withIndex().filter { it.value.isNotBlank() }.joinToString("\n\n") { (i, t) -> "# Page ${i + 1}\n$t" }.ifEmpty { throw RhException("That PDF has no words in it, only pictures.") }
    }

    internal fun readCapped(src: okio.BufferedSource, most: Long = MAX_BYTES): Pair<ByteArray, Boolean> {
        val buf = Buffer()
        while (buf.size < most) { if (src.read(buf, minOf(8192L, most - buf.size)) < 0) return buf.readByteArray() to false }
        return buf.readByteArray() to !src.exhausted()
    }

    /** The whole page. */
    fun render(p: Page): String = ((if (p.title.isNotBlank()) "Title: ${p.title}\n" else "") + "URL: ${p.url}\n\n" + p.text + links(p)).trimEnd()
    fun links(p: Page): String = if (p.links.isEmpty()) "" else "\n\nLinks:" + p.links.joinToString("") { "\n- ${it.label}: ${it.url}" }
}
