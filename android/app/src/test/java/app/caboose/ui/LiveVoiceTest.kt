package app.caboose.ui

import app.caboose.audio.Speakable
import app.caboose.audio.SpeechMaker
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class LiveVoiceTest {
    private val said = mutableListOf<String>()

    private fun CoroutineScope.voice(failed: (Exception) -> Unit = { throw it }, play: suspend (String) -> Unit = { synchronized(said) { said += it } }) =
        LiveVoice(this, { Speakable.Stream() }, SpeechMaker("v") { it }, { s, _ -> play(s) }, failed)

    @Test fun itSaysTheSentencesInOrder() = runBlocking {
        val v = voice(); for (p in listOf("One is", " here. Two", " is here. And", " three")) v.add(p)
        v.last(); assertTrue(v.end()); assertEquals(listOf("One is here.", "Two is here.", "And three"), said)
    }
    /** The voice is still at the first sentence when the tag comes: it stops there and goes on with the answer. */
    @Test fun thinkingIsCutShortAndTheAnswerIsSaid() = runBlocking {
        val began = CompletableDeferred<Unit>()
        val v = voice { s -> synchronized(said) { said += s }; if (s.startsWith("Thought")) { began.complete(Unit); awaitCancellation() } }
        withTimeout(5_000) {
            repeat(50) { v.add("Thought $it is long. ") }
            began.await(); v.unsay(); v.add("Hello there. "); v.last(); assertTrue(v.end())
        }
        assertEquals(listOf("Thought 0 is long.", "Hello there."), said)
    }
    @Test fun aPatientVoiceWaitsForTheWholeAnswer() = runBlocking {
        val v = voice(); v.patient = true; v.add("One is here. Two"); delay(100); assertTrue(said.isEmpty())
        v.last(); v.end(); assertEquals(listOf("One is here.", "Two"), said)
    }
    @Test fun aFailureIsToldOnce() = runBlocking {
        var told = 0
        val v = LiveVoice<String>(this, { Speakable.Stream() }, SpeechMaker("v") { throw java.io.IOException("no") }, { _, _ -> }, { told++ })
        v.add("One is here. Two is here. "); v.last(); assertFalse(v.end()); assertEquals(1, told)
    }
}
