package app.caboose.realtime

import app.caboose.agent.Budget
import app.caboose.agent.LiveText
import app.caboose.agent.RtSetup
import app.caboose.data.Message
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.WebSocket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A stand-in for a server that hears no turns, with the rules of llama.cpp's `server-realtime.cpp` (29bf7a1b): it states `turn_detection`
 * null, takes sound into the conversation at once, takes only words of the user and outputs of calls as items, knows no truncate and no
 * delete, and answers only when it is asked. What it says no to is in [errors].
 */
internal class TurnlessServer(private val answers: List<Answer>, private val commits: Boolean = true, private val busy: Boolean = false) {
    /** [call]: the arguments of an `ask` call it makes. [open]: the answer goes on until it is cancelled. */
    class Answer(val words: String = "", val call: String? = null, val open: Boolean = false)

    val errors = CopyOnWriteArrayList<String>()
    val cancels = CopyOnWriteArrayList<String>()
    val instructions = CopyOnWriteArrayList<String>()
    private var started = false; private var turnOpen = false; private var hasAudio = false; private var results = false
    private var turns = 0; private var items = 0; private var responding: String? = null

    private fun ev(type: String, body: JsonObjectBuilder.() -> Unit = {}) = RealtimeStandIn.ev(type, body)
    private fun no(ws: WebSocket, message: String, type: String = "invalid_request_error") {
        errors += message
        ws.send(ev("error") { putJsonObject("error") { put("type", type); put("code", JsonNull); put("message", message) } })
    }
    private fun commit(ws: WebSocket): Boolean {
        if (!hasAudio) { no(ws, "the buffer is empty", "input_audio_buffer_commit_empty"); return false }
        hasAudio = false; items++
        ws.send(ev("input_audio_buffer.committed") { put("item_id", "u$items") }); return true
    }

    val stand = RealtimeStandIn { type, e, ws ->
        val item = e["item"]?.jsonObject
        when (type) {
            "session.update" -> {
                val s = e["session"]!!.jsonObject
                if (started) no(ws, "instructions cannot change") else {
                    instructions += s["instructions"]!!.jsonPrimitive.content
                    ws.send(ev("session.updated") { putJsonObject("session") { putJsonObject("audio") {
                        putJsonObject("input") { putJsonObject("format") { put("type", "audio/pcm"); put("rate", 24_000) }; put("turn_detection", JsonNull) }
                        putJsonObject("output") { putJsonObject("format") { put("type", "audio/pcm"); put("rate", 24_000) } }
                    } } })
                }
            }
            "input_audio_buffer.append" -> { started = true; turnOpen = true; hasAudio = true }
            "input_audio_buffer.commit" -> if (commits) commit(ws) else no(ws, "unknown event type: $type")
            "input_audio_buffer.clear" -> ws.send(ev("input_audio_buffer.cleared"))
            "conversation.item.create" -> when {
                item!!["type"]!!.jsonPrimitive.content == "function_call_output" -> if (turnOpen || turns == 0) no(ws, "a function call output must follow the response that called it") else results = true
                item["role"]?.jsonPrimitive?.content == "user" -> { started = true; turnOpen = true }
                else -> no(ws, "only user messages")
            }
            "response.create" -> if (!turnOpen && !results) no(ws, "commit audio first", "conversation_empty") else if (!hasAudio || commit(ws)) {
                turnOpen = false; results = false
                if (busy) { no(ws, "rate limit reached", "rate_limit_error"); return@RealtimeStandIn }
                val a = answers[turns++]; val r = "r$turns"; val i = "i$turns"
                ws.send(ev("response.created") { putJsonObject("response") { put("id", r) } })
                if (a.call != null) ws.send(ev("response.done") { putJsonObject("response") { put("id", r); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "function_call"); put("call_id", "c$turns"); put("name", "ask"); put("arguments", a.call) } } } })
                else {
                    ws.send(ev("response.output_item.added") { put("response_id", r); putJsonObject("item") { put("id", i); put("type", "message") } })
                    ws.send(ev("response.output_text.delta") { put("response_id", r); put("item_id", i); put("delta", a.words) })
                    ws.send(ev("response.output_audio.delta") { put("response_id", r); put("item_id", i); put("delta", RealtimeStandIn.SOUND) })
                    if (a.open) responding = r else ws.send(ev("response.done") { putJsonObject("response") { put("id", r); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "message"); put("id", i) } } } })
                }
            }
            "response.cancel" -> responding?.let { r -> responding = null; cancels += r; ws.send(ev("response.done") { putJsonObject("response") { put("id", r); put("status", "cancelled") } }) }
            else -> no(ws, "unknown event type: $type")
        }
    }.also { it.upgrade() }
}

/**
 * A stand-in for a gateway that hears the turns itself and gives the sound to the model as it comes: once the person speaks, it takes no
 * output of a call that was made before. [words]: what it writes down of each turn. What it says no to is in [errors].
 */
internal class HearingServer(private val words: List<String>, private val answers: List<TurnlessServer.Answer>) {
    val errors = CopyOnWriteArrayList<String>()
    private var calls = false; private var loud = 0; private var quiet = 0; private var turns = 0; private var made = 0
    private fun ev(type: String, body: JsonObjectBuilder.() -> Unit = {}) = RealtimeStandIn.ev(type, body)
    val stand = RealtimeStandIn { type, e, ws ->
        when (type) {
            "session.update" -> ws.send(ev("session.updated") { putJsonObject("session") { putJsonObject("audio") { putJsonObject("input") { putJsonObject("turn_detection") { put("type", "server_vad"); put("create_response", false) } } } } })
            "input_audio_buffer.append" -> {
                val pcm = java.util.Base64.getDecoder().decode(e["audio"]!!.jsonPrimitive.content)
                if (EchoGuard.db(pcm) > -40) { quiet = 0; if (loud++ == 0) { calls = false; ws.send(ev("input_audio_buffer.speech_started") { put("item_id", "u${turns + 1}") }) } }
                else if (loud > 0) { quiet += pcm.size; if (quiet >= 24_000) {
                    loud = 0; quiet = 0; turns++
                    ws.send(ev("input_audio_buffer.committed") { put("item_id", "u$turns") })
                    ws.send(ev("conversation.item.input_audio_transcription.completed") { put("item_id", "u$turns"); put("transcript", words[turns - 1]) })
                } }
            }
            "conversation.item.create" -> if (e["item"]!!.jsonObject["type"]!!.jsonPrimitive.content == "function_call_output" && !calls) {
                errors += "a function call output must follow the response that called it"
                ws.send(ev("error") { putJsonObject("error") { put("type", "invalid_request_error"); put("message", errors.last()) } })
            }
            "response.create" -> {
                val a = answers[made++]
                if (a.call == null) RealtimeStandIn.answer(ws, null, a.words, "r$made", "i$made") else {
                    calls = true; ws.send(ev("response.created") { putJsonObject("response") { put("id", "r$made") } })
                    ws.send(ev("response.done") { putJsonObject("response") { put("id", "r$made"); put("status", "completed"); putJsonArray("output") { addJsonObject { put("type", "function_call"); put("call_id", "c$made"); put("name", "ask"); put("arguments", a.call) } } } })
                }
            }
        }
    }.also { it.upgrade() }
}

/** Only for a test that fails: seconds for one thing that is waited for, and ms for all of a session. */
internal const val BOUND = 60L
private const val ALL = 180_000L

/** Live with a server that hears no turns, from the microphone to the turns the chat gets. */
class RtOwnTurnsTest {
    private val servers = mutableListOf<TurnlessServer>()
    @After fun close() { servers.forEach { it.stand.server.shutdown() } }
    private fun server(vararg a: TurnlessServer.Answer, commits: Boolean = true, busy: Boolean = false) = TurnlessServer(a.toList(), commits, busy).also { servers += it }

    /** What a phone hears: the test says when. */
    private class Mic(override val headset: Boolean = false) : RtSource {
        private val levels = LinkedBlockingQueue<Double>()
        private val idle = Object(); private var left = 0
        fun hear(db: Double, parts: Int) { synchronized(idle) { left += parts }; repeat(parts) { levels += db } }
        fun speak() { hear(-50.0, 20); hear(-25.0, 10); hear(-50.0, 20) }
        /** Until all of it was heard. */
        fun done() = synchronized(idle) { while (left > 0) { val before = left; idle.wait(BOUND * 1_000); check(left < before) { "the session stopped to listen" } } }
        private fun part(db: Double): ByteArray { val amp = (32768 * Math.pow(10.0, db / 20)).toInt(); return ByteArray(1_920) { i -> if (i % 2 == 0) (amp and 0xff).toByte() else (amp shr 8).toByte() } }
        override suspend fun run(part: (ByteArray) -> Unit) = runInterruptible { while (true) { part(part(levels.take())); synchronized(idle) { left--; idle.notifyAll() } } }
    }
    /** [stays]: what is played goes on to sound until it is stopped. */
    private class Loudspeaker(val stays: Boolean = false) : RtSink {
        val began = LinkedBlockingQueue<Int>()
        /** All of it was heard, and the session was told. */
        val whole = CompletableDeferred<Unit>()
        @Volatile private var on = false; @Volatile private var ms = 50L
        override fun play(pcm: ByteArray) { on = stays; began += pcm.size; if (!stays) Thread { ms = 100; drained(); whole.complete(Unit) }.start() }
        override fun stop() { on = false }
        override fun mark() {}
        override fun playedMs() = ms
        override val playing get() = on
        override var drained: () -> Unit = {}
        override val outDb get() = if (on) -20f else -100f
        override fun duck(on: Boolean) {}
    }
    private class Chat(val wrote: String = "", val owing: String = "") : RtHost {
        val judging = kotlinx.coroutines.CompletableDeferred<Unit>(); @Volatile var hangs = false
        override suspend fun owes(person: String, answer: String, claims: Boolean): Boolean { if (hangs) { judging.complete(Unit); kotlinx.coroutines.awaitCancellation() }; return answer == owing }
        val saved = LinkedBlockingQueue<RtTurn>(); val words = ConcurrentHashMap<String, String>(); val told = LinkedBlockingQueue<String>()
        val asked = CopyOnWriteArrayList<RtCall>(); val heard = CopyOnWriteArrayList<Int>(); @Volatile var mute = false
        override suspend fun tail() = "Now: 10:00."
        /** Set: a look-up goes on until the test ends it. */
        @Volatile var looks: CompletableDeferred<Unit>? = null; var asLooksBegin = {}; val began = CompletableDeferred<Unit>(); val stopped = CompletableDeferred<Unit>()
        override suspend fun run(calls: List<RtCall>) = calls.map {
            asked += it; asLooksBegin(); began.complete(Unit)
            try { looks?.await() } catch (e: CancellationException) { stopped.complete(Unit); throw e }
            it.callId to "The Café is open."
        }
        /** What the person means with words during a look-up, and that they were weighed. */
        @Volatile var means = Meant.MORE; val weighed = LinkedBlockingQueue<Pair<String, Int>>()
        override suspend fun meant(calls: List<RtCall>, pcm: ByteArray): Meant { weighed += calls.single().arguments to pcm.size; return means }
        override suspend fun saved(turn: RtTurn) { words[turn.key] = turn.user; saved += turn; told += turn.user }
        override suspend fun reheard(key: String, user: String) { words[key] = user; told += user }
        val lost = CopyOnWriteArraySet<String>()
        override fun changed(talk: RtTalk, playing: Boolean) { lost += talk.lost }
        override fun muted() = mute
        override suspend fun write(pcm: ByteArray): String { heard += pcm.size; return wrote }
        fun turn(): RtTurn = checkNotNull(saved.poll(BOUND, TimeUnit.SECONDS)) { "no turn" }
    }

    private val history = listOf(Message(conversationId = "c", role = "user", content = "Wo ist das Café?", createdAt = 1_766_000_000_000), Message(conversationId = "c", role = "assistant", content = "In der Straße 5, Müller.", createdAt = 1_766_000_001_000))
    private val config = RtSetup.config("You are Caboose.", RtSetup.replayed(history), Budget.forCtx(32_768), "whisper-1")!!
    private fun talk(s: TurnlessServer, mic: Mic, out: RtSink, chat: Chat, body: suspend () -> Unit) = talk(s.stand, mic, out, chat, body)
    private fun talk(s: RealtimeStandIn, mic: Mic, out: RtSink, chat: Chat, body: suspend () -> Unit) = runBlocking {
        val job = launch(Dispatchers.IO) { RtSession(s.url, "", "lfm3-audio", config, mic, out, chat).run() }
        try { withContext(Dispatchers.IO) { withTimeout(ALL) { body() } } } finally { job.cancelAndJoin() }
    }
    /** The parts of one [Mic.speak] that go: five before the words, the words and half a second after them. */
    private val spoken = 28

    @Test fun threeTurnsWithACallAndTheChatBeforeThem() {
        val s = server(TurnlessServer.Answer("Guten Morgen."), TurnlessServer.Answer(call = "{\"question\":\"Is the Café open?\"}"), TurnlessServer.Answer("It is open."), TurnlessServer.Answer("Bye 🙂"))
        val mic = Mic(); val chat = Chat(wrote = "Ist das Café in 東京 offen? 🙂"); val got = mutableListOf<RtTurn>()
        talk(s, mic, Loudspeaker(), chat) {
            repeat(3) { mic.speak(); got += chat.turn() }
            while (chat.words.values.any { it == RtTalk.SPOKEN }) checkNotNull(chat.told.poll(BOUND, TimeUnit.SECONDS))
        }
        assertEquals("the server said no to nothing", emptyList<String>(), s.errors.toList())
        assertEquals(listOf("Guten Morgen.", "It is open.", "Bye 🙂"), got.map { it.assistant })
        assertEquals(listOf("The Café is open."), got[1].calls.map { it.output })
        assertEquals("the words are those the phone wrote down", setOf("Ist das Café in 東京 offen? 🙂"), chat.words.values.toSet())
        assertEquals(List(3) { spoken * 1_920 }, chat.heard.toList())
        assertEquals("only what was said was sent", 3 * spoken, s.stand.parts)
        assertEquals(config.instructions + LiveText.earlier(config.history), s.instructions.last())
        assertTrue(s.instructions.last().contains("Wo ist das Café?\nYou: In der Straße 5, Müller."))
    }

    private val open = "{\"question\":\"Is the Café open?\"}"
    /** One session with each kind of server: the person asks, and speaks again while it is looked up. */
    private fun again(means: Meant, vararg answers: String, body: (List<RtTurn>, Chat) -> Unit) {
        val made = listOf(TurnlessServer.Answer(call = open)) + answers.map { TurnlessServer.Answer(it) }
        val own = server(*made.toTypedArray()); val hears = HearingServer(listOf("Is the Café open?", "And on Monday?"), made)
        try {
            for ((stand, errors) in listOf(own.stand to own.errors, hears.stand to hears.errors)) {
                val mic = Mic(); val chat = Chat().apply { this.means = means; looks = CompletableDeferred() }; val got = mutableListOf<RtTurn>()
                talk(stand, mic, Loudspeaker(), chat) {
                    mic.speak(); chat.began.await(); mic.speak()
                    assertEquals(open to spoken * 1_920, chat.weighed.poll(BOUND, TimeUnit.SECONDS))
                    if (means != Meant.OFF && means != Meant.INSTEAD) chat.looks!!.complete(Unit)
                    // The room goes on, so a server that hears the turns finds the end of the words.
                    got += chat.turn(); if (answers.size > 1 || means == Meant.INSTEAD) { mic.hear(-50.0, 20); got += chat.turn() }
                }
                assertEquals("the server said no to nothing", emptyList<String>(), errors.toList())
                body(got, chat)
            }
        } finally { hears.stand.server.shutdown() }
    }

    /** Red while a server that hears the turns got the words before the result, which it then refused, and the model asked what was meant. */
    @Test fun aSecondQuestionDuringALookUpIsAnsweredAfterTheFirst() = again(Meant.MORE, "It is open.", "Till six.") { got, _ ->
        assertEquals(listOf("It is open.", "Till six."), got.map { it.assistant })
        assertEquals(listOf(listOf("The Café is open."), emptyList()), got.map { t -> t.calls.map { it.output } })
    }
    @Test fun aRemarkDuringALookUpChangesNothing() = again(Meant.NOTHING, "It is open.") { got, _ -> assertEquals(listOf("It is open."), got.map { it.assistant }) }
    @Test fun aLookUpThatThePersonCallsOffStops() = again(Meant.OFF) { got, chat -> assertEquals(listOf(""), got.map { it.assistant }); assertTrue(chat.stopped.isCompleted) }
    @Test fun aLookUpEndsForWhatThePersonWantsInstead() = again(Meant.INSTEAD, "Okay.") { got, chat ->
        assertEquals(listOf("", "Okay."), got.map { it.assistant }); assertTrue(chat.stopped.isCompleted)
    }

    /** Red while the words went to the server that hears the turns until the session came round to hold them, which took a moment on a busy phone. */
    @Test fun wordsThatBeginWithTheLookUpStayOnThePhone() {
        val s = HearingServer(listOf("Is the Café open?", "And on Monday?"), listOf(TurnlessServer.Answer(call = open), TurnlessServer.Answer("It is open.")))
        // Runs all where it is asked for, so the look-up begins, and the person speaks, before the session goes on.
        val here = object : CoroutineDispatcher() { override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) = block.run() }
        val mic = Mic(); val chat = Chat().apply { looks = CompletableDeferred(); asLooksBegin = { mic.speak(); mic.done() } }
        try {
            runBlocking {
                val job = launch(here) { RtSession(s.stand.url, "", "lfm3-audio", config, mic, Loudspeaker(), chat).run() }
                try {
                    withContext(Dispatchers.IO) { mic.speak(); assertEquals(open to spoken * 1_920, chat.weighed.poll(BOUND, TimeUnit.SECONDS)) }
                } finally { job.cancelAndJoin() }
            }
            assertEquals("the server said no to nothing", emptyList<String>(), s.errors.toList())
        } finally { s.stand.server.shutdown() }
    }

    /** The phone keeps the words only while it is looked up: with the result the microphone goes to the server again, and nothing is left to weigh. */
    @Test fun afterALookUpTheServerHearsThePersonAgain() {
        val s = HearingServer(listOf("Is the Café open?", "And on Monday?"), listOf(TurnlessServer.Answer(call = open), TurnlessServer.Answer("It is open."), TurnlessServer.Answer("Till six.")))
        val mic = Mic(); val chat = Chat(); val got = mutableListOf<RtTurn>()
        try { talk(s.stand, mic, Loudspeaker(), chat) { repeat(2) { mic.speak(); got += chat.turn() } } } finally { s.stand.server.shutdown() }
        assertEquals(listOf("It is open.", "Till six."), got.map { it.assistant })
        assertEquals(emptyList<Pair<String, Int>>(), chat.weighed.toList()); assertEquals(emptyList<String>(), s.errors.toList())
    }

    /** Red while an answer that only promised to look was the end of the turn. */
    @Test fun aPromiseWithoutACallIsLookedUpByTheChatModel() {
        val s = server(TurnlessServer.Answer("Let me check, Müller."), TurnlessServer.Answer(call = "{\"question\":\"Is the Café open?\"}"), TurnlessServer.Answer("It is open."))
        val mic = Mic(); val chat = Chat(owing = "Let me check, Müller."); var got: RtTurn? = null
        talk(s, mic, Loudspeaker(), chat) { mic.speak(); got = chat.turn() }
        assertEquals("the server said no to nothing", emptyList<String>(), s.errors.toList())
        assertEquals("Let me check, Müller. It is open.", got!!.assistant)
        assertEquals(listOf("{\"question\":\"Is the Café open?\"}"), chat.asked.map { it.arguments })
        assertEquals(listOf("The Café is open."), got!!.calls.map { it.output })
    }

    @Test fun whoSaysThatAnAnswerOwesALookUp() = runBlocking {
        val states = mutableListOf<String>()
        suspend fun owes(said: Scored, vararg words: Word?, person: String = "", claims: Boolean = false): Boolean {
            val left = words.toMutableList()
            return RtOwes.ask(person, "Let me check, Müller.", claims, { _, state, _ -> states += state.toString(); said }) { _, _, _ -> left.removeAt(0) }
        }
        fun chance(owes: Double, waits: Double?) = Scored.Of(buildJsonObject { putJsonObject(RtOwes.NAME) { put("noul", owes) }; waits?.let { putJsonObject(RtOwes.WAITS_NAME) { put("noul", it) } } })
        assertEquals(listOf(true, false, false), listOf(owes(chance(0.7, 0.1)), owes(chance(0.3, 0.1)), owes(Scored.Silent)))
        assertEquals("a question that waits for the person owes nothing", listOf(false, false), listOf(owes(chance(0.9, 0.8)), owes(chance(0.9, null))))
        assertEquals(listOf(true, false, false), listOf(owes(Scored.Missing, Word.Yes, Word.No), owes(Scored.Missing, Word.Unsure, Word.No, Word.No), owes(Scored.Unread, null, null, null)))
        assertEquals(listOf(false, false, false), listOf(owes(Scored.Missing, Word.Yes, Word.Yes, Word.No), owes(Scored.Missing, Word.Yes, Word.Unsure, null), owes(Scored.Missing, Word.Yes, null, Word.Unsure)))
        // "Your haircut is scheduled" with no call: nothing of it is true, whether it also promises something or not.
        fun claimed(owes: Double, waits: Double, claims: Double, reasoning: Double = 0.0) = Scored.Of(buildJsonObject {
            for ((k, v) in listOf(RtOwes.NAME to owes, RtOwes.WAITS_NAME to waits, RtOwes.CLAIMS_NAME to claims, RtOwes.REASONING_NAME to reasoning)) {
                putJsonObject(k) { put("noul", v) }
            }
        })
        assertEquals("an answer that says it was done", listOf(true, true, false), listOf(owes(claimed(0.1, 0.3, 0.9)), owes(claimed(0.1, 0.9, 0.6)), owes(claimed(0.1, 0.3, 0.3))))
        assertEquals("substantive reasoning answer owes ask unless waiting or below threshold", listOf(true, false, false), listOf(owes(claimed(0.1, 0.2, 0.1, 0.85)), owes(claimed(0.1, 0.7, 0.1, 0.85)), owes(claimed(0.1, 0.2, 0.1, 0.55))))
        assertEquals(listOf(true, false, true, false), listOf(owes(Scored.Missing, Word.No, Word.Yes), owes(Scored.Missing, Word.No, Word.No, Word.No), owes(Scored.Missing, Word.No, Word.No, Word.Yes, Word.No), owes(Scored.Missing, Word.No, Word.No, Word.Yes, Word.Yes)))
        assertEquals("a model that calls by itself is asked only for that", listOf(true, false, true, false, false), listOf(owes(claimed(0.9, 0.1, 0.9), claims = true), owes(Scored.Missing, Word.No, claims = true), owes(Scored.Missing, Word.Yes, claims = true), owes(Scored.Silent, claims = true), owes(claimed(0.1, 0.1, 0.1, 0.95), claims = true)))
        assertEquals("""{"assistant":"Let me check, Müller."}""", states.last())
        owes(Scored.Silent, person = "Ist das Café offen?")
        assertEquals("""{"person":"Ist das Café offen?","assistant":"Let me check, Müller."}""", states.last())
    }

    /** Red while the turn was saved only once its answer was judged. */
    @Test fun endingLiveWhileAnAnswerIsJudgedKeepsTheTurn() {
        for (dropped in listOf(false, true)) {
            val s = server(TurnlessServer.Answer("Let me check, Müller.")); val mic = Mic(); val out = Loudspeaker(); val chat = Chat().apply { hangs = true }
            runBlocking {
                val job = launch(Dispatchers.IO) { runCatching { RtSession(s.stand.url, "", "lfm3-audio", config, mic, out, chat).run() } }
                // An answer that still sounds is kept only as far as it was heard, so it is heard whole first.
                try { withTimeout(ALL) { mic.speak(); chat.judging.await(); out.whole.await(); if (dropped) { s.stand.drop(); job.join() } } } finally { job.cancelAndJoin() }
            }
            assertEquals("dropped: $dropped", listOf("Let me check, Müller."), chat.saved.map { it.assistant })
        }
    }

    @Test fun speakingOverAnAnswerStopsItAndTheTalkGoesOn() {
        val s = server(TurnlessServer.Answer("One two three four.", open = true), TurnlessServer.Answer("Five six nine ten.", open = true), TurnlessServer.Answer("Yes.", open = true))
        val mic = Mic(headset = true); val out = Loudspeaker(stays = true); val chat = Chat(); val got = mutableListOf<RtTurn>()
        talk(s, mic, out, chat) {
            mic.speak(); checkNotNull(out.began.poll(BOUND, TimeUnit.SECONDS))
            repeat(2) { mic.speak(); got += chat.turn(); checkNotNull(out.began.poll(BOUND, TimeUnit.SECONDS)) }
        }
        assertEquals(listOf(true, true), got.map { it.cut })
        // Half of the 100 ms that came was heard.
        assertEquals(listOf("One two", "Five six"), got.map { it.assistant })
        assertEquals(listOf("r1", "r2"), s.cancels.toList())
        assertEquals("asked once to shorten, then no more", listOf("unknown event type: conversation.item.truncate"), s.errors.toList())
    }

    @Test fun quietNoiseAndTheAnswersOwnSoundAskForNothing() {
        val s = server(TurnlessServer.Answer("One two three four.", open = true)); val mic = Mic(); val out = Loudspeaker(stays = true); val chat = Chat()
        talk(s, mic, out, chat) {
            mic.hear(-50.0, 100); mic.hear(-20.0, 4); mic.hear(-50.0, 40); mic.done()
            assertEquals(0, s.stand.parts)
            mic.speak(); checkNotNull(out.began.poll(BOUND, TimeUnit.SECONDS))
            // The answer comes back, evenly and in bursts.
            mic.hear(-26.0, 60); repeat(4) { mic.hear(-9.0, 4); mic.hear(-26.0, 11) }; mic.done()
            assertTrue("the answer still plays", chat.saved.isEmpty())
        }
        assertEquals(spoken, s.stand.parts)
        assertEquals(1, s.stand.types().count { it == "response.create" })
        assertEquals(1, s.stand.types().count { it == "input_audio_buffer.commit" })
        assertTrue(s.cancels.isEmpty() && s.errors.isEmpty())
        assertTrue("ending Live keeps what was heard", chat.turn().cut)
    }

    @Test fun whatWasSaidUpToAMuteGetsNoAnswer() {
        val s = server(TurnlessServer.Answer("Yes.")); val mic = Mic(); val chat = Chat()
        talk(s, mic, Loudspeaker(), chat) {
            mic.hear(-50.0, 20); mic.hear(-25.0, 10); mic.done(); chat.mute = true; mic.hear(-25.0, 40); mic.done(); chat.mute = false
            mic.speak(); chat.turn()
        }
        assertEquals(listOf("session.update", "session.update", "input_audio_buffer.clear", "input_audio_buffer.commit", "conversation.item.create", "response.create"), s.stand.types())
    }

    /** Red while each turn went without an answer or a word for good. */
    @Test fun aServerThatIsBusyAtEveryAnswerStopsTheSessionAndIsNotRefused() = runBlocking {
        val s = server(busy = true); val mic = Mic(); val chat = Chat()
        val end = async(Dispatchers.IO) { withTimeout(ALL) { RtSession(s.stand.url, "", "m", config, mic, Loudspeaker(), chat).run() } }
        withContext(Dispatchers.IO) { mic.speak(); chat.turn(); mic.done(); mic.speak(); chat.turn() }
        assertEquals(RtEnd.Stopped("rate_limit_error"), end.await())
        assertEquals("the first one is told", setOf("", "rate_limit_error"), chat.lost.toSet())
        assertEquals(RtNo.PASSES, RtProbe.no(0, "rate_limit_error"))
    }

    @Test fun aServerThatTakesNoEndOfWordsIsRefused() = runBlocking {
        val s = server(commits = false); val mic = Mic(); mic.speak()
        assertEquals(RtEnd.Refused(RtTalk.TURNS_OFF, 0), withContext(Dispatchers.IO) { withTimeout(ALL) { RtSession(s.stand.url, "", "m", config, mic, Loudspeaker(), Chat()).run() } })
        assertEquals(RtNo.DAY, RtProbe.no(0, RtTalk.TURNS_OFF)); assertEquals(RtNo.DAY, RtProbe.no(0, RtTalk.NO_SOUND))
    }
}
