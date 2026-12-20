package app.caboose.mail

import app.caboose.folders.FolderDates
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

/**
 * The shape of one mail's HTML, kept beside its text when the copy is made: headings, paragraphs, label/value rows,
 * small tables, lists, and one folded part for small print and links. It reads the same tokens and bounds as
 * [MailText.htmlToText], never follows a link, and its output is plain strings.
 */
object MailLook {
    sealed interface Block {
        data class Heading(val text: String) : Block
        data class Para(val text: String) : Block
        data class Row(val label: String, val value: String) : Block
        data class Table(val headers: List<String>, val rows: List<List<String>>) : Block
        data class ListBlock(val items: List<String>) : Block
    }

    data class Look(val blocks: List<Block> = emptyList(), val smallPrint: List<String> = emptyList())

    private const val LOOK_BYTES = 20_000
    private const val LOOK_BLOCKS = 200
    private const val LOOK_LINES = 200
    private const val MAX_NODES = 50_000
    private const val KIND_TEXT = 0
    private const val KIND_NODE = 1
    private const val KIND_NEWLINE = 2
    private const val KIND_ANCHOR_END = 3

    private class Text { val sb = StringBuilder(); fun append(s: String) { sb.append(s) } }

    private class Node(val tag: String, val href: String = "", val small: Boolean = false, val footer: Boolean = false, val bold: Boolean = false) {
        val children = ArrayList<Any>()
        fun addText(s: String) {
            if (s.isEmpty()) return
            val last = children.lastOrNull()
            if (last is Text) last.append(s) else children.add(Text().also { it.append(s) })
        }
    }

    private class Frame(val name: String, val node: Node?, val hides: Boolean)

    private class LinkInfo(val display: String, val host: String, val long: Boolean, val foldLine: String)

    private class InlineTask(val kind: Int, val node: Node? = null, val text: Text? = null, val bold: Boolean = false, val href: String = "")

    private val ignoredInline = setOf("img", "input", "area", "base", "col", "embed", "source", "wbr", "meta", "link")

    private class InlineOut {
        val sb = StringBuilder()
        val fold = StringBuilder()
        var hasContent = false
        var allBold = true
        var onlyLinks = true
        val links = ArrayList<LinkInfo>()
        val hrefs = ArrayList<String>()

        fun addText(s: String, bold: Boolean, linked: Boolean) {
            if (s.isEmpty()) return
            if (s.any { !it.isWhitespace() }) {
                hasContent = true
                if (!bold) allBold = false
                if (!linked && s.any { it.isLetterOrDigit() || it == '@' }) onlyLinks = false
            }
            sb.append(s); fold.append(s)
        }

        fun addLink(body: String, foldLine: String, bold: Boolean, info: LinkInfo, href: String) {
            if (body.any { !it.isWhitespace() }) {
                hasContent = true
                if (!bold) allBold = false
            }
            links += info
            if (href.isNotEmpty()) hrefs += href
            sb.append(body); fold.append(foldLine)
        }

        fun newline() { sb.append('\n'); fold.append('\n') }
    }

    private class Cell(val text: String, val fold: String, val th: Boolean, val hrefs: List<String>)

    private class RowCells(val cells: List<Cell>, val head: Boolean)

    private class Draft(
        val block: Block,
        val text: String,
        val foldLines: List<String>,
        val onlyLinks: Boolean = false,
        val linkLines: List<String> = emptyList(),
        val isRow: Boolean = false,
        val footer: Boolean,
        val small: Boolean,
        val hrefs: List<String> = emptyList(),
    )

    private val fontSize = Regex("(?i)font-size\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)\\s*px\\b")
    private val boldStyle = Regex("(?i)font-weight\\s*:\\s*(?:bold|bolder|[6-9]00)\\b")
    private val attr = Regex("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*(?:=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+)))?")
    private val htmlSpace = Regex("[ \\t\\r\\n\\u00a0]+")
    private val lineSpace = Regex("[ \\t\\u00a0]+")
    private val number = Regex("(?<![\\p{L}\\p{N}-])(?=[\\p{L}\\p{N}-]*\\d)[\\p{L}\\p{N}-]{5,}(?![\\p{L}\\p{N}])")
    private val phone = Regex("\\+?\\(?\\d[\\d\\s()./-]{4,}\\d")

    private fun attributes(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val out = HashMap<String, String>()
        for (m in attr.findAll(raw)) {
            val k = m.groupValues[1].lowercase(Locale.ROOT)
            val v = m.groups[2]?.value ?: m.groups[3]?.value ?: m.groups[4]?.value ?: ""
            out[k] = MailText.decodeEntities(v)
        }
        return out
    }

    private fun styleSmall(style: String): Boolean =
        fontSize.findAll(style).any { it.groupValues[1].toDoubleOrNull()?.let { v -> v < 13.0 } == true }

    private fun buildTree(html: String, until: Long): Node {
        val root = Node("root")
        val stack = ArrayList<Frame>()
        var hiding = 0
        var nodes = 0
        var visible = 0
        var tokens = 0
        val cleaned = MailText.code.replace(MailText.unseen.replace(html.take(MailText.MOST_HTML), ""), "")
        for (m in MailText.tag.findAll(cleaned)) {
            if (visible > MailText.MOST || nodes > MAX_NODES || ((++tokens and 15) == 0 && System.nanoTime() > until)) break
            val raw = m.groups[4]?.value
            if (raw != null) {
                if (hiding > 0) continue
                val t = MailText.decodeEntities(raw).replace(htmlSpace, " ")
                if (t.isEmpty()) continue
                visible += t.length
                (stack.lastOrNull()?.node ?: root).addText(t)
                continue
            }
            val name = m.groups[2]?.value?.lowercase(Locale.ROOT) ?: continue
            val closing = m.groupValues[1] == "/"
            val attrs = m.groupValues[3]
            if (closing) {
                val i = stack.indexOfLast { it.name == name }
                if (i >= 0) while (stack.size > i) {
                    val e = stack.removeAt(stack.lastIndex)
                    if (e.hides) hiding--
                }
                continue
            }
            if (name in MailText.void || attrs.trimEnd().endsWith("/")) {
                if (hiding == 0 && (name == "br" || name == "hr")) {
                    (stack.lastOrNull()?.node ?: root).addText("\n")
                    visible += 1
                }
                continue
            }
            if (stack.size >= MailText.DEEPEST) continue
            val a = attributes(attrs)
            val hides = name in MailText.dropped || MailText.hiddenStyle.containsMatchIn(attrs) || MailText.hiddenAttr.containsMatchIn(attrs)
            val parent = stack.lastOrNull()?.node ?: root
            val node: Node? = if (hiding > 0 || hides) null else {
                nodes++
                val style = a["style"].orEmpty()
                val href = if (name == "a") a["href"].orEmpty().trim() else ""
                Node(
                    name, href,
                    small = parent.small || styleSmall(style),
                    footer = parent.footer || name == "footer",
                    bold = parent.bold || name == "b" || name == "strong" || boldStyle.containsMatchIn(style),
                ).also { parent.children.add(it) }
            }
            stack.add(Frame(name, node, hides))
            if (hides) hiding++
        }
        return root
    }

    private fun hostOf(url: String): String {
        val t = url.trim()
        if (t.isEmpty()) return ""
        val u = when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            t.contains('.') && t.none { it.isWhitespace() } && !t.contains('@') -> "https://$t"
            else -> return ""
        }
        return runCatching { java.net.URI(u).host?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()
    }

    private fun looksAddress(s: String): Boolean =
        s.startsWith("http://", true) || s.startsWith("https://", true) || s.startsWith("www.", true) ||
            (s.none { it.isWhitespace() } && s.contains('/') && s.contains('.') && !s.contains('@'))

    private fun longLink(display: String): Boolean = display.length > 30 || looksAddress(display)

    private fun renderInlineChildren(node: Node, out: InlineOut, skipTables: Boolean = false, skipLists: Boolean = false) {
        renderInlineItems(node.children, node.bold, out, skipTables, skipLists)
    }

    private fun renderInlineItems(items: List<Any>, parentBold: Boolean, out: InlineOut, skipTables: Boolean = false, skipLists: Boolean = false) {
        val targets = ArrayList<InlineOut>()
        targets.add(out)
        val stack = ArrayList<InlineTask>()
        fun pushChildren(n: Node) {
            for (i in n.children.indices.reversed()) {
                when (val c = n.children[i]) {
                    is Text -> stack.add(InlineTask(KIND_TEXT, text = c, bold = n.bold))
                    is Node -> stack.add(InlineTask(KIND_NODE, node = c))
                }
            }
        }
        for (i in items.indices.reversed()) {
            when (val c = items[i]) {
                is Text -> stack.add(InlineTask(KIND_TEXT, text = c, bold = parentBold))
                is Node -> stack.add(InlineTask(KIND_NODE, node = c))
            }
        }
        while (stack.isNotEmpty()) {
            val t = stack.removeAt(stack.lastIndex)
            val cur = targets.last()
            when (t.kind) {
                KIND_TEXT -> cur.addText(t.text!!.sb.toString(), t.bold, false)
                KIND_NEWLINE -> cur.newline()
                KIND_ANCHOR_END -> {
                    val sub = targets.removeAt(targets.lastIndex)
                    val parent = targets.last()
                    val href = t.href.trim()
                    val inner = normalizeSpace(sub.sb.toString())
                    val display = inner.trim()
                    if (display.isNotEmpty()) {
                        val host = hostOf(href).ifEmpty { hostOf(display) }
                        val long = longLink(display)
                        val body = if (long && host.isNotEmpty()) "$host/…" else display
                        val foldLine = if (long) { if (host.isNotEmpty()) body else display } else if (host.isNotEmpty()) "$display ($host)" else display
                        val lead = if (inner.startsWith(" ")) " " else ""
                        val trail = if (inner.endsWith(" ")) " " else ""
                        val info = LinkInfo(display, host, long, foldLine)
                        parent.addLink(lead + body + trail, lead + foldLine + trail, sub.hasContent && sub.allBold, info, href)
                    }
                }
                else -> {
                    val node = t.node!!
                    if ((skipTables && node.tag == "table") || (skipLists && (node.tag == "ul" || node.tag == "ol"))) continue
                    when {
                        node.tag == "br" || node.tag == "hr" -> cur.newline()
                        node.tag in ignoredInline -> {}
                        node.tag == "a" -> {
                            stack.add(InlineTask(KIND_ANCHOR_END, href = node.href))
                            targets.add(InlineOut())
                            pushChildren(node)
                        }
                        node.tag in MailText.block -> {
                            cur.newline()
                            stack.add(InlineTask(KIND_NEWLINE))
                            pushChildren(node)
                        }
                        else -> pushChildren(node)
                    }
                }
            }
        }
    }

    private fun normalizeSpace(s: String): String = htmlSpace.replace(s, " ")

    private fun paragraphs(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val lines = raw.split('\n').map { lineSpace.replace(it, " ").trim() }
        val out = ArrayList<String>()
        val cur = ArrayList<String>()
        fun flush() {
            if (cur.isEmpty()) return
            val t = MailText.clean(cur.joinToString("\n"))
            if (t.isNotBlank()) out += t
            cur.clear()
        }
        for (line in lines) {
            if (line.isEmpty()) flush() else cur += line
        }
        flush()
        return out
    }

    private fun emitTextBlock(inline: InlineOut, footer: Boolean, small: Boolean, out: MutableList<Draft>) {
        val paras = paragraphs(inline.sb.toString())
        if (paras.isEmpty()) return
        val foldParas = paragraphs(inline.fold.toString())
        if (inline.onlyLinks && inline.links.isNotEmpty()) {
            val body = paras.joinToString("\n")
            val lines = inline.links.map { it.foldLine }
            out += Draft(Block.Para(body), body, lines, onlyLinks = true, linkLines = lines, footer = footer, small = small, hrefs = inline.hrefs)
            return
        }
        val bold = inline.allBold && inline.hasContent
        for ((i, p) in paras.withIndex()) {
            val foldLines = foldParas.getOrNull(i)?.lines() ?: p.lines()
            val lines = p.split('\n')
            val matches = lines.map { MailTidy.row.find(it) }
            if (!bold && lines.isNotEmpty() && matches.all { it != null }) {
                for ((j, line) in lines.withIndex()) {
                    val m = matches[j]!!
                    val label = m.groupValues[1].trim()
                    val value = m.groupValues[2].trim()
                    val foldLine = if (foldLines.size == lines.size) foldLines[j] else line
                    out += Draft(Block.Row(label, value), line, listOf(foldLine), isRow = true, footer = footer, small = small, hrefs = inline.hrefs)
                }
            } else if (bold && p.length <= 60) {
                out += Draft(Block.Heading(p), p, foldLines, footer = footer, small = small, hrefs = inline.hrefs)
            } else {
                out += Draft(Block.Para(p), p, foldLines, footer = footer, small = small, hrefs = inline.hrefs)
            }
        }
    }

    private fun emitBlockNode(node: Node, out: MutableList<Draft>) {
        val inline = InlineOut()
        renderInlineChildren(node, inline)
        emitTextBlock(inline, node.footer, node.small, out)
    }

    private fun emitHeading(node: Node, out: MutableList<Draft>) {
        val inline = InlineOut()
        renderInlineChildren(node, inline)
        val paras = paragraphs(inline.sb.toString())
        if (paras.isEmpty()) return
        val text = paras.joinToString("\n")
        val fold = paragraphs(inline.fold.toString()).joinToString("\n").ifEmpty { text }
        out += Draft(Block.Heading(text), text, fold.lines(), footer = node.footer, small = node.small, hrefs = inline.hrefs)
    }

    private fun hasBlockChild(node: Node): Boolean = node.children.any { c ->
        c is Node && (c.tag == "table" || c.tag == "ul" || c.tag == "ol" || c.tag == "p" || c.tag in HEADINGS || c.tag in SUBHEADINGS || c.tag in CONTAINERS || c.tag in setOf("pre", "dt", "dd", "figcaption", "li", "tr"))
    }

    private val HEADINGS = setOf("h1", "h2", "h3")
    private val SUBHEADINGS = setOf("h4", "h5", "h6")
    private val CONTAINERS = setOf("div", "section", "article", "header", "footer", "main", "nav", "aside", "center", "address", "figure", "dl", "blockquote", "body", "html", "form")

    private fun walkChildren(node: Node, out: MutableList<Draft>) {
        val run = ArrayList<Any>()
        fun flush() {
            if (run.isEmpty()) return
            val inline = InlineOut()
            renderInlineItems(run, node.bold, inline)
            if (inline.hasContent || inline.links.isNotEmpty()) emitTextBlock(inline, node.footer, node.small, out)
            run.clear()
        }
        for (c in node.children) {
            if (c is Text) { run += c; continue }
            if (c !is Node) continue
            when {
                c.tag == "table" -> { flush(); handleTable(c, out) }
                c.tag == "ul" || c.tag == "ol" -> { flush(); handleList(c, out) }
                c.tag in HEADINGS -> { flush(); emitHeading(c, out) }
                c.tag in SUBHEADINGS || c.tag == "p" || c.tag == "pre" || c.tag == "dt" || c.tag == "dd" || c.tag == "figcaption" || c.tag == "li" || c.tag == "tr" -> {
                    flush(); emitBlockNode(c, out)
                }
                c.tag in CONTAINERS -> {
                    flush()
                    if (hasBlockChild(c)) walkChildren(c, out) else emitBlockNode(c, out)
                }
                else -> run += c
            }
        }
        flush()
    }

    private fun collectRows(node: Node, out: MutableList<RowCells>, head: Boolean = false) {
        for (c in node.children) if (c is Node) {
            if (c.tag == "table") continue
            if (c.tag == "tr") {
                val cells = c.children.filterIsInstance<Node>().filter { it.tag == "td" || it.tag == "th" }.map { cell ->
                    val inline = InlineOut()
                    renderInlineChildren(cell, inline)
                    val body = paragraphs(inline.sb.toString()).joinToString(" ")
                    val fold = paragraphs(inline.fold.toString()).joinToString(" ")
                    Cell(body, fold.ifEmpty { body }, cell.tag == "th", inline.hrefs)
                }
                out += RowCells(cells, head || cells.any { it.th })
            } else if (c.tag == "thead" || c.tag == "tbody" || c.tag == "tfoot" || c.tag == "colgroup") collectRows(c, out, head || c.tag == "thead")
        }
    }

    private fun containsTable(node: Node): Boolean {
        val stack = ArrayList<Node>()
        stack += node
        while (stack.isNotEmpty()) {
            val n = stack.removeAt(stack.lastIndex)
            for (c in n.children) if (c is Node) {
                if (c.tag == "table") return true
                stack += c
            }
        }
        return false
    }

    private fun layoutTable(root: Node, out: MutableList<Draft>) {
        val stack = ArrayList<Node>()
        stack += root
        while (stack.isNotEmpty()) {
            val n = stack.removeAt(stack.lastIndex)
            if (n.tag == "td" || n.tag == "th") {
                val inline = InlineOut()
                renderInlineChildren(n, inline, skipTables = true)
                val paras = paragraphs(inline.sb.toString())
                if (paras.isNotEmpty()) {
                    val body = paras.joinToString("\n")
                    val fold = paragraphs(inline.fold.toString()).joinToString("\n").ifEmpty { body }
                    out += Draft(
                        Block.Para(body), body, fold.lines(),
                        onlyLinks = inline.onlyLinks && inline.links.isNotEmpty(),
                        linkLines = inline.links.map { it.foldLine },
                        footer = n.footer, small = n.small, hrefs = inline.hrefs,
                    )
                }
            }
            for (i in n.children.indices.reversed()) {
                val c = n.children[i]
                if (c is Node) stack += c
            }
        }
    }

    private fun handleTable(node: Node, out: MutableList<Draft>) {
        val rowCells = ArrayList<RowCells>()
        collectRows(node, rowCells)
        val nonEmpty = rowCells.filter { r -> r.cells.any { it.text.isNotEmpty() } }
        if (nonEmpty.isEmpty()) return
        val first = nonEmpty.first()
        val hasHeader = first.head
        val cols = rowCells.maxOfOrNull { it.cells.size } ?: 0
        val layout = containsTable(node) || cols > 4
        if (layout) { layoutTable(node, out); return }
        if (hasHeader && nonEmpty.size >= 2 && first.cells.size in 1..4) {
            val headers = first.cells.map { it.text }
            val data = nonEmpty.drop(1).map { r -> List(headers.size) { j -> r.cells.getOrNull(j)?.text ?: "" } }
            val text = (listOf(headers.joinToString(" ")) + data.map { it.joinToString(" ") }).joinToString("\n")
            val foldLines = listOf(first.cells.joinToString(" ") { it.fold }) + nonEmpty.drop(1).map { r ->
                List(headers.size) { j -> r.cells.getOrNull(j)?.fold ?: "" }.joinToString(" ")
            }
            val hrefs = nonEmpty.flatMap { r -> r.cells.flatMap { it.hrefs } }
            out += Draft(Block.Table(headers, data), text, foldLines, footer = node.footer, small = node.small, hrefs = hrefs)
            return
        }
        val filled = nonEmpty.map { r -> r to r.cells.filter { it.text.isNotEmpty() } }
        if (filled.all { (_, c) -> c.size == 2 && c[0].text.length <= 40 }) {
            for ((r, c) in filled) {
                val label = c[0].text
                val value = c[1].text
                val text = "$label: $value"
                val fold = "${c[0].fold}: ${c[1].fold}"
                out += Draft(Block.Row(label, value), text, listOf(fold), isRow = true, footer = node.footer, small = node.small, hrefs = r.cells.flatMap { it.hrefs })
            }
            return
        }
        layoutTable(node, out)
    }

    private fun listItems(root: Node): List<Node> {
        val out = ArrayList<Node>()
        val stack = ArrayList<Node>()
        stack += root
        while (stack.isNotEmpty()) {
            val n = stack.removeAt(stack.lastIndex)
            if (n !== root) {
                if (n.tag == "li") { out += n; continue }
                if (n.tag == "ul" || n.tag == "ol") continue
            }
            for (i in n.children.indices.reversed()) {
                val c = n.children[i]
                if (c is Node) stack += c
            }
        }
        return out
    }

    private fun nestedLists(root: Node): List<Node> {
        val out = ArrayList<Node>()
        val stack = ArrayList<Node>()
        stack += root
        while (stack.isNotEmpty()) {
            val n = stack.removeAt(stack.lastIndex)
            if (n !== root && (n.tag == "ul" || n.tag == "ol")) { out += n; continue }
            for (i in n.children.indices.reversed()) {
                val c = n.children[i]
                if (c is Node) stack += c
            }
        }
        return out
    }

    private fun handleList(root: Node, out: MutableList<Draft>) {
        val pending = ArrayList<Node>()
        pending += root
        while (pending.isNotEmpty()) {
            val node = pending.removeAt(pending.lastIndex)
            val items = ArrayList<String>()
            val folds = ArrayList<String>()
            val hrefs = ArrayList<String>()
            val nested = ArrayList<Node>()
            for (li in listItems(node)) {
                val inline = InlineOut()
                renderInlineChildren(li, inline, skipLists = true)
                val body = paragraphs(inline.sb.toString()).joinToString(" ")
                if (body.isNotEmpty()) {
                    items += body
                    folds += paragraphs(inline.fold.toString()).joinToString(" ").ifEmpty { body }
                    hrefs += inline.hrefs
                }
                nested += nestedLists(li)
            }
            if (items.isNotEmpty()) {
                val text = items.joinToString("\n")
                out += Draft(Block.ListBlock(items), text, folds, footer = node.footer, small = node.small, hrefs = hrefs)
            }
            for (i in nested.indices.reversed()) pending += nested[i]
        }
    }

    private fun unsubscribeLinks(header: String): List<String> {
        if (header.isBlank()) return emptyList()
        val out = ArrayList<String>()
        for (m in Regex("<([^>]+)>").findAll(header)) {
            val u = m.groupValues[1].trim()
            if (u.isNotEmpty()) out += u
        }
        if (out.isEmpty()) for (m in Regex("https?://[^\\s,>]+", RegexOption.IGNORE_CASE).findAll(header)) {
            out += m.value.trimEnd('.', ',', ';', '>')
        }
        return out
    }

    private fun hasPhone(s: String): Boolean = phone.findAll(s).any { m -> m.value.count { it.isDigit() } >= 7 }

    private fun holdsFact(text: String): Boolean =
        FolderDates.find(text).isNotEmpty() || MailTidy.amount.containsMatchIn(text) || number.containsMatchIn(text) || hasPhone(text)

    private fun neverFold(text: String): Boolean = holdsFact(text) || MailTidy.deadline(text)

    private fun isFact(d: Draft): Boolean = d.isRow || d.block is Block.Table || holdsFact(d.text)

    private fun fold(drafts: List<Draft>, unsubscribe: String): Look {
        val urls = unsubscribeLinks(unsubscribe)
        val lastFact = drafts.indices.lastOrNull { i -> isFact(drafts[i]) && !MailTidy.deadline(drafts[i].text) } ?: -1
        val blocks = ArrayList<Block>()
        val small = ArrayList<String>()
        var foldAfter = -1
        for ((i, d) in drafts.withIndex()) {
            val holds = urls.isNotEmpty() && (d.hrefs.any { h -> urls.any { it == h.trim() } } || urls.any { it in d.text })
            if (holds) foldAfter = i
            val afterUnsub = foldAfter >= 0 && i > foldAfter
            val structural = d.footer || d.small || holds || afterUnsub || d.onlyLinks || MailTidy.copyright.containsMatchIn(d.text)
            val words = i > lastFact && MailTidy.anyWord(d.text, MailTidy.smallPrintPatterns)
            if ((structural || words) && !neverFold(d.text)) {
                if (d.onlyLinks && d.linkLines.isNotEmpty()) small += d.linkLines else small += d.foldLines
            } else blocks += d.block
        }
        return capped(blocks, small)
    }

    private fun takeUtf8(s: String, budget: Int): Pair<String, Int> {
        if (budget <= 0) return "" to 0
        var bytes = 0
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            val b = when {
                cp <= 0x7f -> 1
                cp <= 0x7ff -> 2
                cp <= 0xffff -> 3
                else -> 4
            }
            if (bytes + b > budget) break
            out.append(s, i, i + n)
            bytes += b
            i += n
        }
        return out.toString() to bytes
    }

    private fun capped(blocks: List<Block>, smallPrint: List<String>): Look {
        var left = LOOK_BYTES
        fun take(s: String, cap: Int = Int.MAX_VALUE): String {
            if (left <= 0 || s.isEmpty()) return ""
            val (t, n) = takeUtf8(s, minOf(left, cap))
            left -= n
            return t
        }
        val out = ArrayList<Block>()
        for (b in blocks) {
            if (out.size >= LOOK_BLOCKS || left <= 0) break
            val nb = when (b) {
                is Block.Heading -> take(b.text).takeIf { it.isNotEmpty() }?.let { Block.Heading(it) }
                is Block.Para -> take(b.text).takeIf { it.isNotEmpty() }?.let { Block.Para(it) }
                is Block.Row -> {
                    val l = take(b.label, 240)
                    val v = take(b.value)
                    if (l.isEmpty()) null else Block.Row(l, v)
                }
                is Block.Table -> {
                    val hs = ArrayList<String>()
                    for (h in b.headers.take(4)) {
                        if (left <= 0) break
                        val t = take(h, 200)
                        if (t.isNotEmpty()) hs += t
                    }
                    val rows = ArrayList<List<String>>()
                    for (r in b.rows) {
                        if (rows.size >= 100 || left <= 0) break
                        val cells = ArrayList<String>()
                        for (c in r.take(4)) {
                            if (left <= 0) break
                            val t = take(c, 200)
                            if (t.isNotEmpty()) cells += t
                        }
                        if (cells.isNotEmpty()) rows += cells
                    }
                    if (hs.isEmpty()) null else Block.Table(hs, rows)
                }
                is Block.ListBlock -> {
                    val items = ArrayList<String>()
                    for (it in b.items) {
                        if (items.size >= 100 || left <= 0) break
                        val t = take(it, 400)
                        if (t.isNotEmpty()) items += t
                    }
                    if (items.isEmpty()) null else Block.ListBlock(items)
                }
            }
            if (nb != null) out += nb
        }
        val lines = ArrayList<String>()
        for (line in smallPrint) {
            if (lines.size >= LOOK_LINES || left <= 0) break
            val t = take(line)
            if (t.isNotEmpty()) lines += t
        }
        return Look(out, lines)
    }

    fun of(html: String, unsubscribe: String = ""): Look {
        if (html.isBlank()) return Look()
        val until = System.nanoTime() + MailText.SECONDS * 1_000_000_000
        val root = buildTree(html, until)
        val drafts = ArrayList<Draft>()
        walkChildren(root, drafts)
        return fold(drafts, unsubscribe)
    }

    fun encode(look: Look): String = buildJsonObject {
        put("blocks", JsonArray(look.blocks.map { b ->
            when (b) {
                is Block.Heading -> buildJsonObject { put("heading", JsonPrimitive(b.text)) }
                is Block.Para -> buildJsonObject { put("para", JsonPrimitive(b.text)) }
                is Block.Row -> buildJsonObject { put("row", buildJsonArray { add(JsonPrimitive(b.label)); add(JsonPrimitive(b.value)) }) }
                is Block.Table -> buildJsonObject {
                    put("table", buildJsonObject {
                        put("headers", buildJsonArray { b.headers.forEach { add(JsonPrimitive(it)) } })
                        put("rows", buildJsonArray { b.rows.forEach { r -> add(buildJsonArray { r.forEach { add(JsonPrimitive(it)) } }) } })
                    })
                }
                is Block.ListBlock -> buildJsonObject { put("list", buildJsonArray { b.items.forEach { add(JsonPrimitive(it)) } }) }
            }
        }))
        put("smallPrint", buildJsonArray { look.smallPrint.forEach { add(JsonPrimitive(it)) } })
    }.toString()

    private fun str(e: JsonElement?): String = if (e is JsonPrimitive && e !is JsonNull) e.content else ""

    fun decode(raw: String): Look {
        if (raw.isBlank()) return Look()
        return runCatching {
            val o = Json.parseToJsonElement(raw) as? JsonObject ?: return Look()
            val blocks = (o["blocks"] as? JsonArray)?.mapNotNull { el ->
                val b = el as? JsonObject ?: return@mapNotNull null
                when {
                    b["heading"] != null -> Block.Heading(str(b["heading"]))
                    b["para"] != null -> Block.Para(str(b["para"]))
                    b["row"] is JsonArray -> (b["row"] as JsonArray).let { r ->
                        if (r.size >= 2) Block.Row(str(r[0]), str(r[1])) else null
                    }
                    b["table"] is JsonObject -> {
                        val t = b["table"] as JsonObject
                        val headers = (t["headers"] as? JsonArray)?.map { str(it) } ?: emptyList()
                        val rows = (t["rows"] as? JsonArray)?.map { r -> (r as? JsonArray)?.map { str(it) } ?: emptyList() } ?: emptyList()
                        Block.Table(headers, rows)
                    }
                    b["list"] is JsonArray -> Block.ListBlock((b["list"] as JsonArray).map { str(it) })
                    else -> null
                }
            } ?: emptyList()
            val sp = (o["smallPrint"] as? JsonArray)?.map { str(it) } ?: emptyList()
            Look(blocks, sp)
        }.getOrDefault(Look())
    }
}
