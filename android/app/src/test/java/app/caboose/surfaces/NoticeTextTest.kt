package app.caboose.surfaces

import app.caboose.surfaces.NoticeText.Mark
import app.caboose.surfaces.NoticeText.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeTextTest {
    private val brief = """
        **Rain at noon** - take the green umbrella.

        - Bus 42 leaves at *8:10*
        - See [the timetable](https://example.org/bus) and `stop 7`
    """.trimIndent()

    @Test fun marksBecomeStyles() {
        val s = NoticeText.shape(brief)
        assertEquals("Rain at noon - take the green umbrella.\n• Bus 42 leaves at 8:10\n• See the timetable and stop 7", s.text)
        assertTrue(Mark(0, 12, Style.Bold) in s.marks)
        val at = s.text.indexOf("8:10")
        assertTrue(Mark(at, at + 4, Style.Italic) in s.marks)
        assertFalse(s.text.contains('*') || s.text.contains('`') || s.text.contains("https"))
    }

    @Test fun headingIsABoldLine() {
        val s = NoticeText.shape("## Tuesday\nTwo things are due.")
        assertEquals("Tuesday\nTwo things are due.", s.text)
        assertEquals(listOf(Mark(0, 7, Style.Bold)), s.marks)
    }

    @Test fun numberedItemsKeepTheirNumbers() =
        assertEquals("1. Water the basil\n2. Call the plumber", NoticeText.plain("1. Water the basil\n2. Call the plumber"))

    @Test fun codeIsPlainText() =
        assertEquals("make tea\nThen rest.", NoticeText.plain("```sh\nmake tea\n```\nThen rest."))

    @Test fun aRuleLeavesNoEmptyLine() = assertEquals("One\nTwo", NoticeText.plain("One\n\n---\n\nTwo"))

    @Test fun lineIsTheFirstSentenceWithoutMarks() {
        assertEquals("Rain at noon - take the green umbrella.", NoticeText.line(brief))
        assertEquals("The parcel is at the depot, e.g. the one on Elm Road.", NoticeText.line("# Parcel\n\nThe parcel is at the depot, e.g. the one on Elm Road. It stays two days."))
    }

    @Test fun headingIsTheLineOnlyWhenThereIsNothingElse() = assertEquals("Parcel", NoticeText.line("# Parcel"))

    @Test fun longLineEndsBetweenWords() {
        val l = NoticeText.line("word ".repeat(80).trim())
        assertTrue(l.length <= NoticeText.LINE)
        assertTrue(l.endsWith("word…"))
    }

    @Test fun cutNeverSplitsAWord() {
        val text = "alpha beta gamma delta epsilon"
        assertEquals("alpha beta…", NoticeText.cut(text, 14))
        assertEquals(text, NoticeText.cut(text, 100))
    }

    @Test fun cutDropsADanglingComma() = assertEquals("one, two…", NoticeText.cut("one, two, three four", 12))

    @Test fun marksStayInsideACutText() {
        val s = NoticeText.shape("**" + "bold ".repeat(10) + "**", 20)
        assertTrue(s.text.endsWith("…"))
        assertTrue(s.text.length <= 20)
        assertTrue(s.marks.all { it.end <= s.text.length - 1 })
    }

    @Test fun oneLongWordIsCutWhereTheRoomEnds() {
        val s = NoticeText.cut("see " + "x".repeat(50), 20)
        assertEquals(20, s.length)
        assertTrue(s.endsWith("…"))
    }

    @Test fun plainTextStaysAsItIs() = assertEquals("It is not done yet.", NoticeText.plain("It is not done yet."))
}
