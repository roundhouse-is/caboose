package app.caboose.ui

import app.caboose.audio.Speakable
import app.caboose.audio.SpeechMaker
import kotlinx.coroutines.*
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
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
    @Test fun aPatientVoiceWaitsForTheWholeAnswer() = runTest {
        val v = voice(); v.patient = true; v.add("One is here. Two"); advanceUntilIdle(); assertTrue(said.isEmpty())
        v.last(); v.end(); assertEquals(listOf("One is here.", "Two"), said)
    }
    @Test fun aFailureIsToldOnce() = runBlocking {
        var told = 0
        val v = LiveVoice<String>(this, { Speakable.Stream() }, SpeechMaker("v") { throw java.io.IOException("no") }, { _, _ -> }, { told++ })
        v.add("One is here. Two is here. "); v.last(); assertFalse(v.end()); assertEquals(1, told)
    }
    @Test fun aPlaybackFailureClosesStreamsAndIsToldOnce() = runBlocking {
        var told = 0
        val closed = java.util.Collections.synchronizedList(mutableListOf<String>())
        val v = LiveVoice<String>(this, { Speakable.Stream() }, SpeechMaker("v") { it }, { s, _ ->
            if (s.startsWith("One")) throw java.io.IOException("dropped")
        }, { told++ }, { closed += it })
        v.add("One is here. Two is here. Three is here. "); v.last(); assertFalse(v.end())
        assertEquals(1, told)
        assertTrue(closed.contains("One is here."))
    }

    // ---- cards that a model wrote as text ----

    private val card = """{"type": "chart", "title": "Prices. All of them.", "x": ["A", "B"], "series": [{"name": "Price", "y": [1, 2]}]}"""
    private val tall = "{\n  \"type\": \"chart\",\n  \"x\": [\n    \"A\",\n    \"B\"\n  ],\n  \"y\": [1, 2]\n}"
    private fun heard(answer: String, step: Int) = runBlocking { said.clear(); val v = voice(); answer.chunked(step).forEach { v.add(it) }; v.last(); v.end(); said.toList() }

    @Test fun aChartInTheAnswerIsNotReadAloud() {
        for (c in listOf(card, tall)) for (s in listOf("$c", "```json\n$c\n```", "ui_show($c)", "<tool_call>\n{\"name\": \"ui_show\", \"arguments\": $c}\n</tool_call>")) for (step in listOf(1, 4, 37, 5000))
            assertEquals("$step: $s", listOf("Here it is.", "A is cheap."), heard("Here it is.\n\n$s\n\nA is cheap.", step))
    }
    @Test fun aChartThatWasCutOffIsNotReadAloud() = assertEquals(listOf("Here it is."), heard("Here it is.\n" + tall.dropLast(8), 4))
    @Test fun otherBracesAreRead() {
        assertEquals(listOf("The set {1, 2} is small.", "So is {a."), heard("The set {1, 2} is small. So is {a.", 3))
        assertEquals(listOf("Send {\"a\": 1} to it.", "Done."), heard("Send {\"a\": 1} to it. Done.", 3))
    }
}
