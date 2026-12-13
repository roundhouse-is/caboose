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
