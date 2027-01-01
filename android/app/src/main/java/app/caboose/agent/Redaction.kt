package app.caboose.agent

import kotlinx.coroutines.CancellationException
import java.util.Locale

/** PII classes detected before outgoing temporary-chat text or search queries leave the phone. */
enum class RedactionKind(
    val id: String,
    val prefix: String,
    val label: String,
    val priority: Int,
) {
    EMAIL("email", "EMAIL", "Email", 100),
    IBAN("iban", "IBAN", "IBAN", 95),
    CARD("card", "CARD", "Card", 90),
    SSN("ssn", "SSN", "Social ID", 85),
    TAX_ID("tax_id", "TAX", "Tax ID", 80),
    ACCOUNT("account", "ACCOUNT", "Account", 75),
    PHONE("phone", "PHONE", "Phone", 70),
    ADDRESS("address", "ADDRESS", "Address", 65),
    NAME("name", "NAME", "Name", 50);

    companion object {
        fun of(id: String): RedactionKind? = entries.firstOrNull { it.id == id }
    }
}

enum class RedactionAction { Redact, Keep, Remove }

/** One raw candidate span found by a local or on-device detector. */
data class DetectedSpan(
    val kind: RedactionKind,
    val start: Int,
    val end: Int,
    val value: String,
    val source: String = "local",
) {
    override fun toString(): String = "DetectedSpan(kind=${kind.id}, start=$start, end=$end, len=${value.length})"
}

/** One proposed replacement shown in the calm review card. */
data class RedactionItem(
    val id: String,
    val kind: RedactionKind,
    val start: Int,
    val end: Int,
    val original: String,
    val placeholder: String,
    val action: RedactionAction = RedactionAction.Redact,
) {
    override fun toString(): String = "RedactionItem(id=$id, kind=${kind.id}, action=$action, len=${original.length})"
}

/**
 * RAM-only mapping between placeholders and real values for one temporary chat.
 * Never persisted, backed up, logged, or stored in Room (not even the in-memory database).
 */
class RedactionMap internal constructor(
    private val toOriginal: LinkedHashMap<String, String> = LinkedHashMap(),
    private val keyToPlaceholder: LinkedHashMap<String, String> = LinkedHashMap(),
    private val counters: LinkedHashMap<RedactionKind, Int> = LinkedHashMap(),
) {
    val size: Int get() = toOriginal.size
    val isEmpty: Boolean get() = toOriginal.isEmpty()

    fun originalFor(placeholder: String): String? = toOriginal[placeholder]
    fun placeholders(): Set<String> = toOriginal.keys.toSet()

    fun placeholderFor(kind: RedactionKind, original: String): String? =
        keyToPlaceholder[RedactionEngine.normalizedKey(kind, original)]

    fun nextPlaceholder(kind: RedactionKind): String {
        var n = (counters[kind] ?: 0) + 1
        while ("[${kind.prefix}_$n]" in toOriginal) n++
        counters[kind] = n
        return "[${kind.prefix}_$n]"
    }

    fun copy(): RedactionMap = RedactionMap(
        LinkedHashMap(toOriginal),
        LinkedHashMap(keyToPlaceholder),
        LinkedHashMap(counters),
    )

    /** Records a mapping in a copy of this map and returns the updated map. */
    fun put(kind: RedactionKind, original: String, placeholder: String): RedactionMap {
        val next = copy()
        val key = RedactionEngine.normalizedKey(kind, original)
        next.toOriginal[placeholder] = original
        next.keyToPlaceholder[key] = placeholder
        val idx = Regex("""^\[${Regex.escape(kind.prefix)}_(\d+)\]$""").matchEntire(placeholder)?.groupValues?.get(1)?.toIntOrNull()
        if (idx != null && idx > (next.counters[kind] ?: 0)) next.counters[kind] = idx
        return next
    }

    fun clear() {
        toOriginal.clear()
        keyToPlaceholder.clear()
        counters.clear()
    }

    override fun toString(): String = "RedactionMap(entries=${toOriginal.size})"
}

/** Proposed redactions for one outgoing message, search query, or opted-in attachment text. */
data class RedactionProposal(
    val originalText: String,
    val enabled: Boolean,
    val items: List<RedactionItem>,
    val usedFallback: Boolean = false,
    val fallbackNote: String = "",
) {
    val count: Int get() = items.count { it.action == RedactionAction.Redact }
    val hasChanges: Boolean get() = enabled && items.any { it.action != RedactionAction.Keep }

    fun setAction(id: String, action: RedactionAction): RedactionProposal =
        copy(items = items.map { if (it.id == id) it.copy(action = action) else it })

    /** Lets the user customize the placeholder text. A blank value turns the item into Remove. */
    fun editPlaceholder(id: String, newPlaceholder: String): RedactionProposal {
        val trimmed = newPlaceholder.trim()
        return copy(
            items = items.map { item ->
                if (item.id != id) item
                else if (trimmed.isEmpty()) item.copy(action = RedactionAction.Remove)
                else item.copy(placeholder = trimmed, action = RedactionAction.Redact)
            },
        )
    }

    fun keepAll(): RedactionProposal = copy(items = items.map { it.copy(action = RedactionAction.Keep) })
    fun redactAll(): RedactionProposal = copy(items = items.map { it.copy(action = RedactionAction.Redact) })

    /** Applies the proposal right-to-left so offsets stay exact. Returns outgoing text and the updated RAM-only map. */
    fun apply(existing: RedactionMap = RedactionMap()): RedactionResult {
        if (!enabled || items.isEmpty()) {
            return RedactionResult(
                outgoingText = originalText,
                appliedCount = 0,
                keptCount = items.size,
                removedCount = 0,
                replacements = emptyMap(),
                map = existing.copy(),
            )
        }
        var out = originalText
        var map = existing.copy()
        var applied = 0
        var kept = 0
        var removed = 0
        val replacements = LinkedHashMap<String, RedactionKind>()
        for (item in items.sortedByDescending { it.start }) {
            if (item.start < 0 || item.end > out.length || item.start >= item.end) continue
            when (item.action) {
                RedactionAction.Redact -> {
                    val token = item.placeholder.ifBlank { map.nextPlaceholder(item.kind) }
                    out = out.substring(0, item.start) + token + out.substring(item.end)
                    // Plain-word custom edits are not placeholders and must not corrupt future reply restoration.
                    if (RedactionEngine.isPlaceholderToken(token)) {
                        map = map.put(item.kind, item.original, token)
                    }
                    replacements[token] = item.kind
                    applied++
                }
                RedactionAction.Keep -> kept++
                RedactionAction.Remove -> {
                    out = out.substring(0, item.start) + out.substring(item.end)
                    removed++
                }
            }
        }
        return RedactionResult(out, applied, kept, removed, replacements, map)
    }

    override fun toString(): String = "RedactionProposal(enabled=$enabled, items=${items.size}, fallback=$usedFallback)"
}

data class RedactionResult(
    val outgoingText: String,
    val appliedCount: Int,
    val keptCount: Int,
    val removedCount: Int,
    val replacements: Map<String, RedactionKind>,
    val map: RedactionMap,
) {
    override fun toString(): String =
        "RedactionResult(applied=$appliedCount, kept=$keptCount, removed=$removedCount, mapSize=${map.size})"
}

/** Detector contract so local deterministic rules and optional on-device models plug in cleanly. */
interface RedactionDetector {
    suspend fun detect(text: String): List<DetectedSpan>
}

/** Pure deterministic detector covering all 9 explicit PII classes without network calls. */
object LocalRedactionDetector : RedactionDetector {
    private val emailRegex = Regex("""(?<![\p{L}\p{N}._%+\-])[\p{L}\p{N}._%+\-]+@[\p{L}\p{N}\-]+\.[\p{L}\p{N}.\-]{2,}(?![\p{L}\p{N}])""")
    private val ibanRegex = Regex("""\b([A-Z]{2}\d{2}(?:[ \t-]?[A-Z0-9]){11,30})\b""")
    private val cardRegex = Regex("""(?<!\d)(?:\d[ \t-]?){12,18}\d(?!\d)""")
    private val cardCueRegex = Regex("""(?i)\b(?:card|visa|mastercard|amex|debit|credit|karte|kreditkarte)\b""")
    private val usSsnRegex = Regex("""(?<!\d)(?!000|666|9\d\d)\d{3}-(?!00)\d{2}-(?!0000)\d{4}(?!\d)""")
    private val deSsnRegex = Regex("""(?<![A-Za-z0-9])\d{2}[ \t]?\d{6}[ \t]?[A-Z][ \t]?\d{3}(?![A-Za-z0-9])""")
    private val ukNinoRegex = Regex("""\b(?!BG|GB|KN|NK|NT|TN|ZZ)[A-CEGHJ-PR-TW-Z][A-CEGHJ-NPR-TW-Z][ \t]?\d{2}[ \t]?\d{2}[ \t]?\d{2}[ \t]?[A-D]\b""")
    private val taxCueRegex = Regex("""(?i)\b(?:tax[ \t-]?id|tin|ein|steuer(?:[ \t-]?id|nummer)?|ust(?:[ \t-]?id(?:nr\.?)?)?|vat(?:[ \t-]?(?:id|no\.?|number))?|nif|siret)\s*(?::|#|=|is|nr\.?)?\s*(?-i:([A-Z]{0,2}\d[\dA-Z \t/-]{5,18}[\dA-Z]))(?![A-Za-z0-9])""")
    private val deVatRegex = Regex("""\bDE\d{9}\b""")
    private val accountCueRegex = Regex("""(?i)\b(?:account|acct|konto(?:nummer)?|bank[ \t-]?account|routing(?:[ \t-]?number)?|sort[ \t-]?code)(?:[ \t-]*(?:no\.?|number|nr\.?))?\s*(?::|#|=|is)?\s*(?-i:([A-Z0-9][\dA-Z \t-]{5,24}[\dA-Z]))(?![A-Za-z0-9])""")
    private val bicCueRegex = Regex("""(?i)\b(?:bic|swift)(?:[ \t-]*(?:code))?\s*(?::|#|=|is)?\s*(?-i:([A-Z]{4}[A-Z]{2}[A-Z0-9]{2}(?:[A-Z0-9]{3})?))(?![A-Za-z0-9])""")
    private val intlPhoneRegex = Regex("""(?<![\p{L}\d])(?:\+|00)\d{1,3}[\s().\-]?\d{1,4}(?:[\s().\-]?\d{2,5}){1,4}(?!\d)""")
    private val cuedPhoneRegex = Regex("""(?i)\b(?:phone|tel|telephone|mobile|cell|call|telefon|mobil|handy)\s*(?::|is|#)?\s*(\(?\d{2,5}\)?[\s.\-/]\d{2,5}(?:[\s.\-/]\d{2,5}){1,3})(?!\d)""")
    private val usPhoneRegex = Regex("""(?<!\d)\(?\d{3}\)?[\s.\-]\d{3}[\s.\-]\d{4}(?!\d)""")
    private val euAddressRegex = Regex("""(?<![\p{L}\d])([\p{Lu}][\p{L}\-]{1,40}(?:straße|strasse|str\.|weg|allee|gasse|platz|ring|damm|ufer|laan|straat|gade|gatan)[ \t]+\d{1,4}[a-zA-Z]?(?:,[ \t]*\d{4,6}[ \t]+[\p{Lu}][\p{L}\-]{1,30})?)""")
    private val enAddressRegex = Regex("""(?<!\d)(\d{1,5}[ \t]+[\p{Lu}][\p{L}'\-]*(?:[ \t]+[\p{Lu}][\p{L}'\-]*){0,2}[ \t]+(?:Street|St\.?|Avenue|Ave\.?|Road|Rd\.?|Lane|Ln\.?|Drive|Dr\.?|Boulevard|Blvd\.?|Way|Court|Ct\.?|Place|Pl\.?|Square|Sq\.?|Crescent|Terrace)(?:,[ \t]*(?:\d{4,6}|[A-Z]{1,2}\d[A-Z\d]?[ \t]?\d[A-Z]{2})[ \t]+[\p{Lu}][\p{L}\-]{1,30})?)(?![\p{L}\d])""")
    private val titledNameRegex = Regex("""\b(?:Mr\.?|Mrs\.?|Ms\.?|Mx\.?|Dr\.?|Prof\.?|Herr|Frau)[ \t]+([\p{Lu}][\p{Ll}\-']+(?:[ \t]+[\p{Lu}][\p{Ll}\-']+){0,2})""")
    private val cuedNameRegex = Regex("""(?i)\b(?:hi|hello|hey|dear|hallo|liebe[rn]?|for|to|from|für|an|von|ask|email|contact|my name is|i am|i'm|ich bin|ich heiße|ich heisse|call me|regards,|thanks,|signed)[ \t]+(?-i:([\p{Lu}][\p{Ll}\-']+[ \t]+[\p{Lu}][\p{Ll}\-']+(?:[ \t]+[\p{Lu}][\p{Ll}\-']+)?))""")

    private val ibanLengths = mapOf(
        "AT" to 20, "BE" to 16, "CH" to 21, "CZ" to 24, "DE" to 22, "DK" to 18,
        "ES" to 24, "FI" to 18, "FR" to 27, "GB" to 22, "IE" to 22, "IT" to 27,
        "LU" to 20, "NL" to 18, "NO" to 15, "PL" to 28, "PT" to 25, "SE" to 24,
    )

    private val nameStopWords = setOf(
        "sir", "madam", "team", "all", "support", "example", "please", "thank", "thanks",
        "regards", "dear", "hello", "hi", "hey", "caboose", "roundhouse", "searxng",
        "credit", "debit", "card", "tax", "account", "bank", "social", "security",
        "phone", "email", "address", "order", "invoice", "report", "note",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "may", "june", "july", "august",
        "september", "october", "november", "december",
        "new", "york", "london", "paris", "berlin", "munich", "vienna", "tokyo",
        "google", "apple", "android", "iphone",
    )

    override suspend fun detect(text: String): List<DetectedSpan> = detectNow(text)

    fun detectNow(text: String): List<DetectedSpan> {
        if (text.isBlank()) return emptyList()
        val out = mutableListOf<DetectedSpan>()

        // EMAIL
        for (m in emailRegex.findAll(text)) {
            val raw = m.value.trimEnd('.', ',', ';', ':')
            if (raw.contains('@') && raw.substringAfter('@').contains('.')) {
                out += DetectedSpan(RedactionKind.EMAIL, m.range.first, m.range.first + raw.length, raw)
            }
        }

        // IBAN (structural length check so invented mock IBANs like DE12 0000 ... are still caught)
        for (m in ibanRegex.findAll(text)) {
            val g = m.groups[1] ?: continue
            val raw = g.value.trimEnd(' ', '\t', '-')
            val compact = raw.replace(Regex("[ \t-]"), "").uppercase(Locale.ROOT)
            val country = compact.take(2)
            val expected = ibanLengths[country]
            val validLen = if (expected != null) compact.length == expected else compact.length in 15..34
            val digitCount = compact.drop(4).count { it.isDigit() }
            if (validLen && digitCount >= 6) {
                out += DetectedSpan(RedactionKind.IBAN, g.range.first, g.range.first + raw.length, raw)
            }
        }

        // CARD (Luhn-valid or explicitly cued 13..19 digits; skip all-same-digit runs)
        for (m in cardRegex.findAll(text)) {
            val raw = m.value.trim()
            val digits = raw.filter { it.isDigit() }
            if (digits.length !in 13..19) continue
            if (digits.all { it == digits[0] }) continue
            val before = text.substring((m.range.first - 24).coerceAtLeast(0), m.range.first)
            if (luhnValid(digits) || cardCueRegex.containsMatchIn(before)) {
                out += DetectedSpan(RedactionKind.CARD, m.range.first, m.range.first + raw.length, raw)
            }
        }

        // SSN / Sozialversicherungsnummer / UK NINO
        for (r in listOf(usSsnRegex, deSsnRegex, ukNinoRegex)) {
            for (m in r.findAll(text)) {
                out += DetectedSpan(RedactionKind.SSN, m.range.first, m.range.last + 1, m.value)
            }
        }

        // TAX_ID
        for (m in taxCueRegex.findAll(text)) {
            val g = m.groups[1] ?: continue
            val raw = g.value.trimEnd(' ', '\t', '-', '/')
            if (raw.count { it.isDigit() } >= 6) {
                out += DetectedSpan(RedactionKind.TAX_ID, g.range.first, g.range.first + raw.length, raw)
            }
        }
        for (m in deVatRegex.findAll(text)) {
            out += DetectedSpan(RedactionKind.TAX_ID, m.range.first, m.range.last + 1, m.value)
        }

        // ACCOUNT
        for (m in accountCueRegex.findAll(text)) {
            val g = m.groups[1] ?: continue
            val raw = g.value.trimEnd(' ', '\t', '-')
            if (raw.count { it.isDigit() } >= 4) {
                out += DetectedSpan(RedactionKind.ACCOUNT, g.range.first, g.range.first + raw.length, raw)
            }
        }
        for (m in bicCueRegex.findAll(text)) {
            val g = m.groups[1] ?: continue
            out += DetectedSpan(RedactionKind.ACCOUNT, g.range.first, g.range.last + 1, g.value)
        }

        // PHONE
        for (m in intlPhoneRegex.findAll(text)) {
            val raw = m.value.trimEnd(' ', '\t', '.', '-', '(', ')')
            val digits = raw.count { it.isDigit() }
            if (digits in 7..15) {
                out += DetectedSpan(RedactionKind.PHONE, m.range.first, m.range.first + raw.length, raw)
            }
        }
        for (m in cuedPhoneRegex.findAll(text)) {
            val g = m.groups[1] ?: continue
            val raw = g.value.trimEnd(' ', '\t', '.', '-', '/', '(', ')')
            val digits = raw.count { it.isDigit() }
            if (digits in 7..15) {
                out += DetectedSpan(RedactionKind.PHONE, g.range.first, g.range.first + raw.length, raw)
            }
        }
        for (m in usPhoneRegex.findAll(text)) {
            val raw = m.value.trim()
            if (raw.count { it.isDigit() } == 10) {
                out += DetectedSpan(RedactionKind.PHONE, m.range.first, m.range.first + raw.length, raw)
            }
        }

        // ADDRESS
        for (r in listOf(euAddressRegex, enAddressRegex)) {
            for (m in r.findAll(text)) {
                val g = m.groups[1] ?: continue
                val raw = g.value.trimEnd(',', '.', ' ')
                out += DetectedSpan(RedactionKind.ADDRESS, g.range.first, g.range.first + raw.length, raw)
            }
        }

        // NAME
        for (m in titledNameRegex.findAll(text)) {
            val g = m.groups[1] ?: continue
            val raw = trimName(g.value)
            if (isPlausibleName(raw, allowSingle = true)) {
                out += DetectedSpan(RedactionKind.NAME, g.range.first, g.range.first + raw.length, raw)
            }
        }
        for (m in cuedNameRegex.findAll(text)) {
            val g = m.groups[1] ?: continue
            val raw = trimName(g.value)
            if (isPlausibleName(raw, allowSingle = false)) {
                out += DetectedSpan(RedactionKind.NAME, g.range.first, g.range.first + raw.length, raw)
            }
        }

        return out
    }

    internal fun luhnValid(digits: String): Boolean {
        if (digits.isEmpty() || digits.any { !it.isDigit() }) return false
        var sum = 0
        var dbl = false
        for (i in digits.length - 1 downTo 0) {
            var d = digits[i] - '0'
            if (dbl) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            dbl = !dbl
        }
        return sum % 10 == 0
    }

    private fun trimName(raw: String): String = raw.trimEnd(',', '.', ';', ':', '!', '?')

    private fun isPlausibleName(raw: String, allowSingle: Boolean): Boolean {
        val parts = raw.split(Regex("[ \t]+")).filter { it.isNotEmpty() }
        if (parts.isEmpty() || (!allowSingle && parts.size < 2)) return false
        if (parts.any { it.length < 2 }) return false
        return parts.none { it.lowercase(Locale.ROOT) in nameStopWords }
    }
}

/** Result of running local + optional on-device model detection with graceful fallback. */
data class DetectionOutcome(
    val spans: List<DetectedSpan>,
    val usedFallback: Boolean = false,
    val fallbackNote: String = "",
)

/**
 * Runs deterministic local detection, and optionally merges an on-device model detector.
 * Never sends raw unredacted text to a remote model; falls back cleanly to local rules if unavailable or failing.
 */
class HybridRedactionDetector(
    private val local: RedactionDetector = LocalRedactionDetector,
    private val model: RedactionDetector? = null,
    private val onDeviceAvailable: () -> Boolean = { TempChatPrivacy.onDeviceModel().available },
) {
    suspend fun detect(text: String): DetectionOutcome {
        val localSpans = try {
            local.detect(text)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return DetectionOutcome(emptyList(), usedFallback = true, fallbackNote = "Automatic detection failed. Review before sending.")
        }
        if (model == null || !onDeviceAvailable()) {
            return DetectionOutcome(localSpans, usedFallback = false, fallbackNote = "")
        }
        return try {
            DetectionOutcome(localSpans + model.detect(text), usedFallback = false, fallbackNote = "")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            DetectionOutcome(localSpans, usedFallback = true, fallbackNote = "On-device model check failed. Used local rules only.")
        }
    }
}

/** Pure redaction pipeline shared across Android and iOS via `temp-chat-redaction.json`. */
object RedactionEngine {
    const val FALLBACK_NO_MODEL = "Used local rules only."
    const val ATTACHMENT_IMAGE_NOTE = "Handwriting and text inside photos are not redacted automatically in v1."
    const val ATTACHMENT_PDF_NOTE = "Turn on Redact for a file to check its extracted words before sending."
    const val MAPPING_NOTE = "Mapping stays in memory only. Never saved."

    val hiddenFirstItems: List<String> = listOf(
        "Names & emails",
        "Phone numbers",
        "Cards, IBAN, accounts",
        "Tax & social IDs",
        "Street addresses",
    )

    val stillLeavesItems: List<String> = listOf(
        "Sentence meaning",
        "Unflagged words",
        "Handwriting in photos",
        "Dates & amounts",
        "IP without proxy",
    )

    fun reviewTitle(count: Int): String =
        if (count == 1) "Hide 1 detail before send?" else "Hide $count details before send?"

    fun attachmentNotice(hasImages: Boolean, hasPdfs: Boolean): String = buildList {
        if (hasImages) add(ATTACHMENT_IMAGE_NOTE)
        if (hasPdfs) add(ATTACHMENT_PDF_NOTE)
    }.joinToString(" ")

    private val placeholderTokenRegex = Regex("""^\[[^\[\]]+\]$""")

    /** True when [token] uses bracketed placeholder syntax (such as `[NAME_1]` or `[CLIENT]`) safe for local restore. */
    fun isPlaceholderToken(token: String): Boolean = placeholderTokenRegex.matches(token.trim())

    /** Canonical comparison key so the same detail reuses the same placeholder across turns. */
    fun normalizedKey(kind: RedactionKind, original: String): String {
        val base = when (kind) {
            RedactionKind.EMAIL -> original.trim().lowercase(Locale.ROOT)
            RedactionKind.IBAN, RedactionKind.CARD, RedactionKind.PHONE,
            RedactionKind.ACCOUNT, RedactionKind.SSN, RedactionKind.TAX_ID,
            -> original.replace(Regex("[\\s().\\-/]"), "").uppercase(Locale.ROOT)
            RedactionKind.ADDRESS, RedactionKind.NAME -> original.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
        }
        return "${kind.id}:$base"
    }

    /** Resolves overlapping spans: higher priority wins, then longer span, then earlier start. */
    fun resolveOverlaps(spans: List<DetectedSpan>, textLength: Int = Int.MAX_VALUE): List<DetectedSpan> {
        val valid = spans.filter { it.start >= 0 && it.end > it.start && it.end <= textLength && it.value.isNotEmpty() }
            .sortedWith(
                compareByDescending<DetectedSpan> { it.kind.priority }
                    .thenByDescending { it.end - it.start }
                    .thenBy { it.start },
            )
        val picked = mutableListOf<DetectedSpan>()
        for (candidate in valid) {
            val overlaps = picked.any { candidate.start < it.end && candidate.end > it.start }
            if (!overlaps) picked += candidate
        }
        return picked.sortedBy { it.start }
    }

    /** Builds a reviewable proposal from raw text and detected spans. Reuses placeholders already in [existing]. */
    fun propose(
        text: String,
        spans: List<DetectedSpan>,
        existing: RedactionMap = RedactionMap(),
        enabled: Boolean = true,
        usedFallback: Boolean = false,
        fallbackNote: String = "",
    ): RedactionProposal {
        if (!enabled || text.isBlank()) {
            return RedactionProposal(text, enabled = enabled, items = emptyList(), usedFallback = usedFallback, fallbackNote = fallbackNote)
        }
        val resolved = resolveOverlaps(spans, text.length)
        var working = existing.copy()
        val items = resolved.mapIndexed { idx, s ->
            val original = text.substring(s.start, s.end)
            val placeholder = working.placeholderFor(s.kind, original)
                ?: working.nextPlaceholder(s.kind).also { token -> working = working.put(s.kind, original, token) }
            RedactionItem(
                id = "r${idx + 1}",
                kind = s.kind,
                start = s.start,
                end = s.end,
                original = original,
                placeholder = placeholder,
                action = RedactionAction.Redact,
            )
        }
        return RedactionProposal(text, enabled = true, items = items, usedFallback = usedFallback, fallbackNote = fallbackNote)
    }

    /** Convenience synchronous helper using [LocalRedactionDetector]. */
    fun proposeLocal(text: String, existing: RedactionMap = RedactionMap(), enabled: Boolean = true): RedactionProposal =
        propose(text, if (enabled) LocalRedactionDetector.detectNow(text) else emptyList(), existing, enabled)

    /** Per-attachment proposal. Default is OFF: returns empty proposal unless [switches.shouldRedactAttachment(attachmentId)] is true. */
    fun proposeAttachment(
        attachmentId: String,
        extractedText: String,
        switches: TempChatSwitches,
        existing: RedactionMap = RedactionMap(),
        spans: List<DetectedSpan>? = null,
    ): RedactionProposal {
        val enabled = switches.shouldRedactAttachment(attachmentId)
        if (!enabled || extractedText.isBlank()) {
            return RedactionProposal(extractedText, enabled = false, items = emptyList())
        }
        val detected = spans ?: LocalRedactionDetector.detectNow(extractedText)
        return propose(extractedText, detected, existing, enabled = true)
    }

    /** Applies automatic local redaction to an outgoing search query when [enabled] is true. */
    fun redactSearchQuery(
        query: String,
        existing: RedactionMap = RedactionMap(),
        enabled: Boolean = true,
        spans: List<DetectedSpan>? = null,
    ): RedactionResult {
        if (!enabled || query.isBlank()) {
            return RedactionResult(query, 0, 0, 0, emptyMap(), existing.copy())
        }
        val detected = spans ?: LocalRedactionDetector.detectNow(query)
        return propose(query, detected, existing, enabled = true).apply(existing)
    }

    /**
     * Restores placeholders back to real values locally using a single-pass regex.
     * Single-pass prevents double-expansion if a real value itself contains another placeholder string.
     */
    fun restore(text: String, map: RedactionMap): String {
        if (text.isEmpty() || map.isEmpty) return text
        val keys = map.placeholders().sortedByDescending { it.length }
        if (keys.isEmpty()) return text
        val pattern = Regex(keys.joinToString("|") { Regex.escape(it) })
        return pattern.replace(text) { m -> map.originalFor(m.value) ?: m.value }
    }
}

/**
 * Thread-safe RAM-only redaction session belonging to one [TempChat.Session].
 * Real values never enter Room, preferences, backups, or logs.
 */
class RedactionSession(
    private val detector: HybridRedactionDetector = HybridRedactionDetector(),
) {
    private val lock = Any()
    private var map = RedactionMap()

    val size: Int get() = synchronized(lock) { map.size }
    val isEmpty: Boolean get() = synchronized(lock) { map.isEmpty }

    fun snapshot(): RedactionMap = synchronized(lock) { map.copy() }

    suspend fun propose(text: String, enabled: Boolean): RedactionProposal {
        if (!enabled || text.isBlank()) return RedactionProposal(text, enabled = enabled, items = emptyList())
        val outcome = detector.detect(text)
        return synchronized(lock) {
            RedactionEngine.propose(text, outcome.spans, map, enabled = true, usedFallback = outcome.usedFallback, fallbackNote = outcome.fallbackNote)
        }
    }

    suspend fun proposeAttachment(attachmentId: String, extractedText: String, switches: TempChatSwitches): RedactionProposal {
        if (!switches.shouldRedactAttachment(attachmentId) || extractedText.isBlank()) {
            return RedactionProposal(extractedText, enabled = false, items = emptyList())
        }
        val outcome = detector.detect(extractedText)
        return synchronized(lock) {
            RedactionEngine.propose(extractedText, outcome.spans, map, enabled = true, usedFallback = outcome.usedFallback, fallbackNote = outcome.fallbackNote)
        }
    }

    /** Records mappings from an approved proposal in RAM and returns the outgoing placeholder text. */
    fun apply(proposal: RedactionProposal): RedactionResult = synchronized(lock) {
        val result = proposal.apply(map)
        map = result.map
        result
    }

    /** Redacts an outgoing search query in RAM and returns the safe query to send. */
    fun redactSearchQuery(query: String, enabled: Boolean): String = synchronized(lock) {
        val result = RedactionEngine.redactSearchQuery(query, map, enabled = enabled)
        map = result.map
        result.outgoingText
    }

    /** Restores placeholders locally for UI display only; never mutates the stored conversation text. */
    fun restore(text: String): String = synchronized(lock) { RedactionEngine.restore(text, map) }

    fun clear() = synchronized(lock) { map.clear() }

    override fun toString(): String = "RedactionSession(entries=$size)"
}
