package app.caboose.documents

import app.caboose.agent.ResearchJob
import app.caboose.agent.ResearchRun
import app.caboose.data.DocHit
import app.caboose.data.DocItem
import app.caboose.data.Document
import app.caboose.data.Message
import app.caboose.data.around
import app.caboose.data.searchDocuments
import org.junit.Assert.*
import org.junit.Test

class ReportsTest {
    private val text = "# Do ferns like shade?\n\nMost ferns do well in shade [1], and dry out in sun [2].\n\nMore.\n\n## Sources\n1. [Ferns](https://e.org/f), e.org"
    private fun m(id: Long, text: String, kind: String = "text", role: String = "assistant", at: Long = id) = Message(id = id, conversationId = "c", role = role, content = text, createdAt = at, kind = kind)
    private fun run(id: Long, end: Long, status: String = ResearchRun.DONE) = m(id, ResearchJob.encode(ResearchRun("Do ferns like shade?", status, endedAt = end)), ResearchJob.KIND, "system")

    @Test fun theChatGetsTheFirstParagraphWithoutNumbersOfSources() {
        assertEquals("Most ferns do well in shade, and dry out in sun.", Reports.lead(text))
        assertEquals("The report is ready.", Reports.lead("# A\n\n- one"))
        assertTrue(Reports.lead("# A\n\n" + "word ".repeat(400)).length <= 600)
    }

    @Test fun onlyAReportBehindItsResearchIsFound() {
        val at = 5_000_000L
        val all = listOf(run(1, at + 20), m(2, "And?", role = "user", at = at - 100), m(3, text, at = at), m(4, text, at = at + 900_000), m(5, "Short answer", at = at))
        assertEquals(listOf(3L), Reports.old(all).map { it.id })
        assertEquals(emptyList<Message>(), Reports.old(listOf(run(1, at, ResearchRun.FAILED), m(3, text, at = at))))
        assertEquals("written before the research", emptyList<Message>(), Reports.old(listOf(m(1, text, at = at), run(2, at))))
    }

    @Test fun anOldReportIsKnownByItsTime() {
        val d = Document(id = 9, conversationId = "c", name = "Do ferns like shade?", kind = DocKind.MARKDOWN, createdAt = 7, updatedAt = 50)
        assertEquals(9L, Reports.of(m(1, text, at = 7), listOf(d))?.id)
        assertNull("gone, so the message is shown again", Reports.of(m(1, text, at = 7), emptyList()))
        assertNull("the first paragraph of a new one", Reports.of(m(1, Reports.lead(text), at = 7), listOf(d)))
    }

    @Test fun aNameComesBeforeATextAndTheWordsAroundAreShown() {
        fun d(id: Long, name: String, at: Long) = DocItem(id, "c", name, "About it", at, at, "Chat")
        val found = searchDocuments("fern", listOf(d(1, "Plan", 9), d(2, "Fern care", 1), d(3, "Other", 5), d(4, "List", 10)), listOf(DocHit(1, "half **of** the\n- ferns need water eve"), DocHit(2, "x fern y"), DocHit(4, "")))
        assertEquals(listOf(2L, 4L, 1L), found.map { it.first.id })
        assertEquals("", found[0].second); assertEquals("", found[1].second)
        assertEquals("…of the ferns need water…", found[2].second)
        assertEquals("numbers of a chart are no words to read", "…little 6 Water chart…", around("m little 6\n## Water chart\n```chart\n{\"kind\": \"bar\", \"title\": \"Lit"))
        assertEquals("", around("ind\": \"bar\", \"title\": \"Litres of wat"))
    }
}
