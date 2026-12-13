package app.caboose.mem

import app.caboose.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

enum class MemStatus { NotChecked, Checking, Connected, Unreachable, KeyRefused }

/**
 * The one door to Nowledge Mem. Every call starts with [active], so with the switch off nothing here touches the network.
 * Reads return null or empty on any failure: Mem is never allowed to break a chat.
 */
object MemHub {
    private val _status = MutableStateFlow(MemStatus.NotChecked)
    val status: StateFlow<MemStatus> = _status

    private const val BUNDLE_CHARS = 1_200
    private const val WAIT_MS = 3_000L

    fun active(s: Settings) = s.memOn && s.memUrl.startsWith("http")
    fun client(s: Settings) = MemClient(s.memUrl, s.memKey)

    suspend fun check(s: Settings): MemStatus {
        _status.value = MemStatus.Checking
        val r = try { client(s).check(); MemStatus.Connected } catch (e: MemException) {
            if (e.kind == MemException.Kind.KeyRefused) MemStatus.KeyRefused else MemStatus.Unreachable
        }
        _status.value = r
        return r
    }

    /** Working Memory for the frozen system prompt, read once at the first message of a chat. Null means use local memory. */
    suspend fun bundle(s: Settings): String? = read(s).text

    /** [offline] is true only when Mem is on and gave no answer. An answer with nothing in it is not offline. */
    data class Bundle(val text: String?, val offline: Boolean)

    suspend fun read(s: Settings): Bundle {
        if (!active(s)) return Bundle(null, false)
        return withTimeoutOrNull(WAIT_MS) { runCatching { Bundle(client(s).workingMemory()?.take(BUNDLE_CHARS), false) }.getOrNull() } ?: Bundle(null, true)
    }

    /** Memories that match one message, for its tail. */
    suspend fun matches(s: Settings, text: String): List<String> {
        if (!active(s) || text.isBlank()) return emptyList()
        return withTimeoutOrNull(WAIT_MS) { runCatching { client(s).search(text.take(300), 3) }.getOrNull() }.orEmpty()
            .map { (if (it.title.isNotBlank()) it.title + ": " else "") + it.content.replace(Regex("\\s+"), " ") }
    }

    /** Text for the Working Memory card. */
    suspend fun card(s: Settings): List<String> {
        if (!active(s) || !s.memCard) return emptyList()
        val t = withTimeoutOrNull(WAIT_MS) { runCatching { client(s).workingMemory() }.getOrNull() } ?: return emptyList()
        return MemParse.cardLines(t)
    }
}
