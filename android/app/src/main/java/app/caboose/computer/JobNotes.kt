package app.caboose.computer

import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.Gates
import app.caboose.agent.MadeRows
import app.caboose.data.AppDb
import app.caboose.data.ChatDao
import app.caboose.folders.PeopleCard
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The other folder that a card offers, see [JobArgs.other]. [taken] by a tap, which is a no to the one of the card. */
class OtherFolder(val label: String) { @Volatile var taken = false }

/** The cards of jobs in the chats: what is written on them, and what a tap on one does. */
object JobNotes {
    private val one = Mutex()

    /** The card may be written on by the run, by the line and by a tap, so one after the other. */
    suspend fun change(ctx: Context, work: ComputerId, f: (JobNote) -> JobNote) { one.withLock {
        val dao = AppDb.get(ctx).dao()
        val (row, note) = dao.ofKind(JobNote.KIND).asReversed().firstNotNullOfOrNull { m -> JobNote.of(m.content)?.takeIf { it.work == work }?.let { m to it } } ?: return
        val next = f(note)
        if (next != note) dao.update(row.copy(content = next.encode()))
    } }

    /** Applies an `Allow` answer onto [note], recording terminal `Failed(Unclear)` when a yes is unclear. */
    internal fun afterAllow(note: JobNote, ok: ComputerId, yes: Boolean, result: ComputerCallResult, now: Long): JobNote {
        val updated = note.copy(yes = yes, byRule = false, answered = ok)
        return if (yes && JobRun.isUnclear(result)) updated.copy(last = JobRun.unclear(updated, now)) else updated
    }

    /** What [JobTap.TryAgainWarned] sends: narrows to timed-out files only when every file in the job is accounted for. */
    internal fun retryWarned(note: JobNote, work: ComputerWork?): ComputerWhat? {
        val job = (note.what as? ComputerWhat.Job)?.content
        val tried = work?.tried
        val accounted = tried != null && tried.worked >= 0 && tried.failed >= 0 && tried.more == null &&
            tried.worked.toLong() + tried.failed.toLong() == tried.asked.toLong()
        val retry = if (work != null && job != null && accounted) WorkRules.toTryAgain(work).takeIf { it.isNotEmpty() }?.let { ComputerWhat.Job(job.copy(from = it)) } else null
        return retry ?: note.what
    }

    suspend fun ended(ctx: Context, work: ComputerId, end: ComputerWork) = change(ctx, work) { it.copy(last = end) }

    /** Null when it was done. */
    suspend fun tap(ctx: Context, m: Message, note: JobNote, tap: JobTap, list: CardList? = null): ComputerDesk.Said? {
        val desk = ComputerDesk.of(ctx, note.computer)
        val work = JobRun.known(desk.work(note.work), note.last)
        suspend fun hear(call: ComputerCall) = desk.hear(call)
        fun bad(h: ComputerDesk.Heard) = h.said.takeIf { h.result == null || h.result is ComputerCallResult.Fault }
        suspend fun anew(what: ComputerWhat): ComputerDesk.Said? {
            val next = JobNote(note.computer, desk.name, RequestId.new(), what, folder = note.folder)
            val dao = AppDb.get(ctx).dao()
            // Its card is there before the computer hears of it. When the app ends in between, the same job is asked for again and not another one.
            JobRun.starts += next.work
            try {
                val row = MadeRows.row(AgentEvent.AtComputer(next), m.conversationId, System.currentTimeMillis())?.let { dao.insert(it) } ?: return ComputerDesk.Said.Failed
                change(ctx, note.work) { it.copy(wentOn = true) }
                val heard = hear(ComputerCall.Start(ComputerStart(next.work, what)))
                val began = (heard.result as? ComputerCallResult.Work)?.content
                if (heard.result == null) { change(ctx, next.work) { it.copy(refused = ComputerWhy.Unreachable) }; return null }
                // The computer said no, so there is no other job, and the card of before offers it again.
                if (began == null) { dao.deleteMessage(row); change(ctx, note.work) { it.copy(wentOn = false) }; return heard.said }
                change(ctx, next.work) { it.copy(last = began) }
                return null
            } finally { JobRun.starts -= next.work }
        }
        val job = (note.what as? ComputerWhat.Job)?.content
        return when (tap) {
            JobTap.Yes, JobTap.No -> {
                val yes = tap == JobTap.Yes
                val card = (work?.state as? ComputerWorkState.NeedsOk)?.content ?: return null
                // The chat that waits for the answer hears it first, and says it to the computer.
                val open = Gates.openFlow.value.firstOrNull { it.gate.work == note.work }
                if (open != null && list == null && Gates.resolve(open.id, yes, prefs = Prefs.get(ctx))) return null
                val result = desk.answers()?.answer(note.work, card, list, yes, byItself = false)
                if (result == null) return ComputerDesk.Said.NotReached
                val unclear = yes && JobRun.isUnclear(result)
                val now = System.currentTimeMillis() / 1000
                change(ctx, note.work) { afterAllow(it, card.ok, yes, result, now) }
                app.caboose.actions.ActionsStore.runAnswered(AppDb.get(ctx), m.conversationId)
                desk.refresh()
                if (unclear) null else (result as? ComputerCallResult.Fault)?.takeIf { it.content.why != ComputerWhy.Changed && it.content.why != ComputerWhy.Expired }?.let { ComputerDesk.said(it, inside = true, away = null) }
            }
            JobTap.ShowList -> null
            JobTap.Stop -> bad(hear(ComputerCall.Stop(ComputerCallStopInner(note.work)))).also { desk.refresh() }
            JobTap.Undo -> {
                val heard = ComputerCall.Undo(ComputerCallUndoInner(work?.let(WorkRules::undo) ?: return null)).let { desk.hear(it, ComputerBound.of(it)) }
                val left = when (val r = heard.result) { ComputerCallResult.Done -> 0; is ComputerCallResult.Moves -> r.content.count; else -> return heard.said }
                change(ctx, note.work) { it.copy(undone = left, undoneAt = System.currentTimeMillis()) }
                null
            }
            JobTap.GoOn -> anew(work?.let { w -> note.what?.let { WorkRules.next(w, it) } } ?: return null)
            // The same id never begins it twice.
            JobTap.TryAgain -> if (work == null) {
                val heard = hear(ComputerCall.Start(ComputerStart(note.work, note.what ?: return null)))
                val began = (heard.result as? ComputerCallResult.Work)?.content
                change(ctx, note.work) { it.copy(last = began, refused = if (began != null) null else (heard.result as? ComputerCallResult.Fault)?.content?.why ?: it.refused) }
                bad(heard)
            } else anew(ComputerWhat.Job(job!!.copy(from = WorkRules.toTryAgain(work))))
            JobTap.TryAgainWarned -> anew(retryWarned(note, work) ?: return null)
            JobTap.Without -> anew(ComputerWhat.Job(job!!.copy(from = WorkRules.withoutThoseInTheWay(work ?: return null, job))))
        }
    }

    /** For the end of the newest message of [chat], see [JobTold.tail]. */
    suspend fun tail(dao: ChatDao, id: String, chat: List<Message>): String {
        val asked = chat.filter { it.role == "user" }
        return JobTold.tail(dao.messagesOnce(id).filter { it.kind == JobNote.KIND }.mapNotNull { JobNote.of(it.content) }, asked.getOrNull(asked.size - 2)?.createdAt ?: 0)
    }

    /** Puts the [cards] of a chat under its newest message, whose answer is made anew. */
    suspend fun below(dao: ChatDao, chat: String, cards: List<Long>) { one.withLock {
        val all = dao.messagesOnce(chat); val newest = all.lastOrNull { it.role == "user" }?.id ?: 0
        all.filter { it.id in cards }.forEach { m ->
            // The message has another number now.
            val people = PeopleCard.of(m.content)?.takeIf { it.message == PeopleCard.NEWEST }?.copy(message = newest)
            dao.deleteMessage(m.id); dao.insert(m.copy(id = 0, content = people?.text() ?: m.content))
        }
    } }

    /** The person takes the other folder of a card that a chat waits for. */
    fun other(work: ComputerId): Boolean = Gates.openFlow.value.firstOrNull { it.gate.work == work }?.let { g -> g.gate.other?.taken = true; Gates.resolve(g.id, allow = false) } == true

    /** "Always" of a card that a chat waits for: the tool is not asked about any more. */
    fun always(ctx: Context, work: ComputerId): Boolean = Gates.openFlow.value.firstOrNull { it.gate.work == work }?.let { Gates.resolve(it.id, allow = true, always = true, prefs = Prefs.get(ctx)) } == true
}
