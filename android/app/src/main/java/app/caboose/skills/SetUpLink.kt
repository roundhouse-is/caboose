package app.caboose.skills

import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A file a skill page links in its own folder, by its path inside the skill. */
data class LinkedFile(val path: String, val url: String)

@Serializable
data class SetupFile(val path: String, val text: String)

/** The skill a page is, as read: enough to save it on a tap without reading the page again. */
@Serializable
data class SetupSkill(val name: String, val description: String, val md: String = "", val files: List<SetupFile> = emptyList())

/** A service the probe found usable. [tools] is 0 when it needs a sign-in first. */
@Serializable
data class SetupService(val name: String, val url: String, val about: String = "", val tools: Int = 0, val signIn: Boolean = false)

/**
 * What one call of `set_up_from_link` offers, kept on its step for the card. [name] is the card's name: the service's, else the skill's.
 * [newer] says the page names a service that needs a newer version of Caboose. [auto] says the tool set it up itself, in auto mode.
 */
@Serializable
data class SetupOffer(val page: String, val name: String, val skill: SetupSkill? = null, val service: SetupService? = null, val newer: Boolean = false, val auto: Boolean = false,
    val made: SetupMade? = null)

/** What the card itself stored, by its ids. A part that was there already is null. */
@Serializable
data class SetupMade(val service: Long? = null, val skill: String? = null)

/** The rules of set up from a link that need no phone: see docs/design/set-up-from-link.md and the shared vectors. */
object SetUpLink {
    const val NAME = "set_up_from_link"
    const val LABEL = "set_up_from_link"
    const val DESCRIPTION = "Offers to set up what a page provides: a skill, a service, or both. Use when the person asks to be set up from a link. The person decides on a card."
    const val URL = "The address of the page the person gave"
    const val SERVICES = "Service addresses you read on the page, separated by spaces. Leave out when there are none"
    const val PAGE_LINE = "This page is an Agent Skill. set_up_from_link can offer it."
    const val MAX_FILES = 20
    const val MAX_LINKS = 8
    const val MAX_PROBES = 3
    const val ABOUT = 120

    /** The skill's name when [text] passes the import validation, else null. Structure only, never words. */
    fun skillName(text: String): String? =
        SkillPack.fromSkillMd(text.toByteArray()).skills.firstOrNull()?.content?.name

    private val fence = Regex("(?ms)^\\s*```.*?^\\s*```[^\\n]*$")
    private val link = Regex("(?<!!)\\[[^\\]\\n]*\\]\\(\\s*<?([^)\\s>]+)>?(?:\\s+\"[^\"]*\")?\\s*\\)|<(https?://[^>\\s]+)>")

    /** Link targets of the markdown in page order, resolved against [page], without fragments, once each. Code blocks hold no links. */
    private fun targets(page: HttpUrl, text: String): List<HttpUrl> =
        link.findAll(text.replace(fence, "")).mapNotNull { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).let { page.resolve(it) } }
            .map { it.newBuilder().fragment(null).build() }.distinct().toList()

    private fun folder(page: HttpUrl) = page.toString().substringBefore('?').substringBeforeLast('/') + "/"

    /** Files the skill page at [pageUrl] links in its own folder, which an import takes with it. */
    fun files(pageUrl: String, text: String): List<LinkedFile> {
        val page = pageUrl.toHttpUrlOrNull() ?: return emptyList()
        val base = folder(page); val self = page.newBuilder().fragment(null).build()
        return targets(page, text).filter { it != self && it.query == null }.mapNotNull { u ->
            val s = u.toString()
            if (!s.startsWith(base)) return@mapNotNull null
            val path = s.removePrefix(base)
            val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
            if (path.isEmpty() || ext !in SkillLimits.FILE_EXT || path.count { it == '/' } > SkillLimits.DEPTH) null else LinkedFile(path, s)
        }.take(MAX_FILES)
    }

    /** Absolute web links of the page that are not its files: the decision model is asked which of them is a service. */
    fun links(pageUrl: String, text: String): List<String> {
        val page = pageUrl.toHttpUrlOrNull() ?: return emptyList()
        val self = page.newBuilder().fragment(null).build()
        val own = files(pageUrl, text).map { it.url }.toSet()
        return targets(page, text).filter { it != self && it.scheme in setOf("http", "https") }.map { it.toString() }.filter { it !in own }.take(MAX_LINKS)
    }

    /** The name of a service: its title, else the last part of its name, else the main part of its host. */
    fun nameOf(title: String, name: String, url: String): String {
        title.trim().takeIf { it.isNotEmpty() }?.let { return it }
        name.trim().substringAfterLast('/').takeIf { it.isNotEmpty() }?.let { return it.replaceFirstChar(Char::uppercaseChar) }
        val host = url.toHttpUrlOrNull()?.host ?: return url
        if (host.all { it.isDigit() || it == '.' } || ':' in host) return host
        val parts = host.split('.')
        return (if (parts.size == 1) parts[0] else parts[parts.size - 2]).replaceFirstChar(Char::uppercaseChar)
    }

    /** One line about a service, from its own description or the first sentence of its instructions. */
    fun about(description: String, instructions: String): String {
        val line = description.trim().lineSequence().firstOrNull()?.trim().orEmpty().ifEmpty { firstSentence(instructions.trim().lineSequence().firstOrNull()?.trim().orEmpty(), dot = false) }
        if (line.length <= ABOUT) return line
        val cut = line.take(ABOUT - 1)
        return cut.substring(0, cut.lastIndexOf(' ').takeIf { it > 0 } ?: cut.length).trimEnd(',', ';', ':') + "…"
    }

    /** Up to the first end of a sentence; with [dot], a text without one gets a full stop. */
    fun firstSentence(text: String, dot: Boolean = true): String {
        val t = text.trim()
        if (t.isEmpty()) return t
        val end = Regex("[.!?](?=\\s|$)").find(t)?.range?.last
        return if (end != null) t.substring(0, end + 1) else if (dot) "$t." else t
    }

    // ---- the card ----

    const val NOTE = "From the page you sent. Nothing is added before you say so."
    const val NOT_NOW = "Not now"
    const val NOT_SET_UP = "Not set up."
    const val UNDO = "Undo"
    const val READ_IT = "Read it"
    const val SKILL_OFF_LARGE = "Off until you read it."
    private const val WAIT = "Wait for the person: they decide on the card, so do not list what it says."
    private const val GO_ON = "Go on with what the person asked."

    fun title(o: SetupOffer) = if (o.service != null) "Set up ${o.name}?" else "Add the ${o.name} skill?"
    fun button(o: SetupOffer) = if (o.service != null) "Set up" else "Add skill"
    fun note(o: SetupOffer) = if (o.service == null && o.newer) "The page also names a ${o.name} service. This version of Caboose cannot use it yet." else NOTE
    fun serviceLine(s: SetupService) = listOf(s.about, if (s.signIn) "Needs you to sign in." else "Works without an account.").filter { it.isNotBlank() }.joinToString(" ")
    fun skillLine(s: SetupSkill, large: Boolean = false) = if (large) SKILL_OFF_LARGE else firstSentence(s.description) + " Stays off until you read it."

    private fun tools(n: Int) = if (n == 1) "1 tool" else "$n tools"
    fun serviceDone(s: SetupService) = "${s.name} added"
    fun serviceDoneLine(s: SetupService, auto: Boolean) = if (s.signIn) "Sign in to it under Tools, Services." else tools(s.tools) + if (auto) "." else ". Changes ask first."
    fun skillDone(s: SetupSkill, on: Boolean = false) = "${s.name} is ${if (on) "on" else "off"}"
    const val SKILL_DONE_LINE = "Read it to turn it on."

    private fun parts(o: SetupOffer, added: Boolean): String = listOfNotNull(
        o.service?.let { s -> "service ${s.name}" + (if (added) " added" else "") + " (" + (if (s.signIn) "needs sign-in" else tools(s.tools) + if (added) "" else ", no account needed") + ")" },
        o.skill?.let { k -> "skill ${k.name}" + if (added) " saved and off until the person reads it" else "" },
    ).joinToString(", ")

    /** What the model reads when the card is shown. */
    fun result(o: SetupOffer): String = "Card shown: ${parts(o, false)}." + (if (o.service == null && o.newer) " The service on the page needs a newer version of Caboose, so it is not offered." else "") + " $WAIT"
    /** What the model reads when auto mode set it up at once. */
    fun resultAuto(o: SetupOffer): String = "Set up: ${parts(o, true)}. $GO_ON"
    /** What the model reads when there is no card. [already] names what is set up already. */
    fun nothing(newer: Boolean, already: List<String>): String = when {
        already.isNotEmpty() -> "Already set up: ${already.joinToString(" and ")}. $GO_ON"
        newer -> "Nothing to set up on this page. Its service needs a newer version of Caboose. Say so in words."
        else -> "Nothing to set up on this page: no skill and no service Caboose can use. Caboose cannot run install commands from a page. Answer in words."
    }

    /** What Undo takes out: only what the card added and the person left as it was. [stays] names the rest that is there, "" when nothing is. */
    data class TakeOut(val service: Boolean, val skill: Boolean, val stays: String)

    /** The stored service of the card: the one it added, else another one with the same address. */
    fun server(all: List<app.caboose.data.McpServer>, s: SetupService, made: SetupMade?) = all.filter { it.url == s.url }.let { l -> l.firstOrNull { it.id == made?.service } ?: l.firstOrNull() }

    /** [service] and [skill] are the ids of what is stored now, null when it is not there. A skill at version 1 was never edited. */
    fun takeOut(o: SetupOffer, service: Long?, skill: String?, head: Int): TakeOut {
        val s = service != null && service == o.made?.service
        val k = skill != null && skill == o.made?.skill && head == 1
        val rest = listOfNotNull(o.service?.name?.takeIf { service != null && !s }, o.skill?.name?.takeIf { skill != null && !k })
        val said = when {
            rest.isEmpty() -> ""
            rest.size == 2 -> "${rest[0]} and ${rest[1]} stay as they are. You can remove them under Tools and Skills."
            else -> "${rest[0]} stays as it is. You can remove it under ${if (service != null && !s) "Tools" else "Skills"}."
        }
        return TakeOut(s, k, said)
    }

    enum class State { Offer, Receipt, Dismissed }

    /** What the card shows, from what is stored now: a receipt once every part it offered is there. */
    fun state(service: Boolean, skill: Boolean, serviceAdded: Boolean, skillSaved: Boolean, dismissed: Boolean): State = when {
        (!service || serviceAdded) && (!skill || skillSaved) -> State.Receipt
        dismissed -> State.Dismissed
        else -> State.Offer
    }
}
