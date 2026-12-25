package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTextTest {
    @Test fun listItemsLoseTheirExtraSpacesAndKeepTheirDepth() = assertEquals(
        listOf(Block.Bullet("•", "**One**"), Block.Bullet("•", "under one", 1), Block.Bullet("•", "deeper", 2), Block.Bullet("2.", "under again", 1), Block.Bullet("•", "Two")),
        parseBlocks("*   **One**\n    * under one\n        - deeper\n    2. under again\n* Two"),
    )

    @Test fun aListThatStartsIndentedIsNotDeep() = assertEquals(listOf(0, 0), parseBlocks("  - a\n  - b").map { (it as Block.Bullet).depth })

    @Test fun aNewListStartsAtTheLeft() = assertEquals(listOf(Block.Bullet("1.", "a"), Block.Para("Then:"), Block.Bullet("•", "b")), parseBlocks("1. a\n\nThen:\n\n   - b"))

    @Test fun aBrokenItemIsOneItem() = assertEquals(listOf(Block.Bullet("•", "a long item"), Block.Para("after")), parseBlocks("- a long\n  item\n\nafter"))

    @Test fun headingsRulesAndQuotes() = assertEquals(
        listOf(Block.Heading(4, "Deep"), Block.Rule, Block.Rule, Block.Quote("said\ntwice"), Block.Para("a - b")),
        parseBlocks("#### Deep\n---\n* * *\n> said\n> twice\n\na - b"),
    )

    @Test fun aTableKeepsItsRowsAndLinesUpNumbers() = assertEquals(
        listOf(Block.Para("Here:"), Block.Table(listOf("Name", "Length", "Note"), listOf(listOf("Dr13", "420 m", "a|b"), listOf("**Eurostar**", "400 m", "")), setOf(1)), Block.Para("Done")),
        parseBlocks("Here:\n| Name | Length | Note |\n|:---|:---:|---|\n| Dr13 | 420 m | a\\|b |\n| **Eurostar** | 400 m |\n\nDone"),
    )

    @Test fun pipesAloneAreNoTable() {
        assertEquals(listOf(Block.Para("a | b"), Block.Rule, Block.Para("c")), parseBlocks("a | b\n---\nc"))
        assertEquals(listOf(Block.Para("a | b\nc | d")), parseBlocks("a | b\nc | d"))
    }

    @Test fun linksAreReadInAnyPlace() {
        assertEquals(listOf(Run("See "), Run("the ", url = "https://a.example/x"), Run("page", bold = true, url = "https://a.example/x"), Run(".")), parseInline("See [the **page**](https://a.example/x)."))
        assertEquals(listOf(Run("docs", bold = true, url = "https://a.example")), parseInline("**[docs](https://a.example)**"))
        assertEquals("a bracket in an address", "https://en.wikipedia.org/wiki/Turntable_(rail)", parseInline("[w](https://en.wikipedia.org/wiki/Turntable_(rail))").single().url)
    }

    @Test fun bareAddressesEndBeforeTheSentenceDoes() {
        assertEquals(listOf(Run("("), Run("a.example/x", url = "https://a.example/x/"), Run(").")), parseInline("(https://a.example/x/)."))
        assertEquals(listOf(Run("en.wikipedia.org/wiki/A_(b)", url = "https://en.wikipedia.org/wiki/A_(b)")), parseInline("https://en.wikipedia.org/wiki/A_(b)"))
    }

    private fun words(s: String) = parseInline(s).also { r -> assertTrue("$r", r.all { it.url == null }) }.joinToString("") { it.text }

    @Test fun aLinkTheAppCannotOpenIsItsLabelAndNothingMore() {
        assertEquals("x y [1] file:///a", words("[x](javascript:alert(1)) [y](intent://z) [1] file:///a"))
        assertEquals("See Harbour plan.", words("See [Harbour plan](nowledgemem://memory/5e0c)."))
        assertEquals("several in a row", "(4bf92e1a, 77c0de19)", words("([4bf92e1a](nowledgemem://memory/4bf92e1a-1), [77c0de19](nowledgemem://memory/77c0de19-2))"))
        assertEquals("brackets in the label", "Plan [draft] two", words("[Plan [draft] two](notes://9)"))
        assertEquals("a picture, a title, a path, a place", "chart report up top", words("![chart](attachment:1.png) [report](sandbox:/mnt/r.pdf \"Open\") [up](/docs/a) [top](#top)"))
        assertEquals("spaces in the address", "file", words("[file](<my notes.md>)"))
        assertEquals("", words("[](notes://9)"))
        assertEquals(listOf(Run("the ", bold = true), Run("gate", bold = true, italic = true)), parseInline("**[the *gate*](notes://9)**"))
    }

    /** The label must not become a link of its own when the link it stood for is dropped. */
    @Test fun aLabelThatLooksLikeAnAddressIsNotALinkEither() {
        assertEquals("https://bank.example/login", words("[https://bank.example/login](javascript:alert(1))"))
        assertEquals(listOf(Run("https://bank.example", url = "https://evil.example")), parseInline("[https://bank.example](https://evil.example)"))
    }

    @Test fun bracketsThatAreNoLinkStay() {
        for (s in listOf("a[i](x)", "call[0](this.name)", "[x] (y)", "[ ] todo", "[1], [2]", "[open](notes://9")) assertEquals(s, words(s))
    }

    @Test fun aCallerCanOpenItsOwnAddresses() {
        val s = "[Plan](notes://9) [other](else://1) [web](https://a.example)"
        assertEquals(listOf("Plan" to "notes://9", " other " to null, "web" to "https://a.example"),
            parseInline(s, own = "notes://").fold(mutableListOf<Pair<String, String?>>()) { l, r -> if (l.lastOrNull()?.second == r.url && l.isNotEmpty()) l[l.lastIndex] = l.last().first + r.text to r.url else l += r.text to r.url; l })
    }

    @Test fun otherMarksOfCodeAndAnAddressBetweenAngles() {
        assertEquals(listOf(Block.Code("```\nhttps://a.example", "md"), Block.Para("after")), parseBlocks("~~~md\n```\nhttps://a.example\n~~~\nafter"))
        assertEquals(listOf(Run("a "), Run("b ` c", code = true), Run(" d")), parseInline("a `` b ` c `` d"))
        assertEquals(listOf(Run("a.example/x|y", url = "https://a.example/x|y"), Run(" and "), Run("b.example/a's", url = "https://b.example/a's")), parseInline("<https://a.example/x|y> and https://b.example/a's"))
        // A line inside an address, as in chats from before links were checked. Between cells it is no part of one.
        assertEquals(listOf(Run("a.example/css?family=a|b", url = "https://a.example/css?family=a|b"), Run(" now")), parseInline("https://a.example/css?family=a|b now"))
        assertEquals(listOf("https://a.example/1", "https://a.example/2"), parseInline("https://a.example/1| https://a.example/2|").mapNotNull { it.url })
        assertEquals(listOf(listOf("https://a.example/1", "2")), (parseBlocks("|A|B|\n|---|---|\n|https://a.example/1|2|").single() as Block.Table).rows)
    }

    @Test fun codeAndUnfinishedMarksStayAsTheyAre() {
        assertEquals(listOf(Run("a "), Run("**b** https://a.example", code = true)), parseInline("a `**b** https://a.example`"))
        assertEquals(listOf(Run("2 * 3 ** 4 [x](https://a")), parseInline("2 * 3 ** 4 [x](https://a").let { r -> listOf(Run(r.joinToString("") { it.url?.let { u -> u } ?: it.text })) })
    }

    @Test fun aNoteBehindAnAddressIsNoPartOfIt() = assertEquals(listOf("https://e.org/b"), parseInline("See https://e.org/b.[^1]").mapNotNull { it.url })
}
