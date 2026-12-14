package app.caboose.folders

import app.caboose.share.Piece
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class FolderBookTest {
    private val base = FolderCasesTest()
    private val now = Instant.parse("2027-01-03T10:00:00Z")
    private val all = FolderBook.Part.entries.toSet()
    private fun List<Piece>.table(after: String) = (this[indexOfFirst { it is Piece.Head && it.text == after } + 1] as Piece.Table).rows
    private fun List<Piece>.text() = joinToString("\n") { when (it) { is Piece.Head -> it.text; is Piece.Words -> it.text; is Piece.Table -> it.rows.joinToString("\n") { r -> r.joinToString(" | ") } } }

    @Test fun everyLineNamesWhereItIsFrom() = base.following {
        val s = state(); val l = FolderBook("Laptop repair", "It is late.", s, all, emptySet(), now, base.zone).pieces()
        assertEquals(Piece.Head("Laptop repair", 1), l[0]); assertTrue("from ${s.inside.size} mails." in l.text()); assertEquals("It is late.", (l[l.indexOf(Piece.Head("Where it stands", 2)) + 1] as Piece.Words).text)
        val sources = l.table("Sources"); assertEquals(s.inside.size, sources.size); assertEquals("Mail from Kestrel Laptops, 14 December 2026: Your repair KL-4471902", sources[0][1])
        for (r in l.table("What is still to come") + l.table("Numbers and people") + l.table("Timeline")) assertTrue(r.toString(), r.last().toIntOrNull() in 1..sources.size || r.last().startsWith("Noted by hand"))
        assertEquals(listOf("5 January 2027", "11 January 2027"), l.table("What is still to come").map { it[0] })
        assertTrue("the old day is history", l.table("Timeline").any { it[1] == "Repair ready: 4 January 2027. Changed later" })
        assertEquals("oldest first", l.table("Timeline").first()[0], "14 December 2026")
    }

    @Test fun whatIsNotCheckedIsLeftOutAndSaid() = base.following {
        val s = state(); val doubt = s.timeline.filter { !it.sure } + s.numbers.filter { !it.sure }
        val t = FolderBook("x", "", s, setOf(FolderBook.Part.Dates, FolderBook.Part.Numbers, FolderBook.Part.Timeline), emptySet(), now, base.zone).pieces().text()
        assertTrue("the case has a doubtful entry", doubt.isNotEmpty()); assertTrue(t, "left out because" in t); assertFalse("12 January 2027" in t)
    }

    @Test fun onlyWhatWasChosenIsInIt() = base.following {
        val n = dao.insertMail(FolderPapers.added(id, FolderMail.BILL, "Bill of Kestrel", 1_798_000_000_000, "Amount 17 EUR")); val s = state()
        val little = FolderBook("x", "y", s, emptySet(), emptySet(), now, base.zone); assertTrue(little.chosen.isEmpty())
        assertEquals(listOf("x", "Where it stands", "Sources"), little.pieces().filterIsInstance<Piece.Head>().map { it.text }); assertFalse("Amount 17 EUR" in little.pieces().text()); assertTrue("Paper: Bill of Kestrel, added" in little.pieces().text())
        val book = FolderBook("x", "y", s, setOf(FolderBook.Part.Mails), setOf(n), now, base.zone); val t = book.pieces().text()
        assertEquals(n, book.chosen.single().second.id); assertTrue("Amount 17 EUR" in t); s.inside.forEach { assertTrue(it.text in t) }
    }
}
