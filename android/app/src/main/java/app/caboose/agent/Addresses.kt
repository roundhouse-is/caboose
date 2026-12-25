package app.caboose.agent

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.Normalizer

/**
 * The one way to find web addresses in a text, for what a source says, for what an answer says and for what the screen makes a link, and
 * the one way to tell whether two of them name the same place. So an address that a source gave counts in every form in which an answer
 * writes it. Tested on both phones against `link-forms.json`, which makes every form of a source with every form of an answer.
 */
internal object Addresses {
    /** Where the scheme that begins at [i] ends, or -1 when none begins there. */
    fun scheme(s: String, i: Int): Int {
        val end = if (s.startsWith("https://", i, true)) i + 8 else if (s.startsWith("http://", i, true)) i + 7 else return -1
        return if (end < s.length && (s[end].isLetterOrDigit() || s[end] == '[')) end else -1
    }

    // ---- how far one goes ----

    /** Signs that no address goes past, however it was written. */
    private const val STOPS = "<>\"\\`“”„«»‹›‘‚…、。，；：？！（）「」『』【】《》\u00AD\u200B\u200C\u200D\u2060\uFEFF"
    private val codes = listOf("&quot;", "&lt;", "&gt;", "&nbsp;", "&#34;", "&#60;", "&#62;")
    /** Signs that can belong to an address or to the text around it. */
    private const val EITHER = "'’\u2013\u2014|,;*()[]{}"
    /** Signs of the sentence, at the end of an address. */
    private const val AFTER = ".,;:!?*~'’\u2013([{"
    /** Other readings that are tried, on each side of the usual one. */
    private const val MOST = 8

    /** Where an address must end whose words begin at [from], behind its scheme. */
    fun reach(s: String, from: Int): Int {
        var i = from
        while (i < s.length) {
            val c = s[i]
            if (c.isWhitespace() || c.isISOControl() || c in STOPS || c == '&' && codes.any { s.startsWith(it, i, true) }) break
            i++
        }
        return i
    }

    /** Where a reader sees its end: without the signs of the sentence, a cell of a table or a bracket around it. [cell]: it stands in a row of a table, where `|` ends it. Elsewhere `|` between two words is a part of it. */
    fun end(s: String, from: Int, reach: Int = reach(s, from), cell: Boolean = false): Int {
        val open = ArrayDeque<Char>()
        fun word(i: Int) = i in from until reach && s[i].isLetterOrDigit()
        var i = from; var host = true
        while (i < reach) {
            val c = s[i]
            if (c in "/?#") host = false
            when (c) {
                '(', '[', '{' -> if (c == '[' && i + 1 < reach && s[i + 1] == '^') break else open.addLast(c)
                ')', ']', '}' -> if (open.lastOrNull() == (if (c == ')') '(' else if (c == ']') '[' else '{')) open.removeLast() else break
                '\u2014' -> break
                '|' -> if (cell || host || !word(i + 1) || scheme(s, i + 1) > 0) break
                '\'', '’', '\u2013' -> if (host || !word(i - 1) || !word(i + 1)) break
                ',', ';' -> if (host || scheme(s, i + 1) > 0) break
                '*' -> if (host || i + 1 < reach && s[i + 1] == '*') break
            }
            i++
        }
        return trim(s, from, i)
    }
    private fun trim(s: String, from: Int, to: Int): Int { var e = to; while (e > from && s[e - 1] in AFTER) e--; return e }

    /**
     * Every end that the address may have, the one of [end] first, then the longer and the shorter ones. A table without blanks, a list with
     * commas or an address that ends in a full stop cannot be told from the text alone, so what a source gave decides.
     */
    fun ends(s: String, from: Int, cell: Boolean = false): List<Int> {
        val reach = reach(s, from); val usual = end(s, from, reach, cell)
        val longer = LinkedHashSet<Int>(); val shorter = LinkedHashSet<Int>()
        if (usual < reach) for (i in reach downTo usual + 1) { if (longer.size >= MOST) break; if (i == reach || s[i] in EITHER) { longer += i; trim(s, from, i).let { if (it > usual) longer += it } } }
        if (usual > from && s[usual - 1] in "_-") shorter += usual - 1
        val path = (from until usual).firstOrNull { s[it] in "/?#" } ?: usual
        for (i in usual - 1 downTo path + 1) { if (shorter.size >= MOST) break; if (s[i] in "'’\u2013,;[|") trim(s, from, i).let { if (it > path) shorter += it } }
        return (listOf(usual) + longer + shorter).distinct().filter { it > from }
    }

    // ---- what a text holds ----

    /** An address as it is opened: `&amp;` of a page is a plain sign, and the scheme is written small. */
    fun clean(url: String): String {
        val at = url.indexOf("://")
        return if (at < 0) signs(url) else url.take(at).lowercase() + signs(url.substring(at))
    }
    private val sign = Regex("&(?:amp|#38|#x26);|&(?:#39|#x27|apos);|&#x2f;", RegexOption.IGNORE_CASE)
    private fun signs(s: String): String = if ('&' !in s) s else sign.replace(s) { m -> when (m.value.lowercase()) { "&amp;", "&#38;", "&#x26;" -> "&"; "&#x2f;" -> "/"; else -> "'" } }

    /** One reading of an address in a text. Not [usual]: the text has more or less there than a reader would take. */
    class Reading(val url: String, val usual: Boolean)

    /** The addresses in [text] as a reader sees them. */
    fun all(text: String): List<String> = LinkedHashSet<String>().also { l -> each(text) { from, scheme, cell -> val e = end(text, from, cell = cell); if (e > from) l += clean(text.substring(scheme, e)); e } }.toList()

    /** Every reading of the addresses that a source writes. [bare]: also those without `https://`, as people and papers write them. */
    fun of(source: String, bare: Boolean): List<Reading> {
        val text = plain(source); val out = LinkedHashMap<String, Reading>()
        fun add(before: String, start: Int, from: Int, cell: Boolean): Int = ends(text, from, cell).also { l -> l.forEachIndexed { n, e -> clean(before + text.substring(start, e)).let { u -> if (out[u]?.usual != true) out[u] = Reading(u, n == 0) } } }.firstOrNull() ?: from
        each(text) { from, scheme, cell -> add("", scheme, from, cell) }
        if (bare) { var at = 0; var cell = false; for (m in short.findAll(text)) { val i = m.range.first; if (i >= at) { cell = inRow(text, at, i, cell); at = add("https://", i, i, cell) } else add("https://", i, i, cell) } }
        return out.values.toList()
    }
    private inline fun each(text: String, take: (from: Int, scheme: Int, cell: Boolean) -> Int) {
        var i = text.indexOf("http", 0, true); var at = 0; var cell = false
        while (i >= 0) {
            val from = scheme(text, i)
            if (from < 0) { i = text.indexOf("http", i + 4, true); continue }
            cell = inRow(text, at, i, cell); at = maxOf(take(from, i, cell), from)
            i = text.indexOf("http", at, true)
        }
    }
    /** Whether a `|` stands before [to] in its line, outside of an address. [was]: one stood before [from]. */
    private fun inRow(s: String, from: Int, to: Int, was: Boolean): Boolean { for (i in to - 1 downTo from) { if (s[i] == '|') return true; if (s[i] == '\n') return false }; return was }

    /** Text that stands in JSON has its own way to write some signs. */
    private fun plain(s: String): String = if ('\\' !in s) s else escape.replace(s) { m -> when (m.value.lowercase()) { "\\/" -> "/"; "\\u0026" -> "&"; "\\u0027" -> "'"; "\\u003d" -> "="; "\\\"" -> "\""; else -> "\n" } }
    private val escape = Regex("\\\\(?:u0026|u0027|u003d|[/\"nrt])", RegexOption.IGNORE_CASE)

    private const val WORD = "[\\p{L}\\p{N}](?:[\\p{L}\\p{N}-]*[\\p{L}\\p{N}])?"
    /** `teehaus.example/tea`, `192.168.1.5:3000`, `localhost:3000` and `nas:8080/admin`. */
    private val short = Regex("(?<![\\p{L}\\p{N}_@/.:-])(?:\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d{1,5})?|(?:$WORD\\.)+(?:xn--[a-z0-9-]+|\\p{L}{2,24})(?::\\d{1,5})?|localhost(?::\\d{1,5})?|\\p{L}[\\p{L}\\p{N}-]*:(?:\\d{4,5}|\\d{2,5}(?=/)))(?![\\p{L}\\p{N}_@-]|\\.\\d)")
    /** The start of an address without its scheme, for a link of an answer that was written like that. */
    fun isShort(to: String): Boolean = short.matchAt(to, 0) != null && to.none { it.isWhitespace() }

    /** [site] cannot tell yet: the next words decide. */
    const val OPEN = -2
    /** The name of a site has no more signs. */
    private const val NAME = 255
    /** Other alphabets have no blanks between words, so a whole sentence would wait for its end. */
    private fun inName(c: Char) = c < '\u0250' && c.isLetterOrDigit()
    /** Whether an address without its scheme can begin behind [c]. */
    fun startsAfter(c: Char) = !inName(c) && c !in "_@/.:-"
    /** Where the name of a site ends that begins at [i] without a scheme and has a path or a question behind it, or -1. A name alone can be a file, such as `main.py`. */
    fun site(s: String, i: Int, all: Boolean = true): Int {
        if (i >= s.length || !inName(s[i])) return -1
        var e = i; while (e < s.length && e - i <= NAME && (inName(s[e]) || s[e] in "-.:")) e++
        if (e == s.length) return if (all) -1 else OPEN
        return if (s[e] in "/?#" && short.matchAt(s.substring(i, e + 1), 0)?.range?.last == e - i - 1) e else -1
    }

    // ---- which name the same place ----

    /** Its parts, each in one way of writing. Null when it is no web address. */
    class Parts(val host: String, val port: String, val path: String, val query: List<Pair<String, String>>, val place: String) { val site get() = host + port }

    fun parts(link: String): Parts? {
        val from = scheme(link, 0); if (from < 0) return null
        val s = signs(link.trim()); val at = s.indexOfAny(charArrayOf('/', '?', '#'), from).let { if (it < 0) s.length else it }
        val name = s.substring(from, at); val number = name.substringAfterLast(':', "").takeIf { n -> n.isNotEmpty() && n.all { it in '0'..'9' } && ']' !in n }
        val port = number?.trimStart('0')?.takeIf { it != (if (from == 8) "443" else "80") }?.let { ":$it" }.orEmpty()
        val place = s.indexOf('#', at).let { if (it < 0) s.length else it }; val asked = s.indexOf('?', at).let { if (it < 0 || it > place) place else it }
        val query = if (asked == place) emptyList() else s.substring(asked + 1, place).replace("+", "%20").split('&').map { p -> one(p.substringBefore('='), QUERY) to one(p.substringAfter('=', ""), QUERY) }.filter { it.first.isNotEmpty() || it.second.isNotEmpty() }
        return Parts(host(if (number == null) name.removeSuffix(":") else name.dropLast(number.length + 1)), port, one(flat(s.substring(at, asked)), PATH), query, one(s.substring(minOf(place + 1, s.length)), "%"))
    }

    private fun host(name: String): String {
        val h = one(name, "@:/?#").lowercase().trimEnd('.').removePrefix("www.")
        return if (h.all { it.code < 128 }) h else "http://$h/".toHttpUrlOrNull()?.host ?: h
    }

    private const val PATH = "/?#%"
    private const val QUERY = "&=+#%"
    /** [s] with every sign written as itself, whether it came as a code or not. Those of [keep] mean something else as a code and stay one. */
    private fun one(s: String, keep: String): String {
        if (s.all { it.code < 128 && it != '%' }) return s
        val bytes = s.toByteArray(); val out = java.io.ByteArrayOutputStream(bytes.size); var i = 0
        fun hex(b: Byte) = Character.digit(b.toInt().toChar(), 16)
        while (i < bytes.size) {
            val b = if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size && hex(bytes[i + 1]) >= 0 && hex(bytes[i + 2]) >= 0) hex(bytes[i + 1]) * 16 + hex(bytes[i + 2]) else -1
            if (b < 0) { out.write(bytes[i].toInt()); i++; continue }
            if (b <= 32 || b == 127 || b < 128 && b.toChar() in keep) out.write("%%%02X".format(b).toByteArray()) else out.write(b)
            i += 3
        }
        val t = out.toString("UTF-8")
        // Bytes of another alphabet are no text, so they stay as they were sent.
        return if ('\uFFFD' in t) code.replace(s) { it.value.uppercase() } else Normalizer.normalize(t, Normalizer.Form.NFC)
    }

    private val code = Regex("%[0-9a-fA-F]{2}")
    private val dots = Regex("%2e", RegexOption.IGNORE_CASE)
    /** A path without its `.` and `..`, as a browser reads it. */
    private fun flat(path: String): String {
        if ("/." !in path && "/%2" !in path) return path
        val out = ArrayList<String>()
        for (p in path.split('/').drop(1)) when (dots.replace(p, ".")) { "." -> {}; ".." -> out.removeLastOrNull(); else -> out += p }
        return "/" + out.joinToString("/")
    }
}
