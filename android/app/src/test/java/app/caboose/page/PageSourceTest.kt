package app.caboose.page

import org.junit.Assert.*
import org.junit.Test

class PageSourceTest {
    private fun page(html: String, vararg pictures: String) = PageSource(html, "Test", pictures.associateWith { PagePicture("image/png", ByteArray(1)) })
    private val dark = PageLook("#000000", "#111111", "#ffffff", "#cccccc", "#333333", "#ff8800", true)
    private fun file(html: String) = String(page(html).file(dark))

    @Test fun aPageThatShowsSomethingIsTaken() {
        listOf("<p>Hello</p>", "Hello", "<html><body><svg><circle r=4 /></svg></body></html>", "<hr>", "<img src='picture:1'>").forEach { assertNull(it, page(it, "1").refusal()) }
    }

    @Test fun anEmptyPageIsNot() {
        listOf("", "  \n", "<html><head><title>Plan</title><style>p{color:red}</style></head><body> &nbsp;</body></html>", "<!-- text --><script>document.write('a')</script>").forEach { assertEquals(it, "The page shows nothing.", page(it).refusal()) }
    }

    @Test fun tooLongSaysByHowMuch() = assertEquals("The page is too long: 500001 characters, at most 500000.", page("a".repeat(PageSource.MAX + 1)).refusal())

    @Test fun aPictureTheAppDoesNotHaveIsNamed() = assertEquals("There is no picture named 3.", page("<img src=\"picture:1\"><div style=\"background:url('picture:3')\">", "1").refusal())

    @Test fun picturesGetTheAddressTheViewAnswers() {
        val f = String(page("<img src='picture:2'><p>picture:2 is below</p><i style='background:url(picture:2)'>", "2").file(dark))
        assertTrue(f.contains("<img src='https://page.invalid/p/2'>")); assertTrue(f.contains("url(https://page.invalid/p/2)")); assertTrue(f.contains("<p>picture:2 is below</p>"))
    }

    @Test fun whatThePageWantedFromTheWebIsCounted() {
        assertEquals(0, page("<a href='https://example.org'>a</a> <img src='data:image/png;base64,AAAA'> https://example.org <svg xmlns='http://www.w3.org/2000/svg'></svg><!-- <img src='https://example.org/a.png'> -->").leftOut)
        assertEquals(5, page("<link rel=stylesheet href='https://example.org/a.css'><img src=\"//example.org/b.png\"><script src=https://example.org/c.js></script><style>@import 'https://example.org/d.css';p{background:url( \"http://example.org/e.png\")}</style>").leftOut)
    }

    @Test fun aPlainPageTakesTheColoursOfTheApp() { assertTrue(file("<p>Hello</p>").contains("color-scheme:dark")); assertTrue(file("<p>The background: a color story</p>").contains("--bg:#000000")) }

    @Test fun aPageWithColoursOfItsOwnStandsOnPaper() = listOf("<style>body{color:#222}</style><p>a", "<p style=\"background-color: #fee\">a", "<body bgcolor=white>a").forEach { assertTrue(it, file(it).contains(":root{--bg:#ffffff")) }

    @Test fun unlessItKnowsDarkOrTheColoursOfTheApp() = listOf("<style>body{color:#222}@media (prefers-color-scheme:dark){body{color:#eee}}</style>a", "<p style='color:var(--accent)'>a").forEach { assertTrue(it, file(it).contains(":root{--bg:#000000")) }

    /** Each of these reached the network past every other lock. Run the attack test of docs/architecture/locked-page.md before a change here. */
    @Test fun noTagIsLeftThatConnectsAhead() {
        val f = file("<link rel=preconnect href='//a.example'><LINK\nrel=dns-prefetch href='//b.example'><svg><Link/rel=preconnect></svg><iframe srcdoc='&lt;link rel=preconnect&gt;'></iframe><p>Linked <b>meta</b></p>").substringAfter("</style>")
        assertFalse(f, Regex("<(link|iframe)", RegexOption.IGNORE_CASE).containsMatchIn(f)); assertTrue(f.contains("<p>Linked <b>meta</b></p>"))
    }
}
