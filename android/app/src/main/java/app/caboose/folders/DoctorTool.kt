package app.caboose.folders

import android.content.Context
import app.caboose.agent.Caps
import app.caboose.agent.ContextEngine
import app.caboose.agent.Catalog
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolLevels
import app.caboose.data.Prefs
import app.caboose.place.Position
import app.caboose.place.Spot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** Round 2e.3: the doctors tool in a chat. Fixed text, a plan card the person starts, then the same research as Find a doctor. */
object DoctorTool {
    const val NAME = "doctors"
    const val KIND = "doctors"
    const val KIND_ARG = "A kind of doctor the user named in words, like dermatologist. Never a complaint or symptom."
    const val PLACE_ARG = "A town or postcode the user gave, or here."
    const val LANGUAGES_ARG = "Languages the user named, with commas between them. Optional."

    private val schema = buildJsonObject {
        fun s(desc: String) = buildJsonObject { put("type", "string"); put("description", desc) }
        put("type", "object")
        put("properties", buildJsonObject {
            put("kind", s(KIND_ARG))
            put("place", s(PLACE_ARG))
            put("languages", s(LANGUAGES_ARG))
        })
        put("required", JsonArray(listOf(JsonPrimitive("kind"))))
    }

    val def = ToolDef(NAME, "Find a doctor", HealthWords.DOCTORS_TOOL, schema, "read", "auto", "Built in") { a, env -> run(a, env) }

    /** Joins only with a health folder and web search, and stays once the chat carried it. */
    fun available(hasHealthFolder: Boolean, hasWebSearch: Boolean, carried: Boolean): Boolean =
        carried || (hasHealthFolder && hasWebSearch)

    fun checkKind(kind: String): String? = if (kind.trim().isEmpty()) HealthWords.DOCTOR_TOOL_REFUSAL else null

    fun planSummary(region: String, insurance: String, languages: List<String>): String {
        val reg = region.trim().uppercase()
        val ins = when (insurance.trim().lowercase()) {
            "public" -> "Public insurance"
            "nhs" -> "NHS"
            "private" -> "Private insurance"
            "self_pay" -> "Self-pay"
            else -> if (reg == "DE") "Public insurance" else if (reg == "GB" || reg == "UK") "NHS" else ""
        }
        val langs = languages.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
        return listOf(langs, ins, "Within 10 km").filter { it.isNotEmpty() }.joinToString(". ") + "."
    }

    @Serializable
    data class ChatState(
        val kind: String = "",
        val place: String = "",
        val languages: List<String> = emptyList(),
        val region: String = "DE",
        val insurance: String = "",
        val custom: String = "",
        /** plan | running | done | no_results | failed */
        val status: String = PLAN,
        val line: String = "",
        val cards: List<DoctorFind.CandidateInfo> = emptyList(),
        val message: String = "",
    ) {
        companion object {
            const val PLAN = "plan"
            const val RUNNING = "running"
            const val DONE = "done"
            const val NO_RESULTS = "no_results"
            const val FAILED = "failed"
        }
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    fun encode(s: ChatState): String = json.encodeToString(s)
    fun decode(raw: String): ChatState = runCatching { json.decodeFromString<ChatState>(raw) }.getOrNull() ?: ChatState()

    private data class Decision(val start: Boolean, val spec: DoctorDesk.Spec? = null, val origin: Spot? = null)
    private val waiting = ConcurrentHashMap<Long, kotlinx.coroutines.CompletableDeferred<Decision>>()
    private val searches = ConcurrentHashMap<Long, Job>()
    private val stopped = ConcurrentHashMap.newKeySet<Long>()

    /** The person tapped Stop on the running card of [msgId]. */
    fun stop(msgId: Long) {
        stopped += msgId
        searches.remove(msgId)?.cancel()
        waiting.remove(msgId)?.complete(Decision(false))
    }

    fun searchOn(ctx: Context): Boolean {
        val s = Prefs.get(ctx).value
        return Caps.of(Catalog.models, s).tools && ToolLevels.level(s, "web_search") != "off"
    }

    suspend fun healthFolders(ctx: Context): List<Folder> =
        FolderDesk.dao(ctx).keptOnce().filter { it.kind == Folder.HEALTH }.sortedBy { if (it.name == HealthWords.TITLE) 0 else 1 }

    suspend fun eligible(ctx: Context): Boolean =
        healthFolders(ctx).isNotEmpty() && searchOn(ctx)

    suspend fun given(ctx: Context, usable: List<ToolDef>): Set<String> =
        if (usable.any { it.name == NAME } && healthFolders(ctx).isNotEmpty()) setOf(NAME) else emptySet()

    private suspend fun run(a: JsonObject, env: ToolEnv): String {
        fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val kind = s("kind")
        val refusal = checkKind(kind)
        if (refusal != null) return refusal
        val placeIn = s("place").ifBlank { "here" }
        val languages = s("languages").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val region = HealthOrders.region()
        val folders = healthFolders(env.ctx)
        val insurance = folders.firstNotNullOfOrNull { f ->
            FolderDesk.dao(env.ctx).let { d -> FolderPapers.counted(d.mailsOnce(f.id), d.entriesOnce(f.id)) }.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
                ?.let { HealthOrders.parsePractice(it).insurance.trim().takeIf { v -> v.isNotEmpty() } }
        }.orEmpty()
        val state = ChatState(kind = kind, place = placeIn, languages = languages, region = region, insurance = insurance)
        val dao = env.db.dao()
        val now = System.currentTimeMillis()
        val id = dao.insert(app.caboose.data.Message(
            conversationId = env.chat, role = "system", content = encode(state), createdAt = now, kind = KIND,
        ))
        val decision = kotlinx.coroutines.CompletableDeferred<Decision>()
        waiting[id] = decision
        try {
            val got = decision.await()
            if (!got.start || got.spec == null) {
                val msg = dao.message(id)
                if (msg != null) dao.update(msg.copy(content = encode(state.copy(status = ChatState.FAILED, message = ""))))
                return ""
            }
            val msg = dao.message(id)
            val running = state.copy(status = ChatState.RUNNING, line = "${HealthWords.FINDING_DOCTORS}...", insurance = got.spec.insurance, region = got.spec.region)
            if (msg != null) dao.update(msg.copy(content = encode(running)))
            val search = ContextEngine.scope.async(Dispatchers.IO) { DoctorDesk.search(env.ctx, got.spec, got.origin) }
            searches[id] = search
            val out = try {
                search.await()
            } catch (e: CancellationException) {
                if (stopped.remove(id) == null) throw e
                val last = dao.message(id)
                if (last != null) dao.update(last.copy(content = encode(running.copy(status = ChatState.FAILED, line = "", message = HealthWords.SEARCH_STOPPED))))
                return ""
            } finally {
                searches.remove(id)
            }
            if (stopped.remove(id) != null) {
                val last = dao.message(id)
                if (last != null) dao.update(last.copy(content = encode(running.copy(status = ChatState.FAILED, line = "", message = HealthWords.SEARCH_STOPPED))))
                return ""
            }
            val finished = running.copy(
                status = when {
                    out.fault.isNotBlank() -> ChatState.FAILED
                    out.cards.isEmpty() -> ChatState.NO_RESULTS
                    else -> ChatState.DONE
                },
                line = "",
                cards = out.cards,
                message = if (out.fault.isNotBlank()) out.fault else out.noResults,
            )
            val last = dao.message(id)
            if (last != null) dao.update(last.copy(content = encode(finished)))
            return HealthWords.doctorToolAnswer(finished.cards.size, kind, placeIn)
        } catch (e: CancellationException) {
            waiting.remove(id)
            val msg = runCatching { kotlinx.coroutines.runBlocking { dao.message(id) } }.getOrNull()
            if (msg != null) runCatching { kotlinx.coroutines.runBlocking { dao.update(msg.copy(content = encode(state.copy(status = ChatState.FAILED)))) } }
            throw e
        } finally {
            waiting.remove(id)
        }
    }

    /** The person tapped Start on the plan card of message [msgId]. */
    fun start(ctx: Context, msgId: Long) {
        val d = waiting.remove(msgId) ?: return
        ContextEngine.scope.launch(Dispatchers.IO) {
            val dao = FolderDesk.dao(ctx)
            val msg = app.caboose.data.AppDb.get(ctx).dao().message(msgId) ?: return@launch
            val state = decode(msg.content)
            val folders = healthFolders(ctx)
            val folder = folders.firstOrNull()
            val region = state.region.ifBlank { HealthOrders.region() }
            var insurance = state.insurance.trim()
            if (insurance.isBlank()) {
                insurance = folders.firstNotNullOfOrNull { f ->
                    FolderDesk.dao(ctx).let { d -> FolderPapers.counted(d.mailsOnce(f.id), d.entriesOnce(f.id)) }.firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone }
                        ?.let { HealthOrders.parsePractice(it).insurance.trim().takeIf { v -> v.isNotEmpty() } }
                }.orEmpty()
            }
            if (insurance.isBlank()) insurance = if (region.equals("DE", true)) "public" else if (region.equals("GB", true)) "nhs" else ""
            val prefs = Prefs.get(ctx).value
            val appLanguage = app.caboose.data.PersonLanguage.name(prefs.language)
            val regionLang = if (region.equals("DE", true)) "German" else "English"
            val langs = state.languages.ifEmpty { listOf(appLanguage, regionLang).filter { it.isNotBlank() }.distinct() }
            val rawKind = state.kind.trim()
            val key = HealthWords.referralKindKey(rawKind)
            val kindKey = if (key == "other") "other" else key
            val custom = if (kindKey == "other") rawKind else ""
            val nearHere = state.place.trim().lowercase() in setOf("", "here", "near here", "near me", "nearby")
            val town = if (nearHere) "" else state.place.trim()
            val spec = DoctorDesk.Spec(
                kind = kindKey, custom = custom, town = town, region = region, insurance = insurance,
                languages = langs, depth = 6, language = appLanguage, nearHere = nearHere,
            )
            val origin = if (nearHere) runCatching { Position.last(ctx, false)?.spot }.getOrNull() else null
            d.complete(Decision(true, spec, origin))
        }
    }
}
