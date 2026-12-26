package app.caboose.mail

import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.serialization.json.*

/** The headers of one message that a rule's code predicate can see. */
data class Header(
    val uid: Long, val from: String, val fromName: String = "", val subject: String, val dateMs: Long,
    val messageId: String = "", val inReplyTo: String = "", val references: String = "",
    val unread: Boolean = true, val hasAttachment: Boolean = false, val listHeader: Boolean = false,
    /** Begun and never sent. */ val draft: Boolean = false,
    /** [uid] is one of the sent folder, because the mailbox has none for all mail. */ val sent: Boolean = false,
) {
    val domain get() = Mime.domain(from)
    /** What a chat knows the mail by, in the mailbox [box]. */
    fun ref(box: String) = MsgId(box, if (sent) "sent" else "all", uid).toString()
}

sealed interface RuleOutcome {
    data object Match : RuleOutcome
    data object NoMatch : RuleOutcome
    /** A plain-words condition and neither a decision model nor a chat model. The rule does not run. */
    data object NeedsModel : RuleOutcome
    /** The model was late or unreadable. No match now, retried at the next job for 24 hours. */
    data object Late : RuleOutcome
}

/** The models a rule may ask. Both are optional; neither is ever guessed. */
interface Judge {
    val hasDecision: Boolean
    val hasSmall: Boolean
    suspend fun decide(condition: String, wrapped: String): Scored
    /** Null when late or unreadable. */
    suspend fun small(condition: String, wrapped: String): Word?
}

object Rules {
    const val MATCH_AT = 0.75
    const val ASK_SMALL_AT = 0.3
    const val RETRY_MS = 24 * 3_600_000L

    /** Step 1: sender, domain, subject words, attachment. Failure stops here and no model is asked. */
    fun codeMatch(r: WatchRule, h: Header): Boolean {
        if (r.from.isNotBlank() && !h.from.contains(r.from.trim().lowercase()) && !h.fromName.lowercase().contains(r.from.trim().lowercase())) return false
        if (r.domain.isNotBlank() && !(h.domain == r.domain.lowercase() || h.domain.endsWith("." + r.domain.lowercase()))) return false
        if (r.subjectWords.isNotEmpty() && r.subjectWords.none { h.subject.lowercase().contains(it.lowercase()) }) return false
        if (r.hasAttachment && !h.hasAttachment) return false
        return true
    }

    /** True when the rule has anything to judge besides the text condition; an empty rule would match every message. */
    fun hasPredicate(r: WatchRule) = r.from.isNotBlank() || r.domain.isNotBlank() || r.subjectWords.isNotEmpty() || r.hasAttachment || r.textCondition.isNotBlank()

    suspend fun evaluate(r: WatchRule, h: Header, wrapped: () -> String, judge: Judge): RuleOutcome {
        if (!codeMatch(r, h)) return RuleOutcome.NoMatch
        if (r.textCondition.isBlank()) return RuleOutcome.Match
        if (!judge.hasDecision && !judge.hasSmall) return RuleOutcome.NeedsModel
        val text = wrapped()
        if (judge.hasDecision) when (val d = judge.decide(r.textCondition, text)) {
            is Scored.Of -> {
                val p = d.p() ?: return RuleOutcome.Late
                if (p >= MATCH_AT) return RuleOutcome.Match
                if (p < ASK_SMALL_AT || !judge.hasSmall) return RuleOutcome.NoMatch
            }
            // Kept for later, such a mail would be dropped after a day without a word.
            Scored.Missing, Scored.Unread -> if (!judge.hasSmall) return RuleOutcome.NeedsModel
            Scored.Silent -> return RuleOutcome.Late
        }
        return when (judge.small(r.textCondition, text)) { null, Word.Unclear -> RuleOutcome.Late; Word.Yes -> RuleOutcome.Match; else -> RuleOutcome.NoMatch }
    }

    /** A reminder is answered when a message that names the thread comes from someone other than the user. */
    fun replied(candidates: List<Header>, own: String): Boolean = candidates.any { it.from.lowercase() != own.lowercase() }

    /** The rule in a call of the chat. The card that asks and the rule that is kept are both made from it. */
    fun asked(r: JsonObject, id: String = ""): WatchRule {
        fun s(k: String) = (r[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return WatchRule(id = id, label = s("label").ifBlank { "Rule" }.take(40), from = s("from").take(80), domain = s("domain").take(80),
            subjectWords = (r["subject_words"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.take(40) }.take(8),
            hasAttachment = s("has_attachment") == "true", textCondition = s("text_condition").take(200))
    }

    /** After how many days a reminder in a call is due. */
    fun days(r: JsonObject): Int = ((r["days"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 3).coerceIn(1, 30)

    /** What a rule looks like in the app: the sentence the user would read. */
    fun sentence(r: WatchRule): String = buildList {
        if (r.from.isNotBlank()) add("from ${r.from}"); if (r.domain.isNotBlank()) add("at ${r.domain}")
        if (r.subjectWords.isNotEmpty()) add("about ${r.subjectWords.joinToString(" or ")}")
        if (r.hasAttachment) add("with an attachment"); if (r.textCondition.isNotBlank()) add("and ${r.textCondition}")
    }.joinToString(" ").ifBlank { "any mail" }
}
