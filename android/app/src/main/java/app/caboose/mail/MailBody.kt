package app.caboose.mail

/**
 * The words of a mail laid out for reading: soft line breaks joined, and what it repeats of earlier mails set apart. Only the structure of
 * the mail decides, never a list of phrases, see "Quoted text" in `docs/design/folder-many.md`.
 */
object MailBody {
    /** The parts of a mail: its own words, and the history it carries, which may be empty. */
    data class Split(val own: String, val quoted: String)

    private fun quoted(line: String) = line.trimStart().startsWith(">")
    /** A line as `From: Name` or `Sent: Monday`, in any language: a short name, a colon and a value. */
    private val field = Regex("^[^\\s:][^:]{0,30}:\\s*\\S")
    private val rule = Regex("^\\s*[_\\-]{8,}\\s*$")
    private val item = Regex("^\\s*([-*•]|\\d{1,3}[.)])\\s")
    private val word = Regex("\\S+")
    private val space = Regex("\\s+")

    /** Text of `format=flowed` (RFC 3676) with its soft breaks joined. Quoted lines keep their marks, as `> ` for each level. */
    fun flowed(text: String, delSp: Boolean): String {
        val out = ArrayList<String>(); var open: StringBuilder? = null; var level = -1
        fun close() { open?.let { out += (if (level > 0) ">".repeat(level) + " " else "") + it }; open = null; level = -1 }
        for (line in text.replace("\r\n", "\n").split('\n')) {
            val d = line.takeWhile { it == '>' }.length
            var rest = line.drop(d).let { if (it.startsWith(" ")) it.drop(1) else it }
            val soft = rest.endsWith(" ") && rest != "-- "
            if (soft && delSp) rest = rest.dropLast(1)
            if (open == null || d != level) { close(); open = StringBuilder(); level = d }
            open!!.append(rest)
            if (!soft) close()
        }
        close()
        return out.joinToString("\n")
    }

    /**
     * Joins lines of a paragraph that a mail program broke at a fixed width: the first is so long that the next word would not have fit
     * behind it. Only when the longest line of up to 80 signs is 60 or more and three lines come close to it. Longer lines, as of a link or
     * of who wrote a quote, are left as they are, and so are lists, indented and short lines.
     */
    fun reflow(text: String): String {
        val lines = text.split('\n')
        val plain = lines.filter { !quoted(it) }.map { it.trimEnd().length }.filter { it <= 80 }
        val width = plain.maxOrNull() ?: return text
        if (width !in 60..80 || plain.count { it >= width - 12 } < 3) return text
        val out = ArrayList<String>(); var before = ""
        for (line in lines) {
            val last = out.lastOrNull(); val next = line.trim()
            // The line as it came decides, not what it was joined to.
            val was = before.trimEnd().length; before = line
            val fits = last != null && last.isNotBlank() && next.isNotEmpty() && !quoted(last) && !quoted(line) && !item.containsMatchIn(line) && !line.startsWith("  ")
            if (fits && was <= width && was + 1 + (word.find(next)?.value?.length ?: 0) > width) out[out.lastIndex] = last!!.trimEnd() + " " + next else out += line
        }
        return out.joinToString("\n")
    }

    /**
     * [text] parted into its own words and the history it carries: a run of `>` lines to its end, with the paragraph before it when that
     * ends in a colon, or the place where the words of one of [earlier] start, with the header block or rule line before it. A mail that
     * is only history is not parted.
     */
    fun split(text: String, earlier: List<String> = emptyList()): Split {
        val lines = text.trim().split('\n'); val cut = cut(lines, earlier)
        val own = lines.take(cut).joinToString("\n").trim()
        return if (own.isEmpty() || cut >= lines.size) Split(text.trim(), "") else Split(own, lines.drop(cut).joinToString("\n").trim())
    }

    /** The own words of [text] as [split] gives them, but blank for a mail that is only history, or only the line that says who wrote it. */
    fun own(text: String, earlier: List<String> = emptyList()): String {
        val lines = text.trim().split('\n')
        return lines.take(cut(lines, earlier)).joinToString("\n").trim().let { if (it.endsWith(':') && it.count { c -> c == '\n' } < 2 && "\n\n" !in it && wrote.containsMatchIn(it)) "" else it }
    }
    /** An address or a time, which a line such as "On 4 Jan 2027 at 09:12, Sam wrote:" has in any language. */
    private val wrote = Regex("\\S@\\S|\\b\\d{1,2}[:.h]\\d{2}\\b")

    private fun cut(lines: List<String>, earlier: List<String>): Int {
        var cut = lines.size
        var i = lines.size; while (i > 0 && (lines[i - 1].isBlank() || quoted(lines[i - 1]))) i--
        (i until lines.size).firstOrNull { quoted(lines[it]) }?.let { cut = attribution(lines, it) }
        // All lines in one, and where each line starts in it, so that a needle is looked for once.
        val flat = StringBuilder(); val starts = HashMap<Int, Int>()
        lines.forEachIndexed { k, l -> val b = bare(l); if (b.isNotEmpty()) { if (flat.isNotEmpty()) flat.append(' '); starts[flat.length] = k; flat.append(b) } }
        for (e in earlier) {
            val needle = bare(split(e).own).take(60); if (needle.length < 24) continue
            var from = flat.indexOf(needle)
            while (from >= 0 && (starts[from] ?: 0) < 1) from = flat.indexOf(needle, from + 1)
            val k = starts[from] ?: continue
            if (k < cut) cut = header(lines, k)
        }
        return cut
    }

    private fun bare(s: String) = s.split('\n').joinToString(" ") { it.trimStart('>', ' ') }.replace(space, " ").trim()

    /** The paragraph of one or two lines before [at] that ends in a colon, where programs say who wrote what follows. */
    private fun attribution(lines: List<String>, at: Int): Int {
        var b = at; while (b > 0 && lines[b - 1].isBlank()) b--
        if (b == 0 || !lines[b - 1].trimEnd().endsWith(":")) return at
        val p = if (b >= 2 && lines[b - 2].isNotBlank() && (b == 2 || lines[b - 3].isBlank())) b - 2 else b - 1
        return if (p == 0 || lines[p - 1].isBlank()) p else at
    }

    /** The header block of at least two fields, or the rule line, right before [at]. */
    private fun header(lines: List<String>, at: Int): Int {
        var b = at; while (b > 0 && lines[b - 1].isBlank()) b--
        var p = b; while (p > 0 && b - p < 8 && field.containsMatchIn(lines[p - 1])) p--
        if (b - p < 2) p = b
        while (p > 0 && lines[p - 1].isBlank() && p < b) p--
        return if (p > 0 && rule.matches(lines[p - 1])) p - 1 else if (p < b) p else at
    }
}
