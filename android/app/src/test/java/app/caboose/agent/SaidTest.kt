package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class SaidTest {
    /** One answer as it is shown, from the pieces of each round. */
    private fun shown(vararg rounds: List<String>): String { val s = Said(); return rounds.joinToString("") { r -> s.round(); r.joinToString("") { s.add(it) } } }

    @Test fun twoRoundsAreTwoParagraphs() {
        assertEquals("I look for that information.\n\nAccording to sources, two.", shown(listOf("I look for ", "that information."), listOf("According", " to sources, two.")))
        assertEquals("a round without words adds nothing", "One.\n\nTwo.", shown(listOf("One."), listOf(), listOf("\n", " "), listOf("Two.")))
    }
    @Test fun aBreakOfTheModelIsNotDoubled() {
        assertEquals("One.\n\nTwo.", shown(listOf("One.", "\n", "\n"), listOf("Two.")))
        assertEquals("One.\n\nTwo.", shown(listOf("One.\n"), listOf("\n", "\nTwo.")))
        assertEquals("One. \n\nTwo.", shown(listOf("One. "), listOf(" Two.")))
    }
    @Test fun oneRoundStaysAsItCame() {
        assertEquals("\n One.\n\n\nTwo. ", shown(listOf("\n One.", "\n\n\nTwo. ")))
        assertEquals("the first words need no break", "Two.", shown(listOf(), listOf("Two.")))
    }
    @Test fun takenBackWordsTakeTheirBreakWithThem() {
        val s = Said(); val b = StringBuilder()
        fun add(t: String) { b.append(s.add(t)) }
        s.round(); add("One."); s.round(); add("hmm"); add(" so"); AgentEvent.Unsay(s.unsay()).from(b)
        assertEquals("One.", b.toString())
        add("Two."); assertEquals("One.\n\nTwo.", b.toString())
        val f = Said(); f.round(); f.add("hmm"); assertEquals(3, f.unsay()); assertFalse(f.any); assertEquals("Yes.", f.add("Yes."))
    }

    private fun turn(apart: Boolean, vararg texts: String) = KeptTurn(rounds = texts.map { KeptRound(it, listOf(KeptCall("a", "web_fetch", "{}", "x"))) }, apart = apart)
    @Test fun theLastPartIsFoundBehindTheBreaks() {
        val stored = "I look.\n\nNow the other one.\n\nBoth are cheap.\n\nBuy one."
        val t = turn(true, "I look.", "\n\nNow the other one. ")
        assertEquals("Both are cheap.\n\nBuy one.", t.rest(stored))
        assertEquals("and when the first rounds are not kept any more", "Both are cheap.\n\nBuy one.", KeptTurn("I look.", t.rounds.drop(1), true).rest(stored))
        assertEquals("nothing came after the tools", "", t.rest("I look.\n\nNow the other one."))
        assertEquals("an answer that was changed goes as it is", "I look at it.", t.rest("I look at it."))
        assertEquals("cut off in a round", "I lo", t.rest("I lo"))
    }
    @Test fun theMarkStaysWithTheRow() {
        val t = turn(true, "a", "b".repeat(400), "c")
        assertTrue(KeptTurn.decode(t.encode())!!.apart); assertTrue(t.last(60).apart)
        assertEquals("c", t.last(60).rounds.single().text)
    }
    @Test fun aChatFromBeforeReplaysTheSameBytes() {
        val old = KeptTurn.decode("""{"rounds":[{"text":"I look.","calls":[{"id":"a","name":"web_fetch","args":"{}","result":"x"}]}]}""")!!
        assertEquals("\n\nBoth.", old.rest("I look.\n\nBoth.")); assertEquals("Both.", old.rest("I look.Both."))
    }
}
