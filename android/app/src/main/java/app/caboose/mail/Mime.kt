package app.caboose.mail

import java.nio.charset.Charset
import java.util.Base64

data class Attachment(val name: String, val size: Int)

/** A picture at an address, with the words around it. */
data class LinkedPicture(val url: String, val near: String)

/** A parsed message. [text] is plain text: the text/plain part, or the visible text of the HTML part. */
data class Parsed(
    val headers: Map<String, String>,
    val text: String,
    val links: List<String>,
    val attachments: List<Attachment>,
    /** Reservations that the mail holds as data, see [MailData]. */
    val data: String = "",
    /** The shape of its HTML as JSON of [MailLook]. Blank for plain text mails. */
    val look: String = "",
    /** The words and the address of each link of its HTML, for a reading that needs to know where one goes. None is followed. */
    val named: List<Pair<String, String>> = emptyList(),
    /** Every Received and Authentication-Results header as it came, by name, the newest first. See [Relay]. */
    val trace: List<Pair<String, String>> = emptyList(),
    /** The pictures inside the mail, the first [Mime.PICTURES] of them, whatever name or kind they have. */
    val pictures: List<ByteArray> = emptyList(),
    /** The pictures that its HTML only links to. None is loaded. */
    val linked: List<LinkedPicture> = emptyList(),
) {
    fun header(n: String) = headers[n.lowercase()].orEmpty()
}

/** A small MIME reader: enough for headers, multipart, base64, quoted-printable and the usual charsets. Lenient with cut or damaged input. */
object Mime {
    private val latin1 = Charsets.ISO_8859_1

    private class Entity(val headers: Map<String, String>, val body: ByteArray, val trace: List<Pair<String, String>>)

    private fun split(raw: ByteArray): Entity {
        val s = String(raw, latin1)
        var i = s.indexOf("\r\n\r\n"); var skip = 4
        val j = s.indexOf("\n\n")
        if (i < 0 || (j in 0 until i)) { i = j; skip = 2 }
        val head = if (i < 0) s else s.substring(0, i)
        val body = if (i < 0) ByteArray(0) else raw.copyOfRange(i + skip, raw.size)
        val lines = ArrayList<Pair<String, StringBuilder>>()
        for (line in head.split("\r\n", "\n")) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && lines.isNotEmpty()) lines.last().second.append(' ').append(line.trim())
            else { val c = line.indexOf(':'); if (c > 0) lines += line.substring(0, c).trim().lowercase() to StringBuilder(line.substring(c + 1).trim()) }
        }
        val headers = LinkedHashMap<String, String>()
        lines.forEach { (k, v) -> if (k !in headers) headers[k] = v.toString() }
        return Entity(headers, body, lines.filter { it.first == "received" || it.first == "authentication-results" }.map { (k, v) -> k to v.toString() })
    }

    private fun param(value: String, key: String): String {
        val m = Regex("(?i)(?:^|;)\\s*$key\\*?\\s*=\\s*(\"([^\"]*)\"|[^;\\s]*)").find(value) ?: return ""
        return (m.groups[2]?.value ?: m.groupValues[1]).trim('"')
    }

    private fun charset(name: String): Charset = runCatching { Charset.forName(name.ifBlank { "utf-8" }) }.getOrDefault(Charsets.UTF_8)

    fun decodeBody(body: ByteArray, encoding: String): ByteArray = when (encoding.trim().lowercase()) {
        "base64" -> runCatching { Base64.getMimeDecoder().decode(body) }.getOrDefault(body)
        "quoted-printable" -> qp(body)
        else -> body
    }

    private fun qp(b: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < b.size) {
            val c = b[i].toInt().toChar()
            if (c == '=' && i + 1 < b.size && (b[i + 1] == '\n'.code.toByte() || b[i + 1] == '\r'.code.toByte())) {
                i += if (b[i + 1] == '\r'.code.toByte() && i + 2 < b.size && b[i + 2] == '\n'.code.toByte()) 3 else 2
            } else if (c == '=' && i + 2 < b.size && Character.digit(b[i + 1].toInt().toChar(), 16) >= 0 && Character.digit(b[i + 2].toInt().toChar(), 16) >= 0) {
                out.write(Character.digit(b[i + 1].toInt().toChar(), 16) * 16 + Character.digit(b[i + 2].toInt().toChar(), 16)); i += 3
            } else { out.write(b[i].toInt()); i++ }
        }
        return out.toByteArray()
    }

    /** Headers and lines of the server are read byte by byte, and some senders and servers write UTF-8 as it is. */
    private fun utf(s: String): String = if (s.all { it.code < 128 } || s.any { it.code > 255 }) s else String(s.toByteArray(latin1), Charsets.UTF_8).let { if ('�' in it) s else it }

    /** RFC 2047 encoded words in a header value. */
    fun decodeWords(raw: String): String {
        val v = utf(raw)
        val re = Regex("=\\?([^?]+)\\?([bBqQ])\\?([^?]*)\\?=")
        var last = 0
        val sb = StringBuilder()
        var prevWord = false
        for (m in re.findAll(v)) {
            val gap = v.substring(last, m.range.first)
            if (!(prevWord && gap.isBlank())) sb.append(gap)
            val cs = charset(m.groupValues[1].substringBefore('*'))
            val bytes = if (m.groupValues[2].equals("b", true)) runCatching { Base64.getMimeDecoder().decode(m.groupValues[3]) }.getOrDefault(ByteArray(0))
                else qp(m.groupValues[3].replace('_', ' ').toByteArray(latin1))
            sb.append(String(bytes, cs)); last = m.range.last + 1; prevWord = true
        }
        sb.append(v.substring(last))
        return sb.toString()
    }

    private val people = setOf("from", "to", "cc", "bcc", "reply-to", "sender", "resent-from", "x-simplelogin-original-from", "x-anonaddy-original-from-header")

    /** A header in words. One of addresses is split first: a name that was encoded can hold a comma, so it goes into quotes and stays one with its address. */
    private fun decoded(name: String, v: String): String = if (name !in people || "=?" !in v) decodeWords(v) else splitList(v).joinToString(", ") { one ->
        val at = one.lastIndexOf('<')
        if (at < 0 || "=?" !in one) return@joinToString decodeWords(one)
        val who = decodeWords(one.substring(0, at).trim().trim('"'))
        (if (who.any { it in ",;<>\"" }) "\"" + who.filter { it !in "<>\"" } + "\"" else who) + " " + one.substring(at)
    }

    private val anchor = Regex("(?is)<a\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)(?=</a\\s*>|<a\\b|$)")
    private val tags = Regex("<[^>]*>")
    private fun host(url: String) = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()

    const val PICTURES = 10
    private const val PICTURE_BYTES = 1_000_000
    private val image = Regex("(?is)<img\\b[^>]*>")
    private fun attribute(tag: String, name: String) = Regex("(?is)\\s$name\\s*=\\s*(\"([^\"]*)\"|'([^']*)')").find(tag)?.let { m -> MailText.decodeEntities(m.groupValues[2].ifEmpty { m.groupValues[3] }).trim() }.orEmpty()

    /** The pictures of [html]: those written into it go to [inside], and the others come back with the words around them. */
    private fun pictures(html: String, inside: MutableList<ByteArray>): List<LinkedPicture> {
        fun words(s: String) = MailText.decodeEntities(s.replace(Regex("(?is)<(style|script)\\b.*?</\\1>"), " ").replace(tags, " ")).replace(Regex("\\s+"), " ").trim()
        val out = ArrayList<LinkedPicture>()
        for (m in image.findAll(html)) {
            val src = attribute(m.value, "src")
            if (src.startsWith("data:image/", true)) {
                if (inside.size < PICTURES && src.contains(";base64,", true) && src.length < PICTURE_BYTES * 4 / 3) runCatching { Base64.getMimeDecoder().decode(src.substringAfter(',')) }.getOrNull()?.let { inside += it }
            } else if (src.startsWith("https://", true) && out.size < 40) {
                val before = words(html.substring((m.range.first - 600).coerceAtLeast(0), m.range.first).substringAfter('>')).takeLast(80)
                val after = words(html.substring(m.range.last + 1, (m.range.last + 601).coerceAtMost(html.length)).substringBeforeLast('<')).take(80)
                out += LinkedPicture(src, listOf(before, attribute(m.value, "alt").take(80).let { if (it.isEmpty()) "" else "\"$it\"" }, after).filter { it.isNotEmpty() }.joinToString(" | "))
            }
        }
        return out
    }

    fun parse(raw: ByteArray): Parsed {
        val root = split(raw)
        val plain = StringBuilder(); val html = StringBuilder(); val atts = ArrayList<Attachment>()
        val fwd = StringBuilder(); val fwdHtml = StringBuilder(); val htmlish = StringBuilder()
        val pics = ArrayList<ByteArray>(); val ics = StringBuilder()
        walk(root, plain, html, atts, 0, fwd, fwdHtml, htmlish, pics, ics)
        // A text part that holds HTML is read as HTML, and only when there is no other.
        if (html.isBlank()) html.append(htmlish)
        // What a relay wrapped around the mail is no part of it, and neither are the links in its banner.
        val own = Forwarded.unwrap(if (plain.isNotBlank()) plain.toString().take(MailText.MOST_HTML) else MailText.htmlToText(html.toString()))
        val banner = own.removed.joinToString("\n")
        val every = anchor.findAll(html).map { a -> MailText.decodeEntities(a.groupValues[1]) to a.groupValues[2].replace(tags, "").let(MailText::decodeEntities).replace(Regex("\\s+"), " ").trim() }.toList()
        val anchors = every.filter { it.first.startsWith("http") }; val codes = every.filter { it.first.startsWith("upi://", true) }
        // The site of the relay is where the links of its banner go. Its other links, as to its dashboard at the end, are its too.
        val relay = anchors.filter { (_, t) -> t.length >= 4 && t in banner }.mapNotNull { host(it.first) }.toSet()
        val links = anchors.filter { host(it.first) !in relay }.map { it.first }
        val theirs = anchors.filter { host(it.first) in relay }.map { it.second }.filter { it.isNotEmpty() }.toSet()
        val text = (own.text.lines().let { l -> l.dropLastWhile { it.isBlank() || it.trim() in theirs } }.joinToString("\n") + fwd).let { if (it.length <= MailText.MOST) it else it.take(MailText.MOST).substringBeforeLast('\n') + "\n" + MailText.CUT }
        val hs = root.headers.mapValues { decoded(it.key, it.value) }
        val look = if (html.isBlank()) "" else MailLook.encode(MailLook.of(html.toString(), root.headers["list-unsubscribe"].orEmpty()))
        val linked = pictures(html.toString() + fwdHtml, pics)
        return Parsed(hs, MailText.clean(text), (links + Regex("https?://[^\\s<>\"')\\]]+").findAll(text).map { it.value.trimEnd('.', ',', ';') }).distinct(), atts, MailData.with(MailData.of((html.toString() + fwdHtml).take(MailText.MOST_HTML)), ics.toString()), look, (anchors.filter { host(it.first) !in relay } + codes).map { (url, words) -> words to url }.distinct(), root.trace, pics, linked)
    }

    /** A forwarded mail (message/rfc822) is read as the mail it was and put after the text, with its header lines as a forward block, see [Forwarded]. */
    private fun walk(e: Entity, plain: StringBuilder, html: StringBuilder, atts: MutableList<Attachment>, depth: Int, fwd: StringBuilder, fwdHtml: StringBuilder, htmlish: StringBuilder, pics: MutableList<ByteArray>, /** The first calendar file. */ ics: StringBuilder) {
        if (depth > 8) return
        val ct = e.headers["content-type"].orEmpty().ifBlank { "text/plain" }
        val type = ct.substringBefore(';').trim().lowercase()
        val disp = e.headers["content-disposition"].orEmpty()
        val name = decodeWords(param(disp, "filename").ifBlank { param(ct, "name") })
        if (type.startsWith("multipart/")) {
            val b = param(ct, "boundary")
            if (b.isBlank()) return
            val s = String(e.body, latin1)
            val parts = s.split("--$b").drop(1)
            for (p in parts) {
                if (p.startsWith("--")) break
                val trimmed = p.removePrefix("\r\n").removePrefix("\n")
                walk(split(trimmed.toByteArray(latin1)), plain, html, atts, depth + 1, fwd, fwdHtml, htmlish, pics, ics)
            }
            return
        }
        if (type == "message/rfc822") {
            val inner = split(decodeBody(e.body, e.headers["content-transfer-encoding"].orEmpty()))
            val p = StringBuilder(); val h = StringBuilder(); val x = StringBuilder()
            walk(inner, p, h, atts, depth + 1, fwd, fwdHtml, x, pics, ics)
            if (h.isBlank()) h.append(x)
            val head = listOf("from" to "From", "date" to "Date", "subject" to "Subject", "to" to "To").mapNotNull { (k, l) -> inner.headers[k]?.let { "$l: ${decoded(k, it)}" } }
            fwd.append("\n---------- Forwarded message ---------\n").append(head.joinToString("\n")).append("\n\n")
                .append(if (p.isNotBlank()) p.toString() else MailText.htmlToText(h.toString())).append('\n')
            fwdHtml.append(h)
            return
        }
        val attachment = disp.trim().lowercase().startsWith("attachment") || (name.isNotBlank() && !type.startsWith("text/"))
        val body = decodeBody(e.body, e.headers["content-transfer-encoding"].orEmpty())
        if (type.startsWith("image/") && pics.size < PICTURES && body.size in 1..PICTURE_BYTES) pics += body
        if (ics.isEmpty() && (type == "text/calendar" || type == "application/ics" || name.endsWith(".ics", true))) ics.append(String(body, charset(param(ct, "charset"))))
        if (attachment) { atts += Attachment(name.ifBlank { "attachment" }, body.size); return }
        val str = String(body, charset(param(ct, "charset")))
        when (type) {
            // Programs that make the text part from the HTML often leave its entities in, hundreds of them for the padding of the preview.
            "text/plain" -> if (MailText.isHtml(str)) htmlish.append(str).append('\n') else plain.append(MailText.decodeEntities(if (param(ct, "format").equals("flowed", true)) MailBody.flowed(str, param(ct, "delsp").equals("yes", true)) else str)).append('\n')
            "text/html" -> html.append(str).append('\n')
        }
    }

    /** `Name <a@b.c>` into its parts. The address is lower case. */
    fun address(v: String): Pair<String, String> {
        val at = bracket(v); val end = if (at < 0) -1 else v.indexOf('>', at)
        if (end < 0) return "" to decodeWords(v).trim().lowercase()
        return decodeWords(v.substring(0, at)).trim().trim('"') to v.substring(at + 1, end).trim().lowercase()
    }

    /** Where the address of [v] begins, or -1. A name in quotes and a comment can hold an address too, and that one is not the sender's. */
    private fun bracket(v: String): Int {
        var quoted = false; var depth = 0; var i = 0
        while (i < v.length) {
            val c = v[i]
            when {
                c == '\\' && (quoted || depth > 0) -> i++
                c == '"' && depth == 0 -> quoted = !quoted
                quoted -> {}
                c == '(' -> depth++
                c == ')' && depth > 0 -> depth--
                c == '<' && depth == 0 -> return i
            }
            i++
        }
        return if (quoted || depth > 0) v.lastIndexOf('<') else -1
    }

    fun domain(addr: String) = addr.substringAfterLast('@', "").lowercase()

    /** The first address of a header that may list several. */
    fun firstAddress(v: String): Pair<String, String> = address(splitList(v).firstOrNull().orEmpty())

    fun splitList(v: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false; var a = false
        var escaped = false
        for (c in v) {
            if (escaped) { escaped = false; sb.append(c); continue }
            when { c == '\\' && q -> escaped = true; c == '"' -> q = !q; c == '<' && !q -> a = true; c == '>' && !q -> a = false }
            if (c == ',' && !q && !a) { out += sb.toString(); sb.clear() } else sb.append(c)
        }
        if (sb.isNotBlank()) out += sb.toString()
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun dateMs(v: String): Long = runCatching {
        java.time.ZonedDateTime.parse(v.trim().replace(Regex("\\s*\\([^)]*\\)\\s*$"), ""), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrDefault(0L)
}
