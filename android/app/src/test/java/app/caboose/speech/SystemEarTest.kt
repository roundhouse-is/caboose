package app.caboose.speech

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SystemEarTest {
    @Test fun aRecognizerThatHangsIsCancelledDestroyedAndTold() = runBlocking {
        val cancelled = AtomicBoolean(false); val destroyed = AtomicBoolean(false)
        val run = object : SystemEar.SystemRun {
            override fun cancel() { cancelled.set(true) }
            override fun destroy() { destroyed.set(true) }
        }
        val started = System.nanoTime()
        val fault = runCatching { SystemEar.hear(limitMs = 80L) { _, _ -> run } }.exceptionOrNull()
        val took = (System.nanoTime() - started) / 1_000_000
        assertTrue(fault is EarFault)
        assertEquals(SystemEar.DID_NOT_HEAR, fault?.message)
        assertTrue("cancelled", cancelled.get()); assertTrue("destroyed", destroyed.get())
        assertTrue("bounded by the timeout, took ${took} ms", took < 2_000)
    }

    @Test fun anAnswerIsReturnedAndTheRecognizerIsDestroyed() = runBlocking {
        val destroyed = AtomicBoolean(false); val cancelled = AtomicBoolean(false)
        val run = object : SystemEar.SystemRun {
            override fun cancel() { cancelled.set(true) }
            override fun destroy() { destroyed.set(true) }
        }
        val text = SystemEar.hear(limitMs = 1_000L) { done, _ -> done("The words"); run }
        assertEquals("The words", text)
        assertTrue(destroyed.get()); assertFalse("not cancelled", cancelled.get())
    }
}
