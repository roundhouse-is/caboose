package app.caboose.speech

import app.caboose.agent.SavedList
import app.caboose.audio.ReadAloud
import app.caboose.audio.SpeechMaker
import app.caboose.data.one
import app.caboose.net.RhException
import app.caboose.net.RhModel
import app.caboose.net.Unreachable
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WhoSpeaksTest {
    private val both = listOf(Who.Server, Who.Phone)

    @Test fun theServerKeepsItsVoiceAndThePhoneDoesWhatItCannot() {
        assertEquals(both, WhoSpeaks.order(server = true, phone = true, phoneFirst = false)); assertEquals(both.reversed(), WhoSpeaks.order(true, true, true))
        assertEquals(listOf(Who.Phone), WhoSpeaks.order(false, true, false)); assertEquals("a choice for the phone means nothing without a voice", listOf(Who.Server), WhoSpeaks.order(true, false, true))
        assertEquals(emptyList<Who>(), WhoSpeaks.order(false, false, true))
    }
    @Test fun itFollowsTheListTheChoiceAndTheLink() {
        val s = one("http://h"); fun list(vararg kinds: String) = mapOf("first" to SavedList(kinds.map { RhModel(it, it, it, false) }))
        assertEquals(both, WhoSpeaks.now(s, list("text", "speech"), phone = true, down = false)); assertEquals(listOf(Who.Phone), WhoSpeaks.now(s, list("text"), phone = true, down = false))
        assertEquals("not loaded yet", Who.Server, WhoSpeaks.now(s, emptyMap(), phone = true, down = false).first())
        assertEquals(Who.Phone, WhoSpeaks.now(s, list("text", "speech"), phone = true, down = true).first()); assertEquals(Who.Phone, WhoSpeaks.now(s.copy(phoneSpeaks = true), list("text", "speech"), phone = true, down = false).first())
    }

    // ---- the rest of an answer ----

    private fun read(text: String, server: suspend (String) -> String, phone: (suspend (String) -> String)?, fell: (Exception) -> Unit = {}) = runBlocking {
        val heard = mutableListOf<String>(); ReadAloud.read(text, SpeechMaker("v", phone, fell, server)) { heard += it }; heard
    }
    private val long = (1..30).joinToString(" ") { "Sentence number $it is here." }
    private fun core(s: String) = s.filter { it.isLetterOrDigit() }

    @Test fun thePhoneReadsTheRestAndNothingIsLostOrSaidTwice() {
        for (e in listOf(Unreachable(IOException("gone")), RhException("busy", 503), IOException("cut"), RhException("no voice v", 400))) {
            var asked = 0; val told = mutableListOf<Exception>()
            val heard = read(long, { if (++asked > 1) throw e; "S$it" }, { "P$it" }) { told += it }
            assertEquals(core(long), core(heard.joinToString("") { it.drop(1) })); assertEquals('S', heard.first().first()); assertTrue(heard.drop(1).all { it.startsWith("P") })
            assertEquals("the server is not asked again in this answer", 2, asked); assertEquals(listOf(e), told)
        }
    }
    @Test fun aTextTheServerRefusesInEveryFormIsReadByThePhone() {
        val heard = read("One is here. ${"x".repeat(80)} is refused.", { if ("xx" in it) throw RhException("bad", 400); "S$it" }, { "P$it" })
        assertTrue(heard.joinToString("") { it.drop(1) }.filter { it == 'x' }.length == 80); assertTrue(heard.last().startsWith("P"))
    }
    @Test fun whenBothFailTheFirstFaultIsTold() {
        val first = RhException("busy", 503)
        assertSame(first, runCatching { read("Hi.", { throw first }, { throw PhoneSilent("x") }) }.exceptionOrNull())
        assertSame(first, runCatching { read("Hi.", { throw first }, null) }.exceptionOrNull())
    }
    @Test fun thePhonesFaultIsInItsOwnWords() = assertEquals("This phone has no Malayalam voice that works without a connection.", ReadAloud.why(PhoneVoices.missing(Locale("ml")), ""))

    @Test fun theLanguageComesFromAllThatWasSaid() = runBlocking {
        val asked = mutableListOf<String>()
        val l = LanguageSoFar { t -> asked += t; if (t.endsWith("sunny. ")) Locale.ENGLISH else null }
        assertNull(l.of("Ok.")); assertEquals(Locale.ENGLISH, l.of("It is sunny.")); assertEquals(Locale.ENGLISH, l.of("12.")); assertEquals("Ok. It is sunny. 12. ", asked.last())
    }
}
