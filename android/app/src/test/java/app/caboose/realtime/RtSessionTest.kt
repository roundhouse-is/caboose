package app.caboose.realtime

import app.caboose.MockWebServer
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A stand-in realtime server that speaks OpenAI's GA events. [script] answers each event the app sends, by its type.
 * What came in is kept, except the sound, of which only the number of parts is.
 */
class RealtimeStandIn(private val script: RealtimeStandIn.(type: String, e: JsonObject, ws: WebSocket) -> Unit) : WebSocketListener() {
    val got = CopyOnWriteArrayList<JsonObject>()
    @Volatile var parts = 0
    /** Parts that were not silence. */
    @Volatile var sounds = 0
    @Volatile var auth = ""
    val server = MockWebServer().apply { start() }
    val url get() = server.url("/").toString().trimEnd('/')

    fun upgrade() = server.enqueue(MockResponse().withWebSocketUpgrade(this))
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    @Volatile private var open: WebSocket? = null
    /** The app has heard that the server closed. */
    val closed = CompletableDeferred<Unit>()
    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.complete(Unit) }
    /** The network goes away. */
    fun drop() { open?.close(1011, null) }
    override fun onOpen(webSocket: WebSocket, response: Response) { open = webSocket; webSocket.send(ev("session.created") { putJsonObject("session") { put("id", "s1") } }) }
    override fun onMessage(webSocket: WebSocket, text: String) {
        val e = Json.parseToJsonElement(text).jsonObject; val type = e["type"]!!.jsonPrimitive.content
        if (type == "input_audio_buffer.append") { parts++; if (Base64.getDecoder().decode(e["audio"]!!.jsonPrimitive.content).any { it != 0.toByte() }) sounds++ } else got += e
        script(type, e, webSocket)
    }
    fun types() = got.map { it["type"]!!.jsonPrimitive.content }

    companion object {
        fun ev(type: String, body: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject { put("type", type); body() }.toString()
        val SOUND: String = Base64.getEncoder().encodeToString(ByteArray(4_800))
        /** An answer, after the spoken turn that asked for it when [heard] is not null, as a server sends them once it heard the end of speech. */
        fun answer(ws: WebSocket, heard: String?, words: String, rid: String = "r1", item: String = "i1") {
            if (heard != null) {
                ws.send(ev("input_audio_buffer.speech_started") { put("item_id", "u1") })
                ws.send(ev("input_audio_buffer.speech_stopped") { put("item_id", "u1") })
                ws.send(ev("conversation.item.input_audio_transcription.completed") { put("item_id", "u1"); put("transcript", heard) })
            }
            ws.send(ev("response.created") { putJsonObject("response") { put("id", rid) } })
            ws.send(ev("response.output_item.added") { put("response_id", rid); putJsonObject("item") { put("id", item); put("type", "message") } })
            ws.send(ev("response.output_audio.delta") { put("response_id", rid); put("item_id", item); put("delta", SOUND) })
            ws.send(ev("response.output_audio_transcript.delta") { put("response_id", rid); put("item_id", item); put("delta", words) })
            ws.send(ev("response.done") { putJsonObject("response") { put("id", rid); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "message"); put("id", item) } } } })
        }
    }
}

class RtSessionTest {
    private val stands = mutableListOf<RealtimeStandIn>()
    @After fun close() { stands.forEach { it.server.shutdown() } }
    private fun stand(script: RealtimeStandIn.(String, JsonObject, WebSocket) -> Unit) = RealtimeStandIn(script).also { stands += it; it.upgrade() }

    private class Source(val parts: Int = 3, override val headset: Boolean = false) : RtSource {
        override suspend fun run(part: (ByteArray) -> Unit) { repeat(parts) { part(ByteArray(1_920)) }; awaitCancellation() }
    }
    private class Sink(val heard: Long = 0) : RtSink {
        val played = CopyOnWriteArrayList<Int>(); @Volatile var stopped = 0; val first = CompletableDeferred<Unit>()
        // One that is still heard has not played all.
        override fun play(pcm: ByteArray) { played += pcm.size; first.complete(Unit); if (heard == 0L) Thread { drained() }.start() }
        override fun stop() { stopped++ }
        override fun mark() {}
        override fun playedMs() = heard
        override val playing get() = heard > 0 && played.isNotEmpty() && stopped == 0
        override var drained: () -> Unit = {}
        override val outDb = -100f
        val ducks = CopyOnWriteArrayList<Boolean>()
        override fun duck(on: Boolean) { ducks += on }
    }
    private class Host(val results: (RtCall) -> String = { "" }, val tail: () -> String = { "Now: 10:00." }, val seen: (RtTalk) -> Unit = {}) : RtHost {
        val saved = LinkedBlockingQueue<RtTurn>(); val asked = CopyOnWriteArrayList<RtCall>(); val reheard = LinkedBlockingQueue<Pair<String, String>>()
        override suspend fun tail() = tail.invoke()
        override suspend fun run(calls: List<RtCall>) = calls.map { asked += it; it.callId to results(it) }
        override suspend fun saved(turn: RtTurn) { saved += turn }
        override suspend fun reheard(key: String, user: String) { reheard += key to user }
        override fun changed(talk: RtTalk, playing: Boolean) { seen(talk) }
        override fun muted() = false
        val said = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun say(words: String) { said += words }
    }
    private val config = RtConfig("You are Caboose.", JsonArray(emptyList()), listOf("user" to "Hi", "assistant" to "Hello."), maxRounds = 3, transcribe = "whisper-1")
    private fun session(s: RealtimeStandIn, host: RtHost, sink: RtSink = Sink(), openMs: Long = RtSession.OPEN_MS, source: RtSource = Source(), lostMs: Long = app.caboose.realtime.RtWire.LOST_MS) = RtSession(s.url, "rh-test", "lfm3-audio-2b", config, source, sink, host, openMs = openMs, lostMs = lostMs)

    @Test fun aSpokenTurnIsAnsweredPlayedAndSaved() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 1) RealtimeStandIn.answer(ws, "What time is it?", "It is ten.")
            }
        }
        val host = Host(); val sink = Sink()
        val job = async(Dispatchers.IO) { session(s, host, sink).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        withTimeout(BOUND * 1_000) { while ("conversation.item.create" !in s.types()) yield() }
        job.cancel()
        assertEquals(RtTurn("What time is it?", "It is ten.", emptyList(), false, "u1"), turn)
        assertEquals(listOf(4_800), sink.played.toList())
        val req = s.server.takeRequest()
        assertEquals("/v1/realtime?model=lfm3-audio-2b", req.path)
        assertEquals("Bearer rh-test", req.getHeader("Authorization"))
        assertEquals(listOf("session.update", "conversation.item.create"), s.types().take(2))
        assertEquals("whisper-1", s.got[0]["session"]!!.jsonObject["audio"]!!.jsonObject["input"]!!.jsonObject["transcription"]!!.jsonObject["model"]!!.jsonPrimitive.content)
        assertTrue(s.parts >= 1)
    }

    /** The screen stayed on "Thinking" for good: the server refused the answer, and nothing followed. */
    @Test fun anErrorInPlaceOfTheAnswerEndsInAPlainSentence() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated") { putJsonObject("session") { putJsonObject("audio") { putJsonObject("input") { putJsonObject("turn_detection") { put("type", "server_vad"); put("create_response", false) } } } } })
                "input_audio_buffer.append" -> if (parts == 1) for (t in listOf("speech_started", "speech_stopped", "committed")) ws.send(RealtimeStandIn.ev("input_audio_buffer.$t") { put("item_id", "u1") })
                "response.create" -> ws.send(RealtimeStandIn.ev("error") { putJsonObject("error") { put("type", "invalid_request_error"); put("message", "only user messages and function call outputs are supported") } })
            }
        }
        val host = Host()
        val job = async(Dispatchers.IO) { session(s, host, lostMs = 50).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        job.cancel()
        assertEquals(RtTurn(RtTalk.SPOKEN, RtWire.LOST, emptyList(), false, "u1", app = true), turn)
        assertEquals(listOf(RtWire.LOST), host.said.toList())
    }

    @Test fun aServerThatWaitsToBeAskedIsAskedAfterTheTailAndALateTranscriptReachesTheSavedTurn() = runBlocking {
        val socket = CompletableDeferred<WebSocket>()
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated") { putJsonObject("session") { putJsonObject("audio") { putJsonObject("input") { putJsonObject("turn_detection") { put("type", "server_vad"); put("create_response", false) } } } } })
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started") { put("item_id", "u1") })
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.committed") { put("item_id", "u1") })
                }
                "response.create" -> { RealtimeStandIn.answer(ws, null, "Yes."); socket.complete(ws) }
            }
        }
        // A tail that fails is an empty one: the answer is still asked for.
        val host = Host(tail = { error("no clock") })
        val job = async(Dispatchers.IO) { session(s, host).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        socket.await().send(RealtimeStandIn.ev("conversation.item.input_audio_transcription.completed") { put("item_id", "u1"); put("transcript", "Is it on?") })
        val late = withContext(Dispatchers.IO) { host.reheard.poll(BOUND, TimeUnit.SECONDS) }
        job.cancel()
        assertEquals(RtTurn(RtTalk.SPOKEN, "Yes.", emptyList(), false, "u1"), turn)
        assertEquals("u1" to "Is it on?", late)
        // No tail, since it failed, and the answer.
        assertEquals(listOf("session.update", "response.create"), s.types())
    }

    @Test fun aCallOnAFragmentIsNotRunAndNothingLeavesThePhone() = runBlocking {
        val s = stand { type, e, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started") { put("item_id", "u1") })
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.committed") { put("item_id", "u1") })
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.done") { putJsonObject("response") { put("id", "r1"); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "function_call"); put("call_id", "c1"); put("name", "ask"); put("arguments", "{\"question\":\"heating sensor fallback\"}") } } } })
                    ws.send(RealtimeStandIn.ev("conversation.item.input_audio_transcription.completed") { put("item_id", "u1"); put("transcript", "Oh,") })
                }
                "response.create" -> RealtimeStandIn.answer(ws, null, "Yes?", "r2", "i2")
            }
        }
        val host = Host()
        val job = async(Dispatchers.IO) { session(s, host).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        job.cancel()
        assertEquals(emptyList<RtCall>(), host.asked.toList())
        val out = s.got.first { it["item"]?.jsonObject?.get("type")?.jsonPrimitive?.content == "function_call_output" }["item"]!!.jsonObject
        assertEquals(RtWire.FRAGMENT, out["output"]!!.jsonPrimitive.content)
        assertEquals(RtTurn("Oh,", "Yes?", emptyList(), false, "u1"), turn)
    }

    @Test fun aToolCallGoesToTheHostAndItsResultBack() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started"))
                    ws.send(RealtimeStandIn.ev("conversation.item.input_audio_transcription.completed") { put("transcript", "Time in Tokyo?") })
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.done") { putJsonObject("response") { put("id", "r1"); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "function_call"); put("call_id", "c1"); put("name", "clock"); put("arguments", "{\"zone\":\"Asia/Tokyo\"}") } } } })
                }
                "response.create" -> RealtimeStandIn.answer(ws, null, "It is ten in Tokyo.", "r2", "i2")
            }
        }
        val host = Host(results = { "10:00" })
        val job = async(Dispatchers.IO) { session(s, host).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        job.cancel()
        assertEquals(listOf("clock"), host.asked.map { it.name })
        val out = s.got.first { it["item"]?.jsonObject?.get("type")?.jsonPrimitive?.content == "function_call_output" }["item"]!!.jsonObject
        assertEquals("c1" to "10:00", out["call_id"]!!.jsonPrimitive.content to out["output"]!!.jsonPrimitive.content)
        assertEquals(listOf(RtCall("c1", "clock", "{\"zone\":\"Asia/Tokyo\"}", "10:00")), turn!!.calls)
    }

    /** The server hears a word begin just as the look-up does, and what the person says then stays on the phone: only silence ends that word for the server. */
    @Test fun aWordThatBeginsWithTheLookUpDoesNotKeepItsAnswerBack() = runBlocking {
        val run = CompletableDeferred<Unit>(); var quiet = 0; var asked = 0; var begun = false; val word = CompletableDeferred<Unit>()
        val s = stand { type, e, ws ->
            fun said(id: String, words: String) {
                ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_stopped") { put("item_id", id) })
                ws.send(RealtimeStandIn.ev("input_audio_buffer.committed") { put("item_id", id) })
                ws.send(RealtimeStandIn.ev("conversation.item.input_audio_transcription.completed") { put("item_id", id); put("transcript", words) })
            }
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated") { putJsonObject("session") { putJsonObject("audio") { putJsonObject("input") { putJsonObject("turn_detection") { put("create_response", false) } } } } })
                "input_audio_buffer.append" -> if (parts == 1) { ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started") { put("item_id", "u1") }); said("u1", "Time in Tokyo?") }
                    else if (begun && Base64.getDecoder().decode(e["audio"]!!.jsonPrimitive.content).all { it == 0.toByte() } && ++quiet == 13) said("u2", "Hm")
                "response.create" -> if (++asked == 1) {
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.done") { putJsonObject("response") { put("id", "r1"); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "function_call"); put("call_id", "c1"); put("name", "clock"); put("arguments", "{\"zone\":\"Asia/Tokyo\"}") } } } })
                    begun = true; ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started") { put("item_id", "u2") })
                } else RealtimeStandIn.answer(ws, null, "It is ten in Tokyo.", "r2", "i2")
            }
        }
        val host = Host(results = { runBlocking { run.await() }; "10:00" }, seen = { if (it.asking && it.listens) word.complete(Unit); if (it.speaks) run.complete(Unit) })
        val room = object : RtSource { override val headset = false; override suspend fun run(part: (ByteArray) -> Unit) {
            var loud = 0
            while (true) { val on = word.isCompleted && ++loud in 10..30; part(ByteArray(1_920) { if (it % 2 == 1) (if (on) 20 else 0).toByte() else 1 }); delay(2) }
        } }
        val job = async(Dispatchers.IO) { session(s, host, source = room).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        job.cancel()
        assertEquals("It is ten in Tokyo.", turn?.assistant)
    }

    /** The server hangs while somebody speaks, its socket stays open. The session ends by itself, with a proper close, so its place is free. */
    @Test fun aServerThatStopsWithoutAWordIsLeft() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 1) ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started") { put("item_id", "u1") })
            }
        }
        val room = object : RtSource { override val headset = true; override suspend fun run(part: (ByteArray) -> Unit) { while (true) { part(ByteArray(1_920)); delay(2) } } }
        val end = withTimeoutOrNull(BOUND * 1_000) { withContext(Dispatchers.IO) { session(s, Host(), source = room).run() } }
        assertEquals(RtEnd.Stopped(RtProbe.SILENT), end)
        withTimeout(BOUND * 1_000) { s.closed.await() }
    }

    /** Half a minute of a television in the room during a look-up. All of it goes to the server, and most of it not at once. */
    @Test fun keptSpeechGoesToTheServerWholeAndNotInOneBurst() = runBlocking {
        var asked = 0; val at = CopyOnWriteArrayList<Long>(); var ms = 0L; val all = CompletableDeferred<Unit>(); val spoken = CompletableDeferred<Unit>()
        val s = stand { type, e, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated") { putJsonObject("session") { putJsonObject("audio") { putJsonObject("input") { putJsonObject("turn_detection") { put("create_response", false) } } } } })
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started") { put("item_id", "u1") }); ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_stopped") { put("item_id", "u1") })
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.committed") { put("item_id", "u1") })
                    ws.send(RealtimeStandIn.ev("conversation.item.input_audio_transcription.completed") { put("item_id", "u1"); put("transcript", "Time in Tokyo?") })
                } else {
                    val pcm = Base64.getDecoder().decode(e["audio"]!!.jsonPrimitive.content)
                    if (pcm.size > 1 && pcm[1] == 20.toByte()) { at += System.nanoTime() / 1_000_000; ms += pcm.size / 48; if (ms >= 29_000) all.complete(Unit) }
                }
                "response.create" -> if (++asked == 1) {
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.done") { putJsonObject("response") { put("id", "r1"); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "function_call"); put("call_id", "c1"); put("name", "clock"); put("arguments", "{\"zone\":\"Asia/Tokyo\"}") } } } })
                } else RealtimeStandIn.answer(ws, null, "It is ten in Tokyo.", "r2", "i2")
            }
        }
        val runs = CompletableDeferred<Unit>()
        val host = Host(results = { runs.complete(Unit); runBlocking { spoken.await() }; "10:00" })
        val room = object : RtSource { override val headset = false; override suspend fun run(part: (ByteArray) -> Unit) {
            var n = 0
            while (true) { val on = runs.isCompleted && ++n in 26..1_000 && n % 5 != 0; if (n > 1_030) spoken.complete(Unit); part(ByteArray(1_920) { if (it % 2 == 1) (if (on) 20 else 0).toByte() else 1 }); delay(1) }
        } }
        val job = async(Dispatchers.IO) { session(s, host, source = room).run() }
        withTimeoutOrNull(BOUND * 1_000) { all.await() }
        job.cancel()
        assertTrue("only $ms ms came", ms >= 29_000)
        assertTrue("in ${at.last() - at.first()} ms", at.last() - at.first() >= 4_000)
    }

    @Test fun aSentenceOrTwoOfKeptSoundWaitsForNothing() {
        val p = RtPace(); var now = 5_000L
        assertEquals(0, (1..250).sumOf { p.wait(40, now) })
        assertEquals("the next second at four times its pace", 250L, p.wait(1_000, now))
        now += 3_000; assertEquals("room again after a while", 0, p.wait(5_000, now))
    }

    @Test fun onlyQuietWithoutAWordFromTheServerCounts() {
        val n = RtWire.GONE_MS / RtWire.PART_MS
        assertEquals("somebody speaks on", false, RtGone().let { g -> (0..3 * n).any { g.hear(true, 1, false) } })
        assertEquals("the server heard nobody", false, RtGone().let { g -> (0..3 * n).any { g.hear(false, 1, true) } })
        assertEquals("the server still talks", false, RtGone().let { g -> (0..3 * n).any { g.hear(true, it / (n / 2), true) } })
        assertEquals("gone", true, RtGone().let { g -> (0..n + 1).any { g.hear(true, 1, true) } })
    }

    /** A television that goes on: the answer to the look-up comes after [RtWire.WAIT_MS], and not after the 60 s that words may take. */
    @Test fun aTelevisionDoesNotKeepTheAnswerBackForLong() = runBlocking {
        val n = java.util.concurrent.atomic.AtomicInteger(); val from = java.util.concurrent.atomic.AtomicInteger(); var asked = 0; var told = 0
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated") { putJsonObject("session") { putJsonObject("audio") { putJsonObject("input") { putJsonObject("turn_detection") { put("create_response", false) } } } } })
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started") { put("item_id", "u1") }); ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_stopped") { put("item_id", "u1") })
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.committed") { put("item_id", "u1") })
                    ws.send(RealtimeStandIn.ev("conversation.item.input_audio_transcription.completed") { put("item_id", "u1"); put("transcript", "Time in Tokyo?") })
                }
                "response.create" -> if (++asked == 1) {
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.done") { putJsonObject("response") { put("id", "r1"); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "function_call"); put("call_id", "c1"); put("name", "clock"); put("arguments", "{\"zone\":\"Asia/Tokyo\"}") } } } })
                } else { told = n.get() - from.get(); RealtimeStandIn.answer(ws, null, "It is ten in Tokyo.", "r2", "i2") }
            }
        }
        val runs = CompletableDeferred<Unit>(); val speaks = CompletableDeferred<Unit>()
        val host = Host(results = { runs.complete(Unit); runBlocking { speaks.await() }; from.set(n.get()); "10:00" })
        val room = object : RtSource { override val headset = false; override suspend fun run(part: (ByteArray) -> Unit) {
            var loud = 0
            while (true) { val on = runs.isCompleted && n.incrementAndGet() > 25 && n.get() % 5 != 0; if (on && ++loud == 20) speaks.complete(Unit); part(ByteArray(1_920) { if (it % 2 == 1) (if (on) 20 else 0).toByte() else 1 }); delay(2) }
        } }
        val job = async(Dispatchers.IO) { session(s, host, source = room).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        job.cancel()
        assertEquals("It is ten in Tokyo.", turn?.assistant)
        assertTrue("told after $told parts", told in 300..500)
    }

    @Test fun speakingOverAnAnswerTruncatesAndCancelsIt() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.output_item.added") { putJsonObject("item") { put("id", "i1"); put("type", "message") } })
                    ws.send(RealtimeStandIn.ev("response.output_audio.delta") { put("response_id", "r1"); put("item_id", "i1"); put("delta", RealtimeStandIn.SOUND) })
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started"))
                }
                "response.cancel" -> ws.send(RealtimeStandIn.ev("response.done") { putJsonObject("response") { put("id", "r1"); put("status", "cancelled") } })
            }
        }
        val host = Host(); val sink = Sink(heard = 40)
        val job = async(Dispatchers.IO) { session(s, host, sink).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        // Counted before the end: the session stops the sound again as it ends, on its own thread.
        val stops = sink.stopped
        job.cancel()
        val cut = s.got.first { it["type"]!!.jsonPrimitive.content == "conversation.item.truncate" }
        assertEquals("i1", cut["item_id"]!!.jsonPrimitive.content)
        assertEquals(40L, cut["audio_end_ms"]!!.jsonPrimitive.long)
        assertTrue(s.types().indexOf("response.cancel") > s.types().indexOf("conversation.item.truncate"))
        assertEquals(1, stops)
        assertTrue(turn!!.cut)
    }

    @Test fun aTapSpeaksOverWhereThePhoneCannotHearOverTheAnswer() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.output_item.added") { putJsonObject("item") { put("id", "i1"); put("type", "message") } })
                    ws.send(RealtimeStandIn.ev("response.output_audio.delta") { put("response_id", "r1"); put("item_id", "i1"); put("delta", RealtimeStandIn.SOUND) })
                }
                "response.cancel" -> ws.send(RealtimeStandIn.ev("response.done") { putJsonObject("response") { put("id", "r1"); put("status", "cancelled") } })
            }
        }
        val host = Host(); val sink = Sink(heard = 40)
        val session = session(s, host, sink, source = Source())
        assertTrue(session.tapToSpeak)
        val job = async(Dispatchers.IO) { session.run() }
        withTimeout(BOUND * 1_000) { sink.first.await() }
        session.interrupt()
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        val stops = sink.stopped
        job.cancel()
        assertEquals(40L, s.got.first { it["type"]!!.jsonPrimitive.content == "conversation.item.truncate" }["audio_end_ms"]!!.jsonPrimitive.long)
        assertTrue("response.cancel" in s.types())
        assertEquals(1, stops)
        assertTrue(turn!!.cut)
    }

    /** A loudspeaker that plays all the time, and a microphone that hears it back as loud as [db]; then, once [after] completes, [then]. */
    private class Echo(val db: Double = -26.0, val parts: Int = 30, val after: CompletableDeferred<Unit>? = null, val then: List<Double> = List(20) { -5.0 }) : RtSource {
        override val headset = false
        private fun part(db: Double): ByteArray { val amp = (32768 * Math.pow(10.0, db / 20)).toInt(); return ByteArray(1_920) { i -> if (i % 2 == 0) (amp and 0xff).toByte() else (amp shr 8).toByte() } }
        override suspend fun run(part: (ByteArray) -> Unit) {
            repeat(parts) { part(part(db)) }
            after?.let { it.await(); then.forEach { part(part(it)) } }
            awaitCancellation()
        }
    }

    @Test fun theAnswersEchoGoesAsSilenceAndLeavesTheAnswerWhole() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 20) {
                    RealtimeStandIn.answer(ws, "What is Staan?", "Staan is a European search API.")
                    // The server took the answer's sound for speech: what a phone without a working echo canceller would let through.
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.speech_started") { put("item_id", "u2") })
                    ws.send(RealtimeStandIn.ev("input_audio_buffer.committed") { put("item_id", "u2") })
                    ws.send(RealtimeStandIn.ev("conversation.item.input_audio_transcription.completed") { put("item_id", "u2"); put("transcript", "Stand.") })
                }
            }
        }
        val host = Host(); val inner = Sink(heard = 40); val sink = object : RtSink by inner { override val outDb = -20f }
        val job = async(Dispatchers.IO) { session(s, host, sink, source = Echo()).run() }
        withTimeout(BOUND * 1_000) { while ("conversation.item.delete" !in s.types()) yield() }
        assertTrue(host.saved.isEmpty())
        // Joined, so the one stop the session makes as it ends has been made, and no other can come after.
        job.cancelAndJoin()
        assertEquals(0, s.sounds)
        assertEquals("u2", s.got.first { it["type"]!!.jsonPrimitive.content == "conversation.item.delete" }["item_id"]!!.jsonPrimitive.content)
        // The answer played on until the end: nothing stopped, truncated or cancelled it.
        assertEquals(1, inner.stopped)
        assertTrue(s.types().none { it == "conversation.item.truncate" || it == "response.cancel" || it == "response.create" })
        assertEquals("ending Live keeps the turn of the person, and nothing of the echo", listOf("What is Staan?"), host.saved.map { it.user })
    }

    @Test fun aLoudVoiceOverTheAnswerStopsIt() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.output_item.added") { putJsonObject("item") { put("id", "i1"); put("type", "message") } })
                    ws.send(RealtimeStandIn.ev("response.output_audio.delta") { put("response_id", "r1"); put("item_id", "i1"); put("delta", RealtimeStandIn.SOUND) })
                    ws.send(RealtimeStandIn.ev("response.output_audio_transcript.delta") { put("response_id", "r1"); put("item_id", "i1"); put("delta", "It is ten past six.") })
                }
                "response.cancel" -> ws.send(RealtimeStandIn.ev("response.done") { putJsonObject("response") { put("id", "r1"); put("status", "cancelled") } })
            }
        }
        val host = Host(); val inner = Sink(heard = 40); val sink = object : RtSink by inner { override val outDb = -20f }
        val job = async(Dispatchers.IO) { session(s, host, sink, source = Echo(after = inner.first)).run() }
        val turn = withContext(Dispatchers.IO) { host.saved.poll(BOUND, TimeUnit.SECONDS) }
        // Joined, so the stop the session makes as it ends is counted with the one that cut the answer.
        job.cancelAndJoin()
        assertTrue("conversation.item.truncate" in s.types() && "response.cancel" in s.types())
        // Turned down when the guard opened, and up again when it was sure and the answer stopped.
        assertEquals(listOf(true, false), inner.ducks.toList())
        assertEquals(2, inner.stopped)
        assertTrue(turn!!.cut)
        // The person's voice went out, the echo before it as silence.
        assertTrue(s.sounds >= 4)
    }

    @Test fun anEchoInBurstsTurnsTheAnswerDownAndUpAndCutsNothing() = runBlocking {
        val s = stand { type, _, ws ->
            when (type) {
                "session.update" -> ws.send(RealtimeStandIn.ev("session.updated"))
                "input_audio_buffer.append" -> if (parts == 1) {
                    ws.send(RealtimeStandIn.ev("response.created") { putJsonObject("response") { put("id", "r1") } })
                    ws.send(RealtimeStandIn.ev("response.output_item.added") { putJsonObject("item") { put("id", "i1"); put("type", "message") } })
                    ws.send(RealtimeStandIn.ev("response.output_audio.delta") { put("response_id", "r1"); put("item_id", "i1"); put("delta", RealtimeStandIn.SOUND) })
                }
            }
        }
        val host = Host(); val inner = Sink(heard = 40); val sink = object : RtSink by inner { override val outDb = -20f }
        // Bursts of 160 ms, 11 dB above what plays, every 600 ms: what a canceller that adapts lets through.
        val bursts = List(6) { List(4) { -9.0 } + List(11) { -26.0 } }.flatten()
        val job = async(Dispatchers.IO) { session(s, host, sink, source = Echo(after = inner.first, then = bursts)).run() }
        withTimeout(BOUND * 1_000) { while (inner.ducks.size < 2) yield() }
        job.cancelAndJoin()
        assertEquals(listOf(true, false), inner.ducks.toList())
        assertTrue(s.types().none { it == "conversation.item.truncate" || it == "response.cancel" })
        assertEquals(1, inner.stopped)
    }

    @Test fun aHeadsetSendsWhatTheMicrophoneHears() = runBlocking {
        val s = stand { type, _, ws -> if (type == "session.update") ws.send(RealtimeStandIn.ev("session.updated")) }
        val sink = object : RtSink by Sink() { override val outDb = -20f }
        val job = async(Dispatchers.IO) { session(s, Host(), sink, source = object : RtSource by Echo() { override val headset = true }).run() }
        withTimeout(BOUND * 1_000) { while (s.sounds < 30) yield() }
        job.cancel()
    }

    @Test fun anErrorWhenItOpensIsARefusal() = runBlocking {
        val s = stand { type, _, ws -> if (type == "session.update") ws.send(RealtimeStandIn.ev("error") { putJsonObject("error") { put("type", "invalid_request_error"); put("code", "not_implemented"); put("message", "this dispatcher cannot tunnel WebSocket sessions") } }) }
        assertEquals(RtEnd.Refused("not_implemented", 0), withContext(Dispatchers.IO) { session(s, Host()).run() })
    }

    @Test fun aRefusedUpgradeIsARefusalWithItsStatus() = runBlocking {
        val s = RealtimeStandIn { _, _, _ -> }.also { stands += it; it.server.enqueue(MockResponse().setResponseCode(403)) }
        assertEquals(RtEnd.Refused("http_403", 403), withContext(Dispatchers.IO) { session(s, Host()).run() })
    }

    @Test fun aModelThatLoadsIsWaitedFor() = runBlocking {
        // The server answers only after the list was asked four times and still said that it loads: far past the bound.
        val opens = CompletableDeferred<WebSocket>(); val ready = CompletableDeferred<Unit>(); var asked = 0
        val s = stand { type, _, ws -> if (type == "session.update") opens.complete(ws) }
        val host = object : RtHost by Host() {
            override suspend fun loads(): Boolean {
                // Until the session has read the answer, or it asks a sixth time.
                if (++asked == 5) { opens.await().run { send(RealtimeStandIn.ev("session.updated")); close(1000, null) }; ready.await() }
                return true
            }
            override fun changed(talk: RtTalk, playing: Boolean) { if (talk.ready) ready.complete(Unit) }
        }
        assertEquals(RtEnd.Dropped, withContext(Dispatchers.IO) { withTimeout(BOUND * 1_000) { session(s, host, openMs = 200).run() } })
        assertEquals(5, asked)
        // It was loaded in time and says nothing all the same: one more bound, and no longer.
        asked = 0
        val late = object : RtHost by Host() { override suspend fun loads() = ++asked < 3 }
        assertEquals(RtEnd.Refused("timeout", 0), withContext(Dispatchers.IO) { withTimeout(BOUND * 1_000) { session(stand { _, _, _ -> }, late, openMs = 200).run() } })
        assertEquals(4, asked)
        // One that never comes, because there is no room for it: the server says "on demand" of it for ever.
        val never = object : RtHost by Host() { override suspend fun loads() = true }
        assertEquals(RtEnd.Refused("timeout", 0), withContext(Dispatchers.IO) { withTimeout(BOUND * 1_000) { session(stand { _, _, _ -> }, never, openMs = 50).run() } })
    }

    @Test fun aServerThatNeverAnswersEndsTheWaitAtItsBound() = runBlocking {
        val s = stand { _, _, _ -> }
        assertEquals(RtEnd.Refused("timeout", 0), withContext(Dispatchers.IO) { session(s, Host(), openMs = 300).run() })
    }

    /** Red while the end of the socket was judged as it came, with the word that it opened still unread: the model counted as refused. */
    @Test fun aSocketThatGoesRightAfterItOpenedHasDropped() = runBlocking {
        val s = stand { type, _, ws -> if (type == "session.update") { ws.send(RealtimeStandIn.ev("session.updated")); ws.close(1011, "gone") } }
        val host = object : RtHost by Host() { override fun changed(talk: RtTalk, playing: Boolean) { if (!talk.ready) runBlocking { s.closed.await() } } }
        assertEquals(RtEnd.Dropped, withContext(Dispatchers.IO) { withTimeout(BOUND * 1_000) { session(s, host).run() } })
    }

    @Test fun aSocketThatGoesAfterItOpenedHasDropped() = runBlocking {
        val s = stand { type, _, ws -> when (type) { "session.update" -> ws.send(RealtimeStandIn.ev("session.updated")); "input_audio_buffer.append" -> if (parts == 1) ws.close(1011, "gone") } }
        assertEquals(RtEnd.Dropped, withContext(Dispatchers.IO) { withTimeout(BOUND * 1_000) { session(s, Host()).run() } })
    }
}
