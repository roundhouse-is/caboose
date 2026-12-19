package app.caboose.shop

import app.caboose.mail.Mime

/**
 * What stands before the order reader's model question: who the mail is really from, and who the seller can be.
 * The decision whether a mail is an order stays with the model (`OrderRead.ASK`, field `booking`); this holds only
 * the facts that need no model. Shared cases are in `shopping.json`, `orderGate`.
 */
object ShopGate {
    /** The mail as the reader judges it: a forward is read by its original sender, never by the person who forwarded it. */
    data class View(val sender: String, val senderName: String, val subject: String, val forwarded: Boolean, val seller: String)

    private val marker = Regex(
        "(?im)^\\s*(-{2,}\\s*(forwarded message|weitergeleitete nachricht|original message|urspr\\S* nachricht)\\s*-{2,}|begin forwarded message:?|anfang der weitergeleiteten nachricht:?|content-type:\\s*message/rfc822.*)\\s*$",
    )
    private val prefix = Regex("(?i)^\\s*(fwd?|wg|tr)\\s*:")
    private val fromLine = Regex("(?im)^\\s*(from|von|de)\\s*:\\s*(.+)$")
    private val subjectLine = Regex("(?im)^\\s*(subject|betreff)\\s*:\\s*(.+)$")
    private val address = Regex("([^<>\"]*?)\\s*<([^<>\\s]+@[^<>\\s]+)>|([^\\s<>]+@[^\\s<>]+)")

    fun view(subject: String, sender: String, senderName: String, text: String): View {
        val at = marker.find(text)
        val forwarded = at != null || prefix.containsMatchIn(subject)
        if (!forwarded) return View(sender, senderName, subject, false, seller(senderName, sender, text))
        val head = if (at != null) text.substring(at.range.last + 1).lines().take(14).joinToString("\n") else ""
        val from = fromLine.find(head)?.groupValues?.get(2)?.trim().orEmpty()
        val a = address.find(from)
        val origSender = a?.groupValues?.let { it[2].ifEmpty { it[3] } }.orEmpty()
        val origName = a?.groupValues?.get(1)?.trim()?.trim('"').orEmpty()
        val origSubject = subjectLine.find(head)?.groupValues?.get(2)?.trim().orEmpty()
        if (origSender.isEmpty()) return View(sender, senderName, subject, true, "")
        return View(origSender, origName, origSubject.ifEmpty { subject }, true, seller(origName, origSender, text))
    }

    private val salutation = Regex("(?im)^\\s*(dear|hello|hi|hallo|sehr geehrte[r]?|guten tag|liebe[r]?)\\s+(?:(?:mr|mrs|ms|miss|herr|frau)\\.?\\s+)?([^,!:\\n]+)[,!:]?\\s*$")
    private val labelled = Regex("(?im)^\\s*(passenger|traveller|traveler|reisende[r]?|fahrgast|guest|gast|customer|kunde|name)\\s*:\\s*([^\\n,]+)")

    /** A name that the mail itself gives to a person: after a greeting, or as the traveller, guest or customer. */
    fun isPerson(name: String, text: String): Boolean {
        val n = name.lowercase().replace(Regex("[^\\p{L} ]"), " ").trim().replace(Regex("\\s+"), " ")
        if (n.length < 3) return false
        val people = (salutation.findAll(text).map { it.groupValues[2] } + labelled.findAll(text).map { it.groupValues[2] })
            .map { it.lowercase().replace(Regex("[^\\p{L} ]"), " ").trim().replace(Regex("\\s+"), " ") }.filter { it.length >= 3 }
        return people.any { it == n || it.contains(n) || n.contains(it) }
    }

    /** The seller is a shop or company. A person's name, the traveller's or the one in the greeting, is never the seller. */
    fun seller(senderName: String, sender: String, text: String): String {
        val name = senderName.trim().trim('"')
        if (name.isNotEmpty() && !isPerson(name, text)) return name
        return Mime.domain(sender).substringBefore('.').replaceFirstChar { it.uppercase() }
    }
}
