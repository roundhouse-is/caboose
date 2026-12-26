package app.caboose.computer

import kotlinx.serialization.Serializable

/** What the phone may offer for a work at the computer, and when it says yes by itself. The iPhone app has the same rules, held by `computer/works.json`. */
object WorkRules {
    /** How often auto mode or "always" says yes to a card that came again because the folder had changed. Then the person is asked. */
    private const val REPEATS = 2

    /** Nothing of it goes on any more. While a stopped work is `ending`, its numbers are not the last ones. */
    fun isOver(work: ComputerWork): Boolean = when (val state = work.state) {
        is ComputerWorkState.Ended, is ComputerWorkState.Failed -> true
        is ComputerWorkState.Stopped -> state.content.ending != true
        is ComputerWorkState.Waiting, ComputerWorkState.Going, is ComputerWorkState.NeedsOk -> false
    }

    /** The files as the computer counts them: each once, but a PDF may be wanted twice in a new one. */
    private fun asked(job: ComputerWhatJobInner) = if (job.job is ComputerJob.JoinPdfs) job.from else job.from.distinct()

    /** Numbers of a computer: none is below zero, and together they are [all]. */
    private fun fit(counts: List<Int>, all: Int) = counts.all { it >= 0 } && counts.sumOf { it.toLong() } == all.toLong()

    /**
     * "Go on" after a stop: the files that were never tried, for a new work. A job takes its files in their order, so they are the last ones.
     * Empty when there is nothing to go on with, or when the numbers do not say which: a computer before contract 3 counts those that did
     * not work among the open ones.
     */
    fun toGoOn(work: ComputerWork, job: ComputerWhatJobInner): List<ComputerPick> {
        val stopped = (work.state as? ComputerWorkState.Stopped)?.content ?: return emptyList()
        val all = asked(job)
        val counts = listOf(work.tried?.worked ?: 0, work.tried?.failed ?: 0, stopped.open)
        return if (isOver(work) && fit(counts, all.size)) all.takeLast(stopped.open) else emptyList()
    }

    /**
     * "Go on" after a stop: what the next work is, null when that is not offered. A `put` or a `sort` is the same again, because the computer
     * leaves out what is done. One before contract 3 does not say what it tried, and might put the same files there twice.
     */
    fun next(work: ComputerWork, what: ComputerWhat): ComputerWhat? {
        val stopped = (work.state as? ComputerWorkState.Stopped)?.content
        return if (what is ComputerWhat.Job) toGoOn(work, what.content).ifEmpty { null }?.let { ComputerWhat.Job(what.content.copy(from = it)) }
            else what.takeIf { stopped != null && isOver(work) && stopped.open > 0 && (work.tried != null || stopped.count == 0) }
    }

    /** What `Undo` gets for this work, null when nothing can be taken back, and as long as a file is still being moved. */
    fun undo(work: ComputerWork): ComputerId? = when (val state = work.state) {
        is ComputerWorkState.Ended -> state.content.undo
        is ComputerWorkState.Stopped -> state.content.undo.takeIf { isOver(work) }
        else -> null
    }

    /** "Try these again": of all reasons only this one can go away by itself. */
    fun toTryAgain(work: ComputerWork): List<ComputerPick> =
        if (isOver(work)) work.tried?.files.orEmpty().filter { it.why == ComputerWhy.TookTooLong }.map { it.file } else emptyList()

    /**
     * "Start without it": PDFs become one only when each of them works. The others are fine, and the computer counts them neither as worked
     * nor as failed. Empty when that does not fit, such as before the whole list is here.
     */
    fun withoutThoseInTheWay(work: ComputerWork, job: ComputerWhatJobInner): List<ComputerPick> {
        val tried = work.tried ?: return emptyList()
        if (job.job !is ComputerJob.JoinPdfs || work.state !is ComputerWorkState.Failed) return emptyList()
        val inTheWay = tried.files.mapTo(mutableSetOf()) { it.file }
        return job.from.filter { it !in inTheWay }.takeIf { fit(listOf(tried.worked, tried.failed, it.size), tried.asked) }.orEmpty()
    }

    /** [works] are those of the state. */
    fun mayUndo(did: ComputerDid, works: List<ComputerWork>, now: Long): Boolean =
        did.undoUntil?.let { it > now } == true && works.none { it.work == did.work && it.state is ComputerWorkState.Stopped && !isOver(it) }

    /** Whether a card can do without a person at all. A press on something without a name, or with a sum of money beside it, cannot. */
    fun byRule(card: ComputerOkCard): Boolean = card.deed != ComputerDeed.Press || card.thing.isNotBlank() && card.items.isNotEmpty() && card.items.all { it.title.isNotBlank() && it.note == null }

    /** Whether auto mode or "always" may answer the card [ok] after the cards [before] of the same work. The same answer may go out again. */
    fun byItself(before: List<AnsweredCard>, ok: ComputerId): Boolean =
        before.firstOrNull { it.ok == ok }?.byItself ?: (before.drop(1).count { it.byItself } < REPEATS)
}

/** A card of a work that this phone answered. */
@Serializable
data class AnsweredCard(val ok: ComputerId, val byItself: Boolean)
