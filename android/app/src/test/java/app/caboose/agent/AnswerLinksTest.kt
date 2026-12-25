package app.caboose.agent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases of `answer-links.json`, which the iPhone reads too. */
class AnswerLinksTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/answer-links.json")!!.readText()).jsonObject
    private fun known(k: String, from: FoundLinks.From) = v.getValue(k).jsonArray.map { FoundLinks.Found(it.jsonPrimitive.content, from) }
    private val known = FoundLinks.Known(known("found", FoundLinks.From.PAGE) + known("server", FoundLinks.From.TOOL))
    private class Case(val name: String, val text: String, val expect: String)
    private val cases = v.getValue("cases").jsonArray.map { it.jsonObject }.map { c ->
        fun s(k: String) = c[k]?.jsonPrimitive?.content
        Case(s("name")!!, s("text")!!, s("expect") ?: s("text")!!)
    }

    @Test fun onlyWhatASourceGaveStaysALink() = runBlocking {
        assertEquals("", cases.mapNotNull { c -> AnswerLinks.of(c.text) { known }.takeIf { it != c.expect }?.let { "${c.name}: $it" } }.joinToString("\n"))
    }

    @Test fun whereTheCheckCannotTellTheAddressCanBeRead() = runBlocking {
        val gaps = FoundLinks.Known(emptyList(), known, unsure = true)
        for (c in v.getValue("unsure").jsonArray.map { it.jsonObject }) assertEquals(c.getValue("expect").jsonPrimitive.content, AnswerLinks.of(c.getValue("text").jsonPrimitive.content) { gaps })
    }

    /** A bracket that never closes, or a mark of code, holds back a line at most. */
    @Test fun anOpenBracketDoesNotWaitForLong() = runBlocking {
        val l = AnswerLinks { known }
        assertTrue(l.add("See [" + "word ".repeat(80)).length > 300)
        assertEquals("(see [1](the notes of it ", AnswerLinks { known }.add("(see [1](the notes of it "))
    }

    @Test fun aWebPageKeepsOnlyTheLinksThatASourceGave() = runBlocking {
        for (c in v.getValue("pages").jsonArray.map { it.jsonObject }) assertEquals(c["name"].toString(), c.getValue("expect").jsonPrimitive.content, AnswerLinks.ofPage(c.getValue("html").jsonPrimitive.content) { known })
    }

    /** Sign by sign, and in pieces as a server sends them. What is out stays out, so the pieces are the whole. */
    @Test fun anAnswerThatIsWrittenEndsTheSame() = runBlocking {
        for (n in listOf(1, 2, 3, 7, 40)) for (c in cases) {
            val l = AnswerLinks { known }
            val shown = c.text.chunked(n).map { l.add(it) } + l.end()
            assertEquals("${c.name}, $n at a time", c.expect, shown.joinToString(""))
        }
    }

    /** Words are not held longer than it takes to know that they are no link. */
    @Test fun plainWordsDoNotWait() = runBlocking {
        val l = AnswerLinks { error("nothing to look up") }
        val text = "Two of them (see [1]) are here: 3 * 4, which is https or so.\n\n- [x] Milk\n"
        assertEquals(text, text.map { l.add(it.toString()) }.joinToString(""))
        assertEquals("", l.end())
    }

    /** What was taken back does not come again. */
    @Test fun wordsTakenBackAreGone() = runBlocking {
        val l = AnswerLinks { known }
        l.add("See [Alma](https://teeh"); l.drop()
        assertEquals("Fine.", l.add("Fine.") + l.end())
    }

    /** The screen makes no link of what was left. */
    @Test fun nothingLeftBecomesALink() = runBlocking {
        val none = FoundLinks.Known(emptyList())
        val left = app.caboose.share.ChatText.links(cases.filter { "`" !in it.text }.map { AnswerLinks.of(it.text) { none } })
        assertEquals(emptyList<Any>(), left)
    }
}
