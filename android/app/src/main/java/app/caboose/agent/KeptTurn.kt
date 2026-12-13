package app.caboose.agent

import app.caboose.data.TurnLog
import app.caboose.mail.Codes
import app.caboose.mail.MailSecrets
import app.caboose.mail.MailTools
import app.caboose.net.Json
import app.caboose.net.ToolCall
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The one place the two messages of a tool round are built, for the turn that sends them and for every replay, so both are the same bytes. */
fun callMessage(text: String, calls: List<ToolCall>): JsonObject = buildJsonObject {
    put("role", "assistant")
    if (text.isNotEmpty()) put("content", text) else put("content", JsonNull)
    put("tool_calls", JsonArray(calls.map { c ->
        buildJsonObject {
            put("id", c.id); put("type", "function")
            put("function", buildJsonObject { put("name", c.name); put("arguments", c.args) })
        }
    }))
}
fun resultMessage(id: String, shown: String): JsonObject = buildJsonObject { put("role", "tool"); put("tool_call_id", id); put("content", shown) }

@Serializable data class KeptCall(val id: String, val name: String, val args: String, val result: String)
/** One round: what the model wrote before its calls, the calls, and what it was shown for each. */
@Serializable data class KeptRound(val text: String = "", val calls: List<KeptCall>) {
    fun wire(): List<JsonObject> = listOf(callMessage(text, calls.map { ToolCall(it.id, it.name, it.args) })) + calls.map { resultMessage(it.id, it.result) }
}

/** The rounds of one turn. [lead] is what the model wrote in rounds that are no longer kept. The thread has those words, so the last part of the answer is found by it. [apart]: the thread has breaks between the rounds, see [Said]. A row from before has none. */
@Serializable data class KeptTurn(val lead: String = "", val rounds: List<KeptRound> = emptyList(), val apart: Boolean = false) {
    fun encode(): String = if (rounds.isEmpty()) "" else Json.encodeToString(this)
    val drew: Boolean get() = rounds.any { r -> r.calls.any { it.name == "image_generate" } }

    /** [content] as the thread has it, all words of the turn in one, without those that the rounds carry. */
    fun rest(content: String): String {
        if (apart) {
            // The breaks are not in the rounds, so only the signs count.
            var i = 0
            for (c in (listOf(lead) + rounds.map { it.text }).flatMap { it.toList() }) {
                if (c.isWhitespace()) continue
                while (i < content.length && content[i].isWhitespace()) i++
                if (i == content.length || content[i] != c) return content
                i++
            }
            return content.substring(i).trimStart()
        }
        val before = (lead + rounds.joinToString("") { it.text }).trimStart()
        return if (content.startsWith(before)) content.substring(before.length) else if (content == before.trimEnd()) "" else content
    }

    /** The last rounds that fit in [tokens]. A round is kept or left out as a whole, since a call without its result is refused. */
    fun last(tokens: Int): KeptTurn {
        var room = tokens
        val keep = rounds.takeLastWhile { r -> (room - size(r)).let { left -> (left >= 0).also { if (it) room = left } } }
        return KeptTurn(lead + rounds.dropLast(keep.size).joinToString("") { it.text }, keep, apart)
    }

    companion object {
        /** Stands for an answer that never came. Some chat templates need words between a tool result and the next user message. */
        const val CUT = "[This answer was cut off.]"
        private fun size(r: KeptRound) = estTokens(r.text) + r.calls.sumOf { estTokens(it.args) + estTokens(it.result) + 20 }
        fun decode(raw: String): KeptTurn? = if (raw.isEmpty()) null else runCatching { Json.decodeFromString<KeptTurn>(raw) }.getOrNull()?.takeIf { it.rounds.isNotEmpty() }
        /** What one row adds to a request. */
        fun size(l: TurnLog): Int = (if (l.tail.isEmpty()) 0 else estTokens(l.tail)) + decode(l.rounds)?.let { t -> t.rounds.sumOf { size(it) } }.let { it ?: 0 }
    }
}

/**
 * How much of what tools said stays in the chat. A third of the working size, so that one long page does not push out what people
 * said. Past it the oldest go, in one step down to half, because each step makes the server read the chat again from there.
 */
object KeptSize {
    fun share(b: Budget): Int = b.compactAt / 3

    /** [drop] are the messages whose rows go, [trim] is the newest row cut to its last rounds. Neither, when all of it fits. */
    class Cut(val drop: List<Long>, val trim: TurnLog?) { val none get() = drop.isEmpty() && trim == null }

    /** [rows] oldest first. [all] when the chat is full anyway: only the newest turn stays. */
    fun cut(rows: List<TurnLog>, b: Budget, all: Boolean = false): Cut {
        val share = share(b)
        if (rows.isEmpty() || (!all && rows.sumOf { KeptTurn.size(it) } <= share)) return Cut(emptyList(), null)
        val newest = rows.last()
        val trim = if (KeptTurn.size(newest) <= share) null else newest.copy(rounds = KeptTurn.decode(newest.rounds)?.last(share - if (newest.tail.isEmpty()) 0 else estTokens(newest.tail))?.encode().orEmpty())
        var room = if (all) 0 else share / 2 - KeptTurn.size(trim ?: newest)
        val keep = rows.dropLast(1).takeLastWhile { r -> room -= KeptTurn.size(r); room >= 0 }.map { it.messageId }.toSet()
        return Cut(rows.dropLast(1).map { it.messageId }.filter { it !in keep }, trim)
    }

    fun apply(rows: List<TurnLog>, c: Cut): List<TurnLog> = if (c.none) rows else rows.filter { it.messageId !in c.drop }.map { if (c.trim?.messageId == it.messageId) c.trim else it }
}

/**
 * Which results may live on in a chat. A result is kept as the model saw it, apart from what a person expects to be gone after the
 * answer. In its place stands a fixed line, so the next turn knows that there was a result and asks again. Every tool is sorted in
 * docs/architecture/context-engine.md, and a test refuses one that is not.
 */
object KeepRules {
    const val GONE = "[Not kept after the answer. Call the tool again if it is needed.]"
    const val HIDDEN = "[not kept]"

    /** Where the user is, the other apps on the screen, and facts about the phone that are old a minute later. */
    val never = setOf("location_read", "trip_follow", "screen", "device_info", "email_verification_code")
    /** Text from other people, or from a service that may hold anything. Codes and passwords in it are blanked. */
    private val blanked = MailTools.names
    /** Kept as they were. Listed so that a new tool has to be thought about. */
    val kept = setOf("web_search", "web_fetch", "code_run", "memory_save", "memory_search", "image_generate", "calendar_add", "alarm_set", "timer_set", "message_draft", "open_url",
        "calendar_read", "maps_open", "document_read", "skill", "delegate", "research", "ui_show", "more_tools", "browser_open", "browser_read", "browser_click", "browser_type", MemTools.SEARCH, MemTools.SAVE)
    fun sorted(name: String) = name in never || name in blanked || name in kept

    private val secret = listOf(
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(-----END [A-Z ]*PRIVATE KEY-----|$)"),
        Regex("\\b(sk-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|xox[abprs]-[A-Za-z0-9-]{10,}|AKIA[A-Z0-9]{16}|AIza[A-Za-z0-9_-]{30,}|eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]+)"),
    )
    private val named = Regex("(?i)(\\b(?:password|passwort|passwd|passcode|pin|secret|api[ _-]?key|access[ _-]?token)\\b\\s*(?:is\\s*)?[:=]\\s*\"?)(?!\\[not kept])([^\\s\"<,;]{4,})")
    private val link = Regex("https?://[^\\s<>\"')\\]]+")
    private val signIn = Regex("(?i)(sign|log)[ _-]?in|verify|confirm|reset|magic|token|otp|auth")

    fun result(name: String, result: String): String = when {
        name in never -> GONE
        // A tool of a connected server can be a mailbox or a password store, and nothing says which.
        name in blanked || !sorted(name) -> blank(result)
        else -> secret.fold(result) { s, r -> r.replace(s, HIDDEN) }
    }
    /** For the person, in place of a result that is not saved. */
    private val lines = mapOf("location_read" to "Position read. Not kept.", "trip_follow" to "The details of the trip are not kept.", "screen" to "Screen read. Not kept.",
        "device_info" to "Battery and network read. Not kept.", "email_verification_code" to "Looked for a code. Not kept.")

    /** [s] as it goes into the chat and into a backup. An error is kept in its first line, which is the app's own: what the screen showed can follow it. */
    fun saved(s: ToolStep): ToolStep {
        if (s.result.isBlank()) return s.copy(keep = null)
        val tool = tool(s.name); val line = lines[tool]
        val text = when {
            line == null -> s.keep ?: result(tool, s.result)
            s.status == "failed" || s.status == "denied" -> blank(s.result.lineSequence().first())
            else -> line
        }
        return s.copy(result = text, keep = null)
    }

    /** The name behind [label], which is what a step has. An added server's tool stays as it is, and so is not [sorted]. */
    internal fun tool(label: String): String = when (label) {
        "phone.open" -> "open_url"
        MoreTools.LABEL -> MoreTools.NAME
        "Nowledge Mem/search" -> MemTools.SEARCH
        "Nowledge Mem/save" -> MemTools.SAVE
        else -> if ('/' in label) label else label.replaceFirst('.', '_')
    }

    /** The arguments are the words of the model. Only a reference to a code is taken out, and it is used up by then. */
    fun args(args: String): String = reference.replace(args, MailSecrets.PREFIX + "used")
    private val reference = Regex(Regex.escape(MailSecrets.PREFIX) + "\\w+")

    /** Doing it twice gives the same: steps of an earlier version are gone over again when a backup is made or put back. */
    private fun blank(s: String): String {
        val text = link.replace(secret.fold(s) { t, r -> r.replace(t, HIDDEN) }) { m -> if (signIn.containsMatchIn(m.value) && "/[not" !in m.value) m.value.split('/').take(3).joinToString("/") + "/$HIDDEN" else m.value }
        return Codes.candidates(text).sortedByDescending { it.length }.fold(named.replace(text) { it.groupValues[1] + HIDDEN }) { t, c -> t.replace(Regex("(?<![A-Za-z0-9])" + Regex.escape(c) + "(?![A-Za-z0-9])"), HIDDEN) }
    }
}
