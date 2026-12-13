package app.caboose.net

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.Executors

/** Android ends the app when the main thread reads from the network, and closing an answer that was not read to its end reads the rest. */
class NetThreadTest {
    private val srv = MockWebServer()
    private val ui = Executors.newSingleThreadExecutor { Thread(it, "ui") }
    private val touched: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private fun touch() { touched += Thread.currentThread().name.substringBefore(" @") }
    private val http = OkHttpClient.Builder().addInterceptor { c ->
        val r = c.proceed(c.request()); val b = r.body!!
        val src = object : okio.ForwardingSource(b.source()) {
            override fun read(sink: okio.Buffer, byteCount: Long): Long { touch(); return super.read(sink, byteCount) }
            override fun close() { touch(); super.close() }
        }
        r.newBuilder().body(src.buffer().asResponseBody(b.contentType(), b.contentLength())).build()
    }.build()

    @Before fun up() = srv.start()
    @After fun down() { srv.shutdown(); ui.shutdown() }

    private fun onUi(block: suspend () -> Unit) {
        runBlocking(ui.asCoroutineDispatcher()) { block() }
        assertTrue("the answer was never touched", touched.isNotEmpty()); assertFalse(touched.toString(), "ui" in touched)
    }
    private fun call() = http.newCall(Request.Builder().url(srv.url("/")).build())

    @Test fun anAnswerNobodyReadsIsClosedElsewhere() {
        srv.enqueue(MockResponse().setResponseCode(401).setBody("x".repeat(50_000)))
        onUi { assertEquals(401, call().whole { it.code }) }
    }

    @Test fun anAnswerIsClosedElsewhereWhenReadingItFails() {
        srv.enqueue(MockResponse().setBody("x".repeat(50_000)))
        onUi { try { call().await().reading { throw IllegalStateException("no") }; fail() } catch (e: IllegalStateException) { assertEquals("no", e.message) } }
    }

    @Test fun signInReadsItsAnswersElsewhere() {
        val base = srv.url("/").toString().trimEnd('/')
        srv.enqueue(MockResponse().setResponseCode(401).setHeader("WWW-Authenticate", "Bearer resource_metadata=\"$base/prm\"").setBody("x".repeat(50_000)))
        srv.enqueue(MockResponse().setBody("""{"resource":"$base/mcp","authorization_servers":["$base/as"]}"""))
        srv.enqueue(MockResponse().setBody("""{"issuer":"$base/as","authorization_endpoint":"$base/as/a","token_endpoint":"$base/as/t","code_challenge_methods_supported":["S256"]}"""))
        onUi { assertEquals("$base/as", ((OAuthEngine(http).probe("$base/mcp")) as Probe.Protected).discovery.issuer) }
    }
}
