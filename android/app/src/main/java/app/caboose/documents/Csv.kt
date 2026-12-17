package app.caboose.documents

/** Reads a table as programs write it: commas, semicolons or tabs, quotes around a cell that has one of them or a line break in it. */
object Csv {
    fun parse(text: String): List<List<String>> {
        val sep = separator(text); val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val b = StringBuilder(); var quoted = false; var i = 0
        fun cell() { row += b.toString().trim(); b.clear() }
        fun end() { cell(); if (row.any { it.isNotEmpty() }) rows += row; row = mutableListOf() }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { b.append('"'); i++ }
                quoted -> if (c == '"') quoted = false else b.append(c)
                // Only at the start of a cell: 5" is a length.
                c == '"' && b.isBlank() -> { b.clear(); quoted = true }
                c == sep -> cell()
                c == '\n' -> end()
                c != '\r' -> b.append(c)
            }
            i++
        }
        if (b.isNotEmpty() || row.isNotEmpty()) end()
        val width = rows.maxOfOrNull { it.size } ?: 0
        return rows.map { r -> List(width) { r.getOrElse(it) { "" } } }
    }

    /** Writes [rows] as RFC 4180 CSV with standard commas and doubled-quote escaping. */
    fun format(rows: List<List<String>>): String = rows.joinToString("\r\n") { row ->
        row.joinToString(",") { cell ->
            if (cell.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + cell.replace("\"", "\"\"") + "\""
            else cell
        }
    }

    /** The sign that stands most often in the first line outside of quotes. */
    private fun separator(text: String): Char {
        var quoted = false; val n = mutableMapOf(',' to 0, ';' to 0, '\t' to 0)
        for (c in text) { if (c == '"') quoted = !quoted else if (c == '\n' && !quoted) break else if (!quoted && c in n) n[c] = n.getValue(c) + 1 }
        return n.maxBy { it.value }.key
    }
}
