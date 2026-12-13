package app.caboose.net

/**
 * Some servers leave a model's thinking in the text of the answer and only mark it with tags. This reads the text of one answer
 * as it comes in and passes the thinking on as [ChatEvent.Reasoning].
 *
 * Thinking that begins with a tag is known from its first characters. Often only the closing tag comes, because the opening one
 * was a part of the prompt. Until then such thinking looks like any answer, so it is passed on as one, and [ChatEvent.Unsaid]
 * takes it back when the tag comes. Waiting instead would hold up every answer of every model.
 *
 * Only the first tag counts, and only where a model puts it. An answer that writes about the tags keeps its words.
 */
class Thinking {
    private enum class At { Start, Inside, Answer, Settled }
    private var at = At.Start
    /** The text so far, until it is settled, and how much of it was passed on. */
    private val all = StringBuilder()
    private var sent = 0
    /** The blank lines between the thinking and the answer belong to neither. */
    private var trim = false

    fun take(piece: String): List<ChatEvent> {
        if (at == At.Settled) return say(piece)
        all.append(piece)
        if (at == At.Start) {
            val lead = all.trimStart()
            at = when {
                lead.startsWith(OPEN) -> { sent = all.indexOf(OPEN) + OPEN.length; At.Inside }
                OPEN.startsWith(lead) -> return emptyList()
                else -> At.Answer
            }
        }
        return if (at == At.Inside) inside() else answer()
    }

    /** No more text will come. [whole] is false when something else follows, such as a tool call, or when the answer was cut. */
    fun end(whole: Boolean): List<ChatEvent> {
        val was = at; at = At.Settled
        return when (was) {
            At.Start -> say(all.substring(sent))
            // Thinking starts on a new line. Anything else that never ends is an answer about the tag.
            At.Inside -> all.substring(all.indexOf(OPEN) + OPEN.length).let { if (whole && it.isNotBlank() && !it.startsWith("\n")) say(all.toString()) else thought(all.substring(sent)) }
            At.Answer -> {
                val tag = all.indexOf(CLOSE, sent)
                if (tag >= 0 && (!whole || all.substring(0, tag).isBlank())) takeBack(tag, "") else say(all.substring(sent))
            }
            At.Settled -> emptyList()
        }
    }

    private fun inside(): List<ChatEvent> {
        var tag = all.indexOf(CLOSE, sent)
        while (tag > 0 && all[tag - 1] in QUOTES) tag = all.indexOf(CLOSE, tag + 1)
        val to = if (tag >= 0) tag else all.length - held()
        val thought = thought(all.substring(sent, maxOf(sent, to))); sent = maxOf(sent, to)
        if (tag < 0) return thought
        at = At.Settled; trim = true
        return thought + say(all.substring(tag + CLOSE.length))
    }

    private fun answer(): List<ChatEvent> {
        val tag = all.indexOf(CLOSE, sent); val open = all.indexOf(OPEN, sent)
        if (tag < 0 && open < 0) return pass(all.length - held())
        if (tag < 0 || open in 0 until tag) return settle()
        val before = all.substring(0, tag)
        val alone = before.substringAfterLast('\n').isBlank()
        if (!alone && before.last() !in STOPS || inCode(before)) return settle()
        val after = all.substring(tag + CLOSE.length); val next = after.indexOfFirst { !it.isWhitespace() }
        // What follows the tag tells whether it ends the thinking.
        if (next < 0) return pass(tag)
        if (alone && '\n' !in after.take(next)) return settle()
        return takeBack(tag, after)
    }

    private fun takeBack(tag: Int, after: String): List<ChatEvent> {
        val shown = sent > 0
        at = At.Settled; trim = true
        return (if (shown) listOf(ChatEvent.Unsaid) else emptyList()) + thought(all.substring(0, tag)) + say(after)
    }

    private fun settle(): List<ChatEvent> { at = At.Settled; return say(all.substring(sent)) }
    private fun pass(to: Int): List<ChatEvent> { val s = all.substring(sent, maxOf(sent, to)); sent = maxOf(sent, to); return say(s) }
    private fun thought(s: String) = if (s.isEmpty()) emptyList() else listOf(ChatEvent.Reasoning(s))
    private fun say(s: String): List<ChatEvent> {
        val text = if (trim) s.trimStart() else s
        if (text.isEmpty()) return emptyList()
        trim = false
        return listOf(ChatEvent.Delta(text))
    }

    /** How many characters at the end may be the first part of a tag. */
    private fun held() = (minOf(CLOSE.length - 1, all.length - sent) downTo 1).firstOrNull { n -> all.endsWith(CLOSE.take(n)) || all.endsWith(OPEN.take(n)) } ?: 0

    private fun inCode(text: String) = text.lineSequence().count { l -> l.trimStart().let { it.startsWith("```") || it.startsWith("~~~") } } % 2 == 1

    companion object {
        private const val OPEN = "<think>"
        private const val CLOSE = "</think>"
        private const val QUOTES = "`\"'"
        private const val STOPS = ".!?…。！？"
    }
}

/** Collects the words of an answer from its events. */
fun StringBuilder.collect(ev: ChatEvent) { if (ev is ChatEvent.Delta) append(ev.text) else if (ev is ChatEvent.Unsaid) setLength(0) }
