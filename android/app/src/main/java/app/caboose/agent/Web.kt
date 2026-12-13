package app.caboose.agent

import app.caboose.net.Http
import app.caboose.net.RhException
import app.caboose.net.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okio.Buffer
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Keeps fetches on the public internet. A page address chosen by a model, or by a page a model read, must
 * never reach the phone's own services, the home network or the tailnet.
 */
object Ssrf {
    /** Loopback, private, link-local, shared (carrier NAT and tailnet), multicast, unspecified and reserved ranges, v4 and v6. */
    fun blocked(a: InetAddress): Boolean {
        val b = a.address
        if (b.size == 16) {
            // Java already turns an IPv4-mapped IPv6 address into an Inet4Address, so those are judged as IPv4 below.
            val first = b[0].toInt() and 0xff
            val second = b[1].toInt() and 0xff
            return a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress ||
                (first and 0xfe) == 0xfc || // fc00::/7 unique local
                (first == 0x20 && second == 0x01 && b[2].toInt() == 0x0d && b[3].toInt() == 0xb8.toByte().toInt()) // documentation
        }
        val o = IntArray(4) { b[it].toInt() and 0xff }
        return a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress ||
            o[0] == 0 || o[0] >= 240 ||
            (o[0] == 100 && o[1] in 64..127) ||
            (o[0] == 192 && o[1] == 0 && o[2] == 0) ||
            (o[0] == 198 && o[1] in 18..19)
    }

    private val localNames = Regex("(^|\\.)(localhost|local|internal|lan|home|corp|intranet|home\\.arpa)$")

    /** Returns the parsed URL or throws. [resolve] is injectable so the rules can be tested without a network. */
    fun check(raw: String, resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): HttpUrl {
        val url = raw.trim().toHttpUrlOrNull() ?: throw RhException("Only http and https web addresses can be fetched.")
        if (url.scheme != "http" && url.scheme != "https") throw RhException("Only http and https web addresses can be fetched.")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw RhException("Addresses with a login in them are not fetched.")
        val host = url.host.trim('[', ']').lowercase().trimEnd('.')
        if (host.isEmpty() || localNames.containsMatchIn(host)) throw RhException("That address is on a private network.")
        val addrs = try { resolve(host) } catch (e: java.io.IOException) { throw RhException("Could not find $host.") }
        if (addrs.isEmpty()) throw RhException("Could not find $host.")
        if (addrs.any { blocked(it) }) throw RhException("That address is on a private network.")
        return url
    }

    /** Runs on every connection, so a name that changes its answer between the check and the connect is still stopped. */
    object GuardedDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            if (all.any { blocked(it) }) throw java.net.UnknownHostException("blocked: private network")
            return all
        }
    }
}

/** HTML to readable text: title, body text with light structure, and a short list of links. */
object HtmlText {
    data class Link(val label: String, val url: String)
    data class Doc(val title: String, val text: String, val links: List<Link>)

    private val drop = Regex("(?is)<(script|style|noscript|svg|template|iframe|canvas)\\b[^>]*>.*?</\\1\\s*>")
    private val comments = Regex("(?s)<!--.*?-->")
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

    fun convert(html: String, base: String = "", maxLinks: Int = 8): Doc {
        val titleText = title.find(html)?.let { decode(tag.replace(it.groupValues[1], "")).replace(Regex("\\s+"), " ").trim() }.orEmpty()
        val cleaned = comments.replace(drop.replace(html, " "), " ")
        val body = inner(cleaned, "body") ?: cleaned
        // Prefer the page's own main region; drop navigation chrome unless that leaves almost nothing.
        val region = (inner(body, "main") ?: inner(body, "article"))?.takeIf { plain(it).length >= 200 }
            ?: chrome.replace(body, " ").takeIf { plain(it).length >= 200 }
            ?: body
        val baseUrl = base.toHttpUrlOrNull()
        val seen = linkedSetOf<String>()
        val links = mutableListOf<Link>()
        for (m in anchor.findAll(region)) {
            if (links.size >= maxLinks) break
            val href = decode((m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] })).trim()
            val label = decode(tag.replace(m.groupValues[4], "")).replace(Regex("\\s+"), " ").trim()
            if (href.isEmpty() || href.startsWith("#") || label.length < 2) continue
            val abs = (baseUrl?.resolve(href) ?: href.toHttpUrlOrNull())?.takeIf { it.scheme == "http" || it.scheme == "https" } ?: continue
            val u = abs.newBuilder().fragment(null).build().toString()
            if (seen.add(u)) links += Link(label.take(80), u)
        }
        return Doc(titleText, plain(region), links)
    }
}

/** web_fetch: one page, as text. Redirects are followed by hand so every hop passes the guard. */
object Web {
    const val MAX_BYTES = 1_000_000L
    const val MAX_REDIRECTS = 5
    private const val UA = "Mozilla/5.0 (Android 15; Mobile) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36"

    data class Page(val url: String, val title: String, val text: String, val links: List<HtmlText.Link>, val cut: Boolean)

    private val client by lazy {
        Http.client.newBuilder().followRedirects(false).followSslRedirects(false).dns(Ssrf.GuardedDns)
            .callTimeout(25, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }

    suspend fun page(start: String): Page {
        var url = withContext(Dispatchers.IO) { Ssrf.check(start) }
        var hops = 0
        while (true) {
            val rq = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "text/html,text/plain;q=0.9,*/*;q=0.5").get().build()
            client.newCall(rq).await().use { r ->
                if (r.code in setOf(301, 302, 303, 307, 308)) {
                    val loc = r.header("Location") ?: throw RhException("The page redirected nowhere.")
                    if (++hops > MAX_REDIRECTS) throw RhException("Too many redirects.")
                    val next = url.resolve(loc) ?: throw RhException("The page redirected to a bad address.")
                    url = withContext(Dispatchers.IO) { Ssrf.check(next.toString()) }
                    return@use
                }
                if (!r.isSuccessful) throw RhException("The page answered ${r.code}.")
                val body = r.body ?: throw RhException("The page was empty.")
                val type = body.contentType()
                val sub = ((type?.type ?: "text") + "/" + (type?.subtype ?: "plain")).lowercase()
                val isHtml = sub.contains("html")
                if (!isHtml && !sub.startsWith("text/") && !sub.contains("json") && !sub.contains("xml")) throw RhException("That is not a text page ($sub).")
                val (bytes, cut) = withContext(Dispatchers.IO) { readCapped(body.source()) }
                val raw = String(bytes, type?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
                val doc = if (isHtml) HtmlText.convert(raw, url.toString()) else HtmlText.Doc("", raw.trim(), emptyList())
                return Page(url.toString(), doc.title, doc.text, doc.links, cut)
            }
        }
    }

    internal fun readCapped(src: okio.BufferedSource): Pair<ByteArray, Boolean> {
        val buf = Buffer()
        while (buf.size < MAX_BYTES) { if (src.read(buf, minOf(8192L, MAX_BYTES - buf.size)) < 0) return buf.readByteArray() to false }
        return buf.readByteArray() to !src.exhausted()
    }

    fun render(p: Page, maxChars: Int = 12_000): String = buildString {
        if (p.title.isNotBlank()) append("Title: ").append(p.title).append('\n')
        append("URL: ").append(p.url).append("\n\n")
        append(p.text.take(maxChars))
        if (p.text.length > maxChars || p.cut) append("\n[page cut short]")
        if (p.links.isNotEmpty()) { append("\n\nLinks:\n"); p.links.forEach { append("- ").append(it.label).append(": ").append(it.url).append('\n') } }
    }.trimEnd()

    suspend fun fetch(url: String): String = render(page(url))
}
