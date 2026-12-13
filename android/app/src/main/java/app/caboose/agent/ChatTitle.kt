package app.caboose.agent

private const val TITLE_CHARS = 48

/** The first line of the first message, cut between two words when it is long. A single long word, such as a link, is cut where it must be. */
fun chatTitle(first: String): String {
    val line = first.trim().lineSequence().first().trim()
    if (line.length <= TITLE_CHARS) return line.ifBlank { "New chat" }
    val cut = line.take(TITLE_CHARS)
    val whole = if (line[TITLE_CHARS].isWhitespace()) cut else cut.substringBeforeLast(' ', cut)
    return whole.trimEnd(' ', ',', ';', ':', '.', '-') + "…"
}
