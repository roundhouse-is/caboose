package app.caboose.audio

import app.caboose.ui.Block
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline
import app.caboose.ui.shownUrl

/**
 * An answer as a voice says it. Every heading, list item, table row and line ends like a sentence, because a speech model
 * does not see a line break. Marks for the eye and the numbers that point to sources are left out; the words stay as they are.
 * Code is named once instead of being read symbol by symbol.
 */
object Speakable {
    const val CODE = "A code example is shown on the page."
    private const val CLOSING = "\"')]}\u201D\u2019\u00BB"
    private const val ENDS = ".!?:;,\u2026\u3002\uFF01\uFF1F\uFF1A\uFF1B\uFF0C\u3001\u061F\u061B\u060C\u0964"
    private val cite = Regex("\\s+\\[\\d{1,3}](?=[\\s.,;:!?)\\[]|$)|(?<=[.,;:!?)\\]])\\[\\d{1,3}]")
    private val underscore = Regex("(?<![\\p{L}\\p{N}_])_{1,2}(?=[^\\s_])|(?<=[^\\s_])_{1,2}(?![\\p{L}\\p{N}_])")

    /** [numbers] writes them as words. Null when the language is not known. */
    fun of(markdown: String, numbers: NumberWords? = null): String {
        val out = mutableListOf<String>()
        var code = false
        fun addCode() { if (!code) { code = true; out += CODE } }
        fun add(p: Pair<String?, Boolean>?) {
            if (p?.first != null) out += p.first!!
            if (p?.second == true) addCode()
        }
        for (b in withoutSources(markdown, parseBlocks(markdown))) when (b) {
            is Block.Heading -> add(sentence(b.text))
            is Block.Bullet -> add(sentence(b.text)?.let { p -> (if (b.marker.first().isDigit()) "${b.marker} ${p.first}" else p.first) to p.second })
            is Block.Quote -> lines(b.text).forEach(::add)
            is Block.Para -> lines(b.text).forEach(::add)
            is Block.Table -> (listOf(b.cols) + b.rows).forEach { add(row(it)) }
            is Block.Picture -> add(sentence(b.alt))
            is Block.Code -> if (b.text.isNotBlank()) addCode()
            is Block.Note, Block.Rule -> {}
        }
        return out.joinToString("\n") { SpokenNumbers.of(it, numbers) }
    }

    /** The numbered links at the end belong to the [1] in the text. Without such a mark a list of links is part of the answer. */
    private fun withoutSources(src: String, blocks: List<Block>): List<Block> {
        val head = blocks.dropLastWhile { it is Block.Bullet && it.marker.first().isDigit() && it.text.trimStart().startsWith("[") }
        return if (head.size < blocks.size && head.size > 1 && head.last() is Block.Heading && cite.containsMatchIn(src)) head.dropLast(1) else blocks
    }

    private fun row(cells: List<String>) = sentence(cells.filter { it.isNotBlank() }.joinToString(", "))

    /** A line that goes on in lower case was only wrapped. */
    private fun lines(text: String): List<Pair<String?, Boolean>> {
        val out = mutableListOf<String>()
        for (l in text.lines().map { it.trim() }) {
            if (out.isNotEmpty() && l.firstOrNull()?.isLowerCase() == true) out[out.lastIndex] += " $l" else out += l
        }
        // A table row that comes alone, as it does while an answer is still being written.
        return out.map { l -> if (l.length > 2 && l.startsWith("|") && l.endsWith("|")) row(l.trim('|').split('|').map { it.trim() }.filter { c -> c.any { it.isLetterOrDigit() } }) else sentence(l) }
    }

    private fun sentence(s: String): Pair<String?, Boolean> {
        var code = false
        val t = parseInline(s.replace("![", "[")).joinToString("") { r ->
            when {
                r.code -> { code = true; "" }
                r.url != null && r.text == shownUrl(r.url) -> r.url.substringAfter("://").removePrefix("www.").substringBefore('/').substringBefore('?')
                r.url != null && r.text.all { it.isDigit() } -> ""
                else -> r.text.replace(cite, "").replace("**", "").replace("~~", "").replace(underscore, "")
            }
        }.let(::withoutPictures).replace(Regex("\\s+"), " ").trim()
        if (t.none { it.isLetterOrDigit() }) return null to code
        val said = if (t.trimEnd { it in CLOSING }.lastOrNull()?.let { it in ENDS } == true) t else "$t."
        return said to code
    }

    /** Emoji are pictures, not words. A joiner goes only with its emoji: some scripts need it inside a word. */
    private fun withoutPictures(s: String) = buildString {
        var i = 0; var after = false
        while (i < s.length) {
            val c = s.codePointAt(i)
            val picture = (c >= 0x1F000 || c in 0x2600..0x27BF) && Character.getType(c).let { it == Character.OTHER_SYMBOL.toInt() || it == Character.MODIFIER_SYMBOL.toInt() }
            after = picture || c == 0xFE0F || c == 0x20E3 || (after && c == 0x200D)
            if (!after) appendCodePoint(c)
            i += Character.charCount(c)
        }
    }

    /**
     * For an answer that comes in pieces: a code block is named once between its first fence and its last, and the language is told from
     * all that was said so far, because one sentence is little to go by. [before] is what was said before the answer.
     */
    class Stream(before: String = "", private val language: suspend (String) -> NumberWords? = { null }) {
        private var code = false
        private var codeSaid = false
        private val asked = before
        private val heard = StringBuilder()
        private var numbers: NumberWords? = null
        suspend fun of(piece: String): String {
            val fence = piece.trimStart().startsWith("```")
            if (fence) {
                code = !code
                return ""
            }
            if (code) {
                if (codeSaid || piece.isBlank()) return ""
                codeSaid = true
                return CODE
            }
            heard.append(' ').append(piece)
            // The answer has the last word on its language. Only a few words of it need the question to tell.
            if (numbers == null && piece.any { it.isDigit() }) numbers = language(heard.toString()) ?: language("$asked$heard")
            val said = Speakable.of(piece, numbers)
            if (CODE in said) codeSaid = true
            return said
        }
    }
}
