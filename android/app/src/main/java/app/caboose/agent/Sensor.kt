package app.caboose.agent

import android.content.Context
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.RhModel
import app.caboose.net.Scored
import kotlinx.serialization.json.*

/** What the sensor decided for one message: P(tools needed at all), the tools it adds, and whether missing mail is needed. */
data class Verdict(val needsTools: Double?, val add: List<String>, val needsMail: Boolean = false)

/** What a chat was given beyond its base set, oldest first, and what chose the newest of it. */
data class SensorPlan(val extra: Set<String>, val by: String = WINDOW, val needsMail: Boolean = false,
    /** What the chat carried before this message, which keeps its place in the block, see [planTools]. */
    val kept: Set<String> = extra) {
    companion object {
        const val WINDOW = "window size"; const val DECISION = "decision model"; const val WORDS = "words"; const val MODEL = "the chat model"
        val None = SensorPlan(emptySet())
    }
}

/**
 * Which tools a new message needs that its chat does not carry yet, asked of the decision model before the first round. It is
 * never part of the prompt, and what it adds is remembered per chat and only ever grows, so the tool block keeps the prefix
 * guarantee. Word rules answer only when the decision model does not. What both miss, the chat model gets itself with [MoreTools].
 * Questions follow the System One rules: one property each, a fixed code-side threshold, and an unanswered or low question
 * counts as "no".
 */
object Sensor {
    const val ADD_AT = 0.6
    /** Below this the message is read as plain chat and nothing is added. */
    const val NEEDS_AT = 0.1
    /** Each question costs time, so a long list is not asked about in full. [MoreTools] reaches the rest. */
    const val MAX_CANDIDATES = 24
    const val WAIT_MS = 3_000L
    const val MISSING_MAIL = "missing:mail"
    private const val MIN_CHARS = 4
    private val preferred = listOf("decision", "decision-small")

    /** The decision model to ask, or null when the gateway has none. Same pick every time. */
    fun model(models: List<RhModel>): String? {
        val d = models.filter { it.decision }
        return Jobs.fallback(d.map { it.id }.sorted(), preferred.firstOrNull { p -> d.any { it.id == p } })
    }

    /**
     * Tools worth a question: not already planned, capped, in the registry's fixed order. Past the cap each group takes its turn, one tool
     * at a time, so that a group late in the registry, such as a mailbox, is asked about too.
     */
    fun candidates(all: List<ToolDef>, planned: List<ToolDef>): List<ToolDef> {
        val rest = all.filter { t -> planned.none { it.name == t.name } }
        if (rest.size <= MAX_CANDIDATES) return rest
        val queues = rest.groupBy { it.group }.values.map { ArrayDeque(it) }
        val picked = HashSet<String>()
        while (picked.size < MAX_CANDIDATES) for (q in queues) if (picked.size < MAX_CANDIDATES) q.removeFirstOrNull()?.let { picked += it.name }
        return rest.filter { it.name in picked }
    }

    fun questions(candidates: List<ToolDef>, missingMail: Boolean = false): JsonObject = buildJsonObject {
        put("needs_tools", Decide.noul("Does answering this message require an action or fresh information that only a tool can provide? A greeting, an opinion, a rewrite or general knowledge needs no tool."))
        candidates.forEach { t ->
            put("tool:" + t.name, Decide.noul("Is the tool \"${t.name}\" needed to answer this message? The tool: ${t.description.take(160)}"))
        }
        if (missingMail) {
            put(MISSING_MAIL, Decide.noul("Does this message need the person's mail?"))
        }
    }

    /** Reads System One answers. A missing, malformed or low answer is "no": it only ever adds. */
    fun verdict(answers: JsonObject, candidates: List<ToolDef>, room: Int = candidates.size): Verdict {
        fun p(k: String) = ((answers[k] as? JsonObject)?.get("noul") as? JsonPrimitive)?.doubleOrNull
        val needs = p("needs_tools")
        if (needs != null && needs < NEEDS_AT) return Verdict(needs, emptyList(), needsMail = false)
        val mail = (p(MISSING_MAIL) ?: 0.0) >= ADD_AT
        return Verdict(needs, candidates.filter { (p("tool:" + it.name) ?: 0.0) >= ADD_AT }.map { it.name }.take(room), needsMail = mail)
    }

    /** One batched call. Null when it got no answer, for whatever reason: it never fails a turn. */
    suspend fun ask(s: Settings, model: String, userText: String, candidates: List<ToolDef>, missingMail: Boolean = false): Verdict? {
        val state = buildJsonObject { put("message", userText.take(1_500)) }
        val r = s.of(ModelJob.Decisions).let { Decide(it, model) }.scores(questions(candidates, missingMail), state, WAIT_MS, "interactive")
        return (r as? Scored.Of)?.let { verdict(it.answers, candidates) }
    }

    /** Per chat: which messages were already asked about, and every tool it was given beyond its base set, oldest first. */
    interface Memo {
        /** Null when nothing was ever saved for this chat. */
        fun extras(conv: String): Set<String>?
        fun seen(conv: String, hash: String): Boolean
        fun save(conv: String, hash: String, extras: Set<String>)
    }

    /** For a look at the plan that must not change it. */
    class ReadOnly(m: Memo) : Memo by m { override fun save(conv: String, hash: String, extras: Set<String>) {} }

    class PrefsMemo(ctx: Context) : Memo {
        private val sp = ctx.getSharedPreferences("sensor", Context.MODE_PRIVATE)
        override fun extras(conv: String) = sp.getString("x:$conv", null)?.split(',')?.filter { it.isNotBlank() }?.toSet()
        override fun seen(conv: String, hash: String) = hash in sp.getString("s:$conv", "").orEmpty().split(',')
        override fun save(conv: String, hash: String, extras: Set<String>) {
            val seen = (sp.getString("s:$conv", "").orEmpty().split(',').filter { it.isNotBlank() } + hash).takeLast(50)
            sp.edit().putString("x:$conv", extras.joinToString(",")).putString("s:$conv", seen.joinToString(",")).apply()
        }
        fun forget(conv: String) = sp.edit().remove("x:$conv").remove("s:$conv").apply()
    }

    /** A hash of the text, so the memo never stores message content. */
    fun hash(text: String) = Integer.toHexString(text.hashCode())

    /** The chat model asked for [names] itself. They stay for the chat. */
    fun keep(memo: Memo, conv: String, userTexts: List<String>, names: Collection<String>) =
        memo.save(conv, hash(userTexts.lastOrNull().orEmpty()), memo.extras(conv).orEmpty() + names)

    /**
     * What this chat carries beyond its base set. Asks at most once per user message and only about tools that are missing;
     * retries of a message reuse what was remembered. A chat that is [started] but has no notes is from before they were kept:
     * it had its tools by the words of its messages and keeps those. [given] is what the app adds without asking, such as the
     * tools of a mode. It takes its place in the order too, or a later tool could push it out.
     */
    suspend fun plan(
        memo: Memo, s: Settings, models: List<RhModel>, conv: String,
        all: List<ToolDef>, userTexts: List<String>, started: Boolean, b: Budget, given: Set<String> = emptySet(), decider: String? = model(models),
        askFn: suspend (String, String, List<ToolDef>) -> Verdict? = { m, t, c -> ask(s, m, t, c) },
    ): SensorPlan = planWithMail(memo, s, models, conv, all, userTexts, started, b, given, decider, askMissingMail = false) { m, t, c, _ -> askFn(m, t, c) }

    suspend fun planWithMail(
        memo: Memo, s: Settings, models: List<RhModel>, conv: String,
        all: List<ToolDef>, userTexts: List<String>, started: Boolean, b: Budget, given: Set<String> = emptySet(), decider: String? = model(models),
        askMissingMail: Boolean = false,
        askFn: suspend (String, String, List<ToolDef>, Boolean) -> Verdict? = { m, t, c, mail -> ask(s, m, t, c, mail) },
    ): SensorPlan {
        val known = (memo.extras(conv) ?: if (started) userTexts.dropLast(1).flatMapTo(LinkedHashSet()) { ruleHits(all, it) } else emptySet()) + given
        val text = userTexts.lastOrNull().orEmpty()
        val h = hash(text)
        if (memo.seen(conv, h)) return SensorPlan(known)
        val cands = candidates(all, planTools(all, b, known))
        var by = SensorPlan.WINDOW
        var needsMail = false
        val add = if ((cands.isEmpty() && !(askMissingMail && decider != null)) || text.trim().length < MIN_CHARS) emptyList() else {
            val v = decider?.let { askFn(it, text, cands, askMissingMail) }
            if (v != null) {
                needsMail = askMissingMail && v.needsMail
                v.add.also { by = SensorPlan.DECISION }
            } else if (cands.isNotEmpty()) {
                ruleHits(all, text).also { by = SensorPlan.WORDS }
            } else emptyList()
        }
        val next = known + withPartners(add)
        memo.save(conv, h, next)
        return SensorPlan(next, if (next.size > known.size) by else SensorPlan.WINDOW, needsMail = needsMail, kept = known)
    }
}
