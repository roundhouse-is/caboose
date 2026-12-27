package app.caboose.agent

/**
 * Where the article of a page stands. It works on the markup that [HtmlText] has cleaned: simple tags, nothing hidden, and an `<input>` for
 * each field that a person fills in. The iPhone app finds the same part (`Agent/MainPart.swift`, cases in `read-articles.json`).
 */
internal object MainPart {
    /** [region]: the markup that the part stands in, for its links. [text]: the same without forms and menus. */
    class Part(val region: String, val text: String)

    /** Running text of a short article. With less of it nothing is taken for the article, so that a price list or a contact page stays whole. */
    private const val SHORT_ARTICLE = 400
    /** An article or main element with fewer characters is a shell. */
    private const val SHELL = 200
    /** A form has few words for each of its fields. */
    private const val FORM_WORDS = 200
    private const val FIELD_WORDS = 100
    /** Deeper elements stand beside each other, as in a browser. */
    private const val DEPTH = 512
    /** A table with so many cells tells something: a part without it is not the whole. */
    private const val TABLE_CELLS = 6

    private val MENU = setOf("nav", "header", "footer", "aside", "form")
    private val INLINE = setOf("a", "code")
    /** What can hold an article. */
    private val HOLDS = setOf("div", "section", "article", "main", "table", "tr", "td", "form", "header")
    private val CELL = setOf("td", "th", "table")
    private val TABLE = setOf("table", "tr", "td", "th")

    private class Node(val name: String, val parent: Int, val start: Int, val from: Int) {
        var to = from; var end = from
        /** The node after the last one inside this one. */
        var next = 0
        var words = 0; var running = 0; var fields = 0; var personal = 0; var cells = 0; var choices = false; var title = false; var gone = false
    }

    private class Tree(val html: String) {
        val nodes = mutableListOf(Node("", -1, 0, 0))
        private val open = mutableListOf(0)
        private var chars = 0; private var linked = 0; private var links = 0; private var lists = 0

        private fun flush() {
            val n = nodes[open.last { nodes[it].name !in INLINE }]
            n.words += chars - linked
            if (chars >= RunningText.LEAST && linked * 2 <= chars) n.running += chars
            chars = 0; linked = 0
        }
        private fun close(at: Int, to: Int, end: Int) {
            while (open.size > at) { val n = nodes[open.removeAt(open.lastIndex)]; if (n.name == "a") links--; if (n.choices) lists--; n.to = to; n.end = to; n.next = nodes.size; if (open.size == at) n.end = end }
        }
        /** The place in [open] of the nearest [names], not looking past one of [until]. */
        private fun nearest(names: Set<String>, until: Set<String>): Int {
            for (i in open.lastIndex downTo 1) { val n = nodes[open[i]].name; if (n in names) return i; if (n in until) return -1 }
            return -1
        }
        /** Elements whose end tag may be left out end where the next one begins. */
        private fun ends(name: String): Int = when (name) {
            "li" -> nearest(setOf("li"), setOf("ul", "ol") + CELL)
            "dt", "dd" -> nearest(setOf("dt", "dd"), setOf("dl") + CELL)
            "td", "th" -> nearest(setOf("td", "th"), setOf("tr", "table"))
            "tr" -> nearest(setOf("tr"), setOf("table"))
            in INLINE -> -1
            else -> open.lastIndex.takeIf { nodes[open[it]].name == "p" } ?: -1
        }

        init {
            var i = 0
            while (i < html.length) {
                val lt = html.indexOf('<', i).let { if (it < 0) html.length else it }
                count(i, lt)
                if (lt == html.length) break
                val closing = html.startsWith("</", lt)
                val at = if (closing) lt + 2 else lt + 1
                val gt = if (at < html.length && html[at] in 'a'..'z') html.indexOf('>', at) else -1
                if (gt < 0) { i = lt + 1; continue }
                var e = at; while (e < gt && (html[e] in 'a'..'z' || html[e] in '0'..'9')) e++
                tag(html.substring(at, e), closing, lt, gt + 1)
                i = gt + 1
            }
            flush()
            close(0, html.length, html.length)
            for (n in nodes.indices.reversed()) if (n > 0) add(nodes[nodes[n].parent], nodes[n], 1)
        }

        private fun count(from: Int, to: Int) {
            // Choices are no words of the page: a form full of them stays a form.
            if (lists > 0) return
            var i = from; var n = 0
            while (i < to) {
                val c = html[i]
                if (c == '&') html.indexOf(';', i).let { if (it in i + 1..minOf(i + 9, to - 1)) i = it }
                if (!c.isWhitespace()) n += RunningText.weight(c)
                else if (i > from && !html[i - 1].isWhitespace()) n++
                i++
            }
            chars += n
            if (links > 0) linked += n
        }

        private fun tag(name: String, closing: Boolean, start: Int, end: Int) {
            if (name == "img") return
            if (name == "input") {
                val n = nodes[open.last()]
                n.fields++; if (html.startsWith("<input type", start)) n.personal++
                return
            }
            if (name !in INLINE) flush()
            if (name == "br" || name == "hr") return
            if (closing) {
                val at = if (name in INLINE) open.lastIndex.takeIf { nodes[open[it]].name == name } ?: -1 else nearest(setOf(name), if (name in TABLE) emptySet() else CELL)
                if (at > 0) close(at, start, end)
                return
            }
            ends(name).let { if (it > 0) close(it, start, start) }
            if (open.size > DEPTH) close(open.lastIndex, start, start)
            open += nodes.size
            nodes += Node(name, open[open.size - 2], start, end)
            when (name) {
                "a" -> links++
                "h1" -> nodes.last().title = true
                "td", "th" -> nodes.last().cells = 1
                // The choices of a list, as the reader writes them.
                "ul" -> if (html.startsWith("<input><ul>", start - 7)) { nodes.last().choices = true; lists++ }
            }
        }

        private fun add(to: Node, n: Node, sign: Int) {
            to.words += sign * n.words; to.running += sign * n.running; to.fields += sign * n.fields; to.personal += sign * n.personal; to.cells += sign * n.cells
            if (sign > 0 && n.title) to.title = true
            if (sign > 0 && n.choices) to.choices = true
        }
        fun leaveOut(i: Int) {
            nodes[i].gone = true
            var p = nodes[i].parent
            while (p >= 0) { add(nodes[p], nodes[i], -1); p = nodes[p].parent }
        }
        /** The nodes right inside [i] that are still there. */
        fun inside(i: Int): List<Int> { val out = mutableListOf<Int>(); var j = i + 1; while (j < nodes[i].next) { if (!nodes[j].gone) out += j; j = nodes[j].next }; return out }
        fun region(i: Int) = html.substring(nodes[i].from, nodes[i].to)
        fun text(i: Int): String {
            val out = StringBuilder(); var pos = nodes[i].from; var j = i + 1
            while (j < nodes[i].next) {
                val n = nodes[j]
                if (n.gone) { out.append(html, pos, n.start); pos = n.end; j = n.next } else j++
            }
            return out.append(html, pos, maxOf(pos, nodes[i].to)).toString()
        }
    }

    /** The main part of [body]. [read] makes the plain text of markup. [facts]: a page read for its hours or prices, of which only menus and forms are left out. */
    fun of(body: String, facts: Boolean = false, read: (String) -> String): Part {
        val t = Tree(body); val all = t.nodes
        val whole = all[0].running
        var i = 1
        while (i < all.size) {
            val n = all[i]
            // Some sites put the whole page into one form or header.
            val holdsPage = (n.name == "form" || n.name == "header") && n.running >= SHORT_ARTICLE && n.running * 2 >= whole
            // The choices of a product, and a booking or a questionnaire: there the form is what the page is about.
            val isPage = n.name == "form" && (n.choices && n.personal == 0 || n.words * 2 >= all[0].words && all[0].running - n.running < SHORT_ARTICLE)
            if (n.name in MENU && !holdsPage && !isPage) { t.leaveOut(i); i = n.next } else i++
        }
        i = 1
        if (!facts) while (i < all.size) if (all[i].gone) i = all[i].next else if (isForm(t, i)) { t.leaveOut(i); i = all[i].next } else i++

        val article = all.indices.firstOrNull { all[it].name == "article" && !hidden(all, it) }?.takeUnless { a ->
            // One of a list of stories or answers is not the page.
            t.inside(all[a].parent).filter { it != a && all[it].name == "article" }.sumOf { all[it].running } > all[a].running
        }
        val main = all.indices.firstOrNull { all[it].name == "main" && !hidden(all, it) }
        for (n in listOfNotNull(article, main)) { val text = t.text(n); if (read(text).length >= SHELL) return Part(t.region(n), text) }
        val best = if (facts) 0 else byRunningText(t)
        val text = t.text(best)
        return Part(t.region(best), if (read(text).isNotBlank() || read(body).isBlank()) text else body)
    }

    private fun hidden(all: List<Node>, i: Int): Boolean { var p = i; while (p >= 0) { if (all[p].gone) return true; p = all[p].parent }; return false }

    /** A form that no `<form>` marks: fields in several of its parts, one of them for an address or a password, few words, and an article elsewhere. */
    private fun isForm(t: Tree, i: Int): Boolean {
        val n = t.nodes[i]
        return n.personal > 0 && n.fields > 1 && !n.title && n.words <= FORM_WORDS + FIELD_WORDS * n.fields &&
            t.nodes[0].running - n.running >= SHORT_ARTICLE && t.inside(i).let { l -> l.count { t.nodes[it].fields > 0 } != 1 }
    }

    /** The smallest part that holds the title, most of the running text, a third of all words, or half of them when no title marks it, and the tables. */
    private fun byRunningText(t: Tree): Int {
        val all = t.nodes; val whole = all[0]
        if (whole.running < SHORT_ARTICLE) return 0
        val titled = t.inside(0).any { all[it].title }
        var at = 0
        while (true) at = t.inside(at).firstOrNull { val n = all[it]
            n.name in HOLDS && n.running * 10 >= whole.running * 7 && n.words * (if (titled) 3 else 2) >= whole.words && whole.cells - n.cells < TABLE_CELLS && (n.title || !titled) } ?: return at
    }
}

/** Sentences, as against menus, choices, fields and tables. */
internal object RunningText {
    /** A paragraph has at least so many characters. */
    const val LEAST = 80
    /** Characters of a line, on average. A menu or a list of choices has shorter ones. */
    private const val LINE = 40
    private val apart = listOf("- ", "|", "#", "![", "```")

    /** A character of Chinese, Japanese or Korean says as much as three others. */
    fun weight(c: Char): Int = if (c in '぀'..'ヿ' || c in '㐀'..'鿿' || c in '가'..'힯') 3 else 1

    /** The characters of [text] that stand in paragraphs. */
    fun of(text: String): Int = text.split("\n\n").sumOf { paragraph(it) }

    private fun paragraph(p: String): Int {
        var sum = 0; var chars = 0; var lines = 0
        fun flush() { if (chars >= LEAST && chars / lines >= LINE) sum += chars; chars = 0; lines = 0 }
        for (l in p.split('\n')) {
            if (apart.any { l.startsWith(it) }) flush()
            if (l.startsWith("|") || l.startsWith("#") || l.startsWith("![")) continue
            chars += l.sumOf { weight(it) }; lines++
        }
        flush()
        return sum
    }

    /** The first [most] characters of [text] from where its running text stands, so that a menu or a form before the article is not taken for it. */
    fun best(text: String, most: Int): String {
        if (text.length <= most) return text
        val parts = text.split("\n\n"); val run = parts.map { paragraph(it) }
        val at = IntArray(parts.size + 1); for (i in parts.indices) at[i + 1] = at[i] + parts[i].length + 2
        val held = IntArray(parts.size)
        var to = 0; var sum = 0
        for (i in parts.indices) {
            while (to < parts.size && at[to] < at[i] + most) sum += run[to++]
            held[i] = minOf(sum, most); sum -= run[i]
        }
        val top = held.max()
        return text.substring(if (top == 0) 0 else at[held.indexOfFirst { it * 10 >= top * 8 }]).take(most)
    }
}
