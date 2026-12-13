package app.caboose.agent

import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Stop ends what a tool started, not only the wait for it. */
class StopTest {
    private fun stopMs(after: Long, block: suspend CoroutineScope.() -> Unit): Long = runBlocking {
        val j = launch(Dispatchers.Default, block = block)
        delay(after); val t0 = System.nanoTime(); j.cancelAndJoin(); (System.nanoTime() - t0) / 1_000_000
    }

    @Test(timeout = 20_000) fun aStopEndsJavaScriptBeforeItsTimeLimit() {
        val ms = stopMs(300) { Builtins.runJs("while (true) {}") { !isActive } }
        assertTrue("took $ms ms", ms < 2_000)
    }
    /** The page trickles in, so the stop comes in the middle of a read. */
    @Test(timeout = 20_000) fun aStopEndsAPageThatIsStillComing() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setHeader("Content-Type", "text/plain").setBody("slow words").throttleBody(1, 1, TimeUnit.SECONDS))
        val ms = stopMs(800) { Web.page(s.url("/").toString()) }
        assertTrue("took $ms ms", ms < 1_500)
    }

    @Test fun aStopEndsThePageAndWaitsForThatToFinish() = runBlocking {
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
