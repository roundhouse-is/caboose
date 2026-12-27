package app.caboose.agent

import androidx.room.withTransaction
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.TurnLog
import app.caboose.data.WorkStep
import app.caboose.net.Json
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/**
 * What a turn that can be stopped and started again has done so far, see [WorkStep]. The words of the model and what the tools told it are
 * in the turn log of its message, and here is how each call went. So the next start goes on from there and asks the model for nothing
 * that it has said already.
 */
class StepBook(private val db: AppDb, val work: String, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.workSteps()
    private var rows: Map<String, WorkStep> = emptyMap()

    suspend fun load(): StepBook { rows = dao.of(work).associateBy { it.step }; return this }

    /** The work itself, once it was started. */
    val start: WorkStep? get() = rows[START]
    /** Counts a start. [chat] is where the work goes on. */
    suspend fun begin(chat: String) = keep(dao.begin(work, START, WorkStep.BEGUN, chat, clock()))

    fun done(key: String): Boolean = rows[key]?.state == WorkStep.DONE
    /** How the call [key] went, or how far it got. Null when it left no step in the chat. */
    fun step(key: String): ToolStep? = rows[key]?.result?.ifEmpty { null }?.let { runCatching { Json.decodeFromString<ToolStep>(it) }.getOrNull() }
    /** The call was going on when an earlier start was stopped, and doing it again would do no harm. */
    fun repeats(key: String): Boolean = rows[key]?.state == WorkStep.REPEATS
    /** The same, and nobody can tell whether it was done. */
    fun unsure(key: String): Boolean = rows[key]?.state == WorkStep.BEGUN

    /** Written before the call runs. [repeats]: it may simply be done again when it is cut. */
    suspend fun begin(key: String, step: ToolStep, repeats: Boolean, log: KeptLog) =
        keep(db.withTransaction { log.keep(); dao.begin(work, key, if (repeats) WorkStep.REPEATS else WorkStep.BEGUN, Json.encodeToString(KeepRules.saved(step)), clock()) })

    /** The words before the calls of a round, and the calls: what the model has said is there before anything of it is done. */
    suspend fun said(log: KeptLog) = log.keep()

    /** What came of the call, together with what the model is told of it. [step] is null when the chat shows none. */
    suspend fun end(key: String, step: ToolStep?, log: KeptLog) {
        val row = WorkStep(work, key, WorkStep.DONE, rows[key]?.tries ?: 1, result = step?.let { Json.encodeToString(KeepRules.saved(it)) }.orEmpty(), at = clock())
        db.withTransaction { log.keep(); dao.put(row) }
        keep(row)
    }

    /** The last words of the model, which only have to be put into the chat. */
    val answer: String? get() = rows[ANSWER]?.result
    suspend fun answer(text: String, log: KeptLog) {
        val row = WorkStep(work, ANSWER, WorkStep.DONE, 1, result = text, at = clock())
        db.withTransaction { log.keep(); dao.put(row) }
        keep(row)
    }
    /** The model is asked once more, so its answer is none. */
    suspend fun unanswer() { dao.drop(work, ANSWER); rows = rows - ANSWER }

    /** Something that this work may do once, however often it is started. True for the first who asks. */
    suspend fun once(what: String): Boolean {
        if (what in rows) return false
        keep(dao.begin(work, what, WorkStep.DONE, "", clock())); return true
    }

    /** The steps for the chat when the work is given up. */
    fun left(): List<ToolStep> = rows.values.mapNotNull { r -> at(r.step)?.let { it to r } }.sortedWith(compareBy({ it.first.first }, { it.first.second })).mapNotNull { (_, r) ->
        val s = step(r.step)
        when (r.state) { WorkStep.DONE -> s; WorkStep.REPEATS -> s?.copy(status = "failed", result = CutStep.STOPPED); else -> s?.let(CutStep::unsure) }
    }

    /** The work has come to its end, and the system does not know it yet. */
    val over: Boolean get() = start?.state == WorkStep.DONE
    suspend fun ended() { val s = start ?: return; dao.end(work); s.copy(state = WorkStep.DONE, at = clock()).let { dao.put(it); rows = mapOf(it.step to it) } }
    suspend fun close() { dao.end(work); rows = emptyMap() }
    private fun keep(r: WorkStep) { rows = rows + (r.step to r) }

    companion object {
        private const val START = ""
        private const val ANSWER = "answer"
        fun key(round: Int, call: Int) = "$round.$call"
        private fun at(key: String): Pair<Int, Int>? = key.split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.size == 2 }?.let { it[0] to it[1] }
    }
}

/** A call that was going on when its work was stopped. */
object CutStep {
    /** The status of a step of which nobody can tell whether it was done. */
    const val UNSURE = "unsure"
    const val LINE = "This may have been done already."
    const val STOPPED = "Caboose was stopped during this step."
    /** What the model is told. */
    const val TOLD = "Unknown: Caboose was stopped during this call, so it may have been done already. Do not call it again and do not say that it is done or that it failed. " +
        "Say that it may have been done already. The user has a button to do it again."
    /** A value was left out of what is kept, so the call cannot be made from there. */
    const val ANEW = "[Not run. Caboose was stopped before this. Make the call again if it is needed.]"

    /** The heading of the notice and of the row in Your turn. */
    fun title(run: String) = "$run needs a look"
    /** The line of its chat in Chats. */
    const val LOOK = "Needs a look"
    /** What App status says of it. */
    const val WAITS = "It was stopped during a step that may have been done already. Its chat shows which."

    /** They make something in the chat only, or look themselves whether it is there already. The computer knows its jobs by their numbers. */
    private val harmless = setOf("code_run", "image_generate", "ui_show", "research", "browser_read", "app_status", app.caboose.documents.DocWrite.NAME, app.caboose.bills.BillTool.NAME, app.caboose.letters.LetterTool.NAME,
        app.caboose.calendar.CalendarAdd.NAME, app.caboose.calendar.CalendarChange.NAME, app.caboose.remind.Reminders.NAME) + app.caboose.computer.ComputerTools.names

    /** Whether the call can be made a second time without a second thing coming of it. [presses]: the parts of a job can press buttons on pages. */
    fun repeats(def: ToolDef, args: String, presses: Boolean): Boolean =
        RunCheck.reads(def.name, RunCheck.op(args), def.reads == true, billed = false) || def.name in harmless || def.name == "delegate" && !presses

    private const val STOPPED_BY_PERSON = "Stopped."
    /** A second time changes nothing, but the first time did. */
    private val changes = setOf(app.caboose.calendar.CalendarAdd.NAME, app.caboose.calendar.CalendarChange.NAME, app.caboose.remind.Reminders.NAME)
    /** [s] as it stands in the chat when its answer was stopped. A call that was on its way may have been done. [closed]: the process ended, and what goes on after it finds what was made. */
    fun stopped(s: ToolStep, closed: String? = null): ToolStep = when {
        s.status == "waiting" -> s.copy(status = "denied", result = STOPPED_BY_PERSON, decision = "skipped")
        s.status != "running" -> s
        s.repeats == false || closed == null && s.repeats == true && KeepRules.tool(s.name) in changes -> unsure(s)
        else -> s.copy(status = "failed", result = closed ?: STOPPED_BY_PERSON)
    }
    /** [was] after a tap on Do it again that ended as [now]. Without a yes nobody knows more than before. */
    fun again(was: ToolStep, now: ToolStep) = if (was.status == UNSURE && now.status == "denied") was else now

    fun unsure(s: ToolStep) = s.copy(status = UNSURE, result = LINE, keep = null)
    /** The call [name] with [args] is one of [steps] that nobody can tell about. */
    fun open(steps: List<ToolStep>, name: String, args: String): Boolean = steps.any { it.status == UNSURE && it.name == name && same(it.args, args) }
    /** The calls of the turns that the newest of [messages] goes on with that nobody can tell about: of the question that was cut, and of each time somebody went on since. */
    fun cut(messages: List<Message>, logs: Map<Long, TurnLog>): List<KeptCall> {
        val asked = messages.filter { it.role == "user" }.asReversed(); val on = asked.takeWhile { it.content == Fault.GO_ON }.size
        return asked.take(if (on == 0) 0 else on + 1).mapNotNull { logs[it.id]?.let { l -> KeptTurn.decode(l.rounds) } }.flatMap { it.rounds }.flatMap { it.calls }.filter { it.result == TOLD }
    }
    fun told(calls: List<KeptCall>, name: String, args: String) = calls.any { it.name == name && same(it.args, args) }
    private fun same(a: String, b: String): Boolean {
        fun read(s: String) = runCatching { Json.parseToJsonElement(s.ifBlank { "{}" }) }.getOrNull()
        return a == b || read(a).let { it != null && it == read(b) }
    }
}
