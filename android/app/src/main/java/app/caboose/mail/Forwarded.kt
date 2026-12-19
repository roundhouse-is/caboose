package app.caboose.mail

import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.LocalDateTime
import java.util.Locale

/**
 * A mail that somebody forwarded, read by what it was before: its original sender, subject and day. The person who forwarded it is never
 * the sender of what is in it. Shop and folders both use this, the shared cases are in `forwards.json`.
 */
object Forwarded {
    /** [sender] is blank when the forward holds no original part to read. [at] is the day and time of the original, or 0. */
    data class Read(val forwarded: Boolean, val sender: String = "", val name: String = "", val subject: String = "", val at: Long = 0)

    private val marker = Regex(
        "(?im)^\\s*(-{2,}\\s*(forwarded message|weitergeleitete nachricht|original message|urspr\\S* nachricht)\\s*-{2,}|begin forwarded message:?|anfang der weitergeleiteten nachricht:?|content-type:\\s*message/rfc822.*)\\s*$",
    )
    private val prefix = Regex("(?i)^\\s*(fwd?|wg|tr)\\s*:")
    private val fromLine = Regex("(?im)^\\s*(from|von|de)\\s*:\\s*(.+)$")
    private val subjectLine = Regex("(?im)^\\s*(subject|betreff)\\s*:\\s*(.+)$")
    private val dateLine = Regex("(?im)^\\s*(date|datum|sent|gesendet)\\s*:\\s*(.+)$")
    private val address = Regex("([^<>]*?)\\s*<([^<>\\s]+@[^<>\\s]+)>|([^\\s<>]+@[^\\s<>]+)")

    fun read(subject: String, text: String): Read {
        val at = marker.find(text)
        if (at == null && !prefix.containsMatchIn(subject)) return Read(false)
        val head = if (at != null) text.substring(at.range.last + 1).lines().take(14).joinToString("\n") else ""
        val a = address.find(fromLine.find(head)?.groupValues?.get(2)?.trim().orEmpty()) ?: return Read(true)
        val sender = a.groupValues[2].ifEmpty { a.groupValues[3] }
        val name = a.groupValues[1].trim().trim('"').trim()
        val orig = subjectLine.find(head)?.groupValues?.get(2)?.trim().orEmpty()
        return Read(true, sender, name, orig.ifEmpty { subject }, time(dateLine.find(head)?.groupValues?.get(2)?.trim().orEmpty()))
    }

    private val shapes = listOf("EEE, d MMM yyyy HH:mm:ss Z", "d MMM yyyy HH:mm:ss Z", "EEE, MMM d, yyyy 'at' h:mm a", "EEE, MMM d, yyyy, h:mm a", "EEEE, d MMMM yyyy HH:mm", "EEE, d MMM yyyy HH:mm")
        .map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

    /** The instant of a Date line, or 0. A line without an offset is taken as UTC. */
    fun time(s: String): Long {
        val v = s.replace(Regex("\\s*\\(.*\\)\\s*$"), "").replace(" ", " ").trim()
        if (v.isEmpty()) return 0
        runCatching { return OffsetDateTime.parse(v).toInstant().toEpochMilli() }
        for (f in shapes) {
            runCatching { return ZonedDateTime.parse(v, f).toInstant().toEpochMilli() }
            runCatching { return LocalDateTime.parse(v, f).toInstant(ZoneOffset.UTC).toEpochMilli() }
        }
        return 0
    }

    /** What a mail is judged by: the sender, name, subject and time of the original when it is a forward, else of the mail itself. */
    data class Judged(val sender: String, val name: String, val subject: String, val at: Long)

    /** [resent] is the Resent-From header, which a relay fills with the original sender. */
    fun judge(sender: String, name: String, subject: String, at: Long, text: String, resent: String = ""): Judged {
        val (by, who) = relayed(name, resent) ?: (sender to name)
        val f = read(subject, text)
        if (!f.forwarded || f.sender.isEmpty()) return Judged(by, who, subject, at)
        return Judged(f.sender, f.name, f.subject, if (f.at in 1..at) f.at else at)
    }

    // ---- Relays ----
    // A relay (Firefox Relay and the like) sends a mail on from an alias. Its From is the alias, with the original in the name, as
    // "reply@shop.example [via Relay]", and the original in Resent-From. Its own words stand around the text.

    private val via = Regex("^\\s*\"?(.*?)\\s*\\[via [^\\]]+]\"?\\s*$", RegexOption.IGNORE_CASE)

    /** The original address and name of a mail that a relay brought, from its From [name] and [resent], or null when no relay brought it. */
    fun relayed(name: String, resent: String = ""): Pair<String, String>? {
        val inner = via.find(name)?.groupValues?.get(1)?.trim() ?: return null
        val (rName, rAddr) = Mime.address(resent).takeIf { '@' in it.second } ?: ("" to "")
        val (iName, iAddr) = Mime.address(inner).let { (n, a) -> if ('@' in a) n to a else "" to "" }
        val address = rAddr.ifEmpty { iAddr }.ifEmpty { return null }
        return address to rName.ifEmpty { iName }.ifEmpty { domainName(address) }
    }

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
