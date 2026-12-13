package app.caboose.ui

import app.caboose.data.Message
import org.junit.Assert.*
import org.junit.Test

class SpokenTest {
    private fun answer(text: String, kind: String = "text") = Message(conversationId = "c", role = "assistant", content = text, createdAt = 0, kind = kind)

    @Test fun anOfferWaitsForSomebodyWhoListens() {
        assertEquals(10_000L, offerMs(10_000, listens = false))
        assertEquals(60_000L, offerMs(10_000, listens = true))
        assertEquals("the settings of the phone ask for more", 120_000L, offerMs(120_000, listens = true))
    }
    @Test fun aFaultIsNotSpokenAsAnAnswer() {
        assertEquals("Caboose: Two trains.", spokenEnd(answer("**Two** trains.")))
        assertEquals("Did not run. No free slot.", spokenEnd(answer("No free slot.", "error")))
        assertEquals("Caboose: Done.", spokenEnd(answer("")))
    }
    @Test fun aValueIsSpokenWithItsColumn() {
        assertEquals("14:10, Price: 38 euros", spokenRow(listOf("Train", "Price", "Note"), listOf("14:10", "38 euros", "")))
        assertEquals("38 euros", spokenCell("", "38 euros"))
    }
}
