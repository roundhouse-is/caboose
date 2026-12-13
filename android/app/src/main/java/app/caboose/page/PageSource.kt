package app.caboose.page

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.caboose.ui.Adaptive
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
    internal fun file(look: PageLook, zoom: Int = 100): ByteArray {
        val body = NAMED.replace(html) { m -> m.groupValues[1] + ORIGIN + PICTURES + m.groupValues[2] }
        return (HEAD + style(if (ownColours()) look.onPaper() else look) + held(zoom) + body.replace(GONE, "").replace(AHEAD, "<no-")).toByteArray()
    }

    /**
     * The page as a file of its own, for a browser that has none of the locks: without script and without anything that could load or
     * move on by itself, with a rule that nothing is loaded, and its pictures inside as [picture] gives them.
     */
    fun alone(picture: (String) -> String?): String {
        val quiet = html.replace(SCRIPT, "").replace(SINGLE, "").replace(LOOSE, "<no-")
        val body = generateSequence(quiet) { t -> t.replace(HANDLER, "$1").takeIf { it != t } }.last().let { t -> NAMED.replace(t) { m -> m.groupValues[1] + (picture(m.groupValues[2]) ?: NOTHING) } }
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><meta name=referrer content=no-referrer>" +
            "<meta http-equiv=Content-Security-Policy content=\"default-src 'none'; img-src data:; font-src data:; style-src 'unsafe-inline'; form-action 'none'; base-uri 'none'\">" +
            (if (TITLED.containsMatchIn(body)) "" else "<title>${title.replace("&", "&amp;").replace("<", "&lt;")}</title>") + style(PageLook.PAPER) + body
    }

    /** A page that sets one colour of its own was written for white paper, unless it says that it can do both. Those of the app are none of its own. */
    private fun ownColours() = "prefers-color-scheme" !in html && STYLED.findAll(html).any { COLOURS.containsMatchIn(it.value) }

    companion object {
        private const val REST = "(?:[^>\"']++|\"[^\"]*+\"|'[^']*+')*+>"
        /** About 80 pages of text with its tags. Far more than a model writes in one answer, and it still opens at once. */
        const val MAX = 500_000
        internal const val HOST = "page.invalid"
        internal const val ORIGIN = "https://$HOST/"
        internal const val PICTURES = "p/"

        /**
         * A `link` can look up a name or connect before anything is loaded, which passes by the app, and a name can carry words out.
         * An `iframe` can hold one, written as entities. A `meta` can move the page on, and soon after a finger touched the page that passes for a tap. A tag begins with exactly these letters or is another tag, so nothing is
         * missed. They become tags that mean nothing.
         */
        private val AHEAD = Regex("<(?=link|iframe|meta\\b)", RegexOption.IGNORE_CASE)
        /** Taken out whole first: one that only has another name is never closed, and the rest of the page would lie in it. What this does not see, or puts together, is left to [AHEAD] and [LOOSE]. */
        private val GONE = Regex("<(?:link|meta)\\b$REST", RegexOption.IGNORE_CASE)
        private val SINGLE = Regex("<(?:link|meta|base|embed)\\b$REST", RegexOption.IGNORE_CASE)
        private val SCRIPT = Regex("<script\\b.*?(?:</script\\s*>|$)", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val LOOSE = Regex("<(?=link|iframe|frame|script|object|embed|applet|base\\b|meta|portal)", RegexOption.IGNORE_CASE)
        /** The policy stops these too. Word and some mail apps do not know it. */
        private val HANDLER = Regex("(<[a-z][^>]*?)\\son[a-z]+\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)", RegexOption.IGNORE_CASE)
        private val TITLED = Regex("<title\\b", RegexOption.IGNORE_CASE)
        /** A picture that is gone leaves no broken frame. It is wide and flat, so that one as wide as the page is no large hole. */
        internal const val NOTHING = "data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHdpZHRoPSI5MDAiIGhlaWdodD0iMSIvPg=="
        private val COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        private val HIDDEN = Regex("<!--.*?-->|<(style|script|title|template)\\b.*?</\\1\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val TAG = Regex("<[^>]*>|&nbsp;|\\s")
        private val SHOWS = Regex("<(img|svg|hr|input|progress|meter)\\b", RegexOption.IGNORE_CASE)
        private val NAMED = Regex("""((?:src|href)\s*=\s*["']?|url\(\s*["']?)picture:([\w.-]+)""", RegexOption.IGNORE_CASE)
        private val WANTED = Regex("""(?:\b(?:src|srcset|poster|data|background)\s*=\s*["']?|url\(\s*["']?|@import\s+["']|<link\b[^>]*?\bhref\s*=\s*["']?)\s*(?:https?:)?//""", RegexOption.IGNORE_CASE)
        private val STYLED = Regex("<style\\b.*?</style|<[a-z][^>]*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val COLOURS = Regex("""(?:^|[\s;{"'])(?:color|background(?:-color)?|bgcolor|fill|stroke|--[\w-]+)\s*[:=]\s*["']?(?!\s|["']|var\(|url\(|none|transparent|inherit|currentcolor|unset|initial)""", RegexOption.IGNORE_CASE)
        private const val HEAD = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"

        /**
         * Large text makes the headings of a page larger too, and a word that is wider than the page breaks without a hyphen. So on a narrow
         * page a heading gets a share of the width in which a word of about ten letters fits. The [zoom] is taken off, as the view adds it
         * again. The second size is for a page that is less narrow.
         */
        private fun held(zoom: Int): String = if (!Adaptive.bigFont(zoom / 100f)) "" else {
            fun rule(tag: String, share: Int, rem: String) = "$tag{font-size:min(${share * 100f / zoom}vw,$rem)!important;line-height:1.2!important}"
            "<style>@media screen and (max-width:600px){${rule("h1", 12, "2rem")}${rule("h2", 10, "1.5rem")}}</style>\n"
        }

        private fun style(l: PageLook): String {
            fun vars(p: PageLook) = "--bg:${p.bg};--surface:${p.surface};--text:${p.text};--text-2:${p.text2};--line:${p.line};--accent:${p.accent}"
            return "<style>:root{${vars(l)};color-scheme:${if (l.dark) "dark" else "light"}}" +
                "body{margin:16px;background:var(--bg);color:var(--text);font:16px/1.5 sans-serif;overflow-wrap:break-word}" +
                "h1{font-size:26px;line-height:1.2}h2{font-size:20px}h3{font-size:17px}a{color:var(--accent)}" +
                "table{border-collapse:collapse;max-width:100%;margin:1em 0}th,td{padding:8px;border-bottom:1px solid var(--line);text-align:left;vertical-align:top}" +
                "svg:not([fill]){fill:currentColor}img,svg{max-width:100%}img{height:auto}pre{overflow-x:auto}blockquote{margin:1em 0;padding-left:12px;border-left:3px solid var(--line);color:var(--text-2)}" +
                "@page{margin:15mm}@media print{:root{${vars(l.onPaper())};color-scheme:light}body{margin:0;font-size:11pt}h1,h2,h3{break-after:avoid}tr,img,svg{break-inside:avoid}}</style>\n"
        }
    }
}

/** The colours of the app for a page that brings none. */
class PageLook(val bg: String, val surface: String, val text: String, val text2: String, val line: String, val accent: String, val dark: Boolean) {
    internal fun onPaper() = PAPER
    internal val ground get() = android.graphics.Color.parseColor(bg)
    companion object {
        val PAPER = PageLook("#ffffff", "#f6f3ea", "#141412", "#55554c", "#d9d6c8", "#c02a14", false)
        fun of(c: CabooseColors) = PageLook(hex(c.bg), hex(c.surface), hex(c.text), hex(c.text2), hex(c.line), hex(c.accentText), c.dark)
        private fun hex(c: Color) = "#%06x".format(c.toArgb() and 0xFFFFFF)
    }
}
