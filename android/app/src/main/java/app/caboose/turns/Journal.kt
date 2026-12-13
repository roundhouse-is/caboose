package app.caboose.turns

import app.caboose.agent.Fault
import app.caboose.agent.KeepRules
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.SavedSteps
import app.caboose.data.TurnLog
import app.caboose.net.Json
import app.caboose.ui.AskAnother
import app.caboose.ui.LiveTurn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

/** An answer on its way: what the thread would need if the process were gone now. */
@Serializable
data class OpenAnswer(val chat: String, val text: String = "", val steps: List<ToolStep> = emptyList(), /** What marks an answer that was asked for after a first one. */ val tag: String? = null, /** What it cost so far, in dollars. */ val cost: Double? = null, /** What its tools said, see [TurnLog]. */ val kept: TurnLog? = null)

/**
 * Keeps each unfinished answer of a saved chat in a file, since the thread gets it only at its end. A file that is there after a
 * start belongs to a process that was killed. [run] names the process, so that an answer which began meanwhile is not taken for one.
 */
class Journal(private val dir: File, private val run: String = RUN) {
    private fun file(chat: String) = File(dir, "$chat.$run")

    private fun write(a: OpenAnswer) {
        dir.mkdirs()
        val f = file(a.chat); val next = File(dir, f.name + ".new")
        next.writeText(Json.encodeToString(a.copy(steps = a.steps.map(KeepRules::saved))))
        next.renameTo(f)
    }

    /** Writes what [live] shows about once a second, and at once when words were taken back, until it is cancelled. A fault of the disk does not touch the answer. */
    suspend fun follow(chat: String, live: StateFlow<LiveTurn?>, tag: String? = null, cost: () -> Double? = { null }) {
        var last: OpenAnswer? = null
        while (true) {
            val now = live.value.let { OpenAnswer(chat, it?.text.orEmpty(), it?.steps.orEmpty(), tag, cost(), it?.kept) }
            if (now != last) { runCatching { write(now) }; last = now }
            val words = now.text
            withTimeoutOrNull(EVERY_MS) { live.first { !it?.text.orEmpty().startsWith(words) } }
        }
    }

    fun done(chat: String) { file(chat).delete(); File(dir, file(chat).name + ".new").delete() }

    /** Takes what earlier processes left behind. Each is handed out once. */
    fun left(): List<OpenAnswer> = dir.listFiles().orEmpty().filter { !it.name.removeSuffix(".new").endsWith(".$run") }.mapNotNull { f ->
        val a = if (f.name.endsWith(".new")) null else runCatching { Json.decodeFromString<OpenAnswer>(f.readText()) }.getOrNull()
        f.delete(); a
    }

    companion object {
        const val EVERY_MS = 1_000L
        const val WHY = "Caboose was closed before the answer was finished."
        const val WHY_EMPTY = "Caboose was closed before the answer began."
        private val RUN = UUID.randomUUID().toString()

        /** A step that was going on when the process ended. Whether it was done is not known, and must not be claimed. */
        fun settle(s: ToolStep): ToolStep = when (s.status) {
            "running" -> s.copy(status = "failed", result = "Caboose was closed during this step.")
            "waiting" -> s.copy(status = "denied", result = "Caboose was closed before you answered, so it was not done.", decision = "skipped")
            else -> s
        }

        /** The rows [a] leaves in its thread: what there is of the answer, and the card that says why there is no more. [first] is whether an earlier answer stands. */
        fun rows(a: OpenAnswer, now: Long, first: Boolean = false): List<Message> {
            val some = a.text.isNotBlank() || a.steps.isNotEmpty()
            val answer = Message(conversationId = a.chat, role = "assistant", content = a.text.trim(), createdAt = now, mediaPath = a.tag, cost = a.cost,
                toolJson = SavedSteps.encode(a.steps.map(::settle)))
            val why = if (some) WHY else WHY_EMPTY
            return listOfNotNull(answer.takeIf { some }, if (a.tag == null) Fault.row(a.chat, why, partial = some) else AskAnother.card(a.chat, a.tag, why, partial = some, first = first))
        }

        /** Puts what was cut off into the threads. Returns the chats, without those that were deleted. */
        suspend fun recover(j: Journal, db: AppDb): List<OpenAnswer> = j.left().filter { a ->
            val there = db.dao().conversation(a.chat) != null
            if (there) rows(a, System.currentTimeMillis(), AskAnother.answered(db.dao().messagesOnce(a.chat))).forEach { db.dao().insert(it) }
            // Its message may have been deleted meanwhile, and then nothing is kept.
            if (there) a.kept?.let { runCatching { db.turns().put(it) } }
            there
        }
    }
}
