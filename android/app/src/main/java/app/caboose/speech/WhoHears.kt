package app.caboose.speech

import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.SavedList
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.Unreachable
import app.caboose.ui.GatewayLink
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** Whether the phone can write down what is said: not at all, after a download, or now. */
enum class EarCan { No, Load, Hear }

/** Who writes down what is said. The server does it when it can, and the phone does what the server cannot. */
object WhoHears {
    /**
     * Who begins, and then who hears the same recording when that one fails. Whoever picked the phone did it for a voice that stays
     * there, so the server is not asked then. Parakeet is used where it fits; where it does not, the system recognizer steps in when
     * the phone has one.
     */
    fun now(
        s: Settings, lists: Map<String, SavedList> = Catalog.lists.value, phone: Boolean = PhoneEar.ready,
        fits: Boolean = phone || PhoneEar.fits, system: Boolean = SystemEar.available,
        down: Boolean = GatewayLink.down(s, ModelJob.Stt),
    ): List<Who> {
        val phoneHearer = when { fits -> Who.Phone.takeIf { phone }; system -> Who.System; else -> null }
        if (phoneHearer != null && (s.phoneHears || down)) return listOf(phoneHearer)
        return listOfNotNull(Who.Server.takeIf { Jobs.use(s, ModelJob.Stt, lists) != null }, phoneHearer)
    }

    /** Whether the phone can hear now, through Parakeet or through its own recognizer where Parakeet does not fit. */
    fun phoneHears(fits: Boolean = PhoneEar.fits, phone: Boolean = PhoneEar.ready, system: Boolean = SystemEar.available): Boolean =
        if (fits) phone else system

    /** The system recognizer listens live for the turn on Android before 13; on later Android it takes the recording like Parakeet. */
    fun usesLiveSystem(s: Settings, fits: Boolean = PhoneEar.fits, phone: Boolean = PhoneEar.ready, system: Boolean = SystemEar.available): Boolean =
        SystemEar.liveOnly && now(s, phone = phone, fits = fits, system = system).firstOrNull() == Who.System

    /** Said in Live until the first words of the first talk in which the phone has a part. [anytime]: one model hears, answers and speaks, so it has none. */
    fun live(hears: Who?, speaks: Who?, systemName: String = SystemEar.NAME, anytime: Boolean = false): String = when {
        anytime -> ""
        hears == Who.System && speaks == Who.Phone -> "$systemName listens. This phone speaks. Your server answers."
        hears == Who.System -> "$systemName listens. Your server answers and speaks."
        hears == Who.Phone && speaks == Who.Phone -> "This phone listens and speaks. Your server answers."
        hears == Who.Phone -> "This phone listens. Your server answers and speaks."
        speaks == Who.Phone -> "Your server listens and answers. This phone speaks."
        else -> ""
    }
    const val STEPPED_IN = "Your server did not hear this. This phone listens for now."

    private val ISO_LANGUAGES: Set<String> = Locale.getISOLanguages().mapTo(HashSet()) {
        when (it) { "iw" -> "he"; "in" -> "id"; "ji" -> "yi"; else -> it }
    }

    /** OpenAI-compatible ISO-639-1 language hint for server STT: configured language, else phone locale, else empty (omit field). */
    fun language(setting: String, phone: Locale = Locale.getDefault()): String =
        primaryLanguage(setting.trim().ifEmpty { phone.language })

    /** Normalizes a language tag to a lowercase ISO-639-1 primary code, or empty when unknown. */
    fun primaryLanguage(raw: String): String {
        val bare = raw.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        val code = when (bare) { "iw" -> "he"; "in" -> "id"; "ji" -> "yi"; else -> bare }
        if (code.length != 2 || code.any { it !in 'a'..'z' }) return ""
        return code.takeIf { it in ISO_LANGUAGES }.orEmpty()
    }

    /** The words of a WAV recording. [fell] hears that the server failed and the phone did it. */
    suspend fun hear(prefs: Prefs, wav: ByteArray, fell: () -> Unit): String {
        val s = prefs.value
        val language = language(s.language)
        return first(now(s), { e -> if (e is Unreachable) GatewayLink.down(e); fell() }) { w ->
            when (w) {
                Who.Phone -> PhoneEar.hear(wav)
                Who.System -> SystemEar.hear(wav)
                Who.Server -> Rh(s, ModelJob.Stt).transcribe(wav, Jobs.use(s, ModelJob.Stt)?.model.orEmpty(), language)
            }
        }
    }

    internal suspend fun first(order: List<Who>, fell: (Exception) -> Unit, ask: suspend (Who) -> String): String {
        var fault: Exception? = null
        for (w in order) try {
            return ask(w).also { fault?.let(fell) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { fault = fault ?: e }
        throw fault ?: RhException("Neither your server nor this phone can listen.")
    }
}

/** Whether a phone is up to it. */
object EarFit {
    const val CHIP = "This phone cannot listen by itself. That needs a 64-bit ARM chip. Use a server that can listen."
    const val MEMORY = "This phone has too little memory to listen by itself. That needs 6 GB. Use a server that can listen."
    /** A phone sold with 6 GB reports about 5.5. */
    private const val ENOUGH = 5_200_000_000L
    fun why(abis: List<String>, memory: Long, lowRam: Boolean): String? = when {
        "arm64-v8a" !in abis -> CHIP
        lowRam || memory < ENOUGH -> MEMORY
        else -> null
    }
}

/** Cuts a long recording, because the memory it takes to hear one grows with its length. */
object EarCut {
    private const val RATE = 16_000
    const val MOST = 30 * RATE
    private const val LEAST = 15 * RATE
    private const val QUIET = RATE * 3 / 10
    private const val STEP = RATE / 20

    /** Parts of at most [MOST] samples that follow each other, cut in the middle of the quietest moment. */
    fun parts(pcm: ShortArray): List<IntRange> = buildList {
        var at = 0
        while (pcm.size - at > MOST) { val to = quiet(pcm, at + LEAST, at + MOST); add(at until to); at = to }
        if (at < pcm.size) add(at until pcm.size)
    }
    private fun quiet(x: ShortArray, from: Int, to: Int): Int =
        (from..to - QUIET step STEP).minBy { k -> var e = 0L; for (i in k until k + QUIET) e += x[i].toLong() * x[i]; e } + QUIET / 2
}

/** The model writes silence and a click as a hesitation, and nobody means anything by that alone. */
object EarWords {
    private val HESITATION = setOf("uh", "um", "äh", "ähm")
    private val GAPS = Regex("""[^\p{L}\p{N}]+""")
    fun said(text: String): String = if (text.lowercase().split(GAPS).filter { it.isNotEmpty() }.all { it in HESITATION }) "" else text
}

/** How long the phone may take before it counts as stuck. */
object EarLimits {
    const val LOAD_MS = 60_000L
    /** As long as the recording, and some. [bytes] are 16 kHz samples of 16 bits. */
    fun hear(bytes: Int): Long = 10_000L + bytes / 32
}
