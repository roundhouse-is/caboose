package app.caboose.page

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.caboose.ui.CabooseColors

/** A picture the app already has. A page names it `picture:NAME`. */
class PagePicture(val mime: String, val bytes: ByteArray)

/** HTML that a model wrote, as one file. See docs/architecture/locked-page.md. */
class PageSource(val html: String, val title: String, val pictures: Map<String, PagePicture> = emptyMap()) {
    /** Why it cannot be shown, in words for the model. Null when it can. */
    fun refusal(): String? = when {
        html.length > MAX -> "The page is too long: ${html.length} characters, at most $MAX."
        !SHOWS.containsMatchIn(html) && html.replace(HIDDEN, " ").replace(TAG, " ").isBlank() -> "The page shows nothing."
        else -> NAMED.findAll(html).map { it.groupValues[2] }.firstOrNull { it !in pictures }?.let { "There is no picture named ${it.take(40)}." }
    }

    /** How many things the page wanted from the web. They stay out, so the model is told to put them into the file. Links do not count. */
    val leftOut: Int by lazy { WANTED.findAll(html.replace(COMMENT, "")).count() }

    /** The bytes the view gets. What comes first is a plain style for a page without one, so the page's own rules win. */
    internal fun file(look: PageLook): ByteArray {
        val body = NAMED.replace(html) { m -> m.groupValues[1] + ORIGIN + PICTURES + m.groupValues[2] }
        return (HEAD + style(if (ownColours()) look.onPaper() else look) + body.replace(AHEAD, "<no-")).toByteArray()
    }

    /** A page that sets colours of its own was written for white paper, unless it says that it can do both. */
    private fun ownColours() = "prefers-color-scheme" !in html && "var(--" !in html && STYLED.findAll(html).any { COLOURS.containsMatchIn(it.value) }

    companion object {
        /** About 80 pages of text with its tags. Far more than a model writes in one answer, and it still opens at once. */
        const val MAX = 500_000
        internal const val HOST = "page.invalid"
        internal const val ORIGIN = "https://$HOST/"
        internal const val PICTURES = "p/"

        /**
         * A `link` can look up a name or connect before anything is loaded, which passes by the app, and a name can carry words out.
         * An `iframe` can hold one, written as entities. A tag begins with exactly these letters or is another tag, so nothing is
         * missed. They become tags that mean nothing.
         */
        private val AHEAD = Regex("<(?=link|iframe)", RegexOption.IGNORE_CASE)
        private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        private val HIDDEN = Regex("<!--.*?-->|<(style|script|title|template)\\b.*?</\\1\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val TAG = Regex("<[^>]*>|&nbsp;|\\s")
        private val SHOWS = Regex("<(img|svg|hr|input|progress|meter)\\b", RegexOption.IGNORE_CASE)
        private val NAMED = Regex("""((?:src|href)\s*=\s*["']?|url\(\s*["']?)picture:([\w.-]+)""", RegexOption.IGNORE_CASE)
        private val WANTED = Regex("""(?:\b(?:src|srcset|poster|data|background)\s*=\s*["']?|url\(\s*["']?|@import\s+["']|<link\b[^>]*?\bhref\s*=\s*["']?)\s*(?:https?:)?//""", RegexOption.IGNORE_CASE)
        private val STYLED = Regex("<style\\b.*?</style|<[a-z][^>]*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val COLOURS = Regex("""(?:^|[\s;{"'])(?:color|background(?:-color)?|bgcolor)\s*[:=]""", RegexOption.IGNORE_CASE)
        private const val HEAD = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"

        private fun style(l: PageLook): String {
            fun vars(p: PageLook) = "--bg:${p.bg};--surface:${p.surface};--text:${p.text};--text-2:${p.text2};--line:${p.line};--accent:${p.accent}"
            return "<style>:root{${vars(l)};color-scheme:${if (l.dark) "dark" else "light"}}" +
                "body{margin:0;padding:16px;background:var(--bg);color:var(--text);font:16px/1.5 sans-serif;overflow-wrap:break-word}" +
                "h1{font-size:26px;line-height:1.2}h2{font-size:20px}h3{font-size:17px}a{color:var(--accent)}" +
                "table{border-collapse:collapse;max-width:100%}th,td{padding:8px;border-bottom:1px solid var(--line);text-align:left;vertical-align:top}" +
                "img,svg{max-width:100%}img{height:auto}pre{overflow-x:auto}blockquote{margin:0;padding-left:12px;border-left:3px solid var(--line);color:var(--text-2)}" +
                "@page{margin:15mm}@media print{:root{${vars(l.onPaper())};color-scheme:light}body{padding:0;font-size:11pt}h1,h2,h3{break-after:avoid}tr,img,svg{break-inside:avoid}}</style>\n"
        }
    }
}

/** The colours of the app for a page that brings none. */
class PageLook(val bg: String, val surface: String, val text: String, val text2: String, val line: String, val accent: String, val dark: Boolean) {
    internal fun onPaper() = PAPER
    companion object {
        val PAPER = PageLook("#ffffff", "#f6f3ea", "#141412", "#55554c", "#d9d6c8", "#c02a14", false)
        fun of(c: CabooseColors) = PageLook(hex(c.bg), hex(c.surface), hex(c.text), hex(c.text2), hex(c.line), hex(c.accentText), c.dark)
        private fun hex(c: Color) = "#%06x".format(c.toArgb() and 0xFFFFFF)
    }
}
