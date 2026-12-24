package app.caboose.skills

import android.content.Context
import app.caboose.agent.MemTools
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.mem.MemException
import app.caboose.mem.MemHub
import app.caboose.net.Http
import app.caboose.net.sameHost
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

data class MemSkillHead(val id: String, val name: String, val description: String, val version: Int)
data class MemSkill(val version: Int, val content: SkillContent)

/** The two read-only skill calls of the Nowledge Mem REST API. Same address, key headers and timeout as [app.caboose.mem.MemClient], which has no skill calls. */
class MemSkillsClient(baseUrl: String, private val key: String, http: OkHttpClient = Http.client) {
    private val base = baseUrl.trim().trimEnd('/')
    private val http = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).apply { if (key.isNotBlank()) sameHost() }.build()

    private suspend fun get(segments: List<String>, query: List<Pair<String, String>>): String = withContext(Dispatchers.IO) {
        val url = base.toHttpUrlOrNull()?.newBuilder()?.apply { segments.forEach { addPathSegment(it) }; query.forEach { (k, v) -> addQueryParameter(k, v) } }?.build()
            ?: throw MemException(MemException.Kind.Unreachable, "Not a valid address.")
        try {
            val rq = Request.Builder().url(url).apply { if (key.isNotBlank()) { header("Authorization", "Bearer $key"); header("X-NMEM-API-Key", key) } }.get().build()
            http.newCall(rq).execute().use { r ->
                when {
                    r.code == 401 || r.code == 403 -> throw MemException(MemException.Kind.KeyRefused, "Mem refused the key.")
                    !r.isSuccessful -> throw MemException(MemException.Kind.Failed, "Mem answered ${r.code}.")
                    else -> r.body.string()
                }
            }
        } catch (e: IOException) { throw MemException(MemException.Kind.Unreachable, "Cannot reach Mem.")
        } catch (e: IllegalArgumentException) { throw MemException(MemException.Kind.KeyRefused, app.caboose.net.ServerKey.BAD) }
    }

    /** Active skills only: a draft in Mem has not been reviewed there. */
    suspend fun list(): List<MemSkillHead> = SkillMem.heads(get(listOf("skills"), listOf("stage" to "active", "limit" to "100")))

    /** Mem finds a skill by id, and the cache holds only names, so the name is looked up first. Null when Mem no longer has it. */
    suspend fun read(name: String): MemSkill? {
        val h = list().firstOrNull { it.name == name } ?: return null
        return SkillMem.skill(h, get(listOf("skills", h.id), listOf("include_body" to "true")))
    }
}

/** Nowledge Mem as a second, read-only source of skills. */
object SkillMem {
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Lenient like the rest of Mem reading: an entry that breaks a name or text rule is left out, because names and descriptions go into the prompt. */
    fun heads(body: String): List<MemSkillHead> {
        val arr = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("skills") as? JsonArray ?: return emptyList()
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val desc = SkillRules.stripHidden(o.text("description")).replace(Regex("[<>\\s]+"), " ").trim().take(SkillLimits.DESC_HARD)
            val h = MemSkillHead(o.text("id"), o.text("name"), desc, ((o["version"] as? JsonPrimitive)?.intOrNull ?: 1).coerceAtLeast(1))
            h.takeIf { it.id.isNotEmpty() && SkillRules.check(SkillContent(it.name, it.description, "")).first.isEmpty() }
        }.distinctBy { it.name }
    }

    /** `body` is the whole SKILL.md. Text without readable frontmatter is taken as the steps. */
    fun skill(h: MemSkillHead, body: String): MemSkill? {
        val raw = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.text("body")?.let { SkillRules.stripHidden(it) }?.takeIf { it.isNotBlank() } ?: return null
        val fm = runCatching { Frontmatter.parse(raw) }.getOrNull()
        val tools = fm?.fields?.get("allowed-tools").orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return MemSkill(h.version, SkillContent(h.name, h.description, fm?.body?.trim('\n') ?: raw, tools))
    }

    /** On while Mem is on and its read tool may run without asking: the `skill` tool has no gate of its own to ask with. */
    fun on(s: Settings): Boolean {
        val level = s.toolPerm[MemTools.SEARCH] ?: "auto"
        return MemHub.active(s) && s.memShut == null && s.toolOn[MemTools.SEARCH] != false && (level == "auto" || level == "ask" && s.autoMode)
    }

    fun client(s: Settings) = MemSkillsClient(s.memUrl, s.memKey)

    /** Null when Mem is off, unreachable or no longer has the skill. */
    suspend fun read(s: Settings, name: String): MemSkill? =
        if (!on(s)) null else try { client(s).read(name) } catch (e: MemException) { null }

    /** Fills the name cache, or empties it when Mem is off or does not answer. */
    suspend fun refresh(repo: SkillRepo, s: Settings, now: Long) {
        val heads = if (!on(s)) emptyList() else try { client(s).list() } catch (e: MemException) { emptyList() }
        repo.setMem(heads.map { SkillMemRow(it.name, it.description, now) })
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watch: Job? = null

    /** Called when the app opens. Reads the list once, and again whenever a Mem setting changes. */
    @Synchronized fun open(ctx: Context) {
        val app = ctx.applicationContext
        watch?.cancel()
        watch = scope.launch {
            Prefs.get(app).flow.distinctUntilChangedBy { Triple(on(it), it.memUrl, it.memKey) }.collectLatest { s -> runCatching { refresh(SkillRuntime.repo(app), s, System.currentTimeMillis()) }.onFailure { if (it is CancellationException) throw it } }
        }
    }
}
