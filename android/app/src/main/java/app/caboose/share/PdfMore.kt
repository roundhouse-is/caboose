package app.caboose.share

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/** A heading and where it stands: its page from 0 and the points from the foot of it. */
/** A JPEG of [w] by [h] points that is a page of its own. [title] makes it a place in the outline. */
internal class PdfSheet(val jpeg: File, val w: Int, val h: Int, val title: String = "")
internal data class PdfHead(val title: String, val level: Int, val page: Int, val up: Float)
/** A place that opens [url], in points from the lower left corner of its page. */
internal data class PdfLink(val page: Int, val left: Float, val low: Float, val right: Float, val up: Float, val url: String)

/**
 * Adds what Android's PdfDocument cannot write: the headings as the outline that a reader jumps through, links that open, and the title.
 * It is put behind the file as an update, which the format provides for, so nothing that was drawn is touched.
 */
internal object PdfMore {
    private val REF = Regex("(\\d+)\\s+\\d+\\s+R")

    /** Returns [pdf] as it is when it does not look as expected: a file without an outline is better than none. One without the pages [more] is not. */
    fun add(pdf: ByteArray, title: String, heads: List<PdfHead>, links: List<PdfLink>, more: List<PdfSheet> = emptyList()): ByteArray =
        runCatching { Update(pdf).write(title, heads, links, more) }.getOrElse { if (more.isEmpty()) pdf else throw it }

    private class Update(private val pdf: ByteArray) {
        // One character for each byte, so a place in the text is a place in the file.
        private val s = String(pdf, Charsets.ISO_8859_1)
        private val table = s.lastIndexOf("startxref").let { at -> require(at >= 0); Regex("\\d+").find(s, at)!!.value.toInt() }
        private val trailer = s.substring(s.indexOf("trailer", table).also { require(it >= 0) }, s.lastIndexOf("startxref"))
        private val places = HashMap<Int, Int>()
        private val out = ByteArrayOutputStream(); private val added = sortedMapOf<Int, Int>()
        private var next = field(trailer, "Size")!!.toInt()

        init {
            require(s.startsWith("xref", table)); var at = table + 4
            while (true) {
                val m = Regex("\\s*(\\d+)\\s+(\\d+)\\s*\\n").matchAt(s, at) ?: break
                val from = m.groupValues[1].toInt(); val n = m.groupValues[2].toInt(); at = m.range.last + 1
                repeat(n) { i -> if (s[at + 17] == 'n') places[from + i] = s.substring(at, at + 10).toInt(); at += 20 }
            }
        }

        private fun field(dict: String, name: String) = Regex("/$name\\s+(\\d+)").find(dict)?.groupValues?.get(1)
        private fun dict(n: Int): String { val at = places.getValue(n); val a = s.indexOf("<<", at); val b = s.indexOf("endobj", at); return s.substring(a, b).trim().also { require(it.startsWith("<<") && it.endsWith(">>") && "stream" !in it) } }
        private fun pages(n: Int, d: String = dict(n)): List<Int> =
            if ("/Kids" in d) REF.findAll(d.substringAfter("/Kids").substringBefore(']')).flatMap { pages(it.groupValues[1].toInt()) }.toList() else listOf(n)
        private fun with(d: String, more: String) = d.removeSuffix(">>") + "\n" + more + ">>"
        private fun put(n: Int, body: String) { added[n] = pdf.size + out.size(); out.write("$n 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1)) }
        private fun words(t: String) = "<FEFF" + t.map { String.format(Locale.ROOT, "%04X", it.code) }.joinToString("") + ">"
        private fun n(v: Float) = String.format(Locale.ROOT, "%.1f", v)
        private fun address(u: String) = u.toByteArray().joinToString("") { b -> val c = b.toInt() and 255; if (c <= 32 || c >= 127 || c.toChar() in "()\\<>") String.format(Locale.ROOT, "%%%02X", c) else c.toChar().toString() }

        private fun put(n: Int, dict: String, b: ByteArray) { added[n] = pdf.size + out.size(); out.write("$n 0 obj\n<<$dict /Length ${b.size}>>\nstream\n".toByteArray(Charsets.ISO_8859_1)); out.write(b); out.write("\nendstream\nendobj\n".toByteArray()) }

        /** Puts a new root over the pages of the file and the pictures. Gives its number and those of the new pages. */
        private fun sheets(old: Int, count: Int, l: List<PdfSheet>): Pair<Int, List<Int>> {
            val top = next++
            val ids = l.map { s ->
                val b = s.jpeg.readBytes(); val (w, h, colors) = requireNotNull(PicturePdf.size(b)) { "no JPEG" }; val page = next++; val draw = next++; val picture = next++
                put(page, "<</Type /Page /Parent $top 0 R /MediaBox [0 0 ${s.w} ${s.h}] /Resources <</XObject <</P $picture 0 R>>>> /Contents $draw 0 R>>")
                put(draw, "", "q ${s.w} 0 0 ${s.h} 0 0 cm /P Do Q".toByteArray())
                put(picture, "/Type /XObject /Subtype /Image /Width $w /Height $h /ColorSpace /${if (colors == 1) "DeviceGray" else "DeviceRGB"} /BitsPerComponent 8 /Filter /DCTDecode", b); page
            }
            put(old, with(dict(old), "/Parent $top 0 R"))
            put(top, "<</Type /Pages /Count ${count + ids.size} /Kids [$old 0 R ${ids.joinToString(" ") { "$it 0 R" }}]>>")
            return top to ids
        }

        fun write(title: String, first: List<PdfHead>, links: List<PdfLink>, sheets: List<PdfSheet>): ByteArray {
            out.write('\n'.code)
            val root = field(trailer, "Root")!!.toInt(); var catalog = dict(root); val tree = field(catalog, "Pages")!!.toInt(); var pages = pages(tree); val drawn = pages.size
            if (sheets.isNotEmpty()) sheets(tree, drawn, sheets).let { (top, ids) -> catalog = catalog.replace(Regex("/Pages\\s+$tree\\s+0\\s+R"), "/Pages $top 0 R"); pages = pages + ids }
            val heads = first + sheets.mapIndexedNotNull { i, s -> if (s.title.isEmpty()) null else PdfHead(s.title, 2, drawn + i, s.h.toFloat()) }
            links.groupBy { it.page }.forEach { (p, l) ->
                val page = pages[p]; val d = dict(page); require("/Annots" !in d)
                put(page, with(d, "/Annots [" + l.joinToString(" ") { "<</Type /Annot /Subtype /Link /Border [0 0 0] /Rect [${n(it.left)} ${n(it.low)} ${n(it.right)} ${n(it.up)}] /A <</S /URI /URI (${address(it.url)})>>>>" } + "]"))
            }
            var more = "/ViewerPreferences <</DisplayDocTitle true>>"
            if (heads.isNotEmpty()) {
                val top = next++; val ids = heads.map { next++ }
                // The nearest heading before it that stands higher, or the outline itself.
                val parent = heads.indices.map { i -> (i - 1 downTo 0).firstOrNull { heads[it].level < heads[i].level } ?: -1 }
                val under = heads.indices.groupBy { parent[it] }
                fun count(i: Int): Int = under[i].orEmpty().sumOf { 1 + count(it) }
                heads.forEachIndexed { i, h ->
                    val beside = under.getValue(parent[i]); val k = beside.indexOf(i)
                    put(ids[i], "<</Title ${words(h.title)} /Parent ${if (parent[i] < 0) top else ids[parent[i]]} 0 R /Dest [${pages[h.page]} 0 R /XYZ 0 ${n(h.up)} 0]" +
                        (if (k > 0) " /Prev ${ids[beside[k - 1]]} 0 R" else "") + (if (k < beside.lastIndex) " /Next ${ids[beside[k + 1]]} 0 R" else "") +
                        (under[i]?.let { " /First ${ids[it.first()]} 0 R /Last ${ids[it.last()]} 0 R /Count ${count(i)}" } ?: "") + ">>")
                }
                under.getValue(-1).let { put(top, "<</Type /Outlines /First ${ids[it.first()]} 0 R /Last ${ids[it.last()]} 0 R /Count ${heads.size}>>") }
                more += " /Outlines $top 0 R"
            }
            put(root, with(catalog, more))
            // Nothing but the title: when and with what it was made is nobody's business.
            val info = next++; put(info, "<</Title ${words(title)}>>")
            val start = pdf.size + out.size()
            out.write(("xref\n" + added.entries.joinToString("") { (n, at) -> "$n 1\n" + String.format(Locale.ROOT, "%010d 00000 n \n", at) } + "trailer\n<</Size $next /Root $root 0 R /Info $info 0 R /Prev $table>>\nstartxref\n$start\n%%EOF\n").toByteArray())
            return pdf + out.toByteArray()
        }
    }
}
