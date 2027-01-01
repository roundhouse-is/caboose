package app.caboose.computer

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A press on a website, as the page and the model name it. */
@Serializable
data class PressNote(val label: String, val website: String, /** What the model thinks it does. */ val means: String = "")

/**
 * Something that this phone started at a computer, as a row of the chat keeps it. How it stands comes from the computer. [last] is what was
 * known of it last, so that an old chat still says how it ended. Never print it: it names files.
 */
@Serializable
data class JobNote(
    val computer: ComputerId,
    /** The name of the computer, as it was then. */
    val name: String? = null,
    val work: ComputerId,
    /** Null for a [press]. */
    val what: ComputerWhat? = null,
    val press: PressNote? = null,
    /** The name of the folder of a put or a sort. */
    val folder: String = "",
    /** What the look before the start found, in the words of the contract. Null when it does not know. */
    val loses: List<String>? = null,
    val last: ComputerWork? = null,
    /** It never began, for this reason. [ComputerWhy.Unreachable]: no answer came, so nobody knows. */
    val refused: ComputerWhy? = null,
    /** The answer of the person or of auto mode to its last card. */
    val yes: Boolean? = null,
    /** The card that the answer was for. With another one now, something changed after it. */
    val answered: ComputerId? = null,
    /** Auto mode or "Always" said yes. */
    val byRule: Boolean = false,
    /** Taken back, and so many files could not go back. */
    val undone: Int? = null,
    /** When it was taken back, in milliseconds, so that the next message tells the model. */
    val undoneAt: Long? = null,
    /** The call that the model was told the end by. It counts as long as the chat still has that call: an answer that was dropped or cut off told nothing. */
    val told: String? = null,
    /** Another one goes on with the rest, so this one offers no more than Undo. */
    val wentOn: Boolean = false,
) {
    fun encode() = json.encodeToString(this)

    companion object {
        const val KIND = "computer_job"
        private val json = Json { ignoreUnknownKeys = true }
        fun of(text: String): JobNote? = runCatching { json.decodeFromString<JobNote>(text) }.getOrNull()
    }
}

/** What a tap on the card of a job does. */
enum class JobTap { No, Yes, ShowList, Stop, Undo, GoOn, TryAgain, TryAgainWarned, Without }

/** The card of a job: what it is, how it stands, what is lost, and what can be tapped. The iPhone app draws the same, held by `computer/jobs.json`. */
data class JobFace(val title: String, val tone: Tone, val lines: List<String>, val taps: List<JobTap> = emptyList(), /** The files or folders by name, below the lines. */ val rows: List<String> = emptyList(), /** See [JobWords.Question.at]. */ val at: String = "") {
    enum class Tone { Going, Asks, Done, Bad, Over }

    companion object {
        private const val UNDO = 7 * Since.DAY
        /** So long a computer keeps a work, and a day more. */
        const val KEPT = 8 * Since.DAY

        /**
         * [work] is the newest that is known, null when nothing is. [here]: the computer is reached now, so that a tap can do something. [paired]:
         * it is still a computer of this phone. [loaded]: the computer's current state has loaded (`Reach.Here`, not `Asking`).
         */
        fun of(note: JobNote, work: ComputerWork?, here: Boolean, paired: Boolean, now: Long, loaded: Boolean = false): JobFace {
            val at = ComputerWords.name(note.name)
            val known = JobRun.known(work, note.last)
            fun face(tone: Tone, lines: List<String>, taps: List<JobTap> = emptyList(), rows: List<String> = emptyList()) =
                JobFace(JobWords.title(note), tone, lines.filter { it.isNotEmpty() }, if (paired && here) taps else emptyList(), rows)
            val away = if (!paired) ComputerWords.notConnected(note.name) else if (!here) "$at cannot be reached now." else ""
            if (note.refused == ComputerWhy.Unreachable && known == null) return face(Tone.Bad, listOf("$at did not answer. It is not known whether it began."), listOf(JobTap.TryAgain))
            if (note.refused != null && known == null) {
                val unclear = note.refused == ComputerWhy.Unclear
                val retry = listOfNotNull(JobTap.TryAgainWarned.takeIf { unclear && !note.wentOn && note.what != null })
                return face(Tone.Bad, listOf(JobWords.why(note.refused, at, website = note.press != null, files = note.what != null), if (unclear) "" else JobWords.nothing(note)), retry)
            }
            if (known == null) return face(if (paired && here) Tone.Going else Tone.Over, listOf(if (!paired) away else if (!here) "$away It goes on there." else "It starts at $at."))
            if (!WorkRules.isOver(known) && known.started + KEPT < now) return face(Tone.Over, listOf("How it ended is not known any more."))
            val shown = if (work == null && loaded && here && paired && !WorkRules.isOver(known)) {
                if ((known.state as? ComputerWorkState.NeedsOk)?.content?.let { it.until <= now && note.yes != true } == true) {
                    return face(Tone.Over, listOf("Nobody answered in time, so nothing was done."))
                }
                JobRun.unclear(note, now)
            } else known
            val lost = JobWords.loses(note)
            return when (val s = shown.state) {
                is ComputerWorkState.Waiting -> face(Tone.Going, listOf(if (s.content.place <= 1) "It is next at $at." else "It waits at $at. ${s.content.place - 1} before it.", lost, goesOn(away)), listOf(JobTap.Stop))
                ComputerWorkState.Going -> face(Tone.Going, listOf(JobWords.going(at), lost, goesOn(away)), listOf(JobTap.Stop))
                is ComputerWorkState.NeedsOk -> {
                    val card = s.content
                    if (card.until <= now) return face(Tone.Over, listOf("Nobody answered in time, so nothing was done."))
                    val q = JobWords.question(card, note.folder)
                    JobFace(q.title, Tone.Asks, listOf(if (note.yes == true && note.answered != null && note.answered != card.ok) JobWords.CHANGED else "").filter { it.isNotEmpty() } + q.lines + listOf(away).filter { it.isNotEmpty() }, if (!paired || !here) emptyList() else listOfNotNull(JobTap.ShowList.takeIf { card.deed != ComputerDeed.Press && card.count != q.rows.size }, JobTap.No, JobTap.Yes), q.rows, q.at)
                }
                is ComputerWorkState.Stopped -> {
                    val go = if (note.wentOn || note.yes == false) emptyList() else listOfNotNull(JobTap.GoOn.takeIf { note.what?.let { WorkRules.next(shown, it) } != null })
                    face(Tone.Over, listOf(JobWords.stopped(note, s.content, at), if (s.content.ending == true) "One file is still on its way." else "", JobWords.left(s.content.leftBehind)) + undone(note), undo(note, shown, now) + go)
                }
                is ComputerWorkState.Ended -> face(if (note.undone != null || note.yes == false) Tone.Over else Tone.Done,
                    listOf(JobWords.ended(shown, note, s.content, at), JobWords.tried(shown), JobWords.left(s.content.leftBehind), auto(note)) + undone(note),
                    undo(note, shown, now) + again(note, shown), if (note.undone == null) JobWords.notDone(shown.tried) + JobWords.names(s.content.files, s.content.count) else emptyList())
                is ComputerWorkState.Failed -> {
                    val unclear = s.content.why == ComputerWhy.Unclear
                    val isWebsite = note.press != null || shown.kind == ComputerWorkKind.Act
                    val isFiles = !isWebsite && (note.what != null || shown.kind in setOf(ComputerWorkKind.Job, ComputerWorkKind.Put, ComputerWorkKind.Sort))
                    val taps = (if (unclear) listOfNotNull(JobTap.TryAgainWarned.takeIf { !note.wentOn && note.what != null }) else again(note, shown)) + without(note, shown)
                    face(Tone.Bad, listOf(JobWords.why(s.content.why, at, website = isWebsite, files = isFiles), JobWords.tried(shown), if (unclear) "" else JobWords.nothing(note)), taps, JobWords.notDone(shown.tried))
                }
            }
        }

        private fun goesOn(away: String) = if (away.isEmpty()) "" else "$away It goes on there."
        private fun auto(note: JobNote) = if (note.byRule) "Allowed without asking." else ""
        private fun undone(note: JobNote) = listOf(JobWords.undone(note))
        private fun undo(note: JobNote, w: ComputerWork, now: Long) = listOfNotNull(JobTap.Undo.takeIf { note.undone == null && WorkRules.undo(w) != null && now < w.started + UNDO })
        private fun again(note: JobNote, w: ComputerWork) = listOfNotNull(JobTap.TryAgain.takeIf { !note.wentOn && note.what is ComputerWhat.Job && WorkRules.toTryAgain(w).isNotEmpty() })
        private fun without(note: JobNote, w: ComputerWork) = listOfNotNull(JobTap.Without.takeIf { !note.wentOn && (note.what as? ComputerWhat.Job)?.let { WorkRules.withoutThoseInTheWay(w, it.content) }.orEmpty().size > 1 })
    }
}
