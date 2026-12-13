package app.caboose.agent

import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.documents.DocWrite
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.ToolCall
import app.caboose.ui.Block
import app.caboose.ui.parseBlocks
import app.caboose.ui.parseInline
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A card for the answer that is being written. A model that corrects itself sends the card again, and then only the newest is shown. */
fun MutableList<AgentEvent.Card>.put(c: AgentEvent.Card) {
    fun key(e: AgentEvent.Card) = e.stored?.let { (UiShow.load(it) as? UiShow.Loaded.Shown)?.card }?.takeIf { it.title.isNotBlank() }?.let { it.type to it.title }
    key(c)?.let { k -> removeAll { key(it) == k } }
    add(c)
}

/**
 * What the app does for one answer when the model did not call `ui_show` for a chart: it draws the one that a script printed or that
 * stands in the answer as JSON, or the numbers of a table. An answer that speaks of a chart that is not there says so.
 * [on] is false where no card can be shown. [typed] is the message that is answered.
 */
class CardNet(private val on: Boolean, private val typed: String, private val turn: UiShow.Turn) {
    /** [cards] to show, in order. [text] is the answer without them, null when it stays as it is. [calls] are the arguments that were in it. */
    class End(val cards: List<UiShow.Out>, val text: String? = null, val calls: List<String> = emptyList(), val note: String = "")

    private var tried = false
    /** What a person who asks for JSON gets is JSON. */
    private val wantsJson = typed.contains("json", ignoreCase = true)

    /** A finished script: the cards it printed, and a line for the model after its result. */
    fun printed(tool: String, args: String, result: String, steps: List<ToolStep>): Pair<List<UiShow.Out>, String> {
        if (!on || tool != "code_run") return emptyList<UiShow.Out>() to ""
        val draws = LIBRARY.containsMatchIn(args)
        if (draws) tried = true
        if (result.startsWith("Error:")) return emptyList<UiShow.Out>() to if (draws) TO_DRAW else ""
        val out = if (wantsJson) emptyList() else CardText.find(result).map { turn.handle(it.json.toString(), steps) }.filter { it.stored != null }
        return out to when { out.isNotEmpty() -> DRAWN; draws -> TO_DRAW; else -> "" }
    }

    /** [printed] for one call of a turn. */
    suspend fun told(c: ToolCall, result: String, steps: List<ToolStep>, emit: suspend (AgentEvent) -> Unit): String =
        printed(c.name, c.args, result, steps).let { (cards, line) -> cards.forEach { emit(AgentEvent.Card(it.stored, null)) }; line }

    /** [end] for a turn, then [before], and [last] under all of it. With [log], the turns after this one see a call where the answer had a card, so the model goes on with its numbers and makes the next one right. */
    suspend fun close(answer: String, steps: List<ToolStep>, s: Settings, log: KeptLog?, last: String, before: suspend () -> Unit, emit: suspend (AgentEvent) -> Unit) {
        val e = end(answer, steps) { q, a -> ask(s, Decide.model(s), q, a) }
        e.text?.let { emit(AgentEvent.Reworded(it)) }
        e.calls.forEachIndexed { i, a -> log?.round("", listOf(ToolCall("card-$i-${System.nanoTime().toString(36)}", UiShow.NAME, a)), listOf("shown"))?.let { emit(AgentEvent.Kept(it)) } }
        e.cards.forEach { emit(AgentEvent.Card(it.stored, null)) }
        if (e.note.isNotEmpty()) emit(AgentEvent.Text("\n\n" + e.note))
        before()
        if (last.isNotEmpty()) emit(AgentEvent.Text(last))
    }

    /** The answer is whole. [claims] asks the decision model about an answer with numbers, and only then. */
    suspend fun end(answer: String, steps: List<ToolStep>, claims: suspend (String, String) -> Claim = { _, _ -> Claim() }): End {
        if (!on || answer.isBlank() || (wantsJson && '{' in answer)) return End(emptyList())
        val hits = if (wantsJson) emptyList() else CardText.find(answer).map { it to turn.handle(it.json.toString(), steps) }.filter { (_, o) -> o.result == "shown" }
        val cards = hits.mapNotNull { (_, o) -> o.takeIf { it.stored != null } }
        val text = if (hits.isEmpty()) null else CardText.without(answer, hits.map { it.first })
        val calls = hits.map { it.first.json.toString() }
        if (turn.charts || inDocument(steps)) return End(cards, text, calls)
        val table = chartIn(answer) ?: turn.table?.let(ChartData::ofCard)
        val owed = tried || turn.failedChart
        val says = if (if (owed) table != null else table == null && few(answer)) Claim() else judge(answer, claims)
        val meant = owed || says.asked || says.said
        if (meant && table != null) turn.handle(UiShow.toJson(table).toString(), steps).takeIf { it.stored != null }?.let { return End(cards + it, text, calls) }
        return End(cards, text, calls, if ((owed || says.said) && !says.missing) NOTE else "")
    }

    /** Whether the user [asked] to compare amounts or to see them, whether a chart or picture was asked for in as many words ([wants]), whether the answer [said] that there is one, and whether it says that it is [missing]. */
    class Claim(val asked: Boolean = false, val said: Boolean = false, val missing: Boolean = false, val wants: Boolean = false)

    private var again = false
    /** What the decision model said of the last answer, so it is asked once for each. */
    private var judged: Pair<String, Claim>? = null
    private suspend fun judge(answer: String, claims: suspend (String, String) -> Claim): Claim = judged?.takeIf { it.first == answer }?.second ?: claims(typed, answer).also { judged = answer to it }

    /**
     * One more try in the same turn, once, for an answer without its chart: the chart was refused and the model went on in words, or a chart was
     * asked for and it never sent one, whatever it says. Not when it tried again by itself, or when the numbers stand in a table that [end] can draw.
     * Returns what the model is told. [answer] is then taken back, as it speaks of a fault that may be gone.
     */
    suspend fun again(answer: String, claims: suspend (String, String) -> Claim): String? {
        if (!on || again || wantsJson || turn.charts || turn.failures > 1 || turn.table != null || chartIn(answer) != null || CardText.find(answer).isNotEmpty()) return null
        if (!turn.failedChart) {
            if (few(answer)) return null
            val c = judge(answer, claims)
            if (!c.said && !c.wants && !(c.asked && c.missing)) return null
        }
        again = true
        return AGAIN
    }
    /** [again] for a turn: [back] takes the answer back. False when the turn ends with it. One call, since `Agent.turn` has no room for more. */
    suspend fun again(answer: String, steps: List<ToolStep>, s: Settings, msgs: MutableList<JsonElement>, back: suspend () -> Unit): Boolean {
        if (inDocument(steps)) return false
        val more = again(answer) { q, a -> ask(s, Decide.model(s), q, a) } ?: return false
        msgs += buildJsonObject { put("role", "user"); put("content", more) }; back()
        return true
    }
    /** A chart that was asked for may stand in a document of this answer. */
    private fun inDocument(steps: List<ToolStep>) = !turn.failedChart && steps.any { it.name == DocWrite.LABEL && it.status == "done" }
    private fun few(answer: String) = NUMBER.findAll(answer).take(3).count() < 3

    companion object {
        const val NOTE = "No chart was drawn for this answer."
        const val DRAWN = "\n[The app has drawn this in the chat. Do not write its data again.]"
        const val TO_DRAW = "\n[Code cannot draw here. For a chart, call ui_show with the numbers.]"
        /** A user message, as in [Closing], and not stored either. */
        const val AGAIN = "[No chart was drawn. Call ui_show now, in this form: ${UiShow.EXAMPLE} Then answer the user as if this was the first answer, in the language the user writes in.]"
        private const val AT = 0.6
        private const val WAIT_MS = 2_000L
        /** Names of program libraries, so the same in every language. */
        private val LIBRARY = Regex("\\b(matplotlib|pyplot|plotly|seaborn|altair|bokeh|pygal|turtle|chart\\.js|d3)\\b", RegexOption.IGNORE_CASE)
        private val NUMBER = Regex("\\d[\\d.,]*")

        /** The first table of an answer that has names with numbers. */
        fun chartIn(answer: String): UiShow.Chart? = if ('|' !in answer) null else parseBlocks(answer).firstNotNullOfOrNull { (it as? Block.Table)?.let(::chartOf) }
        internal fun chartOf(t: Block.Table): UiShow.Chart? = ChartData.ofTable(t.cols.map(::bare), t.rows.map { r -> r.map(::bare) })
        private fun bare(s: String) = parseInline(s).joinToString("") { it.text }.replace('\n', ' ').trim()

        suspend fun ask(s: Settings, model: String?, typed: String, answer: String): Claim {
            if (model == null) return Claim()
            val q = buildJsonObject {
                put("asked", Decide.noul("Does the message ask to compare amounts, to see how they changed, or to see them as a chart, plot or other picture?"))
                put("wants", Decide.noul("Does the message ask for a chart, graph, plot or diagram, or to visualize or draw something?"))
                put("missing", Decide.noul("Does the answer say that a chart, graph or plot could not be drawn, shown or made?"))
                put("said", Decide.noul("Does the answer say that it contains or shows a chart, graph, plot or diagram?"))
            }
            val state = buildJsonObject { put("message", typed.take(800)); put("answer", answer.take(1_200)) }
            val r = s.of(ModelJob.Decisions).let { Decide(it, model) }.scores(q, state, WAIT_MS, "interactive") as? Scored.Of ?: return Claim()
            return Claim((r.p("asked") ?: 0.0) >= AT, (r.p("said") ?: 0.0) >= AT, (r.p("missing") ?: 0.0) >= AT, (r.p("wants") ?: 0.0) >= AT)
        }
    }
}
