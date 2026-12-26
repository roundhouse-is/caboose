package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AnswerPartsTest {
    private fun of(md: String) = pieces(parseBlocks(md))
    private fun bare(md: String) = of(md).joinToString("") { it.text }

    @Test fun paragraphsDoNotRunIntoOneWord() = assertEquals("First one.\n\nSecond one.", rejoin("First one.Second one.", of("First **one**.\n\nSecond one.")))
    @Test fun aPartInsideOneParagraphStaysAsItIs() = assertEquals("cond", rejoin("cond", of("First one.\n\nSecond one.")))
    @Test fun listMarksComeBackExceptTheOneBeforeTheStart() {
        assertEquals("milk\n• eggs\n  • brown", rejoin("milkeggsbrown", of("- milk\n- eggs\n  - brown")))
        assertEquals("two\n3. three", rejoin("twothree", of("1. one\n2. two\n3. three")))
    }
    @Test fun aTableIsCopiedInRowsAndColumns() {
        val md = "| Day | Rain |\n|---|---|\n| Mon | |\n| Tue | 4 mm |"
        assertEquals("Day\tRain\nMon\t\nTue\t4 mm", rejoin(bare(md), of(md)))
    }
    @Test fun aTableThatStandsAsAListIsCopiedAsItIsSeen() {
        val blocks = parseBlocks("| Hotel | Walk | Area | Note |\n|---|---|---|---|\n| Oak | 4 min | | By `Gate 3` |\n| Elm | 9 min | Port | |"); val t = blocks.single() as Block.Table
        assertEquals("Hotel\tWalk\nOak\t4 min\nNote  By Gate 3\nElm\t9 min\nArea  Port", rejoin("HotelWalkOak4 minNote  By Gate 3Elm9 minArea  Port", pieces(blocks, mapOf(t to ListedTables.Drawn(2, head = true, big = false)))))
        assertEquals("Oak\nWalk\n4 min\nNote\nBy Gate 3", rejoin("OakWalk\n4 minNote\nBy Gate 3", pieces(blocks, mapOf(t to ListedTables.Drawn(1, head = false, big = true)))))
    }
    @Test fun aRankAndATitleFromAboveAreCopiedAsTheyAreSeen() {
        fun copy(md: String, bare: String) = parseBlocks(md).let { b -> rejoin(bare, pieces(b, mapOf(b.single() as Block.Table to ListedTables.Drawn(2, head = true, big = false)))) }
        assertEquals("#  Shop\tPrice\n1  Oak\t€7\n2  Elm\t€9", copy("| # | Shop | Price |\n|---|---|---|\n| 1 | Oak | €7 |\n| 2 | Elm | €9 |", "#  ShopPrice1  Oak€72  Elm€9"))
        assertEquals("Day\tFrom\nSaturday\t9:00\nSaturday\t13:00", copy("| Day | From |\n|---|---|\n| Saturday | 9:00 |\n| | 13:00 |", "DayFromSaturday9:00Saturday13:00"))
    }
    @Test fun aLinkCountsWithTheWordsThatAreShown() = assertEquals("See the page\n\nNow", rejoin("See the pageNow", of("See [the page](https://example.org/a)\n\nNow")))
    @Test fun wordsThatStandTwiceAreTakenWhereTheyNeedNoBreak() = assertEquals("ab", rejoin("ab", of("xa\n\nb\n\nab")))
    @Test fun whatIsNotFoundIsLeftAlone() { assertEquals("zzz", rejoin("zzz", of("a"))); assertEquals("", rejoin("", of("a"))) }

    @Test fun aQuoteAndTheTypedWordsComeBackApart() {
        val stored = Quote.join("line one\n\nline > two", "> why?\n\nreally")
        assertEquals("line one\n\nline > two" to "> why?\n\nreally", Quote.split(stored))
        assertEquals("" to "> typed by hand", Quote.split("> typed by hand"))
        assertEquals("hello", Quote.join("", "hello"))
    }
    @Test fun aQuoteSurvivesAnAttachedFile() {
        val (typed, files) = splitDocs(withDocs(Quote.join("part", "why?"), listOf(Attachment.Doc("a.txt", app.caboose.docs.DocText.ofLines("body"))), 0))
        assertEquals("part" to "why?", Quote.split(typed)); assertEquals(listOf("a.txt"), files.map { it.first })
    }
    @Test fun aLongPartIsCutAtAWord() {
        val q = Quote.clip("word ".repeat(400))
        assertEquals(true, q.length <= Quote.MAX + 1 && q.endsWith("word…"))
        assertEquals("short", Quote.clip(" short\n"))
    }
}
