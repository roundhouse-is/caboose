package app.caboose.agent

import app.caboose.documents.DocCharts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ReportTable(
    val title: String,
    val cols: List<String>,
    val rows: List<List<String>>,
)

data class ReportSection(
    val heading: String,
    val answer: String,
)

data class ReportUnknown(
    val label: String,
    val why: String,
)

data class ReportAssembly(
    val question: String,
    val proposedTitle: String,
    val depth: ResearchDepth,
    val pagesRead: Int,
    val minutes: Int,
    val date: LocalDate,
    val light: LightResult,
    val confidence: String,
    val verdict: String,
    val sections: List<ReportSection>,
    val table: ReportTable?,
    val claims: List<GroundedClaim>,
    val disagreements: List<Disagreement>,
    val unknowns: List<ReportUnknown>,
    val sources: List<SourceRecord>,
    val extractedCount: Int,
    val unfoundedCount: Int,
    val notConfirmedCount: Int,
    val modelName: String,
)

/** Builds and checks the structured research report strictly from grounded claims. */
object ResearchReport {
    const val TITLE_MAX = 70
    private val DATE_FMT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val CLAIM_ID = Regex("\\[(C\\w+)]")
    private val NUMBER_TOKEN = Regex("(?<![A-Za-z\\[])-?\\d+(?:[.,]\\d+)?")
    private val HEAD_UNIT = Regex("[(\\[]([^)\\]]{1,16})[)\\]]\\s*$|([€$£%])")

    /** Up to 70 chars without ellipsis if clean; otherwise the full question, never cut. */
    fun title(proposed: String?, question: String): String {
        val fullQ = question.trim().replace(Regex("\\s+"), " ")
        val p = proposed?.trim()?.replace(Regex("\\s+"), " ")?.removePrefix("#")?.trim().orEmpty()
        if (p.isEmpty() || p.length > TITLE_MAX || "\u2026" in p || "..." in p) return fullQ
        return p
    }

    /** Extracts the full H1 heading without truncating. */
    fun titleOf(report: String): String? =
        report.lineSequence().firstOrNull { it.startsWith("# ") }?.removePrefix("# ")?.trim()?.ifBlank { null }

    /** A comparison table only when 2+ rows share 2+ attribute columns; empty cells read "not found". */
    fun tableIfValid(table: ReportTable?): ReportTable? {
        table ?: return null
        if (table.cols.size < 3 || table.rows.size < 2) return null
        val fixedRows = table.rows.map { r ->
            List(table.cols.size) { i -> r.getOrElse(i) { "" }.trim().ifBlank { "not found" } }
        }
        return table.copy(rows = fixedRows)
    }

    /** Emits a `chart` JSON block only when 3+ rows have one checked numeric column in one unit. */
    fun chartFromTable(table: ReportTable): String? {
        val valid = tableIfValid(table) ?: return null
        if (valid.rows.size < 3) return null
        for (colIdx in 1 until valid.cols.size) {
            val cells = valid.rows.map { it[colIdx] }
            if (cells.any { it.equals("not found", ignoreCase = true) || it.isBlank() }) continue
            val parsed = ChartNumbers.column(cells)
            if (parsed.mixed || parsed.values.any { it == null }) continue
            val headUnit = HEAD_UNIT.find(valid.cols[colIdx])?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }.orEmpty()
            val unit = parsed.unit.ifEmpty { headUnit }.take(ChartData.MAX_UNIT)
            val title = valid.title.ifBlank { valid.cols[colIdx] }
            val json = buildJsonObject {
                put("kind", "bar")
                put("title", title)
                if (unit.isNotEmpty()) put("unit", unit)
                put("x", JsonArray(valid.rows.map { JsonPrimitive(it[0]) }))
                put("series", JsonArray(listOf(buildJsonObject {
                    put("name", "")
                    put("y", JsonArray(parsed.values.map { JsonPrimitive(it!!) }))
                })))
            }.toString()
            if (DocCharts.of("chart", json) != null) return json
        }
        return null
    }

    /** A timeline is shown only when 3 or more checked claims carry distinct event dates. */
    fun timelineIfValid(claims: List<GroundedClaim>): List<GroundedClaim> {
        val dated = claims.filter { it.eventDate.isNotBlank() && it.state != ClaimState.Unfounded && it.state != ClaimState.Contradicted }
        return if (dated.map { it.eventDate }.distinct().size >= 3) dated else emptyList()
    }

    /**
     * Final code check on writer output: every sentence must cite at least one existing claim id
     * and every number in the sentence must appear in its cited claims. Rewrites `[Cid]` to `[sourceN]`.
     */
    fun checkSentences(text: String, claims: Map<String, GroundedClaim>): String {
        val lines = text.trim().lines()
        val keptLines = lines.mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@mapNotNull ""
            val sentences = splitSentences(trimmed)
            val kept = sentences.mapNotNull { sentence ->
                val ids = CLAIM_ID.findAll(sentence).map { it.groupValues[1] }.toList()
                if (ids.isEmpty() || ids.any { it !in claims }) return@mapNotNull null
                val cited = ids.mapNotNull { claims[it] }
                val stripped = CLAIM_ID.replace(sentence, "")
                val nums = NUMBER_TOKEN.findAll(stripped).map { normaliseNum(it.value) }.toList()
                val evidence = cited.joinToString(" ") { normaliseNum("${it.text} ${it.quote}") }
                if (nums.any { it !in evidence }) return@mapNotNull null
                var out = sentence
                val seenSources = LinkedHashSet<Int>()
                out = CLAIM_ID.replace(out) { m ->
                    val n = claims[m.groupValues[1]]!!.sourceN
                    if (seenSources.add(n)) "[$n]" else ""
                }
                out.replace(Regex("\\s{2,}"), " ").replace(" .", ".").trim()
            }
            kept.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }
        return keptLines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun normaliseNum(s: String): String = s.replace(",", ".")

    private fun splitSentences(line: String): List<String> {
        val out = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if ((c == '.' || c == '!' || c == '?') && (i + 1 >= line.length || line[i + 1].isWhitespace())) {
                val next = line.getOrNull(i - 1)
                val after = line.getOrNull(i + 1)
                // Keep decimal numbers intact (already guarded by whitespace check after dot).
                if (next != null && after != null && after.isWhitespace()) {
                    out += line.substring(start, i + 1).trim()
                    start = i + 1
                } else if (i + 1 >= line.length) {
                    out += line.substring(start, i + 1).trim()
                    start = i + 1
                }
            }
            i++
        }
        if (start < line.length) {
            val tail = line.substring(start).trim()
            if (tail.isNotEmpty()) out += tail
        }
        return out
    }

    fun assemble(a: ReportAssembly): String = buildString {
        val day = a.date.format(DATE_FMT)
        val t = title(a.proposedTitle, a.question)
        append("# ").append(t).append("\n\n")
        append("RESEARCH · ").append(day).append(" · ").append(a.depth.label)
        append(" · ").append(a.pagesRead).append(if (a.pagesRead == 1) " page, " else " pages, ")
        append(maxOf(1, a.minutes)).append(" min\n\n")

        if (a.light.isLight) {
            val why = a.light.reasons.joinToString(", ").replaceFirstChar { it.uppercase() }
            append("> **Light report:** ").append(why).append(".\n\n")
        }

        val conf = when (a.confidence.trim().lowercase()) {
            "clear", "clear answer" -> "Clear answer"
            "open", "open question" -> "Open question"
            else -> "Partly answered"
        }
        val verdictText = a.verdict.trim().ifBlank { "No confirmed answer was found." }
        append("> **").append(conf).append("**\n> ").append(verdictText).append("\n\n")

        for (sec in a.sections) {
            if (sec.answer.isBlank()) continue
            append("## ").append(sec.heading.trim()).append("\n\n")
            append(sec.answer.trim()).append("\n\n")
        }

        val table = tableIfValid(a.table)
        if (table != null) {
            if (table.title.isNotBlank()) append("## ").append(table.title.trim()).append("\n\n")
            append("| ").append(table.cols.joinToString(" | ") { it.replace("|", "\\|") }).append(" |\n")
            append("|").append(table.cols.joinToString("|") { "---" }).append("|\n")
            for (r in table.rows) {
                append("| ").append(r.joinToString(" | ") { it.replace("|", "\\|") }).append(" |\n")
            }
            append("\n")
            chartFromTable(table)?.let { chartJson ->
                append("```chart\n").append(chartJson).append("\n```\n\n")
            }
        }

        val timeline = timelineIfValid(a.claims)
        if (timeline.isNotEmpty()) {
            append("## Timeline\n\n")
            for (c in timeline) {
                append("- **").append(c.eventDate).append(":** ").append(c.text).append(" [").append(c.sourceN).append("]\n")
            }
            append("\n")
        }

        if (a.disagreements.isNotEmpty()) {
            append("## Where sources disagree\n\n")
            for (d in a.disagreements) {
                append("- ").append(d.sideA.text).append(" [").append(d.sideA.sourceN).append("] (")
                    .append(d.sideA.sourceKind.key).append("). ")
                    .append(d.sideB.text).append(" [").append(d.sideB.sourceN).append("] (")
                    .append(d.sideB.sourceKind.key).append(").\n")
            }
            append("\n")
        }

        if (a.unknowns.isNotEmpty()) {
            append("## What stayed unknown\n\n")
            for (u in a.unknowns) {
                append("- **").append(u.label).append(":** ").append(u.why).append("\n")
            }
            append("\n")
        }

        append("## Sources\n\n")
        if (a.sources.isEmpty()) {
            append("None.\n\n")
        } else {
            for (s in a.sources) {
                val safeTitle = s.title.replace('[', '(').replace(']', ')').replace(Regex("[\\s*`]+"), " ").trim().ifBlank { s.host }
                val safeUrl = s.url.replace("(", "%28").replace(")", "%29")
                val dateWord = s.date.ifBlank { "read $day" }
                val stateWord = when (s.status) {
                    SourceRecord.USED -> "used"
                    SourceRecord.FAILED -> "could not be read"
                    else -> "read, not used"
                }
                append(s.n).append(". [").append(safeTitle).append("](").append(safeUrl).append(") · ")
                    .append(s.host).append(" · ").append(s.kind.key).append(" · ").append(dateWord)
                    .append(" · ").append(stateWord).append("\n")
            }
            append("\n")
        }

        val checkedCount = a.claims.count { it.state != ClaimState.Unfounded && it.state != ClaimState.NotConfirmed }
        append("## How this was checked\n\n")
        append(a.extractedCount).append(if (a.extractedCount == 1) " fact found, " else " facts found, ")
            .append(checkedCount).append(" confirmed, ")
            .append(a.unfoundedCount).append(" left out because their quote was not on the page, ")
            .append(a.notConfirmedCount).append(" not confirmed.")
        if (a.modelName.isNotBlank()) append(" Research model: ").append(a.modelName).append(".")
    }.trimEnd()
}
