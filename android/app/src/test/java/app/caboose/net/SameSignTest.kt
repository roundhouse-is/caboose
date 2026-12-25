package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.MockWebServer
import app.caboose.agent.Tally
import app.caboose.agent.ask
import app.caboose.data.ModelServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** The reply guard that stops a stream of one sign repeated, fed by the shared vectors and the background helper. */
class SameSignTest {
    private val words = "The model on the server sent only the same sign, again and again. Try again, or pick another model."

    private fun reply(chunks: List<String>): MockResponse {
        val events = chunks.map { c ->
            buildJsonObject {
                put("model", "stand-in")
                put("choices", JsonArray(listOf(buildJsonObject {
                    put("delta", buildJsonObject { put("content", JsonPrimitive(c)) })
                })))
            }.toString()
        } + buildJsonObject {
            put("model", "stand-in")
            put("choices", JsonArray(listOf(buildJsonObject {
                put("delta", buildJsonObject {})
                put("finish_reason", JsonPrimitive("stop"))
            })))
        }.toString()
        return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(events.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
    }

    @Test fun theStreamGuardMatchesTheSharedVectors() = MockWebServer().use { s ->
        s.start()
        val sv = ModelServer("first", s.url("/").toString().trimEnd('/'), key = "k")
        val doc = Json.parseToJsonElement(javaClass.getResource("/same-sign.json")!!.readText()).jsonObject
        val cases = doc.getValue("cases").jsonArray.map { it.jsonObject }
        cases.forEach { c -> s.enqueue(reply(c.getValue("chunks").jsonArray.map { it.jsonPrimitive.content })) }
        for (c in cases) {
            val id = c.getValue("id").jsonPrimitive.content
            val chunks = c.getValue("chunks").jsonArray.map { it.jsonPrimitive.content }
            val text = StringBuilder()
            var unsaid = 0
            val error = runBlocking {
                runCatching {
                    Rh(sv, quietMs = NO_LOOK).chat("auto", JsonArray(emptyList()), null, "s") { ev ->
                        when (ev) {
                            is ChatEvent.Delta -> text.append(ev.text)
                            ChatEvent.Unsaid -> { text.setLength(0); unsaid++ }
                            else -> {}
                        }
                    }
                }.exceptionOrNull()
            }
            if (c.getValue("trips").jsonPrimitive.boolean) {
                assertNotNull("$id trips", error)
                assertEquals("$id words", words, error!!.message)
                assertEquals("$id is taken back", "", text.toString())
                assertTrue("$id sends Unsaid", unsaid >= 1)
            } else {
                assertNull("$id passes", error)
                assertEquals("$id text", chunks.joinToString(""), text.toString())
            }
        }
    }

    @Test fun theStreamClosesWhenTheGuardTripsOnAnEndlessReply() {
        val closed = CountDownLatch(1)
        val accepted = AtomicReference<Socket?>()
        val listener = ServerSocket(0)
        val writer = thread(isDaemon = true, name = "endless-slashes") {
            try {
                listener.accept().also { accepted.set(it) }.use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = socket.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
                    out.flush()
                    val event = "data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive("/".repeat(200))}}}]}\n\n".toByteArray()
                    try {
                        while (true) { out.write(event); out.flush() }
                    } catch (_: IOException) { closed.countDown() }
                }
            } catch (_: IOException) { closed.countDown() }
        }
        try {
            val sv = ModelServer("first", "http://127.0.0.1:${listener.localPort}", key = "k")
            val error = runBlocking {
                runCatching {
                    withTimeout(5_000) {
                        Rh(sv, quietMs = NO_LOOK).chat("auto", JsonArray(emptyList()), null, "s") {}
                    }
                }.exceptionOrNull()
            }
            assertTrue("the guard trips: $error", error is SameSign)
            assertTrue("the endless reply was closed", closed.await(2, TimeUnit.SECONDS))
        } finally {
            listener.close()
            accepted.get()?.close()
            writer.join(1_000)
        }
    }

    @Test fun aBackgroundJobThatTripsIsAFaultAndKeepsNoTitle() = MockWebServer().use { s ->
        s.start()
        s.enqueue(reply(listOf("/".repeat(200))))
        val sv = ModelServer("first", s.url("/").toString().trimEnd('/'), key = "k")
        val error = runBlocking {
            runCatching { Rh(sv, quietMs = NO_LOOK).ask("auto", null, "Name this folder from its first line.", "folder", "background", 80, Tally(1_000)) }.exceptionOrNull()
        }
        assertNotNull("the background call failed as a fault", error)
        assertEquals("exact words", words, error!!.message)
    }
}
