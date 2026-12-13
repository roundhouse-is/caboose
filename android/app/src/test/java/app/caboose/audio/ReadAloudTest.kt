package app.caboose.audio

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ReadAloudTest {
    private fun words(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }

    @Test fun aLongAnswerIsReadToItsEnd() {
        val text = (1..900).joinToString(" ") { if (it % 12 == 0) "word$it." else "word$it" }
        val p = ReadAloud.parts(text)
        assertTrue(p.size > 3); assertTrue(p.all { it.length <= ReadAloud.PART })
        assertEquals(words(text), p.flatMap { words(it) })
        assertTrue(p.dropLast(1).all { it.endsWith(".") })
    }
    @Test fun textWithNoSpacesIsStillRead() {
        val t = "🚂".repeat(1_000)
        assertEquals(t, ReadAloud.parts(t).joinToString("")); assertTrue(ReadAloud.parts(t).none { it.last().isHighSurrogate() })
    }
    @Test fun aShortTextIsOnePartAndAnEmptyOneNone() {
        assertEquals(listOf("Hi."), ReadAloud.parts(" Hi. ")); assertEquals(emptyList<String>(), ReadAloud.parts("  "))
    }
    @Test fun partsPlayInOrderAndTheNextIsMadeMeanwhile() = runBlocking {
        val log = mutableListOf<String>()
        ReadAloud.run(listOf("a", "b", "c"), { log += "make $it"; it }) { log += "play $it"; yield() }
        assertEquals(listOf("play a", "play b", "play c"), log.filter { it.startsWith("play") })
        assertTrue(log.indexOf("make c") < log.indexOf("play c"))
    }
    @Test fun aStopWhileTheSpeechIsBeingMadePlaysNothing() = runBlocking {
        val making = CompletableDeferred<Unit>(); var played = false
        val j = launch { ReadAloud.run(listOf("a", "b"), { making.complete(Unit); awaitCancellation() }) { played = true } }
        making.await(); j.cancelAndJoin(); assertFalse(played)
    }
}
