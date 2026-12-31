package app.caboose.folders

import kotlinx.serialization.Serializable

/**
 * Plain category shelves, source labels, payment method extraction, and failed auto-pay detection
 * for Your bills. Keeps [BillSections.all] intact for existing shared vectors while presenting
 * the calm plain shelves approved for All bills and bill detail pages. Pure.
 */
object BillCategories {
    data class ShelfDef(val key: String, val heading: String, val folded: Boolean = false, val locked: Boolean = false)

    const val PHONE_INTERNET = "phone_internet"
    const val POWER_RENT = "power_rent"
    const val SOFTWARE_CLOUD = "software_cloud"
    const val MEDIA = "media"
    const val INSURANCE = "insurance"
    const val GYM_CLUBS = "gym_clubs"
    const val MEDICAL = "medical"
    const val TAXES_FINES = "taxes_fines"
    const val ONE_OFF = "one_off"
    const val UNCATEGORISED = "uncategorised"

    const val SRC_YOU = "You set it"
    const val SRC_BILL = "From bill"
    const val SRC_BILLS = "From your bills"
    const val SRC_ORDERS = "From your orders"
    const val SRC_MAIL = "From your mail"
    const val SRC_ABOUT_ME = "From About me"
    const val SRC_PEOPLE = "From your people"
    const val SRC_WEB = "From the web"
    const val SRC_NONE = ""

    /** Plain shelves in display order. */
    val shelves = listOf(
        ShelfDef(PHONE_INTERNET, "Phone & internet"),
        ShelfDef(POWER_RENT, "Power & rent"),
        ShelfDef(SOFTWARE_CLOUD, "Software & cloud"),
        ShelfDef(MEDIA, "Media"),
        ShelfDef(INSURANCE, "Insurance"),
        ShelfDef(GYM_CLUBS, "Gym & clubs"),
        ShelfDef(MEDICAL, "Medical", locked = true),
        ShelfDef(TAXES_FINES, "Taxes & fines", folded = true),
        ShelfDef(ONE_OFF, "One-off bills"),
        ShelfDef(UNCATEGORISED, "Uncategorised"),
    )

    /** Categories that the model and web lookup are allowed to assign (excludes locked/uncategorised). */
    val assignableKeys = setOf(PHONE_INTERNET, POWER_RENT, SOFTWARE_CLOUD, MEDIA, INSURANCE, GYM_CLUBS, ONE_OFF)

    private val DELICATE_WORDS = Regex(
        """(?iu)(?:\b(?:praxis|doctor|hospital|krankenhaus|lab|labor|rehab|faith|kirche|church|partei|union|dating|adult|sex|debt\s*help)\b|\b(?:dr\.(?=\s|$|\p{L})|pharmac|medic|health|gesund|dental|politi[ck]|religi|gewerkschaft|schuldner|clinic|zahn)|(?:therap|apothek|medizin|klinik|arzt|ärzt))""",
    )
    private val FAILED_DEBIT = Regex(
        """(?i)\b(auto-?pay\s+failed|payment\s+failed|debit\s+failed|direct\s+debit\s+(?:failed|returned|bounced|declined)|card\s+declined|payment\s+declined|charge\s+failed|bounced|rücklastschrift|lastschrift\s+(?:fehlgeschlagen|zurückgegeben|abgelehnt)|zahlung\s+fehlgeschlagen|abbuchung\s+fehlgeschlagen|nicht\s+eingelöst)\b""",
    )
    private val KNOWN_METHOD = Regex(
        """(?i)\b(google\s*pay|apple\s*pay|paypal|sepa(?:\s+debit|\s+lastschrift)?|direct\s+debit|lastschrift|visa|mastercard|amex)\b|(?:card|karte|ending(?:\s+in)?|endend\s+auf)\s*(?:[*•·xX]{2,}|\.\.\.|ending\s+in\s+|endend\s+auf\s+)?\s*\d{4}\b|\b(?:\d[ -]?){13,19}\b""",
    )

    /** Cached merchant category lookup result, stored per [BillSections.merchantKey] in [FolderTold]. */
    @Serializable
    data class CachedCategory(val category: String, val source: String, val confidence: Double = 1.0, val checkedAt: Long = 0L)

    /** Resolved category key, display heading, and plain source label for one bill or merchant. */
    data class Resolved(val key: String, val heading: String, val source: String, val delicate: Boolean = false)

    fun heading(key: String): String = shelves.firstOrNull { it.key == key }?.heading ?: "Uncategorised"

    /** True when the bill or merchant touches delicate or medical topics and must NEVER leave the phone. */
    fun isDelicate(c: BillCase): Boolean =
        c.medical ||
            c.info.sub.delicate ||
            DELICATE_WORDS.containsMatchIn(c.name) ||
            DELICATE_WORDS.containsMatchIn(c.read) ||
            DELICATE_WORDS.containsMatchIn(c.info.sub.what)

    /** True when text clearly indicates a failed, declined, or bounced automatic payment. */
    fun isFailedDebit(text: String): Boolean = text.isNotBlank() && FAILED_DEBIT.containsMatchIn(text)

    /** Extracts and masks a printed payment method (label + last 4 digits only), or empty when none is printed. */
    fun extractMethod(text: String): String {
        val line = text.lines().firstOrNull { KNOWN_METHOD.containsMatchIn(it) } ?: return ""
        return app.caboose.shop.RidePdf.maskMethod(line)
    }

    /** Maps a [BillSubs.Data.kind] value (or synonym) to a plain shelf key, or null if unknown. */
    fun fromSubKind(kind: String): String? = when (kind.trim().lowercase()) {
        "phone", "mobile", "landline", "internet", "broadband", "telecom" -> PHONE_INTERNET
        "power", "gas", "heating", "electricity", "water", "utility", "utilities", "rent", "housing" -> POWER_RENT
        "software", "app", "apps", "cloud", "domain", "domains", "hosting", "ai", "saas" -> SOFTWARE_CLOUD
        "music", "video", "streaming", "news", "magazine", "media" -> MEDIA
        "car insurance", "home insurance", "insurance" -> INSURANCE
        "gym", "club", "clubs", "sport", "sports", "fitness" -> GYM_CLUBS
        else -> null
    }

    /**
     * Resolves the plain shelf and source label for [c].
     * Priority: owner override -> medical (locked) -> taxes & fines (folded) -> cached resolution ->
     * model/bill `sub.kind` -> one-off (when certain) -> Uncategorised.
     */
    fun resolve(
        c: BillCase,
        overrides: Map<String, String> = emptyMap(),
        cache: Map<String, CachedCategory> = emptyMap(),
    ): Resolved {
        val mk = BillSections.merchantKey(c.read)
        val delicate = isDelicate(c)
        overrides[mk]?.takeIf { key -> shelves.any { it.key == key } }?.let { key ->
            return Resolved(key, heading(key), SRC_YOU, delicate = delicate || key == MEDICAL)
        }
        if (c.medical) return Resolved(MEDICAL, heading(MEDICAL), SRC_BILL, delicate = true)
        if (c.section == "taxes" || c.section == "fines") return Resolved(TAXES_FINES, heading(TAXES_FINES), SRC_BILL, delicate = delicate)
        if (delicate) return Resolved(UNCATEGORISED, heading(UNCATEGORISED), SRC_NONE, delicate = true)
        cache[mk]?.takeIf { it.category in assignableKeys }?.let { hit ->
            val min = if (hit.source == SRC_WEB) 0.7 else 0.6
            if (hit.confidence >= min) return Resolved(hit.category, heading(hit.category), hit.source)
        }
        fromSubKind(c.info.sub.kind)?.let { key ->
            return Resolved(key, heading(key), SRC_BILL)
        }
        if (c.section == BillSections.ONE_OFF && c.how != BillSections.UNSURE && c.how.isNotEmpty() && c.info.sub.billing.isEmpty()) {
            return Resolved(ONE_OFF, heading(ONE_OFF), SRC_BILL)
        }
        return Resolved(UNCATEGORISED, heading(UNCATEGORISED), SRC_NONE, delicate = false)
    }

    /** Short bill-line evidence from extracted text (never for delicate, medical, or locked bills), or empty when none exists. */
    fun lineEvidence(c: BillCase, hidden: Boolean = false): String {
        if (hidden || c.medical || isDelicate(c)) return ""
        val raw = c.info.sub.what.trim()
            .ifEmpty { c.papers.asReversed().firstNotNullOfOrNull { it.info.sub.what.trim().ifEmpty { null } }.orEmpty() }
            .ifEmpty { if (c.section == "taxes" || c.section == "fines") c.info.paperWord.trim() else "" }
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trimEnd('.', ',', ';', ':')
        if (raw.isEmpty() || raw.equals(c.name.trim(), true) || raw.equals(c.read.trim(), true)) return ""
        return if (raw.length <= 40) raw else raw.take(40).substringBeforeLast(' ').ifEmpty { raw.take(40) }.trimEnd(',', ';', ':') + "\u2026"
    }

    /**
     * Source provenance line for bill and series category panels. Shows short bill-line evidence
     * when the category comes from bill text, falling back to [resolved.source] otherwise.
     */
    fun sourceLine(resolved: Resolved, c: BillCase, hidden: Boolean = false, fallbackEvidence: String = ""): String {
        if (resolved.source != SRC_BILL || resolved.delicate || resolved.key == MEDICAL || resolved.key == UNCATEGORISED || hidden) {
            return resolved.source
        }
        val evidence = lineEvidence(c, hidden).ifEmpty { fallbackEvidence.trim() }
        return if (evidence.isNotEmpty()) "Category from bill lines (\"$evidence\")" else resolved.source
    }

    /** One plain shelf for All bills. */
    data class Shelf(val key: String, val heading: String, val cases: List<BillCase>, val folded: Boolean, val locked: Boolean)

    /** Groups all [cases] into plain shelves, open bills first inside each shelf. */
    fun shelves(
        cases: List<BillCase>,
        overrides: Map<String, String> = emptyMap(),
        cache: Map<String, CachedCategory> = emptyMap(),
    ): List<Shelf> {
        val sorted = BillCases.order(cases).let { l -> l.filter { it.open && !it.unknown } + l.filter { it.unknown } + l.filter { !it.open } }
        val byKey = sorted.groupBy { resolve(it, overrides, cache).key }
        return shelves.mapNotNull { def ->
            val items = byKey[def.key].orEmpty()
            if (items.isEmpty()) null else Shelf(def.key, def.heading, items, def.folded, def.locked)
        }
    }
}
