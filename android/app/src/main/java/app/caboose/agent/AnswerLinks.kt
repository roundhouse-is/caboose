package app.caboose.agent

import app.caboose.ui.CodeMarks
import app.caboose.ui.LINK

/**
 * The words of an answer as they come from the model, with its addresses judged before anybody sees them. A link that no real source gave,
 * see [FoundLinks], loses its address: its words stay, and an address that stands alone is written without `https://`, so nothing makes it
 * a link. A link that is still being written waits until it is whole, so nothing that was shown is taken back. What is shown, kept, copied,
 * spoken and sent to the model again is this text. Tested on both phones against `answer-links.json` and `link-forms.json`.
 */
class AnswerLinks(private val known: suspend () -> FoundLinks.Known) {
    /** The links that stayed, as their sources wrote them. */
    val kept = LinkedHashSet<FoundLinks.Found>()
    private var held = ""
    /** The marks that opened the code in which this stands, empty outside of code. */
    private var fence = ""
    /** Whether only blanks stand before [held] in its line, and the sign before it. */
    private var blank = true
    private var last = '\n'
    /** Whether a `|` stands before [held] in its line, so that the next one ends a cell. */
    private var row = false

    /** What to show for [delta], with what waited before it. */
    suspend fun add(delta: String): String { held += delta; return take(false) }
    /** What still waits. The next words are of another round. */
    suspend fun end(): String = take(true).also { drop() }
    /** What still waits when the answer broke off: the last word, and no part of a link. */
    fun broken(): String = held.takeIf { Addresses.startsAfter(last) && Addresses.site(it, 0, all = false) == Addresses.OPEN }.orEmpty().also { drop() }
    /** The words were taken back, and so is what waits. */
    fun drop() { held = ""; fence = ""; blank = true; last = '\n'; row = false }

    /** [all]: nothing comes after it. Else it stops at what the next words can still change, and every limit is the same in both cases. */
    private suspend fun take(all: Boolean): String {
        val s = held; val out = StringBuilder(); var i = 0
        fun put(t: String, to: Int) { out.append(t); for (n in i until to) { blank = s[n] == '\n' || blank && s[n].isWhitespace(); if (s[n] == '\n') row = false; last = s[n] }; i = to }
        while (i < s.length) {
            val c = s[i]
            if (c == '`' || c == '~') {
                val to = CodeMarks.run(s, i)
                if (to == s.length && !all) break
                if (blank && to - i >= CodeMarks.FENCE && (fence.isEmpty() || CodeMarks.closes(fence, s, i))) { fence = if (fence.isEmpty()) s.substring(i, to) else ""; put(s.substring(i, to), to); continue }
                if (fence.isEmpty() && c == '`') {
                    val end = CodeMarks.end(s, i, all)
                    if (end == CodeMarks.OPEN && !all) break
                    if (end > 0) {
                        val url = only(s.substring(to, end - (to - i)).trim())
                        if (url != null && !all && Addresses.reach(s, end) == s.length) break
                        put(if (url != null) stand(url, behind(s, end)) else s.substring(i, end), end); continue
                    }
                }
                put(s.substring(i, to), to); continue
            }
            if (fence.isNotEmpty()) { put(c.toString(), i + 1); continue }
            if (c == '!' && i + 1 == s.length && !all) break
            val picture = c == '!' && s.startsWith("[", i + 1)
            if (c == '[' || picture) {
                val at = if (picture) i + 1 else i; val state = written(s, at)
                if (state == State.OPEN && !all) break
                val m = if (state == State.NONE) null else LINK.matchAt(s, at)
                if (m != null) {
                    val t = link(m.groupValues[1], m.groupValues[2].removeSurrounding("<", ">"), s.substring(i, m.range.last + 1))
                    if (t != null) { put(t, m.range.last + 1); continue }
                }
            }
            if (c == 'h' || c == 'H') {
                val from = Addresses.scheme(s, i)
                if (!all && (SCHEMES.any { it.length >= s.length - i && it.startsWith(s.substring(i), true) } || from > 0 && Addresses.reach(s, from) == s.length)) break
                if (from > 0) { val (t, to) = address(s, i, from); put(t, to); continue }
            }
            if (Addresses.startsAfter(last)) {
                val at = Addresses.site(s, i, all)
                if (at == Addresses.OPEN || at > 0 && !all && Addresses.reach(s, at) == s.length) break
                val found = if (at > 0) short(s, i) else null
                if (found != null) { put(found.first, found.second); continue }
            }
            if (c == '|') row = true
            put(c.toString(), i + 1)
        }
        held = s.substring(i)
        return out.toString()
    }

    /** An address that stands alone at [i], as it is written now, and where it ended. */
    private suspend fun address(s: String, i: Int, from: Int): Pair<String, Int> {
        fun link(e: Int) = Addresses.clean(s.substring(i, e))
        val k = known()
        k.read(s, from, row, ::link)?.let { (e, f) -> kept += f; return stand(link(e), behind(s, e)) to e }
        val e = Addresses.end(s, from, cell = row)
        return if (e <= from) s.substring(i, from) to from else if (k.home(link(e))) stand(link(e), behind(s, e)) to e else bare(s.substring(i, e)) to e
    }
    /** The same for one without its scheme. Null when no source gave it, and then it is words. */
    private suspend fun short(s: String, i: Int): Pair<String, Int>? {
        fun link(e: Int) = Addresses.clean("https://" + s.substring(i, e))
        val (e, _) = known().read(s, i, row, ::link) ?: return null
        return given(link(e))?.let { stand(it, behind(s, e)) to e }
    }
    /** [link] with the scheme that its source gave, when it names more than a site. */
    private suspend fun given(link: String): String? = known().short(link)?.let { f -> kept += f; f.url.substringBefore("://") + link.substring(link.indexOf("://")) }
    /** The address that is all of [t], the words in a mark of code, when a source gave it. A model marks an address like that, and then nobody can open it. */
    private suspend fun only(t: String): String? {
        val from = Addresses.scheme(t, 0); val at = if (from > 0) from else Addresses.site(t, 0)
        if (at < 0 || Addresses.reach(t, at) < t.length) return null
        if (from < 0) return given(Addresses.clean("https://$t"))
        val url = Addresses.clean(t); val k = known(); val f = k.pick(url)
        if (f != null) kept += f
        return url.takeIf { f != null || k.home(url) }
    }
    /** What an address that ends at [e] could go on with. */
    private fun behind(s: String, e: Int) = s.substring(e, minOf(s.length, Addresses.reach(s, e) + 1))
    /** [url] so that the screen reads just this as the link, whatever stands [behind] it. */
    private fun stand(url: String, behind: String): String {
        val t = url.replace("|", "%7C")
        return if (last == '<' && behind.startsWith(">") || Addresses.end(t + behind, Addresses.scheme(t, 0)) == t.length) t else "<$t>"
    }

    /** A link of the answer with its [words] and the address [to], as it is written now. Null when it leads to no web page. */
    private suspend fun link(words: String, to: String, whole: String): String? {
        val short = Addresses.scheme(to, 0) < 0
        if (short && !Addresses.isShort(to)) return if (SCHEMES.any { to.startsWith(it, true) }) said(words) else null
        val url = Addresses.clean(if (short) "https://$to" else to); val k = known()
        val f = k.pick(url)
        if (f != null) { kept += f; return if (short) whole.replaceAfterLast("](", whole.substringAfterLast("](").replaceFirst(to, f.url.substringBefore("://") + "://" + to)) else if (url == to) whole else whole.replace(to, url) }
        if (k.home(url)) return if (short) whole.replaceAfterLast("](", whole.substringAfterLast("](").replaceFirst(to, url)) else whole
        // `f[i](x.y)` can be code, and without a scheme nothing makes it a link.
        if (short) return null
        // A sentence sign that came into the address.
        k.read(url, Addresses.scheme(url, 0)) { url.substring(0, it) }?.let { (e, found) -> kept += found; return whole.replace(to, url.substring(0, e)) }
        // Where the check cannot tell, the person can still read the address and try it.
        return if (words.isBlank()) bare(url) else said(words).let { w -> if (k.unsure && bare(url) !in w) "$w (${bare(url)})" else w }
    }

    /** The words of a link that lost its address. An address among them would become a link of its own. */
    private suspend fun said(words: String): String = of(words, known)

    private enum class State { NONE, OPEN, WHOLE }
    /** Whether the bracket at [at] begins a link, as far as [s] goes. */
    private fun written(s: String, at: Int): State {
        var i = at + 1; var inner = false
        while (true) {
            if (i - at > WORDS) return State.NONE
            if (i >= s.length) return State.OPEN
            val c = s[i]
            if (c == '\n' && s.getOrNull(i - 1) == '\n') return State.NONE
            if (c == '[') { if (inner) return State.NONE; inner = true }
            if (c == ']') {
                if (i + 1 == s.length) return State.OPEN
                if (!inner) break
                if (s[i + 1] == '(') return State.NONE
                inner = false
            }
            i++
        }
        if (s[i + 1] != '(') return State.NONE
        i += 2
        while (i < s.length && s[i].isWhitespace()) { if (s[i] == '\n' || i - at > 2 * WORDS) return State.NONE; i++ }
        if (i == s.length) return State.OPEN
        // The address goes on as long as it is one, and may be long. A title behind it is short.
        val start = i; val angle = s[i] == '<'
        while (i < s.length && s[i] != '\n' && if (angle) s[i] != '>' else !s[i].isWhitespace()) {
            if (!angle && s[i] == ')' && LINK.matchesAt(s, at)) return State.WHOLE
            i++
        }
        if (i == s.length) return State.OPEN
        val more = s.indexOf('\n', i).let { if (it < 0) s.length else it }
        LINK.matchAt(s, at)?.let { return if (it.range.last < more) State.WHOLE else State.NONE }
        val title = s.substring(if (angle) i + 1 else i, more).trimStart()
        return if (more < s.length || more - i > WORDS || i == start || title.isNotEmpty() && title[0] !in "\"')") State.NONE else State.OPEN
    }

    companion object {
        /** The words or the title of a link are not longer. A bracket that never closes holds nothing back for longer. */
        private const val WORDS = 300
        private val SCHEMES = listOf("https://", "http://")
        private val schemes = Regex("https?://", RegexOption.IGNORE_CASE)

        /** As words. One address can hold another one, which would become a link of its own. */
        private fun bare(link: String) = schemes.replace(link, "").removePrefix("www.").trimEnd('/').ifEmpty { link }

        /** The same for a web page that the assistant wrote: a link in its [html] that no real source gave loses its address. Only the marks of the page itself are read, so code that it shows and its scripts stay as they are. */
        suspend fun ofPage(html: String, known: suspend () -> FoundLinks.Known): String {
            val out = StringBuilder(); var at = 0
            for (mark in marks.findAll(html)) if (mark.groupValues[1].isEmpty()) for (m in target.findAll(mark.value)) {
                val to = Addresses.clean(m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty().trim())
                if (Addresses.scheme(to, 0) < 0 || known().let { it.pick(to) != null || it.home(to) }) continue
                out.append(html, at, mark.range.first + m.range.first); at = mark.range.first + m.range.last + 1
            }
            return if (at == 0) html else out.append(html, at, html.length).toString()
        }
        /** A part whose words are no marks of the page, or one mark. */
        private val marks = Regex("(<!--.*?(?:-->|$)|<(script|style|textarea)\\b.*?(?:</\\2\\s*>|$))|<[a-z](?:[^>\"']++|\"[^\"]*+\"|'[^']*+')*+>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val target = Regex("\\s(?:xlink:)?href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>\"']+))", RegexOption.IGNORE_CASE)

        /** A [text] that is there as a whole. */
        suspend fun of(text: String, known: suspend () -> FoundLinks.Known): String = if (text.none { it in "/?#(" }) text else AnswerLinks(known).run { add(text) + end() }
    }
}
