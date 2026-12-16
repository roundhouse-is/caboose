package app.caboose.realtime

import kotlinx.serialization.json.*
import java.util.Base64

/** What a realtime session is opened with. [tools] are already in the realtime form, see [RtWire.tool]. [history] is role and text. */
class RtConfig(
    val instructions: String,
    val tools: JsonArray,
    val history: List<Pair<String, String>>,
    val rate: Int = RtWire.RATE,
    val maxRounds: Int,
    /** The model that writes down what the person said, when the server has one. */
    val transcribe: String? = null,
)

/** A call of the model, and its [output] once it ran. */
data class RtCall(val callId: String, val name: String, val arguments: String, val output: String? = null)

/** One question and answer of a session, to be saved as a turn of the chat. [cut]: the person spoke over the answer. */
data class RtTurn(val user: String, val assistant: String, val calls: List<RtCall>, val cut: Boolean)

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
}

sealed interface RtOut {
    data class Send(val event: JsonObject) : RtOut
    data object Ready : RtOut
    /** The volatile tail of the context engine is due, see [RtIn.Tail]. */
    data object NeedTail : RtOut
    data class Play(val pcm: ByteArray) : RtOut
    /** Drop what waits to be played. */
    data object Stop : RtOut
    data class Calls(val calls: List<RtCall>) : RtOut
    data class Saved(val turn: RtTurn) : RtOut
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
        val heard get() = words.values.map(String::trim).filter(String::isNotEmpty).joinToString(" ")
    }

    private var updateSent = false
    var ready = false; private set
    private var failed = false
    /** The turn that is asked or answered now. */
    private var turn: Turn? = null
    /** A turn that was spoken over while its answer was still made: saved when that answer is done. */
    private var cutting: Turn? = null
    /** Input items of saved turns: a transcript that comes for one later starts no turn. */
    private val savedItems = HashSet<String>()
    private var cancelled: String? = null
    private var response: String? = null
    private var audioItem: String? = null
    private var playedMs = 0L
    private var receivedBytes = 0L
    private var answerDone = false
    /** Calls that wait for their results. */
    private var waiting = emptyList<RtCall>()
    private var rounds = 0

    /** What the person said in the newest turn, as far as the server wrote it down. */
    val heard get() = turn?.heard.orEmpty()
    /** The answer so far. */
    val said get() = turn?.said?.toString().orEmpty()
    /** A response is being made. */
    val answering get() = response != null
    /** Calls wait for the gate or their tools. */
    val asking get() = waiting.isNotEmpty()

    fun step(input: RtIn): List<RtOut> {
        if (failed) return emptyList()
        val out = mutableListOf<RtOut>()
        when (input) {
            is RtIn.Server -> server(input.event, out)
            is RtIn.Played -> playedMs = input.ms
            RtIn.PlayedAll -> { audioItem = null; if (answerDone) save(out) }
            is RtIn.Results -> results(input.results, out)
            is RtIn.Tail -> out += RtOut.Send(RtWire.item("user", input.text))
            RtIn.Interrupt -> if (waiting.isEmpty()) cut(out)
        }
        return out
    }

    private fun server(e: JsonObject, out: MutableList<RtOut>) {
        val type = e.str("type")
        val rid = e.str("response_id").ifEmpty { e.obj("response")?.str("id").orEmpty() }
        if (cancelled != null && rid == cancelled && type != "response.done") return
        when (type) {
            "error" -> if (!ready) {
                val err = e.obj("error")
                failed = true
                out += RtOut.Failed(err?.str("code")?.ifEmpty { null } ?: err?.str("type")?.ifEmpty { null } ?: "error", err?.str("message").orEmpty())
            }
            "session.created" -> if (!updateSent) { updateSent = true; out += RtOut.Send(RtWire.sessionUpdate(c)) }
            "session.updated" -> if (updateSent && !ready) {
                // A session that states no turn detection never hears the end of speech, and Live sends no commit: it would stay quiet.
                if (e.obj("session")?.obj("audio")?.obj("input")?.get("turn_detection") is JsonNull) {
                    failed = true; out += RtOut.Failed(TURNS_OFF, "The session hears no turns"); return
                }
                ready = true
                c.history.forEach { (role, text) -> out += RtOut.Send(RtWire.item(role, text)) }
                out += RtOut.Ready; out += RtOut.NeedTail
            }
            "input_audio_buffer.speech_started" -> speechStarted(out)
            "input_audio_buffer.committed" -> (holder(e.str("item_id")) ?: turn ?: Turn().also { turn = it }).words.getOrPut(e.str("item_id")) { "" }
            "conversation.item.input_audio_transcription.delta" -> e.str("item_id").takeIf { it !in savedItems }?.let { id ->
                (holder(id) ?: turn)?.let { it.words[id] = it.words[id].orEmpty() + e.str("delta") }
            }
            "conversation.item.input_audio_transcription.completed" -> e.str("item_id").takeIf { it !in savedItems }?.let { id ->
                (holder(id) ?: turn ?: Turn().also { turn = it }).words[id] = e.str("transcript").trim()
            }
            "response.created" -> { response = rid.ifEmpty { "response" }; answerDone = false; (turn ?: Turn().also { turn = it }).responded = true }
            "response.output_item.added" -> if (e.obj("item")?.str("type") == "message") { audioItem = e.obj("item")?.str("id"); playedMs = 0; receivedBytes = 0 }
            "response.output_audio.delta", "response.audio.delta" -> {
                val pcm = runCatching { Base64.getDecoder().decode(e.str("delta")) }.getOrNull() ?: return
                if (audioItem == null) audioItem = e.str("item_id").ifEmpty { "item" }
                receivedBytes += pcm.size; out += RtOut.Play(pcm)
            }
            "response.output_audio_transcript.delta", "response.audio_transcript.delta", "response.output_text.delta", "response.text.delta" -> turn?.said?.append(e.str("delta"))
            "response.done" -> done(e.obj("response"), rid, out)
        }
    }

    /** The open turn that holds input item [id]. */
    private fun holder(id: String) = listOfNotNull(turn, cutting).firstOrNull { id in it.words }

    private fun speechStarted(out: MutableList<RtOut>) {
        val t = turn
        if (waiting.isNotEmpty()) return
        if (cut(out)) turn = Turn()
        else if (t == null || t.responded) turn = Turn()
    }

    /** Stops the answer that plays or is made, and keeps what was heard of it. False when there was none. */
    private fun cut(out: MutableList<RtOut>): Boolean {
        val t = turn
        if (t != null && (audioItem != null || response != null)) {
            out += RtOut.Stop
            audioItem?.let { out += RtOut.Send(RtWire.truncate(it, playedMs)) }
            t.cut = true
            t.cutText = RtWire.kept(t.said.toString(), playedMs, receivedBytes * 1000 / (c.rate * 2L))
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
        val calls = (r?.get("output") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { it.str("type") == "function_call" }
            .map { RtCall(it.str("call_id"), it.str("name"), it.str("arguments")) }
        if (calls.isNotEmpty() && r?.str("status") != "cancelled") {
            rounds++; waiting = calls; out += RtOut.Calls(calls); return
        }
        answerDone = true
        if (audioItem == null) save(out)
    }

    private fun results(results: List<Pair<String, String>>, out: MutableList<RtOut>) {
        val t = turn ?: return
        for ((id, output) in results) {
            out += RtOut.Send(RtWire.callOutput(id, output))
            waiting.firstOrNull { it.callId == id }?.let { t.calls += it.copy(output = output) }
        }
        waiting = emptyList()
        out += RtOut.Send(RtWire.responseCreate(toolsLeft = rounds < c.maxRounds))
    }

    /** Saves [turn] and starts a fresh one. [keepAudio]: the newer turn's sound is not touched. */
    private fun save(out: MutableList<RtOut>, keepAudio: Boolean = false) {
        val t = turn ?: return
        savedItems += t.words.keys
        out += RtOut.Saved(RtTurn(t.heard.ifBlank { SPOKEN }, if (t.cut) t.cutText else t.said.toString().trim(), t.calls.toList(), t.cut))
        out += RtOut.NeedTail
        turn = null; answerDone = false; rounds = 0
        if (!keepAudio) audioItem = null
    }

    companion object {
        /** The person's words when the server wrote none down. */
        const val SPOKEN = "[Spoken]"
        /** The refusal of a session that turned the server's turn detection off. */
        const val TURNS_OFF = "turn_detection_off"
    }
}

internal fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.obj(k: String) = this[k] as? JsonObject
