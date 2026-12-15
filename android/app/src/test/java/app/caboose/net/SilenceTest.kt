package app.caboose.net

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SilenceTest {
    @Test fun silenceIsToldOnceAndEndsWithTheNextByte() = runTest {
        val told = mutableListOf<Boolean>()
        val heard = MutableStateFlow(0L)
        val s = Silence(90_000) { told += it }
        val job = launch { s.watch(heard) { testScheduler.currentTime } }
        advanceTimeBy(60_000); heard.value = testScheduler.currentTime; runCurrent()
        advanceTimeBy(89_000); runCurrent()
        assertEquals("each byte starts the time again", emptyList<Boolean>(), told)
        advanceTimeBy(2_000); runCurrent()
        assertEquals(listOf(true), told)
        advanceTimeBy(600_000); runCurrent()
        assertEquals("the request goes on, and it is told once", listOf(true), told)
        heard.value = testScheduler.currentTime; runCurrent()
        assertEquals(listOf(true, false), told)
        advanceTimeBy(91_000); runCurrent(); job.cancel(); runCurrent()
        assertEquals("a request that ends while silent clears it", listOf(true, false, true, false), told)
    }
    @Test fun theLineSaysHowLong() {
        assertEquals("Nothing from the server for 1 min 30 s", Silence.LINE)
        assertEquals("45 s", Silence.words(45_000)); assertEquals("2 min", Silence.words(120_000))
    }
}
