package app.caboose.folders

/**
 * Pure parser for Explain this report v2 answers. Splits optional line-1 Urgent marker, canonical H2 sections,
 * paragraph [n] refs, critical "Check on the paper:" lines, previews/counts, and falls back when Bottom line is absent.
 */
object ExplainParse {
    data class Heading(val key: String, val title: String)

    val CANONICAL_HEADINGS: List<Heading> = listOf(
        Heading("bottom_line", "Bottom line"),
        Heading("at_a_glance", "At a glance"),
        Heading("next_steps", "Next steps to consider"),
        Heading("what_it_says", "What the report says"),
        Heading("words_explained", "Words explained"),
        Heading("questions", "Questions for your doctor"),
        Heading("reading_notes", "Reading notes"),
    )

    private val headingOrder = CANONICAL_HEADINGS.withIndex().associate { (i, h) -> h.key to i }
    private val headingByLower = CANONICAL_HEADINGS.associateBy { it.title.lowercase() }

    data class Section(
        val key: String,
        val heading: String,
        val body: String,
        val items: List<String>,
        val refs: List<Int>,
        val count: Int,
        val preview: String,
    )

    data class Parsed(
        val structured: Boolean,
        val urgent: String?,
        val sections: List<Section>,
        val checkBanner: String?,
        val checkLines: List<String>,
        val refs: List<Int>,
        val fallbackText: String,
    ) {
        fun section(key: String): Section? = sections.firstOrNull { it.key == key }
        val bottomLine: Section? get() = section("bottom_line")
        val atAGlance: Section? get() = section("at_a_glance")
        val nextSteps: Section? get() = section("next_steps")
        val whatItSays: Section? get() = section("what_it_says")
        val wordsExplained: Section? get() = section("words_explained")
        val questions: Section? get() = section("questions")
        val readingNotes: Section? get() = section("reading_notes")

        val plainSummary: String
            get() = listOfNotNull(bottomLine?.body, atAGlance?.body)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")

        val questionsText: String
            get() = questions?.items.orEmpty().joinToString("\n")
    }

    private val urgentLine = Regex("(?i)^(?:\\*\\*|__)?urgent:(?:\\*\\*|__)?\\s*(.+)$")
    private val h2Line = Regex("^##\\s+(.+?)\\s*#*\\s*$")
    private val itemLine = Regex("^\\s*(?:[-*\\u2022]|\\d+[.)])\\s+(.+)$")
    private val refGroup = Regex("\\[(\\d+(?:\\s*,\\s*\\d+)*)](?!\\()")
    private val trailingOpenRef = Regex("\\[\\d+(?:\\s*,\\s*\\d*)*$")
    private val checkPrefix = Regex("(?i)^check on the paper:\\s*")
    private val termSplit = Regex("\\s+(?:-|--|\\u2014|\\u2013)\\s+|: ")
    private const val PREVIEW_MAX = 80

    fun parse(raw: String, streaming: Boolean = false): Parsed {
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        var start = 0
        while (start < lines.size && lines[start].isBlank()) start++

        var urgent: String? = null
        if (start < lines.size) {
            val m = urgentLine.matchEntire(lines[start].trim())
            if (m != null) {
                val cleaned = m.groupValues[1].trim().removeSuffix("**").removeSuffix("__").trim()
                if (cleaned.isNotEmpty()) {
                    urgent = cleaned
                    start++
                }
            }
        }

        val rest = lines.drop(start).joinToString("\n").trim()
        if (rest.isEmpty()) {
            return Parsed(false, urgent, emptyList(), null, emptyList(), emptyList(), "")
        }

        val buckets = LinkedHashMap<String, MutableList<String>>()
        var activeKey: String? = null
        for (line in lines.drop(start)) {
            val h = h2Line.matchEntire(line.trim())
            if (h != null) {
                val rawTitle = h.groupValues[1].trim().trimEnd(':').trim().lowercase()
                val canonical = headingByLower[rawTitle]
                activeKey = canonical?.key
                if (canonical != null) {
                    buckets.getOrPut(canonical.key) { ArrayList() }
                }
                continue
            }
            if (activeKey != null) {
                buckets.getValue(activeKey) += line
            }
        }

        val bottomRaw = buckets["bottom_line"]?.joinToString("\n")?.trim().orEmpty()
        val bottomClean = if (streaming) stripOpenRef(bottomRaw) else bottomRaw
        if (bottomClean.isBlank()) {
            val fallback = if (streaming) stripOpenRef(rest) else rest
            return Parsed(false, urgent, emptyList(), null, emptyList(), parseRefs(fallback), fallback)
        }

        val sections = CANONICAL_HEADINGS.mapNotNull { spec ->
            val rawLines = buckets[spec.key] ?: return@mapNotNull null
            val joined = rawLines.joinToString("\n").trim()
            val body = (if (streaming) stripOpenRef(joined) else joined).trim()
            if (body.isEmpty()) return@mapNotNull null
            val items = body.split('\n').mapNotNull { l -> itemLine.matchEntire(l)?.groupValues?.get(1)?.trim() }
            val refs = parseRefs(body)
            val count = when (spec.key) {
                "bottom_line" -> 1
                "what_it_says" -> paragraphs(body).size
                else -> if (items.isNotEmpty()) items.size else paragraphs(body).size
            }
            val preview = buildPreview(spec.key, body, items)
            Section(spec.key, spec.title, body, items, refs, count, preview)
        }.sortedBy { headingOrder[it.key] ?: Int.MAX_VALUE }

        val checkLines = sections.firstOrNull { it.key == "reading_notes" }?.body
            ?.split('\n')
            .orEmpty()
            .mapNotNull { line ->
                val stripped = itemLine.matchEntire(line)?.groupValues?.get(1) ?: line
                val plain = stripEdgeBold(stripped.trim())
                if (checkPrefix.containsMatchIn(plain)) plain else null
            }

        val allRefs = sections.flatMap { it.refs }.distinct().sorted()
        return Parsed(
            structured = true,
            urgent = urgent,
            sections = sections,
            checkBanner = checkLines.firstOrNull(),
            checkLines = checkLines,
            refs = allRefs,
            fallbackText = "",
        )
    }

    private fun stripOpenRef(text: String): String = trailingOpenRef.replace(text, "").trimEnd()

    private fun parseRefs(text: String): List<Int> = refGroup.findAll(text)
        .flatMap { m -> m.groupValues[1].split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { n -> n > 0 } } }
        .distinct()
        .sorted()
        .toList()

    private fun paragraphs(text: String): List<String> = text.split(Regex("\\n\\s*\\n"))
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    private fun stripEdgeBold(s: String): String {
        var out = s.trim()
        while (out.startsWith("**") && out.endsWith("**") && out.length > 4) {
            out = out.substring(2, out.length - 2).trim()
        }
        while (out.startsWith("__") && out.endsWith("__") && out.length > 4) {
            out = out.substring(2, out.length - 2).trim()
        }
        if (out.startsWith("**")) out = out.removePrefix("**").replaceFirst("**", "").trim()
        if (out.startsWith("__")) out = out.removePrefix("__").replaceFirst("__", "").trim()
        return out
    }

    private fun cleanInline(s: String): String = refGroup.replace(s, "")
        .replace("**", "")
        .replace("__", "")
        .replace("`", "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun buildPreview(key: String, body: String, items: List<String>): String {
        if (key == "words_explained" && items.isNotEmpty()) {
            val terms = items.take(3).map { item ->
                val head = termSplit.split(item, limit = 2).firstOrNull().orEmpty()
                cleanInline(head)
            }.filter { it.isNotEmpty() }
            if (terms.isNotEmpty()) return truncate(terms.joinToString(", "))
        }
        val first = items.firstOrNull() ?: body.split('\n').firstOrNull { it.isNotBlank() }.orEmpty()
        return truncate(cleanInline(first))
    }

    private fun truncate(s: String): String {
        if (s.length <= PREVIEW_MAX) return s
        val cut = s.lastIndexOf(' ', PREVIEW_MAX).takeIf { it >= PREVIEW_MAX / 2 } ?: PREVIEW_MAX
        return s.take(cut).trimEnd(',', ';', ':', ' ') + "..."
    }
}
