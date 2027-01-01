package app.caboose.mail

import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.LocalDateTime
import java.util.Locale

/**
 * A mail that somebody forwarded, keeping the forwarder as [Judged.sender] and the original sender, subject and day as secondary facts.
 * Shop and folders both use this, the shared cases are in `forwards.json`.
 */
object Forwarded {
    /** [sender] is blank when the forward holds no original part to read. [at] is the day and time of the original, or 0. */
    data class Read(val forwarded: Boolean, val sender: String = "", val name: String = "", val subject: String = "", val at: Long = 0)

    private const val REPLY_OR_FWD = "(?:re|aw|antw|sv|vs|res|ref|r|ynt|odp|rif|fwd?|wg|tr|rv|enc|doorst)"
    private const val FWD_ONLY = "(?:fwd?|wg|tr|rv|enc|doorst)"
    private val prefix = Regex("(?iu)^\\s*(?:$REPLY_OR_FWD\\s*(?:\\[\\d+\\]|\\(\\d+\\))?\\s*[:：]\\s*)*$FWD_ONLY\\s*(?:\\[\\d+\\]|\\(\\d+\\))?\\s*[:：]")
    private val marker = Regex(
        "(?iu)^(?:-{2,}\\s*(?:forwarded message|weitergeleitete nachricht|original message|urspr\\S* nachricht)\\s*-{2,}|(?:begin|beginning of) forwarded message:?|forwarded message:?|(?:anfang|beginn) der weitergeleiteten nachricht:?|weitergeleitete nachricht:?|content-type:\\s*message/rfc822.*)$",
    )
    private val divider = Regex("^_{8,}$")
    private val headerLine = Regex(
        "(?iu)^(\\*{1,2}|_{1,2}|`)?\\s*(from|von|de|subject|betreff|date|datum|sent|gesendet|to|an|cc|kopie|bcc|blindkopie|reply-to|antwort[- ]an|organization|organisation|message-id|importance|wichtigkeit|priority|priorität|content-type|content-transfer-encoding|content-disposition|mime-version|return-path|sender|absender|received|erhalten)\\s*(\\*{1,2}|_{1,2}|`)?\\s*[:：]\\s*(.*)$",
    )
    private val angleAddr = Regex("([^<>]*?)<\\s*(?:mailto:)?\\s*([^<>\\s]+@[^<>\\s]+)\\s*>", RegexOption.IGNORE_CASE)
    private val bracketAddr = Regex("([^\\[\\]]*?)\\[\\s*(?:mailto:)?\\s*([^\\[\\]\\s]+@[^\\[\\]\\s]+)\\s*\\]", RegexOption.IGNORE_CASE)
    private val bareAddr = Regex("([^\\s<>\\[\\]()]+@[^\\s<>\\[\\]()]+)")
    private val htmlLt = Regex("(?i)&lt;")
    private val htmlGt = Regex("(?i)&gt;")
    private val parensTail = Regex("\\s*\\(.*\\)\\s*$")
    private val spaces = Regex("\\s+")
    private val weekdays = "(?:mon|monday|tue|tues|tuesday|wed|wednesday|thu|thur|thurs|thursday|fri|friday|sat|saturday|sun|sunday|mo|montag|di|dienstag|mi|mittwoch|do|donnerstag|fr|freitag|sa|samstag|so|sonntag)"
    private val months = mapOf(
        "jan" to 1, "january" to 1, "januar" to 1,
        "feb" to 2, "february" to 2, "februar" to 2,
        "mar" to 3, "march" to 3, "mär" to 3, "märz" to 3, "maerz" to 3, "mrz" to 3,
        "apr" to 4, "april" to 4,
        "may" to 5, "mai" to 5,
        "jun" to 6, "june" to 6, "juni" to 6,
        "jul" to 7, "july" to 7, "juli" to 7,
        "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10, "okt" to 10, "oktober" to 10,
        "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12, "dez" to 12, "dezember" to 12,
    )
    private val zones = mapOf(
        "z" to 0, "utc" to 0, "gmt" to 0, "wet" to 0, "west" to 60,
        "cet" to 60, "mez" to 60, "cest" to 120, "mesz" to 120,
        "eet" to 120, "eest" to 180,
        "est" to -300, "edt" to -240, "cst" to -360, "cdt" to -300,
        "mst" to -420, "mdt" to -360, "pst" to -480, "pdt" to -420,
    )
    private const val TIME_TAIL = "(?:\\s*,\\s*|\\s+(?:at|um|@)\\s+|\\s+)(\\d{1,2}):([0-5]\\d)(?::([0-5]\\d))?(?:\\s*(am|pm|a\\.m\\.|p\\.m\\.|uhr))?(?:\\s+([+-]\\d{2}:?\\d{2}|(?:gmt|utc)[+-]\\d{1,2}(?::?\\d{2})?|[a-z]{1,4}))?"
    private val dmyDate = Regex("(?iu)^(?:$weekdays\\.?\\s*,?\\s*(?:den\\s+)?)?(\\d{1,2})\\.?\\s+([a-zäöü]{3,10})\\.?\\s+(\\d{4})$TIME_TAIL$")
    private val mdyDate = Regex("(?iu)^(?:$weekdays\\.?\\s*,?\\s*)?([a-zäöü]{3,10})\\.?\\s+(\\d{1,2}),?\\s+(\\d{4})$TIME_TAIL$")
    private val dotDate = Regex("(?iu)^(?:$weekdays\\.?\\s*,?\\s*(?:den\\s+)?)?(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})$TIME_TAIL$")
    private val isoSpaceDate = Regex("(?i)^(\\d{4})-(\\d{1,2})-(\\d{1,2})[t ](\\d{1,2}):([0-5]\\d)(?::([0-5]\\d))?(?:\\s*([+-]\\d{2}:?\\d{2}|z))?$")
    private val numZone = Regex("^([+-])(\\d{2}):?(\\d{2})$")
    private val namedZone = Regex("(?i)^(?:gmt|utc)([+-])(\\d{1,2})(?::?(\\d{2}))?$")

    private data class Block(val read: Read, val bodyStart: Int, val quoteDepth: Int)
    private data class Found(val read: Read, val lines: List<String>, val bodyStart: Int, val quoteDepth: Int)

    private fun normSpaces(s: String) = s.replace('\u00a0', ' ').replace('\u202f', ' ').trim()

    private fun unquote(line: String): Pair<Int, String> {
        var i = 0; var depth = 0
        while (i < line.length) {
            var j = i
            while (j < line.length && (line[j] == ' ' || line[j] == '\t')) j++
            if (j < line.length && line[j] == '>') {
                depth++
                i = j + 1
                if (i < line.length && line[i] == ' ') i++
            } else {
                break
            }
        }
        return depth to line.substring(i)
    }

    private fun dropQuotes(line: String, maxDepth: Int): String {
        if (maxDepth <= 0) return line
        var i = 0; var dropped = 0
        while (i < line.length && dropped < maxDepth) {
            var j = i
            while (j < line.length && (line[j] == ' ' || line[j] == '\t')) j++
            if (j < line.length && line[j] == '>') {
                dropped++
                i = j + 1
                if (i < line.length && line[i] == ' ') i++
            } else {
                break
            }
        }
        return if (dropped == 0) line else line.substring(i)
    }

    private fun unmarkOuter(s: String): String {
        var v = s.trim()
        while (v.length >= 2) {
            val pair = when {
                v.length >= 4 && v.startsWith("**") && v.endsWith("**") -> 2
                v.length >= 4 && v.startsWith("__") && v.endsWith("__") -> 2
                v.startsWith('*') && v.endsWith('*') -> 1
                v.startsWith('_') && v.endsWith('_') -> 1
                v.startsWith('`') && v.endsWith('`') -> 1
                else -> 0
            }
            if (pair == 0) break
            v = v.substring(pair, v.length - pair).trim()
        }
        return v
    }

    private fun stripName(s: String): String {
        var n = s.trim()
        while (n.isNotEmpty()) {
            val next = unmarkOuter(n).trim().trim('"').trim()
            if (next == n) break
            n = next
        }
        return n
    }

    private fun parseHeader(line: String): Pair<String, String>? {
        val m = headerLine.matchEntire(line) ?: return null
        val open = m.groupValues[1]
        val rawKey = m.groupValues[2].lowercase()
        val mid = m.groupValues[3]
        var value = m.groupValues[4].trim()
        if (open.isNotEmpty() && mid.isEmpty()) {
            if (value.startsWith(open)) value = value.substring(open.length).trim()
            else if (value.endsWith(open)) value = value.substring(0, value.length - open.length).trim()
        }
        val key = when (rawKey) {
            "from", "von", "de" -> "from"
            "subject", "betreff" -> "subject"
            "date", "datum", "sent", "gesendet" -> "date"
            "to", "an" -> "to"
            else -> rawKey
        }
        return key to value
    }

    private fun parseAddress(raw: String): Pair<String, String>? {
        var s = unmarkOuter(normSpaces(raw))
        if (s.isEmpty()) return null
        if ('<' !in s && "&lt;" in s.lowercase()) {
            s = s.replace(htmlLt, "<").replace(htmlGt, ">")
        }
        angleAddr.find(s)?.let { m ->
            return m.groupValues[2].lowercase() to stripName(m.groupValues[1])
        }
        bracketAddr.find(s)?.let { m ->
            return m.groupValues[2].lowercase() to stripName(m.groupValues[1])
        }
        bareAddr.find(s)?.let { m ->
            val addr = m.groupValues[1].trimEnd('.', ',', ';', ':', '*', '_', '`', '"', '\'').lowercase().removePrefix("mailto:")
            if (addr.startsWith('@') || addr.endsWith('@')) return null
            return addr to ""
        }
        return null
    }

    private fun readBlock(lines: List<String>, from: Int, requireSibling: Boolean): Block? {
        var i = from
        var leadBlanks = 0
        while (i < lines.size && leadBlanks < 4 && normSpaces(unquote(lines[i]).second).isEmpty()) {
            i++
            leadBlanks++
        }
        if (i >= lines.size) return null

        val seenKeys = HashSet<String>()
        var fromVal = ""
        var subjectVal = ""
        var dateVal = ""
        var lastKey = ""
        var quoteDepth = 0
        var headerLines = 0
        var end = i
        var expectingValueFor = ""

        while (i < lines.size && headerLines < 32) {
            val (depth, raw) = unquote(lines[i])
            val trimmed = normSpaces(raw)
            if (trimmed.isEmpty()) {
                if (seenKeys.isEmpty()) break
                val next = if (i + 1 < lines.size) parseHeader(normSpaces(unquote(lines[i + 1]).second)) else null
                if (next != null && next.first !in seenKeys) {
                    i++
                    continue
                }
                break
            }
            val h = parseHeader(trimmed)
            if (h != null) {
                if (h.first in seenKeys && h.first in listOf("from", "subject", "date")) break
                if (seenKeys.isEmpty()) quoteDepth = depth
                seenKeys += h.first
                lastKey = h.first
                headerLines++
                if (h.first == "from" && fromVal.isEmpty()) fromVal = h.second
                if (h.first == "subject" && subjectVal.isEmpty()) subjectVal = h.second
                if (h.first == "date" && dateVal.isEmpty()) dateVal = h.second
                expectingValueFor = if (h.second.isEmpty() && h.first in listOf("from", "subject", "date")) h.first else ""
                end = i + 1
                i++
            } else if (expectingValueFor.isNotEmpty()) {
                if (expectingValueFor == "from" && fromVal.isEmpty()) fromVal = trimmed
                if (expectingValueFor == "subject" && subjectVal.isEmpty()) subjectVal = trimmed
                if (expectingValueFor == "date" && dateVal.isEmpty()) dateVal = trimmed
                expectingValueFor = ""
                headerLines++
                end = i + 1
                i++
            } else if (seenKeys.isNotEmpty() && (raw.startsWith(" ") || raw.startsWith("\t") || (lastKey == "from" && '@' !in fromVal && trimmed.startsWith("<") && '@' in trimmed))) {
                if (lastKey == "from" && '@' !in fromVal) fromVal = "$fromVal $trimmed".trim()
                if (lastKey == "subject" && (raw.startsWith(" ") || raw.startsWith("\t"))) subjectVal = "$subjectVal $trimmed".trim()
                headerLines++
                end = i + 1
                i++
            } else {
                break
            }
        }

        if (seenKeys.isEmpty()) return null
        val (sender, name) = parseAddress(fromVal) ?: return null
        if (requireSibling && seenKeys.none { it == "subject" || it == "date" || it == "to" }) return null
        return Block(Read(true, sender, name, subjectVal, time(dateVal)), end, quoteDepth)
    }

    private fun findNext(lines: List<String>, from: Int, allowMarkerless: Boolean): Triple<Int, Int, Block?>? {
        var emptyMarker: Triple<Int, Int, Block?>? = null
        for (i in from until lines.size) {
            val (depth, raw) = unquote(lines[i])
            val trimmed = normSpaces(raw)
            if (trimmed.isEmpty()) continue
            if (marker.matches(unmarkOuter(trimmed))) {
                val blk = readBlock(lines, i + 1, requireSibling = false)
                if (blk != null) return Triple(i, depth, blk)
                if (emptyMarker == null) emptyMarker = Triple(i, depth, null)
                continue
            }
            if (divider.matches(trimmed)) {
                val blk = readBlock(lines, i + 1, requireSibling = true)
                if (blk != null) return Triple(i, depth, blk)
            }
        }
        if (allowMarkerless) {
            for (i in from until lines.size) {
                val (depth, raw) = unquote(lines[i])
                val trimmed = normSpaces(raw)
                if (parseHeader(trimmed) != null) {
                    val blk = readBlock(lines, i, requireSibling = true)
                    if (blk != null) return Triple(i, depth, blk)
                }
            }
        }
        return emptyMarker
    }

    private fun locate(subject: String, text: String): Found {
        val hasPrefix = prefix.containsMatchIn(subject)
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val first = findNext(lines, 0, allowMarkerless = hasPrefix)
            ?: return Found(Read(forwarded = hasPrefix), lines, bodyStart = -1, quoteDepth = 0)
        var (markerIdx, markerDepth, blk) = first
        if (blk == null) return Found(Read(forwarded = true), lines, bodyStart = markerIdx + 1, quoteDepth = markerDepth)
        var current: Block = blk
        var hops = 0
        while (hops < 5 && prefix.containsMatchIn(current.read.subject)) {
            val next = findNext(lines, current.bodyStart, allowMarkerless = true)?.third ?: break
            current = next
            hops++
        }
        return Found(current.read, lines, bodyStart = current.bodyStart, quoteDepth = current.quoteDepth)
    }

    fun read(subject: String, text: String): Read {
        val r = locate(subject, text).read
        if (!r.forwarded || r.sender.isEmpty()) return r
        return r.copy(subject = r.subject.ifEmpty { subject })
    }

    /** Isolates the original message body from a forwarded mail when a marker or header block is found; otherwise returns [text]. */
    fun body(subject: String, text: String): String {
        val found = locate(subject, text)
        if (found.bodyStart < 0) return text
        if (found.bodyStart >= found.lines.size) return ""
        return found.lines.subList(found.bodyStart, found.lines.size)
            .joinToString("\n") { dropQuotes(it, found.quoteDepth) }
            .trim()
    }

    private val shapes = listOf("EEE, d MMM yyyy HH:mm:ss Z", "d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm Z", "EEE, MMM d, yyyy 'at' h:mm a", "EEE, MMM d, yyyy, h:mm a", "EEEE, d MMMM yyyy HH:mm", "EEE, d MMM yyyy HH:mm")
        .map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

    private fun zoneOffsetSeconds(zone: String): Int? {
        if (zone.isEmpty()) return 0
        val z = zone.lowercase()
        zones[z]?.let { return it * 60 }
        numZone.matchEntire(z)?.let { m ->
            val sign = if (m.groupValues[1] == "-") -1 else 1
            val h = m.groupValues[2].toInt(); val min = m.groupValues[3].toInt()
            if (min >= 60 || h > 18 || (h == 18 && min > 0)) return null
            return sign * (h * 3600 + min * 60)
        }
        namedZone.matchEntire(z)?.let { m ->
            val sign = if (m.groupValues[1] == "-") -1 else 1
            val h = m.groupValues[2].toInt(); val min = m.groupValues[3].toIntOrNull() ?: 0
            if (min >= 60 || h > 18 || (h == 18 && min > 0)) return null
            return sign * (h * 3600 + min * 60)
        }
        return null
    }

    private fun buildTime(year: Int, month: Int, day: Int, hourStr: String, minStr: String, secStr: String, meridiem: String, zoneStr: String): Long {
        val rawHour = hourStr.toIntOrNull() ?: return 0
        val minute = minStr.toIntOrNull() ?: return 0
        val second = if (secStr.isEmpty()) 0 else secStr.toIntOrNull() ?: return 0
        val half = meridiem.lowercase().replace(".", "")
        val hour = when (half) {
            "am" -> { if (rawHour !in 1..12) return 0; rawHour % 12 }
            "pm" -> { if (rawHour !in 1..12) return 0; rawHour % 12 + 12 }
            else -> { if (rawHour > 23) return 0; rawHour }
        }
        val offset = zoneOffsetSeconds(zoneStr) ?: return 0
        return runCatching {
            OffsetDateTime.of(year, month, day, hour, minute, second, 0, ZoneOffset.ofTotalSeconds(offset)).toInstant().toEpochMilli()
        }.getOrDefault(0L)
    }

    /** The instant of a Date line, or 0. A line without an offset is taken as UTC. */
    fun time(s: String): Long {
        val base = unmarkOuter(normSpaces(s))
        val v = unmarkOuter(base.replace(parensTail, "").replace(spaces, " ").trim())
        if (v.isEmpty()) return 0
        runCatching { return OffsetDateTime.parse(v).toInstant().toEpochMilli() }
        for (f in shapes) {
            runCatching { return ZonedDateTime.parse(v, f).toInstant().toEpochMilli() }
            runCatching { return LocalDateTime.parse(v, f).toInstant(ZoneOffset.UTC).toEpochMilli() }
        }
        dmyDate.matchEntire(v)?.let { m ->
            val month = months[m.groupValues[2].lowercase()] ?: return@let
            return buildTime(m.groupValues[3].toInt(), month, m.groupValues[1].toInt(), m.groupValues[4], m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
        }
        mdyDate.matchEntire(v)?.let { m ->
            val month = months[m.groupValues[1].lowercase()] ?: return@let
            return buildTime(m.groupValues[3].toInt(), month, m.groupValues[2].toInt(), m.groupValues[4], m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
        }
        dotDate.matchEntire(v)?.let { m ->
            return buildTime(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt(), m.groupValues[4], m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
        }
        isoSpaceDate.matchEntire(v)?.let { m ->
            return buildTime(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4], m.groupValues[5], m.groupValues[6], "", m.groupValues[7])
        }
        return 0
    }

    /** What a mail is judged by: [sender] and [name] keep who sent or forwarded it, while [original] and [originalName] carry a forward's original sender. */
    data class Judged(val sender: String, val name: String, val subject: String, val at: Long, val original: String = "", val originalName: String = "")

    /** [relayed] is the original sender of a mail that a relay brought, see [Relay.original]. */
    fun judge(sender: String, name: String, subject: String, at: Long, text: String, relayed: Pair<String, String>? = null): Judged {
        val (by, who) = relayed ?: (sender to name)
        val f = read(subject, text)
        if (!f.forwarded || f.sender.isEmpty()) return Judged(by, who, subject, at)
        return Judged(by, who, f.subject, if (f.at in 1..at) f.at else at, original = f.sender, originalName = f.name)
    }

    // ---- Relays ----
    // A relay sends a mail on from an alias, see [Relay]. Its own words stand around the text.

    /** A name for an address that came without one: the name of its domain, as rentacar-example.example gives Rentacar Example. */
    fun domainName(address: String): String {
        val labels = Mime.domain(address).split('.').filter { it.isNotEmpty() }
        val label = labels.dropLast(1).lastOrNull() ?: return address
        return label.split('-', '_').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }

    /** [text] without what a relay wrapped around it, and the lines it took off. */
    data class Unwrapped(val text: String, val removed: List<String>)

    private val begin = Regex("(?im)^\\s*-{2,}\\s*begin email\\s*-{2,}\\s*$")
    private val end = Regex("(?im)^\\s*-{2,}\\s*end email\\s*-{2,}\\s*$")
    private val aliasLine = Regex("(?i)^\\s*this email was sent to your alias\\s+\\S+@\\S+")
    private val fromLine2 = Regex("(?i)^\\s*forwarded from\\s+\\S+@\\S+")
    private val maskLine = Regex("(?i)manage this mask")
    /** How far from the top or the end a banner may stand, in lines. */
    private const val NEAR = 14

    fun unwrap(text: String): Unwrapped {
        var lines = text.lines(); val removed = ArrayList<String>()
        fun cut(from: Int, to: Int) { removed += lines.subList(from, to); lines = lines.take(from) + lines.drop(to) }
        // The text banner: what stands before the begin line is the relay's, and so is all from the end line on.
        begin.find(text)?.let { m -> val at = text.substring(0, m.range.first).count { it == '\n' }; if (at < NEAR) cut(0, at + 1) }
        lines.indexOfFirst { end.matches(it) }.takeIf { it >= 0 && lines.size - it <= NEAR }?.let { cut(it, lines.size) }
        lines.indexOfFirst { it.isNotBlank() }.takeIf { it in 0 until NEAR && aliasLine.containsMatchIn(lines[it]) }?.let { i -> cut(i, (i until lines.size).firstOrNull { lines[it].isBlank() } ?: lines.size) }
        // The page banner: from "Forwarded from <alias>" to "Manage this mask", near the top or the end.
        for (round in 0..1) {
            val start = lines.indices.firstOrNull { (it < NEAR || lines.size - it <= NEAR) && fromLine2.containsMatchIn(lines[it]) } ?: break
            val stop = (start until minOf(lines.size, start + NEAR)).firstOrNull { maskLine.containsMatchIn(lines[it]) } ?: break
            cut(start, stop + 1)
        }
        return Unwrapped(lines.joinToString("\n").trim('\n').let { MailText.clean(it) }, removed.map { it.trim() }.filter { it.isNotEmpty() })
    }
}
