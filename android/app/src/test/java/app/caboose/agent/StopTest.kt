package app.caboose.agent

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import app.caboose.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Stop ends what a tool started, not only the wait for it. */
class StopTest {
    /** Stops [block] once [running] is complete. */
    private fun stopMs(running: CompletableDeferred<Unit>, block: suspend CoroutineScope.() -> Unit): Long = runBlocking {
        val j = launch(Dispatchers.Default, block = block)
        running.await(); val t0 = System.nanoTime(); j.cancelAndJoin(); (System.nanoTime() - t0) / 1_000_000
    }

    @Test(timeout = 20_000) fun aStopEndsJavaScriptBeforeItsTimeLimit() {
        val running = CompletableDeferred<Unit>()
        val ms = stopMs(running) { Builtins.runJs("while (true) {}") { running.complete(Unit); !isActive } }
        assertTrue("took $ms ms", ms < 2_000)
    }
    /** The page trickles in, so the stop comes in the middle of a read. */
    @Test(timeout = 20_000) fun aStopEndsAPageThatIsStillComing() = MockWebServer().use { s ->
        val asked = CompletableDeferred<Unit>(); val slow = MockResponse().setHeader("Content-Type", "text/plain").setBody("slow words").throttleBody(1, 1, TimeUnit.SECONDS)
        s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = slow.also { asked.complete(Unit) } }
        val ms = stopMs(asked) { Web.page(s.url("/page").toString()) }
        assertTrue("took $ms ms", ms < 1_500)
    }

    @Test fun aStopEndsThePageAndWaitsForThatToFinish() = runTest {
        val running = CompletableDeferred<Unit>(); var ended = false
        val j = launch { orEnd({ delay(20); ended = true }) { running.complete(Unit); awaitCancellation() } }
        running.await(); j.cancelAndJoin(); assertTrue(ended)
    }
    @Test fun aPageThatCouldNotStartIsNotUsedAgain() = runBlocking {
        var ended = false
        assertTrue(runCatching { orEnd({ ended = true }) { error("no start") } }.isFailure); assertTrue(ended)
    }
    @Test fun aScriptThatEndsByItselfKeepsThePage() = runBlocking {
        var ended = false
        assertEquals("4", orEnd({ ended = true }) { "4" }); assertFalse(ended)
    }
}
