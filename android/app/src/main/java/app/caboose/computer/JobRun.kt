package app.caboose.computer

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * One job at one computer, from its start until the chat need not wait for it any more. The work goes on at the computer whatever happens here,
 * and its card follows it. [change] writes what is known onto the card. [ask] puts a card of the computer in front of the person: true and false
 * are their answer, null is none. [auto] is auto mode, or "Always" for this tool.
 */
class JobRun(
    private val desk: ComputerDesk,
    private val auto: () -> Boolean,
    private val post: suspend (JobNote) -> Unit,
    private val change: suspend (ComputerId, (JobNote) -> JobNote) -> Unit,
    private val ask: suspend (JobNote, ComputerOkCard) -> Boolean?,
    private val now: () -> Long,
    /** So long somebody waits in front of the chat for a job that needs nothing from them. */
    private val patience: Duration = PATIENCE,
) {
    sealed interface End {
        val note: JobNote
        /** It is over, one way or the other. */
        data class Over(override val note: JobNote, val work: ComputerWork) : End
        /** It never began. */
        data class Refused(override val note: JobNote, val said: ComputerDesk.Said) : End
        /** It is not over, and nobody here waits for it any more. */
        data class GoesOn(override val note: JobNote, val here: Boolean) : End
        /** The computer waits for the yes of a person, on the card. */
        data class Waits(override val note: JobNote, val card: ComputerOkCard) : End
    }

    suspend fun start(what: ComputerWhat, folder: String): End = coroutineScope {
        val note = JobNote(desk.id, desk.view.value.computer?.name, RequestId.new(), what, folder = folder)
        post(note)
        // It tells what will be lost while the job begins, and the job does not wait for that.
        val look = (what as? ComputerWhat.Job)?.let { launch {
            val files = LookAhead { desk.hear(it).result }.into(it.content, desk.view.value.computer?.state?.can.orEmpty()) ?: return@launch
            loses(files)?.let { l -> change(note.work) { n -> n.copy(loses = l) } }
        } }
        val heard = desk.hear(ComputerCall.Start(ComputerStart(note.work, what)))
        val work = (heard.result as? ComputerCallResult.Work)?.content
        if (work == null) {
            look?.cancel()
            // Without an answer nobody knows whether it began, and the same id again only shows it then.
            val why = (heard.result as? ComputerCallResult.Fault)?.content?.why ?: ComputerWhy.Unreachable
            val refused = note.copy(refused = why)
            change(note.work) { it.copy(refused = why) }
            return@coroutineScope End.Refused(refused, heard.said)
        }
        change(note.work) { it.copy(last = work) }
        follow(note.copy(last = work)).also { look?.cancel() }
    }

    /** Waits for one that this chat has started before. */
    suspend fun goOn(note: JobNote): End = follow(note)

    /** A press has begun already: [work] came with its card. */
    suspend fun press(work: ComputerWork, press: PressNote): End {
        val note = JobNote(desk.id, desk.view.value.computer?.name, work.work, press = press, last = work)
        post(note)
        return follow(note)
    }

    private suspend fun follow(start: JobNote): End = coroutineScope {
        var note = start
        suspend fun write(f: (JobNote) -> JobNote) { note = f(note); change(note.work, f) }
        val watch = launch { desk.watch() }
        try {
            val answers = desk.answers() ?: return@coroutineScope End.GoesOn(note, here = false)
            val rule = JobYes(auto, answers)
            val answered = mutableSetOf<ComputerId>()
            fun card(w: ComputerWork?) = (w?.state as? ComputerWorkState.NeedsOk)?.content
            fun next(w: ComputerWork?) = w != null && (WorkRules.isOver(w) || card(w)?.let { it.ok !in answered } == true)
            while (true) {
                val work = desk.work(note.work).takeIf(::next) ?: withTimeoutOrNull(patience) { desk.view.map { desk.work(note.work) }.first(::next) }
                    ?: return@coroutineScope End.GoesOn(note, desk.view.value.reach == ComputerDesk.Reach.Here)
                write { it.copy(last = work) }
                if (WorkRules.isOver(work)) return@coroutineScope End.Over(note, work)
                val card = card(work)!!
                answered += card.ok
                val said = rule.to(note.work, card)
                if (said != null) { write { it.copy(yes = true, byRule = true) }; continue }
                val yes = person(note, card, ::card) ?: return@coroutineScope if (desk.work(note.work).let { it == null || card(it)?.ok == card.ok }) End.Waits(note, card) else continue
                write { it.copy(yes = yes, byRule = false) }
                // One that did not reach the computer is asked again by the card, which stays open there.
                if (answers.answer(note.work, card, null, yes, byItself = false) == null) return@coroutineScope End.Waits(note, card)
            }
            @Suppress("UNREACHABLE_CODE") End.GoesOn(note, true)
        } finally { watch.cancel() }
    }

    /** The question ends as well when the card is over, or was answered in another way. */
    private suspend fun person(note: JobNote, card: ComputerOkCard, now: (ComputerWork?) -> ComputerOkCard?): Boolean? = coroutineScope {
        val asked = async { ask(note, card) }
        val other = async { withTimeoutOrNull(maxOf(0, card.until - now()).seconds) { desk.view.first { now(desk.work(note.work))?.ok != card.ok } } }
        select { asked.onAwait { other.cancel(); it }; other.onAwait { asked.cancel(); null } }
    }

    companion object {
        val PATIENCE = 1.minutes
        /** Nobody waits in front of a run of the timetable, and Android ends it after ten minutes. */
        val ALONE = 5.minutes

        /** One of [notes] that is the same and not over, so that nothing begins twice. */
        fun open(notes: List<JobNote>, what: ComputerWhat, desk: ComputerDesk): JobNote? =
            notes.lastOrNull { n -> n.computer == desk.id && n.what == what && n.refused == null && (desk.work(n.work) ?: n.last)?.let { !WorkRules.isOver(it) } == true }

        /** Null when it is not known for each file. */
        fun loses(files: List<BeforeStart>): List<String>? =
            if (files.isEmpty() || files.any { it == BeforeStart.NotKnown }) null else files.filterIsInstance<BeforeStart.WillLose>().flatMap { it.what }.distinct().sorted().map { it.word }
    }
}
