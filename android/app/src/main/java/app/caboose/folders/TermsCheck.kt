package app.caboose.folders

import app.caboose.agent.PageReading
import app.caboose.mail.MailText
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

/** Holds every term field a model answered against the paper's own words and checked dates, amounts and links. No model is asked here. */
object TermsCheck {
    private val run = Regex("\\d+")
    private fun runs(s: String) = run.findAll(s).map { it.value.trimStart('0') }.toSet()
    private val dateKeys = setOf("start", "end", "until", "window", "departs")
    private val amountKeys = setOf("price", "amount", "excess")

    /** A link is kept only when it stands in the paper, is a public address, has no long token and carries no agreement number. */
    fun link(value: String, text: String, agreementId: String): String {
        val raw = value.trim()
        if (raw.isEmpty() || FolderCheck.find(text, raw) == null) return ""
        if (!PageReading.isPublic(raw) || PageReading.hasLongToken(raw)) return ""
        if (agreementId.isNotBlank() && raw.contains(agreementId, ignoreCase = true)) return ""
        return raw
    }

    /** [f] as it may be kept, or null when its quote is missing, not in [text], or on a line that talks to an assistant. */
    fun of(f: TermFact, text: String, folderId: Long, sourceId: Long, at: Long, zone: ZoneId = ZoneId.systemDefault(), source: String = FolderEntry.MAIL): FolderEntry? {
        val topic = f.topic.trim()
        val quote = f.quote.trim()
        val summary = f.summary.trim()
        if (topic.isEmpty() || quote.isEmpty() || summary.isEmpty()) return null
        val range = FolderCheck.find(text, quote) ?: return null
        val line = text.substring(text.lastIndexOf('\n', range.first) + 1, text.indexOf('\n', range.last).let { if (it < 0) text.length else it })
        if (MailText.suspicious(line)) return null
        val detail = f.detail.toMutableMap()
        detail["cancel_link"]?.let { detail["cancel_link"] = link(it, text, f.agreement_id) }
        val checked = f.copy(
            agreement_kind = f.agreement_kind.trim().ifEmpty { "other" }.lowercase(),
            agreement_id = f.agreement_id.trim(),
            topic = topic,
            effect = f.effect.trim().lowercase().let { if (it in TermFact.effects) it else TermFact.BASE },
            scope = f.scope.trim().lowercase().let { if (it in TermFact.scopes) it else TermFact.AGREEMENT },
            label = f.label.trim().ifEmpty { TermFact.labelFor(topic) },
            summary = summary,
            detail = detail.filterValues { it.isNotBlank() },
            quote = quote,
            terms_link = link(f.terms_link, text, f.agreement_id),
        )
        val sent = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        var right = runs(summary).all { it in runs(quote) }
        for ((k, v) in checked.detail) {
            if (k in dateKeys && FolderCheck.date(v) != null && !FolderCheck.day(v, quote, sent, paper = text)) right = false
            if (k in amountKeys) {
                val want = FolderCheck.amount(v) ?: continue
                if (FolderCheck.amounts(quote).none { it.compareTo(want) == 0 }) right = false
            }
        }
        return FolderEntry(
            folderId = folderId, kind = TermFact.KIND, label = checked.label, words = checked.label, value = checked.summary,
            quote = quote, source = source, sourceId = sourceId, at = at, plan = checked.text(),
            doubt = if (right) "" else FolderEntry.COMPARE,
        )
    }

    fun amount(value: String): BigDecimal? = FolderCheck.amount(value)
}
