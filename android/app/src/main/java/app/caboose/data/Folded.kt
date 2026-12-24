package app.caboose.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.Normalizer

/** Each letter with its accents as one sign, however a keyboard or a file system wrote it. */
internal fun String.nfc(): String = if (all { it.code < 0x300 }) this else Normalizer.normalize(this, Normalizer.Form.NFC)

/** True when [words] stand here, whatever the case and the accents. */
internal fun String.holds(words: String) = Folded.of(this).find(Folded.of(words)) != null

/** Those of [all] that [keep], off the caller's thread. It ends between two of them when the caller does, as when the next letter is typed. */
internal suspend fun <T, R : Any> sift(all: List<T>, keep: suspend (T) -> R?): List<R> = withContext(Dispatchers.Default) { all.mapNotNull { ensureActive(); keep(it) } }

/** A text without case and accents, so that "osterreich" finds "Österreich" and the other way round. */
internal class Folded private constructor(val words: String, private val at: IntArray?, private val length: Int) {
    /** Where [q] stands in the text as it was, from the place [from] on. An accent belongs to the letter before it. */
    fun find(q: Folded, from: Int = 0): IntRange? {
        if (q.words.isEmpty()) return IntRange.EMPTY
        if (at == null) return words.indexOf(q.words, from).takeIf { it >= 0 }?.let { it until it + q.words.length }
        val start = at.indexOfFirst { it >= from }.takeIf { it >= 0 } ?: return null
        val i = words.indexOf(q.words, start).takeIf { it >= 0 } ?: return null
        val end = i + q.words.length
        return at[i]..maxOf(at[end - 1], (if (end < at.size) at[end] else length) - 1)
    }

    companion object {
        /** The accents that are signs of their own. */
        private val accents = Char(0x300)..Char(0x36F)
        /** The words alone, for the many long texts of a search. */
        fun words(s: String): String {
            val from = s.toCharArray(); var to = CharArray(from.size + 16); var n = 0
            for (c in from) {
                val code = c.code
                if (code < 128) { if (n == to.size) to = to.copyOf(n * 2); to[n++] = if (code in 65..90) (code + 32).toChar() else c }
                else { val f = fold(c); if (n + f.length > to.size) to = to.copyOf(n * 2 + f.length); for (x in f) to[n++] = x }
            }
            return String(to, 0, n)
        }

        fun of(s: String): Folded {
            if (s.all { it.code < 128 }) return Folded(s.lowercase(), null, s.length)
            val out = StringBuilder(s.length); var at = IntArray(s.length + 16)
            fun add(x: Char, i: Int) { if (out.length == at.size) at = at.copyOf(at.size * 2); at[out.length] = i; out.append(x) }
            for (i in s.indices) { val c = s[i]; if (c.code < 128) add(c.lowercaseChar(), i) else for (x in fold(c)) add(x, i) }
            return Folded(out.toString(), at.copyOf(out.length), s.length)
        }

        /** The folded letters so far, since a text has the same few again and again. */
        private val known = java.util.concurrent.atomic.AtomicReferenceArray<String>(0x3000)
        private fun fold(c: Char): String = if (c.code >= known.length()) folded(c) else known[c.code] ?: folded(c).also { known[c.code] = it }
        private fun folded(c: Char): String = when {
            c.isSurrogate() -> c.toString()
            // Written "ss" where a keyboard or a country has no such letter.
            c == 'ß' || c == 'ẞ' -> "ss"
            else -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD).filterNot { it in accents }.lowercase()
        }
    }
}
