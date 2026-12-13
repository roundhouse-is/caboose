package app.caboose.agent

private const val TITLE_CHARS = 48

/** The first line of the first message, shortened when it is long. */
fun chatTitle(first: String): String = shorten(first.trim().lineSequence().first().trim(), TITLE_CHARS).ifBlank { "New chat" }

/** [text] in at most [max] characters and a "…", cut between two words. A single long word, such as a link, is cut where it must be. */
fun shorten(text: String, max: Int): String {
    if (text.length <= max) return text
    val cut = text.take(max)
    val whole = if (text[max].isWhitespace()) cut else cut.substringBeforeLast(' ', cut)
    return whole.trimEnd(' ', ',', ';', ':', '.', '-') + "…"
}
