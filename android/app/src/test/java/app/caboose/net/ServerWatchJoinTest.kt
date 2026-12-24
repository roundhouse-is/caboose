package app.caboose.net

import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.data.FakePrefs
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.mail.PlainBox
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import app.caboose.ui.ServerWatch
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerWatchJoinTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) }; GatewayLink.all.value = emptyMap() }

    @Test fun aTapAndAnAutomaticCheckJoinTheRunningCheckWithoutCancellingIt() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox()).apply { update { Settings().put(ModelServer("first", "http://home")).put(ModelServer("b", "http://studio")) } }
        val scope = CoroutineScope(Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var asked = 0
        val watch = ServerWatch(scope, prefs) { if (it.id == "b") { asked += 1; started.complete(Unit); gate.await() }; Checked.NoList }
        GatewayLink.set("b", Link.Down)
        val auto = watch.check("b", quiet = true)!!
        withTimeout(5_000) { started.await() }
        val tap = async(start = CoroutineStart.UNDISPATCHED) { watch.await("b", quiet = true) }
        val again = watch.check("b", quiet = true)!!
        assertSame("a tap joins the check that is running", auto, again)
        assertTrue("the running check stays alive", auto.isActive)
        assertEquals("one look only", 1, asked)
        gate.complete(Unit)
        assertEquals(Link.Ok, tap.await())
        assertEquals("one look only", 1, asked)
        scope.cancel()
    }

    @Test fun aNetworkChangeRestartsAHangingCheckAndATapJoinsTheNewOne() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox()).apply { update { Settings().put(ModelServer("first", "http://home")).put(ModelServer("b", "http://studio")).choose(ModelJob.Chat, "auto", "b") } }
        val scope = CoroutineScope(Dispatchers.Default)
        val firstStarted = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        var asked = 0
        val watch = ServerWatch(scope, prefs) { sv ->
            if (sv.id == "b") {
                when (++asked) {
                    1 -> { firstStarted.complete(Unit); firstGate.await(); Checked.NoAnswer }
                    2 -> { secondStarted.complete(Unit); secondGate.await(); Checked.NoList }
                    else -> Checked.NoList
                }
            } else Checked.NoList
        }
        GatewayLink.set("b", Link.Down)
        try {
            watch.check("b", quiet = true)
            withTimeout(5_000) { firstStarted.await() }
            val tap = async(start = CoroutineStart.UNDISPATCHED) { watch.await("b", quiet = true) }
            watch.all(quiet = true, again = true)
            withTimeout(5_000) { secondStarted.await() }
            secondGate.complete(Unit)
            assertEquals("the tap joins the restarted check", Link.Ok, withTimeout(5_000) { tap.await() })
            assertEquals("one look on each network", 2, asked)
        } finally {
            firstGate.complete(Unit); secondGate.complete(Unit); scope.cancel()
        }
    }

    @Test fun aVoicesCallThatNeverAnswersDoesNotHoldTheCheckOrALaterOne() = runBlocking {
        val full = """{"data":[{"id":"chat","modality":"text"},{"id":"tts","modality":"speech"}]}"""
        val voiceReached = CountDownLatch(1)
        val voiceGate = CountDownLatch(1)
        val models = AtomicInteger()
        MockWebServer().use { web ->
            web.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path?.substringBefore('?')) {
                    "/v1/models" -> { models.incrementAndGet(); MockResponse().setBody(full) }
                    "/v1/audio/voices" -> { voiceReached.countDown(); voiceGate.await(10, TimeUnit.SECONDS); MockResponse().setBody("""{"data":[{"id":"alba"}]}""") }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            web.start()
            val prefs = Prefs(FakePrefs(), PlainBox()).apply {
                update { s ->
                    s.copy(servers = listOf(ModelServer("x", web.url("/").toString().trimEnd('/'))))
                        .choose(ModelJob.Chat, "chat", "x")
                        .choose(ModelJob.Tts, "tts", "x")
                }
            }
            val scope = CoroutineScope(Dispatchers.Default)
            val watch = ServerWatch(scope, prefs)
            try {
                assertEquals("the check ends while voices hang", Link.Ok, withTimeout(3_000) { watch.await("x", quiet = true) })
                assertTrue("voices were asked", voiceReached.await(3, TimeUnit.SECONDS))
                val first = models.get()
                assertEquals("a later check runs while voices hang", Link.Ok, withTimeout(3_000) { watch.await("x", quiet = true) })
                assertEquals(first + 1, models.get())
            } finally {
                voiceGate.countDown(); scope.cancel()
            }
        }
    }
}
