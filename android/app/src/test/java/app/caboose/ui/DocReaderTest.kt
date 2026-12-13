package app.caboose.ui

import app.caboose.data.Message
import app.caboose.data.VersionHead
import app.caboose.documents.DocLive
import org.junit.Assert.*
import org.junit.Test

class DocReaderTest {
    @Test fun itStandsBesideTheChatWhereBothCanBeRead() {
        assertFalse(DocRules.beside(Win(411, 891, 1f))); assertTrue(DocRules.beside(Win(720, 1000, 1f))); assertFalse(DocRules.beside(Win(1000, 800, 2f))); assertTrue(DocRules.beside(Win(1280, 800, 2f)))
        assertFalse("a phone on its side", DocRules.beside(Win(891, 411, 1f)))
        for (w in 720..1600 step 40) { val d = DocRules.widthDp(Win(w, 900, 1f)); assertTrue("$w: $d", d >= 320 && w - 80 - d >= 320) }
    }

    @Test fun aLongTextIsCutBeforeAHeadingAndBoxesKeepTheirNumber() {
        val b = (1..5).flatMap { s -> listOf(Block.Heading(2, "$s")) + List(15) { Block.Bullet("•", "$it", 0, false) } }
        val p = DocRules.pieces(b); assertEquals(b, p.flatten()); assertTrue(p.drop(1).all { it.first() is Block.Heading }); assertEquals(75, p.sumOf(DocRules::boxes))
    }

    @Test fun theCardSaysWhereItStands() {
        fun live(s: DocLive.State, text: String = "", v: Int = 1) = DocWords.line(DocLive("1", "A", "Three plants", text = text, version = v, state = s))
        assertEquals("Writing", live(DocLive.State.Writing)); assertEquals("Writing, about 2 pages", live(DocLive.State.Writing, "x".repeat(5_000)))
        assertEquals("Three plants", live(DocLive.State.Done)); assertEquals("Version 2. Three plants", live(DocLive.State.Done, v = 2)); assertEquals("Not finished. Three plants", live(DocLive.State.Cut))
        assertEquals("Deleted: B", DocWords.deleted("B")); assertEquals("Deleted: B, with 2 documents", DocWords.deleted("B", 2))
        assertEquals("Document. A. Three plants", DocWords.spoken("A", "Three plants"))
    }

    @Test fun aVersionSaysWhatWasAsked() {
        val h = listOf(Message(conversationId = "c", role = "user", content = "Write it up", createdAt = 1), Message(conversationId = "c", role = "user", content = Quote.join("the part", "Make it shorter"), createdAt = 10))
        assertEquals("Make it shorter", DocRules.why(VersionHead(2, false, 12), h)); assertEquals("Write it up", DocRules.why(VersionHead(1, false, 5), h)); assertEquals("An earlier version again", DocRules.why(VersionHead(3, true, 12), h))
    }

    @Test fun oneCardForEachDocumentOfAnAnswer() {
        val a = DocLive("1.0", "A"); val t = LiveTurn().wrote(a).wrote(a.copy(text = "x", doc = 4)).wrote(DocLive("2.0", "A", doc = 4, text = "xy"))
        assertEquals("xy", t.docs.single().text); assertTrue(t.wrote(DocLive("2.0", "")).docs.isEmpty())
    }
}
