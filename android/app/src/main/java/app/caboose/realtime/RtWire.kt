package app.caboose.realtime

import kotlinx.serialization.json.*

/** OpenAI's GA realtime events that Live sends. Roundhouse, OpenAI and llama.cpp take them over one WebSocket. */
object RtWire {
    const val PATH = "/v1/realtime"
    /** PCM16 mono, as OpenAI states it for the GA session. */
    const val RATE = 24_000
    /** 40 ms of sound in each append. */
    const val PART_MS = 40

    const val ASK = "ask"

    /**
     * How long a pause ends the person's turn. Roundhouse's server VAD defaults to 200 ms, which split one spoken sentence in the first
     * real run; 500 ms is OpenAI's default for server VAD. Sent, so that the turn does not depend on the server's default.
     */
    const val SILENCE_MS = 500
    /** How long an answer that is ready waits for the end of what somebody says. Long enough for one more sentence. */
    const val WAIT_MS = 15_000L
    /** How much quiet a server gets that heard words begin, until it is taken for gone, see [RtGone]. It needs [SILENCE_MS] of it. */
    const val GONE_MS = 10_000
    /** How much of the sound that was kept on the phone goes to the server at once, and how many times faster than it was said the rest goes, see [RtPace]. */
    const val AT_ONCE_MS = 10_000L
    const val FASTER = 4

    /**
     * The one tool of every session: it hands the question to the chat model, which has the chat's tools and approvals. The voice model
     * talks, the chat model acts. The same bytes in both apps, see `realtime.json`.
     */
    val askTool: JsonObject = buildJsonObject {
        put("type", "function"); put("name", ASK)
        put("description", "Hand a request of the user to the chat model of this chat, which can act: the web, this phone and where it is now, mail, the calendar, memory and the rest, and it asks the user first where that needs a yes. Call it only when the user asks for something that you cannot answer from the conversation and the background you were given, such as the date and the time. Never call it for small talk, or to guess what the user meant: ask the user. Call it once, with the whole request, and say its answer in your own words.")
        putJsonObject("parameters") {
            put("type", "object")
            putJsonObject("properties") { putJsonObject("question") { put("type", "string"); put("description", "The whole question, with what the user said that it needs") } }
            putJsonArray("required") { add("question") }
        }
    }

    /**
     * What a session is opened with. [own]: the server stated that it hears no turns. Such a server takes no answers as items either, so
     * the chat goes in the instructions, and it writes its words down only as text beside the sound, so both are asked for, unless [text]
     * is false because it refused that. Its instructions leave out the tools of the chat model, see [app.caboose.agent.ContextEngine.withoutTools].
     */
    fun sessionUpdate(c: RtConfig, own: Boolean = false, text: Boolean = true): JsonObject = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            put("instructions", if (own) app.caboose.agent.ContextEngine.withoutTools(c.instructions) + app.caboose.agent.LiveText.earlier(c.history) else c.instructions)
            putJsonArray("output_modalities") { if (own && text) add("text"); add("audio") }
            putJsonObject("audio") {
                putJsonObject("input") {
                    putJsonObject("format") { put("type", "audio/pcm"); put("rate", c.rate) }
                    // The app asks for each answer itself, so that the time goes in after the person's words and before the answer.
                    if (!own) putJsonObject("turn_detection") {
                        put("type", "server_vad"); put("silence_duration_ms", SILENCE_MS); put("create_response", false)
                        // Over the loudspeaker the app decides what stops an answer, see [RtConfig.interrupt].
                        if (!c.interrupt) put("interrupt_response", false)
                    }
                    if (!own) c.transcribe?.let { m -> putJsonObject("transcription") { put("model", m) } }
                }
                putJsonObject("output") { putJsonObject("format") { put("type", "audio/pcm"); put("rate", c.rate) } }
            }
            if (c.tools.isNotEmpty()) { put("tools", c.tools); put("tool_choice", "auto") }
        }
    }

    fun item(role: String, text: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "message"); put("role", role)
            putJsonArray("content") { addJsonObject { put("type", if (role == "user") "input_text" else "output_text"); put("text", text) } }
        }
    }

    /** A call the model wrote into its words: it goes into the conversation as if it had made it, so that its output has a call to answer. */
    fun functionCall(callId: String, name: String, arguments: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") { put("type", "function_call"); put("call_id", callId); put("name", name); put("arguments", arguments) }
    }

    /** The output of a call whose question was asked together with the first one's. */
    const val TOGETHER = "Asked together with the first call. Its output answers this one too."
    /** The arguments of one call of [ASK] for all of [questions]. */
    fun together(questions: List<String>) = buildJsonObject { put("question", questions.joinToString(" ")) }.toString()
    /** The output of a call that the guard against runaway calls did not run. */
    const val NOT_RUN = "Not run: too many calls for one question. Call no tool now. Ask the user in one short sentence what they meant."
    /**
     * The output of a call made after a result, when the person said nothing since. The chat model had their own words with the first call, so
     * [output] is the answer to all of them, and a second run would be the same wait and the same change made twice.
     */
    fun again(output: String) = "Not run again: the user said nothing new. Call no tool now. If you have not said it yet, say this answer in a few words: $output"
    /** The output of a call on words too few to act on. */
    const val FRAGMENT = "Not run: the user said only a fragment. Call no tool now. Answer in a few words, or ask the user to say more."
    /** The letters and digits of a call's name or arguments, to know the same question again. */
    fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    /** The output of a call that the person called off while it ran. */
    const val OFF = "Stopped: the user called this off, so nothing was found. Go by what they say next."
    /** The output of a call in an answer that was stopped because the person went on speaking. */
    const val SPOKE_ON = "Not run: the user went on speaking. When they are done, go by all they said, also what came before this."
    /** A result as the user's text, where newer words of theirs are in the conversation already: some servers take no output after them. */
    fun found(output: String) = "[From the app, not the user: this is what ask found. $output]"
    /** Fewer words than this are a fragment: a filler or a sound, never a request to act on, but see [acts]. */
    const val LEAST_WORDS = 2
    /** As many letters as this are a request in a script that puts no space between words. Fillers there have up to three. */
    const val LEAST_UNSPACED = 4
    private val unspaced = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI,
        Character.UnicodeScript.LAO, Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR)

    /**
     * Whether a call may run on what the person said: a request has [LEAST_WORDS] words, or [LEAST_UNSPACED] letters where words stand
     * without spaces. One word is enough when [before], the last answer, ended with a question. By counts and marks alone, never by what
     * the words are. A word that began while the answer played, that repeats the question's end just after it ([repeats]), or that came more
     * than [ANSWER_MS] later answers no question: [before] is empty then.
     */
    fun acts(heard: String, before: String): Boolean {
        val words = words(heard)
        if (words >= LEAST_WORDS) return true
        if (words > 0 && before.trimEnd { it.isWhitespace() || it in CLOSING }.lastOrNull() in QUESTION) return true
        return heard.codePoints().filter { Character.isLetter(it) && Character.UnicodeScript.of(it) in unspaced }.count() >= LEAST_UNSPACED
    }
    private val QUESTION = setOf<Char?>('?', '？', '؟')
    private const val CLOSING = "\"'”’»)」』*_"
    /** How long a question of the answer waits for one word. */
    const val ANSWER_MS = 20_000L
    /**
     * Whether [heard] is one of the last words of [said]: too short for [echo], "up" may still be the sound of "Shall I look it up?". The
     * server may write such a sound down with a letter wrong. So the last word counts also when one letter is off, but only when the word
     * began within [ECHO_MS] after the answer, [after] ms: later "no" is an answer to "Shall I do it now?" and not its "now".
     */
    fun repeats(heard: String, said: String, after: Long): Boolean {
        val w = letters(heard)
        val end = said.substring((said.length - ECHO_BACK).coerceAtLeast(0)).split(Regex("[^\\p{L}\\p{N}]+")).map { letters(it) }.filter { it.isNotEmpty() }
        if (w.isEmpty() || end.isEmpty()) return false
        return w in end || after <= ECHO_MS && minOf(w.length, end.last().length) >= 2 && distance(w, end.last()) <= 1
    }
    /** The sound of the last word is back in the microphone within this, with the server's detection of speech. A person takes longer to answer. */
    const val ECHO_MS = 500L
    /** More calls than this in one turn are not run. */
    const val MOST_CALLS = 2

    fun callOutput(callId: String, output: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") { put("type", "function_call_output"); put("call_id", callId); put("output", output) }
    }

    /** [soundOnly]: the server refused an answer in text and sound. */
    fun responseCreate(toolsLeft: Boolean, soundOnly: Boolean = false): JsonObject = buildJsonObject {
        put("type", "response.create")
        if (!toolsLeft || soundOnly) putJsonObject("response") {
            if (!toolsLeft) put("tool_choice", "none")
            if (soundOnly) putJsonArray("output_modalities") { add("audio") }
        }
    }

    /** What the model is told when it only promised, see [RtOwes]. As the user's text, since every server takes that. */
    const val CALL_NOW = "[From the app, not the user: that was not looked up. Call ask now, with the whole request the user just made, in their words.]"
    /** An answer that is the call and has no sound: the person heard the promise already. */
    fun callNow(): JsonObject = buildJsonObject {
        put("type", "response.create")
        putJsonObject("response") { put("tool_choice", "required"); putJsonArray("output_modalities") { add("text") } }
    }

    /** The end of the person's words, and words that are none, where the phone hears the turns: see [TurnEar]. */
    fun commit(): JsonObject = buildJsonObject { put("type", "input_audio_buffer.commit") }
    fun clear(): JsonObject = buildJsonObject { put("type", "input_audio_buffer.clear") }
    /** Words that this phone wrote down, as the server would tell them. */
    fun written(itemId: String, text: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.input_audio_transcription.completed"); put("item_id", itemId); put("transcript", text)
    }

    fun truncate(itemId: String, ms: Long): JsonObject = buildJsonObject {
        put("type", "conversation.item.truncate"); put("item_id", itemId); put("content_index", 0); put("audio_end_ms", ms)
    }

    fun cancel(): JsonObject = buildJsonObject { put("type", "response.cancel") }

    /** Takes an input item out of the conversation: the model never hears its own echo as the person's words. */
    fun delete(itemId: String): JsonObject = buildJsonObject { put("type", "conversation.item.delete"); put("item_id", itemId) }

    /** The output of a call made on an echo of the answer. */
    const val ECHO = "Not run: those words were your own answer, heard back by the microphone. Say nothing."

    /**
     * Whether [heard], words written down while an answer sounded, are that answer heard back: they are as close as [ECHO_SIMILAR] to a
     * run of whole words of [said] near [at], the character the sound had reached. Speech recognition hears a phone's own speaker badly,
     * so the owner's first run wrote "Staan is a" as "Stand.", "Stat," and "San is a": the match is by edit distance, not by equal words.
     * Short words match some word of any answer by chance, so only the words around where the sound was count, and fewer than
     * [ECHO_LETTERS] letters never do: "no" and "yes" stay the person's.
     */
    fun echo(heard: String, said: String, at: Int): Boolean = closeness(heard, said, at) >= ECHO_SIMILAR

    /** What words heard while an answer sounded are, see [heard]. */
    enum class Heard { ECHO, MAYBE, PERSON }

    /**
     * Words that started while an answer sounded. [over]: the guard let the microphone through over that answer, so its sound reached the
     * server, and words that are short or close to it only weakly may still be its echo: on the owner's phone "…not provided in the
     * conversation" came back as "In the name.", 0.56 close. They are [Heard.MAYBE], held as echo and never a turn: nothing is cut for
     * them. A person who says less than a turn over the answer is heard by the guard, or taps.
     */
    fun heard(heard: String, said: String, at: Int, over: Boolean): Heard {
        val c = closeness(heard, said, at)
        return when {
            c >= ECHO_SIMILAR -> Heard.ECHO
            over && (c >= ECHO_WEAK || !aTurn(heard)) -> Heard.MAYBE
            else -> Heard.PERSON
        }
    }

    /** Enough words to stop an answer: [LEAST_WORDS] words, as for a call, and [TURN_LETTERS] letters, more than any echo the owner's phone wrote down. */
    fun aTurn(heard: String): Boolean = words(heard) >= LEAST_WORDS && letters(heard).length >= TURN_LETTERS

    internal fun words(s: String) = s.split(Regex("\\s+")).count { w -> w.any { it.isLetterOrDigit() } }

    /**
     * How close [heard] is to the closest run of whole words of [said] near [at], 1 being the same letters. 0 for fewer than
     * [ECHO_LETTERS] letters or nothing said. The window reaches [ECHO_BACK] characters before [at] and [ECHO_AHEAD] after it, plus the
     * letters of [heard], since the words of an item run on from where its speech started.
     */
    fun closeness(heard: String, said: String, at: Int): Double {
        val p = letters(heard)
        if (p.length < ECHO_LETTERS || said.isBlank()) return 0.0
        val from = (at - ECHO_BACK - p.length).coerceAtLeast(0); val to = (at + ECHO_AHEAD + p.length).coerceIn(from, said.length)
        // Whole words: the window grows to the word boundaries on both sides.
        var a = from; while (a > 0 && said[a - 1].isLetterOrDigit()) a--
        var b = to; while (b < said.length && said[b].isLetterOrDigit()) b++
        val words = said.substring(a, b).split(Regex("[^\\p{L}\\p{N}]+")).map(::letters).filter(String::isNotEmpty)
        var best = 0.0
        for (i in words.indices) {
            var run = ""
            for (j in i until words.size) {
                run += words[j]
                best = maxOf(best, 1.0 - distance(p, run).toDouble() / maxOf(p.length, run.length))
                if (run.length > 2 * p.length) break
            }
        }
        return best
    }

    /**
     * Whether [a] says nothing that [b] did not: nearly the same letters, and the same words in any order. One other word, such as another
     * hour or a "not", can be all that matters, however close the letters are.
     */
    fun same(a: String, b: String): Boolean {
        fun words(s: String) = s.split(Regex("[^\\p{L}\\p{N}]+")).map(::letters).filter(String::isNotEmpty).toSet()
        return closeness(a, b, b.length) >= 0.9 && words(a) == words(b)
    }

    /** At least this close, 1 being the same letters: the owner's echoes were 0.6 to 0.75 close, chance matches near the sound rarer. */
    const val ECHO_SIMILAR = 0.6
    /**
     * At least this close, over an answer the guard let through, the words may be its echo. The owner's "In the name." was 0.56; the
     * person's own words reach it by chance about once in 30 near an answer's sound (measured on invented answers and interjections).
     */
    const val ECHO_WEAK = 0.5
    /** Fewer letters than this are never taken for an echo. */
    const val ECHO_LETTERS = 4
    /** Fewer letters than this over an answer are no turn: the owner's echoes had 4 to 9. */
    const val TURN_LETTERS = 10
    /**
     * How far before and after the sound's place the words count, in characters. Back: about 3 s of speech, since `speech_started`
     * comes after the server's VAD, the network and the guard's hold, and the answer's words can run ahead of its sound. Ahead: about 1 s,
     * and the heard words' own length is added.
     */
    const val ECHO_BACK = 45
    const val ECHO_AHEAD = 15

    internal fun letters(s: String) = buildString { for (ch in s) if (ch.isLetterOrDigit()) append(ch.lowercaseChar()) }

    /** Levenshtein distance. */
    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    fun append(pcm: ByteArray): String = buildJsonObject {
        put("type", "input_audio_buffer.append"); put("audio", java.util.Base64.getEncoder().encodeToString(pcm))
    }.toString()

    /** A chat tool, `{type, function: {name, description, parameters}}`, in the flat form of a realtime session. Other fields stay out. */
    fun tool(chat: JsonObject): JsonObject? {
        val f = chat["function"] as? JsonObject ?: return null
        val name = (f["name"] as? JsonPrimitive)?.contentOrNull ?: return null
        return buildJsonObject {
            put("type", "function"); put("name", name)
            f["description"]?.let { put("description", it) }
            f["parameters"]?.let { put("parameters", it) }
        }
    }

    /** A model's name for the screen: without the details in brackets at its end, such as the card or the engine it runs on. */
    fun shownName(name: String): String {
        var n = name.trim()
        while (true) n = bracketed.find(n)?.takeIf { it.range.first > 0 }?.let { n.substring(0, it.range.first) } ?: return n
    }
    private val bracketed = Regex("\\s+\\([^()]*\\)$")

    /**
     * The words of an answer that the person heard before they spoke over it: as much of [text] as [playedMs] is of [receivedMs], back
     * to the end of a whole word.
     */
    fun kept(text: String, playedMs: Long, receivedMs: Long): String {
        if (receivedMs <= 0) return ""
        if (playedMs >= receivedMs) return text.trim()
        val n = (text.length * playedMs / receivedMs).toInt()
        if (n >= text.length) return text.trim()
        if (text[n].isWhitespace()) return text.substring(0, n).trim()
        val space = (0 until n).lastOrNull { text[it].isWhitespace() } ?: -1
        return if (space <= 0) "" else text.substring(0, space).trim()
    }
}
