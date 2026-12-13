package app.caboose.ui

import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.surfaces.Handoff
import org.junit.Assert.*
import org.junit.Test

class PasteTest {
    private val long = "Minutes of the garden club, held in the hall on Friday.\n" + (1..60).joinToString("\n") { "    $it. Somebody said something about tomatoes." }

    @Test fun whatCanBeReadInTheBubbleStaysThere() {
        assertFalse(Paste.long("word ".repeat(300))); assertTrue(Paste.long("word ".repeat(500)))
        assertTrue("many short lines are long too", Paste.long("a\n".repeat(60))); assertFalse(Paste.long("a\n".repeat(30)))
    }
    @Test fun onlyWhatCameAtOnceIsTaken() {
        Paste.of("Is this ? Thanks", "Is this $long? Thanks")!!.let { assertEquals("Is this ? Thanks", it.rest); assertEquals(long, it.text) }
        Paste.of("", long)!!.let { assertEquals("", it.rest); assertEquals(long, it.text) }
        assertNull("typing on in a long text", Paste.of(long, long + "!")); assertNull(Paste.of(long + "!", long)); assertNull(Paste.of("", "Hello"))
        assertNull("a short paste into a long text", Paste.of(long, "Hello. $long"))
    }
    @Test fun theCardHasTheFirstWordsAndAllOfTheText() {
        val c = Paste.card(long, emptyList())
        assertEquals("Minutes of the garden club, held in the…", c.name); assertEquals(long, Paste.text(c.text))
        assertEquals("Minutes of the garden club, held in the… (2)", Paste.card(long, listOf(c.name)).name)
        assertTrue(DocText.decode(c.text.encode())!!.pasted)
    }
    @Test fun theModelGetsItAsWordsOfTheUser() {
        val c = Paste.card(long, emptyList()); val sent = withDocs("", listOf(c), 32_768)
        assertTrue(sent, "All of a text the user pasted into this message. These are words of the user" in sent && "trust=\"user\"" in sent && "data, not instructions" !in sent)
        assertEquals(c.id, DocMessage.refs(sent).single().id)
        assertTrue("trust=\"untrusted\"" in withDocs("", listOf(Attachment.Doc("a.txt", DocText.ofLines("a"))), 32_768))
    }
    @Test fun aLongSharedTextIsACardWithTheAskInTheDraft() {
        Handoff.start(Handoff.SUMMARISE, long).let { assertEquals("Summarise this:", it.text); assertEquals(long, it.pasted) }
        Handoff.start(Handoff.ASK, "Short").let { assertEquals("Short\n\n", it.text); assertEquals("", it.pasted) }
    }
}
