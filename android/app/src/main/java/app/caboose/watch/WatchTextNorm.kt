package app.caboose.watch

import app.caboose.agent.HtmlText
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Pure extraction, relative-time/counter normalization, compact hashing, section hashing,
 * and bounded diffing for standing watches. Zero raw HTML is stored in hashes or backups.
 */
object WatchTextNorm {
    private val json = Json { encodeDefaults = true }

    data class ExtractedPage(
        val title: String,
        val rawText: String,
        val normalizedText: String,
        val hashText: String,
        val contentHash: String,
        val sectionHashes: Map<String, String>,
        val isThin: Boolean,
    )

    data class SnapshotDiff(
        val isInitialBaseline: Boolean,
        val isPostRestoreRebaseline: Boolean,
        val changed: Boolean,
        val newHash: String,
        val newSectionHashes: Map<String, String>,
        val changedSections: List<String>,
        val diffText: String,
        val snapshotText: String,
    )

    private val smartSpaces = Regex("[\\u00A0\\u202F]+")
    private val multiBlankLines = Regex("\\n{3,}")
    private val multiSpaces = Regex("[ \\t]+")

    // Relative time expressions: English and German metadata churn, never concrete dates or prose durations.
    private val justNow = Regex("(?i)\\b(?:just now|moments? ago|a moment ago|gerade eben|soeben)\\b")
    private val relAgoLong = Regex(
        "(?i)\\b(?:about |around |almost |over |nearly |an? |\\d+)\\s+" +
            "(?:seconds?|secs?|minutes?|mins?|hours?|hrs?|days?|weeks?|wks?|months?|mos?|years?|yrs?)\\s+ago\\b"
    )
    private val relAgoShort = Regex("(?i)\\b\\d+\\s*[smhdwy]\\s+ago\\b")
    private val relAgoDe = Regex(
        "(?i)\\bvor\\s+(?:ein(?:em|er|en)?|\\d+)\\s+" +
            "(?:sekunde[n]?|minute[n]?|stunde[n]?|tag(?:e|en)?|woche[n]?|monat(?:e|en)?|jahr(?:e|en)?)\\b"
    )
    private val relMetaDay = Regex(
        "(?i)\\b(posted|updated|edited|published|modified|last\\s+checked|aktualisiert|veröffentlicht)" +
            "(\\s*:?\\s+)(?:today|yesterday|heute|gestern)\\b"
    )
    private val relUpdatedOn = Regex(
        "(?i)\\b(updated|posted|edited|published|modified)\\s+(?:\\d{1,2}\\s*[smhdwy])\\b"
    )

    // Volatile counters: comment, view, like, reply, share, upvote, reaction counts.
    private val counterNum = "\\d+(?:[.,]\\d+)?\\s*[kKmMbB]?"
    private val counterWord = "(?:comments?|kommentare?n?|views?|aufrufe?n?|likes?|gefällt\\s+mir|" +
        "replies|reply|antworten|antwort|shares?|upvotes?|reactions?|reaktionen|reads?)"
    private val volatileCounter = Regex("(?i)(?<![\\p{L}\\d])$counterNum\\s+($counterWord)(?![\\p{L}\\d])")
    private val volatileCounterLabel = Regex("(?i)\\b(comments?|views?|likes?|replies|shares?|upvotes?|reactions?|kommentare|aufrufe)\\s*[:\\(]\\s*$counterNum\\s*\\)?")
    private val headingLine = Regex("^(#{1,6})\\s+(.+)$")

    // Cookie/consent boilerplate lines that occasionally survive HTML stripping.
    private val consentLine = Regex(
        "(?i)^(?:we use cookies|this site uses cookies|accept all cookies|manage cookie preferences|" +
            "reject non-essential cookies|cookie settings|privacy preferences|diese website verwendet cookies|" +
            "alle cookies akzeptieren)\\b.*$"
    )

    fun extract(html: String, baseUrl: String): ExtractedPage {
        val doc = HtmlText.convert(html, baseUrl)
        val combined = buildString {
            if (doc.title.isNotBlank()) append("# ").append(doc.title.trim()).append("\n\n")
            append(doc.text.trim())
        }.trim()
        val stripped = stripConsentLines(combined)
        val normalized = normalizeVolatile(stripped)
        val hashText = canonicalForHash(normalized)
        val contentHash = sha256Hex(hashText)
        val sections = sectionHashes(normalized)
        val isThin = doc.text.trim().length < WatchLimits.THIN_TEXT_CHARS
        return ExtractedPage(
            title = doc.title.trim(),
            rawText = stripped,
            normalizedText = normalized,
            hashText = hashText,
            contentHash = contentHash,
            sectionHashes = sections,
            isThin = isThin,
        )
    }

    fun stripConsentLines(text: String): String =
        text.lines()
            .filterNot { line ->
                val t = line.trim()
                t.length in 1..240 && consentLine.matches(t)
            }
            .joinToString("\n")
            .replace(multiBlankLines, "\n\n")
            .trim()

    fun normalizeVolatile(text: String): String {
        val normalizedChars = buildString(text.length) {
            for (c in text.replace("\r\n", "\n").replace('\r', '\n')) {
                append(
                    when (c) {
                        '\u2018', '\u2019', '\u201A', '\u201B' -> '\''
                        '\u201C', '\u201D', '\u201E', '\u201F', '\u00AB', '\u00BB' -> '"'
                        '\u2013', '\u2014', '\u2212', '\u2011' -> '-'
                        else -> c
                    }
                )
            }
        }
        var s = smartSpaces.replace(normalizedChars, " ")
        s = relAgoLong.replace(s, "<rel_time>")
        s = relAgoShort.replace(s, "<rel_time>")
        s = relAgoDe.replace(s, "<rel_time>")
        s = justNow.replace(s, "<rel_time>")
        s = relMetaDay.replace(s) { m -> "${m.groupValues[1]}${m.groupValues[2]}<rel_time>" }
        s = relUpdatedOn.replace(s) { m -> "${m.groupValues[1]} <rel_time>" }
        s = volatileCounter.replace(s) { m -> "<count> ${canonicalCounterWord(m.groupValues[1])}" }
        s = volatileCounterLabel.replace(s) { m -> "${canonicalCounterWord(m.groupValues[1])}: <count>" }
        return s.lines()
            .joinToString("\n") { multiSpaces.replace(it, " ").trim() }
            .replace(multiBlankLines, "\n\n")
            .trim()
    }

    private fun canonicalCounterWord(raw: String): String = when (val w = raw.lowercase().replace(multiSpaces, " ")) {
        "comment", "comments" -> "comments"
        "kommentar", "kommentare", "kommentaren" -> "kommentare"
        "view", "views" -> "views"
        "aufruf", "aufrufe", "aufrufen" -> "aufrufe"
        "like", "likes" -> "likes"
        "reply", "replies" -> "replies"
        "antwort", "antworten" -> "antworten"
        "share", "shares" -> "shares"
        "upvote", "upvotes" -> "upvotes"
        "reaction", "reactions" -> "reactions"
        "reaktion", "reaktionen" -> "reaktionen"
        "read", "reads" -> "reads"
        else -> w
    }

    fun canonicalForHash(normalizedText: String): String =
        normalizedText
            .lowercase()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val out = CharArray(digest.size * 2)
        val hex = "0123456789abcdef"
        for (i in digest.indices) {
            val b = digest[i].toInt() and 0xFF
            out[i * 2] = hex[b ushr 4]
            out[i * 2 + 1] = hex[b and 0x0F]
        }
        return String(out)
    }

    fun sections(normalizedText: String): Map<String, String> {
        val out = LinkedHashMap<String, StringBuilder>()
        var current = "intro"
        for (line in normalizedText.lines()) {
            val m = headingLine.matchEntire(line.trim())
            if (m != null) {
                val label = m.groupValues[2].trim().lowercase().take(120)
                if (label.isNotEmpty()) current = label
                out.getOrPut(current) { StringBuilder() }
            } else if (line.isNotBlank()) {
                val sb = out.getOrPut(current) { StringBuilder() }
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(line.trim())
            }
        }
        return out.mapValues { it.value.toString().trim() }.filterValues { it.isNotEmpty() }
    }

    fun sectionHashes(
        normalizedText: String,
        maxBytes: Int = WatchLimits.MAX_SECTION_HASHES_BYTES,
    ): Map<String, String> {
        val raw = sections(normalizedText)
        val hashed = LinkedHashMap<String, String>()
        for ((k, body) in raw) {
            hashed[k] = sha256Hex(canonicalForHash(body))
        }
        return capSectionHashes(hashed, maxBytes)
    }

    fun capSectionHashes(hashes: Map<String, String>, maxBytes: Int = WatchLimits.MAX_SECTION_HASHES_BYTES): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var used = 2 // {}
        for ((k, v) in hashes) {
            val entryBytes = json.encodeToString(k).toByteArray(Charsets.UTF_8).size +
                json.encodeToString(v).toByteArray(Charsets.UTF_8).size + 2
            if (used + entryBytes > maxBytes) break
            out[k] = v
            used += entryBytes
        }
        return out
    }

    fun capUtf8(text: String, maxBytes: Int): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        var end = maxBytes
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8).trimEnd()
    }

    fun diffBlocks(
        oldSnapshot: String,
        newSnapshot: String,
        maxBytes: Int = WatchLimits.MAX_DIFF_BYTES,
    ): String {
        val oldLines = oldSnapshot.lines().map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
        val added = newSnapshot.lines().map { it.trim() }.filter { it.isNotEmpty() && it !in oldLines }
        return capUtf8(added.joinToString("\n"), maxBytes)
    }

    /**
     * Collects raw lines whose normalized form is absent from [oldSnapshot], so the judge sees
     * original wording instead of `<rel_time>` or `<count>` placeholders when quoting verbatim.
     */
    fun diffRawBlocks(
        oldSnapshot: String,
        newRawText: String,
        maxBytes: Int = WatchLimits.MAX_DIFF_BYTES,
    ): String {
        val oldLines = oldSnapshot.lines().map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
        val added = newRawText.lines().mapNotNull { line ->
            val raw = line.trim()
            if (raw.isEmpty()) return@mapNotNull null
            val norm = normalizeVolatile(raw)
            if (norm.isNotEmpty() && norm !in oldLines) raw else null
        }
        return capUtf8(added.joinToString("\n"), maxBytes)
    }

    fun compareSnapshot(
        oldHash: String,
        oldSectionHashes: Map<String, String>,
        oldSnapshot: String,
        newNormalized: String,
        newRawText: String = newNormalized,
    ): SnapshotDiff {
        val hashText = canonicalForHash(newNormalized)
        val newHash = sha256Hex(hashText)
        val newSections = sectionHashes(newNormalized)
        val boundedSnapshot = capUtf8(newNormalized, WatchLimits.MAX_SNAPSHOT_BYTES)
        if (oldHash.isBlank()) {
            return SnapshotDiff(
                isInitialBaseline = true,
                isPostRestoreRebaseline = false,
                changed = false,
                newHash = newHash,
                newSectionHashes = newSections,
                changedSections = emptyList(),
                diffText = "",
                snapshotText = boundedSnapshot,
            )
        }
        if (newHash == oldHash) {
            return SnapshotDiff(
                isInitialBaseline = false,
                isPostRestoreRebaseline = false,
                changed = false,
                newHash = newHash,
                newSectionHashes = newSections,
                changedSections = emptyList(),
                diffText = "",
                snapshotText = boundedSnapshot,
            )
        }
        if (oldSnapshot.isBlank()) {
            return SnapshotDiff(
                isInitialBaseline = false,
                isPostRestoreRebaseline = true,
                changed = true,
                newHash = newHash,
                newSectionHashes = newSections,
                changedSections = newSections.filter { (k, v) -> oldSectionHashes[k] != v }.keys.toList(),
                diffText = capUtf8(newRawText, WatchLimits.MAX_DIFF_BYTES),
                snapshotText = boundedSnapshot,
            )
        }
        val changedSections = newSections.filter { (k, v) -> oldSectionHashes[k] != v }.keys.toList()
        val diff = diffRawBlocks(oldSnapshot, newRawText, WatchLimits.MAX_DIFF_BYTES)
        return SnapshotDiff(
            isInitialBaseline = false,
            isPostRestoreRebaseline = false,
            changed = diff.isNotBlank() || changedSections.isNotEmpty(),
            newHash = newHash,
            newSectionHashes = newSections,
            changedSections = changedSections,
            diffText = diff,
            snapshotText = boundedSnapshot,
        )
    }

    fun decodeSectionHashes(raw: String): Map<String, String> =
        if (raw.isBlank() || raw == "{}") emptyMap()
        else runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())

    fun encodeSectionHashes(map: Map<String, String>): String =
        json.encodeToString(capSectionHashes(map))

    fun decodeStringList(raw: String): List<String> =
        if (raw.isBlank() || raw == "[]") emptyList()
        else runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())

    fun encodeStringList(items: List<String>, maxItems: Int): String =
        json.encodeToString(items.distinct().takeLast(maxItems))
}
