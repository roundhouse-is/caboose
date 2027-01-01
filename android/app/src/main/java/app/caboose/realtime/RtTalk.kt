package app.caboose.realtime

import app.caboose.agent.LiveText
import app.caboose.agent.MovedTimes
import app.caboose.agent.RtSetup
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

/**
 * A call of the model, and its [output] once it ran. [written]: the model wrote it into its words, so its name is as it wrote it. [person]: set
 * when the app had the model make the call, to what the person said, blank when nobody wrote it down, see [app.caboose.agent.Unasked]. [heard]: what the person said, where somebody wrote it down.
 */
data class RtCall(val callId: String, val name: String, val arguments: String, val output: String? = null, val written: Boolean = false, val person: String? = null, val heard: String = "")

/**
 * One question and answer of a session, to be saved as a turn of the chat. [cut]: the person spoke over the answer. [key]: its first input
 * item, by which a transcript that comes after it was saved finds it, see [RtOut.Reheard]. [app]: the answer is that of [RtOut.Say].
 */
data class RtTurn(val user: String, val assistant: String, val calls: List<RtCall>, val cut: Boolean, val key: String = "", val app: Boolean = false)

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
    /** Somebody has spoken into an answer that is ready for [RtWire.WAIT_MS]. A television would keep it back for ever, so it is told now. */
    data object Enough : RtIn
    /** Where the phone hears the turns ([RtTalk.own]) or keeps the words ([RtTalk.holds]), see [TurnEar]: the person began to speak, their sound, and its end. */
    data object Spoke : RtIn
    data class Sound(val pcm: ByteArray) : RtIn
    data class Ended(val real: Boolean) : RtIn
    /** Whether the answer of [RtOut.Judge] number [of] still owes the person a look-up. */
    data class Owes(val of: Int, val on: Boolean) : RtIn
    /** What the words of [RtOut.Weigh] number [of] are for the look-up they were said in. */
    data class Weighed(val of: Int, val meant: Meant) : RtIn
    /** The time of [RtOut.Wait] number [of] is over. */
    data class Unanswered(val of: Int) : RtIn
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
    /** The person's sound to send, where the phone hears the turns. */
    data class Sound(val pcm: ByteArray) : RtOut
    /** The server writes nothing down: [pcm] is what the person said as input item [id], for an ear of the phone. */
    data class Write(val id: String, val pcm: ByteArray) : RtOut
    /** The model answered [person], blank when nobody wrote that down, without a call: does [answer] only promise what `ask` does? [RtIn.Owes] has to follow, in time, see [RtOwes]. */
    data class Judge(val of: Int, val person: String, val answer: String, /** Only whether it says that something was done: the model calls by itself. */ val claims: Boolean = false) : RtOut
    /** The person said [pcm] while [calls] ran or were answered. [RtIn.Weighed] may follow, see [RtMeant]; without it they are one more question. */
    data class Weigh(val of: Int, val calls: List<RtCall>, val pcm: ByteArray) : RtOut
    /** The model ended its turn without a word: the app says [words] with a voice of its own, or the person would wait for good. */
    data class Say(val words: String) : RtOut
    /** The server told of an error while an answer is awaited, and does not say whether that still comes: [RtIn.Unanswered] has to follow after [RtWire.LOST_MS]. */
    data class Wait(val of: Int) : RtOut
    /** The calls that run now are not wanted any more. */
    data object Halt : RtOut
}

/**
 * One realtime session as a pure state machine: server events and what the phone did go in, events to send and things to do come out.
 * Both apps run the same cases, `realtime.json`. It never touches a socket, a microphone or a clock.
 */
class RtTalk(private val c: RtConfig) {
    /** [words]: what the server wrote down of each input item of the turn, in the order it heard them. */
    private class Turn {
        val words = LinkedHashMap<String, String>(); val said = StringBuilder(); val calls = mutableListOf<RtCall>(); var responded = false; var cut = false; var cutText = ""
        /** Where the words of the response that is made now start in [said]. */
        var from = 0
        /** Calls made in the turn, those since the last spoken words, and whether the guard against runaway calls stopped them. */
        var made = 0; var quiet = 0; var stopped = false
        /** The newest calls that ran took the person's words along. */
        var told = false
        /** Input items whose transcript came, or failed. */
        val written = HashSet<String>()
        /** The model was told to call `ask` after all. Once in a turn. */
        var nudged = false
        /** The words are the app's own, see [RtOut.Say]. */
        var app = false
        /** The answer that is made now has sound. */
        var sounds = false
        /** The person or the server called the answer off, so nothing is missing where it has no words. */
        var off = false
        /** The answer before this turn, which its words may reply to, once [lastSaid] is that of the turn itself. */
        var before: String? = null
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

    /** The server states that it hears no turns, so the phone does: it sends only what the person says, and says where that ends. */
    var own = false; private set
    /** The server writes down what the person says. */
    private var writes = c.transcribe != null
    /** The rate the server states for its sound, where the phone hears the turns. */
    private var outRate = c.rate
    /** The person speaks now. */
    private var speaking = false
    /**
     * The server hears them speak now. A server that is asked for an answer meanwhile ends the half-said words there, and each such end would
     * ask for one more answer. [stops]: it says where the speech ends.
     */
    private var hears = false
    private var stops = false
    /** What the person said while calls ran or their results were told, each with its number. A turn of its own once that answer was heard. */
    private val kept = mutableListOf<Said>()
    /** [over]: they stopped an answer, so they are never dropped. */
    private class Said(val of: Int) { val parts = mutableListOf<ByteArray>(); var over = false }
    private var weighed = 0
    /** The calls whose results are looked up or told. */
    private var sought = emptyList<RtCall>()
    /** The results are here, and their answer waits until the person has said what they say now. */
    private var ripe = false
    /** The answer to the results is asked for and has not begun, where the server hears the turns. */
    private var telling = false
    /** The server heard words while calls waited. It takes no results after them, see [RtWire.found]. */
    private var between = false
    /** The kept words went to the server just now: they are older than the answer before them, so they neither echo nor answer it. */
    private var late = false
    /** The sound since the last end of words, and that of the ends the server has not taken yet. */
    private val spoken = java.io.ByteArrayOutputStream()
    private val ends = ArrayDeque<End>()
    /** [first] of those that go in together, for which one answer is asked. */
    private class End(val pcm: ByteArray, val first: Boolean)
    /** The server refused an end of those that went in with the newest one it answered to, which cost an answer already. */
    private var refused = false
    /** The server took an end of words once, and made an answer once. */
    private var took = false
    private var answered = false
    /** An error came that may have been for another event than the one it was taken for, so an answer that was given up may still come. */
    private var doubt = false
    /** The code of the error that cost the last answer, empty once the next one begins. */
    var lost = ""; private set
    /** An answer was lost, and none came whole since. A second one ends the session. */
    private var missed = false
    /** An answer is asked for and not begun. [revoked]: it is not wanted any more, and is cancelled once it begins. */
    private var asked = false
    private var revoked = false
    private var askedTools = true
    /** A cancel can come before the answer is really made and is lost then: it goes once more with the first of what still comes. */
    private var insist = false
    /** The server takes text with the sound; whether it can shorten an answer, and that it was asked to and may say no. */
    private var both = true
    private var shortens = true
    private var shortening = false
    /** The number of the last [RtOut.Wait], and whether it still counts. */
    private var lastWait = 0
    private var doubted = false
    private var lostCode = ""
    private var lostWords = ""
    /** What [RtOut.Say] asked for may still sound. */
    private var sayingOwn = false
    /** The turn whose answer is judged, and the number of that question. It is saved once it is known what follows. */
    private var judging: Turn? = null
    private var judged = 0
    /** The question waits until the person's words are written down. */
    private var unsent = false
    /** Turns in which the model called by itself, since an answer last owed a look-up. */
    private var byItself = 0
    /** The call that was left out is asked for and has not begun; then the response that makes it, whose words nobody hears. */
    private var nudging = false
    private var silent: String? = null
    /** False once the server refused to be told to call. */
    private var nudges = true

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
    /** The person says something now that stays on the phone. */
    val speaks get() = speaking && kept.isNotEmpty()
    /** How many times that was no speech after all, so that no [RtOut.Weigh] came of it. */
    var noises = 0; private set
    /** The server waits for the end of what the person says. */
    val listens get() = hears
    /** The results are here, and only what somebody says now keeps their answer back. */
    val waits get() = ripe
    /** The person's sound stays on the phone and comes in as [RtIn.Spoke], [RtIn.Sound] and [RtIn.Ended]: a server takes no results after newer words. */
    val holds get() = waiting.isNotEmpty() || kept.isNotEmpty()

    /** The echo rule's numbers since the last call, never words. */
    fun notes(): List<String> = noted.toList().also { noted.clear() }

    fun step(input: RtIn): List<RtOut> {
        if (failed) return emptyList()
        val out = mutableListOf<RtOut>()
        when (input) {
            is RtIn.Server -> server(input.event, out)
            is RtIn.Played -> playedMs = input.ms
            RtIn.PlayedAll -> { audioItem = null; sayingOwn = false; if (answerDone && judging == null) save(out) }
            is RtIn.Owes -> if (judging != null && input.of == judged) owes(input.on, out)
            is RtIn.Results -> results(input.results, out)
            is RtIn.Tail -> if (ready) {
                if (input.text.isNotBlank() && (due || auto)) out += RtOut.Send(RtWire.item("user", input.text))
                if (due) { due = false; create(true, out) }
            }
            RtIn.Interrupt -> if (sayingOwn) hush(out) else if (waiting.isEmpty() && !cut(out) && (judging != null || nudging)) { if (own && asked) revoke(); save(out) }
            is RtIn.Sounding -> sounding = input.on
            is RtIn.Since -> since = input.ms
            RtIn.Loud -> { heardOver = true; guardOpen = true; if (audioItem != null && !ducked) { ducked = true; out += RtOut.Duck(true) } }
            RtIn.Confirmed -> { hush(out); guardOpen = false; personOver = true; suspects.replaceAll { _, v -> v.copy(over = false) }; if (waiting.isEmpty()) cut(out); relax(out) }
            RtIn.Quiet -> { guardOpen = false; relax(out) }
            RtIn.Enough -> if (ripe && !hears) tell(out)
            RtIn.Spoke -> spoke(out)
            is RtIn.Sound -> if (speaking) { kept.lastOrNull()?.let { it.parts += input.pcm } ?: sound(input.pcm, out) }
            is RtIn.Ended -> if (speaking) ended(input.real, out)
            is RtIn.Weighed -> weighed(input.of, input.meant, out)
            is RtIn.Unanswered -> if (doubted && input.of == lastWait) unanswered(out)
        }
        if (!failed) next(out)
        return out
    }

    private fun fail(code: String, message: String, out: MutableList<RtOut>) { failed = true; out += RtOut.Failed(code, message) }

    private fun sound(pcm: ByteArray, out: MutableList<RtOut>) { if (own && !writes) spoken.write(pcm); out += RtOut.Sound(pcm) }
    private fun commit(out: MutableList<RtOut>, first: Boolean = true) { ends += End(spoken.toByteArray(), first); spoken.reset(); out += RtOut.Send(RtWire.commit()) }
    /** The app's own words stop for the person, and for a newer answer. */
    private fun hush(out: MutableList<RtOut>) { if (sayingOwn) { sayingOwn = false; out += RtOut.Stop } }

    /** An error came, and then no answer: the turn ends with what is known, see [save]. */
    private fun unanswered(out: MutableList<RtOut>) {
        doubted = false; telling = false; asked = false; response = null
        val t = turn ?: return
        t.responded = true
        endTurn(out); lose(lostCode, lostWords, out)
    }
    private fun create(toolsLeft: Boolean, out: MutableList<RtOut>) {
        hush(out); doubted = false
        asked = true; askedTools = toolsLeft
        out += RtOut.Send(RtWire.responseCreate(toolsLeft, soundOnly = own && !both))
    }

    /** The person began to speak: the answer that sounds stops, and one that has not begun waits until they have said it all. */
    private fun spoke(out: MutableList<RtOut>) {
        speaking = true
        if (holds || !own) {
            // An answer that has not sounded yet plays: these may be no words to the assistant.
            kept += Said(++weighed).also { if (waiting.isEmpty() && audioItem != null && receivedBytes > 0) it.over = cut(out) }
            return
        }
        goesOn(out)
    }

    /**
     * New words of the person. They join those whose answer is not asked for, has not begun, or was not heard yet, and one answer is for all of
     * them. After an answer they heard, or a call that ran, they are a turn of their own.
     */
    private fun goesOn(out: MutableList<RtOut>) {
        if (due) { due = false; owed = true; return }
        if (ripe) return
        // A call that was left out is no answer to wait for: the new words go first.
        val before = asked && !nudging
        if (asked && !auto) { revoke(); owed = before }
        if (cut(out, joins = true)) { if (turn == null) turn = Turn() }
        else if (!before && turn?.responded != false) { save(out); turn = Turn() }
    }

    /** The answer that was asked for and has not begun is not wanted. */
    private fun revoke() {
        asked = false; revoked = true; nudging = false; telling = false
        if (response == GUARD) { response = null; turn?.apply { stopped = false; made = 0; quiet = 0 } }
    }

    private fun ended(real: Boolean, out: MutableList<RtOut>) {
        speaking = false
        kept.lastOrNull()?.let { s ->
            if (real) out += RtOut.Weigh(s.of, sought, s.parts.fold(ByteArray(0), ByteArray::plus)) else { kept -= s; noises++ }
            if (ripe && !hears) tell(out)
            return
        }
        if (real) { owed = false; commit(out); return }
        // The sound may be in the conversation already. No answer is asked for it, but the one it held up is.
        spoken.reset(); out += RtOut.Send(RtWire.clear())
        if (owed) { owed = false; ask(out) }
    }

    /**
     * What the person said during a look-up is known. Words that are nothing to the assistant are dropped. A look-up they call off ends without
     * an answer, and the words get none either, unless they say what is wanted instead.
     */
    private fun weighed(of: Int, meant: Meant, out: MutableList<RtOut>) {
        val at = kept.indexOfFirst { it.of == of }
        if (at < 0 || meant == Meant.MORE) return
        if (meant == Meant.NOTHING) { if (!kept[at].over) kept.removeAt(at); return }
        // What they asked before that is off too.
        repeat(if (meant == Meant.OFF) at + 1 else at) { kept.removeAt(0) }
        val untold = ripe; ripe = false
        if (waiting.isEmpty()) { if (untold) { turn?.off = true; endTurn(out) } else cut(out); return }
        out += RtOut.Halt
        waiting.forEach { answer(it, RtWire.OFF, out) }
        waiting = emptyList(); held = null
        turn?.off = true
        endTurn(out)
    }

    /** The words kept during a look-up go to the server as the next turn, once the answer before them was heard or stopped. */
    private fun next(out: MutableList<RtOut>) {
        // A turn that the server began on a sound and never ended is no turn to wait for.
        val open = turn?.let { it.responded || it.words.isNotEmpty() || it.calls.isNotEmpty() } == true
        if (kept.isEmpty() || speaking || open || cancelled != null || response != null || asked || revoked) return
        var first = true
        for (s in kept) {
            s.parts.forEach { sound(it, out) }
            // A server that hears the turns finds the end of these words only in the quiet after them.
            if (own) commit(out, first) else out += RtOut.Sound(ByteArray(c.rate * 2 * RtWire.SILENCE_MS / 1000))
            first = false
        }
        kept.clear(); late = !own
    }

    /** The answer to the results. */
    private fun tell(out: MutableList<RtOut>) { ripe = false; telling = !own; create(rounds < c.maxRounds, out) }

    /**
     * An error while the phone hears the turns. It does not say which event it answers, but the server takes them in order. Only one that
     * lasts, see [RtProbe.no], says that the server cannot do what was never done here before. One that passes ends the session where no
     * words went in yet, with its own code, and else costs one answer. The second answer in a row that is lost ends it too, see [lose].
     */
    private fun wrong(e: JsonObject, out: MutableList<RtOut>) {
        val message = e.obj("error")?.str("message").orEmpty(); val code = RtProbe.code(e); val no = RtProbe.no(0, code)
        doubt = true
        when {
            shortening -> { shortening = false; shortens = false }
            ends.isNotEmpty() -> {
                val first = ends.removeFirst().first; val told = refused && !first
                refused = true
                if (!took) return fail(if (no == RtNo.DAY) TURNS_OFF else code, message, out)
                // The turn has an answer or calls already, and nothing is left that would bring it to its end.
                if (turn?.responded == true && ends.isEmpty() && !asked && !due && response == null && waiting.isEmpty()) { answerDone = true; if (audioItem == null) save(out) }
                if (!told) lose(code, message, out)
            }
            revoked -> { revoked = false; if (owed && !speaking) { owed = false; ask(out) } }
            asked && !answered && no != RtNo.PASSES -> if (both && no == RtNo.DAY) { both = false; create(askedTools, out) } else fail(code, message, out)
            asked -> { asked = false; response = null; answerDone = true; if (audioItem == null || missed) save(out); lose(code, message, out) }
        }
    }

    /** A turn got no answer. A server that goes on like that would leave the person without a word for good, so the loop takes over. */
    private fun lose(code: String, message: String, out: MutableList<RtOut>) { if (missed) fail(code, message, out); lost = code; missed = true }

    private fun server(e: JsonObject, out: MutableList<RtOut>) {
        val type = e.str("type")
        val rid = e.str("response_id").ifEmpty { e.obj("response")?.str("id").orEmpty() }
        if (cancelled != null && rid == cancelled && type != "response.done") { if (insist) { insist = false; out += RtOut.Send(RtWire.cancel()) }; return }
        if (rid.isNotEmpty() && rid in dropped) { if (type == "response.done") dropped -= rid; return }
        if (rid.isNotEmpty() && rid == silent && type != "response.done") return
        if (rid.isNotEmpty()) doubted = false
        // One that passes, such as a busy server, says nothing about the next time.
        if (type == "error" && nudging) { nudging = false; nudges = RtProbe.no(0, RtProbe.code(e)) == RtNo.PASSES; asked = false; endTurn(out); return }
        when (type) {
            "error" -> if (own && both && !ready && RtProbe.no(0, RtProbe.code(e)) == RtNo.DAY) { both = false; out += RtOut.Send(RtWire.sessionUpdate(c, own = true, text = false)) }
                else if (!ready) fail(RtProbe.code(e), e.obj("error")?.str("message").orEmpty(), out)
                else if (own) wrong(e, out)
                else if (e.obj("error")?.str("message")?.contains("conversation.item.truncate", ignoreCase = true) == true) { shortening = false; shortens = false }
                // It may be for the answer that was asked for, which nobody should wait for then, or for something before it, and the answer still comes.
                else { if (telling || asked || response != null) { doubted = true; lostCode = RtProbe.code(e); lostWords = e.obj("error")?.str("message").orEmpty(); out += RtOut.Wait(++lastWait) }
                    asked = false; if (revoked) { revoked = false; if (owed) { owed = false; ask(out) } } }
            "session.created" -> if (!updateSent) { updateSent = true; out += RtOut.Send(RtWire.sessionUpdate(c)) }
            "session.updated" -> if (updateSent && !ready) {
                val audio = e.obj("session")?.obj("audio")
                if (!own && audio?.obj("input")?.get("turn_detection") is JsonNull) {
                    // Such a session states the sound that it makes. One without any would answer in text that nobody hears.
                    val sound = audio.obj("output") ?: return fail(NO_SOUND, "The model makes no sound", out)
                    own = true; auto = false; writes = writes && audio.obj("input")?.obj("transcription") != null
                    outRate = (sound.obj("format")?.get("rate") as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: c.rate
                    out += RtOut.Send(RtWire.sessionUpdate(c, own = true)); return
                }
                ready = true
                if (own) { out += RtOut.Ready; return }
                // A server that does not say that it waits to be asked answers by itself: then the tail goes in before the person speaks.
                auto = (e.obj("session")?.obj("audio")?.obj("input")?.obj("turn_detection")?.get("create_response") as? JsonPrimitive)?.booleanOrNull != false
                out += RtOut.Ready
                if (auto) out += RtOut.NeedTail
            }
            "input_audio_buffer.speech_started" -> if (!own) speechStarted(e.str("item_id"), out)
            "input_audio_buffer.speech_stopped" -> { stops = true; hears = false }
            "conversation.item.truncated" -> shortening = false
            "input_audio_buffer.committed" -> { if (!stops) hears = false; if (pending?.words?.containsKey(e.str("item_id")) != true) {
                if (waiting.isNotEmpty()) between = true
                if (own) { shortening = false; took = true; ends.removeFirstOrNull()?.let { if (it.first) refused = false; if (!writes && it.pcm.isNotEmpty()) out += RtOut.Write(e.str("item_id"), it.pcm) } }
                (holder(e.str("item_id")) ?: turn ?: Turn().also { turn = it }).words.getOrPut(e.str("item_id")) { "" }; ask(out)
            } }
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
                judge(out)
            }
            "conversation.item.input_audio_transcription.failed" -> {
                // Words that could not be written down cannot be told from an echo: they are the person's, as without the rule, unless the
                // guard let the answer's sound through before them: then nothing confirms the person, and they go as echo.
                if (suspects.remove(e.str("item_id"))?.over == true) { noted += "heard failed over=true maybe"; echoed(e.str("item_id"), out); relax(out); return }
                (holder(e.str("item_id")) ?: turn)?.written?.add(e.str("item_id"))
                if (held != null && !unheard()) release(out)
                resolved(out)
                judge(out)
            }
            "response.created" -> { if ((own || revoked) && !wanted(rid.ifEmpty { "response" }, out)) return
                asked = false
                // One that answers by itself does so at the end of the words.
                if (auto) hears = false
                if (nudging) {
                    nudging = false
                    // The person spoke on meanwhile.
                    if (turn?.nudged != true) { cancelled = rid; insist = own; out += RtOut.Send(RtWire.cancel()); return }
                    silent = rid; response = rid; return
                }
                lost = ""; telling = false; adopt(out); response = rid.ifEmpty { "response" }; answerDone = false; heardOver = false; personOver = false; (turn ?: Turn().also { turn = it }).let {
                it.responded = true; it.sounds = false
                // The words of the next round are a sentence of their own.
                if (it.said.isNotEmpty() && !it.said.last().isWhitespace()) it.said.append(' ')
                it.from = it.said.length
            } }
            "response.output_item.added" -> if (e.obj("item")?.str("type") == "message") { audioItem = e.obj("item")?.str("id"); playedMs = 0; receivedBytes = 0 }
            "response.output_audio.delta", "response.audio.delta" -> {
                val pcm = runCatching { Base64.getDecoder().decode(e.str("delta")) }.getOrNull()?.let { app.caboose.audio.Pcm.resample(it, outRate, c.rate) } ?: return
                if (audioItem == null) audioItem = e.str("item_id").ifEmpty { "item" }
                receivedBytes += pcm.size; if (pcm.isNotEmpty()) turn?.sounds = true
                if (suspectOnly()) heldSound += pcm else out += RtOut.Play(pcm)
            }
            "response.output_audio_transcript.delta", "response.audio_transcript.delta", "response.output_text.delta", "response.text.delta" -> turn?.said?.append(e.str("delta"))
            "response.done" -> {
                done(e.obj("response"), rid, out)
                if (owed && response == null && cancelled == null && waiting.isEmpty()) { owed = false; ask(out) }
            }
        }
    }

    /**
     * Where the phone hears the turns: whether the answer [id] that begins now was asked for and still is. One that nobody asked for comes
     * from a model that answers while it listens and needs the sound of the room all the time, which this way does not send. After an answer
     * that was asked for, or an error, it is one too many: it is dropped, and the talk goes on.
     */
    private fun wanted(id: String, out: MutableList<RtOut>): Boolean {
        if (revoked) { revoked = false; cancelled = id; insist = own; out += RtOut.Send(RtWire.cancel()); return false }
        if (!asked && (answered || doubt)) {
            if (response != null) dropped += id else { cancelled = id; insist = true; out += RtOut.Send(RtWire.cancel()) }
            return false
        }
        if (!asked) { fail(TURNS_OFF, "The model answers while it listens", out); return false }
        asked = false; answered = true
        return true
    }

    /** Where the app asks for each answer: the tail first, then the answer, once nothing else is made or waits. */
    private fun ask(out: MutableList<RtOut>) {
        if (auto || due) return
        // Every end of words goes before the answer is asked for, so that answer is for all of them.
        if (own && (asked || response != null)) return
        if (speaking || hears || revoked) { owed = true; return }
        // Words that may be the answer's echo are answered only once they are known to be the person's.
        if (turn?.words?.keys?.any { it in suspects } == true) { deferred = true; return }
        // The answer after the calls' results hears these words too.
        if (waiting.isNotEmpty()) return
        if (response != null || cancelled != null || asked) { owed = true; return }
        owed = false
        if (ripe) return tell(out)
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
        hears = true
        if (late) { late = false; sounding = false; apart += id }
        if (since > RtWire.ANSWER_MS) apart += id
        val after = since; since = 0
        if (sounding && writes && id.isNotEmpty()) {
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
        if (!writes && ducked && !personOver) return
        if (waiting.isNotEmpty()) return
        goesOn(out)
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
        if (waiting.isEmpty() && !cut(out, joins = true) && (judging != null || nudging)) save(out)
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

    /**
     * Stops the answer that plays or is made, and keeps what was heard of it. False when there was none. [joins]: the person goes on speaking, so
     * a turn of whose answer they heard no word stays open for the new ones.
     */
    private fun cut(out: MutableList<RtOut>, joins: Boolean = false): Boolean {
        val t = turn
        // The answer was heard whole, and only the call that nobody hears is made.
        if (t != null && audioItem == null && response != null && response == silent) {
            out += RtOut.Send(RtWire.cancel()); insist = own; cancelled = response; response = null; silent = null
            save(out)
            return true
        }
        if (t != null && (audioItem != null || response != null)) {
            out += RtOut.Stop
            if (ducked) { ducked = false; out += RtOut.Duck(false) }
            if (response == GUARD) revoke()
            audioItem?.let { if (shortens) { shortening = own; out += RtOut.Send(RtWire.truncate(it, playedMs)) } }
            t.cut = true
            t.cutText = t.heardOf { RtWire.kept(it, playedMs, receivedBytes * 1000 / (c.rate * 2L)) }
            val sounds = audioItem != null
            audioItem = null
            // Where the server writes no words of its own, only the time says whether something was heard.
            if (joins && t.made == 0 && !t.nudged && t.cutText.isEmpty() && (!sounds || playedMs == 0L || t.shown.isNotBlank())) {
                if (response != null) { missed = false; out += RtOut.Send(RtWire.cancel()); insist = own; cancelled = response; response = null }
                if (judging != null) { judging = null; unsent = false; lastSaid = t.before.orEmpty(); t.before = null }
                t.said.setLength(0); t.from = 0; t.responded = false; t.cut = false; answerDone = false
                return true
            }
            if (response != null) { missed = false; out += RtOut.Send(RtWire.cancel()); insist = own; cancelled = response; response = null; cutting = t; turn = null }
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
            // A call without an output counts as made for the model, which then asks for the newest words only.
            if (!own) calls(r).forEach { out += RtOut.Send(RtWire.callOutput(it.callId, RtWire.SPOKE_ON)) }
            return
        }
        response = null
        if (r?.str("status") == "cancelled") turn?.off = true
        // An answer without any sound has nothing to wait for.
        if (receivedBytes == 0L) audioItem = null
        val nudge = silent != null && rid == silent
        if (nudge) silent = null
        val broke = r?.str("status") == "failed" && !nudge
        if (!broke) missed = false
        val made = calls(r)
        val calls = if (r?.str("status") == "cancelled") made else together(made + written(made), out)
        if (calls.isNotEmpty() && r?.str("status") != "cancelled") {
            if (runaway(calls, out)) return
            if (!nudge && turn?.let { it.made == calls.size } == true) byItself++
            rounds++; waiting = calls; sought = calls; between = false; working = turn?.words?.keys.orEmpty().toSet()
            // The calls wait until the person's words are written down, to know whether they asked for anything.
            if (unheard()) held = calls else release(out, calls)
            return
        }
        if (nudge) { endTurn(out); return }
        answerDone = true
        turn?.takeIf { nudges && c.tools.isNotEmpty() && it.made == 0 && !it.nudged && !suspectOnly() && r?.str("status") == "completed" }?.let { t ->
            t.shown.trim().takeIf(String::isNotEmpty)?.let { judging = t; judged++; t.before = lastSaid; lastSaid = it; unsent = true; judge(out) }
        }
        if (judging == null && (audioItem == null || broke && missed)) save(out)
        if (broke) r.obj("status_details").let { lose(RtProbe.code(it ?: JsonObject(emptyMap())), it?.obj("error")?.str("message").orEmpty(), out) }
    }

    private fun calls(r: JsonObject?) = (r?.get("output") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { it.str("type") == "function_call" }
        .map { RtCall(it.str("call_id"), it.str("name"), it.str("arguments")) }

    /** Asks whether the answer owes a look-up, once the person's words are written down where the server does that. */
    private fun judge(out: MutableList<RtOut>) {
        val t = judging
        if (t == null || !unsent || unheard()) return
        unsent = false; out += RtOut.Judge(judged, t.heard, t.shown.trim(), claims = byItself >= TRUSTED)
    }

    /** The answer was judged. One that only promises gets the call it left out: the same `ask`, with the same gate, as if the model had made it. */
    private fun owes(on: Boolean, out: MutableList<RtOut>) {
        val t = judging ?: return
        judging = null
        if (on) byItself = 0
        if (!on || t !== turn || response != null || speaking || hears || due) { endTurn(out); return }
        t.nudged = true; nudging = true; answerDone = false
        if (own) { asked = true; askedTools = true }
        out += RtOut.Send(RtWire.item("user", RtWire.CALL_NOW)); out += RtOut.Send(RtWire.callNow())
    }

    /** Nothing more comes in this turn: it is saved, or at the end of its sound. */
    private fun endTurn(out: MutableList<RtOut>) { answerDone = true; if (audioItem == null) save(out) }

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
     * The person said several things with pauses between, and the model asks for each by itself. The chat model gets their words with every call,
     * so it is asked once with all the questions, or it would do each thing twice.
     */
    private fun together(calls: List<RtCall>, out: MutableList<RtOut>): List<RtCall> {
        val t = turn ?: return calls
        if (calls.size < 2 || t.stopped || t.words.keys.count { it !in working } < 2 || calls.any { RtWire.plain(it.name) != RtWire.ASK }) return calls
        val questions = calls.map { RtSetup.question(it.arguments) ?: return calls }
        calls.drop(1).forEach { answer(it, RtWire.TOGETHER, out) }
        return listOf(calls.first().copy(arguments = RtWire.together(questions)))
    }

    /**
     * The guard against runaway calls, by counts alone: a second call with no spoken words since the one before, or more than [RtWire.MOST_CALLS]
     * in a turn, is not run. The model is told so and asked once for an answer without tools, which asks the person what they meant. True
     * when the calls were not run. After a result, with no new words of the person, the model gets that result again, see [RtWire.again].
     */
    private fun runaway(calls: List<RtCall>, out: MutableList<RtOut>): Boolean {
        val t = turn ?: return false
        val spoke = TextCalls.lift(t.said.substring(minOf(t.from, t.said.length))).text.isNotBlank()
        // The person said more since the last call, so this one is for that.
        val more = t.words.keys.any { it !in working }
        if (t.made > 0 && more) { t.quiet = 0; t.made = 0 }
        if (t.made > 0) known(t, calls)?.let { refuse(t, calls, RtWire.again(it), out); return true }
        t.quiet = (if (spoke) 0 else t.quiet) + calls.size; t.made += calls.size
        if (!t.stopped && t.quiet < 2 && t.made <= RtWire.MOST_CALLS) return false
        refuse(t, calls, RtWire.NOT_RUN, out)
        return true
    }

    /** The newest result of the turn, when it answers [calls] too: the chat model had the person's words, or it is the same question. A fault is asked again. */
    private fun known(t: Turn, calls: List<RtCall>): String? {
        val last = t.calls.lastOrNull() ?: return null
        if ((calls + last).any { RtWire.plain(it.name) != RtWire.ASK }) return null
        val same = calls.all { RtWire.plain(it.arguments) == RtWire.plain(last.arguments) }
        return last.output?.takeIf { !it.startsWith("Error:") && (t.told || same) }
    }

    /** The server writes down what the person said, and some of the turn's words are not written yet. */
    private fun unheard(): Boolean = writes && turn?.let { t -> t.words.keys.any { it !in t.written } } == true

    /**
     * Runs the calls, unless the person's words are a fragment, such as one filler word: a reply in speech may answer that, a tool may not,
     * see [RtWire.acts]. Without a transcript there is nothing to count, and the calls run.
     */
    private fun release(out: MutableList<RtOut>, calls: List<RtCall> = held.orEmpty()) {
        held = null
        val t = turn
        val asked = if (t?.words?.any { (id, w) -> id in apart && w.isNotBlank() } == true) "" else t?.before ?: lastSaid
        if (t == null || !writes || RtWire.acts(t.heard, asked)) { t?.told = t.heard.isNotBlank(); out += RtOut.Calls(calls.map { it.copy(person = if (t?.nudged == true) t.heard else null, heard = t?.heard.orEmpty()) }); return }
        waiting = emptyList()
        refuse(t, calls, RtWire.FRAGMENT, out)
    }

    /** Every call the server has needs an output, also one that is not run. Then one answer without tools. */
    private fun refuse(t: Turn, calls: List<RtCall>, why: String, out: MutableList<RtOut>) {
        // One that was only written needs none, and after this no answer follows that could use it.
        for (c in calls) if (!t.stopped || !c.written) answer(c, why, out)
        if (!t.stopped) { t.stopped = true; response = GUARD; create(false, out) }
        // Once stopped, this answer is the last of the turn.
        else { answerDone = true; if (audioItem == null) save(out) }
    }

    private fun same(c: RtCall, w: WrittenCall): Boolean {
        fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
        fun flat(o: JsonObject) = o.mapValues { (_, v) -> (v as? JsonPrimitive)?.content?.trim() ?: v.toString() }
        val args = runCatching { Json.parseToJsonElement(c.arguments) as? JsonObject }.getOrNull() ?: return false
        return key(c.name) == key(w.name) && flat(args) == flat(w.args)
    }

    /** What the server gets for a call. One that the model only wrote is no call there, and some servers refuse to be told of it: its result goes as text. */
    private fun answer(call: RtCall, output: String, out: MutableList<RtOut>) {
        if (between || call.written) { out += RtOut.Send(RtWire.item("user", RtWire.found(output))); return }
        out += RtOut.Send(RtWire.callOutput(call.callId, output))
    }

    private fun results(results: List<Pair<String, String>>, out: MutableList<RtOut>) {
        val t = turn ?: return
        // Those of a look-up that was called off come too late.
        val came = results.mapNotNull { (id, output) -> waiting.firstOrNull { it.callId == id }?.to(output) }
        if (came.isEmpty()) return
        for ((call, output) in came) { answer(call, listOfNotNull(output, MovedTimes.misheard(call.arguments, output).takeIf { app.caboose.agent.DoneCheck.ON_CARD !in output }).joinToString("\n"), out); t.calls += call.copy(output = output) }
        waiting = emptyList()
        // The person heard this already.
        if (t.nudged && results.all { (_, output) -> RtWire.same(output, t.shown) }) { endTurn(out); return }
        // They say something now. The answer comes when they are done, and before one to that.
        if (speaking || hears) ripe = true else tell(out)
    }

    /** The last result that is an answer. */
    private fun found(t: Turn) = t.calls.lastOrNull { RtWire.plain(it.name) == RtWire.ASK && it.output?.startsWith("Error:") == false }?.output

    /**
     * What the app says itself: the result that is known, or that there was no answer. A turn that ended without a word left the person
     * waiting for good. An answer with sound and no transcript has words, and what was called off, or the person who speaks now, needs none.
     */
    private fun missing(t: Turn, out: MutableList<RtOut>) {
        if (!t.responded && t.calls.isEmpty() || t.cut || t.off || speaking || hears || kept.isNotEmpty() || t.shown.isNotBlank() || t.sounds && t.said.isBlank()) return
        val words = found(t) ?: RtWire.LOST
        t.said.setLength(0); t.said.append(words); t.from = 0; t.app = true; sayingOwn = true
        out += RtOut.Say(words)
    }

    /** The session ends: what is left to save. An answer that still plays is saved as far as it was heard, as when the person speaks over it. */
    fun close(): List<RtOut> {
        val out = mutableListOf<RtOut>()
        cutting?.let { ct -> val now = turn; turn = ct; save(out, keepAudio = true); turn = now }
        cutting = null
        val t = turn
        if (t != null && !suspectOnly() && (t.responded || t.calls.isNotEmpty())) {
            if (audioItem != null || response != null && response != silent) {
                t.cut = true
                t.cutText = if (audioItem == null) t.shown.trim() else t.heardOf { RtWire.kept(it, playedMs, receivedBytes * 1000 / (c.rate * 2L)) }
            }
            t.off = true; save(out)
        }
        return out.filter { it is RtOut.Saved }
    }

    /** Saves [turn] and starts a fresh one. [keepAudio]: the newer turn's sound is not touched. */
    private fun save(out: MutableList<RtOut>, keepAudio: Boolean = false) {
        val t = turn ?: return
        if (ducked && !keepAudio) { ducked = false; out += RtOut.Duck(false) }
        t.words.keys.forEach { savedItems[it] = t }
        missing(t, out)
        val answer = if (t.cut) t.cutText else t.shown.trim()
        lastSaid = answer
        out += RtOut.Saved(RtTurn(t.heard.ifBlank { SPOKEN }, answer, t.calls.toList(), t.cut, t.words.keys.firstOrNull().orEmpty(), t.app))
        if (auto) out += RtOut.NeedTail
        if (t === judging) judging = null
        turn = null; answerDone = false; rounds = 0
        if (!keepAudio) audioItem = null
    }

    companion object {
        /** The person's words when the server wrote none down. */
        const val SPOKEN = LiveText.NO_TRANSCRIPT
        /** So many turns in which the model called by itself, with no look-up owed between, and its plain answers are taken as they are. One that says something was done is still judged. */
        const val TRUSTED = 3
        /** Stands for the answer the guard asked for, until the server names it. */
        private const val GUARD = "guard"
        /** The refusal of a session that hears no turns and does not take them from the phone either. */
        const val TURNS_OFF = "turn_detection_off"
        /** The refusal of a session that states no sound for its answers. */
        const val NO_SOUND = "no_sound_out"
    }
}

internal fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.obj(k: String) = this[k] as? JsonObject
