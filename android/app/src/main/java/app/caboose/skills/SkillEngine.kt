package app.caboose.skills

import kotlinx.serialization.json.*
import java.util.concurrent.ConcurrentHashMap

/** What one chat has loaded since its last compaction. Compaction clears it, so a skill can load again once its text left the context. */
class SkillSession {
    /** The steps of a skill this chat has loaded, from the phone or from Nowledge Mem. A skill on the phone comes first, as in a load. */
    suspend fun content(repo: SkillRepo, name: String): SkillContent? = runCatching { repo.byName(name) }.getOrNull()?.content ?: mem[name]

    val loaded = HashMap<String, Int>()
    val useIds = HashMap<String, Long>()
    /** The skills loaded from Nowledge Mem, which are not in the repo. */
    val mem = HashMap<String, SkillContent>()
    var spent = 0
    /** The `summaryUpTo` this ledger was built for. */
    var upTo = -1L
    var draftsReply = 0
    var draftFailsReply = 0
    var draftsChat = 0
    val tracker = UseTracker()
    /** A test run: its loads are logged as TEST and never count toward a suggestion. */
    var test = false
}

object SkillSessions {
    private val all = ConcurrentHashMap<String, SkillSession>()
    fun of(chat: String): SkillSession = all.getOrPut(chat) { SkillSession() }
    fun forget(chat: String) { all.remove(chat) }

    private val loadHead = Regex("^\\[skill (\\S+) v(\\d+)(?: \\(was v\\d+\\))? \\S+, (\\d+) tokens\\]")

    /** The skill name and version a load result reports, or null for any other result. */
    fun parseLoad(result: String): Pair<String, Int>? = loadHead.find(result)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

    /**
     * Brings the ledger in line with the chat as stored. After a restart, or a compaction, it is rebuilt from the recorded tool results
     * of the messages still in the context, so what counts as loaded is what the model can still see. A file read is charged at the file cap, its true size not being recorded.
     * [again]: results were cut, so it is rebuilt although no summary was written.
     */
    fun sync(chat: String, upTo: Long, steps: List<Pair<String, String>>, b: SkillBudget, again: Boolean = false) {
        val s = of(chat)
        if (s.upTo == upTo && !again) return
        s.loaded.clear(); s.spent = 0; s.upTo = upTo
        for ((label, result) in steps) {
            if (label != "skill") continue
            val m = loadHead.find(result)
            if (m != null) { s.loaded[m.groupValues[1]] = m.groupValues[2].toInt(); s.spent += m.groupValues[3].toInt() }
            else if (result.startsWith("file: ")) s.spent += b.file
        }
    }
    fun beginReply(chat: String) { val s = of(chat); s.draftsReply = 0; s.draftFailsReply = 0 }
}

/** The `skill` tool. [tools] reports what the user's registry holds for a tool name; [readOnly] whether helpers may use it; [mem] reads a Nowledge Mem skill, or null. */
class SkillEngine(
    private val repo: SkillRepo,
    private val tools: (String) -> ToolState = { ToolState.Ok },
    private val readOnly: (String) -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
    private val mem: suspend (String) -> MemSkill? = { null },
) {

    suspend fun run(a: JsonObject, chat: String, window: Int, helper: Boolean): String {
        val op = a.str("op")
        val b = SkillBudget.forCtx(window)
        val ses = SkillSessions.of(chat)
        return when {
            op == "list" -> list(a.str("q"), helper, b)
            op == "load" -> load(a.str("name"), chat, ses, b, helper)
            op == "file" -> file(a.str("name"), a.str("file"), ses, b, helper)
            op == "draft" && !helper -> draft(a, ses)
            else -> "error: op must be list, load, file or draft."
        }
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty().trim()

    private fun helperOk(f: SkillFull) = f.content.allowedTools.all { readOnly(it) }

    private suspend fun visible(helper: Boolean): List<SkillFull> =
        repo.all().filter { it.row.enabled && it.row.trust != "UNREVIEWED" && (!helper || helperOk(it)) }

    private suspend fun list(q: String, helper: Boolean, b: SkillBudget): String {
        val pool = visible(helper)
        val entries = pool.map { SkillEntry(it.row.name, it.content.description, it.row.pinned, it.row.updatedAt) } + repo.mem()
        val qs = SkillText.tokens(q)
        val hits = if (qs.isEmpty()) entries.sortedWith(compareByDescending<SkillEntry> { it.pinned }.thenByDescending { it.updatedAt }.thenBy { it.name })
            else entries.map { it to SkillText.score(qs, it) }.filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<SkillEntry, Int>> { it.second }.thenByDescending { it.first.pinned }.thenByDescending { it.first.updatedAt }.thenBy { it.first.name }).map { it.first }
        return (listOf("skills: ${hits.size}") + hits.take(5).map { "${it.name}: ${SkillText.trigger(it.description)}" }).joinToString("\n")
    }

    fun needs(c: SkillContent): String = c.allowedTools.mapNotNull { n ->
        when (tools(n)) { ToolState.Off -> "$n (off)"; ToolState.Missing -> "$n (not installed)"; ToolState.Ok -> null }
    }.joinToString(", ")

    private suspend fun load(name: String, chat: String, ses: SkillSession, b: SkillBudget, helper: Boolean): String {
        val f = repo.byName(name)
        if (f == null && repo.mem().any { it.name == name }) return loadMem(name, ses, b, helper)
        if (f == null) {
            val near = repo.pool().map { it to SkillText.score(SkillText.tokens(name), it) }.filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<SkillEntry, Int>> { it.second }.thenBy { it.first.name }).take(2).map { it.first.name }
            return "error: no skill named $name." + if (near.isEmpty()) "" else " Closest: ${near.joinToString(", ")}."
        }
        if (!f.row.enabled || f.row.trust == "UNREVIEWED") return "error: skill $name is off."
        if (helper && !helperOk(f)) return "error: skill $name needs a tool helpers cannot use."
        val was = ses.loaded[name]
        if (was == f.row.head) return "already loaded: $name v$was"
        val (text, tokens) = SkillText.envelope(name, f.row.head, was, if (f.row.source == "LOCAL") "mine" else "imported", f.content.body, needs(f.content), f.content.files.map { it.path }, b)
        if (ses.spent + tokens > b.perChat) return "error: skill budget used. Work with what is loaded."
        ses.spent += tokens; ses.loaded[name] = f.row.head
        runCatching { repo.logUse(f.row.id, f.row.head, chat, if (ses.test) "TEST" else if (helper) "HELPER" else "CHAT", b.tier, tokens, now()) }.getOrNull()?.let { ses.useIds[name] = it; ses.tracker.onLoad(it) }
        return text
    }

    /** Nothing is logged: a Mem skill has no history or suggestions here. */
    private suspend fun loadMem(name: String, ses: SkillSession, b: SkillBudget, helper: Boolean): String {
        val was = ses.loaded[name]
        val m = mem(name) ?: return if (was != null) "already loaded: $name v$was" else "error: skill $name is off."
        if (helper && !m.content.allowedTools.all { readOnly(it) }) return "error: skill $name needs a tool helpers cannot use."
        if (was == m.version) return "already loaded: $name v$was"
        val (text, tokens) = SkillText.envelope(name, m.version, was, "mem", m.content.body, needs(m.content), emptyList(), b)
        if (ses.spent + tokens > b.perChat) return "error: skill budget used. Work with what is loaded."
        ses.spent += tokens; ses.loaded[name] = m.version; ses.mem[name] = m.content
        return text
    }

    private suspend fun file(name: String, path: String, ses: SkillSession, b: SkillBudget, helper: Boolean): String {
        val f = repo.byName(name) ?: return if (repo.mem().any { it.name == name }) "error: no file $path in $name. Files: none." else "error: no skill named $name."
        if (!f.row.enabled || f.row.trust == "UNREVIEWED") return "error: skill $name is off."
        if (helper && !helperOk(f)) return "error: skill $name needs a tool helpers cannot use."
        val file = f.content.files.firstOrNull { it.path == path }
            ?: return "error: no file $path in $name. Files: ${f.content.files.joinToString(", ") { it.path }.ifEmpty { "none" }}."
        val shown = SkillText.cap(file.text, b.file)
        val t = SkillText.tokensOf(shown)
        if (ses.spent + t > b.perChat) return "error: skill budget used. Work with what is loaded."
        ses.spent += t
        ses.useIds[name]?.let { id -> runCatching { repo.updateUse(id) { it.copy(files = it.files + 1) } } }
        return "file: $path\n$shown"
    }

    private suspend fun draft(a: JsonObject, ses: SkillSession): String {
        if (ses.draftsReply >= SkillLimits.DRAFTS_REPLY) return "error: one draft per reply."
        if (ses.draftsChat >= SkillLimits.DRAFTS_CHAT) return "error: three drafts in this chat. Wait for the user."
        fun fail(msg: String): String { ses.draftFailsReply++; return if (ses.draftFailsReply > 1) "error: draft not shown." else "error: ${msg.take(150)}" }
        val name = a.str("name"); val desc = a.str("description"); val body = a["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (!SkillRules.nameOk(name)) return fail("name: ${SkillRules.nameError()}")
        val existing = repo.byName(name)
        val base = existing?.content ?: SkillContent(name, desc, body)
        val c = base.copy(description = desc, body = body)
        val (err, _) = SkillRules.check(SkillRules.sanitize(c), tools)
        err.firstOrNull()?.let { return fail(if (it.message.startsWith(it.field)) it.message else "${it.field}: ${it.message}") }
        if (existing != null) repo.propose(existing.row.id, existing.row.head, Proposal(desc, body, a.str("why").take(SkillLimits.WHY)), now())
        ses.draftsReply++; ses.draftsChat++
        return "draft shown. Wait for the user."
    }
}

/** The frozen tool text and schema. One copy in every chat: a change here is a change to every cached prefix. */
object SkillTool {
    const val NAME = "skill"
    const val DESCRIPTION = "Reusable procedures. op=list q=words finds skills; op=load name=X returns its steps, follow them; op=file name=X file=P reads a bundled file; op=draft proposes a new or changed skill with name, description, body, why. The user reviews every draft. A skill never grants tool access."
    const val HELPER_DESCRIPTION = "Reusable procedures. op=list q=words finds skills; op=load name=X returns its steps; op=file name=X file=P reads a bundled file. Read only."

    fun schema(helper: Boolean): JsonObject = buildJsonObject {
        put("type", "object")
        put("required", JsonArray(listOf(JsonPrimitive("op"))))
        put("properties", buildJsonObject {
            put("op", buildJsonObject { put("type", "string"); put("enum", JsonArray((if (helper) listOf("list", "load", "file") else listOf("list", "load", "file", "draft")).map { JsonPrimitive(it) })) })
            listOf("name", "q", "file", "description", "body", "why").filter { !helper || it in setOf("name", "q", "file") }.forEach { put(it, buildJsonObject { put("type", "string") }) }
        })
    }
}
