package app.caboose.speech

import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.SavedList
import app.caboose.audio.PcmStream
import app.caboose.audio.SpeechMaker
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.RhException
import app.caboose.net.Voices
import app.caboose.ui.GatewayLink
import java.util.Locale

enum class Who { Server, Phone, System }

/** Who reads an answer aloud. The server does it when it can, and the phone does what the server cannot. */
object WhoSpeaks {
    /** Who begins, and then who reads the rest when that one fails. Empty when nobody can speak. */
    fun order(server: Boolean, phone: Boolean, phoneFirst: Boolean): List<Who> =
        listOfNotNull(Who.Server.takeIf { server }, Who.Phone.takeIf { phone }).let { if (phoneFirst) it.reversed() else it }

    /** Who begins now. A server that does not answer is not waited for while the phone can speak. */
    fun now(s: Settings, lists: Map<String, SavedList> = Catalog.lists.value, phone: Boolean = PhoneVoice.ready, down: Boolean = GatewayLink.down(s, ModelJob.Tts)): List<Who> =
        order(Jobs.use(s, ModelJob.Tts, lists) != null, phone, s.phoneSpeaks || down)

    const val STEPPED_IN = "Your server could not speak. This phone does for now."

    /** The voice for one answer. [language] says which one a text is in. [fell] hears that the server failed and the phone reads the rest. */
    fun maker(prefs: Prefs, language: suspend (String) -> Locale?, fell: (Exception) -> Unit = {}): SpeechMaker<Pair<ByteArray, Int>> =
        makerOf(prefs, language, { t, m -> Voices.speech(prefs, t, m) { language(t) } }, { t, l, v -> PhoneVoice.speech(t, l, v) }, fell)

    /** The streaming voice for Live. Server speech streams as PCM arrives; phone speech wraps its buffer. */
    fun streamMaker(prefs: Prefs, language: suspend (String) -> Locale?, fell: (Exception) -> Unit = {}): SpeechMaker<PcmStream> =
        makerOf(prefs, language, { t, m -> Voices.speechStream(prefs, t, m) { language(t) } }, { t, l, v -> PhoneVoice.speech(t, l, v).let { PcmStream.of(it.first, it.second) } }, fell)

    private fun <T> makerOf(
        prefs: Prefs,
        language: suspend (String) -> Locale?,
        server: suspend (String, String) -> T,
        phone: suspend (String, Locale?, Map<String, String>) -> T,
        fell: (Exception) -> Unit,
    ): SpeechMaker<T> {
        val s = prefs.value; val order = now(s)
        fun ask(w: Who): suspend (String) -> T = when (w) {
            Who.Server -> { t -> server(t, Jobs.use(s, ModelJob.Tts)?.model.orEmpty()) }
            Who.Phone -> { t -> phone(t, language(t), s.phoneVoices) }
            Who.System -> error("The system recognizer does not speak")
        }
        val first = order.firstOrNull() ?: return SpeechMaker("") { throw RhException("Neither your server nor this phone has a voice.") }
        return SpeechMaker(if (first == Who.Server) s.ttsVoice else "", order.getOrNull(1)?.let(::ask), { if (first == Who.Server) fell(it) }, ask(first))
    }
}

/**
 * The language of an answer that comes in pieces. All that was said so far tells it better than one sentence, and it stays as it was
 * when nobody can tell.
 */
class LanguageSoFar(private val tell: suspend (String) -> Locale?) {
    private val heard = StringBuilder()
    private var last: Locale? = null
    suspend fun of(piece: String): Locale? {
        if (heard.length < ENOUGH) { heard.append(piece).append(' '); last = tell(heard.toString()) ?: last }
        return last
    }
    private companion object { const val ENOUGH = 600 }
}
