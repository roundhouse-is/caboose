package app.caboose.documents

/** The text of a document that is a web page: one file of HTML. It is shown by [app.caboose.page.LockedPage], which runs no script and loads nothing. */
object DocWeb {
    private val IC = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private val START = Regex("^\\s*(?:<!doctype html|<(?:html|head|body|style)\\b)", RegexOption.IGNORE_CASE)
    /** No other kind of text begins like this. */
    fun looksLike(text: String) = START.containsMatchIn(text)

    private val HIDDEN = Regex("<!--.*?(?:-->|$)|<(style|script|title|template)\\b.*?(?:</\\1\\s*>|$)", IC)
    private val CELL = Regex("</t[dh]\\s*>\\s*(?=<t[dh]\\b)", RegexOption.IGNORE_CASE)
    private val LINE = Regex("<br\\b[^>]*>|</?(?:p|h[1-6]|li|tr|div|section|article|header|footer|main|ul|ol|table|blockquote|pre|figure|figcaption|dt|dd|hr)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("</?[a-z!][^>]*(?:>|$)", RegexOption.IGNORE_CASE)
    private val ENTITY = Regex("&(?:#(\\d{1,7})|#x([0-9a-f]{1,6})|([a-z]{2,8}));", RegexOption.IGNORE_CASE)
    private val NAMES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "\u2013", "mdash" to "\u2014", "hellip" to "\u2026", "euro" to "\u20ac", "pound" to "\u00a3", "copy" to "\u00a9",
        "middot" to "\u00b7", "bull" to "\u2022", "deg" to "\u00b0", "times" to "\u00d7", "rarr" to "\u2192", "larr" to "\u2190", "laquo" to "\u00ab", "raquo" to "\u00bb", "auml" to "\u00e4", "ouml" to "\u00f6", "uuml" to "\u00fc", "szlig" to "\u00df", "eacute" to "\u00e9")

    /** What a person would read on the page, one line for each block. Also of a page that is still being written. */
    fun words(html: String): String {
        val t = html.replace(HIDDEN, " ").replace(Regex("\\s+"), " ").replace(CELL, ", ").replace(LINE, "\n").replace(TAG, "")
        return plain(t).lines().map { it.replace(Regex("[ \u00a0]+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }
    private fun plain(s: String) = ENTITY.replace(s) { m ->
        val (dec, hex, name) = m.destructured
        val code = dec.toIntOrNull() ?: hex.toIntOrNull(16)
        if (code != null) runCatching { String(Character.toChars(code)) }.getOrDefault("") else NAMES[name] ?: NAMES[name.lowercase()] ?: m.value
    }

    private val HEADING = Regex("<h([1-6])\\b[^>]*>(.*?)</h\\1\\s*>", IC)
    /** Headings with their level and where their tag begins. */
    internal fun headings(html: String): List<Triple<String, Int, Int>> = HEADING.findAll(html).map { Triple(words(it.groupValues[2]).replace('\n', ' '), it.groupValues[1].toInt(), it.range.first) }.toList()
    private val TITLE = Regex("<title\\b[^>]*>(.*?)</title", IC)
    fun title(html: String): String = TITLE.find(html)?.let { plain(it.groupValues[1]).trim() }?.ifBlank { null } ?: headings(html).firstOrNull()?.first.orEmpty()

    private val END = Regex("(?:\\s*</(?:body|html)\\s*>)+\\s*$", RegexOption.IGNORE_CASE)
    /** The tags that close a page. What is added goes in front of them. */
    internal fun end(html: String): String = END.find(html)?.value.orEmpty()

    private val SCRIPT = Regex("<script\\b|<[a-z][^>]*\\son[a-z]+\\s*=", RegexOption.IGNORE_CASE)
    /** Without script a button does nothing by itself, and a form cannot send. */
    private val FORM = Regex("<(?:form|button)\\b|<input\\b[^>]*\\btype\\s*=\\s*[\"']?(?:submit|button|image)\\b", RegexOption.IGNORE_CASE)
    /** What of the page a person will not get, in words for the model. Blank when all of it is there. */
    fun missing(html: String, leftOut: Int): String = listOfNotNull(
        "Script does not run in it, so nothing may depend on it.".takeIf { SCRIPT.containsMatchIn(html) },
        "Its forms and buttons do nothing. Use a link with mailto: or leave them out.".takeIf { FORM.containsMatchIn(html) },
        (if (leftOut == 1) "1 thing from the web is left out, because the page loads nothing." else "$leftOut things from the web are left out, because the page loads nothing.").takeIf { leftOut > 0 },
    ).joinToString(" ").let { if (it.isEmpty()) "" else " $it Change that if the page needs it." }
}
