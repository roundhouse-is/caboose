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

    private data class Tag(val name: String, val attrs: Map<String, String>, val selfClose: Boolean, val end: Int)
    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")
    private val RAW = setOf("script", "style", "noscript", "template", "head")
    private val DROP = RAW + setOf("svg", "iframe", "canvas", "object", "embed", "button")
    private val KEEP = setOf("body", "h1", "h2", "h3", "h4", "h5", "h6", "p", "div", "section", "article", "main", "ul", "ol", "li", "table", "tr", "td", "th",
        "blockquote", "pre", "code", "figure", "figcaption", "dl", "dt", "dd", "details", "summary", "br", "hr", "a")
    private val CHROME = setOf("nav", "header", "footer", "aside", "form")
    private val DROP_ROLE = setOf("navigation", "banner", "contentinfo", "complementary", "menu", "menubar", "tooltip", "dialog", "alertdialog", "button")
    private val STYLE_HIDDEN = Regex("(?i)(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden)")
    private val WORDS = Regex("\\s+")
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

    private fun closeTag(s: String, at: Int): Pair<String, Int>? {
        var i = at + 2
        while (i < s.length && s[i].isWhitespace()) i++
        val start = i
        while (i < s.length && (s[i].isLetterOrDigit() || s[i] == ':' || s[i] == '-')) i++
        if (i == start) return null
        val name = s.substring(start, i).lowercase()
        while (i < s.length && s[i] != '>') i++
        return name to (if (i < s.length) i + 1 else s.length)
    }

    private fun startTag(s: String, at: Int): Tag? {
        var i = at + 1
        val start = i
        while (i < s.length && (s[i].isLetterOrDigit() || s[i] == ':' || s[i] == '-')) i++
        if (i == start) return null
        val name = s.substring(start, i).lowercase()
        val attrs = HashMap<String, String>()
        var selfClose = false
        while (i < s.length) {
            while (i < s.length && s[i].isWhitespace()) i++
            if (i >= s.length) break
            if (s[i] == '>') return Tag(name, attrs, selfClose, i + 1)
            if (s[i] == '/' && i + 1 < s.length && s[i + 1] == '>') return Tag(name, attrs, true, i + 2)
            if (s[i] == '/') { i++; continue }
            val an = i
            while (i < s.length && !s[i].isWhitespace() && s[i] != '=' && s[i] != '>' && s[i] != '/') i++
            if (i == an) { i++; continue }
            val attr = s.substring(an, i).lowercase()
            while (i < s.length && s[i].isWhitespace()) i++
            var value = ""
            if (i < s.length && s[i] == '=') {
                i++
                while (i < s.length && s[i].isWhitespace()) i++
                if (i < s.length && (s[i] == '"' || s[i] == '\'')) {
                    val q = s[i]; i++; val vs = i
                    while (i < s.length && s[i] != q) i++
                    value = s.substring(vs, i)
                    if (i < s.length) i++
                } else {
                    val vs = i
                    while (i < s.length && !s[i].isWhitespace() && s[i] != '>') i++
                    value = s.substring(vs, i)
                }
            }
            attrs[attr] = value
        }
        return Tag(name, attrs, selfClose, s.length)
    }

    private fun selfClosing(t: Tag) = t.selfClose || t.name in VOID

    private fun skipElement(s: String, afterStart: Int, name: String, closed: Boolean): Int {
        if (closed) return afterStart
        if (name in RAW) {
            var i = afterStart
            while (i < s.length) {
                val j = s.indexOf("</", i)
                if (j < 0) return s.length
                val c = closeTag(s, j)
                if (c == null) { i = j + 2; continue }
                if (c.first == name) return c.second
                i = c.second
            }
            return s.length
        }
        var depth = 1
        var i = afterStart
        while (i < s.length) {
            val j = s.indexOf('<', i)
            if (j < 0) return s.length
            if (s.startsWith("<!--", j)) {
                val e = s.indexOf("-->", j + 4)
                i = if (e < 0) s.length else e + 3
                continue
            }
            if (s.startsWith("</", j)) {
                val c = closeTag(s, j)
                if (c == null) { i = j + 1; continue }
                if (c.first == name) { depth--; if (depth == 0) return c.second }
                i = c.second
            } else {
                val t = startTag(s, j)
                if (t == null) { i = j + 1; continue }
                if (t.name == name && !selfClosing(t)) depth++
                i = t.end
            }
        }
        return s.length
    }

    private fun drop(name: String, attrs: Map<String, String>): Boolean {
        if (name in DROP) return true
        if ("hidden" in attrs || "inert" in attrs) return true
        if (attrs["aria-hidden"]?.trim()?.equals("true", true) == true) return true
        if (STYLE_HIDDEN.containsMatchIn(attrs["style"].orEmpty())) return true
        if (attrs["class"]?.split(WORDS)?.any { it.equals("hidden", true) || it.equals("sr-only", true) || it.equals("invisible", true) } == true) return true
        if (attrs["role"]?.trim()?.lowercase() in DROP_ROLE) return true
        return false
    }

    private fun encodeAttr(s: String) = s.replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    /** Script, styles, templates, JSON islands and hidden parts are gone, and the remaining tags are simple and safe to read. */
    private fun clean(html: String): String {
        val out = StringBuilder(html.length)
        var i = 0
        var pre = 0
        while (i < html.length) {
            val lt = html.indexOf('<', i)
            if (lt < 0) { out.append(html, i, html.length); break }
            if (lt > i) out.append(html, i, lt)
            if (html.startsWith("<!--", lt)) {
                val e = html.indexOf("-->", lt + 4)
                i = if (e < 0) html.length else e + 3
                continue
            }
            if (html.startsWith("<!", lt) || html.startsWith("<?", lt)) {
                val e = html.indexOf('>', lt + 2)
                i = if (e < 0) html.length else e + 1
                continue
            }
            if (html.startsWith("</", lt)) {
                val c = closeTag(html, lt)
                if (c == null) { out.append('<'); i = lt + 1; continue }
                if (c.first in KEEP && !(c.first == "code" && pre > 0)) {
                    if (c.first == "pre") pre = (pre - 1).coerceAtLeast(0)
                    out.append("</").append(c.first).append('>')
                }
                i = c.second
                continue
            }
            val t = startTag(html, lt)
            if (t == null) { out.append('<'); i = lt + 1; continue }
            if (drop(t.name, t.attrs)) { i = skipElement(html, t.end, t.name, selfClosing(t)); continue }
            if (t.name in KEEP) {
                if (t.name == "a") {
                    val href = t.attrs["href"]
                    if (href != null) out.append("<a href=\"").append(encodeAttr(href)).append("\">")
                } else if (t.name == "br" || t.name == "hr") {
                    out.append('<').append(t.name).append('>')
                } else if (!(t.name == "code" && pre > 0)) {
                    out.append('<').append(t.name).append('>')
                    if (t.name == "pre") pre++
                    if (t.selfClose && t.name !in VOID) out.append("</").append(t.name).append('>')
                }
            }
            i = t.end
        }
        return out.toString()
    }

    private fun noChrome(html: String): String {
        val out = StringBuilder(html.length)
        var i = 0
        while (i < html.length) {
            val lt = html.indexOf('<', i)
            if (lt < 0) { out.append(html, i, html.length); break }
            if (lt > i) out.append(html, i, lt)
            if (html.startsWith("</", lt)) {
                val c = closeTag(html, lt)
                if (c == null) { out.append('<'); i = lt + 1; continue }
                if (c.first !in CHROME) out.append("</").append(c.first).append('>')
                i = c.second
                continue
            }
            val t = startTag(html, lt)
            if (t == null) { out.append('<'); i = lt + 1; continue }
            if (t.name in CHROME) { i = skipElement(html, t.end, t.name, selfClosing(t)); continue }
            if (t.name == "a") {
                val href = t.attrs["href"]
                if (href != null) out.append("<a href=\"").append(encodeAttr(href)).append("\">")
            } else if (t.name == "br" || t.name == "hr") out.append('<').append(t.name).append('>')
            else if (t.name in KEEP) {
                out.append('<').append(t.name).append('>')
                if (t.selfClose && t.name !in VOID) out.append("</").append(t.name).append('>')
            }
            i = t.end
        }
        return out.toString()
    }

    private fun inner(h: String, name: String): String? {
        var i = 0
        var from = -1
        var depth = 0
        while (i < h.length) {
            val j = h.indexOf('<', i)
            if (j < 0) break
            if (h.startsWith("</", j)) {
                val c = closeTag(h, j)
                if (c == null) { i = j + 1; continue }
                if (c.first == name && from >= 0) {
                    depth--
                    if (depth == 0) return h.substring(from, j)
                }
                i = c.second
            } else {
                val t = startTag(h, j)
                if (t == null) { i = j + 1; continue }
                if (t.name == name) {
                    if (from < 0) {
                        if (selfClosing(t)) return ""
                        from = t.end; depth = 1
                    } else if (!selfClosing(t)) depth++
                }
                i = t.end
            }
        }
        return null
    }

    private fun pageText(h0: String): String {
        val blocks = mutableListOf<String>()
        var h = Regex("(?is)<table>(.*?)</table\\s*>").replace(h0) { m ->
            val t = markdownTable(m.groupValues[1])
            if (t.isEmpty()) " " else { blocks += t; "\n\n\u0000T${blocks.size - 1}\u0000\n\n" }
        }
        h = Regex("(?is)<pre>(.*?)</pre\\s*>").replace(h) { m ->
            val code = decode(tag.replace(m.groupValues[1], "")).replace("\r", "").trim('\n')
            blocks += "```\n$code\n```"; "\n\n\u0000T${blocks.size - 1}\u0000\n\n"
        }
        h = Regex("(?is)<code>(.*?)</code\\s*>").replace(h) { m ->
            val code = decode(tag.replace(m.groupValues[1], "")).replace(WORDS, " ").trim()
            blocks += "`$code`"; "\u0000I${blocks.size - 1}\u0000"
        }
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
        var result = out.toString()
        result = Regex("\u0000([TI])(\\d+)\u0000").replace(result) { blocks[it.groupValues[2].toInt()] }
        return result.trim()
    }

    private fun markdownTable(inner: String): String {
        val rows = Regex("(?is)<tr>(.*?)</tr\\s*>").findAll(inner).map { r ->
            Regex("(?is)<t[dh]>(.*?)</t[dh]\\s*>").findAll(r.groupValues[1]).map { c ->
                decode(tag.replace(c.groupValues[1], "")).replace(WORDS, " ").trim().replace("|", "\\|")
            }.toList()
        }.filter { it.isNotEmpty() }.toList()
        if (rows.isEmpty()) return ""
        val cols = rows.first().size
        if (cols == 0) return ""
        val head = rows.first().map { it }
        val sep = List(cols) { "---" }
        return (listOf(head, sep) + rows.drop(1)).joinToString("\n") { r -> "| " + List(cols) { r.getOrElse(it) { "" } }.joinToString(" | ") + " |" }
    }

    private fun inline(h: String): String = decode(tag.replace(h, "")).replace(WORDS, " ").trim()

    /** A whole file as text: title first, nothing taken for the decoration of a web page. */
    fun file(html: String): String {
        val t = title.find(html)?.let { inline(it.groupValues[1]) }.orEmpty()
        val cleaned = clean(html)
        return (if (t.isEmpty()) "" else "# $t\n\n") + pageText(inner(cleaned, "body") ?: title.replace(cleaned, " "))
    }

    private const val MORE = 400

    fun convert(html: String, base: String = "", maxLinks: Int = 8): Doc {
        val titleText = title.find(html)?.let { inline(it.groupValues[1]) }.orEmpty()
        val cleaned = clean(html)
        val body = inner(cleaned, "body") ?: cleaned
        val candidates = listOfNotNull(inner(body, "article"), inner(body, "main"))
        var regionHtml: String? = null
        var textHtml: String? = null
        for (r in candidates) {
            val stripped = noChrome(r)
            if (pageText(stripped).length >= 200) { regionHtml = r; textHtml = stripped; break }
        }
        if (textHtml == null) {
            val stripped = noChrome(body)
            if (pageText(stripped).length >= 200) { regionHtml = body; textHtml = stripped }
            else { regionHtml = body; textHtml = body }
        }
        val region = regionHtml.orEmpty()
        val baseUrl = base.toHttpUrlOrNull()
        val seen = linkedSetOf<String>()
        val links = mutableListOf<Link>()
        val more = mutableListOf<Link>()
        for (m in anchor.findAll(region) + anchor.findAll(body)) {
            if (more.size >= MORE) break
            val href = decode((m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] })).trim()
            val label = inline(m.groupValues[4])
            if (href.isEmpty() || href.startsWith("#") || label.length < 2) continue
            val abs = (baseUrl?.resolve(href) ?: href.toHttpUrlOrNull())?.takeIf { it.scheme == "http" || it.scheme == "https" } ?: continue
            val u = abs.newBuilder().fragment(null).build().toString()
            if (seen.add(u)) (if (links.size < maxLinks) links else more) += Link(label.take(80), u)
        }
        return Doc(titleText, pageText(textHtml.orEmpty()), links, more)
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
                val body = r.body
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
