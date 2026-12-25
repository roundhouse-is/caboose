package app.caboose.net

import app.caboose.agent.Jobs
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.audio.ReadAloud
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.*

/** A voice of a speech server. [about] is its language or kind, only as the server says it. */
data class Voice(val id: String, val about: String = "")

/** The one voice of Read aloud, clips and Live. */
object Voices {
    private val lists = ConcurrentHashMap<String, List<Voice>>()
    // By model: one that talks has voices of its own beside those of the server.
    private fun key(sv: ModelServer, model: String) = sv.id + " " + sv.url + " " + model
    private fun model(s: Settings) = Jobs.use(s, ModelJob.Tts)?.model.orEmpty()
    /** What the server said last, for a screen that opens before it answers again. */
    fun known(sv: ModelServer, model: String): List<Voice> = lists[key(sv, model)].orEmpty()

    suspend fun load(sv: ModelServer, model: String): List<Voice> = Rh(sv).voices(model).also { if (it.isNotEmpty()) lists[key(sv, model)] = it }

    fun parse(body: String): List<Voice> {
        val j = Json.parseToJsonElement(body)
        val all = ((j as? JsonObject)?.let { it["voices"] ?: it["data"] } ?: j) as? JsonArray ?: return emptyList()
        return all.mapNotNull { e ->
            (e as? JsonPrimitive)?.contentOrNull?.let { Voice(it) } ?: (e as? JsonObject)?.let { o ->
                fun word(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.ifBlank { null }
                val languages = (o["languages"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: listOfNotNull(word("language"))
                (word("id") ?: word("name"))?.let { Voice(it, (languages + listOfNotNull(word("gender"))).joinToString(", ")) }
            }
        }.filter { it.id.isNotBlank() }.distinctBy { it.id }
    }

    /** A voice the server does not list would fail every time, so the first one that speaks [language] takes its place, or else the first. With no list there is nothing better than [now]. */
    fun fit(now: String, listed: List<Voice>, language: String = ""): String = if (listed.isEmpty() || listed.any { it.id == now }) now else VoiceNames.order(VoiceNames.of(listed), language, "").first().id
    /** What a person calls the voice [id]. */
    fun name(s: Settings, id: String): String = (VoiceNames.of(known(s.of(ModelJob.Tts), model(s))).firstOrNull { it.id == id } ?: VoiceNames.of(listOf(Voice(id))).first()).name

    /** Keeps the chosen voice one that the speech server has. True when it was changed. */
    suspend fun settle(prefs: Prefs, listed: List<Voice>? = null): Boolean {
        val sv = prefs.value.of(ModelJob.Tts); val model = model(prefs.value)
        val list = listed ?: load(sv, model)
        var changed = false
        prefs.update { s -> if (!sv.sameLogin(s.of(ModelJob.Tts)) || model(s) != model) s else fit(s.ttsVoice, list, java.util.Locale.getDefault().language).let { v -> changed = v != s.ttsVoice; s.copy(ttsVoice = v) } }
        return changed
    }

    /**
     * Speech stream in the chosen voice. When the server says it has no such voice, its list is read once more, for the case that it was not
     * there when the app asked before.
     */
    suspend fun speechStream(prefs: Prefs, text: String, model: String): app.caboose.audio.PcmStream {
        val s = prefs.value; val rh = Rh(s, ModelJob.Tts)
        return try { rh.speechStream(text, model, s.ttsVoice) } catch (e: RhException) {
            if (!ReadAloud.aboutVoice(e, s.ttsVoice, text) || !settle(prefs)) throw e
            rh.speechStream(text, model, prefs.value.ttsVoice)
        }
    }

    /**
     * Speech in the chosen voice. When the server says it has no such voice, its list is read once more, for the case that it was not
     * there when the app asked before.
     */
    suspend fun speech(prefs: Prefs, text: String, model: String): Pair<ByteArray, Int> {
        val s = prefs.value; val rh = Rh(s, ModelJob.Tts)
        return try { rh.speech(text, model, s.ttsVoice) } catch (e: RhException) {
            if (!ReadAloud.aboutVoice(e, s.ttsVoice, text) || !settle(prefs)) throw e
            rh.speech(text, model, prefs.value.ttsVoice)
        }
    }
}
