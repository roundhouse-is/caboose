package app.caboose.docs

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory

/** A file that Caboose will not read, with the line the user sees. */
class DocFault(message: String) : Exception(message), app.caboose.net.Told

/**
 * Collects lines and stops the parser once a file has given all that is kept. What is still open, such as a paragraph or the rows
 * around a nested table, is counted as well: repeated cells in nested tables multiply, and a tiny file would fill the memory.
 */
internal class Lines(private val tick: () -> Unit, private val max: Int = DocText.MAX_CHARS) {
    val sb = StringBuilder()
    var full = false; private set
    private var held = 0L
    /** The open texts, outermost first. A file that stops inside them keeps their start. */
    var open: () -> Sequence<CharSequence> = { emptySequence() }
    class Full : SAXException("full")
    fun add(line: String) { sb.append(line).append('\n'); tick(); if (sb.length > max) stop() }

    /** Call it before making [n] characters that no line has yet, and [free] when they went into one. */
    fun hold(n: Long) {
        held += n; tick()
        if (held <= max) return
        for (t in open()) { val room = max - sb.length; if (room <= 0) break; sb.append(t, 0, minOf(room, t.length)).append(' ') }
        stop()
    }
    fun free(n: Long) { held -= n }
    private fun stop(): Nothing { full = true; sb.setLength(minOf(sb.length, max)); throw Full() }
    fun doc() = DocText.ofLines(sb.toString(), full)
}

/**
 * The parts of a zipped office file. Nothing is unpacked to disk. What comes out of the archive is counted over all its parts,
 * so a small file that unpacks to gigabytes is refused, and so is any document type declaration, which could name entities.
 */
internal class Parts(file: File) : AutoCloseable {
    private val zip = try { ZipFile(file) } catch (e: Exception) { throw DocFault(BROKEN) }
    private var left = MAX_BYTES
    private var over: DocFault? = null
    val names: List<String> get() = zip.entries().asSequence().map { it.name }.take(20_000).toList()
    fun has(name: String) = zip.getEntry(name) != null

    /** False when there is no such part. */
    fun read(name: String, h: DefaultHandler2): Boolean {
        val e = zip.getEntry(name) ?: return false
        zip.getInputStream(e).use { raw ->
            val counted = object : FilterInputStream(raw) {
                override fun read(): Int = super.read().also { if (it >= 0) spend(1) }
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) spend(it) }
            }
            // A parser may wrap what its input throws.
            try { parse(counted, h) } catch (e: Exception) { throw over ?: e }
        }
        return true
    }
    private fun spend(n: Int) { left -= n; if (left < 0) throw DocFault("This file unpacks to more than Caboose can read.").also { over = it } }
    override fun close() = zip.close()

    companion object {
        const val BROKEN = "This file is damaged and cannot be read."
        const val MAX_BYTES = 200L * 1024 * 1024

        fun parse(input: InputStream, h: DefaultHandler2) {
            val r = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
            r.contentHandler = h; r.errorHandler = h
            // Office files never have one. Without it there is no entity to expand or to fetch.
            r.setProperty("http://xml.org/sax/properties/lexical-handler", object : DefaultHandler2() {
                override fun startDTD(name: String?, publicId: String?, systemId: String?) = throw DocFaultSax(DocFault(BROKEN))
            })
            r.setEntityResolver { _, _ -> InputSource(ByteArrayInputStream(ByteArray(0))) }
            try { r.parse(InputSource(input)) } catch (e: Lines.Full) { throw e } catch (e: DocFaultSax) { throw e.fault } catch (e: SAXException) { throw DocFault(BROKEN) }
        }
    }
    private class DocFaultSax(val fault: DocFault) : SAXException(fault.message)
}

/** Word's numbering, so that "see clause 4.2" finds a clause with that number: Word keeps the pattern and not the number. */
internal class Numbering {
    class Level(var format: String = "decimal", var text: String = "", var start: Int = 1)
    val abstracts = HashMap<String, HashMap<Int, Level>>()
    val nums = HashMap<String, String>()
    private val counts = HashMap<String, IntArray>()

    fun label(num: String, level: Int): String {
        val abs = nums[num] ?: return "-"
        val levels = abstracts[abs] ?: return "-"
        val l = levels[level] ?: return "-"
        if (l.format == "bullet") return "-"
        if (l.format == "none") return ""
        val c = counts.getOrPut(abs) { IntArray(9) { -1 } }
        c[level] = if (c[level] < 0) l.start else c[level] + 1
        for (i in level + 1 until 9) c[i] = -1
        return Regex("%([1-9])").replace(l.text) { m -> val i = m.groupValues[1].toInt() - 1; val x = levels[i]; sign(if (c[i] < 0) (x?.start ?: 1).also { c[i] = it } else c[i], x?.format.orEmpty()) }
    }

    private fun sign(n: Int, format: String): String = when (format) {
        "lowerLetter" -> letters(n); "upperLetter" -> letters(n).uppercase()
        "lowerRoman" -> roman(n).lowercase(); "upperRoman" -> roman(n)
        "decimalZero" -> n.toString().padStart(2, '0')
        else -> n.toString()
    }
    private fun letters(n: Int) = if (n !in 1..780) "$n" else ('a' + (n - 1) % 26).toString().repeat((n - 1) / 26 + 1)
    private fun roman(n: Int): String {
        if (n !in 1..3999) return "$n"
        var x = n; val sb = StringBuilder()
        for ((v, s) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) while (x >= v) { sb.append(s); x -= v }
        return sb.toString()
    }
}

/** Tables as lines of cells. A table inside a cell becomes part of the cell. Everything in open rows is held in [out]. */
internal class Tables(private val out: Lines) {
    private class Row(val cells: MutableList<String> = mutableListOf(), var cell: StringBuilder? = null, var held: Long = 0)
    private val rows = ArrayDeque<Row>()
    val inCell get() = rows.lastOrNull()?.cell != null
    fun open(): Sequence<CharSequence> = rows.asSequence().flatMap { it.cells.asSequence() + listOfNotNull(it.cell) }
    private fun Row.hold(n: Long) { held += n; out.hold(n) }
    fun startRow() { rows += Row().also { it.hold(OPEN) } }
    fun startCell() { rows.lastOrNull()?.cell = StringBuilder() }
    fun put(s: String) { rows.last().run { hold(s.length + 3L); cell!!.run { if (isNotEmpty() && s.isNotBlank()) append(" / "); append(s) } } }
    fun endCell(times: Int = 1) { rows.lastOrNull()?.run { cell?.let { c ->
        val n = times.coerceIn(1, 64)
        hold((n - 1L) * c.length + n * 3L)
        val t = c.toString(); repeat(n) { cells += t }
    }; cell = null } }
    /** The finished row, or null when it went into the cell around it. */
    fun endRow(): String? {
        val r = rows.removeLastOrNull() ?: return null
        out.free(r.held)
        if (r.cells.all { it.isBlank() }) return null
        val line = r.cells.joinToString(" | ")
        if (inCell) { put(line); return null }
        return "| $line |"
    }
    companion object { /** What an open row or paragraph counts for besides its text. */ const val OPEN = 16L }
}

object DocOffice {
    /** Headings, lists, tables and notes of a Word file. Deleted text of tracked changes stays out. */
    fun docx(file: File, tick: () -> Unit = {}): DocText = Parts(file).use { zip ->
        if (!zip.has("word/document.xml")) throw DocFault(Parts.BROKEN)
        val heads = HashMap<String, Int>(); val styleNum = HashMap<String, Pair<String, Int>>(); val num = Numbering()
        zip.read("word/styles.xml", object : DefaultHandler2() {
            var id = ""; var numId = ""; var lvl = 0
            override fun startElement(u: String, n: String, q: String, a: Attributes) { when (n) {
                "style" -> { id = a.w("styleId"); numId = ""; lvl = 0 }
                "name" -> a.w("val").lowercase().let { v -> if (v == "title") heads[id] = 1 else if (v.startsWith("heading ")) v.drop(8).toIntOrNull()?.let { heads[id] = it } }
                "ilvl" -> lvl = a.w("val").toIntOrNull() ?: 0
                "numId" -> numId = a.w("val")
            } }
            override fun endElement(u: String, n: String, q: String) { if (n == "style" && numId.isNotEmpty() && numId != "0") styleNum[id] = numId to lvl }
        })
        zip.read("word/numbering.xml", object : DefaultHandler2() {
            var abs = ""; var level: Numbering.Level? = null; var nid = ""
            override fun startElement(u: String, n: String, q: String, a: Attributes) { when (n) {
                "abstractNum" -> abs = a.w("abstractNumId")
                "lvl" -> level = Numbering.Level().also { l -> a.w("ilvl").toIntOrNull()?.takeIf { it in 0..8 }?.let { num.abstracts.getOrPut(abs) { HashMap() }[it] = l } }
                "start" -> level?.start = a.w("val").toIntOrNull() ?: 1
                "numFmt" -> level?.format = a.w("val")
                "lvlText" -> level?.text = a.w("val").take(100)
                "num" -> nid = a.w("numId")
                "abstractNumId" -> num.nums[nid] = a.w("val")
            } }
            override fun endElement(u: String, n: String, q: String) { if (n == "lvl") level = null }
        })
        val out = Lines(tick)
        fun body(name: String, notes: String = "") = zip.read(name, WordBody(out, heads, styleNum, num, notes))
        try {
            body("word/document.xml")
            body("word/footnotes.xml", "Note "); body("word/endnotes.xml", "End note ")
            // A letterhead is often only here. The same one on every page is written once.
            val edges = zip.names.filter { Regex("word/(header|footer)\\d*\\.xml").matches(it) }.sorted().take(50).map { n -> Lines(tick, 50_000).also { zip.read(n, WordBody(it, heads, styleNum, num, "")) }.sb.toString().trim() }.filter { it.any(Char::isLetter) }.distinct()
            if (edges.isNotEmpty()) out.add("\nTop and bottom of the pages:\n" + edges.joinToString("\n"))
        } catch (_: Lines.Full) {}
        out.doc()
    }

    private fun Attributes.w(n: String): String { for (i in 0 until length) if (getLocalName(i) == n) return getValue(i); return "" }

    private class WordBody(val out: Lines, val heads: Map<String, Int>, val styleNum: Map<String, Pair<String, Int>>, val num: Numbering, val notes: String) : DefaultHandler2() {
        private class P(var style: String = "", var numId: String? = null, var lvl: Int = 0, val text: StringBuilder = StringBuilder())
        private val ps = ArrayDeque<P>(); private val tables = Tables(out)
        private var take = false; private var skip = 0; private var note = ""
        init { out.open = { tables.open() + ps.asSequence().map { it.text } } }
        private fun say(t: String) { ps.lastOrNull()?.run { out.hold(t.length.toLong()); text.append(t) } }
        override fun startElement(u: String, n: String, q: String, a: Attributes) {
            // The same text again for old programs.
            if (skip > 0 || n == "Fallback") { skip++; return }
            val p = ps.lastOrNull()
            when (n) {
                "p" -> if (u.contains("wordprocessingml")) { out.hold(Tables.OPEN); ps += P() }
                "pStyle" -> p?.style = a.w("val")
                "ilvl" -> p?.lvl = a.w("val").toIntOrNull()?.coerceIn(0, 8) ?: 0
                "numId" -> p?.numId = a.w("val")
                "t" -> take = true
                "tab" -> if (a.length == 0) say(" ")
                "br", "cr" -> if (a.w("type") != "page") say("\n")
                "noBreakHyphen" -> say("-")
                "footnoteReference" -> say(" [note ${a.w("id")}]")
                "endnoteReference" -> say(" [end note ${a.w("id")}]")
                "footnote", "endnote" -> { note = if (a.w("type").isNotEmpty()) "" else notes + a.w("id") + ": " }
                "tr" -> tables.startRow()
                "tc" -> tables.startCell()
            }
        }
        override fun characters(c: CharArray, s: Int, l: Int) { if (take && skip == 0) say(String(c, s, l)) }
        override fun endElement(u: String, n: String, q: String) {
            if (skip > 0) { skip--; return }
            when (n) {
                "t" -> take = false
                "p" -> if (u.contains("wordprocessingml")) ps.removeLastOrNull()?.let { out.free(Tables.OPEN + it.text.length); line(it) }
                "tc" -> tables.endCell()
                "tr" -> tables.endRow()?.let(out::add)
                "tbl" -> if (!tables.inCell) out.add("")
            }
        }
        private fun line(p: P) {
            val text = p.text.toString().trim()
            // A text box sits inside the paragraph it hangs on.
            if (text.isEmpty()) return
            val (id, lvl) = p.numId?.let { it to p.lvl } ?: styleNum[p.style] ?: ("0" to 0)
            val label = if (id == "0") "" else num.label(id, lvl).let { if (it.isEmpty()) "" else "$it " }
            if (tables.inCell) { tables.put(label + text.replace('\n', ' ')); return }
            val h = heads[p.style]
            out.add(if (h != null) "\n" + "#".repeat(h.coerceIn(1, 6)) + " " + label + text else if (id != "0") "  ".repeat(lvl) + label + text else note + text + "\n")
            note = ""
        }
    }

    /** OpenDocument text, as LibreOffice writes it. */
    fun odt(file: File, tick: () -> Unit = {}): DocText = Parts(file).use { zip ->
        val out = Lines(tick)
        val h = object : DefaultHandler2() {
            private val tables = Tables(out); private val ps = ArrayDeque<StringBuilder>(); private var skip = 0; private var list = 0; private var item = false; private var repeat = 1
            init { out.open = { tables.open() + ps.asSequence() } }
            private fun say(t: String) { ps.lastOrNull()?.run { out.hold(t.length.toLong()); append(t) } }
            override fun startElement(u: String, n: String, q: String, a: Attributes) {
                if (skip > 0 || n == "tracked-changes" || n == "annotation" || n == "encryption-data") { skip++; return }
                when (n) {
                    "p", "h" -> { out.hold(Tables.OPEN); ps += StringBuilder(); if (n == "h") say("\n" + "#".repeat((a.w("outline-level").toIntOrNull() ?: 1).coerceIn(1, 6)) + " ") }
                    "s" -> say(" ".repeat((a.w("c").toIntOrNull() ?: 1).coerceIn(1, 100)))
                    "tab" -> say(" ")
                    "line-break" -> say("\n")
                    "note" -> say(" [note ")
                    "list" -> list++
                    "list-item" -> item = true
                    "table-row" -> tables.startRow()
                    "table-cell" -> { repeat = a.w("number-columns-repeated").toIntOrNull() ?: 1; tables.startCell() }
                }
            }
            override fun characters(c: CharArray, s: Int, l: Int) { if (skip == 0) say(String(c, s, l)) }
            override fun endElement(u: String, n: String, q: String) {
                if (skip > 0) { skip--; return }
                when (n) {
                    "p", "h" -> { val t = ps.removeLastOrNull()?.also { out.free(Tables.OPEN + it.length) }?.toString().orEmpty()
                        if (t.isBlank()) return
                        if (ps.isNotEmpty()) say(t.trim()) else if (tables.inCell) tables.put(t.trim().replace('\n', ' ')) else if (list > 0) { out.add("  ".repeat((list - 1).coerceIn(0, 20)) + (if (item) "- " else "  ") + t.trim()); item = false } else out.add(t + if (n == "p") "\n" else "") }
                    "note" -> say("]")
                    "list" -> list--
                    "table-cell" -> tables.endCell(repeat)
                    "table-row" -> tables.endRow()?.let(out::add)
                    "table" -> if (!tables.inCell) out.add("")
                }
            }
        }
        try { if (!zip.read("content.xml", h)) throw DocFault(Parts.BROKEN) } catch (_: Lines.Full) {} catch (e: DocFault) {
            // With a password every part is scrambled, and the manifest says so.
            var locked = false
            runCatching { zip.read("META-INF/manifest.xml", object : DefaultHandler2() { override fun startElement(u: String, n: String, q: String, a: Attributes) { if (n == "encryption-data") locked = true } }) }
            throw if (locked) DocFault(LOCKED) else e
        }
        out.doc()
    }

    /** Every sheet, row by row with the row's number. Formulas give the result that was saved, and dates are written as dates. */
    fun xlsx(file: File, tick: () -> Unit = {}): DocText = Parts(file).use { zip ->
        val sheets = mutableListOf<Pair<String, String>>(); val rels = HashMap<String, String>(); var from1904 = false
        val known = zip.read("xl/workbook.xml", object : DefaultHandler2() {
            override fun startElement(u: String, n: String, q: String, a: Attributes) {
                if (n == "sheet" && a.w("state") != "veryHidden") { var rid = ""; for (i in 0 until a.length) if (a.getLocalName(i) == "id") rid = a.getValue(i); sheets += a.w("name") to rid }
                if (n == "workbookPr") from1904 = a.w("date1904") in setOf("1", "true")
            }
        })
        if (!known) throw DocFault(Parts.BROKEN)
        zip.read("xl/_rels/workbook.xml.rels", object : DefaultHandler2() { override fun startElement(u: String, n: String, q: String, a: Attributes) { if (n == "Relationship") rels[a.w("Id")] = a.w("Target") } })
        val strings = ArrayList<String>(); var held = 0L
        zip.read("xl/sharedStrings.xml", object : DefaultHandler2() {
            val sb = StringBuilder(); var take = false; var phonetic = 0
            override fun startElement(u: String, n: String, q: String, a: Attributes) { when (n) { "si" -> sb.clear(); "rPh" -> phonetic++; "t" -> take = phonetic == 0 } }
            override fun characters(c: CharArray, s: Int, l: Int) { if (take && sb.length < CELL) sb.append(c, s, l) }
            override fun endElement(u: String, n: String, q: String) { when (n) { "t" -> take = false; "rPh" -> phonetic--
                "si" -> { tick(); held += sb.length + 40; if (held > 4L * DocText.MAX_CHARS) throw DocFault("This table is too large to read on the phone."); strings += sb.toString() } } }
        })
        val custom = HashMap<Int, String>(); val dated = ArrayList<Boolean>()
        zip.read("xl/styles.xml", object : DefaultHandler2() {
            var cells = false
            override fun startElement(u: String, n: String, q: String, a: Attributes) { when (n) {
                "numFmt" -> a.w("numFmtId").toIntOrNull()?.let { custom[it] = a.w("formatCode") }
                "cellXfs" -> cells = true
                "xf" -> if (cells && dated.size < 100_000) { val f = a.w("numFmtId").toIntOrNull() ?: 0; dated += f in 14..17 || f == 22 || custom[f]?.let { c -> c.replace(Regex("\"[^\"]*\"|\\[[^\\]]*]|\\\\."), "").any { it in "yYdD" } } == true }
            } }
            override fun endElement(u: String, n: String, q: String) { if (n == "cellXfs") cells = false }
        })
        val out = Lines(tick)
        try {
            for ((name, rid) in sheets) {
                val target = rels[rid] ?: continue
                out.add("\n# Sheet: $name")
                zip.read(if (target.startsWith("/")) target.drop(1) else "xl/$target", object : DefaultHandler2() {
                    val cells = mutableListOf<String>(); var row = 0; var type = ""; var style = 0; var col = 0; val v = StringBuilder(); var take = false; var held = 0L
                    init { out.open = { cells.asSequence() } }
                    override fun startElement(u: String, n: String, q: String, a: Attributes) { when (n) {
                        "row" -> { row = a.w("r").toIntOrNull() ?: (row + 1); cells.clear() }
                        "c" -> { type = a.w("t"); style = a.w("s").toIntOrNull() ?: 0; v.clear(); col = column(a.w("r")) ?: cells.size }
                        "v", "t" -> take = true
                    } }
                    override fun characters(c: CharArray, s: Int, l: Int) { if (take && v.length < CELL) v.append(c, s, l) }
                    override fun endElement(u: String, n: String, q: String) { when (n) {
                        "v", "t" -> take = false
                        "c" -> if (v.isNotEmpty() && col < 512) { while (cells.size < col) cells += ""; val t = value(v.toString()); held += t.length + 3; out.hold(t.length + 3L); cells += t.replace('\n', ' ') }
                        "row" -> { out.free(held); held = 0; if (cells.any { it.isNotBlank() }) out.add("$row: " + cells.joinToString(" | ")) }
                    } }
                    private fun value(s: String): String = when (type) {
                        "s" -> s.toIntOrNull()?.let(strings::getOrNull).orEmpty()
                        "b" -> if (s == "1") "true" else "false"
                        "", "n" -> if (dated.getOrNull(style) == true) date(s, from1904) else number(s)
                        else -> s
                    }
                })
            }
        } catch (_: Lines.Full) {}
        out.doc()
    }

    /** More than a cell may hold in Excel, 32,767 characters. */
    private const val CELL = 40_000

    /** "C7" is column 2. */
    private fun column(ref: String): Int? = ref.takeWhile { it in 'A'..'Z' }.takeIf { it.length in 1..3 }?.fold(0) { n, c -> n * 26 + (c - 'A' + 1) }?.minus(1)
    /** 0.1 + 0.2 is saved with all its digits. */
    private fun number(s: String): String = s.toDoubleOrNull()?.takeIf { s.length > 15 && 'E' !in s }?.let { java.math.BigDecimal(it).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString() } ?: s
    private fun date(s: String, from1904: Boolean): String {
        val d = s.toDoubleOrNull()?.takeIf { it in 1.0..2_958_465.0 } ?: return s
        val day = (if (from1904) LocalDate.of(1904, 1, 1) else LocalDate.of(1899, 12, 30)).plusDays(d.toLong())
        val min = Math.round((d - Math.floor(d)) * 1440).toInt()
        return if (min in 1..1439) "$day %02d:%02d".format(min / 60, min % 60) else "$day"
    }

    const val LOCKED = "This file has a password. Save a copy without it and attach that."

    /** Rich text: its words, paragraphs and table cells. */
    fun rtf(s: String, tick: () -> Unit = {}): DocText {
        if (!s.startsWith("{\\rtf")) throw DocFault(Parts.BROKEN)
        class G(var skip: Boolean, var uc: Int)
        val out = Lines(tick); val line = StringBuilder(); val stack = ArrayDeque<G>(); var g = G(false, 1); var cs: Charset = charset("windows-1252"); var eat = 0
        val bytes = java.io.ByteArrayOutputStream()
        val drop = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "themedata", "colorschememapping", "latentstyles", "datastore", "listtable", "listoverridetable", "rsidtbl", "generator", "fldinst", "xmlnstbl", "bkmkstart", "bkmkend", "header", "footer", "headerl", "headerr", "headerf", "footerl", "footerr", "footerf")
        fun flush() { if (bytes.size() > 0) { line.append(String(bytes.toByteArray(), cs)); bytes.reset() } }
        fun put(c: String) { if (g.skip) return; if (eat > 0) { eat--; return }; flush(); line.append(c) }
        fun end() { flush(); out.add(line.toString().trim()); line.clear() }
        var i = 0
        try {
            while (i < s.length) when (val c = s[i]) {
                '{' -> { stack += g; g = G(g.skip, g.uc); eat = 0; i++; if (stack.size > 2_000) throw DocFault(Parts.BROKEN) }
                '}' -> { flush(); g = stack.removeLastOrNull() ?: g; eat = 0; i++ }
                '\r', '\n' -> i++
                '\\' -> {
                    val n = s.getOrNull(i + 1) ?: break
                    if (n == '\'') { val b = s.substring(i + 2, minOf(i + 4, s.length)).toIntOrNull(16); i += 4; if (eat > 0) eat-- else if (b != null && !g.skip) bytes.write(b) }
                    else if (!n.isLetter()) { i += 2; when (n) { '*' -> g.skip = true; '~' -> put(" "); '_' -> put("-"); '\\', '{', '}' -> put(n.toString()); '\n', '\r' -> if (!g.skip) end() } }
                    else {
                        var j = i + 1; while (j < s.length && s[j] in 'a'..'z' || j < s.length && s[j] in 'A'..'Z') j++
                        val word = s.substring(i + 1, j); val at = j; if (s.getOrNull(j) == '-') j++; while (j < s.length && s[j] in '0'..'9' && j - at < 11) j++
                        val arg = s.substring(at, j).toIntOrNull(); if (s.getOrNull(j) == ' ') j++; i = j
                        when (word) {
                            in drop -> g.skip = true
                            "ansicpg" -> cs = runCatching { Charset.forName("windows-$arg") }.getOrDefault(cs)
                            "uc" -> g.uc = (arg ?: 1).coerceIn(0, 8)
                            "u" -> if (arg != null && !g.skip) { eat = 0; put(((if (arg < 0) arg + 65_536 else arg) and 0xffff).toChar().toString()); eat = g.uc }
                            "par", "line", "row", "sect", "page" -> if (!g.skip) end()
                            "tab" -> put(" "); "cell", "nestcell" -> if (!g.skip) { flush(); line.append(" | ") }
                            "emdash", "endash" -> put("-"); "lquote", "rquote" -> put("'"); "ldblquote", "rdblquote" -> put("\""); "bullet" -> put("- ")
                            "bin" -> i = minOf(s.length.toLong(), i.toLong() + (arg ?: 0).coerceAtLeast(0)).toInt()
                        }
                    }
                }
                else -> { put(c.toString()); i++ }
            }
            end()
        } catch (_: Lines.Full) {}
        return out.doc()
    }

    /** Text in whatever encoding it was saved: marked, else UTF-8, else the one older Windows programs used. */
    fun decode(b: ByteArray): String {
        fun at(i: Int) = b.getOrNull(i)?.toInt()?.and(0xff) ?: -1
        return when {
            at(0) == 0xef && at(1) == 0xbb && at(2) == 0xbf -> String(b, 3, b.size - 3)
            at(0) == 0xff && at(1) == 0xfe -> String(b, Charsets.UTF_16LE).drop(1)
            at(0) == 0xfe && at(1) == 0xff -> String(b, Charsets.UTF_16BE).drop(1)
            else -> runCatching { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString() }.getOrElse { String(b, charset("windows-1252")) }
        }
    }
}
