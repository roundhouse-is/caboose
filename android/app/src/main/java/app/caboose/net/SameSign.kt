package app.caboose.net

import java.text.BreakIterator

/** How many times one sign from the first character, white space ignored, makes the reply not an answer. */
const val SAME_SIGN_LIMIT = 200

/** What a person reads when the reply was only one sign repeated. */
const val SAME_SIGN_WORDS = "The model on the server sent only the same sign, again and again. Try again, or pick another model."

/** The stream sent one sign again and again instead of an answer. It is a fault, never saved text. */
class SameSign : RhException(SAME_SIGN_WORDS)

/** Counts only: the first sign (one user-perceived character) of the reply and how often it came, ignoring white space. */
class SameSignGuard {
    private var sign: String? = null
    private var count = 0
    private var broken = false
    /** The last cluster of the previous piece, held so that a mark in the next piece can join it. */
    private val pending = StringBuilder()

    /** Adds [delta]; true once the reply is one sign repeated up to [SAME_SIGN_LIMIT]. */
    fun add(delta: String): Boolean {
        if (broken) return false
        pending.append(delta)
        return take(last = false)
    }

    /** No more text will come: counts the sign that was held in case a mark followed it. */
    fun end(): Boolean {
        if (broken) return false
        return take(last = true)
    }

    private fun take(last: Boolean): Boolean {
        val text = pending.toString()
        val into = BreakIterator.getCharacterInstance()
        into.setText(text)
        var start = into.first()
        while (start != BreakIterator.DONE) {
            val end = into.next()
            if (end == BreakIterator.DONE) break
            if (!last && end == text.length) break
            val cluster = text.substring(start, end)
            start = end
            if (white(cluster)) continue
            val had = sign
            if (had == null) sign = cluster else if (had != cluster) { broken = true; pending.setLength(0); return false }
            if (++count >= SAME_SIGN_LIMIT) { pending.setLength(0); return true }
        }
        pending.setLength(0)
        if (!last && start < text.length) pending.append(text, start, text.length)
        return false
    }

    /** Unicode white space: space and separator characters, and also the control characters U+001C to U+001F, which the iPhone leaves as signs. */
    private fun white(cluster: String): Boolean {
        var i = 0
        while (i < cluster.length) {
            val c = cluster.codePointAt(i)
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) return false
            i += Character.charCount(c)
        }
        return true
    }
}
