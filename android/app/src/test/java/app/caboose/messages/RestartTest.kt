package app.caboose.messages

import app.caboose.net.Json
import org.junit.Assert.*
import org.junit.Test

/** A button on a draft outlives the process that made the draft. */
class RestartTest {
    private val dana = Contact("c1", "Dana", auto = AutoSend(on = true, instruction = "Say I am driving"))
    private val p = Pending(7, dana, MsgApp.WhatsApp, "0|com.whatsapp|1", null, null, "See you at the clinic at 4?", "On my way", null, 1_000)

    @Test fun theButtonCarriesTheDraftAcrossARestart() {
        val k = Kept.decode(Kept.of(p).encode())!!
        val again = k.pending(7, dana, Original(null, "See you at the clinic at 4?"), 2_000)
        assertEquals("On my way", again.draft); assertEquals(dana, again.contact); assertEquals(p.key, again.key); assertEquals(MsgApp.WhatsApp, again.app)
        assertEquals("See you at the clinic at 4?", again.incoming)
    }

    @Test fun theButtonNeverCarriesWhatThePersonWrote() {
        val s = Kept.of(p).encode()
        assertFalse(s, "clinic" in s); assertFalse(s, "driving" in s)
        assertEquals(setOf("contactId", "name", "app", "key", "draft", "undoSecs"), Json.parseToJsonElement(s).let { it as kotlinx.serialization.json.JsonObject }.keys)
    }

    @Test fun aPersonTakenOffTheListKeepsTheirNameAndNoAutoSend() {
        val again = Kept.of(p).pending(7, null, null, 2_000)
        assertEquals("Dana", again.contact.name); assertFalse(again.contact.auto.on); assertEquals("", again.incoming); assertNull(again.reply)
    }

    @Test fun anOldOrBrokenButtonIsIgnored() { assertNull(Kept.decode(null)); assertNull(Kept.decode("{")) }

    @Test fun anAutoSendIsOfferedAgainUnlessTheMessageWasDealtWith() {
        assertTrue(Restart.offersAgain(Look.Found(Original(null, "")))); assertTrue(Restart.offersAgain(Look.Unsure)); assertFalse(Restart.offersAgain(Look.Gone))
    }

    @Test fun aSendThatFailedSaysSoAndKeepsTheWords() {
        val t = Restart.notSent("Dana", "WhatsApp", "On my way")
        assertTrue(t, "no longer reply to Dana" in t && t.endsWith("On my way"))
    }

    @Test fun aNewProcessDoesNotReuseTheIdOfAnOldNotice() = assertTrue(Drafts.nextId() > 1_000_000)
}
