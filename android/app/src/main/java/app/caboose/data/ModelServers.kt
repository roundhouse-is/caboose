package app.caboose.data

import android.content.SharedPreferences
import app.caboose.net.Service
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The jobs a person gives to a model. [key] is what is stored, [kind] the kind of model in a server's list that can do it,
 * [usual] the name taken when nothing was chosen and the server lists it, and [path] the standard place of its endpoint.
 */
enum class ModelJob(val key: String, val label: String, val noun: String, val kind: String, val usual: String, val path: String) {
    Chat("chat", "Chat model", "chat", "text", "auto", "/v1/chat/completions"),
    Images("images", "Image model", "images", "image_generation", "image", "/v1/images/generations"),
    Stt("stt", "Speech to text", "speech to text", "audio", "transcribe", "/v1/audio/transcriptions"),
    Tts("tts", "Text to speech", "text to speech", "speech", "tts", "/v1/audio/speech"),
    /** Realtime voice for Live's Talk anytime. Blank means Chosen by Caboose (automatic). */
    Live("live", "Live voice", "live voice", "text", "", "/v1/chat/completions"),
    Decisions("decisions", "Decisions", "decisions", "decision", "decision", "/v1/systemone"),
    /** Who answers the same question again. It is a chat like any other, and nobody does it until a person chooses. */
    Second("second", "Second opinion", "second opinions", "text", "", "/v1/chat/completions"),
    /** Who runs deeper research. Blank means same as chat. */
    Research("research", "Research", "research", "text", "", "/v1/chat/completions");

    /** The job whose endpoint this one uses. */
    val at get() = if (this == Second || this == Research || this == Live) Chat else this

    /** At the start of a line. */
    val title get() = noun.replaceFirstChar { it.uppercase() }

    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } }
}

/** A model name a person typed, for a server that does not say what its models do. */
@Serializable data class TypedModel(val model: String, val job: String)

/**
 * An OpenAI-compatible server. [needsKey] is set when it had a key and the phone no longer has it: after a sign-out, a restore, or a
 * lost Keystore. [sealed] is then the text that could not be opened, kept so that a Keystore fault that passes does not cost the key, and
 * [shut] says why.
 */
data class ModelServer(
    val id: String, val url: String, val name: String = Address.host(url), val key: String = "",
    val needsKey: Boolean = false, val sealed: String = "", val typed: List<TypedModel> = emptyList(),
    /** Endpoint paths by job key, or [EDITS], [LIST] and [RESPONSES], only those that are not the standard ones. */
    val paths: Map<String, String> = emptyMap(),
    /** Blank for a server with a key or none. [app.caboose.net.ChatGpt.LOGIN]: it was signed in to, and its tokens are in [app.caboose.net.ChatGptAccounts] and not here. */
    val login: String = "", val shut: Opened? = null,
) {
    /** Its key is there and does not open now. That is not a server without one: it is neither asked nor saved as such. */
    val notNow get() = shut == Opened.NotNow && sealed.isNotEmpty()
    val ready get() = url.isNotBlank() && !needsKey
    fun typedFor(job: ModelJob) = typed.filter { it.job == job.key }.map { it.model }
    fun type(model: String, job: ModelJob) = if (model in typedFor(job)) this else copy(typed = typed + TypedModel(model, job.key))
    /** The computer of the person that this is, if it is one. */
    val computer: String? get() = app.caboose.computer.ComputerAsServer.id(url)
    /** The known service behind this address, if it is one. */
    val service: Service? by lazy { if (login.isEmpty()) Service.at(url) else Service.ChatGpt }
    /** True when a typed address, or a service with a key, is this server. One that was signed in to is never meant by its address. */
    fun isAt(address: String) = login.isEmpty() && Address.same(url, address)
    /** Where this kind of server has the endpoint of [job]. */
    fun standard(job: ModelJob) = service?.paths?.get(job.at.key) ?: job.path
    val standardEdits get() = service?.paths?.get(EDITS) ?: EDITS_PATH
    fun path(job: ModelJob) = paths[job.at.key] ?: standard(job)
    fun at(job: ModelJob, path: String) = copy(paths = if (path == standard(job)) paths - job.at.key else paths + (job.at.key to path))
    /** Where a picture is changed. It belongs to the Images job, which has two endpoints. */
    val edits get() = paths[EDITS] ?: standardEdits
    fun editsAt(path: String) = copy(paths = if (path == standardEdits) paths - EDITS else paths + (EDITS to path))
    val listPath get() = paths[LIST] ?: service?.list ?: "/v1/models"
    /** Where a model answers that takes only the Responses format, beside chat completions. */
    val responsesPath get() = paths[RESPONSES] ?: service?.paths?.get(RESPONSES) ?: path(ModelJob.Chat).replace(Regex("chat/completions$"), "responses")
    /** False for a job of which a known service does not say where it is, and for one that no computer of the person does yet. */
    fun does(job: ModelJob) = if (computer != null) app.caboose.computer.ComputerAsServer.does(job) else service?.does(job.at) != false || job.at.key in paths
    /** Another address or key for the same server. */
    fun sameLogin(o: ModelServer?) = o != null && url == o.url && key == o.key && needsKey == o.needsKey

    override fun toString() = "ModelServer(id=$id, key=${if (key.isEmpty()) "" else "***"})"

    companion object {
        /** The id of the server that setup makes. */
        const val FIRST = "first"
        const val EDITS = "edits"
        const val EDITS_PATH = "/v1/images/edits"
        const val LIST = "list"
        const val RESPONSES = "responses"
        /** The paths of a server that has its endpoints right under its address, with no `/v1`. */
        val BARE: Map<String, String> = ModelJob.entries.filter { it.at == it }.associate { it.key to it.path.removePrefix("/v1") } + mapOf(EDITS to EDITS_PATH.removePrefix("/v1"), LIST to "/models")
        val None = ModelServer("", "")
    }
}

/** Who does a job. A blank [server] is the main one, and a blank [model] means nothing was chosen: the usual one of its kind. */
@Serializable data class JobPick(val server: String = "", val model: String = "")

/** Typed addresses. The app adds `/v1` to every path itself. */
object Address {
    /** [guessed] is true when no scheme was typed, so `https` is a guess that may be wrong. */
    data class Clean(val url: String, val guessed: Boolean)

    fun clean(raw: String): Clean? {
        val t = raw.trim(); if (t.isEmpty()) return null
        val guessed = !t.contains("://")
        val u = (if (guessed) "https://$t" else t).toHttpUrlOrNull() ?: return null
        // A password or a token in the address would travel in backups, and neither is sent as a login.
        var s = u.newBuilder().username("").password("").query(null).fragment(null).build().toString().trimEnd('/')
        if (s.endsWith("/v1")) s = s.removeSuffix("/v1").trimEnd('/')
        return Clean(s, guessed)
    }
    fun http(https: String) = "http://" + https.removePrefix("https://")
    fun host(url: String) = url.toHttpUrlOrNull()?.host ?: url.substringAfter("://").substringBefore('/')
    /** The path in [raw] as it is added to [url], or null when it cannot be one. A whole address is taken when it starts with [url]. */
    fun path(raw: String, url: String): String? {
        val t = raw.trim().let { if (url.isNotBlank() && it.startsWith("$url/", ignoreCase = true)) it.drop(url.length) else it }
        if (t.isEmpty() || "://" in t || t.any { it.isWhitespace() || it in "?#\\" } || t.split('/').any { it == ".." }) return null
        val p = "/" + t.trim('/')
        return p.takeIf { it.length > 1 && "//" !in it && ("http://a$it").toHttpUrlOrNull() != null }
    }
    fun same(a: String, b: String) = (clean(a)?.url ?: a) == (clean(b)?.url ?: b)
}

/** The server list and the jobs as they are kept in the preferences. Keys are sealed on their own, so one that cannot be opened costs only itself. */
internal class ServerStore(private val sp: SharedPreferences, private val box: SecretBox) {
    @Serializable private data class Row(val id: String, val name: String, val url: String, val key: String = "", val needsKey: Boolean = false, val typed: List<TypedModel> = emptyList(), val paths: Map<String, String> = emptyMap(), val login: String = "")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val rows = ListSerializer(Row.serializer())
    private val picks = MapSerializer(String.serializer(), JobPick.serializer())
    /** The key of each server, so an update that does not touch one writes the same text back. */
    private var kept = mapOf<String, Kept>()

    /**
     * Moves the one address and key of older versions into the list. The new entries and the removal of the old ones are one commit, which
     * Android writes to a new file before it replaces the old one, so a crash leaves all of the old state or all of the new. The sealed key
     * is moved as it is: opening it first would lose it if the Keystore failed at that moment.
     */
    fun migrate() {
        if (sp.contains(SERVERS)) return
        val url = sp.getString("url", "").orEmpty(); if (url.isBlank()) return
        val key = sp.getString("key", "").orEmpty()
        val jobs = OLD.entries.associate { (job, name) ->
            val m = sp.getString(name, null) ?: job.usual
            // The old default and a choice of the same name cannot be told apart, and both mean the usual one.
            job.key to JobPick("", if (job != ModelJob.Chat && m == job.usual) "" else m)
        }
        sp.edit().putString(SERVERS, json.encodeToString(rows, listOf(Row(ModelServer.FIRST, Address.host(url), url, key, needsKey = key.isEmpty()))))
            .putString(JOBS, json.encodeToString(picks, jobs)).also(::dropOld).commit()
    }

    fun servers(): List<ModelServer> {
        val l = runCatching { json.decodeFromString(rows, sp.getString(SERVERS, "").orEmpty()) }.getOrDefault(emptyList())
        val opened = mutableMapOf<String, Kept>()
        val out = l.map { r ->
            val key = Kept.open(r.key, box).also { opened[r.id] = it }
            ModelServer(r.id, r.url, r.name, key.plain, key.plain.isEmpty() && (r.needsKey || key.shut != null), if (key.shut != null) r.key else "", r.typed, r.paths, r.login, key.shut)
        }
        kept = opened
        return out
    }

    /** Tries the keys that did not open once more. One that opens is there again, as after a new start. */
    fun again(servers: List<ModelServer>): List<ModelServer> = servers.map { s ->
        val k = kept[s.id]?.takeIf { s.key.isEmpty() && s.sealed.isNotEmpty() && it.sealed == s.sealed && it.shut == Opened.NotNow }?.again(box)
        if (k == null) s else { kept = kept + (s.id to k); if (k.shut == null) s.copy(key = k.plain, needsKey = false, sealed = "", shut = null) else s.copy(shut = k.shut) }
    }

    fun jobs(): Map<ModelJob, JobPick> =
        runCatching { json.decodeFromString(picks, sp.getString(JOBS, "").orEmpty()) }.getOrDefault(emptyMap())
            .mapNotNull { (k, v) -> ModelJob.of(k)?.let { it to v } }.toMap()

    fun write(ed: SharedPreferences.Editor, servers: List<ModelServer>, jobs: Map<ModelJob, JobPick>) {
        val next = servers.associate { s ->
            val was = kept[s.id] ?: Kept.None
            s.id to if (s.key.isEmpty() && s.sealed.isNotEmpty() && s.sealed != was.sealed) Kept.open(s.sealed, box) else was.next(s.key, was.shut.takeIf { s.sealed.isNotEmpty() }, box)
        }
        ed.putString(SERVERS, json.encodeToString(rows, servers.map { Row(it.id, it.name, it.url, next.getValue(it.id).sealed, it.needsKey, it.typed, it.paths, it.login) }))
            .putString(JOBS, json.encodeToString(picks, jobs.mapKeys { it.key.key })).also(::dropOld)
        kept = next
    }

    private fun dropOld(ed: SharedPreferences.Editor) { (listOf("url", "key") + OLD.values).forEach { ed.remove(it) } }

    private companion object {
        const val SERVERS = "servers"
        const val JOBS = "jobs"
        val OLD = linkedMapOf(ModelJob.Chat to "chatModel", ModelJob.Images to "imageModel", ModelJob.Stt to "sttModel", ModelJob.Tts to "ttsModel")
    }
}
