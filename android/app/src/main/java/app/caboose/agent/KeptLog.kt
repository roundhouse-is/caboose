package app.caboose.agent

import app.caboose.data.TurnLog
import app.caboose.data.TurnLogDao
import app.caboose.net.ToolCall
import java.util.concurrent.ConcurrentHashMap

/**
 * What tools said in the turns of [chat], during one turn. [rows] are those that are replayed, and the turn that runs now adds its own.
 * [asked] is the id of the message it answers, 0 when that is not in the thread. Its older row is left out, so an answer that is asked
 * for again does not start from the results of the one before. Without [keeps], for an added answer, the stored rows stay as they are.
 */
class KeptLog(private val dao: TurnLogDao, private val chat: String, private val asked: Long, private val b: Budget, private val keeps: Boolean) {
    var rows: List<TurnLog> = emptyList(); private set
    private var tail = ""
    private var rounds = emptyList<KeptRound>()
    private var thought = ""
    private var saved = false
    private val own: TurnLog? get() = if (!keeps || saved || asked <= 0 || (tail.isEmpty() && rounds.isEmpty() && thought.isEmpty())) null else TurnLog(asked, chat, tail, KeptTurn(rounds = rounds + earlier, apart = true, thought = thought).encode())

    /** The rounds of an earlier start of this turn that were not gone through yet, see [StepBook]. */
    private var earlier = emptyList<KeptRound>()
    /** The round that goes on, as it was written down before its first call. */
    private var open: KeptRound? = null
    /** What rode with the message at the earlier start, empty when there was none. The turn goes on from the same bytes. */
    var rode = ""; private set
    /** Takes up what an earlier start of this turn has written. */
    suspend fun resume() { dao.of(chat).firstOrNull { it.messageId == asked }?.let { l -> rode = l.tail; KeptTurn.decode(l.rounds)?.let { earlier = it.rounds; thought = it.thought } } }
    /** The next round of the earlier start, null when all were gone through. */
    fun next(): KeptRound? = earlier.firstOrNull()?.also { earlier = earlier.drop(1); thought = "" }
    /** The thinking before the last answer of the earlier start. */
    val last: String get() = thought
    /** A round before any of its calls ran, or [again], the one of an earlier start. Gives its number. */
    fun open(text: String, calls: List<ToolCall>, thought: String, aside: Boolean, again: KeptRound?): Int {
        open = null; round(text, calls, emptyList(), thought, aside)
        if (again != null) rounds = rounds.dropLast(1) + again
        open = rounds.last(); return rounds.lastIndex
    }
    /** The call [i] of the round begins and may not be made twice. Until its result is there nobody knows whether it was done, and the model is told so in every later turn. */
    fun begun(i: Int): TurnLog? {
        fun KeptRound.cut() = copy(calls = calls.mapIndexed { at, c -> if (at == i) c.copy(result = CutStep.TOLD) else c })
        open = open?.cut(); rounds = rounds.dropLast(1) + listOfNotNull(rounds.lastOrNull()?.cut())
        return own
    }
    /** Writes the turn as it is now. Its message may be gone, with its chat. */
    suspend fun keep() { own?.let { l -> runCatching { dao.put(l) } } }

    val byId: Map<Long, TurnLog> get() = rows.associateBy { it.messageId }
    val size: Int get() = (rows + listOfNotNull(own)).sumOf(KeptTurn::size)
    /** The ids of the calls whose results the model still sees. */
    val calls: Set<String> get() = rows.mapNotNull { KeptTurn.decode(it.rounds) }.flatMap { t -> t.rounds.flatMap { r -> r.calls.map { it.id } } }.toSet()

    /** The calls of the turn that runs now, as the model saw them. In memory only: what [KeepRules] leave out is in no row, and it still is a source of this answer. */
    val now: List<KeptCall> get() = heard.flatten()
    private var heard = emptyList<List<KeptCall>>()
    /** What rides with the newest message. */
    val beside: String get() = tail

    /** Reads what is there after the summary, and cuts it to its share. True when something was cut. */
    suspend fun load(upTo: Long): Boolean { rows = dao.of(chat).filter { it.messageId > upTo && it.messageId != asked }; return cut() }

    /** [all]: the chat is full, so only the newest turn keeps its results. True when something was cut. */
    suspend fun cut(all: Boolean = false): Boolean {
        val c = KeptSize.cut(rows, b, all)
        if (c.none) return false
        rows = KeptSize.apply(rows, c)
        if (keeps) { if (c.drop.isNotEmpty()) dao.drop(c.drop); c.trim?.let { dao.put(it) } }
        return true
    }
    /** For a request that was refused as too long. */
    suspend fun clear(): Boolean {
        if (rows.isEmpty()) return false
        if (keeps) dao.drop(rows.map { it.messageId })
        rows = emptyList(); return true
    }

    fun tail(sent: String) { tail = sent }
    /** The newest round of this turn, with the [results] so far. Called after each, so that an answer that is cut off keeps what it had. */
    fun round(text: String, calls: List<ToolCall>, results: List<String>, thought: String = "", aside: Boolean = false, pictures: List<List<KeptToolPicture>> = emptyList()): TurnLog? {
        val r = KeptRound(text, calls.mapIndexed { i, c -> KeptCall(c.id, c.name, KeepRules.args(c.name, c.args), results.getOrNull(i)?.let { KeepRules.result(c.name, it) } ?: open?.calls?.getOrNull(i)?.result ?: NOT_RUN, pictures.getOrNull(i) ?: open?.calls?.getOrNull(i)?.pictures.orEmpty()) }, thought, aside)
        rounds = (if (results.size > 1 || open != null) rounds.dropLast(1) else rounds) + r
        heard = (if (results.size > 1 || open != null) heard.dropLast(1) else heard) + listOf(calls.zip(results).mapIndexed { i, (c, said) -> KeptCall(c.id, c.name, c.args, said, pictures.getOrNull(i).orEmpty()) })
        // It is whole, so the next one does not take its place.
        if (results.size == calls.size) open = null
        return own
    }
    /** The reasoning the model streamed before its answer, sent back with the answer in later turns, see [callMessage]. */
    fun answered(thought: String) { this.thought = thought }
    /** Writes the row of this turn. Its message may be gone by now, with its chat, and then there is nothing to keep. */
    suspend fun save() { own?.let { if (runCatching { dao.put(it) }.isSuccess) rows = rows + it }; saved = true }

    companion object { const val NOT_RUN = "[Not run. The answer was stopped before this.]" }
}

/** Servers and models that refused the calls of earlier turns. They get the words only, until the app starts again. */
object PlainHistory {
    private val refused = ConcurrentHashMap<String, Int>()
    private fun k(url: String, model: String) = "$url $model"
    fun of(url: String, model: String) = (refused[k(url, model)] ?: 0) >= 2
    /** The turn went through without the calls after [code]. A 500 can be a bad moment of the server, so it takes two of them. */
    fun mark(url: String, model: String, code: Int) { refused.merge(k(url, model), if (code == 500) 1 else 2, Int::plus) }
    /** Codes that a server answers with when it cannot use the history. Some give 500 when the chat template of a model fails. */
    fun told(code: Int) = code == 400 || code == 422 || code == 500
}
