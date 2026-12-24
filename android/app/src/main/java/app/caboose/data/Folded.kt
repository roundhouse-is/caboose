package app.caboose.data

import java.text.Normalizer

/** Each letter with its accents as one sign, however a keyboard or a file system wrote it. */
internal fun String.nfc(): String = if (all { it.code < 0x300 }) this else Normalizer.normalize(this, Normalizer.Form.NFC)

/** True when [words] stand here, whatever the case and the accents. */
internal fun String.holds(words: String) = Folded.of(this).find(Folded.of(words)) != null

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
        /** For GLOB: finds the texts that write an accent as a sign of its own, or a syllable of Korean or Japanese in parts. */
        val MARKS = "*[${Char(0x300)}-${Char(0x36F)}${Char(0x1100)}-${Char(0x11FF)}${Char(0x3099)}${Char(0x309A)}]*"

        fun of(s: String): Folded {
            if (s.all { it.code < 128 }) return Folded(s.lowercase(), null, s.length)
            val out = StringBuilder(s.length); val at = ArrayList<Int>(s.length)
            for ((i, c) in s.withIndex()) for (x in fold(c)) { out.append(x); at += i }
            return Folded(out.toString(), at.toIntArray(), s.length)
        }

        private fun fold(c: Char): String = when {
            c.code < 128 -> c.lowercaseChar().toString()
            c.isSurrogate() -> c.toString()
            else -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD).filterNot { it in accents }.lowercase()
        }

        /** The letters that read the same without case and accents, by what they read as. */
        private val alike: Map<String, String> by lazy {
            (Char(1)..Char(0x2FFF)).filter { it.isLetter() }.groupBy(::fold).filter { it.key.length == 1 && it.value.size > 1 }.mapValues { it.value.joinToString("") }
        }

        /** A pattern for GLOB that finds the texts with [words] and perhaps a few more, so [find] has the last word. */
        fun glob(words: String): String = words.nfc().take(PATTERN).map { c ->
            val f = fold(c)
            when {
                // A sign of two halves is one sign for GLOB.
                f.isEmpty() || c.isLowSurrogate() -> ""
                c.isHighSurrogate() -> "?"
                f in alike -> "[${alike[f]}]"
                c in "*?[" -> "[$c]"
                else -> c.toString()
            }
        }.joinToString("", "*", "*")
        private const val PATTERN = 60
    }
}
