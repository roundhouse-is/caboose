package app.caboose.shop

import app.caboose.mail.Mime

/**
 * What stands before the order reader's model question: who the mail is really from, and who the seller can be.
 * The decision whether a mail is an order stays with the model (`OrderRead.ASK`, field `booking`); this holds only
 * the facts that need no model. Shared cases are in `shopping.json`, `orderGate`.
 */
object ShopGate {
    /** The mail as the reader judges it: a forward or a relayed mail is read by its original sender, never by who passed it on. */
    data class View(val sender: String, val senderName: String, val subject: String, val forwarded: Boolean, val seller: String)

    fun view(subject: String, sender: String, senderName: String, text: String): View {
        // The original sender is the one Forwarded judges, so a mail it unwraps, a relayed one as well, is read the same way here.
        val j = app.caboose.mail.Forwarded.judge(sender, senderName, subject, 0, text)
        val f = app.caboose.mail.Forwarded.read(subject, text)
        if (!f.forwarded) return View(j.sender, j.name, subject, false, seller(j.name, j.sender, text))
        if (f.sender.isEmpty()) return View(sender, senderName, subject, true, "")
        return View(f.sender, f.name, f.subject, true, seller(f.name, f.sender, text))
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
