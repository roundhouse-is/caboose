package app.caboose.speech

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.caboose.net.NamedVoice
import app.caboose.net.Told
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A voice of the phone that needs no network. [tag] is its language and region, [usual] marks the one that reads until the person picks another. */
@Serializable data class LocalVoice(val id: String, val tag: String, val usual: Boolean = false, val quality: Int = 0, /** The pitch heard when the voice was tried, in Hz, or 0 when not measured yet. */ val pitch: Float = 0f) {
    val locale: Locale get() = Locale.forLanguageTag(tag)
    val language: String get() = locale.language
}

/** Why the phone did not speak, in words for a person. */
class PhoneSilent(message: String) : IOException(message), Told

/** Which voice of the phone reads a text, and what its voices are called. */
object PhoneVoices {
    /** Some engines name a language with three letters. */
    private val short by lazy { Locale.getISOLanguages().associateBy { runCatching { Locale(it).isO3Language }.getOrDefault("") } }
    private val places by lazy { Locale.getISOCountries().associateBy { runCatching { Locale("", it).isO3Country }.getOrDefault("") } }
    fun tag(l: Locale): String = Locale(short[l.language.lowercase()] ?: l.language, places[l.country.uppercase()] ?: l.country).toLanguageTag()

    /** The languages that have a voice, those of the phone first. */
    fun languages(all: List<LocalVoice>, own: List<Locale>): List<String> =
        all.map { it.language }.distinct().sortedWith(compareBy({ l -> own.indexOfFirst { it.language == l }.let { if (it < 0) own.size else it } }, { Locale(it).getDisplayLanguage(Locale.ENGLISH) }))

    /** The voices of one language in the order to show them: the region of the phone, then the usual one. Their ids say nothing a person could use, so they count for the order only. */
    fun of(all: List<LocalVoice>, language: String, own: List<Locale>): List<LocalVoice> =
        all.filter { it.language == language }.sortedWith(compareBy({ v -> own.indexOfFirst { it.language == language && it.country == v.locale.country }.let { if (it < 0) own.size else it } }, { it.tag }, { !it.usual }, { it.id }))

    /** The voice for a text in [language], or null when the phone has none for it. [chosen] is by language. Without a known language it is that of the phone. */
    fun pick(all: List<LocalVoice>, language: Locale?, own: List<Locale>, chosen: Map<String, String>): LocalVoice? {
        val l = language?.language ?: languages(all, own).firstOrNull() ?: return null
        return of(all, l, own).let { v -> v.firstOrNull { it.id == chosen[l] } ?: v.firstOrNull { it.usual } ?: v.firstOrNull() }
    }

    /** Marks the usual voices: those in [engines], which the engine takes by itself, or one of the same language and region that it calls better. */
    fun usual(all: List<LocalVoice>, engines: Set<String>): List<LocalVoice> {
        val best = all.filter { it.id in engines }.map { e -> all.filter { it.tag == e.tag && it.quality > e.quality }.maxByOrNull { it.quality } ?: e }.map { it.id }
        return all.map { it.copy(usual = it.id in best) }
    }

    /** A person picks by region and, among voices of one region, by pitch. */
    fun named(all: List<LocalVoice>, language: String, own: List<Locale>): List<NamedVoice> = of(all, language, own).let { l ->
        val lang = Locale(language).getDisplayLanguage(Locale.ENGLISH)
        fun region(code: String) = when (code.uppercase()) {
            "US" -> "US"; "GB" -> "UK"; else -> if (code.isBlank()) "" else Locale("", code).getDisplayCountry(Locale.ENGLISH)
        }
        val base = l.map { v -> listOf(lang, region(v.locale.country)).filter { it.isNotBlank() }.joinToString(" ") }
        val labels = HashMap<String, String>()
        val rank = HashMap<String, Int>()
        l.indices.groupBy { base[it] }.forEach { (_, idx) ->
            if (idx.size == 1) { labels[l[idx.first()].id] = base[idx.first()]; return@forEach }
            val heard = idx.filter { l[it].pitch > 0f }.sortedBy { l[it].pitch }
            if (heard.size >= 2) {
                heard.forEachIndexed { rank0, i ->
                    val name = when (heard.size) {
                        2 -> listOf("lower", "higher")[rank0]
                        3 -> listOf("lower", "middle", "higher")[rank0]
                        else -> {
                            val half = (heard.size + 1) / 2
                            if (rank0 < half) "lower" + (if (half > 2) " ${rank0 + 1}" else "") else "higher" + (if (heard.size - half > 2) " ${rank0 - half + 1}" else "")
                        }
                    }
                    labels[l[i].id] = "${base[i]}, $name"; rank[l[i].id] = rank0
                }
            }
            idx.filter { it !in heard }.forEach { i ->
                val code = l[i].id.split('-').getOrNull(3).orEmpty().ifBlank { l[i].id.takeLast(4) }
                labels[l[i].id] = "${base[i]} ($code)"
            }
        }
        val first = l.indices.groupBy { base[it] }.mapValues { it.value.min() }
        l.indices.sortedWith(compareBy({ first.getValue(base[it]) }, { rank[l[it].id] ?: Int.MAX_VALUE })).map { l[it] }
            .map { v -> NamedVoice(v.id, labels.getValue(v.id), "", language) }
    }

    /** The samples of a WAV file as 16-bit mono, and its rate. The sizes in it can be missing, because an engine writes them last. */
    fun sound(wav: ByteArray): Pair<ByteArray, Int> {
        fun int(at: Int) = (0..3).sumOf { (wav[at + it].toInt() and 0xFF) shl (8 * it) }
        fun word(at: Int) = (wav[at].toInt() and 0xFF) or ((wav[at + 1].toInt() and 0xFF) shl 8)
        fun name(at: Int) = String(wav, at, 4, Charsets.US_ASCII)
        if (wav.size < 12 || name(0) != "RIFF" || name(8) != "WAVE") throw PhoneSilent(FAILED)
        var at = 12; var rate = 0; var channels = 1
        while (at + 8 <= wav.size) {
            val size = int(at + 4); val from = at + 8
            if (name(at) == "fmt " && from + 16 <= wav.size) {
                if (word(from + 14) != 16) throw PhoneSilent(FAILED)
                channels = word(from + 2).coerceAtLeast(1); rate = int(from + 4)
            }
            if (name(at) == "data" && rate > 0) {
                val end = if (size <= 0 || size > wav.size - from) wav.size else from + size
                val frame = 2 * channels; val n = (end - from) / frame
                if (n == 0) throw PhoneSilent(FAILED)
                if (channels == 1) return wav.copyOfRange(from, from + n * 2) to rate
                return ByteArray(n * 2) { i -> wav[from + i / 2 * frame + i % 2] } to rate
            }
            if (size < 0) break
            at = from + size + size % 2
        }
        throw PhoneSilent(FAILED)
    }
    const val FAILED = "This phone could not read it aloud. Try again."
    fun missing(language: Locale?) = PhoneSilent(if (language == null) "This phone has no voice that works without a connection." else "This phone has no ${language.getDisplayLanguage(Locale.ENGLISH)} voice that works without a connection.")
}

/**
 * The voice of the phone's own speech engine, as sound like that of a server, so that everything behind it is the same for both. Only
 * voices that need no network are known here: what is read aloud does not leave the phone.
 */
object PhoneVoice {
    private val found = MutableStateFlow<List<LocalVoice>>(emptyList())
    val voices: StateFlow<List<LocalVoice>> = found
    val ready get() = found.value.isNotEmpty()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turn = Mutex()
    private var ctx: Context? = null
    private var disk: SharedPreferences? = null
    private var engine: TextToSpeech? = null
    private var closing: Job? = null
    /** The engine takes memory, so it is let go when nothing was said for this long. */
    private const val IDLE_MS = 60_000L
    private const val START_MS = 10_000L
    private const val MAKE_MS = 60_000L

    /** The languages of the phone, its first one first. */
    fun own(): List<Locale> = android.os.LocaleList.getDefault().let { l -> List(l.size()) { l[it] } }

    /** Brings back what was found last, so that Live opens from a shortcut before the engine has started. */
    @Synchronized fun attach(c: Context) {
        if (ctx != null) return
        ctx = c.applicationContext
        disk = c.getSharedPreferences("phone_voice", Context.MODE_PRIVATE)
        found.value = runCatching { Json.decodeFromString<List<LocalVoice>>(disk!!.getString("voices", "").orEmpty()) }.getOrDefault(emptyList())
        scope.launch { dir(c).listFiles()?.forEach { it.delete() } }
    }

    /** Asks the engine what it has now. The person can add and remove voices in the settings of the phone. */
    fun look() = scope.launch { turn.withLock { runCatching { read(open()) } }; rest() }

    private fun read(t: TextToSpeech) {
        val all = runCatching { t.voices }.getOrNull().orEmpty()
            .filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            .map { LocalVoice(it.name, PhoneVoices.tag(it.locale), quality = it.quality) }.distinctBy { it.id }
        val own = own()
        // Asking for a language makes the engine take its own voice for it.
        val engines = PhoneVoices.languages(all, own).mapNotNull { l ->
            val at = PhoneVoices.of(all, l, own).first().locale
            runCatching { t.language = at; t.voice?.name }.getOrNull()
        }.toSet()
        val now = PhoneVoices.usual(all, engines)
        if (now == found.value) return
        found.value = now
        disk?.edit()?.putString("voices", Json.encodeToString(now))?.apply()
    }

    /** Speech for [text]: 16-bit mono PCM and its rate. */
    suspend fun speech(text: String, language: Locale?, chosen: Map<String, String>): Pair<ByteArray, Int> =
        speech(text, PhoneVoices.pick(found.value, language, own(), chosen) ?: throw PhoneVoices.missing(language))

    /** The same in one voice, to try it. */
    suspend fun speech(text: String, voice: LocalVoice): Pair<ByteArray, Int> = try {
        turn.withLock {
            withContext(Dispatchers.IO) {
                // The engine is another app, which the system may have ended since the last time.
                make(open(), text, voice) ?: run { close(); make(open(), text, voice) } ?: throw PhoneSilent(PhoneVoices.FAILED)
            }
        }
    } finally { rest() }

    /** The heard pitch of each voice, measured from one short open vowel. Voices that do not speak are left out. */
    suspend fun measure(voices: List<LocalVoice>): Map<String, Float> {
        val out = LinkedHashMap<String, Float>()
        for (v in voices) {
            val sound = runCatching { speech("Aah", v) }.getOrNull() ?: continue
            hz(sound.first, sound.second)?.let { out[v.id] = it }
        }
        return out
    }

    /** Keeps what was heard, so the names by pitch stay after the screen closes. */
    fun keepPitch(got: Map<String, Float>) {
        if (got.isEmpty()) return
        val next = found.value.map { v -> got[v.id]?.let { v.copy(pitch = it) } ?: v }
        if (next == found.value) return
        found.value = next
        disk?.edit()?.putString("voices", Json.encodeToString(next))?.apply()
    }

    /** A rough fundamental frequency from the middle of a spoken vowel, by autocorrelation. */
    private fun hz(pcm: ByteArray, rate: Int): Float? {
        val n = pcm.size / 2
        if (n < 1_024 || rate <= 0) return null
        val x = FloatArray(n) { i -> ((pcm[i * 2].toInt() and 0xFF) or (pcm[i * 2 + 1].toInt() shl 8)).toShort().toFloat() }
        val from = n / 4
        val len = minOf(2_048, n - from)
        if (len < 512) return null
        val minLag = (rate / 450).coerceAtLeast(2)
        val maxLag = minOf(rate / 70, len / 2)
        if (maxLag <= minLag) return null
        var best = minLag
        var bestScore = 0.0
        for (lag in minLag..maxLag) {
            var sum = 0.0; var a = 0.0; var b = 0.0
            val end = from + len - lag
            var i = from
            while (i < end) {
                val s1 = x[i]; val s2 = x[i + lag]
                sum += s1 * s2; a += s1 * s1; b += s2 * s2
                i++
            }
            val score = if (a <= 0.0 || b <= 0.0) 0.0 else sum / sqrt(a * b)
            if (score > bestScore) { bestScore = score; best = lag }
        }
        return if (bestScore < 0.15) null else rate.toFloat() / best
    }

    private fun dir(c: Context) = File(c.cacheDir, "phone_voice").apply { mkdirs() }

    /** Null when the engine did not take or finish the text. */
    private suspend fun make(t: TextToSpeech, text: String, voice: LocalVoice): Pair<ByteArray, Int>? {
        val v = runCatching { t.voices }.getOrNull()?.firstOrNull { it.name == voice.id }
        if (v == null || t.setVoice(v) != TextToSpeech.SUCCESS) return null
        // The speed is the player's, so that of the phone's settings would count twice.
        t.setSpeechRate(1f); t.setPitch(1f)
        val done = CompletableDeferred<Boolean>()
        val f = File.createTempFile("say", ".wav", dir(ctx!!))
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            private fun end(id: String?, ok: Boolean) { if (id == f.name) done.complete(ok) }
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) = end(id, true)
            @Deprecated("Deprecated in Java") override fun onError(id: String?) = end(id, false)
            override fun onError(id: String?, code: Int) = end(id, false)
            override fun onStop(id: String?, interrupted: Boolean) = end(id, false)
        })
        try {
            if (t.synthesizeToFile(text, Bundle(), f, f.name) != TextToSpeech.SUCCESS) return null
            if (withTimeoutOrNull(MAKE_MS) { done.await() } != true) { t.stop(); return null }
            return runCatching { PhoneVoices.sound(f.readBytes()) }.getOrNull()
        } catch (e: CancellationException) { t.stop(); throw e } finally { f.delete() }
    }

    /** Only with [turn]. */
    private suspend fun open(): TextToSpeech {
        closing?.cancel()
        engine?.let { return it }
        val c = ctx ?: throw PhoneSilent(PhoneVoices.FAILED)
        val up = CompletableDeferred<Boolean>()
        val t = TextToSpeech(c) { up.complete(it == TextToSpeech.SUCCESS) }
        val ok = try { withTimeoutOrNull(START_MS) { up.await() } == true } catch (e: CancellationException) { t.shutdown(); throw e }
        if (!ok) { t.shutdown(); throw PhoneSilent("The speech engine of this phone did not start.") }
        engine = t
        return t
    }
    private fun close() { runCatching { engine?.shutdown() }; engine = null }

    /** Lets go of the engine when nothing was said for a while. */
    private fun rest() {
        closing?.cancel()
        closing = scope.launch { delay(IDLE_MS); turn.withLock { close() } }
    }
}
