package app.caboose.agent

import app.caboose.docs.PdfWords
import app.caboose.net.Http
import app.caboose.net.PrivacyHeaders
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
    /**
     * [raw] as an address with its beginning, which people and models leave out: `library.example/hours` is on https. An IP address or a name
     * of the home network needs its `http://`, since https is mostly wrong there. What is no address stays as it is.
     */
    fun whole(raw: String): String = raw.trim().let { t -> "https://$t".takeIf { Addresses.isShort(t) && PageReading.isPublic(it) } ?: t }

    fun check(raw: String): HttpUrl {
        val url = whole(raw).toHttpUrlOrNull() ?: throw RhException("Only http and https web addresses can be fetched.")
        if (url.scheme != "http" && url.scheme != "https") throw RhException("Only http and https web addresses can be fetched.")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) throw RhException("An address with a login in it is not read. Leave the login out.")
        return url
    }
}

/** HTML to readable text: title, body text with light structure, and a short list of links. */
object HtmlText {
    data class Link(val label: String, val url: String)
    /** [more]: the links after the first few and those of the menus, which are no part of [text]. */
    data class Doc(val title: String, val text: String, val links: List<Link>, val more: List<Link> = emptyList(),
        val pictures: List<Picture> = emptyList(),
        /** The words of the page that are no part of [text]: menus, forms, footers, comments. */
        val beside: String = "",
        /** Phone, mail and hours that stand in [beside]. */
        val contact: String = "") {
        /** [text] with [contact], for a reader that looks for facts. */
        val facts get() = withContact(text, contact)
    }
    /** One picture of the main part, in page order. [alt] is the image's alt text, [caption] its figure caption. */
    data class Picture(val address: String, val alt: String, val caption: String, val figure: Boolean) {
        val words get() = caption.ifBlank { alt }.trim()
    }

    private data class Tag(val name: String, val attrs: Map<String, String>, val selfClose: Boolean, val end: Int)
    private val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")
    /** Their content is no markup: only their own end tag ends them. */
    private val RAW = setOf("script", "style", "noscript", "template", "iframe")
    private val DROP = RAW + setOf("head", "svg", "canvas", "object", "embed", "button")
    /** What a person fills in. Of a page none of it is an article, and [MainPart] learns where the fields are. */
    private val FIELD = setOf("select", "textarea", "datalist")
    private val INPUT = setOf("", "text", "email", "password", "tel", "url")
    private val PERSONAL = setOf("email", "password", "tel")
    private val IN_HEAD = setOf("title", "meta", "link", "base", "style", "script", "noscript", "template")
    private val KEEP = setOf("body", "h1", "h2", "h3", "h4", "h5", "h6", "p", "div", "section", "article", "main", "ul", "ol", "li", "table", "tr", "td", "th",
        "blockquote", "pre", "code", "figure", "figcaption", "dl", "dt", "dd", "details", "summary", "br", "hr", "a", "nav", "header", "footer", "aside", "form")
    /** Elements that a browser never puts inside a drawing: one that begins there ends the drawing. */
    private val NOT_DRAWN = KEEP - "a" + setOf("span", "img", "b", "i", "em", "strong", "small")
    /** Elements that end where the next of their kind begins, with those that hold them. */
    private val ENDS = mapOf("li" to setOf("ul", "ol"), "tr" to setOf("table"), "td" to setOf("tr", "table"), "th" to setOf("tr", "table"), "dt" to setOf("dl"), "dd" to setOf("dl"))
    private val AFTER_P = KEEP - setOf("a", "code", "br", "body", "li", "td", "th", "tr", "dt", "dd", "figcaption", "summary")
    private val CELLS = setOf("td", "th"); private val TERMS = setOf("dt", "dd")
    /** Whether the start of [next] ends an open [name] whose end tag was left out. */
    private fun endsBefore(name: String, next: String, inside: Map<String, Int>): Boolean {
        if (name == "p") return next in AFTER_P
        val holders = ENDS[name] ?: return false
        return (next == name || name in CELLS && next in CELLS || name in TERMS && next in TERMS) && holders.none { (inside[it] ?: 0) > 0 }
    }
    /** An end tag of these does not end a block that stands inside them. */
    private val INLINE = setOf("a", "span", "b", "i", "em", "strong", "small", "code", "label", "p")
    /**
     * A dialog that asks something is no part of the article. Only `<dialog>`, the dialog roles and `aria-modal` mark it:
     * class and id names are left to the decision model, and own files keep all of it.
     */
    private val DIALOG_ROLE = setOf("dialog", "alertdialog")
    private fun overlay(name: String, attrs: Map<String, String>): Boolean {
        if (name == "dialog") return true
        if (attrs["role"]?.trim()?.lowercase() in DIALOG_ROLE) return true
        if (attrs["aria-modal"]?.trim()?.lowercase() == "true") return true
        return false
    }
    private val DROP_ROLE = setOf("navigation", "banner", "contentinfo", "complementary", "menu", "menubar", "tooltip", "dialog", "alertdialog", "button")
    private val STYLE_HIDDEN = Regex("(?i)(?:display\\s*:\\s*none|visibility\\s*:\\s*hidden)")
    private val WORDS = Regex("\\s+")
    private val title = Regex("(?is)<title\\b[^>]*>(.*?)</title\\s*>")
    private val anchor = Regex("(?is)<a\\b[^>]*?\\bhref\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))[^>]*>(.*?)</a\\s*>")
    private val block = Regex("(?i)</?(p|div|section|article|main|ul|ol|table|tr|blockquote|pre|figure|figcaption|h[1-6]|dl|dt|dd|details|summary)\\b[^>]*>|<br\\s*/?>|<hr\\s*/?>")
    private val heading = Regex("(?i)<h([1-6])\\b[^>]*>")
    private val li = Regex("(?i)<li\\b[^>]*>")
    private val cell = Regex("(?i)</t[dh]\\s*>")
    /** A "<" of the text, as in "a < b", begins no tag. */
    private val tag = Regex("<[^<>]*>")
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

    /**
     * Where an element that is left out ends. One that is never closed ends with the element around it, as in a browser: [open] counts what
     * is open there. A single icon without its end tag would otherwise take the rest of the page with it.
     */
    private fun skipElement(s: String, afterStart: Int, name: String, closed: Boolean, open: Map<String, Int>): Int {
        if (closed) return afterStart
        if (name in RAW) {
            var i = afterStart
            while (true) {
                val j = s.indexOf("</$name", i, ignoreCase = true)
                if (j < 0) return s.length
                i = j + 2 + name.length
                if (i >= s.length || s[i].isWhitespace() || s[i] == '>' || s[i] == '/') return closeTag(s, j)?.second ?: s.length
            }
        }
        val inside = HashMap<String, Int>()
        inside[name] = 1
        var i = afterStart
        while (i < s.length) {
            val j = s.indexOf('<', i)
            if (j < 0) return s.length
            if (s.startsWith("<!--", j)) {
                val e = s.indexOf("-->", j + 2)
                i = if (e < 0) s.length else e + 3
                continue
            }
            if (s.startsWith("</", j)) {
                val c = closeTag(s, j)
                if (c == null) { i = j + 1; continue }
                val n = inside[c.first] ?: 0
                if (n > 0) {
                    inside[c.first] = n - 1
                    if (n == 1 && c.first == name) return c.second
                } else if ((open[c.first] ?: 0) > 0 && (c.first !in INLINE || name in INLINE || name == "svg")) return j
                i = c.second
            } else {
                val t = startTag(s, j)
                if (t == null) { i = j + 1; continue }
                if (name == "head" && t.name !in IN_HEAD || endsBefore(name, t.name, inside)) return j
                if (name == "svg" && t.name in NOT_DRAWN && (inside["foreignobject"] ?: 0) == 0) return j
                if (t.name in RAW) { i = skipElement(s, t.end, t.name, t.selfClose && name == "svg", open); continue }
                if (!selfClosing(t)) inside[t.name] = (inside[t.name] ?: 0) + 1
                i = t.end
            }
        }
        return s.length
    }

    private fun drop(name: String, attrs: Map<String, String>, dialogs: Boolean = true): Boolean {
        // Many sites hide the whole page until their scripts have run.
        if (name == "body" || name == "html") return false
        if (dialogs && name in FIELD) return true
        if (name in DROP || (dialogs && overlay(name, attrs))) return true
        if (hidden(attrs)) return true
        val role = attrs["role"]?.trim()?.lowercase()
        if (role in DROP_ROLE && (dialogs || role !in DIALOG_ROLE)) return true
        return false
    }

    private fun hidden(attrs: Map<String, String>): Boolean {
        if ("hidden" in attrs || "inert" in attrs) return true
        if (attrs["aria-hidden"]?.trim()?.equals("true", true) == true) return true
        if (STYLE_HIDDEN.containsMatchIn(attrs["style"].orEmpty())) return true
        if (attrs["class"]?.split(WORDS)?.any { it.equals("hidden", true) || it.equals("sr-only", true) || it.equals("invisible", true) } == true) return true
        return false
    }

    /** More choices than this are a list of countries or years, not the sizes of a shoe. */
    private const val CHOICES = 20
    private val option = Regex("(?i)<option\\b[^>]*>([^<]*)")
    private fun choices(html: String, from: Int, to: Int): String {
        if (from >= to) return ""
        val all = option.findAll(html.substring(from, to)).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.take(CHOICES + 1).toList()
        return if (all.isEmpty() || all.size > CHOICES) "" else "<ul>" + all.joinToString("") { "<li>" + it.replace(">", "&gt;") + "</li>" } + "</ul>"
    }

    private fun encodeAttr(s: String) = s.replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    private fun imgMarkup(attrs: Map<String, String>) = "<img src=\"" + encodeAttr(attrs["src"].orEmpty()) + "\" alt=\"" + encodeAttr(attrs["alt"].orEmpty()) + "\">"

    /** The address nearest 1024 px wide, else the lazy one, else src. */
    private fun imageSrc(attrs: Map<String, String>): String {
        val set = attrs["srcset"].orEmpty()
        if (set.isNotBlank()) {
            var best: String? = null; var bestGap = Int.MAX_VALUE
            for (part in set.split(',')) {
                val bits = part.trim().split(Regex("\\s+"))
                val url = bits.firstOrNull().orEmpty()
                if (url.isEmpty()) continue
                val w = bits.drop(1).firstOrNull { it.endsWith("w", true) }?.dropLast(1)?.toIntOrNull()
                if (w != null) { val gap = kotlin.math.abs(w - 1024); if (gap < bestGap) { bestGap = gap; best = url } }
                else if (best == null) best = url
            }
            best?.let { return it }
        }
        return attrs["data-src"]?.takeIf { it.isNotBlank() } ?: attrs["src"].orEmpty()
    }

    private fun sizePx(v: String?): Int? = v?.trim()?.lowercase()?.removeSuffix("px")?.trim()?.toIntOrNull()

    private fun imageTag(attrs: Map<String, String>): String? {
        val role = attrs["role"]?.trim()?.lowercase()
        if (role == "presentation" || role == "none") return null
        val altPresent = "alt" in attrs
        val alt = decode(attrs["alt"].orEmpty()).trim()
        if (altPresent && alt.isEmpty()) return null
        val w = sizePx(attrs["width"]); val h = sizePx(attrs["height"])
        if (w != null && w < 120 || h != null && h < 120) return null
        val src = decode(imageSrc(attrs)).trim()
        if (src.isEmpty() || src.startsWith("data:", true)) return null
        val path = src.substringBefore('?').substringBefore('#').lowercase()
        if (path.endsWith(".svg") || path.endsWith(".ico")) return null
        return imgMarkup(mapOf("src" to src, "alt" to alt))
    }

    private fun tinySvg(attrs: Map<String, String>): Boolean {
        val w = sizePx(attrs["width"]); val h = sizePx(attrs["height"])
        if (w != null && w < 120 || h != null && h < 120) return true
        val vb = attrs["viewbox"]?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }
        return vb != null && vb.size == 4 && (vb[2] < 120 || vb[3] < 120)
    }

    private fun svgCaption(inner: String, attrs: Map<String, String>): String? {
        val label = decode(attrs["aria-label"].orEmpty()).trim()
        if (label.isNotEmpty()) return label
        if (tinySvg(attrs)) return null
        val t = Regex("(?is)<title\\b[^>]*>(.*?)</title\\s*>").find(inner)?.groupValues?.get(1) ?: return null
        return decode(tag.replace(t, "")).replace(WORDS, " ").trim().takeIf { it.isNotEmpty() }
    }

    /** Script, styles, templates, JSON islands and hidden parts are gone, and the remaining tags are simple and safe to read. */
    private fun clean(html: String, dialogs: Boolean = true): String {
        val out = StringBuilder(html.length)
        var i = 0
        var pre = 0
        val open = HashMap<String, Int>()
        while (i < html.length) {
            val lt = html.indexOf('<', i)
            if (lt < 0) { out.append(html, i, html.length); break }
            if (lt > i) out.append(html, i, lt)
            if (html.startsWith("<!--", lt)) {
                val e = html.indexOf("-->", lt + 2)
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
                open[c.first]?.let { if (it > 0) open[c.first] = it - 1 }
                if (c.first in KEEP && !(c.first == "code" && pre > 0)) {
                    if (c.first == "pre") pre = (pre - 1).coerceAtLeast(0)
                    out.append("</").append(c.first).append('>')
                }
                i = c.second
                continue
            }
            val t = startTag(html, lt)
            if (t == null) { out.append('<'); i = lt + 1; continue }
            if (t.name == "img") {
                if (!drop(t.name, t.attrs, dialogs)) imageTag(t.attrs)?.let { out.append(it) }
                i = t.end; continue
            }
            if (t.name == "svg") {
                val end = if (selfClosing(t)) t.end else skipElement(html, t.end, t.name, false, open)
                val inner = html.substring(t.end.coerceAtMost(html.length), end.coerceAtMost(html.length))
                svgCaption(inner, t.attrs)?.let { out.append("<figcaption>").append(encodeAttr(it)).append("</figcaption>") }
                i = end; continue
            }
            if (drop(t.name, t.attrs, dialogs)) {
                val end = skipElement(html, t.end, t.name, selfClosing(t), open)
                if (t.name in FIELD) out.append("<input>")
                if (t.name == "select" && !hidden(t.attrs)) out.append(choices(html, t.end, end))
                i = end; continue
            }
            if (dialogs && t.name == "input") {
                val type = t.attrs["type"].orEmpty().trim().lowercase()
                if (type in INPUT) out.append(if (type in PERSONAL) "<input type=\"$type\">" else "<input>")
            }
            if (!selfClosing(t)) open[t.name] = (open[t.name] ?: 0) + 1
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

    /** What stands after `<body>`, also after an end tag that comes too early: a browser shows it too. */
    private fun bodyOf(cleaned: String): String? = cleaned.indexOf("<body>").let { if (it < 0) null else cleaned.substring(it + 6) }

    private fun pageText(h0: String, base: HttpUrl? = null, pics: MutableList<Picture>? = null): String {
        val blocks = mutableListOf<String>()
        fun picture(src: String, alt: String, caption: String, figure: Boolean): String {
            val list = pics ?: return ""
            val abs = (base?.resolve(src) ?: src.toHttpUrlOrNull())?.toString() ?: src
            if (list.any { it.address == abs }) return " "
            list += Picture(abs, alt, caption, figure)
            return "\n\n\u0000P${list.size - 1}\u0000\n\n"
        }
        val imgRx = Regex("(?is)<img\\s+src=\"([^\"]*)\"\\s+alt=\"([^\"]*)\">")
        // A figure with a picture takes the caption as the picture's words.
        var h = if (pics == null) h0 else Regex("(?is)<figure\\b[^>]*>(.*?)</figure\\s*>").replace(h0) { m ->
            val inner = m.groupValues[1]
            val im = imgRx.find(inner)
            val cap = Regex("(?is)<figcaption[^>]*>(.*?)</figcaption\\s*>").find(inner)?.groupValues?.get(1)
                ?.let { decode(tag.replace(it, "")).replace(WORDS, " ").trim() }.orEmpty()
            if (im == null) "\n\n" + (cap.takeIf { it.isNotEmpty() } ?: inner) + "\n\n"
            else {
                val alt = decode(im.groupValues[2]).trim()
                val to = picture(decode(im.groupValues[1]).trim(), alt, cap, true)
                if (to == " ") (if (cap.isEmpty()) " " else "\n\n$cap\n\n") else to
            }
        }
        if (pics != null) h = imgRx.replace(h) { m -> picture(decode(m.groupValues[1]).trim(), decode(m.groupValues[2]).trim(), "", false) }
        h = Regex("(?is)<table>(.*?)</table\\s*>").replace(h) { m ->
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
        result = Regex("\u0000([TIP])(\\d+)\u0000").replace(result) { m ->
            val n = m.groupValues[2].toInt()
            if (m.groupValues[1] == "P") pics?.getOrNull(n)?.let { p ->
                "![" + p.words.replace("]", ")") + "](" + p.address + ")"
            } ?: "" else blocks.getOrElse(n) { "" }
        }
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
        val cleaned = clean(html, dialogs = false)
        return (if (t.isEmpty()) "" else "# $t\n\n") + pageText(bodyOf(cleaned) ?: title.replace(cleaned, " "))
    }

    private const val MORE = 400

    /** [facts]: the page is read for its hours or prices, so its article alone is not enough. */
    fun convert(html: String, base: String = "", maxLinks: Int = 8, facts: Boolean = false): Doc {
        val titleText = title.find(html)?.let { inline(it.groupValues[1]) }.orEmpty()
        val cleaned = clean(html)
        val body = bodyOf(cleaned) ?: cleaned
        val part = MainPart.of(body, facts) { pageText(it) }
        val region = part.region
        val baseUrl = base.toHttpUrlOrNull()
        val pictures = mutableListOf<Picture>()
        val bodyText = pageText(part.text, baseUrl, pictures)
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
        val beside = beside(body, bodyText)
        return Doc(titleText, bodyText, links, more, pictures, beside, contact(body, bodyText, beside))
    }

    private fun beside(body: String, text: String): String {
        val had = text.lines().toHashSet()
        return pageText(body).split("\n\n").map { p -> p.lines().filter { it !in had }.joinToString("\n") }.filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    /** A mail address, a phone number, or hours like 9:00 - 17:00 and 9 am - 5 pm. */
    private val reach = Regex("(?i)[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+|(?<![\\w.,-])(?:\\+\\d|\\(?0\\d)[\\d ()/.-]{5,}\\d|(?<![\\w.,-])\\(?\\d{3}\\)?[ .-]{1,2}\\d{3}[ .-]\\d{4}(?!\\d)|" +
        "(?<!\\d)\\d{1,2}(?:[:.]\\d{2})?\\s*(?:[ap]\\.?m\\.?)?\\s*[-\\u2013\\u2014]\\s*\\d{1,2}(?:[:.]\\d{2}(?!\\d)|\\s*[ap]\\.?m)")
    private val direct = Regex("(?i)<a href=\"(?:mailto|tel):([^\"?]+)")
    private const val CONTACT = 800
    /** The street stands above the phone number, and the days above the hours. */
    private const val AROUND = 2
    private const val SHORT_LINE = 160

    private fun contact(body: String, text: String, beside: String): String {
        val lines = beside.lines().filter { it.isNotBlank() }
        val want = sortedSetOf<Int>()
        for ((i, l) in lines.withIndex()) if (l.length <= SHORT_LINE && reach.containsMatchIn(l)) for (k in i - AROUND..i + AROUND) if (k in lines.indices && lines[k].length <= SHORT_LINE) want += k
        val out = want.map { lines[it] }.distinct().toMutableList()
        // An address that only the link itself holds, under a word like "Call".
        for (m in direct.findAll(body)) {
            val a = decode(m.groupValues[1]).replace("%20", " ").trim()
            if (a.any { it.isDigit() || it == '@' } && a !in text && out.none { a in it || digits(a).length > 5 && digits(a) in digits(it) }) out += a
        }
        var used = 0
        return out.takeWhile { used += it.length + 1; used <= CONTACT }.joinToString("\n")
    }
    private fun digits(s: String) = s.filter { it.isDigit() }

    fun withContact(text: String, contact: String) = if (contact.isEmpty()) text else "$text\n\nAlso on this page:\n$contact".trim()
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
        val more: List<HtmlText.Link> = emptyList(),
        val pictures: List<HtmlText.Picture> = emptyList(),
        /** Who read it when it was not the phone: Kagi, Parallel, Firecrawl or Exa. */
        val readBy: String = "",
        /** The markup has a form or input field. */
        val form: Boolean = false,
        /** Every address this page was reached through, from the one given to the last redirect. */
        val via: List<String> = emptyList(),
        /** The check of the decision model did not take [text] for the main part of the page. */
        val doubt: Boolean = false,
        /** The words outside [text], and what of them says how to reach the people of the page. See [HtmlText.Doc]. */
        val beside: String = "",
        val contact: String = "",
        /** The page says of itself that it is not free, so that [text] may be only its start. */
        val paid: Boolean = false) {
        val every get() = links + more
        /** With the contact lines in the text, for a reader that looks for facts. */
        fun facts() = copy(text = HtmlText.withContact(text, contact))
    }
    /** What publishers write into a page behind a paywall, for search engines. */
    private val notFree = Regex("(?i)\"isAccessibleForFree\"\\s*:\\s*\"?false")
    fun isPaid(html: String): Boolean = notFree.containsMatchIn(html)
    private val password = Regex("(?i)<input\\b[^>]*\\btype\\s*=\\s*[\"']?password\\b")
    private val formField = Regex("(?i)<(?:form|input)\\b")
    /** A longer text is a page of its own with a sign-in beside it. */
    private const val SIGN_IN_CHARS = 1_500

    private val client by lazy {
        Http.client.newBuilder().followRedirects(false).followSslRedirects(false)
            .callTimeout(25, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }

    suspend fun page(start: String, ephemeral: Boolean = false, proxyUrl: String = ""): Page {
        var url = withContext(Dispatchers.IO) { Ssrf.check(start) }
        val via = mutableListOf(url.toString())
        val http = PrivacyHeaders.clientFor(client, proxyUrl, ephemeral)
        var hops = 0
        while (true) {
            val rq = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "text/html,text/plain;q=0.9,*/*;q=0.5").apply {
                PrivacyHeaders.applyTo(this, ephemeral = ephemeral, roundhouse = false)
            }.get().build()
            http.newCall(rq).whole { r ->
                if (r.code in setOf(301, 302, 303, 307, 308)) {
                    val loc = r.header("Location") ?: throw RhException("The page redirected nowhere.")
                    if (++hops > MAX_REDIRECTS) throw PageLoops()
                    val next = url.resolve(loc) ?: throw RhException("The page redirected to a bad address.")
                    url = withContext(Dispatchers.IO) { Ssrf.check(next.toString()) }
                    via += url.toString()
                    return@whole null
                }
                val body = r.body
                val type = body.contentType()
                val sub = ((type?.type ?: "text") + "/" + (type?.subtype ?: "plain")).lowercase()
                val isHtml = sub.contains("html")
                if (!r.isSuccessful && !(isHtml && r.code in gone)) throw PageAnswered(r.code)
                if (sub == "application/pdf" && PdfWords.able) return@whole Page(url.toString(), "", pdf(body.source()), emptyList(), false, via = via.toList())
                if (!isHtml && !sub.startsWith("text/") && !sub.contains("json") && !sub.contains("xml")) throw RhException("That is not a text page ($sub).")
                val (bytes, cut) = withContext(Dispatchers.IO) { readCapped(body.source()) }
                val raw = String(bytes, type?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
                val doc = if (isHtml) HtmlText.convert(raw, url.toString()) else HtmlText.Doc("", raw.trim(), emptyList())
                Page(url.toString(), doc.title, doc.text, doc.links, cut, signIn = isHtml && Web.hasSignIn(raw, doc.text), more = doc.more, pictures = doc.pictures, form = isHtml && Web.hasForm(raw), via = via.toList(), beside = doc.beside, contact = doc.contact, paid = isHtml && isPaid(raw))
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

    /** A page that wants a password and has little else is for the browser, where the person signs in. */
    fun hasSignIn(html: String, text: String): Boolean = text.length < SIGN_IN_CHARS && password.containsMatchIn(html)
    /** The markup has a form or an input field. */
    fun hasForm(html: String): Boolean = formField.containsMatchIn(html)

    /** Letters or digits outside markdown picture lines, so a page with only unlabelled pictures still counts as no words. */
    fun hasWords(text: String): Boolean = text.lines().filterNot { Regex("^\\s*!\\[[^\\]]*\\]\\([^\\s)]+\\)\\s*$").containsMatchIn(it) }.any { l -> l.any { it.isLetterOrDigit() } }

    /** The whole page. */
    fun render(p: Page): String = ((if (p.title.isNotBlank()) "Title: ${p.title}\n" else "") + "URL: ${p.url}\n\n" + p.text + links(p)).trimEnd()
    fun links(p: Page): String = if (p.links.isEmpty()) "" else "\n\nLinks:" + p.links.joinToString("") { "\n- ${it.label}: ${it.url}" }
}
