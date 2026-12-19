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

    fun judge(sender: String, name: String, subject: String, at: Long, text: String): Judged {
        val f = read(subject, text)
        if (!f.forwarded || f.sender.isEmpty()) return Judged(sender, name, subject, at)
        return Judged(f.sender, f.name, f.subject, if (f.at in 1..at) f.at else at)
    }
}
