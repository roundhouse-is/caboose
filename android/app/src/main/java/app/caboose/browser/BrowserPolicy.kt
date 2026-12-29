package app.caboose.browser

import app.caboose.net.RhException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What an element does to the world when it is clicked. Anything here asks unless the user trusted the site. */
enum class Act(val tag: String, val verb: String, val consequence: String) {
    Delete("DELETE", "Delete", "This cannot be undone."),
    Buy("BUY", "Buy", "This will place the order or take a payment."),
    Send("SEND", "Send", "This will send a message."),
    Post("POST", "Post", "This will publish what you see on the page."),
    Submit("SUBMIT A FORM", "Submit a form", "This sends the form values to the site."),
    Unsure("UNCLEAR CONTROL", "Press an unclear button", "Caboose cannot tell what this does."),
}

/** One non-hidden input or selection in a form, used only to explain an approval in plain words. */
data class FormField(
    val label: String,
    val value: String,
    val type: String = "",
    val name: String = "",
    val ac: String = "",
    val secret: Boolean = false,
)

/** One element of the page the agent may act on. [secret] marks a password or code field, [kind] says which where that is known. */
data class El(
    val i: Int, val tag: String, val type: String = "", val text: String = "", val name: String = "",
    val href: String = "", val form: Boolean = false, val formText: String = "", val secret: Boolean = false,
    val kind: Secret? = null, val fields: List<FormField> = emptyList(),
)

object BrowserPolicy {
    private val delete = Regex("(?i)\\b(delete|erase|remove|deactivate|close (my )?account|cancel (my )?(subscription|order|account)|unsubscribe)\\b")
    private val buy = Regex("(?i)\\b(buy|purchase|pay|place (your |my |the )?order|order now|checkout|check out|complete (your |my )?order)\\b")
    private val send = Regex("(?i)\\b(send|email|invite|reply|message)\\b")
    private val post = Regex("(?i)\\b(post|publish|tweet|share|comment)\\b")
    private val submit = Regex("(?i)\\b(submit|confirm|save|apply|register|sign ?up|sign ?in|log ?in|continue|next|finish|done|agree|accept)\\b")
    private val search = Regex("(?i)\\b(search|find|go|look ?up|filter)\\b")

    /**
     * The word list: the last fallback of [ControlJudge], when no model answers.
     * Null when a click only reads or navigates. The text a page puts on a control is untrusted, so the
     * rules lean towards asking: a button inside a form always counts as a submit unless it is a search.
     */
    fun classify(e: El): Act? {
        val label = listOf(e.text, e.name).joinToString(" ")
        return when {
            delete.containsMatchIn(label) -> Act.Delete
            buy.containsMatchIn(label) -> Act.Buy
            send.containsMatchIn(label) && e.tag != "a" -> Act.Send
            post.containsMatchIn(label) && e.tag != "a" -> Act.Post
            e.tag == "a" -> null
            e.tag in setOf("input", "textarea", "select") && e.type !in setOf("submit", "button", "image") -> null
            search.containsMatchIn(label) && !submit.containsMatchIn(label) && !e.formText.contains(Regex("(?i)password")) -> null
            e.type == "submit" || submit.containsMatchIn(label) -> Act.Submit
            e.form && e.tag == "button" -> Act.Submit
            else -> null
        }
    }

    /** Passwords, codes and card fields are not typed by the agent. */
    fun mayType(e: El): Boolean = !e.secret && e.tag in setOf("input", "textarea", "select", "div", "span") && e.type !in setOf("password", "submit", "button", "checkbox", "radio", "file", "hidden")

    /** A one-time code from the user's mail may go into a field the page marks as a code field, never into a password field. */
    fun mayTypeCode(e: El): Boolean = e.type != "password" && !Regex("(?i)(password|pwd|card|cvv|cvc)").containsMatchIn(e.name) && e.tag in setOf("input", "textarea") && e.type !in setOf("submit", "button", "checkbox", "radio", "file", "hidden")

    /** Values that change between the approval card and the tap cancel the approval. */
    fun fingerprint(e: El): String = listOf(e.tag, e.type, e.text, e.name, e.href, e.form, e.formText).joinToString("\u0001")
}

/** Sites the agent may drive. An entry covers the host and its subdomains. */
object SiteList {
    fun host(raw: String): String? {
        val t = raw.trim().lowercase()
        if (t.isEmpty()) return null
        val u = (if (t.contains("://")) t else "https://$t").toHttpUrlOrNull() ?: return null
        return u.host.trimEnd('.').takeIf { it.isNotEmpty() && it.contains('.') }
    }

    fun allows(entries: Set<String>, host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return entries.any { e -> h == e || h.endsWith(".$e") }
    }
}

/** Address rules: only http and https pages. Private, LAN and tailnet addresses are allowed; the site list is the gate. */
object BrowserUrl {
    /** Throws [RhException] for anything that is not an http or https address. */
    fun check(raw: String): HttpUrl {
        val url = app.caboose.agent.Ssrf.whole(raw).toHttpUrlOrNull()
        if (url == null || (url.scheme != "http" && url.scheme != "https")) throw RhException("Only http and https web addresses can be opened.")
        return url
    }
}
