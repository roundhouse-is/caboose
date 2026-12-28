package app.caboose.agent

import androidx.room.withTransaction
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.net.Json

/**
 * "Go on" under an answer that was cut in the middle. A model seldom goes on at the very word: it begins a new part, and the broken
 * sentence stays behind. So that sentence is taken back and said anew, and what was kept reads as one with what comes. See `go-on.json`.
 */
object GoOn {
    /** More than this is not taken back. */
    private const val MOST = 400
    private const val ENDS = ".!?…。！？"
    private const val WIDE = "。！？"
    private const val CLOSERS = "\"'”’»«“)]*_`"

    /** What stays of [text], and whether it ends with something whole. */
    fun whole(text: String): Pair<String, Boolean> {
        val s = text.trimEnd()
        if (s.lineSequence().count { it.trimStart().startsWith("```") } % 2 == 1) return text to false
        if (s.isEmpty() || text.length > s.length && '\n' in text.substring(s.length)) return s to true
        val from = s.lastIndexOf('\n') + 1; val table = s.startsWith("|", from)
        val at = if (table) { if (s.endsWith("|") && s.length > from + 1) s.length else -1 } else (s.length - 1 downTo from).firstNotNullOfOrNull { end(s, it) } ?: -1
        val stays = (if (at > 0) s.substring(0, at) else s.substring(0, from)).trimEnd()
        return if (stays.isBlank() || s.length - stays.length > MOST) s to false else stays to true
    }

    /** The end of the sentence that the sign at [i] closes, with its quotes. Null when it closes none, as in a day, a number or a short form. */
    private fun end(s: String, i: Int): Int? {
        if (s[i] !in ENDS) return null
        var e = i + 1
        while (e < s.length && (s[e] in CLOSERS || s[e] in ENDS)) e++
        if (e < s.length && !s[e].isWhitespace() && s[i] !in WIDE) return null
        if (s[i] == '.' && (i < 2 || !s[i - 1].let { it.isLetter() || it in CLOSERS } || !s[i - 2].let { it.isLetter() || it in CLOSERS || it.isDigit() })) return null
        // "Dr." or "Nr.": such a short word is said anew with its sentence, which loses nothing.
        if (s[i] == '.' && s.substring(0, i).takeLastWhile { it.isLetter() }.let { it.length in 1..4 && it[0].isUpperCase() }) return null
        return e.takeUnless { s.substring(e).trimStart().firstOrNull()?.isLowerCase() == true }
    }

    /** The answer [m] that was cut: what [stays] of it, and whether that ends with something whole. */
    class Broken(val m: Message, val stays: String, private val whole: Boolean) {
        /** The chat as the model reads it. */
        fun view(all: List<Message>): List<Message> = if (stays == m.content) all else all.map { if (it.id == m.id) it.copy(content = stays) else it }
        /** Behind the message that asks to go on. */
        val tail: String get() = if (stays.isBlank()) "" else "\n\n[Your last answer was cut off. The person sees it up to these words: \"${stays.takeLast(200).trimStart()}\" Your next words stand right under them. " +
            (if (whole) "Begin with the sentence or line that comes next in the same part, and finish that part before a new one." else "Begin with the very next word or sign.") +
            " Do not repeat what is there, and say nothing about the break.]"
        /** Takes the broken sentence back. Only once new words are there: an answer that never comes must not take with it what the person has read. */
        suspend fun settle(db: AppDb) = put(db, m.content, stays)
        /** The new words were none after all. */
        suspend fun undo(db: AppDb) = put(db, stays, m.content)
        private suspend fun put(db: AppDb, was: String, now: String) { if (was != now) db.withTransaction { db.dao().message(m.id)?.takeIf { it.content == was }?.let { db.dao().update(it.copy(content = now)) } } }
    }

    /** What the newest message of [history] asks to go on with, or null when it asks for something else. */
    suspend fun broken(db: AppDb, history: List<Message>): Broken? {
        val at = history.indexOfLast { it.role == "user" }.takeIf { it > 0 && history[it].content == Fault.GO_ON } ?: return null
        val m = cut(history.subList(0, at)) ?: return null; val (stays, whole) = whole(m.content)
        // The words of the calls before are left out by their beginning, which has to stay whole.
        val turn = history.take(history.indexOf(m)).lastOrNull { it.role == "user" }?.let { db.dao().turnRounds(it.id) }?.let(KeptTurn::decode)
        return if (turn != null && turn.rest(m.content) != m.content && turn.rest(stays) == stays) Broken(m, m.content, false) else Broken(m, stays, whole)
    }
    /** What the newest message goes on with: the question [at] its place in the chat, and the [rows] that came for it so far. Itself and none when it asks for something of its own. */
    class Begun(val at: Int, private val rows: List<Message>) {
        val steps: List<ToolStep> by lazy { rows.flatMap { m -> m.toolJson?.let { j -> runCatching { Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }.orEmpty() } }
        val read: Boolean get() = said.isNotEmpty()
        private val said = rows.filter { it.role == "assistant" && it.kind == "text" && it.content.isNotBlank() }.map { it.content.trim() }
        /** The answer from its beginning, with [more] at its end. */
        fun whole(more: String): String = said.joinToString("") { it + if (GoOn.whole(it).second) "\n" else " " } + more
    }
    fun begun(history: List<Message>): Begun {
        val last = history.indexOfLast { it.role == "user" }; var at = last
        while (at > 0 && history[at].content == Fault.GO_ON) at = history.subList(0, at).indexOfLast { it.role == "user" }.takeIf { it >= 0 } ?: break
        return Begun(at, if (at == last) emptyList() else history.subList(at + 1, last))
    }
    /** The answer that a card of a cut stands under. */
    private fun cut(before: List<Message>): Message? {
        val all = before.filter { it.role != "system" }
        return all.lastOrNull()?.takeIf { Fault.isCut(it) }?.let { all.getOrNull(all.size - 2) }?.takeIf { it.role == "assistant" && it.kind == "text" && it.content.isNotBlank() }
    }
}
