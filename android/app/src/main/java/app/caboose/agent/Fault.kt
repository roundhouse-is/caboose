package app.caboose.agent

import app.caboose.documents.DocCard
import app.caboose.net.told
import app.caboose.data.Message
import app.caboose.net.Json
import app.caboose.net.NoSeveral
import app.caboose.net.PhotoRefused
import app.caboose.net.SameSign
import app.caboose.net.ServiceFault
import kotlinx.serialization.decodeFromString

/** The row that says why a turn has no answer, or only part of one. It comes after what was kept, so Try again is at the end. */
object Fault {
    /** Kept in the otherwise unused `mediaPath` of an error row: part of an answer stands above it. */
    const val CUT = "cut"
    private const val PHOTO = "photo:"
    private const val SERVICE = "service:"
    private const val PICTURES = "pictures:"
    private const val CUT_OF = "$CUT:"
    private const val NONE_OF = "none:"
    private const val PART_OF = "part:"

    private fun code(e: ServiceFault) = "$SERVICE${e.why.name}:${e.server}"
    /**
     * The mark of a row about an answer that was asked for after a first one: how far it came, why its service said no when [e] tells, and
     * [tag], the [AnswerTag] of that answer, so it can be asked for again. [cut] is false for a part that is a same-sign fault, which Try
     * again still takes away but whose title is Did not run.
     */
    fun mark(tag: String, partial: Boolean, e: ServiceFault? = null, cut: Boolean = partial) =
        (if (!partial) NONE_OF else if (cut) CUT_OF else PART_OF) + (e?.let { code(it) + "\n" } ?: "") + tag
    private fun second(m: Message): String? = m.mediaPath?.takeIf { m.kind == "error" }?.let { r -> listOf(CUT_OF, NONE_OF, PART_OF).firstOrNull(r::startsWith)?.let(r::removePrefix) }
    /** The tag of the added answer that the row [m] is about, null for a row about an ordinary one. */
    fun asked(m: Message): String? = second(m)?.substringAfter('\n')
    fun isCut(m: Message) = m.kind == "error" && (m.mediaPath == CUT || m.mediaPath?.startsWith(CUT_OF) == true)
    /** The row [m] has a part of an added answer above it that Try again takes away, whether or not it is titled Cut off. */
    fun isPartial(m: Message) = m.kind == "error" && (m.mediaPath == CUT || m.mediaPath?.let { it.startsWith(CUT_OF) || it.startsWith(PART_OF) } == true)

    fun row(chat: String, e: Throwable, partial: Boolean) = row(chat, e.told(if (e is java.io.IOException) "The connection was lost. Try again." else "Something went wrong. Try again."), partial && e !is SameSign).let {
        when (e) { is PhotoRefused -> it.copy(mediaPath = PHOTO + e.model); is ServiceFault -> it.copy(mediaPath = code(e)); is NoSeveral -> it.copy(mediaPath = PICTURES + e.without); else -> it }
    }
    /** The model that took no photo, when that is what the row [m] says. */
    fun blind(m: Message): String? = m.mediaPath?.takeIf { m.kind == "error" && it.startsWith(PHOTO) }?.removePrefix(PHOTO)
    /** What a second try can leave out, when the row [m] says that the server did not take several pictures. */
    fun several(m: Message): String? = m.mediaPath?.takeIf { m.kind == "error" && it.startsWith(PICTURES) }?.removePrefix(PICTURES)
    /** Why a known service said no, with the id of its server, when that is what the row [m] says. */
    fun service(m: Message): Pair<ServiceFault.Why, String>? = (second(m)?.substringBefore('\n') ?: m.mediaPath)?.takeIf { m.kind == "error" && it.startsWith(SERVICE) }?.removePrefix(SERVICE)?.split(':', limit = 2)
        ?.let { (why, server) -> ServiceFault.Why.entries.firstOrNull { it.name == why }?.to(server) }
    fun row(chat: String, why: String, partial: Boolean) =
        Message(conversationId = chat, role = "assistant", content = why, createdAt = System.currentTimeMillis(), kind = "error", mediaPath = if (partial) CUT else null)

    fun title(m: Message) = service(m)?.first?.title ?: if (several(m) != null) "The picture was not changed" else if (isCut(m)) "Cut off" else "Did not run"

    /** Why an answer that has words is not whole, from the gateway's finish reason, or null when it is. */
    fun cut(finish: String?): String? = when (finish) {
        "length" -> "The answer reached the length limit of this model."
        "content_filter" -> "A filter on the server stopped the answer."
        else -> null
    }

    /** What the app sends for "Go on". The part that came is in the chat, so the model sees where it stopped. */
    const val GO_ON = "Go on from where you stopped."

    /**
     * Whether going on from [m] makes sense: it cut off an answer that has words, a document or a step of which nobody knows, and not because the server would not let it through.
     * Never for an added answer: the next message goes to the usual model, which did not write it.
     */
    fun canGoOn(all: List<Message>, m: Message): Boolean {
        if (m.kind != "error" || m.mediaPath != CUT || m.content == cut("content_filter")) return false
        val before = all.subList(0, all.indexOfFirst { it.id == m.id }.coerceAtLeast(0))
        if (before.takeLastWhile { it.role != "user" }.any { DocCard.of(it)?.whole == false }) return true
        if (unsure(before)) return true
        return before.lastOrNull { it.role != "system" }?.let { it.role == "assistant" && it.kind == "text" && it.content.isNotBlank() } == true
    }

    private fun unsure(before: List<Message>) = before.lastOrNull { it.role != "system" }?.takeIf { it.role == "assistant" }?.toolJson?.let { j -> runCatching { Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }.orEmpty().any { it.status == CutStep.UNSURE }
    /** Going on is all that [m] offers: asked anew, a step above it that may have been done would be done again. */
    fun onlyGoOn(all: List<Message>, m: Message): Boolean = canGoOn(all, m) && unsure(all.subList(0, all.indexOfFirst { it.id == m.id }.coerceAtLeast(0)))

    fun empty(finish: String?): String =
        if (finish == "length") "The model reached its length limit before it wrote an answer." else cut(finish) ?: "The model sent an empty answer."
}
