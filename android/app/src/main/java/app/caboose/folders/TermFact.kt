package app.caboose.folders

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One condition or term of an agreement, kept as JSON in [FolderEntry.plan] on a [FolderEntry] of kind [KIND]. Every field comes from the model
 * for one paper and is checked against a verbatim quote by [TermsCheck]. Code merges the facts with [AgreementTerms].
 */
@Serializable
data class TermFact(
    val agreement_kind: String = "",
    val agreement_id: String = "",
    val parties: String = "",
    val topic: String = "",
    val effect: String = BASE,
    val scope: String = AGREEMENT,
    val leg: String = "",
    val item: String = "",
    val label: String = "",
    val summary: String = "",
    val detail: Map<String, String> = emptyMap(),
    val quote: String = "",
    val terms_link: String = "",
    /** The question whether it is something to bring has its answer, see [BringSame.BRINGS]. */ val asked: Boolean = false,
) {
    fun text(): String = json.encodeToString(serializer(), this)
    val kind get() = agreement_kind
    /** The same as a rule, since it is nothing to bring. */
    fun ruled() = copy(topic = "item_rules", label = "")
    val plainLabel get() = label.ifEmpty { labelFor(topic) }

    companion object {
        const val KIND = "term"
        const val BASE = "base"
        const val ADDS = "adds"
        const val REPLACES = "replaces"
        const val CANCELS = "cancels"
        const val WEB = "web"
        const val AGREEMENT = "agreement"
        const val LEG = "leg"
        const val ITEM = "item"
        const val PERSON = "person"
        val effects = setOf(BASE, ADDS, REPLACES, CANCELS, WEB)
        val scopes = setOf(AGREEMENT, LEG, ITEM, PERSON)
        val kinds = setOf("flight", "train", "bus", "boat", "stay", "car", "event", "subscription", "telecom", "utility", "insurance", "lease", "gym", "purchase", "other")
        val detailKeys = setOf("start", "end", "term", "notice", "renewal", "cancel_how", "cancel_link", "price", "period", "count", "weight", "size", "amount", "until", "window", "excess", "departs", "leaves_from", "journey", "direction")

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun of(e: FolderEntry): TermFact? = if (e.kind != KIND) null else runCatching { json.decodeFromString<TermFact>(e.plan) }.getOrNull()?.let { if (e.source != FolderEntry.MAIL || e.confirmed || e.fix.isNotEmpty()) it else plain(it) }
        /** [f] without what is nothing to bring or to do, which goes to the rules. What the person reads there is unchanged. */
        private fun plain(f: TermFact): TermFact = if (f.topic != "bring") f else BringSame.task(f.summary).let { t -> if (t.isEmpty() && f.summary.isNotBlank()) f.ruled() else f.copy(summary = t) }
        fun ofText(text: String): TermFact? = runCatching { json.decodeFromString<TermFact>(text) }.getOrNull()

        /** The plain label of a topic when the model gave none. Never derived from the paper's words. */
        fun labelFor(topic: String): String = when (topic.substringBefore('.')) {
            "parties" -> "Parties"
            "plan_tier" -> "Fare"
            "dates_term" -> "Term"
            "notice_cancel" -> "Notice and cancel"
            "price" -> "Price"
            "included" -> "Included"
            "excluded" -> "Excluded"
            "allowance" -> when (topic.substringAfter('.', "")) {
                "bag_checked" -> "Checked bag"
                "bag_cabin" -> "Cabin bag"
                "bag_underseat" -> "Under-seat bag"
                "mileage" -> "Mileage"
                "fuel" -> "Fuel"
                else -> "Allowance"
            }
            "deadlines" -> when (topic.substringAfter('.', "")) {
                "checkin" -> "Check-in"
                "gate" -> "Gate closes"
                "doors" -> "Doors open"
                else -> "Deadline"
            }
            "bring" -> "What to bring"
            "rights" -> when (topic.substringAfter('.', "")) {
                "cancel_free" -> "Free cancellation until"
                "withdrawal" -> "Withdrawal"
                "return" -> "Return window"
                "warranty" -> "Warranty"
                "changes" -> "Changes"
                "refunds" -> "Refunds"
                else -> "Rights"
            }
            "addon" -> "Added later"
            "item_rules" -> "Item and use rules"
            "agreement" -> "Agreement"
            else -> topic.replace('_', ' ').replaceFirstChar { it.uppercase() }.ifEmpty { "Term" }
        }
    }
}
