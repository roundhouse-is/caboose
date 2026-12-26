package app.caboose

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.io.Closeable
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * For the `quietMs` of an `Rh` whose answers a test queues. After 5 seconds of silence the app looks whether the server is still there. When
 * the machine stood still for that long, the look came first and took the queued answer.
 */
const val NO_LOOK = Long.MAX_VALUE

/**
 * OkHttp's mock server for a machine where another program sends `GET /` to every new port. Such a request gets a 404: it
 * takes no queued answer and is not counted or recorded. So a test that asks for a page gives it a path of its own.
 * With [firstPage] the test answers `GET /` itself, and then also to such a program.
 * A request with no answer left gets a 500 at once, because the chat client waits for an answer without a limit.
 */
class MockWebServer(firstPage: Boolean = false) : Closeable {
    private val server = okhttp3.mockwebserver.MockWebServer()
    private val asked = LinkedBlockingQueue<RecordedRequest>()
    private val count = java.util.concurrent.atomic.AtomicInteger()

    private val answers = LinkedBlockingQueue<MockResponse>()
    private val noneLeft = MockResponse().setResponseCode(500).setBody("The test has no answer left.")

    /** OkHttp has a class for such a queue, but only its own server can read from it. */
    @Volatile var dispatcher: Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) = answers.poll() ?: noneLeft
        override fun peek() = answers.peek() ?: noneLeft
    }
    val requestCount get() = count.get()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!firstPage && request.method == "GET" && request.path == "/") return MockResponse().setResponseCode(404)
                count.incrementAndGet(); asked += request
                return dispatcher.dispatch(request)
            }
            override fun peek() = dispatcher.peek()
            override fun shutdown() = dispatcher.shutdown()
        }
    }

    fun start(port: Int = 0) = server.start(InetAddress.getByName(HERE), port)
    /** By number, because `localhost` is `[::1]` too, where another program may have the same port and never answer. */
    fun url(path: String) = server.url(path).newBuilder().host(HERE).build()
    fun enqueue(response: MockResponse) { answers += response.clone() }
    fun takeRequest(): RecordedRequest = takeRequest(10, TimeUnit.SECONDS) ?: throw AssertionError("The app sent no request.")
    fun takeRequest(timeout: Long, unit: TimeUnit): RecordedRequest? = asked.poll(timeout, unit)
    fun shutdown() = server.shutdown()
    override fun close() = shutdown()

    private companion object { const val HERE = "127.0.0.1" }
}
