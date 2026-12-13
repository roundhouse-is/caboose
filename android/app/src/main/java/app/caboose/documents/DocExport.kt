package app.caboose.documents

import app.caboose.agent.ChartData
import app.caboose.agent.ChartNumbers
import app.caboose.share.ChatText
import app.caboose.ui.Block
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline
import java.text.DecimalFormatSymbols
import java.util.Locale

/** What a document can become outside the app. [line] says what it is good for. */
enum class DocForm(val label: String, val line: String, val mime: String, val ext: String) {
    Pdf("PDF", "To read, print or send", "application/pdf", "pdf"),
    Table("Table", "For Excel and other spreadsheets (CSV)", "text/csv", "csv"),
    Web("Web page", "Opens in any browser, and in Word", "text/html", "html"),
    Markdown("Markdown", "Keeps headings and tables for other apps", "text/markdown", "md"),
    Text("Plain text", "Only the words", "text/plain", "txt");

    companion object {
        fun of(kind: String) = when (kind) { DocKind.CSV -> listOf(Pdf, Table, Web); DocKind.TEXT -> listOf(Pdf, Text, Web); DocKind.WEB -> listOf(Pdf, Web, Text); else -> listOf(Pdf, Web, Markdown, Text) }
    }
}

/**
 * A document as a file. It holds the words, pictures and links of the document and nothing of the chat, the model, the server or the
 * phone. A picture that was not loaded from the web leaves as a link, so it does not load by itself for the next reader either.
 */
internal object DocExport {
    /** The title where the text does not begin with one. */
    fun title(name: String, kind: String, blocks: List<Block>): String? = name.takeIf { kind != DocKind.MARKDOWN || (blocks.firstOrNull() as? Block.Heading)?.level != 1 }

    private val FENCE = Regex("^\\s*```")
    private val IMAGE = Regex("!\\[([^\\]]*)]\\(\\s*<?([^\\s<>)]+)>?[^)]*\\)")
    private val CODE = Regex("`[^`]+`")

    /** As it was written, with charts as tables: no other app knows the block. One file holds no pictures, so their captions stand there. */
    fun markdown(name: String, text: String): String {
        val lines = text.replace("\r", "").split("\n"); val out = mutableListOf<String>(); var i = 0
        while (i < lines.size) {
            val l = lines[i]
            if (FENCE.containsMatchIn(l)) {
                val end = (i + 1..lines.lastIndex).firstOrNull { FENCE.containsMatchIn(lines[it]) } ?: lines.size
                val chart = DocCharts.of(l.trim().trimStart('`').trim(), lines.subList(i + 1, end).joinToString("\n"))
                if (chart != null) out += ChartData.markdown(chart) else out += lines.subList(i, minOf(end + 1, lines.size))
                i = end + 1; continue
            }
            val code = CODE.findAll(l).map { it.range }.toList()
            out += IMAGE.replace(l) { m ->
                val (alt, src) = m.destructured
                when { code.any { m.range.first in it } -> m.value; src.startsWith("http") -> "[${alt.ifBlank { "Picture" }}]($src)"; alt.isBlank() -> ""; else -> "*${alt.trim()}*" }
            }
            i++
        }
        val body = out.joinToString("\n").trim()
        return (title(name, DocKind.MARKDOWN, parseBlocks(body))?.let { "# ${it.replace('\n', ' ')}\n\n" } ?: "") + body + "\n"
    }

    fun text(name: String, kind: String, text: String): String = if (kind == DocKind.TEXT) text.trimEnd() + "\n" else if (kind == DocKind.WEB) DocWeb.words(text) + "\n" else ChatText.plain(markdown(name, text)) + "\n"

    // ----- a table -----

    private val PLAIN = Regex("^[-+]?[\\d.,]*\\d$")
    private val FORMULA = Regex("^\\s*[=+\\-@\\t\\r]")

    /**
     * As Excel writes it in the country of the phone. [comma] is whether 1,5 is written there: then cells are divided by semicolons.
     * A cell that a spreadsheet would run as a formula gets a mark in front, since the text may come from a web page.
     */
    fun csv(text: String, comma: Boolean = DecimalFormatSymbols.getInstance(Locale.getDefault()).decimalSeparator == ','): String {
        val rows = Csv.parse(text); val sep = if (comma) ';' else ','
        val width = rows.firstOrNull()?.size ?: 0
        val numbers = (0 until width).map { c -> ChartNumbers.column(rows.drop(1).map { it[c] }).values }
        // Excel takes a file for UTF-8 only with this sign at its start.
        return "\uFEFF" + rows.mapIndexed { r, row -> row.mapIndexed { c, cell -> cell(if (r == 0) cell else number(cell, numbers[c][r - 1], comma), sep) }.joinToString(sep.toString()) }.joinToString("") { it + "\r\n" }
    }
    /** [cell] with the sign for decimals that is usual on this phone. One that is no plain number, or has no such sign, stays as it is. */
    private fun number(cell: String, value: Double?, comma: Boolean): String {
        if (value == null || !PLAIN.matches(cell) || cell.none { it == '.' || it == ',' }) return cell
        val t = listOf(cell.replace(",", ""), cell.replace(".", "").replace(',', '.')).firstOrNull { it.toDoubleOrNull() == value } ?: return cell
        return if (comma) t.replace('.', ',') else t
    }
    private fun cell(s: String, sep: Char): String {
        val safe = if (FORMULA.containsMatchIn(s) && !PLAIN.matches(s)) "'$s" else s
        return if (safe.any { it == sep || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    /** The words of a run of inline text, without marks. */
    fun words(s: String) = parseInline(s).joinToString("") { it.text }
}
