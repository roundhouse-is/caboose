package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class HtmlTextTest {
    private val long = "word ".repeat(80)

    @Test fun titleAndBodyText() {
        val d = HtmlText.convert("<html><head><title>A &amp; B</title><style>p{color:red}</style></head><body><h1>Head</h1><p>First   para.</p><p>Second<br>line</p></body></html>")
        assertEquals("A & B", d.title)
        assertEquals("# Head\n\nFirst para.\n\nSecond\nline", d.text)
    }

    @Test fun dropsScriptsStylesAndComments() {
        val d = HtmlText.convert("<body><script>var secret=1;</script><!-- hidden --><noscript>enable js</noscript><p>Visible</p></body>")
        assertEquals("Visible", d.text)
    }

    @Test fun dataInsideATagIsNotText() {
        val d = HtmlText.convert("<body><p data-mw='{\"a\":\"<b>x</b> | beam = 5\"}' data-n=\"1 > 0\">Visible data-x=kept</p></body>")
        assertEquals("Visible data-x=kept", d.text)
    }

    @Test fun listsAndEntities() {
        val d = HtmlText.convert("<body><ul><li>one &lt;1&gt;</li><li>two&nbsp;&#8217;s &#x41;</li></ul></body>")
        assertEquals("- one <1>\n- two ’s A", d.text)
    }

    @Test fun prefersMainAndDropsNavigation() {
        val d = HtmlText.convert("<body><nav>MENU HOME ABOUT</nav><main><p>$long</p></main><footer>FOOTER</footer></body>")
        assertFalse(d.text.contains("MENU")); assertFalse(d.text.contains("FOOTER")); assertTrue(d.text.startsWith("word"))
    }

    @Test fun mainWinsOverOtherBlocks() {
        val d = HtmlText.convert("<body><div>SIDEBAR junk links</div><main><p>$long</p></main><div>COMMENTS</div></body>")
        assertFalse(d.text.contains("SIDEBAR")); assertFalse(d.text.contains("COMMENTS"))
    }

    @Test fun keepsChromeWhenNothingElseIsThere() {
        assertTrue(HtmlText.convert("<body><nav>Only navigation here</nav></body>").text.contains("Only navigation"))
    }

    @Test fun linksAreAbsoluteDedupedAndShort() {
        val html = "<body><p>$long</p><a href='/a'>Alpha</a><a href=\"/a#frag\">Alpha again</a><a href='#top'>Top</a><a href='javascript:x()'>JS</a><a href='mailto:a@b.c'>Mail</a><a href='https://other.org/x'>Other <b>site</b></a></body>"
        val d = HtmlText.convert(html, "https://example.com/dir/page")
        assertEquals(listOf("https://example.com/a", "https://other.org/x"), d.links.map { it.url })
        assertEquals("Other site", d.links[1].label)
    }

    @Test fun linkCountIsCapped() {
        val html = "<body><p>$long</p>" + (1..30).joinToString("") { "<a href='/p$it'>Page $it</a>" } + "</body>"
        assertEquals(8, HtmlText.convert(html, "https://example.com/").links.size)
    }

    @Test fun onlyDialogMarkupIsLeftOutOfAPage() {
        val html = "<body><main><div class=\"paywall-content\"><p>Article in a paywall class stays.</p></div>" +
            "<section id=\"dialog\"><p>Section named dialog stays.</p></section>" +
            "<div id=\"page\" class=\"modal-ready\"><p>Page named modal-ready stays.</p></div>" +
            "<dialog><p>Tag dialog leaves.</p></dialog>" +
            "<div role=\"dialog\"><p>Role dialog leaves.</p></div>" +
            "<span role=\"alertdialog\"><p>Alert dialog leaves.</p></span>" +
            "<div aria-modal=\"true\"><p>Aria modal leaves.</p></div></main></body>"
        val text = HtmlText.convert(html).text
        listOf("paywall class stays", "Section named dialog stays", "Page named modal-ready stays").forEach { assertTrue(it, it in text) }
        listOf("Tag dialog leaves", "Role dialog leaves", "Alert dialog leaves", "Aria modal leaves").forEach { assertFalse(it, it in text) }
    }

    @Test fun ownHtmlFilesKeepDialogAndNewsletterContent() {
        val html = "<html><head><title>Own file</title></head><body><table class=\"newsletter\"><tr><td>Newsletter table words stay.</td></tr></table>" +
            "<dialog><p>Own dialog words stay.</p></dialog></body></html>"
        val words = HtmlText.file(html)
        assertTrue(words, "Newsletter table words stay." in words)
        assertTrue(words, "Own dialog words stay." in words)
    }

    @Test fun renderShowsTitleUrlTextAndLinks() {
        val p = Web.Page("https://example.com/", "T", "Body", listOf(HtmlText.Link("L", "https://example.com/x")), false)
        assertEquals("Title: T\nURL: https://example.com/\n\nBody\n\nLinks:\n- L: https://example.com/x", Web.render(p))
    }
}
