package app.caboose.realtime

import app.caboose.net.Http
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** Where the sound of the answers goes. [playedMs] is what was heard of the answer since [mark]. */
interface RtSink {
    fun play(pcm: ByteArray)
    fun stop()
    fun mark()
    fun playedMs(): Long
    /** True while sound waits or plays. */
    val playing: Boolean
    /** Called on another thread each time all that was given has been played. */
    var drained: () -> Unit
    /** dBFS of what leaves the loudspeaker now, with the volume of [duck], -100 when nothing does. What [EchoGuard] compares the microphone with. */
    val outDb: Float
    /** Turns the answer down to [EchoGuard.DUCK] while it is not known whose voice the microphone hears, or back up. [stop] turns it up. */
    fun duck(on: Boolean)
}

/** Sound of the person, in parts of [RtWire.PART_MS]. */
interface RtSource {
    /** Runs until cancelled, giving each part. */
    suspend fun run(part: (ByteArray) -> Unit)
    /** The person wears a headset: the answer's sound does not reach the microphone, and every part goes as it is heard. */
    val headset: Boolean
}

/** What the session needs from Live: the tail, the gate and the chat. */
interface RtHost {
    suspend fun tail(): String
    /** Runs the calls through the gate and their tools. Returns call id and output for each. */
    suspend fun run(calls: List<RtCall>): List<Pair<String, String>>
    suspend fun saved(turn: RtTurn)
    /** The words of the saved turn [key] came after it was saved. */
    suspend fun reheard(key: String, user: String)
    /** The talk changed: captions and phases are read from it. */
    fun changed(talk: RtTalk, playing: Boolean)
    fun muted(): Boolean
    /** The app says [words] itself, where the model said none. Returns at once. */
    fun say(words: String) {}
    /** The words of [pcm], at the rate of the session, where the phone writes them down by itself and the server does not. Empty for none. */
    suspend fun write(pcm: ByteArray): String = ""
    /** Whether the server says that the model of the session is not loaded yet, see [RtProbe.loads]. */
    suspend fun loads(): Boolean = false
    /** Whether [answer] to [person] only promises a look-up, see [RtOwes]. */
    suspend fun owes(person: String, answer: String, claims: Boolean = false): Boolean = false
    /** What the person meant who said [pcm] while [calls] ran, see [RtMeant]. */
    suspend fun meant(calls: List<RtCall>, pcm: ByteArray): Meant = Meant.MORE
}

/** How a session ended. */
sealed interface RtEnd {
    data object Closed : RtEnd
    /** It never opened. [status] is the HTTP status of a refused upgrade, 0 when there was none. */
    data class Refused(val code: String, val status: Int) : RtEnd
    /** It opened, and then the server answered no more, each time with an error: the last one's code. Or it said nothing at all, see [RtGone]. It is no refusal to keep. */
    data class Stopped(val code: String) : RtEnd
    /** It opened and then the socket went. */
    data object Dropped : RtEnd
}

/**
 * One realtime session over a WebSocket: [RtTalk] decides, this moves sound and events. Everything that changes the talk goes through
 * one inbox, so it is only touched by one coroutine.
 */
class RtSession(
    private val url: String, private val key: String, private val model: String, private val config: RtConfig,
    private val source: RtSource, private val sink: RtSink, private val host: RtHost,
    private val client: OkHttpClient = CLIENT, private val openMs: Long = OPEN_MS, private val path: String = RtWire.PATH,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val lostMs: Long = RtWire.LOST_MS,
) {
    private sealed interface Box {
        data class In(val input: RtIn) : Box
        data class Text(val text: String) : Box
        data class Gone(val status: Int, val reason: String) : Box
        data object Tap : Box
        data object Silent : Box
        data class Guard(val sig: EchoGuard.Sig) : Box
    }
    private val inbox = Channel<Box>(Channel.UNLIMITED)
    @Volatile private var socket: WebSocket? = null
    /** What goes to the server, in order: the event, and how many ms of kept sound it has, see [RtPace]. */
    private val outbox = Channel<Pair<String, Long>>(Channel.UNLIMITED)
    /** Kept sound waits there, so the server did not get the quiet after it yet. */
    @Volatile private var behind = false
    private fun send(text: String, kept: Long = 0) { outbox.trySend(text to kept) }
    @Volatile private var opened = false
    /** [RtTalk.holds], for the microphone. */
    @Volatile private var holds = false
    /** [RtTalk.listens], for the microphone. */
    @Volatile private var listens = false
    /** [RtTalk.waits], for the microphone. */
    @Volatile private var waits = false
    /** How many events the server sent. */
    @Volatile private var events = 0
    /** Turns saved in this session. */
    @Volatile var turns = 0; private set
    /** When the last answer ended, by [clock]. */
    private var answered = clock()

    private val guard = EchoGuard()
    private val log = AnswerLog(guard)

    /**
     * Over the loudspeaker the phone may not hear the person over its own answer, see [EchoGuard], so a tap speaks over it: the answer
     * stops, the server forgets what was not heard, and the microphone opens.
     */
    val tapToSpeak: Boolean get() = !source.headset
    fun interrupt() { inbox.trySend(Box.Tap) }

    /** Runs until the socket closes, the server refuses, or the coroutine is cancelled (End). */
    suspend fun run(): RtEnd = coroutineScope {
        if (!app.caboose.net.ServerKey.fits(key)) return@coroutineScope RtEnd.Refused("bad_key", 401)
        val talk = RtTalk(config)
        val rq = Request.Builder().url(url.trimEnd('/') + path + "?model=" + java.net.URLEncoder.encode(model, "UTF-8"))
            .apply { if (key.isNotBlank()) header("Authorization", "Bearer $key") }.build()
        sink.drained = { inbox.trySend(Box.In(RtIn.PlayedAll)) }
        socket = client.newWebSocket(rq, object : WebSocketListener() {
            @Volatile private var taken = false
            override fun onOpen(webSocket: WebSocket, response: Response) { taken = true }
            override fun onMessage(webSocket: WebSocket, text: String) { events++; inbox.trySend(Box.Text(text)) }
            // The server's own words for closing are no code of ours: they are not read.
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); inbox.trySend(Box.Gone(0, RtProbe.CLOSED)) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { inbox.trySend(Box.Gone(0, RtProbe.CLOSED)) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                inbox.trySend(Box.Gone(response?.code ?: 0, if (t is java.net.SocketTimeoutException) RtProbe.SILENT else if (taken) RtProbe.CLOSED else "lost"))
            }
        })
        val pace = RtPace()
        val writing = launch(Dispatchers.IO) { for ((text, kept) in outbox) { if (kept > 0) { val ms = pace.wait(kept, clock()); behind = ms > 0; delay(ms); behind = false }; socket?.send(text) } }
        var mic: Job? = null
        var running: Job? = null
        // Only a bound for a server that never answers: the first event that opens or refuses ends the wait. While the server says that it
        // still loads the model, and for one bound after that, it goes on, up to [LOADS] bounds: a model that finds no room says so for ever.
        val bound = launch {
            suspend fun loads() = try { host.loads() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            var loading = loads()
            for (n in 1..LOADS) { delay(openMs); val before = loading; loading = loads(); if (!before && !loading) break }
            if (!talk.ready) inbox.trySend(Box.Gone(0, RtProbe.SILENT))
        }
        try {
            for (box in inbox) {
                val outs = when (box) {
                    // Whether it opened is known only here: the word of it may have waited in front of this one.
                    is Box.Gone -> return@coroutineScope if (opened) RtEnd.Dropped else RtEnd.Refused(if (box.status > 0) "http_${box.status}" else box.reason, box.status)
                    Box.Silent -> return@coroutineScope RtEnd.Stopped(RtProbe.SILENT)
                    is Box.In -> { if (box.input == RtIn.PlayedAll) answered = clock(); if (box.input == RtIn.Spoke || box.input is RtIn.Weighed) talk.step(RtIn.Played(sink.playedMs())); talk.step(box.input) }
                    Box.Tap -> { talk.step(RtIn.Played(sink.playedMs())); talk.step(RtIn.Interrupt).also { log.event("tap") } }
                    is Box.Guard -> when (box.sig) {
                        EchoGuard.Sig.OPEN -> talk.step(RtIn.Loud)
                        EchoGuard.Sig.CONFIRM -> { talk.step(RtIn.Played(sink.playedMs())); talk.step(RtIn.Confirmed) }
                        EchoGuard.Sig.CLOSE -> talk.step(RtIn.Quiet)
                    }
                    is Box.Text -> {
                        val e = runCatching { Json.parseToJsonElement(box.text) as? JsonObject }.getOrNull() ?: continue
                        val type = (e["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                        // The ms heard are only needed when the person speaks over the answer.
                        if (type == "input_audio_buffer.speech_started") { talk.step(RtIn.Played(sink.playedMs())); talk.step(RtIn.Since(clock() - answered)); talk.step(RtIn.Sounding(guard.sounding)) }
                        if (type == "response.output_item.added") { log.end(talk); sink.mark(); log.begin() }
                        talk.step(RtIn.Server(e))
                    }
                }
                // Set before the calls run, so words that begin with them stay here. Cleared after the kept words went out, or newer ones overtake them.
                if (talk.holds) holds = true
                for (o in outs) when (o) {
                    is RtOut.Send -> send(o.event.toString())
                    RtOut.Ready -> {
                        opened = true; bound.cancel()
                        val ear = TurnEar(soft = !talk.own); val hold = RtHold(); val gone = RtGone(); var waited = 0
                        mic = launch(Dispatchers.IO) {
                            source.run { part ->
                                val db = EchoGuard.db(part)
                                val go = guard.hear(part, db, sink.outDb, source.headset)
                                val sig = guard.signal()
                                waited = if (waits) waited + RtWire.PART_MS else 0
                                if (waited > RtWire.WAIT_MS) { waited = 0; inbox.trySend(Box.In(RtIn.Enough)) }
                                val heard = if (host.muted()) ear.mute() else ear.hear(go, db, guard.whose, sig)
                                val kept = talk.own || hold.keeps(heard, holds, ear.stirs)
                                // The server heard words begin, and gets no sound now that these stay here or the person muted: it finds the end
                                // only in quiet, and until then the answer waits.
                                if (listens && (kept || host.muted())) send(RtWire.append(ByteArray(part.size)))
                                if (gone.hear(listens, events, !behind && (kept || host.muted() || go.isNotEmpty() && heard.isEmpty() && !ear.stirs))) inbox.trySend(Box.Silent)
                                if (kept) {
                                    // The guard's word goes first: it stops the answer that the person speaks over.
                                    if (!host.muted()) sig?.let { inbox.trySend(Box.Guard(it)) }
                                    for (h in heard) inbox.trySend(Box.In(when (h) { TurnEar.Out.Start -> RtIn.Spoke; is TurnEar.Out.Sound -> RtIn.Sound(h.pcm); is TurnEar.Out.End -> RtIn.Ended(h.real) }))
                                } else if (!host.muted()) {
                                    // The voice goes out before the stop it starts: the server has the person's first syllables before the cancel.
                                    go.forEach { send(RtWire.append(it)) }
                                    sig?.let { inbox.trySend(Box.Guard(it)) }
                                }
                            }
                        }
                    }
                    // An answer may wait for it, so a tail that fails is an empty one.
                    RtOut.NeedTail -> launch { val t = try { host.tail() } catch (e: CancellationException) { throw e } catch (e: Exception) { "" }; inbox.send(Box.In(RtIn.Tail(t))) }
                    is RtOut.Sound -> send(RtWire.append(o.pcm), o.pcm.size * 1000L / (config.rate * 2))
                    is RtOut.Write -> launch {
                        val words = try { host.write(o.pcm).trim() } catch (e: CancellationException) { throw e } catch (e: Exception) { "" }
                        if (words.isNotEmpty()) inbox.send(Box.In(RtIn.Server(RtWire.written(o.id, words))))
                    }
                    is RtOut.Judge -> launch {
                        val on = try { host.owes(o.person, o.answer, o.claims) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                        inbox.send(Box.In(RtIn.Owes(o.of, on)))
                    }
                    is RtOut.Play -> sink.play(o.pcm)
                    RtOut.Stop -> { sink.stop(); log.event("stop") }
                    is RtOut.Duck -> { sink.duck(o.on); log.event(if (o.on) "duck" else "restore") }
                    is RtOut.Calls -> running = launch { inbox.send(Box.In(RtIn.Results(host.run(o.calls)))) }
                    is RtOut.Say -> host.say(o.words)
                    is RtOut.Wait -> launch { delay(lostMs); inbox.send(Box.In(RtIn.Unanswered(o.of))) }
                    RtOut.Halt -> running?.cancel()
                    is RtOut.Weigh -> launch {
                        val meant = try { host.meant(o.calls, o.pcm) } catch (e: CancellationException) { throw e } catch (e: Exception) { Meant.MORE }
                        inbox.send(Box.In(RtIn.Weighed(o.of, meant)))
                    }
                    is RtOut.Saved -> { answered = clock(); turns++; log.end(talk); host.saved(o.turn) }
                    is RtOut.Reheard -> host.reheard(o.key, o.user)
                    is RtOut.Failed -> { socket?.close(1000, null); return@coroutineScope if (talk.lost.isEmpty()) RtEnd.Refused(o.code, 0) else RtEnd.Stopped(o.code) }
                }
                holds = talk.holds; listens = talk.listens; waits = talk.waits
                log.rule(talk)
                host.changed(talk, sink.playing)
            }
            RtEnd.Closed
        } finally {
            log.end(talk)
            // However it ends: what was said in the last turn stays in the chat.
            withContext(NonCancellable) {
                talk.step(RtIn.Played(sink.playedMs()))
                for (o in talk.close()) if (o is RtOut.Saved) { turns++; host.saved(o.turn) }
            }
            mic?.cancel(); bound.cancel(); writing.cancel(); sink.stop()
            socket?.close(1000, null)
            coroutineContext.cancelChildren()
        }
    }

    companion object {
        /** How long a server may say nothing at all before Live goes on without it. */
        const val OPEN_MS = 15_000L
        /** How many times that a model may take to load: three minutes. */
        const val LOADS = 12
        val CLIENT: OkHttpClient by lazy { Http.client.newBuilder().pingInterval(20, TimeUnit.SECONDS).build() }
    }
}

/**
 * One line per answer in debug builds, under the tag `CabooseRt`: what the guard measured and did, when the answer was turned down, up or
 * stopped, and the echo rule's scores. Numbers only, never words or sound, so that a log from a real phone can be shared.
 */
private class AnswerLog(private val guard: EchoGuard) {
    private val events = mutableListOf<String>()
    private val rules = mutableListOf<String>()
    private var open = false
    fun begin() { if (!app.caboose.BuildConfig.DEBUG) return; guard.begin(); events.clear(); rules.clear(); open = true }
    /** The echo rule may judge words after their answer ended: then they get a line of their own. */
    fun rule(talk: RtTalk) {
        if (!app.caboose.BuildConfig.DEBUG) return
        val notes = talk.notes().ifEmpty { return }
        if (open) rules += notes else write("late rule=${notes.joinToString(";")}")
    }
    fun event(what: String) { if (open) events += "$what@${guard.note.ms()}" }
    fun end(talk: RtTalk) {
        if (!app.caboose.BuildConfig.DEBUG || !open) return
        open = false
        rules += talk.notes()
        write("answer ${guard.numbers()} events=${events.joinToString(",").ifEmpty { "-" }} rule=${rules.joinToString(";").ifEmpty { "-" }}")
    }
    private fun write(line: String) { runCatching { android.util.Log.d(TAG, line) } }
    companion object { const val TAG = "CabooseRt" }
}
