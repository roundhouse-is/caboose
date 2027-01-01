package app.caboose.agent

import android.content.Context
import app.caboose.data.ModelJob
import app.caboose.data.Settings
import app.caboose.folders.FolderMeant
import app.caboose.net.Decide
import app.caboose.net.RhModel
import app.caboose.net.Scored
import kotlinx.serialization.json.*

/** What the sensor decided for one message: P(tools needed at all), the tools it adds, and whether missing mail is needed. */
data class Verdict(val needsTools: Double?, val add: List<String>, val needsMail: Boolean = false, val places: Boolean = false, val health: Boolean = false,
    /** Whether the user asks for their own notes about somebody. Null when it was not asked or not answered. */
    val noted: Boolean? = null,
    /** Which folders the message is about, see [FolderMeant]. */
    val folders: Map<Long, FolderMeant.Said> = emptyMap(),
    /** Connected services the message names, as the decision model answered. */
    val named: Set<String> = emptySet())

/** What a chat was given beyond its base set, oldest first, and what chose the newest of it. */
data class SensorPlan(val extra: Set<String>, val by: String = WINDOW, val needsMail: Boolean = false,
    /** The answer could suggest places to go to, so the list of those not for the person rides in the tail, see [app.caboose.notforme.NotForMe.tail]. */
    val places: Boolean = false,
    /** The message is about the user's own health, so the card of that folder rides in the tail. */
    val health: Boolean = false,
    /** The user asks for their own notes about somebody, see [app.caboose.folders.PrivateNotes.elsewhere]. Null when nobody could say. */
    val noted: Boolean? = null,
    /** Which folders the message is about, see [FolderMeant]. */
    val folders: Map<Long, FolderMeant.Said> = emptyMap(),
    /** What the chat carried before this message, which keeps its place in the block, see [planTools]. */
    val kept: Set<String> = extra,
    /** Tools the decision model picked for this message, protected when room is made at the next turn. */
    val picked: List<String> = emptyList(),
    /** Tools asked for or called in any turn, never dropped to make room. */
    val marked: Set<String> = emptySet(),
    /** Tools refused last turn in a large window, tried once at the start of this turn. */
    val pending: List<String> = emptyList()) {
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
    /**
     * A yes needs p 0.8 (confidence 0.6). Replayed from recorded answers, it kept every needed tool at 8k and 32k and cut the others
     * by half or more; the 8k 99% cutoff of 0.875 lost 3 of 46 needed picks, see "Option 3 and the decision model" in small-windows.md.
     */
    const val ADD_AT = 0.8
    /** Below this the message is read as plain chat and nothing is added. */
    const val NEEDS_AT = 0.1
    const val WAIT_MS = 3_000L
    const val MISSING_MAIL = "missing:mail"
    const val PLACES = "places"
    const val HEALTH = "own_health"
    /** Small decision models say yes to [HEALTH] for anybody's health. The card then gave the allergies of the user to a friend, so it comes only when [HEALTH] is likelier than this, or in a close mixed first-person message. */
    const val HEALTH_OTHER = "other_health"
    /** Lower than for a tool: a card too many costs little, one that is missing may leave out an allergy. No near miss of the tried ones came above 0.4. */
    const val HEALTH_AT = 0.6
    /** On a mixed first-person message (such as "Ada and I are both allergic"), other_health may tie or slightly exceed own_health. */
    const val HEALTH_MIXED_SLACK = 0.15
    private val allCapsUs = Regex("""(?<![\p{L}])US(?![\p{L}])""")
    private val firstPerson = Regex("""(?<![\p{L}])(?:i|me|myself|we|us|ourselves|ich|mir|mich|wir|uns|je|moi|nous|yo|mí|nosotros|nosotras|io|noi|ik|mij|wij|eu|mim|nós)(?![\p{L}])""", RegexOption.IGNORE_CASE)
    internal fun hasFirstPerson(text: String) = firstPerson.containsMatchIn(allCapsUs.replace(text, ""))
    /** Whether the decision model scores mean the user's own health card should ride in the tail for [text]. */
    fun wantsHealth(own: Double, other: Double, text: String = ""): Boolean =
        own >= HEALTH_AT && (own > other || other <= own + HEALTH_MIXED_SLACK + 1e-9 && hasFirstPerson(text))
    const val NOTED = "own_notes"
    /** Of the tried ones no question for a fact came above 0.42 and no question for notes below 0.83. */
    const val NOTED_AT = 0.6
    /** What a chat that starts with no tools gets for a message without a decision. None of them changes anything. */
    val undecided = listOf("web_search", WebPages.NAME, "memory_search")
    private const val MIN_CHARS = 4
    private val preferred = listOf("decision", "decision-small")

    /** The decision model to ask, or null when the gateway has none. Same pick every time. */
    fun model(models: List<RhModel>): String? {
        val d = models.filter { it.decision }
        return Jobs.fallback(d.map { it.id }.sorted(), preferred.firstOrNull { p -> d.any { it.id == p } })
    }

    /** Tools worth a question: every offered tool that is not already planned, in the registry's fixed order. One batched request asks them all. */
    fun candidates(all: List<ToolDef>, planned: List<ToolDef>): List<ToolDef> = all.filter { t -> planned.none { it.name == t.name } }

    /** Connected services among the candidates, in registry order, to ask whether the message names one. */
    fun services(candidates: List<ToolDef>): List<String> = candidates.filter(::connectedService).map { it.group }.distinct()

    fun questions(candidates: List<ToolDef>, missingMail: Boolean = false, places: Boolean = false, health: Boolean = false, noted: Boolean = false, folders: List<FolderMeant.Ask> = emptyList()): JsonObject = buildJsonObject {
        put("needs_tools", Decide.noul("Does answering this message require an action or fresh information that only a tool can provide? A greeting, an opinion, a rewrite or general knowledge needs no tool."))
        candidates.forEach { t ->
            put("tool:" + t.name, Decide.noul("Is the tool \"${t.name}\" needed to answer this message? The tool: ${t.description.take(160)}"))
        }
        services(candidates).forEach { g ->
            put("service:$g", Decide.noul("Does the message name or ask to use the service \"$g\"?"))
        }
        if (missingMail) {
            put(MISSING_MAIL, Decide.noul("Does this message need the person's mail?"))
        }
        if (health) put(HEALTH, Decide.noul("Is the writer asking whether they themselves can have, eat, drink or take a certain food, drink or medicine, or asking about their own medicines, allergies, diagnoses, symptoms or doctor's appointments? Asking whether a place allows eating or drinking does not count."))
        if (health) put(HEALTH_OTHER, Decide.noul("Is it another person, and not the writer, who would eat, drink or take what this message is about, or whose health it is about?"))
        if (noted) put(NOTED, Decide.noul("Does the writer ask what they themselves noted, wrote down or saved about somebody, or for their notes or private notes?"))
        if (places) {
            put(PLACES, Decide.noul("Could the answer to this message suggest places, businesses or people to go to, such as doctors, shops, restaurants or services?"))
        }
        FolderMeant.questions(folders).forEach { (k, q) -> put(k, q) }
    }

    /** Reads System One answers. A missing, malformed or low answer is "no": it only ever adds. */
    fun verdict(answers: JsonObject, candidates: List<ToolDef>, room: Int = candidates.size, all: List<ToolDef> = candidates, folders: List<FolderMeant.Ask> = emptyList(), text: String = ""): Verdict {
        fun p(k: String) = ((answers[k] as? JsonObject)?.get("noul") as? JsonPrimitive)?.doubleOrNull
        val needs = p("needs_tools")
        val places = (p(PLACES) ?: 0.0) >= ADD_AT; val health = wantsHealth(p(HEALTH) ?: 0.0, p(HEALTH_OTHER) ?: 0.0, text)
        val noted = p(NOTED)?.let { it >= NOTED_AT }; val meant = FolderMeant.said(answers, folders)
        if (needs != null && needs < NEEDS_AT) return Verdict(needs, emptyList(), needsMail = false, places = places, health = health, noted = noted, folders = meant)
        val mail = (p(MISSING_MAIL) ?: 0.0) >= ADD_AT
        val named = services(candidates).filter { (p("service:$it") ?: 0.0) >= ADD_AT }.toSet()
        fun score(t: ToolDef) = p("tool:" + t.name) ?: 0.0
        val picked = candidates.filter { score(it) >= ADD_AT }
        val namedPicked = picked.filter { it.group in named }
        val other = picked.filter { it.group !in named }
        fun ranked(l: List<ToolDef>) = l.sortedByDescending(::score)
        val rest = candidates.filter { it.group in named && it.name !in picked.map { t -> t.name } && all.count { c -> c.group == it.group } in 1..2 }
        val offered = ranked(namedPicked) + ranked(other) + ranked(rest)
        return Verdict(needs, offered.map { it.name }.take(room), needsMail = mail, places = places, health = health, noted = noted, folders = meant, named = named)
    }

    /** One batched call. Null when it got no answer, for whatever reason: it never fails a turn. */
    suspend fun ask(s: Settings, model: String, userText: String, candidates: List<ToolDef>, missingMail: Boolean = false, places: Boolean = false, all: List<ToolDef> = candidates, health: Boolean = false, noted: Boolean = false, folders: List<FolderMeant.Ask> = emptyList()): Verdict? {
        val state = buildJsonObject { put("message", userText.take(FolderMeant.READS)) }
        val r = s.of(ModelJob.Decisions).let { Decide(it, model) }.scores(questions(candidates, missingMail, places, health, noted, folders), state, WAIT_MS, "interactive")
        return (r as? Scored.Of)?.let { verdict(it.answers, candidates, all = all, folders = folders, text = userText) }
    }

    /** Per chat: which messages were already asked about, every tool it was given beyond its base set oldest first, its marks and pending tools. */
    interface Memo {
        /** Null when nothing was ever saved for this chat. */
        fun extras(conv: String): Set<String>?
        fun seen(conv: String, hash: String): Boolean
        fun save(conv: String, hash: String, extras: Set<String>)
        /** Tools asked for or called in any turn, which making room never drops. */
        fun marks(conv: String): Set<String> = emptySet()
        fun saveMarks(conv: String, marks: Set<String>) {}
        /** Tools refused last turn in a large window, tried once at the start of this turn. */
        fun pending(conv: String): List<String> = emptyList()
        fun savePending(conv: String, pending: Collection<String>) {}
        /** Tools the decision model picked for this message, kept so a retry protects them. */
        fun picks(conv: String, hash: String): List<String> = emptyList()
        fun savePicks(conv: String, hash: String, picks: Collection<String>) {}
        /** Whether this message is about the user's own health, as the decision model said, for a retry. Null when it did not say. */
        fun health(conv: String, hash: String): Boolean? = null
        fun saveHealth(conv: String, hash: String, health: Boolean) {}
        /** The same for [NOTED]. */
        fun noted(conv: String, hash: String): Boolean? = null
        fun saveNoted(conv: String, hash: String, noted: Boolean) {}
        /** The same for the folders that a message names. */
        fun folders(conv: String, hash: String): Map<Long, FolderMeant.Said> = emptyMap()
        fun saveFolders(conv: String, hash: String, said: Map<Long, FolderMeant.Said>) {}
        fun saveState(conv: String, hash: String, extras: Collection<String>, marked: Set<String>, pending: Collection<String>) {
            save(conv, hash, LinkedHashSet(extras))
            saveMarks(conv, marked)
            savePending(conv, pending)
        }
    }

    /** For a look at the plan that must not change it. */
    class ReadOnly(m: Memo) : Memo by m {
        override fun save(conv: String, hash: String, extras: Set<String>) {}
        override fun saveMarks(conv: String, marks: Set<String>) {}
        override fun savePending(conv: String, pending: Collection<String>) {}
        override fun savePicks(conv: String, hash: String, picks: Collection<String>) {}
        override fun saveHealth(conv: String, hash: String, health: Boolean) {}
        override fun saveNoted(conv: String, hash: String, noted: Boolean) {}
        override fun saveFolders(conv: String, hash: String, said: Map<Long, FolderMeant.Said>) {}
        override fun saveState(conv: String, hash: String, extras: Collection<String>, marked: Set<String>, pending: Collection<String>) {}
    }

    class PrefsMemo(ctx: Context) : Memo {
        private val sp = ctx.getSharedPreferences("sensor", Context.MODE_PRIVATE)
        private fun words(key: String, conv: String) = sp.getString("$key:$conv", null)?.split(',')?.filter { it.isNotBlank() }.orEmpty()
        override fun extras(conv: String) = if (sp.contains("x:$conv")) words("x", conv).toSet() else null
        override fun seen(conv: String, hash: String) = hash in sp.getString("s:$conv", "").orEmpty().split(',')
        override fun marks(conv: String) = words("m", conv).toSet()
        override fun pending(conv: String) = words("p", conv)
        override fun picks(conv: String, hash: String): List<String> {
            val raw = sp.getString("k:$conv", null) ?: return emptyList()
            val (h, rest) = raw.split('|', limit = 2).let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
            return if (h == hash) rest.split(',').filter { it.isNotBlank() } else emptyList()
        }
        override fun savePicks(conv: String, hash: String, picks: Collection<String>) =
            sp.edit().putString("k:$conv", "$hash|${picks.joinToString(",")}").apply()
        private fun said(key: String, conv: String, hash: String) = sp.getString("$key:$conv", null)?.split('|')?.takeIf { it.size == 2 && it[0] == hash }?.let { it[1] == "1" }
        private fun say(key: String, conv: String, hash: String, yes: Boolean) = sp.edit().putString("$key:$conv", "$hash|${if (yes) 1 else 0}").apply()
        override fun health(conv: String, hash: String) = said("h", conv, hash)
        override fun saveHealth(conv: String, hash: String, health: Boolean) = say("h", conv, hash, health)
        override fun noted(conv: String, hash: String) = said("n", conv, hash)
        override fun saveNoted(conv: String, hash: String, noted: Boolean) = say("n", conv, hash, noted)
        // Of the last messages and not only the newest: the same question may come again later in the chat, and it is not asked about twice.
        private fun kept(conv: String) = sp.getString("f:$conv", null)?.split(' ').orEmpty()
        override fun folders(conv: String, hash: String) = kept(conv).lastOrNull { it.startsWith("$hash|") }?.substringAfter('|')?.split(',').orEmpty().mapNotNull { x ->
            fun said(c: Char) = when (c) { '1' -> true; '0' -> false; else -> null }
            x.split(':').takeIf { it.size == 2 && it[1].length == 2 }?.let { (id, s) -> id.toLongOrNull()?.let { it to FolderMeant.Said(said(s[0]), said(s[1])) } }
        }.toMap()
        override fun saveFolders(conv: String, hash: String, said: Map<Long, FolderMeant.Said>) {
            fun mark(b: Boolean?) = when (b) { true -> '1'; false -> '0'; null -> '-' }
            val now = "$hash|" + said.entries.joinToString(",") { (id, s) -> "$id:${mark(s.about)}${mark(s.news)}" }
            sp.edit().putString("f:$conv", (kept(conv).filterNot { it.startsWith("$hash|") } + now).takeLast(50).joinToString(" ")).apply()
        }
        override fun save(conv: String, hash: String, extras: Set<String>) {
            val seen = (sp.getString("s:$conv", "").orEmpty().split(',').filter { it.isNotBlank() } + hash).takeLast(50)
            sp.edit().putString("x:$conv", extras.joinToString(",")).putString("s:$conv", seen.joinToString(",")).apply()
        }
        override fun saveMarks(conv: String, marks: Set<String>) { sp.edit().putString("m:$conv", marks.joinToString(",")).apply() }
        override fun savePending(conv: String, pending: Collection<String>) { sp.edit().putString("p:$conv", pending.joinToString(",")).apply() }
        override fun saveState(conv: String, hash: String, extras: Collection<String>, marked: Set<String>, pending: Collection<String>) {
            val seen = (sp.getString("s:$conv", "").orEmpty().split(',').filter { it.isNotBlank() } + hash).takeLast(50)
            sp.edit().putString("x:$conv", extras.joinToString(",")).putString("s:$conv", seen.joinToString(","))
                .putString("m:$conv", marked.joinToString(",")).putString("p:$conv", pending.joinToString(",")).apply()
        }
        fun forget(conv: String) = sp.edit().remove("x:$conv").remove("s:$conv").remove("m:$conv").remove("p:$conv").remove("k:$conv").remove("h:$conv").remove("n:$conv").remove("f:$conv").apply()
    }

    /** A hash of the text, so the memo never stores message content. */
    fun hash(text: String) = Integer.toHexString(text.hashCode())

    /** Saves what the chat carries after a turn: the saved order, the tools asked or called, and the pending tools. */
    fun keep(memo: Memo, conv: String, userTexts: List<String>, names: Collection<String>, marked: Set<String> = emptySet(), pending: Collection<String> = emptyList()) =
        memo.saveState(conv, hash(userTexts.lastOrNull().orEmpty()), LinkedHashSet(names), marked, pending)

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
        gated: Boolean = false,
        /** Asks too whether the answer could suggest places: only when the person has said some are not for them. */
        askPlaces: Boolean = false,
        /** Asks too whether the message is about the user's own health: only when a folder has it. */
        askHealth: Boolean = false,
        /** Asks too whether the user wants their own notes: only when the message is about Your people. */
        askNoted: Boolean = false,
        /** Asks too whether these folders are meant, and whether a mail of today matters to the message. */
        folders: List<FolderMeant.Ask> = emptyList(),
        /** False where nobody may wait for it: the tools are not asked about, unless the chat has none without it. The few questions above stay. */
        askTools: Boolean = true,
        askFn: suspend (String, String, List<ToolDef>, Boolean) -> Verdict? = { m, t, c, mail -> ask(s, m, t, c, mail, askPlaces, all, askHealth, askNoted, folders) },
    ): SensorPlan {
        val planBudget = if (gated) b.copy(emptyBase = true) else b
        val saved = memo.extras(conv)
        val known = LinkedHashSet((saved ?: if (started) userTexts.dropLast(1).flatMapTo(LinkedHashSet()) { ruleHits(all, it) } else emptySet()) + GaveWay.stay(given, saved.orEmpty()))
        // A small connected service in the base is saved too, so it keeps its place when the window shrinks if it still fits.
        for (t in baseTools(all, planBudget)) if (!builtIn(t) && connectedService(t)) known += t.name
        val marked = memo.marks(conv)
        val pending = memo.pending(conv)
        val text = userTexts.lastOrNull().orEmpty()
        val h = hash(text)
        if (memo.seen(conv, h)) return SensorPlan(known, kept = known, picked = memo.picks(conv, h), marked = marked, pending = pending, health = askHealth && (memo.health(conv, h) ?: app.caboose.folders.HealthFacts.asked(text)), noted = if (askNoted) memo.noted(conv, h) else null, folders = if (folders.isEmpty()) emptyMap() else memo.folders(conv, h))
        val cands = if (askTools || gated) candidates(all, planTools(all, planBudget, known)) else emptyList()
        var by = SensorPlan.WINDOW
        var needsMail = false
        var places = false
        var health = askHealth && app.caboose.folders.HealthFacts.asked(text)
        var noted: Boolean? = null
        var meant = emptyMap<Long, FolderMeant.Said>()
        val worthAsking = if (gated) text.isNotBlank() else text.trim().length >= MIN_CHARS
        val add = if ((cands.isEmpty() && !((askMissingMail || askPlaces || askHealth || askNoted || folders.isNotEmpty()) && decider != null)) || !worthAsking) emptyList() else {
            val v = decider?.let { askFn(it, text, cands, askMissingMail) }
            if (v != null) {
                needsMail = askMissingMail && v.needsMail
                places = askPlaces && v.places
                health = askHealth && v.health
                if (askHealth) memo.saveHealth(conv, h, v.health)
                if (askNoted) noted = v.noted?.also { memo.saveNoted(conv, h, it) }
                if (folders.isNotEmpty()) meant = v.folders.also { memo.saveFolders(conv, h, it) }
                // Order by decision-model score: a named service's picked tools, then other picks, then the rest of a small named service.
                v.add.also { by = SensorPlan.DECISION }
            } else if (cands.isNotEmpty()) {
                val hits = ruleHits(all, text)
                if (hits.isNotEmpty()) by = SensorPlan.WORDS
                // A chat that starts with no tools has nothing else to look things up with.
                if (gated) hits + undecided.filter { n -> cands.any { it.name == n } } else hits
            } else emptyList()
        }
        val pickedNow = withPartners(add).filter { it !in known }
        val next = known + pickedNow
        memo.saveState(conv, h, next, marked, pending)
        memo.savePicks(conv, h, pickedNow)
        return SensorPlan(next, if (next.size > known.size) by else SensorPlan.WINDOW, needsMail = needsMail, places = places, health = health, noted = noted, folders = meant, kept = known, picked = pickedNow.toList(), marked = marked, pending = pending)
    }
}
