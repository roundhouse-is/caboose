package app.caboose.agent

import app.caboose.audio.Speakable
import app.caboose.net.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** `read-pages.json` and `read-page-framework.html` say what the iPhone app reads of the same pages. */
class ReadPagesVectorsTest {
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    @Test fun pagesAreReadTheSameWay() {
        val all = Json.parseToJsonElement(javaClass.getResource("/read-pages.json")!!.readText()).jsonObject
        val cases = all.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(9, cases.size)
        for (c in cases) {
            val html = c["file"]?.jsonPrimitive?.content?.let { javaClass.getResource("/$it")!!.readText() } ?: c.s("html")
            val d = HtmlText.convert(html, c["url"]?.jsonPrimitive?.content ?: "https://example.org/page")
            val words = ((if (d.title.isBlank()) "" else "# ${d.title}\n\n") + d.text).trim()
            val speaks = Speakable.of(words)
            assertEquals(c.s("name"), c.s("title"), d.title)
            assertEquals(c.s("name"), c.s("text"), d.text)
            assertEquals(c.s("name"), c.s("speaks"), speaks)
            assertEquals(c.s("name"), c.getValue("links").jsonArray.map { it.jsonObject.let { l -> HtmlText.Link(l.s("label"), l.s("url")) } }, d.links)
            if (c.s("name") == "fixture") {
                val leaks = listOf("div:last-child", "Copy url to clipboard", "Download PNG", "Back to Blog", "0%",
                    "window.", "application/json", "do not read", "json html leak", "script leak", "style leak",
                    "SVG title leak", "SVG text leak", "Template leak", "NAV leak", "Footer leak", "lantern-")
                for (leak in leaks) {
                    assertFalse("text: $leak", leak in d.text)
                    assertFalse("speaks: $leak", leak in speaks)
                }
                assertTrue("the article is there", "Lantern Loop keeps a whole week on one small board" in d.text)
                assertTrue("the article wins", "Why we built Lantern Loop" in d.text)
                assertTrue("the table stays", "| Network | 12 | 9 EUR |" in d.text)
                assertTrue("the code stays", "```\nboard = plan.week(\"north\")\nprint(board.closures)\n```" in d.text)
                assertTrue("the custom element text stays", "Quiet hours" in d.text)
                assertTrue("the code note is spoken", "A code example is shown on the page." in speaks)
            }
        }
    }
}
