package app.caboose.computer

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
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
        data class Waits(override val note: JobNote, val card: ComputerOkCard, /** Somebody said yes, and no answer came to it: it may be done. */ val lost: Boolean = false) : End
    }

    /** [again] is one that got no answer to its start. The same id never begins twice at the computer. */
    suspend fun start(what: ComputerWhat, folder: String, again: JobNote? = null): End {
        val note = again?.copy(refused = null) ?: JobNote(desk.id, desk.name, RequestId.new(), what, folder = folder)
        starts += note.work
        return try { if (again == null) post(note) else change(note.work) { it.copy(refused = null) }; begin(note, what) } finally { starts -= note.work }
    }

    private suspend fun begin(note: JobNote, what: ComputerWhat): End = coroutineScope {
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
        val note = JobNote(desk.id, desk.name, work.work, press = press, last = work)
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
            val answered = mutableSetOf<ComputerId>(); var lost = false
            fun card(w: ComputerWork?) = (w?.state as? ComputerWorkState.NeedsOk)?.content
            fun next(w: ComputerWork?) = w != null && (WorkRules.isOver(w) || card(w)?.let { it.ok !in answered } == true)
            while (true) {
                fun expiredUnanswered(): Boolean =
                    (note.last?.state as? ComputerWorkState.NeedsOk)?.content?.let { it.until <= now() && note.yes != true } == true
                fun gone(): Boolean =
                    desk.view.value.reach == ComputerDesk.Reach.Here &&
                        desk.view.value.computer?.state != null &&
                        desk.work(note.work) == null &&
                        !expiredUnanswered()
                fun ready(): Boolean = next(desk.work(note.work)) || gone()
                val work = if (ready()) desk.work(note.work)
                else {
                    val found = withTimeoutOrNull(patience) { desk.view.first { ready() }; true }
                    if (found == null) return@coroutineScope End.GoesOn(note, desk.view.value.reach == ComputerDesk.Reach.Here)
                    desk.work(note.work)
                }
                if (work == null) {
                    if (gone()) {
                        val failed = unclear(note, now())
                        write { it.copy(last = failed) }
                        return@coroutineScope End.Over(note, failed)
                    }
                    continue
                }
                if (!next(work)) continue
                write { it.copy(last = work) }
                if (WorkRules.isOver(work)) return@coroutineScope End.Over(note, work)
                val card = card(work)!!
                answered += card.ok
                val said = rule.to(note.work, card)
                if (said != null) {
                    if (isUnclear(said)) {
                        val failed = unclear(note, now())
                        write { it.copy(yes = true, byRule = true, answered = card.ok, last = failed) }
                        return@coroutineScope End.Over(note, failed)
                    }
                    write { it.copy(yes = true, byRule = true, answered = card.ok) }
                    continue
                }
                lost = rule.lost
                val yes = person(note, card, ::card) ?: return@coroutineScope if (desk.work(note.work).let { it == null || card(it)?.ok == card.ok }) End.Waits(note, card, lost) else continue
                write { it.copy(yes = yes, byRule = false, answered = card.ok) }
                val answer = answers.answer(note.work, card, null, yes, byItself = false)
                // One that did not reach the computer is asked again by the card, which stays open there.
                if (answer == null) return@coroutineScope End.Waits(note, card, lost = yes || lost)
                if (yes && isUnclear(answer)) {
                    val failed = unclear(note, now())
                    write { it.copy(last = failed) }
                    return@coroutineScope End.Over(note, failed)
                }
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

        /** The starts that wait for their answer in this process. A card of any other that knows nothing yet was left behind by one that ended. */
        val starts: MutableSet<ComputerId> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** The works whose end was told to a call that came later. Made anew, an answer has not heard it, see [app.caboose.ui.ChatVm.regenerateFrom]. */
        val handed: MutableSet<ComputerId> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** What the same call does with a job that is there: ask for it again with its id, wait for it, or say how it ended. */
        enum class Then { Same, Follow, Over }
        data class Before(val note: JobNote, val then: Then, val work: ComputerWork?)

        /**
         * The one of [notes] that [what] already asked for, so that nothing is done twice. [work] is what the computer says of one, and [got]
         * whether the chat still has the call that told the model its end. One that came to nothing is not in the way of another try.
         */
        fun before(notes: List<JobNote>, what: ComputerWhat?, computer: ComputerId, now: Long, work: (ComputerId) -> ComputerWork?, got: (JobNote) -> Boolean): Before? {
            val all = notes.filter { it.computer == computer && it.what == what }.mapNotNull { n ->
                val w = known(work(n.work), n.last)
                when {
                    n.undone != null -> null
                    w == null -> when (n.refused) {
                        null, ComputerWhy.Unreachable -> Before(n, Then.Same, null)
                        ComputerWhy.Unclear -> Before(n, Then.Over, unclear(n, now))
                        else -> null
                    }
                    WorkRules.isOver(w) -> if (n.yes == false || !did(w)) null else Before(n, Then.Over, w)
                    w.started + JobFace.KEPT < now -> null
                    // An answer that got lost may have counted, so that one is asked about.
                    (w.state as? ComputerWorkState.NeedsOk)?.content?.let { it.until <= now && n.yes != true } == true -> null
                    else -> Before(n, Then.Follow, w)
                }
            }
            return all.lastOrNull { it.then != Then.Over } ?: all.lastOrNull()?.takeUnless { got(it.note) }
        }
        /** The first of [notes] that is this press, so that a run that starts anew takes each of them once. */
        fun pressed(notes: List<JobNote>, press: PressNote, computer: ComputerId, now: Long, work: (ComputerId) -> ComputerWork?): Before? =
            notes.filter { it.press?.label == press.label && it.press.website == press.website }.firstNotNullOfOrNull { n -> before(listOf(n), null, computer, now, work) { false } }

        /** A press went out, unless it never began or was said no to. Of any other nobody here can say that the page is as it was. */
        fun wentOut(end: End): Boolean = when (end) { is End.Refused -> end.note.refused == ComputerWhy.Unclear; is End.Over -> did(end.work); is End.GoesOn, is End.Waits -> true }

        /** Picks terminal [last] over a stale non-terminal [work], otherwise prefers [work]. */
        fun known(work: ComputerWork?, last: ComputerWork?): ComputerWork? =
            if (last != null && WorkRules.isOver(last) && (work == null || !WorkRules.isOver(work))) last else work ?: last

        /** Whether a computer answer says the outcome is unknown (for example after a restart). */
        fun isUnclear(result: ComputerCallResult?): Boolean =
            (result as? ComputerCallResult.Fault)?.content?.why == ComputerWhy.Unclear

        /** A terminal unclear record for a work whose outcome is unknown (for example after a restart). */
        fun unclear(note: JobNote, now: Long): ComputerWork =
            note.last?.copy(state = ComputerWorkState.Failed(ComputerFault(ComputerWhy.Unclear)))
                ?: ComputerWork(
                    work = note.work,
                    kind = when {
                        note.press != null -> ComputerWorkKind.Act
                        note.what is ComputerWhat.Put -> ComputerWorkKind.Put
                        note.what is ComputerWhat.Sort -> ComputerWorkKind.Sort
                        else -> ComputerWorkKind.Job
                    },
                    place = note.press?.website ?: note.folder,
                    started = now,
                    state = ComputerWorkState.Failed(ComputerFault(ComputerWhy.Unclear)),
                )

        /**
         * [press] with the mark that a typed password waits ([typed], kept by [hold]): it is forgotten before the press begins, because a run that is
         * stopped in the middle never comes back here and the press may have gone out. It is put back only where the press never began or was said no to.
         */
        suspend fun forgetting(typed: Boolean, hold: (Boolean) -> Unit, press: suspend () -> End): End {
            hold(false)
            return press().also { if (!wentOut(it)) hold(typed) }
        }

        /** Something came of it, or nobody knows that nothing did. */
        fun did(work: ComputerWork): Boolean = when (val s = work.state) { is ComputerWorkState.Ended -> true; is ComputerWorkState.Stopped -> s.content.count > 0; is ComputerWorkState.Failed -> s.content.why == ComputerWhy.Unclear; else -> false }

        /** Null when it is not known for each file. */
        fun loses(files: List<BeforeStart>): List<String>? =
            if (files.isEmpty() || files.any { it == BeforeStart.NotKnown }) null else files.filterIsInstance<BeforeStart.WillLose>().flatMap { it.what }.distinct().sorted().map { it.word }
    }
}
