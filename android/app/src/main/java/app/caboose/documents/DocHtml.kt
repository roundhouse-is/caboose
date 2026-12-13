package app.caboose.documents

import app.caboose.agent.UiShow
import app.caboose.share.ChartPaper
import app.caboose.share.ChatText
import app.caboose.share.Drawing
import app.caboose.share.Ink
import app.caboose.share.Mark
import app.caboose.ui.Block
import app.caboose.ui.numeric
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline
import java.util.Locale

/** A document as one web page: headings as headings, tables as tables, its pictures inside, no script, and a rule that nothing is loaded. */
internal object DocHtml {
    private const val STYLE = """
:root{color-scheme:light dark;--text:#141412;--soft:#57574e;--rule:#c8c5b9;--ground:#f2f0e9;--red:#c42d17;--bg:#fff}
@media(prefers-color-scheme:dark){:root{--text:#f2f0e9;--soft:#b9b7a9;--rule:#57574e;--ground:#2a2a27;--red:#ff7a63;--bg:#1a1a18}}
body{font:1.125rem/1.55 system-ui,sans-serif;color:var(--text);background:var(--bg);max-width:44rem;margin:2rem auto;padding:0 1rem;overflow-wrap:break-word}
h1{font-size:1.9rem;line-height:1.2}h2{font-size:1.45rem;line-height:1.25;margin-top:2rem}h3,h4,h5,h6{font-size:1.15rem}
a{color:inherit}img,svg{max-width:100%;height:auto}figure{margin:1.5rem 0}figcaption,.note{color:var(--soft);font-size:1rem}
.wide{overflow-x:auto}table{border-collapse:collapse}th,td{text-align:start;vertical-align:top;padding:.45rem .9rem .45rem 0;border-bottom:1px solid var(--rule)}th{border-bottom:2px solid var(--text)}.end{text-align:end}
pre,code{font-family:ui-monospace,monospace;background:var(--ground)}code{font-size:.95em;padding:0 .2em}pre{font-size:1rem;padding:.8rem;white-space:pre-wrap}
blockquote{margin:1rem 0;padding-inline-start:1rem;border-inline-start:3px solid var(--rule);color:var(--soft)}
ul.box{list-style:none;padding-inline-start:.2rem}hr{border:0;border-top:1px solid var(--rule)}
@media print{body{font-size:12pt;max-width:none;margin:0}h1,h2,h3,h4{break-after:avoid}tr,figure{break-inside:avoid}thead{display:table-header-group}.wide{overflow:visible}}
"""

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun inline(s: String): String = parseInline(s).joinToString("") { r ->
        var t = esc(r.text).replace("\n", "<br>")
        if (r.code) t = "<code>$t</code>"; if (r.bold) t = "<strong>$t</strong>"; if (r.italic) t = "<em>$t</em>"
        if (r.url != null) "<a href=\"${esc(r.url)}\" rel=\"noreferrer\">$t</a>" else t
    }

    /** [picture] gives the address of a picture of the chat with its bytes in it, null when it is gone. [measure] as in [ChartPaper]. */
    fun page(name: String, kind: String, text: String, measure: (String, Float, Boolean) -> Float, picture: (String) -> String?): String {
        val body = StringBuilder()
        when (kind) {
            DocKind.CSV -> { body.append("<h1 dir=\"auto\">${esc(name)}</h1>\n"); Csv.parse(text).let { if (it.isNotEmpty()) body.append(table(it.first().map(::esc), it.drop(1).map { r -> r.map { c -> esc(c).replace("\n", "<br>") } }, numeric(it.drop(1)))) } }
            DocKind.TEXT -> body.append("<h1 dir=\"auto\">${esc(name)}</h1>\n<pre dir=\"auto\">${esc(text)}</pre>\n")
            else -> { val blocks = parseBlocks(text); DocExport.title(name, kind, blocks)?.let { body.append("<h1 dir=\"auto\">${esc(it)}</h1>\n") }; blocks(blocks, body, measure, picture) }
        }
        return "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'\"><meta name=\"referrer\" content=\"no-referrer\">\n" +
            "<title>${esc(name)}</title>\n<style>$STYLE</style></head>\n<body>\n$body</body></html>\n"
    }

    private fun table(cols: List<String>, rows: List<List<String>>, end: Set<Int>): String {
        fun at(i: Int) = if (i in end) " class=\"end\"" else ""
        return "<div class=\"wide\"><table><thead><tr>" + cols.mapIndexed { i, c -> "<th scope=\"col\" dir=\"auto\"${at(i)}>$c</th>" }.joinToString("") + "</tr></thead>\n<tbody>" +
            rows.joinToString("\n") { r -> "<tr>" + r.mapIndexed { i, c -> "<td dir=\"auto\"${at(i)}>$c</td>" }.joinToString("") + "</tr>" } + "</tbody></table></div>\n"
    }

    private fun blocks(all: List<Block>, out: StringBuilder, measure: (String, Float, Boolean) -> Float, picture: (String) -> String?) {
        val lists = ArrayDeque<String>()
        fun close(to: Int) { while (lists.size > to) out.append("</li></${lists.removeLast()}>\n") }
        for (b in all) {
            if (b !is Block.Bullet) close(0)
            when (b) {
                is Block.Heading -> out.append("<h${b.level} dir=\"auto\">${inline(b.text)}</h${b.level}>\n")
                is Block.Para -> out.append("<p dir=\"auto\">${inline(b.text)}</p>\n")
                is Block.Quote -> out.append("<blockquote dir=\"auto\">${inline(b.text)}</blockquote>\n")
                is Block.Note -> out.append("<p class=\"note\" dir=\"auto\">${esc(b.mark)} ${inline(b.text)}</p>\n")
                is Block.Table -> out.append(table(b.cols.map(::inline), b.rows.map { r -> r.map(::inline) }, b.end))
                is Block.Bullet -> {
                    val tag = if (b.ticked == null && b.marker.first().isDigit()) "ol" else "ul"
                    close(b.depth + 1)
                    if (lists.size == b.depth + 1 && lists.last() != tag) close(b.depth)
                    if (lists.size == b.depth + 1) out.append("</li>\n")
                    while (lists.size <= b.depth) { lists += tag; out.append(if (tag == "ol") "<ol start=\"${b.marker.trimEnd('.')}\">" else if (b.ticked != null) "<ul class=\"box\">" else "<ul>"); if (lists.size <= b.depth) out.append("<li>") }
                    out.append("<li dir=\"auto\">").append(when (b.ticked) { null -> ""; true -> "<input type=\"checkbox\" checked disabled aria-label=\"Done\"> "; false -> "<input type=\"checkbox\" disabled aria-label=\"Open\"> " }).append(inline(b.text))
                }
                is Block.Code -> { val c = DocCharts.of(b.lang, b.text); out.append(if (c != null) "<figure>${svg(ChartPaper.of(c, 360f, measure), UiShow.summary(c))}</figure>\n" else "<pre>${esc(b.text)}</pre>\n") }
                is Block.Picture -> if (b.src.startsWith("http")) out.append("<p dir=\"auto\">${inline("[${b.alt.ifBlank { "Picture" }}](${b.src})")}</p>\n") else {
                    val src = picture(b.src.removePrefix("picture:"))
                    if (src != null) out.append("<figure><img src=\"$src\" alt=\"${esc(b.alt)}\">").append(if (b.alt.isBlank()) "" else "<figcaption dir=\"auto\">${esc(b.alt)}</figcaption>").append("</figure>\n")
                    else if (b.alt.isNotBlank()) out.append("<p class=\"note\" dir=\"auto\">${esc(b.alt)}</p>\n")
                }
                Block.Rule -> out.append("<hr>\n")
            }
        }
        close(0)
    }

    private fun svg(d: Drawing, said: String): String {
        fun n(v: Float) = String.format(Locale.ROOT, "%.1f", v)
        fun ink(i: Ink) = "var(--" + when (i) { Ink.Red -> "red"; Ink.Text -> "text"; Ink.Soft -> "soft"; Ink.Rule -> "rule"; Ink.Ground -> "ground" } + ")"
        fun fill(i: Ink, hollow: Boolean) = if (hollow) "fill=\"none\" stroke=\"${ink(i)}\" stroke-width=\"1.2\"" else "fill=\"${ink(i)}\""
        return "<svg viewBox=\"0 0 ${n(d.w)} ${n(d.h)}\" width=\"${n(d.w * 1.6f)}\" role=\"img\" aria-label=\"${esc(said)}\" font-family=\"system-ui,sans-serif\">" + d.marks.joinToString("") { m ->
            when (m) {
                is Mark.Box -> "<rect x=\"${n(m.x)}\" y=\"${n(m.y)}\" width=\"${n(m.w)}\" height=\"${n(m.h)}\" ${fill(m.ink, m.hollow)}/>"
                is Mark.Dot -> "<circle cx=\"${n(m.x)}\" cy=\"${n(m.y)}\" r=\"${n(m.r)}\" ${fill(m.ink, m.hollow)}/>"
                is Mark.Line -> "<line x1=\"${n(m.x1)}\" y1=\"${n(m.y1)}\" x2=\"${n(m.x2)}\" y2=\"${n(m.y2)}\" stroke=\"${ink(m.ink)}\" stroke-width=\"${n(m.thick)}\"${if (m.dash.isEmpty()) "" else " stroke-dasharray=\"${m.dash.joinToString(" ") { n(it) }}\""}/>"
                is Mark.Words -> "<text x=\"${n(m.x)}\" y=\"${n(m.y)}\" font-size=\"${n(m.size)}\"${if (m.bold) " font-weight=\"bold\"" else ""} fill=\"${ink(m.ink)}\">${esc(m.text)}</text>"
            }
        } + "</svg>"
    }
}
