package app.caboose.remind

import android.content.Context
import app.caboose.agent.ToolStep
import app.caboose.cards.CardsAside
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.data.Message
import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.Json
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * "No, at 5" after a reminder was set means that one, and models answer it with a second reminder. So before the question the app finds
 * out whether the new call takes the place of a reminder that this chat has set, and then the one in the store is moved. In doubt it is
 * one more: a reminder too many is seen, one too few is missed.
 */
object ReminderChange {
    /** Hidden arguments of the call: only [pin] writes them, and what the model sends under these names is dropped. */
    private const val ID = "changes_id"; private const val TEXT = "changes_text"; private const val AT = "changes_at"
    private const val WAIT_MS = 4_000L
    private const val SURE = 0.5
    /** Answers to look back. */
    private const val ANSWERS = 3

    /** The reminders that a call of this turn has taken the place of. Each is replaced once, or the second call would write over the first. */
    class Moved {
        private val ids = HashSet<Long>()
        @Synchronized fun has(id: Long) = id in ids
        /** False when another call was first. */
        @Synchronized fun take(id: Long) = ids.add(id)
    }

    fun old(a: JsonObject): PlainReminder? {
        fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull
        return PlainReminder(s(ID)?.toLongOrNull() ?: return null, s(TEXT) ?: return null, s(AT)?.toLongOrNull() ?: return null)
    }

    /** The reminders that the last answers of the chat have set, newest first. */
    internal fun cards(chat: List<Message>): List<FactCard> = made(chat).filter { it.kind == FactCard.REMINDER && it.state != FactCard.OUT }

    /** The cards of reminders and watches under the last answers. */
    private fun made(chat: List<Message>): List<FactCard> = chat.dropLastWhile { it.role != "user" }.filter { it.role == "assistant" && it.kind == "text" }.takeLast(ANSWERS).reversed()
        .flatMap { m -> m.toolJson?.takeIf { "\"kind\":\"${FactCard.REMINDER}\"" in it || "\"kind\":\"${FactCard.WATCH}\"" in it }?.let { j -> runCatching { Json.decodeFromString<List<ToolStep>>(j) }.getOrNull() }.orEmpty().mapNotNull { it.card } }
        .filter { !it.lookup }.distinctBy { it.kind to it.ref }

    /** For the end of the newest message of [chat]: what the person changed on a card since the message before it. */
    fun tail(chat: List<Message>): String {
        val asked = chat.filter { it.role == "user" }
        return FactCards.tail(made(chat), asked.getOrNull(asked.size - 2)?.createdAt ?: 0, java.time.ZoneId.systemDefault())
    }

    fun corrects(old: PlainReminder) = "A reminder \"${old.text}\" is set for ${Reminders.time(old.at)}. Is the message a correction of that reminder, such as \"no, at 5\" or \"I meant Sunday\", so that the reminder at the old time is wrong now and has to go?"
    /** Asked beside [corrects]: a small decision model says yes to that one for most messages about a reminder, and only the two together tell them apart. */
    fun adds(old: PlainReminder) = "A reminder \"${old.text}\" is set for ${Reminders.time(old.at)}. Does the person want one more reminder now, so that the earlier one stays set as well? They do when the message says also, too, another or again, or is about another thing."

    /** Short-circuits an already-set open future reminder before asking the user or calling the decision model. */
    suspend fun already(ctx: Context, tool: String, a: JsonObject): String? {
        if (tool != Reminders.NAME) return null
        val plain = JsonObject(a - ID - TEXT - AT)
        val new = runCatching { Reminders.of(plain, System.currentTimeMillis()) }.getOrNull() ?: return null
        val there = Reminders.same(ctx, new) ?: return null
        return "Already set, so no second reminder was added: \"${there.text}\" for ${Reminders.saidTime(there.at)}."
    }

    /**
     * The call [a] with the reminder that it takes the place of, if there is one. [chat] are the messages up to the one that asks.
     * [small] is asked when the server has no decision model. [moved] belongs to the turn.
     */
    suspend fun pin(ctx: Context, tool: String, a: JsonObject, chat: List<Message>, s: Settings, moved: Moved = Moved(), small: suspend (String, String) -> Word?): JsonObject {
        if (tool != Reminders.NAME) return a
        val plain = JsonObject(a - ID - TEXT - AT)
        val said = chat.lastOrNull { it.role == "user" }?.content.orEmpty()
        if (said.isBlank()) return plain
        val new = runCatching { Reminders.of(plain, 0) }.getOrNull() ?: return plain
        val now = System.currentTimeMillis()
        // Asked again from its receipt, a call has no turn: what the answer has moved already is on its cards.
        val done = chat.takeLastWhile { it.role != "user" }.flatMap { m -> CardsAside.steps(m.toolJson).mapNotNull { it.card } }.filter { it.kind == FactCard.REMINDER }.mapNotNull { it.ref.toLongOrNull() }.toSet()
        val held = cards(chat).mapNotNull { c -> c.ref.toLongOrNull()?.let { Reminders.held(ctx, it, c.title) } }.filter { it.at > now && it.shownAt == 0L && it.id !in done && !moved.has(it.id) }
        if (held.isEmpty()) return plain
        // "Remind me on Sunday at six", and a pause later "to pack the train tickets": the first has no name but the word itself.
        held.firstOrNull { nameless(it.text) && it.at == new.at && !nameless(new.text) }?.takeIf { moved.take(it.id) }?.let { return over(plain, it) }
        val state = buildJsonObject {
            chat.dropLastWhile { it.role != "user" }.dropLast(1).lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.let { put("what the assistant said before", it.content.takeLast(500)) }
            put("message", said.take(1_500)); put("new reminder", "${new.text}, ${Reminders.time(new.at)}")
        }
        val old = when (val got = Decide.of(s).scores(buildJsonObject { held.forEachIndexed { i, r -> put("moves$i", Decide.noul(corrects(r))); put("more$i", Decide.noul(adds(r))) } }, state, WAIT_MS, "interactive")) {
            is Scored.Of -> held.withIndex().filter { (i, _) -> (got.p("moves$i") ?: 0.0).let { it >= SURE && it > (got.p("more$i") ?: 0.0) } }.maxByOrNull { got.p("moves${it.index}") ?: 0.0 }?.value
            Scored.Missing, Scored.Unread -> held.firstOrNull { small(corrects(it), state.toString()) == Word.Yes && small(adds(it), state.toString()) == Word.No }
            Scored.Silent -> null
        }?.takeIf { moved.take(it.id) } ?: return plain
        return over(plain, old)
    }
    private fun over(a: JsonObject, old: PlainReminder) = JsonObject(a + mapOf(ID to JsonPrimitive("${old.id}"), TEXT to JsonPrimitive(old.text), AT to JsonPrimitive("${old.at}")))
    /** What models write for a reminder when nobody said what of. */
    internal fun nameless(text: String) = text.trim().trimEnd('.').lowercase() in setOf("reminder", "a reminder", "remind me")
}
