package app.caboose.documents

/** A piece of a text from one heading to the next, or of about a page where there is none. [to] is where the next one starts. */
data class DocPart(val number: Int, val title: String, val level: Int, val from: Int, val to: Int, /** It does not start with its heading: the part before it does. */ val goesOn: Boolean = false)

object DocParts {
    const val MAX = 2_500
    private val heading = Regex("^(#{1,6})\\s+(.*)$")
    private class Section(val title: String, val level: Int, val from: Int)

    /** Headings of [text] with where they stand. A # in a block of code is none. */
    private fun sections(text: String): List<Section> {
        val out = mutableListOf<Section>(); var at = 0; var code = false
        for (l in text.split("\n")) {
            if (l.trimStart().startsWith("```")) code = !code
            else if (!code) heading.matchEntire(l.trimEnd('\r'))?.let { m -> out += Section(m.groupValues[2].trim().trimEnd('#').trim(), m.groupValues[1].length, at) }
            at += l.length + 1
        }
        return if (out.isEmpty() || text.substring(0, out[0].from).isNotBlank()) listOf(Section("", 0, 0)) + out else out
    }

    fun of(text: String, kind: String): List<DocPart> {
        if (text.isBlank()) return emptyList()
        val s = when (kind) { DocKind.MARKDOWN -> sections(text); DocKind.WEB -> DocWeb.headings(text).map { (t, l, at) -> Section(t, l, at) }.let { if (it.firstOrNull()?.from == 0) it else listOf(Section("", 0, 0)) + it }; else -> listOf(Section("", 0, 0)) }
        val out = mutableListOf<DocPart>()
        s.forEachIndexed { i, h ->
            val end = s.getOrNull(i + 1)?.from ?: text.length
            var from = if (i == 0) 0 else h.from; var first = true
            while (from < end || first) {
                val to = if (end - from <= MAX) end else split(text, from, end)
                out += DocPart(out.size + 1, h.title, h.level, from, to, goesOn = !first); from = to; first = false
            }
        }
        return out
    }

    /** Between paragraphs when one ends in the second half of the piece, else between lines, else anywhere. */
    private fun split(text: String, from: Int, end: Int): Int {
        val max = from + MAX; val half = from + MAX / 2
        val para = text.lastIndexOf("\n\n", max - 2); val line = text.lastIndexOf('\n', max - 1)
        return (if (para >= half) para + 2 else if (line >= from + 1) line + 1 else max).coerceIn(from + 1, end)
    }

    internal fun plain(s: String) = s.trimStart('#', ' ').replace(Regex("[*_`]"), "").replace(Regex("\\s+"), " ").trim().trimEnd(':').lowercase()
    private val count = Regex("^\\d+(?:\\.\\d+)*[.)]?\\s+")

    sealed interface Pick { data class One(val from: Int, val to: Int, val headed: Boolean) : Pick; data class No(val why: String) : Pick }

    /** The place that [name] means: the number of a part, or a heading. [put] decides whether the headings under it go too. */
    fun pick(text: String, kind: String, name: String, put: String): Pick {
        val want = plain(name); val all = of(text, kind)
        val s = if (kind == DocKind.MARKDOWN) sections(text) else emptyList()
        val hits = listOf<(Section) -> Boolean>({ plain(it.title) == want }, { plain(it.title).replace(count, "") == want.replace(count, "") })
            .firstNotNullOfOrNull { f -> s.filter { it.level > 0 && f(it) }.ifEmpty { null } }.orEmpty()
        if (hits.size > 1) return Pick.No("the heading \"${name.take(60)}\" is there ${hits.size} times. Use the number of the part")
        hits.singleOrNull()?.let { h ->
            val deep = put.isBlank() || sections(put).any { it.level > h.level }
            val next = s.firstOrNull { it.from > h.from && (!deep || it.level <= h.level) }?.from ?: text.length
            return Pick.One(h.from, next, true)
        }
        val n = Regex("(?:part )?(\\d+)").matchEntire(want)?.groupValues?.get(1)?.toIntOrNull()
        all.getOrNull((n ?: 0) - 1)?.let { return Pick.One(it.from, it.to, it.level > 0 && !it.goesOn) }
        return Pick.No("no part \"${name.take(60)}\". There are: " + names(all))
    }

    /** The same for texts that were cut into parts before: each begins with its heading, if it has one. */
    fun titles(parts: List<String>, max: Int): String =
        names(parts.mapIndexed { i, t -> DocPart(i + 1, heading.matchEntire(t.trimStart().lineSequence().first())?.groupValues?.get(2).orEmpty(), 0, 0, 0) }, max)

    /** "1 Plants, 2 Costs". */
    fun names(parts: List<DocPart>, max: Int = 600): String {
        val sb = StringBuilder()
        for (p in parts) {
            val t = "${p.number} " + p.title.ifBlank { "(no heading)" }.take(60) + if (p.goesOn) " (goes on)" else ""
            if (sb.length + t.length > max) { sb.append(", and ${parts.size - p.number + 1} more"); break }
            if (sb.isNotEmpty()) sb.append(", "); sb.append(t)
        }
        return sb.toString()
    }
}

/** Puts the changes of one call into a text: all of them or none. Each place is looked for in the text as it was. */
object DocEdit {
    sealed interface Out { data class Done(val text: String) : Out; data class Fault(val line: String) : Out }
    private class Place(val from: Int, val to: Int, val put: String, val nth: Int)

    fun apply(text: String, kind: String, changes: List<Change>): Out {
        if (kind != DocKind.WEB) return put(text, kind, changes)
        // From one heading to the next is no whole piece of a page: tags begin before it and end in it.
        if (changes.any { it is Change.Part }) return Out.Fault("a web page has no parts to replace. Use find with words copied from its text, or give the whole text.")
        val end = DocWeb.end(text)
        return when (val o = put(text.removeSuffix(end), kind, changes)) { is Out.Done -> if (DocWeb.end(o.text).isEmpty()) Out.Done(o.text + end) else o; is Out.Fault -> o }
    }
    private fun put(text: String, kind: String, changes: List<Change>): Out {
        val places = mutableListOf<Place>(); val end = StringBuilder()
        changes.forEachIndexed { i, c ->
            val who = if (changes.size > 1) "change ${i + 1}: " else ""
            when (c) {
                is Change.End -> (if (end.isEmpty()) text else end.toString()).let { before -> goesOn(before, c.put.trim('\n')).let { put -> if (put.isNotEmpty()) end.append(joint(before, put, kind)).append(put) } }
                is Change.Part -> when (val p = DocParts.pick(text, kind, c.part, c.put)) {
                    is DocParts.Pick.No -> return Out.Fault(who + p.why + ".")
                    is DocParts.Pick.One -> {
                        val last = c.put.isBlank() && p.to == text.length
                        places += Place(if (last) text.substring(0, p.from).trimEnd().length else p.from, p.to, part(text, p, c.put), i + 1)
                    }
                }
                is Change.Find -> {
                    val l = find(text, c.find)
                    if (l.isEmpty()) return Out.Fault("${who}the words of find are not in the document. ${near(text, c.find)}")
                    // The same words given once for each of their places: all of them are meant.
                    val same = changes.withIndex().filter { (it.value as? Change.Find)?.find == c.find }.map { it.index }
                    if (l.size > 1 && l.size != same.size) return Out.Fault("${who}the words of find stand in ${l.size} places. Take more of the text around the right one.")
                    places += l[if (l.size > 1) same.indexOf(i) else 0].let { r -> gap(text, r, ticks(text.substring(r.from, r.to), c.find, r.put(c.put))).let { Place(it.from, it.to, it.put, i + 1) } }
                }
            }
        }
        val sorted = places.sortedBy { it.from }
        sorted.zipWithNext().firstOrNull { (a, b) -> b.from < a.to || a.from == b.from }?.let { (a, b) -> return Out.Fault("change ${minOf(a.nth, b.nth)} and change ${maxOf(a.nth, b.nth)} are about the same place. Make one of them.") }
        val sb = StringBuilder(); var at = 0
        for (p in sorted) { sb.append(text, at, p.from).append(p.put); at = p.to }
        sb.append(text, at, text.length)
        // A part that was rewritten at the end brings its own last line.
        val done = if (end.isEmpty()) sb.toString() else sb.toString().trimEnd('\n') + end
        return if (done.length > DocWrite.MAX_CHARS) Out.Fault("the document would be longer than ${DocWrite.MAX_CHARS} characters.") else Out.Done(done)
    }

    // ----- a part -----

    /** The heading stays when [put] does not bring one. Nothing in the place of a part takes its heading along. */
    private fun part(text: String, p: DocParts.Pick.One, put: String): String {
        if (put.isBlank()) return ""
        val body = put.trim('\n'); val was = text.substring(p.from, p.to)
        val head = if (p.headed && !body.trimStart().startsWith("#")) was.substringBefore('\n') + "\n\n" else ""
        return head + body + if (p.to < text.length) "\n\n" else if (text.endsWith("\n")) "\n" else ""
    }

    // ----- the end -----

    private val item = Regex("^\\s*(?:[-*+]|\\d+[.)])\\s.*")
    private fun shape(l: String) = if (item.matches(l)) 1 else if (l.trimStart().startsWith("|")) 2 else if (l.trimStart().startsWith(">")) 3 else 0
    /** What stands between the end of [text] and [put]. A list or table goes on, anything else is a new paragraph. [cutBack] leaves a space where a sentence ended. */
    private fun joint(text: String, put: String, kind: String): String {
        if (text.isBlank() || text.endsWith(" ")) return ""
        if (kind != DocKind.MARKDOWN) return "\n"
        val a = shape(text.trimEnd('\n').substringAfterLast('\n')); val b = shape(put.trimStart('\n').substringBefore('\n'))
        return if (a != 0 && a == b || text.lines().count { it.trimStart().startsWith("```") } % 2 == 1) "\n" else "\n\n"
    }

    /** [put] without its start when that is the end of [text] once more: who goes on often says the last line again. */
    private fun goesOn(text: String, put: String): String {
        val t = text.trimEnd()
        val n = (minOf(put.length, t.length, 600) downTo SAME_CHARS).firstOrNull { t.regionMatches(t.length - it, put, 0, it) && (it == put.length || !put[it].isLetterOrDigit()) } ?: return put
        return put.drop(n).let { if (it.startsWith("\n") && !it.startsWith("\n\n")) it.drop(1) else it.trimStart(' ') }
    }
    /** Fewer equal signs than this can be chance, such as a short item that is there twice. */
    private const val SAME_CHARS = 20

    private val sentence = Regex("[.!?:。！？][\"')\\]]*\\s")
    /** What arrived of a text that was cut off, without its last line when that is not whole, so that the rest can be added. */
    fun cutBack(text: String, kind: String = DocKind.MARKDOWN): String {
        val line = text.lastIndexOf('\n')
        if (kind == DocKind.WEB) return if (line > 0 && text.length - line <= 300) text.substring(0, line).trimEnd() else text.substring(0, text.lastIndexOfAny(charArrayOf('>', '}')) + 1).ifEmpty { text }
        if (text.length - line - 1 <= 300 && line > 0) return full(text.substring(0, line))
        val end = sentence.findAll(text, maxOf(0, text.length - 1_000)).lastOrNull()?.range?.last ?: return text.trimEnd() + " "
        return if (end <= line) full(text.substring(0, line)) else text.substring(0, end).trimEnd() + " "
    }
    private val bare = Regex("\\n#{1,6} [^\\n]*$")
    /** Without headings that have nothing under them, which would be written again with what follows. */
    private tailrec fun full(text: String): String { val t = text.trimEnd(); val m = bare.find(t) ?: return t; return full(t.substring(0, m.range.first)) }

    // ----- find -----

    private class Hit(val from: Int, val to: Int, private val exact: Boolean) { fun put(s: String) = if (exact) s else s.trim('\n') }

    /** Where [find] stands in [text]: as written, else without regard to spaces, line breaks, ticks and the kind of quotes. */
    private fun find(text: String, find: String): List<Hit> {
        val exact = generateSequence(text.indexOf(find).takeIf { it >= 0 }) { text.indexOf(find, it + find.length).takeIf { n -> n >= 0 } }.map { Hit(it, it + find.length, true) }.toList()
        if (exact.isNotEmpty()) return best(text, exact)
        val (t, at) = plain(text); val f = plain(find).first.trim()
        if (f.isEmpty()) return emptyList()
        return best(text, generateSequence(t.indexOf(f).takeIf { it >= 0 }) { t.indexOf(f, it + f.length).takeIf { n -> n >= 0 } }.map { Hit(at[it], at[it + f.length - 1] + 1, false) }.toList())
    }
    /** "- Milk" is also the start of "- Milk powder". The one that is a line of its own is meant. */
    private fun best(text: String, l: List<Hit>): List<Hit> = if (l.size < 2) l else l.filter { whole(text, it.from, it.to) }.takeIf { it.size == 1 } ?: l
    private fun whole(text: String, from: Int, to: Int) =
        text.substring(0, from).substringAfterLast('\n').isBlank() && (to == text.length || text[to - 1] == '\n' || text.substring(to).substringBefore('\n').isBlank())

    /** [s] with one space for any gap, and for each sign where it stands in [s]. */
    private fun plain(s: String): Pair<String, IntArray> {
        val b = StringBuilder(); val at = IntArray(s.length); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isWhitespace() || c == '\u00A0') { if (b.isNotEmpty() && b.last() == ' ') { i++; continue }; at[b.length] = i; b.append(' ') }
            else { at[b.length] = i; b.append(when (c) { '\u2019', '\u2018' -> '\''; '\u201C', '\u201D', '\u201E' -> '"'; '\u2010', '\u2011', '\u2013', '\u2014' -> '-'; 'x', 'X' -> if (s.getOrNull(i - 1) == '[' && s.getOrNull(i + 1) == ']') ' ' else c; else -> c }) }
            i++
        }
        return b.toString() to at
    }

    private val box = Regex("(?m)^(\\s*(?:[-*+]|\\d+[.)])\\s+)\\[([ xX])](\\s+)(.*)$")
    /** The model may know the list without the ticks that a person has set since. Those stay. */
    private fun ticks(was: String, find: String, put: String): String {
        val set = box.findAll(was).filter { it.groupValues[2] != " " }.map { it.groupValues[4].trim() }.toSet() - box.findAll(find).filter { it.groupValues[2] != " " }.map { it.groupValues[4].trim() }.toSet()
        return if (set.isEmpty()) put else box.replace(put) { m -> if (m.groupValues[4].trim() in set) "${m.groupValues[1]}[x]${m.groupValues[3]}${m.groupValues[4]}" else m.value }
    }

    /** A line that is taken out leaves no empty one behind. */
    private fun gap(text: String, h: Hit, put: String): Place =
        if (put.isEmpty() && whole(text, h.from, h.to) && text.getOrNull(h.to) == '\n') Place(text.lastIndexOf('\n', h.from - 1).let { if (h.from == 0) 0 else it + 1 }, h.to + 1, "", 0) else Place(h.from, h.to, put, 0)

    /** The line most like [find], so that the next try can copy it. */
    private fun near(text: String, find: String): String {
        val want = app.caboose.docs.DocSearch.terms(find).toSet()
        val l = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.maxByOrNull { l -> app.caboose.docs.DocSearch.terms(l).toSet().count { it in want } }.orEmpty()
        return if (want.isEmpty() || app.caboose.docs.DocSearch.terms(l).none { it in want }) "Read it with ${app.caboose.docs.DocTool.NAME} first." else "Nearest line: \"${l.take(200)}\""
    }
}
