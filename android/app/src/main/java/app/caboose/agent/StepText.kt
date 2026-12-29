package app.caboose.agent

import app.caboose.browser.PageText
import app.caboose.calendar.CalendarText
import app.caboose.docs.DocMessage
import app.caboose.mail.MailText

/**
 * What a step under an answer shows of a result. The model reads the result whole, between the marks that tell it the text is data and
 * with their notices. A person sees neither: a mail is who sent it and its subject, and other text is shown without its marks.
 */
object StepText {
    /** Messages a search lists: with its first line, as many lines as a folded step shows. */
    const val MESSAGES = 2
    private const val NAME = 40
    private const val SUBJECT = 60
    /** The tools whose fences hold messages. In the others, such as a folder, a fence holds what the app made from mail. */
    private val messages = setOf("email_search", "email_read", "email_watch")

    /** [result] of the step [label], as the screen shows it. Doing it twice gives the same. A step at a computer says by its lamp that it failed, as on the iPhone. */
    fun shown(label: String, result: String, corrected: String = ""): String =
        // The result of a step that went back is the model's own words: a person reads the reason it carries, as on the iPhone.
        if (label == MoreTools.LABEL || corrected.isNotEmpty()) "" else older(label, app.caboose.contacts.ContactsText.shown(CalendarText.shown(DocMessage.unfenced(PastChats.unfenced(PageText.unfenced(WebText.unfenced(mail(label, if (label.startsWith("computer.")) result.removePrefix("Error: ") else result))))))))

    /** Lines of the calendar that were for the model alone before they carried the mark. A step saved then shows none of them either. */
    private val BEFORE_MARK = listOf("Without a place: ", "The user sees the event on a card")
    private fun older(label: String, s: String) =
        if (!label.startsWith("calendar.") || BEFORE_MARK.none { it in s }) s else s.lines().filterNot { l -> BEFORE_MARK.any(l::startsWith) }.joinToString("\n").trim()

    /** Only the mail. It is done when the step is made, because a step keeps only the start of a result and the senders come later. */
    fun mail(label: String, result: String): String {
        val parts = MailText.fences(result)
        val lines = KeepRules.tool(label) in messages
        if (parts.size == 1 && !lines) return personal(result)
        var n = 0
        return buildString {
            for ((before, f) in parts) when {
                f == null -> append(unnoted(before))
                !lines -> append(unnoted(before)).append(f.body.trim())
                // Cut off before its headers: a step saved before this way kept only the start of a result.
                f.from.isBlank() && f.subject.isBlank() -> {}
                n++ < MESSAGES -> append(unnoted(before)).append(line(f))
            }
        }.trim()
    }

    /** What a step says, in place of the notice for the model, when a mail in it asks the assistant to act. */
    const val WARNS = "A mail here tells the assistant what to do. Caboose treated it as text only."

    private fun unnoted(s: String) = s.replace(MailText.ACTS_SOME + "\n", WARNS + "\n").replace(MailText.ACTS_ONE + "\n", WARNS + "\n").let(::personal)

    /**
     * A line of a result that starts with this tells the model what to do next, such as asking the user which folder is meant. A step on the
     * screen leaves the line out, so a person reads what happened and never an instruction to the model. Mail text inside a fence keeps its lines.
     */
    const val FOR_MODEL = "For the assistant: "

    /** [s] as a line of a result for the model only. */
    fun forModel(s: String) = "\n$FOR_MODEL$s"

    /** All of [text], when every line of it is for the model only, as the answer of the tool kit is. A line that has the mark stays as it is. */
    fun forModelAll(text: String) = text.lines().joinToString("\n") { if (it.isBlank() || it.startsWith(FOR_MODEL)) it else FOR_MODEL + it }

    private fun personal(s: String) = if (FOR_MODEL !in s) s else s.split('\n').filterNot { it.startsWith(FOR_MODEL) }.joinToString("\n")

    /** [shown] split into whether it starts with [WARNS], and the rest. */
    fun warned(shown: String): Pair<Boolean, String> = if (shown.startsWith(WARNS)) true to shown.removePrefix(WARNS).trimStart() else false to shown

    /** "Ann Lee: Lunch on Friday". The name of the sender, or the address when there is none. */
    fun line(f: MailText.Fenced): String {
        val name = f.from.substringBefore('<').trim().trim('"').trim().ifEmpty { f.from.substringAfter('<').substringBefore('>').trim() }
        return short(name.ifEmpty { "Unknown sender" }, NAME) + ": " + short(f.subject.ifBlank { "No subject" }, SUBJECT)
    }

    private fun short(s: String, most: Int) = if (s.length <= most) s else s.take(most - 1).trimEnd() + "…"
}
