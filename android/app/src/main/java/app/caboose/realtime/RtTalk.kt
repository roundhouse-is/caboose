package app.caboose.realtime

import app.caboose.agent.LiveText
import app.caboose.agent.TextCalls
import app.caboose.agent.WrittenCall
import kotlinx.serialization.json.*
import java.util.Base64

/** What a realtime session is opened with. [tools] are already in the realtime form, see [RtWire.tool]. [history] is role and text. */
data class RtConfig(
    val instructions: String,
    val tools: JsonArray,
    val history: List<Pair<String, String>>,
    val rate: Int = RtWire.RATE,
    val maxRounds: Int,
    /** The model that writes down what the person said, when the server has one. */
    val transcribe: String? = null,
    /**
     * The server stops an answer by itself when it hears speech. False over the loudspeaker, where [EchoGuard] and the echo rule decide:
     * an echo must not cut the answer the person listens to. Set when the session opens and not changed in it, so its first event stays
     * the same bytes; a headset that comes later needs no change, since the app then cuts on speech by itself.
     */
    val interrupt: Boolean = true,
)

/** A call of the model, and its [output] once it ran. [written]: the model wrote it into its words, so its name is as it wrote it. */
data class RtCall(val callId: String, val name: String, val arguments: String, val output: String? = null, val written: Boolean = false)

/**
 * One question and answer of a session, to be saved as a turn of the chat. [cut]: the person spoke over the answer. [key]: its first input
 * item, by which a transcript that comes after it was saved finds it, see [RtOut.Reheard].
 */
data class RtTurn(val user: String, val assistant: String, val calls: List<RtCall>, val cut: Boolean, val key: String = "")

sealed interface RtIn {
    data class Server(val event: JsonObject) : RtIn
    /** How much of the answer that plays now the person has heard. */
    data class Played(val ms: Long) : RtIn
    /** All the sound that came has been played. */
    data object PlayedAll : RtIn
    data class Results(val results: List<Pair<String, String>>) : RtIn
    data class Tail(val text: String) : RtIn
    /** The person tapped to speak over the answer, where the phone cannot hear them over it. */
    data object Interrupt : RtIn
    /**
     * Told just before `speech_started`: the answer's sound may still be in the room, as it plays or played a moment ago, over the
     * loudspeaker. Words that start then may be the answer heard back, see [RtWire.echo].
     */
    data class Sounding(val on: Boolean) : RtIn
    /** Told just before `speech_started`: how long ago the last answer ended. */
    data class Since(val ms: Long) : RtIn
    /** The guard let the microphone through over the answer: the answer is turned down, not stopped, until it is known whose sound it is. */
    data object Loud : RtIn
    /** The guard heard a voice clearly louder than the echo for long enough: the person speaks over the answer, which stops. */
    data object Confirmed : RtIn
    /** The guard closed again without hearing the person: what it let through was echo. */
    data object Quiet : RtIn
}

sealed interface RtOut {
    data class Send(val event: JsonObject) : RtOut
    data object Ready : RtOut
    /** The volatile tail of the context engine is due, see [RtIn.Tail]. */
    data object NeedTail : RtOut
    data class Play(val pcm: ByteArray) : RtOut
    /** Drop what waits to be played. */
    data object Stop : RtOut
    /** Turn the answer down to [EchoGuard.DUCK], or back up. */
    data class Duck(val on: Boolean) : RtOut
    data class Calls(val calls: List<RtCall>) : RtOut
    data class Saved(val turn: RtTurn) : RtOut
    /** What the person said in the saved turn [key] was written down only after it was saved: [user] is its words now. */
    data class Reheard(val key: String, val user: String) : RtOut
    /** It did not open. [code] is the error's code, else its type. */
    data class Failed(val code: String, val message: String) : RtOut
}

/**
 * One realtime session as a pure state machine: server events and what the phone did go in, events to send and things to do come out.
 * Both apps run the same cases, `realtime.json`. It never touches a socket, a microphone or a clock.
 */
class RtTalk(private val c: RtConfig) {
    /**
     * [words]: what the server wrote down of each input item of the turn, in the order it heard them. A person who speaks again while a
     * call runs adds to the turn, so the words of both are kept.
     */
    private class Turn {
        val words = LinkedHashMap<String, String>(); val said = StringBuilder(); val calls = mutableListOf<RtCall>(); var responded = false; var cut = false; var cutText = ""
        /** Where the words of the response that is made now start in [said]. */
        var from = 0
        /** Calls made in the turn, those since the last spoken words, and whether the guard against runaway calls stopped them. */
        var made = 0; var quiet = 0; var stopped = false
        /** Input items whose transcript came, or failed. */
        val written = HashSet<String>()
        val heard get() = heardIn(words.keys)
        fun heardIn(items: Set<String>) = words.filterKeys { it in items }.values.map(String::trim).filter(String::isNotEmpty).joinToString(" ")
        /** The answer without the calls the model wrote into it. */
        val shown get() = TextCalls.lift(said.toString()).text
        /** What was heard of the answer: the rounds before the newest whole, of the newest as much as [kept] says. */
        fun heardOf(kept: (String) -> String): String {
            val at = minOf(from, said.length)
            return listOf(TextCalls.lift(said.substring(0, at)).text.trim(), kept(TextCalls.lift(said.substring(at)).text)).filter(String::isNotEmpty).joinToString(" ")
        }
    }

    private var updateSent = false
    var ready = false; private set
    private var failed = false
    /** The turn that is asked or answered now. */
    private var turn: Turn? = null
    /** A turn that was spoken over while its answer was still made: saved when that answer is done. */
    private var cutting: Turn? = null
    /** Saved turns by their input items: a transcript that comes for one later goes to it and starts no turn. */
    private val savedItems = HashMap<String, Turn>()
    /** The server answers by itself when it hears the end of speech. Else the app asks for each answer, after the tail. */
    private var auto = true
    /** The tail is asked for, and an answer follows it. */
    private var due = false
    /** An answer is owed once the one that is made or cancelled now is done. */
    private var owed = false
    private var writtenCalls = 0
    /** Calls that wait for the person's words to be written down, see [release]. */
    private var held: List<RtCall>? = null
    private var cancelled: String? = null
    private var response: String? = null
    private var audioItem: String? = null
    private var playedMs = 0L
    private var receivedBytes = 0L
    private var answerDone = false
    /** Calls that wait for their results. */
    private var waiting = emptyList<RtCall>()
    private var rounds = 0
    private var sounding = false
    private var since = 0L
    /** Input items that do not answer the last question, see [RtWire.acts]: they came late, or may be the question's own words. */
    private val apart = HashSet<String>()
    /** The newest answer the person heard, as saved: what words heard just after it may echo. */
    private var lastSaid = ""
    /**
     * Input items that started while the answer sounded, with the answer's words and the character its sound had reached. Their words
     * are not the person's until they are known not to be its echo: they show nowhere, and nothing is asked or played for them.
     */
    private val suspects = HashMap<String, Suspect>()
    /**
     * [over]: the guard let sound through over the answer before the item started, so short or weakly close words may be its echo. [during]:
     * the answer still played then. [after]: ms from the end of the answer to the item's start.
     */
    private data class Suspect(val said: String, val at: Int, val over: Boolean, val during: Boolean, val after: Long)
    /** The answer is turned down. */
    private var ducked = false
    /** The guard is open and has not decided. */
    private var guardOpen = false
    /** The guard let sound through over the answer that is made now, and whether it heard the person. */
    private var heardOver = false
    private var personOver = false
    /** What the echo rule decided, in numbers only, for the debug log. Read with [notes]. */
    private val noted = mutableListOf<String>()
    /** An answer waits for the words of a suspect item. */
    private var deferred = false
    /** The sound of an answer to suspect words only, until they are known: played if they are the person's, else dropped. */
    private val heldSound = mutableListOf<ByteArray>()
    /** Responses to an echo: what still comes of them is ignored. */
    private val dropped = HashSet<String>()
    /** Words heard while an answer still plays or is made, which may be its echo: a turn only once they are known to be the person's. */
    private var pending: Turn? = null

    /** What the person said in the newest turn, as far as the server wrote it down. */
    val heard get() = turn?.heard.orEmpty()
    /** The words that are being answered, for the screen: what the person says while calls run is answered only after them, so it waits. */
    val question get() = if (asking) turn?.heardIn(working).orEmpty() else heard
    /** The input items that the calls which wait or run now were made for, also those whose words are not written down yet. */
    private var working = emptySet<String>()
    /** The answer so far. None for words that may be an echo: what the model says to its own voice is never shown. */
    val said get() = if (suspectOnly()) "" else turn?.shown.orEmpty()
    /** A response is being made. */
    val answering get() = response != null
    /** Calls wait for the gate or their tools. */
    val asking get() = waiting.isNotEmpty()

    /** The echo rule's numbers since the last call, never words. */
    fun notes(): List<String> = noted.toList().also { noted.clear() }

    fun step(input: RtIn): List<RtOut> {
        if (failed) return emptyList()
        val out = mutableListOf<RtOut>()
        when (input) {
            is RtIn.Server -> server(input.event, out)
            is RtIn.Played -> playedMs = input.ms
            RtIn.PlayedAll -> { audioItem = null; if (answerDone) save(out) }
            is RtIn.Results -> results(input.results, out)
            is RtIn.Tail -> if (ready) {
                if (input.text.isNotBlank()) out += RtOut.Send(RtWire.item("user", input.text))
                if (due) { due = false; out += RtOut.Send(RtWire.responseCreate(toolsLeft = true)) }
            }
            RtIn.Interrupt -> if (waiting.isEmpty()) cut(out)
            is RtIn.Sounding -> sounding = input.on
            is RtIn.Since -> since = input.ms
            RtIn.Loud -> { heardOver = true; guardOpen = true; if (audioItem != null && !ducked) { ducked = true; out += RtOut.Duck(true) } }
            RtIn.Confirmed -> { guardOpen = false; personOver = true; suspects.replaceAll { _, v -> v.copy(over = false) }; if (waiting.isEmpty()) cut(out); relax(out) }
            RtIn.Quiet -> { guardOpen = false; relax(out) }
        }
        return out
    }

    private fun server(e: JsonObject, out: MutableList<RtOut>) {
        val type = e.str("type")
        val rid = e.str("response_id").ifEmpty { e.obj("response")?.str("id").orEmpty() }
        if (cancelled != null && rid == cancelled && type != "response.done") return
        if (rid.isNotEmpty() && rid in dropped) { if (type == "response.done") dropped -= rid; return }
        when (type) {
            "error" -> if (!ready) {
                failed = true
                out += RtOut.Failed(RtProbe.code(e), e.obj("error")?.str("message").orEmpty())
            }
            "session.created" -> if (!updateSent) { updateSent = true; out += RtOut.Send(RtWire.sessionUpdate(c)) }
            "session.updated" -> if (updateSent && !ready) {
                // A session that states no turn detection never hears the end of speech, and Live sends no commit: it would stay quiet.
                if (e.obj("session")?.obj("audio")?.obj("input")?.get("turn_detection") is JsonNull) {
                    failed = true; out += RtOut.Failed(TURNS_OFF, "The session hears no turns"); return
                }
                ready = true
                // A server that does not say that it waits to be asked answers by itself: then the tail goes in before the person speaks.
                auto = (e.obj("session")?.obj("audio")?.obj("input")?.obj("turn_detection")?.get("create_response") as? JsonPrimitive)?.booleanOrNull != false
                c.history.forEach { (role, text) -> out += RtOut.Send(RtWire.item(role, text)) }
                out += RtOut.Ready
                if (auto) out += RtOut.NeedTail
            }
            "input_audio_buffer.speech_started" -> speechStarted(e.str("item_id"), out)
            "input_audio_buffer.committed" -> if (pending?.words?.containsKey(e.str("item_id")) != true) {
                (holder(e.str("item_id")) ?: turn ?: Turn().also { turn = it }).words.getOrPut(e.str("item_id")) { "" }; ask(out)
            }
            "conversation.item.input_audio_transcription.delta" -> e.str("item_id").takeIf { it !in savedItems && it !in suspects }?.let { id ->
                (holder(id) ?: turn)?.let { it.words[id] = it.words[id].orEmpty() + e.str("delta") }
            }
            "conversation.item.input_audio_transcription.completed" -> {
                val id = e.str("item_id"); val words = e.str("transcript").trim()
                suspects.remove(id)?.let { s ->
                    val v = RtWire.heard(words, s.said, s.at, s.over)
                    noted += "heard close=%.2f letters=%d words=%d over=%b %s".format(java.util.Locale.ROOT, RtWire.closeness(words, s.said, s.at), RtWire.letters(words).length, RtWire.words(words), s.over, v.name.lowercase())
                    if (v != RtWire.Heard.PERSON) { echoed(id, out); relax(out); return }
                    if (s.during || RtWire.repeats(words, s.said, s.after)) apart += id
                }
                val old = savedItems[id]
                if (old == null) (holder(id) ?: turn ?: Turn().also { turn = it }).let { it.words[id] = words; it.written += id }
                else if (words.isNotEmpty() && old.words[id] != words) { old.words[id] = words; out += RtOut.Reheard(old.words.keys.first(), old.heard) }
                if (held != null && !unheard()) release(out)
                resolved(out)
            }
            "conversation.item.input_audio_transcription.failed" -> {
                // Words that could not be written down cannot be told from an echo: they are the person's, as without the rule, unless the
                // guard let the answer's sound through before them: then nothing confirms the person, and they go as echo.
                if (suspects.remove(e.str("item_id"))?.over == true) { noted += "heard failed over=true maybe"; echoed(e.str("item_id"), out); relax(out); return }
                (holder(e.str("item_id")) ?: turn)?.written?.add(e.str("item_id"))
                if (held != null && !unheard()) release(out)
                resolved(out)
            }
            "response.created" -> { adopt(out); response = rid.ifEmpty { "response" }; answerDone = false; heardOver = false; personOver = false; (turn ?: Turn().also { turn = it }).let {
                it.responded = true
                // The words of the next round are a sentence of their own.
                if (it.said.isNotEmpty() && !it.said.last().isWhitespace()) it.said.append(' ')
                it.from = it.said.length
            } }
            "response.output_item.added" -> if (e.obj("item")?.str("type") == "message") { audioItem = e.obj("item")?.str("id"); playedMs = 0; receivedBytes = 0 }
            "response.output_audio.delta", "response.audio.delta" -> {
                val pcm = runCatching { Base64.getDecoder().decode(e.str("delta")) }.getOrNull() ?: return
                if (audioItem == null) audioItem = e.str("item_id").ifEmpty { "item" }
                receivedBytes += pcm.size
                if (suspectOnly()) heldSound += pcm else out += RtOut.Play(pcm)
            }
            "response.output_audio_transcript.delta", "response.audio_transcript.delta", "response.output_text.delta", "response.text.delta" -> turn?.said?.append(e.str("delta"))
            "response.done" -> {
                done(e.obj("response"), rid, out)
                if (owed && response == null && cancelled == null && waiting.isEmpty()) { owed = false; ask(out) }
            }
        }
    }

    /** Where the app asks for each answer: the tail first, then the answer, once nothing else is made or waits. */
    private fun ask(out: MutableList<RtOut>) {
        if (auto || due) return
        // Words that may be the answer's echo are answered only once they are known to be the person's.
        if (turn?.words?.keys?.any { it in suspects } == true) { deferred = true; return }
        // The answer after the calls' results hears these words too.
        if (waiting.isNotEmpty()) return
        if (response != null || cancelled != null) { owed = true; return }
        due = true; out += RtOut.NeedTail
    }

    /** The open turn that holds input item [id]. */
    private fun holder(id: String) = listOfNotNull(turn, cutting, pending).firstOrNull { id in it.words }

    /**
     * A server that answers by itself made an answer for words heard over the last one: they become the turn, and the turn before is
     * saved whole, its sound still playing.
     */
    private fun adopt(out: MutableList<RtOut>) {
        val p = pending ?: return
        val t = turn
        if (t != null && (response != null || !answerDone)) return
        if (t != null) save(out, keepAudio = true)
        turn = p; pending = null
    }

    private fun speechStarted(id: String, out: MutableList<RtOut>) {
        val t = turn
        if (since > RtWire.ANSWER_MS) apart += id
        val after = since; since = 0
        if (sounding && c.transcribe != null && id.isNotEmpty()) {
            val playing = t?.takeIf { audioItem != null }?.let { TextCalls.lift(it.said.substring(minOf(it.from, it.said.length))).text }
            val receivedMs = receivedBytes * 1000 / (c.rate * 2L)
            val said = playing ?: lastSaid
            val at = if (playing == null) said.length else if (receivedMs <= 0) 0 else (said.length * minOf(playedMs, receivedMs) / receivedMs).toInt()
            if (said.isNotBlank()) suspects[id] = Suspect(said, at, heardOver && !personOver, playing != null, after)
        }
        sounding = false
        // Words that may be an echo of the answer that plays do not stop it: their transcript does, or the guard, see [RtIn.Confirmed].
        if (id in suspects && (audioItem != null || response != null)) { (pending ?: Turn().also { pending = it }).words.getOrPut(id) { "" }; return }
        // Without a transcript only the guard can tell the person from the echo it let through: the answer plays on, turned down.
        if (c.transcribe == null && ducked && !personOver) return
        if (waiting.isNotEmpty()) return
        if (cut(out)) turn = Turn()
        else if (t == null || t.responded) turn = Turn()
    }

    /** The answer goes back up once the guard is closed and no words it let through wait to be judged. */
    private fun relax(out: MutableList<RtOut>) {
        if (ducked && !guardOpen && suspects.values.none { it.over }) { ducked = false; out += RtOut.Duck(false) }
    }

    /** A suspect item was found to be the person's, or could not be judged: what waited for it goes on. */
    private fun resolved(out: MutableList<RtOut>) {
        promote(out)
        if (suspectOnly()) return
        heldSound.forEach { out += RtOut.Play(it) }; heldSound.clear()
        if (deferred && turn?.words?.keys?.none { it in suspects } != false) { deferred = false; ask(out) }
    }

    /** Words heard over the answer that are the person's: the answer stops now, as on a tap, and they are answered. */
    private fun promote(out: MutableList<RtOut>) {
        val p = pending ?: return
        if (p.words.keys.any { it in suspects }) return
        pending = null
        if (p.words.isEmpty()) return
        if (waiting.isEmpty()) cut(out)
        val t = turn
        if (t == null) turn = p else { t.words.putAll(p.words); t.written += p.written }
        ask(out)
    }

    /** The turn is only words that may be an echo. */
    private fun suspectOnly() = turn?.words?.keys?.let { k -> k.isNotEmpty() && k.all { it in suspects } } == true

    /**
     * Input item [id] was the answer heard back. It leaves the conversation, and a turn that was only it is dropped with all it started:
     * its answer is cancelled and not played, its calls are not run, and nothing is saved.
     */
    private fun echoed(id: String, out: MutableList<RtOut>) {
        out += RtOut.Send(RtWire.delete(id))
        val t = holder(id) ?: return
        t.words.remove(id); t.written.remove(id)
        if (t === pending) { if (t.words.isEmpty()) pending = null else resolved(out); return }
        if (t !== turn || t.words.isNotEmpty()) { if (held != null && !unheard()) release(out); resolved(out); return }
        response?.let { r -> out += RtOut.Send(RtWire.cancel()); dropped += r; response = null }
        held?.forEach { out += RtOut.Send(RtWire.callOutput(it.callId, RtWire.ECHO)) }
        if (heldSound.isNotEmpty() || audioItem != null) out += RtOut.Stop
        held = null; waiting = emptyList(); heldSound.clear(); deferred = false; owed = false
        turn = null; audioItem = null; answerDone = false; rounds = 0
    }

    /** Stops the answer that plays or is made, and keeps what was heard of it. False when there was none. */
    private fun cut(out: MutableList<RtOut>): Boolean {
        val t = turn
        if (t != null && (audioItem != null || response != null)) {
            out += RtOut.Stop
            if (ducked) { ducked = false; out += RtOut.Duck(false) }
            audioItem?.let { out += RtOut.Send(RtWire.truncate(it, playedMs)) }
            t.cut = true
            t.cutText = t.heardOf { RtWire.kept(it, playedMs, receivedBytes * 1000 / (c.rate * 2L)) }
            audioItem = null
            if (response != null) { out += RtOut.Send(RtWire.cancel()); cancelled = response; response = null; cutting = t; turn = null }
            else save(out)
            return true
        }
        return false
    }

    private fun done(r: JsonObject?, rid: String, out: MutableList<RtOut>) {
        if (cancelled != null && rid == cancelled) {
            cancelled = null
            cutting?.let { ct -> val now = turn; turn = ct; save(out, keepAudio = true); turn = now }
            cutting = null
            return
        }
        response = null
        val made = (r?.get("output") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { it.str("type") == "function_call" }
            .map { RtCall(it.str("call_id"), it.str("name"), it.str("arguments")) }
        val calls = if (r?.str("status") == "cancelled") made else made + written(made)
        if (calls.isNotEmpty() && r?.str("status") != "cancelled") {
            if (runaway(calls, out)) return
            rounds++; waiting = calls; working = turn?.words?.keys.orEmpty().toSet()
            // The calls wait until the person's words are written down, to know whether they asked for anything.
            if (unheard()) held = calls else release(out, calls)
            return
        }
        answerDone = true
        if (audioItem == null) save(out)
    }

    /**
     * The calls the model wrote into the words of this response, as calls to run. One that it also made, in this response or earlier in
     * the turn, with the same name and arguments, is not run twice.
     */
    private fun written(made: List<RtCall>): List<RtCall> {
        val t = turn ?: return emptyList()
        val all = made + t.calls
        return TextCalls.lift(t.said.substring(minOf(t.from, t.said.length))).calls.filter { w -> all.none { same(it, w) } }
            .map { w -> RtCall("call_text_${++writtenCalls}", w.name, w.args.toString(), written = true) }
    }

    /**
     * The guard against runaway calls, by counts alone: a second call with no spoken words since the one before, or more than [RtWire.MOST_CALLS]
     * in a turn, is not run. The model is told so and asked once for an answer without tools, which asks the person what they meant. True
     * when the calls were not run.
     */
    private fun runaway(calls: List<RtCall>, out: MutableList<RtOut>): Boolean {
        val t = turn ?: return false
        val spoke = TextCalls.lift(t.said.substring(minOf(t.from, t.said.length))).text.isNotBlank()
        t.quiet = (if (spoke) 0 else t.quiet) + calls.size; t.made += calls.size
        if (!t.stopped && t.quiet < 2 && t.made <= RtWire.MOST_CALLS) return false
        refuse(t, calls, RtWire.NOT_RUN, out)
        return true
    }

    /** The server writes down what the person said, and some of the turn's words are not written yet. */
    private fun unheard(): Boolean = c.transcribe != null && turn?.let { t -> t.words.keys.any { it !in t.written } } == true

    /**
     * Runs the calls, unless the person's words are a fragment, such as one filler word: a reply in speech may answer that, a tool may not,
     * see [RtWire.acts]. Without a transcript there is nothing to count, and the calls run.
     */
    private fun release(out: MutableList<RtOut>, calls: List<RtCall> = held.orEmpty()) {
        held = null
        val t = turn
        val asked = if (t?.words?.any { (id, w) -> id in apart && w.isNotBlank() } == true) "" else lastSaid
        if (t == null || c.transcribe == null || RtWire.acts(t.heard, asked)) { out += RtOut.Calls(calls); return }
        waiting = emptyList()
        refuse(t, calls, RtWire.FRAGMENT, out)
    }

    /** Every call the server has needs an output, also one that is not run. Then one answer without tools. */
    private fun refuse(t: Turn, calls: List<RtCall>, why: String, out: MutableList<RtOut>) {
        for (c in calls) {
            if (c.written) out += RtOut.Send(RtWire.functionCall(c.callId, c.name, c.arguments))
            out += RtOut.Send(RtWire.callOutput(c.callId, why))
        }
        if (!t.stopped) { t.stopped = true; response = GUARD; out += RtOut.Send(RtWire.responseCreate(toolsLeft = false)) }
        // Once stopped, this answer is the last of the turn.
        else { answerDone = true; if (audioItem == null) save(out) }
    }

    private fun same(c: RtCall, w: WrittenCall): Boolean {
        fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
        fun flat(o: JsonObject) = o.mapValues { (_, v) -> (v as? JsonPrimitive)?.content?.trim() ?: v.toString() }
        val args = runCatching { Json.parseToJsonElement(c.arguments) as? JsonObject }.getOrNull() ?: return false
        return key(c.name) == key(w.name) && flat(args) == flat(w.args)
    }

    private fun results(results: List<Pair<String, String>>, out: MutableList<RtOut>) {
        val t = turn ?: return
        for ((id, output) in results) {
            val call = waiting.firstOrNull { it.callId == id }
            if (call?.written == true) out += RtOut.Send(RtWire.functionCall(call.callId, call.name, call.arguments))
            out += RtOut.Send(RtWire.callOutput(id, output))
            call?.let { t.calls += it.copy(output = output) }
        }
        waiting = emptyList()
        out += RtOut.Send(RtWire.responseCreate(toolsLeft = rounds < c.maxRounds))
    }

    /** Saves [turn] and starts a fresh one. [keepAudio]: the newer turn's sound is not touched. */
    private fun save(out: MutableList<RtOut>, keepAudio: Boolean = false) {
        val t = turn ?: return
        if (ducked && !keepAudio) { ducked = false; out += RtOut.Duck(false) }
        t.words.keys.forEach { savedItems[it] = t }
        val answer = if (t.cut) t.cutText else t.shown.trim()
        lastSaid = answer
        out += RtOut.Saved(RtTurn(t.heard.ifBlank { SPOKEN }, answer, t.calls.toList(), t.cut, t.words.keys.firstOrNull().orEmpty()))
        if (auto) out += RtOut.NeedTail
        turn = null; answerDone = false; rounds = 0
        if (!keepAudio) audioItem = null
    }

    companion object {
        /** The person's words when the server wrote none down. */
        const val SPOKEN = LiveText.NO_TRANSCRIPT
        /** Stands for the answer the guard asked for, until the server names it. */
        private const val GUARD = "guard"
        /** The refusal of a session that turned the server's turn detection off. */
        const val TURNS_OFF = "turn_detection_off"
    }
}

internal fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.obj(k: String) = this[k] as? JsonObject
