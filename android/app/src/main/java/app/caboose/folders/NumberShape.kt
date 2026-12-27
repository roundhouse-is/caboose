package app.caboose.folders

import app.caboose.scan.Amounts

/**
 * Whether a value that a reading calls an order or booking number looks like one. Only its form counts, never a word of some company: a
 * ticket prints ages, cards with their count, days and prices beside the number, and a reading can take one of them for it.
 */
enum class NumberShape {
    YES, /** It may be one. It keeps the word of the mail and waits behind More. */ DOUBT, /** An amount, a day, an age range or a card with its count. */ NO;

    companion object {
        // The dash of a range can be a hyphen or an en dash.
        private const val DASH = "[-\\u2013]"
        private val ages = Regex("(\\d{1,2})\\s*$DASH\\s*(\\d{1,3})(?:\\s+(\\p{L}+\\.?)|(\\p{L}{4,}\\.?))?")
        private val card = Regex("\\d\\s*x?\\s+(\\p{L}{2,})\\.?(\\s?)(\\d{0,3})\\s+\\d")
        private val dated = Regex("(\\d{1,2})([./-])\\s?(\\d{1,2})\\2\\s?(?:19|20)\\d{2}")
        private val iso = Regex("(?:19|20)\\d{2}-(\\d{2})-(\\d{2})(?:T\\d{2}:.*)?")
        private val spelled = Regex("\\d{1,2}\\.?\\s+\\p{L}{3,}\\.?\\s+(19|20)\\d{2}")
        private val part = Regex("\\d{1,2}[./](19|20)\\d{2}|(19|20)\\d{2}|\\d{1,4}[.,]\\d{2}|\\d{1,2}\\.\\s?\\d{1,2}\\.\\s?\\d{2}")
        private val locator = Regex("(?=.*[A-Z])[A-Z0-9]{6}")
        private val glued = Regex("\\p{L}{3,}\\d{1,2}")
        private val space = Regex("\\s+")

        private fun day(v: String): Boolean {
            iso.matchEntire(v)?.let { return it.groupValues[1].toInt() in 1..12 && it.groupValues[2].toInt() in 1..31 }
            if (spelled.matches(v)) return v.any(Char::isLowerCase)
            val g = dated.matchEntire(v)?.groupValues ?: return false
            val a = g[1].toInt(); val b = g[3].toInt()
            return a in 1..31 && b in 1..12 || a in 1..12 && b in 1..31
        }

        /** NO for "27-64 J.", DOUBT for "27-64" and "27-64 J", null for "12-345 AB", which is no range of ages. */
        private fun range(v: String): NumberShape? {
            val g = ages.matchEntire(v)?.groupValues ?: return null
            if (g[2].toInt() > 120 || g[1].toInt() >= g[2].toInt()) return null
            val word = g[3] + g[4]
            return if (word.any(Char::isLowerCase) || word.endsWith('.')) NO else if (word.length < 2) DOUBT else null
        }

        /** NO for "2 BC25 5" and "1 BahnCard 50 2", DOUBT for "2 BC 25 5", which can be a number in groups. */
        private fun cards(v: String): NumberShape? {
            val (word, gap, size) = card.matchEntire(v)?.destructured ?: return null
            return if (word.any(Char::isLowerCase) || gap.isEmpty() && size.length in 1..2) NO else if (size.length < 3) DOUBT else null
        }

        /** What [value] looks like. [booking]: the reading calls it a booking number, and six capitals and digits are the form of an airline's. */
        fun of(value: String, booking: Boolean = true): NumberShape {
            val v = value.trim()
            if (Amounts.money(v) || day(v)) return NO
            if (booking && locator.matches(v)) return YES
            (range(v) ?: cards(v))?.let { return it }
            val digits = v.count { it in '0'..'9' }
            if (digits == 0 || part.matches(v) || glued.matches(v) || dated.matches(v) || spelled.matches(v)) return DOUBT
            val parts = v.split(space); val letters = v.any(Char::isLetter)
            // "BahnCard 25" and "2. Klasse" are words with a small number, "BC25 2" is a card and its count.
            fun word(p: String) = p.count(Char::isLetter) >= 2 && p.none { it in '0'..'9' } && p.any(Char::isLowerCase)
            fun lone(p: String) = p.count { it in '0'..'9' }.let { it in 1..2 && p.none(Char::isLetter) }
            if (digits < 5 && parts.any(::word) || digits < 4 && letters && parts.any(::lone)) return DOUBT
            val all = v.count(Char::isLetterOrDigit)
            // "1st class": less than three digits among small letters.
            if (digits < 3 && v.any(Char::isLowerCase)) return DOUBT
            return if (all >= 5 || all == 4 && digits == 4) YES else DOUBT
        }
    }
}
