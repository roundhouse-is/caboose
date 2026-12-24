package app.caboose.folders

import app.caboose.mail.MailText
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One name for a source in every folder page and in chat: a sender name, a paper title or a host, never an email address. */
object SourceLabel {
    const val OWN = "Your mail"
    private val short = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val long = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    private fun plain(s: String): String {
        val named = s.trim().substringBefore('<').trim()
        if (named.isNotEmpty() && '@' !in named) return MailText.header(named)
        val address = s.trim().substringAfter('<').substringBefore('>').trim().ifEmpty { named }.ifEmpty { s.trim() }
        val domain = if ('@' in address) address.substringAfterLast('@') else address
        return MailText.header(domain.ifBlank { "an unknown sender" })
    }

    /** The source name alone: sender, paper title, host or "You set this". */
    fun name(m: FolderMail): String {
        if (m.isPaper) {
            if (m.added && m.paper == FolderMail.CAMERA) return "Your photo"
            val title = m.subject.trim()
            if (title.isNotEmpty() && '@' !in title) return MailText.header(title)
            return if (m.added) "Your photo" else "Paper"
        }
        if (m.own && m.senderName.trim().isEmpty()) return OWN
        val raw = if (m.senderName.isNotBlank()) m.senderName else m.sender
        if ('@' in m.senderName) return plain(m.senderName)
        val n = m.senderName.trim()
        if (n.isNotEmpty()) return MailText.header(n)
        return plain(m.sender)
    }

    fun date(at: Long, zone: ZoneId, year: Boolean = false): String =
        Instant.ofEpochMilli(at).atZone(zone).toLocalDate().format(if (year) long else short)

    /** Short form for a row, such as "Beispiel Air, 4 Nov". */
    fun of(m: FolderMail, zone: ZoneId): String = "${name(m)}, ${date(m.at, zone)}"
    fun full(m: FolderMail, zone: ZoneId): String = "${name(m)}, ${date(m.at, zone, year = true)}"

    fun edit(at: Long, zone: ZoneId, year: Boolean = false): String = "You set this, ${date(at, zone, year)}"

    /** The host alone, with no query string or token. */
    fun host(url: String): String {
        val raw = url.trim()
        val host = runCatching { URI(raw).host }.getOrNull()?.lowercase()
            ?: raw.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        return host.trimEnd('.').ifEmpty { "a web page" }
    }

    fun web(url: String, read: LocalDate, zone: ZoneId = ZoneId.systemDefault(), year: Boolean = false): String =
        "${host(url)}, read ${read.format(if (year) long else short)}"

    fun web(url: String, read: Long, zone: ZoneId, year: Boolean = false): String = web(url, Instant.ofEpochMilli(read).atZone(zone).toLocalDate(), zone, year)
}
