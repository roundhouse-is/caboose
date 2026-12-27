package app.caboose.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
enum class SourceKind(val key: String) {
    Official("official"),
    Independent("independent"),
    People("people"),
    Press("press"),
    Aggregator("aggregator");

    companion object {
        fun of(raw: String?): SourceKind? = entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class ClaimKind(val key: String) {
    Fact("fact"),
    Marketing("marketing"),
    Opinion("opinion");

    companion object {
        fun of(raw: String?): ClaimKind = entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: Fact
    }
}

@Serializable
enum class ClaimState(val key: String) {
    Solid("solid"),
    Marketing("marketing"),
    Contested("contested"),
    NotConfirmed("not_checked"),
    Unfounded("unfounded"),
    Contradicted("contradicted"),
    View("opinion"),
}

enum class SupportVerdict { Yes, No, Unsure }

data class ExtractedClaim(
    val claim: String,
    val quote: String,
    val kind: ClaimKind = ClaimKind.Fact,
    val date: String = "",
    val about: String = "",
    val subject: String = "",
    val value: String = "",
)

data class ParsedPageClaims(
    val sourceKind: SourceKind,
    val pageDate: String,
    val claims: List<ExtractedClaim>,
)

@Serializable
data class GroundedClaim(
    val id: String,
    val lineId: String,
    val sourceN: Int,
    val host: String,
    val sourceKind: SourceKind,
    val sourceDate: String,
    val text: String,
    val quote: String,
    val kind: ClaimKind,
    val eventDate: String = "",
    val state: ClaimState = ClaimState.Solid,
    val subject: String = "",
    val about: String = "",
    val value: String = "",
    val sellerName: String = "",
)

@Serializable
data class SourceRecord(
    val n: Int,
    val url: String,
    val title: String,
    val host: String,
    val kind: SourceKind,
    val date: String,
    val status: String,
) {
    companion object {
        const val USED = "used"
        const val READ = "read"
        const val FAILED = "failed"
    }
}

data class Disagreement(
    val point: String,
    val sideA: GroundedClaim,
    val sideB: GroundedClaim,
)

data class OriginClaim(val host: String, val quote: String)

data class LightSummary(
    val verdictOrigins: Int,
    val answeredLines: Int,
    val totalLines: Int,
    val extractedClaims: Int,
    val unfoundedClaims: Int,
    val planFallback: Boolean,
    val checkedSupport: Int,
    val unsureSupport: Int,
    val givenOwn: Boolean = false,
)

data class LightResult(val isLight: Boolean, val reasons: List<String>)

/** Code-enforced grounding: quote matching, origin independence, and claim state rules. */
object ResearchGround {
    private val HYPHEN_BREAK = Regex("(\\p{L})-\\s*\\r?\\n\\s*(\\p{L})")
    private val MULTI_SPACE = Regex("[\\s\\u00A0\\u202F]+")
    private const val MIN_QUOTE_CHARS = 8

    fun normalise(text: String): String {
        val joined = HYPHEN_BREAK.replace(text, "$1$2")
        val sb = StringBuilder(joined.length)
        for (c in joined) {
            sb.append(
                when (c) {
                    '\u2018', '\u2019', '\u201A', '\u201B' -> '\''
                    '\u201C', '\u201D', '\u201E', '\u201F', '\u00AB', '\u00BB' -> '"'
                    '\u2013', '\u2014', '\u2212', '\u2011' -> '-'
                    else -> c
                }
            )
        }
        return MULTI_SPACE.replace(sb.toString(), " ").trim().lowercase()
    }

    /** True only when the normalised quote stands verbatim in the normalised page text. */
    fun quoteFound(pageText: String, quote: String): Boolean {
        val q = normalise(quote)
        if (q.length < MIN_QUOTE_CHARS) return false
        return normalise(pageText).contains(q)
    }

    /** Surrounding passage from [pageText] around [quote] for the support check. */
    fun passageAround(pageText: String, quote: String, pad: Int = 240): String {
        val words = normalise(quote).split(' ').filter { it.length >= 3 }
        val anchor = words.maxByOrNull { it.length } ?: return quote
        val idx = pageText.lowercase().indexOf(anchor)
        if (idx < 0) return quote
        val start = (idx - pad).coerceAtLeast(0)
        val end = (idx + anchor.length + pad).coerceAtMost(pageText.length)
        return pageText.substring(start, end)
    }

    /**
     * Distinct origins among [claims]. Two pages on the same host count once, and two pages
     * carrying the same normalised quote count once (an echo is not an independent origin).
     */
    fun independentOrigins(claims: List<OriginClaim>): Int {
        val hosts = HashSet<String>()
        val quotes = HashSet<String>()
        var count = 0
        for (c in claims) {
            val h = c.host.trim().lowercase().removePrefix("www.")
            val q = normalise(c.quote)
            if (h.isEmpty() || q.isEmpty()) continue
            if (h !in hosts && q !in quotes) {
                hosts += h
                quotes += q
                count++
            }
        }
        return count
    }

    fun classify(
        quoteFound: Boolean,
        support: SupportVerdict,
        claimKind: ClaimKind,
        sourceKind: SourceKind,
        independentOrigins: Int,
        contested: Boolean = false,
        contradicted: Boolean = false,
    ): ClaimState = when {
        !quoteFound -> ClaimState.Unfounded
        support == SupportVerdict.No || contradicted -> ClaimState.Contradicted
        support == SupportVerdict.Unsure -> ClaimState.NotConfirmed
        contested -> ClaimState.Contested
        claimKind == ClaimKind.Opinion || sourceKind == SourceKind.People -> ClaimState.View
        claimKind == ClaimKind.Marketing && independentOrigins < 2 -> ClaimState.Marketing
        sourceKind in setOf(SourceKind.Official, SourceKind.Independent) || independentOrigins >= 2 -> ClaimState.Solid
        else -> ClaimState.NotConfirmed
    }

    fun hostOf(url: String): String =
        url.toHttpUrlOrNull()?.host?.removePrefix("www.").orEmpty().ifBlank { "source" }
}

/** Parses structured claim extraction output from a model. Broken JSON yields no claims, never a guess. */
object ResearchClaims {
    fun parse(raw: String, defaultKind: SourceKind = SourceKind.Press): ParsedPageClaims {
        val from = raw.indexOf('{')
        val to = raw.lastIndexOf('}')
        if (from < 0 || to < from) return ParsedPageClaims(defaultKind, "", emptyList())
        val obj = runCatching { app.caboose.net.Json.parseToJsonElement(raw.substring(from, to + 1)) as? JsonObject }.getOrNull()
            ?: return ParsedPageClaims(defaultKind, "", emptyList())
        val kind = SourceKind.of((obj["source_kind"] as? JsonPrimitive)?.contentOrNull) ?: defaultKind
        val pageDate = ((obj["page_date"] as? JsonPrimitive)?.contentOrNull ?: "").trim().take(40)
        val arr = obj["claims"] as? JsonArray ?: return ParsedPageClaims(kind, pageDate, emptyList())
        val claims = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val claim = ((o["claim"] as? JsonPrimitive)?.contentOrNull ?: "").replace(Regex("\\s+"), " ").trim()
            val quote = ((o["quote"] as? JsonPrimitive)?.contentOrNull ?: "").replace(Regex("\\s+"), " ").trim()
            if (claim.isBlank() || quote.isBlank()) return@mapNotNull null
            val cKind = ClaimKind.of((o["kind"] as? JsonPrimitive)?.contentOrNull)
            val date = ((o["date"] as? JsonPrimitive)?.contentOrNull ?: "").trim().take(40)
            val about = ((o["about"] as? JsonPrimitive)?.contentOrNull ?: "").trim().take(80)
            val subject = ((o["subject"] as? JsonPrimitive)?.contentOrNull ?: "").trim().take(80)
            val value = ((o["value"] as? JsonPrimitive)?.contentOrNull ?: "").trim().take(80)
            ExtractedClaim(claim, quote, cKind, date, about, subject, value)
        }
        return ParsedPageClaims(kind, pageDate, claims)
    }
}

/** Evaluates whether a run's evidence is thin and must carry the Light report notice. */
object ResearchLight {
    fun evaluate(s: LightSummary): LightResult {
        val reasons = mutableListOf<String>()
        if (s.verdictOrigins < 2) {
            reasons += when {
                s.givenOwn -> "only their own website answered"
                s.verdictOrigins == 1 -> "only 1 source answered the main question"
                else -> "no independent source answered the main question"
            }
        }
        if (s.totalLines > 0 && s.answeredLines * 2 < s.totalLines) {
            reasons += "only ${s.answeredLines} of ${s.totalLines} lines found checked answers"
        }
        if (s.extractedClaims > 0 && s.unfoundedClaims * 3 > s.extractedClaims) {
            reasons += "${s.unfoundedClaims} of ${s.extractedClaims} quotes were not on their pages, so they were left out"
        }
        if (s.planFallback) {
            reasons += "the plan fell back to the question"
        }
        if (s.checkedSupport > 0 && s.unsureSupport * 2 > s.checkedSupport) {
            reasons += "${s.unsureSupport} of ${s.checkedSupport} support checks were unsure"
        }
        return LightResult(reasons.isNotEmpty(), reasons)
    }
}
