package app.caboose.ui

import org.junit.Assert.assertEquals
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

    @Test fun onlyWebAddressesAreLinks() {
        val s = "[x](javascript:alert(1)) [y](intent://z) [1] file:///a"
        assertEquals(listOf(Run(s)), parseInline(s))
    }

    @Test fun codeAndUnfinishedMarksStayAsTheyAre() {
        assertEquals(listOf(Run("a "), Run("**b** https://a.example", code = true)), parseInline("a `**b** https://a.example`"))
        assertEquals(listOf(Run("2 * 3 ** 4 [x](https://a")), parseInline("2 * 3 ** 4 [x](https://a").let { r -> listOf(Run(r.joinToString("") { it.url?.let { u -> u } ?: it.text })) })
    }
}
